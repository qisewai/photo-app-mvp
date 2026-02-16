use std::collections::hash_map::DefaultHasher;
use std::collections::HashMap;
use std::hash::{Hash, Hasher};
use std::net::SocketAddr;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

use anyhow::{anyhow, Context};
use axum::extract::{Path as AxumPath, Query, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use rusqlite::{params, Connection};
use serde::{Deserialize, Serialize};
use tokio::sync::{OwnedSemaphorePermit, RwLock, Semaphore};
use tower_http::cors::{Any, CorsLayer};
use walkdir::WalkDir;

// 由 build.rs 生成的函数：按相对路径读取内嵌的 Web 资源
include!(concat!(env!("OUT_DIR"), "/embedded_web.rs"));
const SESSION_TTL_SECS: i64 = 24 * 60 * 60;

#[derive(Clone)]
struct AppState {
    db_path: PathBuf,                                    // SQLite 数据库文件路径
    default_root: PathBuf,                               // 默认扫描根目录
    preview_cache_dir: PathBuf,                          // 预览图缓存目录
    preview_workers: Arc<Semaphore>,                     // 预览任务并发闸门
    admin_username: String,                              // 管理后台用户名
    admin_password: String,                              // 管理后台密码
    sessions: Arc<RwLock<HashMap<String, SessionInfo>>>, // token 到会话信息的映射
    token_seq: Arc<AtomicU64>,                           // token 序号，用于生成唯一 token
}

#[derive(Clone)]
struct SessionInfo {
    username: String, // 登录用户名
    expires_at: i64,  // 过期时间（秒级时间戳）
}

#[derive(Serialize)]
struct HealthResponse {
    status: &'static str,
}

#[derive(Debug, Deserialize)]
struct ScanRequest {
    root_path: Option<String>,
}

#[derive(Serialize)]
struct ScanResponse {
    scanned_files: usize,
    image_files: usize,
}

#[derive(Debug, Deserialize)]
struct PhotoListQuery {
    page: Option<u32>,
    page_size: Option<u32>,
}

#[derive(Serialize)]
struct PhotoItem {
    id: i64,
    file_name: String,
    file_size: i64,
    modified_ts: i64,
    path: String,
}

#[derive(Serialize)]
struct PhotoListResponse {
    page: u32,
    page_size: u32,
    items: Vec<PhotoItem>,
}

#[derive(Debug, Deserialize)]
struct RawPhotoQuery {
    path: String,
}

#[derive(Debug, Deserialize)]
struct AdminRawPhotoQuery {
    path: String,
    token: Option<String>,
}

#[derive(Debug, Deserialize)]
struct AdminPreviewPhotoQuery {
    path: String,
    token: Option<String>,
    size: Option<String>,
}

#[derive(Clone, Copy)]
enum PreviewSize {
    Thumb,  // 列表缩略图
    Viewer, // 浏览弹层预览图
}

impl PreviewSize {
    fn from_query(value: Option<&str>) -> Self {
        match value {
            Some("thumb") => PreviewSize::Thumb,
            _ => PreviewSize::Viewer,
        }
    }

    fn max_edge(self) -> u32 {
        match self {
            PreviewSize::Thumb => 480,
            PreviewSize::Viewer => 1600,
        }
    }

    fn cache_tag(self) -> &'static str {
        match self {
            PreviewSize::Thumb => "thumb",
            PreviewSize::Viewer => "viewer",
        }
    }
}

#[derive(Debug, Deserialize)]
struct AdminLoginRequest {
    username: String,
    password: String,
}

#[derive(Serialize)]
struct AdminLoginResponse {
    token: String,
    expires_at: i64,
}

#[derive(Serialize)]
struct AdminMeResponse {
    username: String,
    expires_at: i64,
}

#[derive(Serialize)]
struct HeicToolStatusResponse {
    available: bool,
    tools: Vec<String>,
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    let db_path = std::env::var("PHOTO_DB_PATH").unwrap_or_else(|_| "./photo.db".to_string());
    let default_root = std::env::var("PHOTO_ROOT_DIR").unwrap_or_else(|_| "./data".to_string());
    let preview_cache_dir =
        std::env::var("PHOTO_PREVIEW_CACHE_DIR").unwrap_or_else(|_| "./preview_cache".to_string());
    let preview_concurrency = std::env::var("PHOTO_PREVIEW_CONCURRENCY")
        .ok()
        .and_then(|value| value.parse::<usize>().ok())
        .filter(|value| *value > 0)
        .unwrap_or_else(|| {
            std::thread::available_parallelism()
                .map(|value| value.get().clamp(2, 8))
                .unwrap_or(4)
        });
    let bind_addr = std::env::var("PHOTO_BIND_ADDR").unwrap_or_else(|_| "0.0.0.0:8080".to_string());
    let admin_username = std::env::var("PHOTO_ADMIN_USER").unwrap_or_else(|_| "admin".to_string());
    let admin_password =
        std::env::var("PHOTO_ADMIN_PASS").unwrap_or_else(|_| "admin123".to_string());

    let state = AppState {
        db_path: PathBuf::from(db_path),
        default_root: PathBuf::from(default_root),
        preview_cache_dir: PathBuf::from(preview_cache_dir),
        preview_workers: Arc::new(Semaphore::new(preview_concurrency)),
        admin_username,
        admin_password,
        sessions: Arc::new(RwLock::new(HashMap::new())),
        token_seq: Arc::new(AtomicU64::new(1)),
    };

    init_db(&state.db_path)?;
    std::fs::create_dir_all(&state.preview_cache_dir)?;

    let app = Router::new()
        .route("/", get(admin_index))
        .route("/admin", get(admin_index))
        .route("/admin/", get(admin_index))
        .route("/admin/*path", get(admin_spa_fallback))
        .route("/assets/*path", get(web_asset))
        .route("/health", get(health))
        .route("/api/v1/scan", post(scan_photos))
        .route("/api/v1/photos", get(list_photos))
        .route("/api/v1/raw", get(get_raw_photo))
        .route("/api/v1/admin/login", post(admin_login))
        .route("/api/v1/admin/me", get(admin_me))
        .route("/api/v1/admin/heic-tools", get(admin_heic_tools))
        .route("/api/v1/admin/scan", post(admin_scan_photos))
        .route("/api/v1/admin/photos", get(admin_list_photos))
        .route("/api/v1/admin/raw", get(admin_get_raw_photo))
        .route("/api/v1/admin/preview", get(admin_get_preview_photo))
        .with_state(state)
        .layer(
            CorsLayer::new()
                .allow_origin(Any)
                .allow_methods(Any)
                .allow_headers(Any),
        );

    let addr: SocketAddr = bind_addr.parse().context("PHOTO_BIND_ADDR 格式无效")?;
    println!("photo-backend listening on {addr}");

    let listener = tokio::net::TcpListener::bind(addr).await?;
    axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await?;

    Ok(())
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    println!("shutdown signal received");
}

async fn admin_index() -> Response {
    serve_web_file("index.html", true)
}

async fn admin_spa_fallback(AxumPath(path): AxumPath<String>) -> Response {
    let path = path.trim_start_matches('/');
    if path.is_empty() {
        return serve_web_file("index.html", true);
    }
    serve_web_file(path, true)
}

async fn web_asset(AxumPath(path): AxumPath<String>) -> Response {
    let path = path.trim_start_matches('/');
    if path.is_empty() {
        return (StatusCode::NOT_FOUND, "资源不存在").into_response();
    }
    serve_web_file(&format!("assets/{path}"), false)
}

fn serve_web_file(path: &str, spa_fallback: bool) -> Response {
    if path.contains("..") {
        return (StatusCode::BAD_REQUEST, "非法资源路径").into_response();
    }

    if let Some(bytes) = embedded_web_asset(path) {
        let mime = mime_guess::from_path(path).first_or_octet_stream();
        return ([(header::CONTENT_TYPE, mime.as_ref())], bytes.to_vec()).into_response();
    }

    if spa_fallback {
        if let Some(index) = embedded_web_asset("index.html") {
            return (
                [(header::CONTENT_TYPE, "text/html; charset=utf-8")],
                index.to_vec(),
            )
                .into_response();
        }

        return (
            StatusCode::SERVICE_UNAVAILABLE,
            "前端资源尚未构建，请先执行 ./scripts/build_backend_unraid.sh",
        )
            .into_response();
    }

    (StatusCode::NOT_FOUND, "资源不存在").into_response()
}

async fn health() -> Json<HealthResponse> {
    Json(HealthResponse { status: "ok" })
}

async fn scan_photos(
    State(state): State<AppState>,
    Json(req): Json<ScanRequest>,
) -> Result<Json<ScanResponse>, (StatusCode, String)> {
    let result = scan_photos_core(&state, req).await?;
    Ok(Json(result))
}

async fn list_photos(
    State(state): State<AppState>,
    Query(query): Query<PhotoListQuery>,
) -> Result<Json<PhotoListResponse>, (StatusCode, String)> {
    let result = list_photos_core(&state, query).await?;
    Ok(Json(result))
}

async fn get_raw_photo(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<RawPhotoQuery>,
) -> Result<Response, (StatusCode, String)> {
    read_raw_photo(&state, &headers, &query.path).await
}

async fn admin_login(
    State(state): State<AppState>,
    Json(req): Json<AdminLoginRequest>,
) -> Result<Json<AdminLoginResponse>, (StatusCode, String)> {
    if req.username != state.admin_username || req.password != state.admin_password {
        return Err((StatusCode::UNAUTHORIZED, "用户名或密码错误".to_string()));
    }

    let expires_at = now_ts() + SESSION_TTL_SECS;
    let token = generate_token(&state, &req.username);

    let mut sessions = state.sessions.write().await;
    sessions.insert(
        token.clone(),
        SessionInfo {
            username: req.username,
            expires_at,
        },
    );

    Ok(Json(AdminLoginResponse { token, expires_at }))
}

async fn admin_me(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<AdminMeResponse>, (StatusCode, String)> {
    let (username, expires_at) = require_admin_with_expire(&headers, &state).await?;
    Ok(Json(AdminMeResponse {
        username,
        expires_at,
    }))
}

async fn admin_heic_tools(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<HeicToolStatusResponse>, (StatusCode, String)> {
    require_admin(&headers, &state).await?;
    let tools = available_heic_tools();
    Ok(Json(HeicToolStatusResponse {
        available: !tools.is_empty(),
        tools,
    }))
}

async fn admin_scan_photos(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<ScanRequest>,
) -> Result<Json<ScanResponse>, (StatusCode, String)> {
    require_admin(&headers, &state).await?;
    let result = scan_photos_core(&state, req).await?;
    Ok(Json(result))
}

async fn admin_list_photos(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<PhotoListQuery>,
) -> Result<Json<PhotoListResponse>, (StatusCode, String)> {
    require_admin(&headers, &state).await?;
    let result = list_photos_core(&state, query).await?;
    Ok(Json(result))
}

async fn admin_get_raw_photo(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<AdminRawPhotoQuery>,
) -> Result<Response, (StatusCode, String)> {
    if let Some(token) = query.token {
        validate_admin_token(&state, &token).await.ok_or((
            StatusCode::UNAUTHORIZED,
            "登录已过期，请重新登录".to_string(),
        ))?;
    } else {
        require_admin(&headers, &state).await?;
    }

    read_raw_photo(&state, &headers, &query.path).await
}

async fn admin_get_preview_photo(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<AdminPreviewPhotoQuery>,
) -> Result<Response, (StatusCode, String)> {
    if let Some(token) = query.token {
        validate_admin_token(&state, &token).await.ok_or((
            StatusCode::UNAUTHORIZED,
            "登录已过期，请重新登录".to_string(),
        ))?;
    } else {
        require_admin(&headers, &state).await?;
    }

    let size = PreviewSize::from_query(query.size.as_deref());
    read_preview_photo(&state, &headers, &query.path, size).await
}

async fn scan_photos_core(
    state: &AppState,
    req: ScanRequest,
) -> Result<ScanResponse, (StatusCode, String)> {
    let root_path = req
        .root_path
        .map(PathBuf::from)
        .unwrap_or_else(|| state.default_root.clone());

    if !root_path.exists() {
        return Err((
            StatusCode::BAD_REQUEST,
            format!("扫描目录不存在: {}", root_path.display()),
        ));
    }

    let db_path = state.db_path.clone();
    let root_for_scan = root_path.clone();

    let result = tokio::task::spawn_blocking(move || scan_and_upsert(&db_path, &root_for_scan))
        .await
        .map_err(|e| {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("扫描任务失败: {e}"),
            )
        })?
        .map_err(|e| {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("扫描执行失败: {e}"),
            )
        })?;

    Ok(ScanResponse {
        scanned_files: result.0,
        image_files: result.1,
    })
}

async fn list_photos_core(
    state: &AppState,
    query: PhotoListQuery,
) -> Result<PhotoListResponse, (StatusCode, String)> {
    let page = query.page.unwrap_or(1).max(1);
    let page_size = query.page_size.unwrap_or(30).clamp(1, 200);
    let offset = ((page - 1) * page_size) as i64;

    let db_path = state.db_path.clone();

    let items = tokio::task::spawn_blocking(move || {
        let conn = Connection::open(db_path)?;
        let mut stmt = conn.prepare(
            "SELECT id, file_name, file_size, modified_ts, path
             FROM photos
             ORDER BY modified_ts DESC, id DESC
             LIMIT ?1 OFFSET ?2",
        )?;

        let rows = stmt.query_map(params![page_size as i64, offset], |row| {
            Ok(PhotoItem {
                id: row.get(0)?,
                file_name: row.get(1)?,
                file_size: row.get(2)?,
                modified_ts: row.get(3)?,
                path: row.get(4)?,
            })
        })?;

        let mut out = Vec::new();
        for item in rows {
            out.push(item?);
        }
        Ok::<_, rusqlite::Error>(out)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询数据库失败: {e}"),
        )
    })?;

    Ok(PhotoListResponse {
        page,
        page_size,
        items,
    })
}

async fn read_raw_photo(
    state: &AppState,
    request_headers: &HeaderMap,
    path: &str,
) -> Result<Response, (StatusCode, String)> {
    let canonical_file = resolve_indexed_photo_path(state, path).await?;
    let metadata = tokio::fs::metadata(&canonical_file).await.map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取文件元数据失败: {e}"),
        )
    })?;
    let etag = build_file_etag(&canonical_file, &metadata, "raw");
    if is_not_modified(request_headers, &etag) {
        return Ok(build_not_modified_response(&etag));
    }

    let bytes = tokio::fs::read(&canonical_file).await.map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取文件失败: {e}"),
        )
    })?;

    let mime = mime_guess::from_path(&canonical_file).first_or_octet_stream();
    let response = ([(header::CONTENT_TYPE, mime.as_ref())], bytes).into_response();
    Ok(attach_image_cache_headers(response, &etag))
}

async fn read_preview_photo(
    state: &AppState,
    request_headers: &HeaderMap,
    path: &str,
    size: PreviewSize,
) -> Result<Response, (StatusCode, String)> {
    let canonical_file = resolve_indexed_photo_path(state, path).await?;
    let metadata = tokio::fs::metadata(&canonical_file).await.map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取文件元数据失败: {e}"),
        )
    })?;
    let etag = build_file_etag(&canonical_file, &metadata, size.cache_tag());
    if is_not_modified(request_headers, &etag) {
        return Ok(build_not_modified_response(&etag));
    }

    if is_heic_file(&canonical_file) {
        let source_file = canonical_file.clone();
        let cache_dir = state.preview_cache_dir.clone();
        let max_edge = size.max_edge();
        let cache_tag = size.cache_tag().to_string();
        let _permit = acquire_preview_permit(state).await?;

        let preview_result = tokio::task::spawn_blocking(move || {
            generate_heic_preview(&source_file, &cache_dir, max_edge, &cache_tag)
        })
        .await
        .map_err(|e| {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("HEIC 预览任务失败: {e}"),
            )
        })?;

        match preview_result {
            Ok(bytes) => {
                let response = ([(header::CONTENT_TYPE, "image/jpeg")], bytes).into_response();
                return Ok(attach_image_cache_headers(response, &etag));
            }
            Err(e) => {
                // 转码失败时回退原始文件，避免直接 415 导致前端整块空白。
                eprintln!("HEIC 转码失败，回退原始文件: {e}");
            }
        }
    }

    let source_file = canonical_file.clone();
    let cache_dir = state.preview_cache_dir.clone();
    let max_edge = size.max_edge();
    let cache_tag = size.cache_tag().to_string();
    let _permit = acquire_preview_permit(state).await?;
    let preview_result = tokio::task::spawn_blocking(move || {
        generate_raster_preview(&source_file, &cache_dir, max_edge, &cache_tag)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("普通图片预览任务失败: {e}"),
        )
    })?;
    if let Ok(bytes) = preview_result {
        let response = ([(header::CONTENT_TYPE, "image/jpeg")], bytes).into_response();
        return Ok(attach_image_cache_headers(response, &etag));
    }

    let bytes = tokio::fs::read(&canonical_file).await.map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取文件失败: {e}"),
        )
    })?;
    let mime = mime_guess::from_path(&canonical_file).first_or_octet_stream();
    let response = ([(header::CONTENT_TYPE, mime.as_ref())], bytes).into_response();
    Ok(attach_image_cache_headers(response, &etag))
}

async fn acquire_preview_permit(
    state: &AppState,
) -> Result<OwnedSemaphorePermit, (StatusCode, String)> {
    state.preview_workers.clone().acquire_owned().await.map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("预览并发控制异常: {e}"),
        )
    })
}

fn attach_image_cache_headers(mut response: Response, etag: &str) -> Response {
    let headers = response.headers_mut();
    headers.insert(
        header::CACHE_CONTROL,
        HeaderValue::from_static("private, max-age=86400"),
    );
    if let Ok(etag_value) = HeaderValue::from_str(etag) {
        headers.insert(header::ETAG, etag_value);
    }
    response
}

fn build_not_modified_response(etag: &str) -> Response {
    let mut response = StatusCode::NOT_MODIFIED.into_response();
    let headers = response.headers_mut();
    headers.insert(
        header::CACHE_CONTROL,
        HeaderValue::from_static("private, max-age=86400"),
    );
    if let Ok(etag_value) = HeaderValue::from_str(etag) {
        headers.insert(header::ETAG, etag_value);
    }
    response
}

fn is_not_modified(request_headers: &HeaderMap, etag: &str) -> bool {
    request_headers
        .get(header::IF_NONE_MATCH)
        .and_then(|value| value.to_str().ok())
        .map(|raw| raw.split(',').any(|item| matches_etag(item.trim(), etag)))
        .unwrap_or(false)
}

fn matches_etag(candidate: &str, etag: &str) -> bool {
    let normalized = candidate.strip_prefix("W/").unwrap_or(candidate).trim();
    normalized == "*" || normalized == etag
}

fn build_file_etag(path: &Path, metadata: &std::fs::Metadata, variant: &str) -> String {
    let mut hasher = DefaultHasher::new();
    variant.hash(&mut hasher);
    path.to_string_lossy().hash(&mut hasher);
    metadata.len().hash(&mut hasher);
    if let Some(modified) = metadata
        .modified()
        .ok()
        .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
    {
        modified.as_secs().hash(&mut hasher);
        modified.subsec_nanos().hash(&mut hasher);
    }
    format!("\"{:x}\"", hasher.finish())
}

async fn resolve_indexed_photo_path(
    state: &AppState,
    path: &str,
) -> Result<PathBuf, (StatusCode, String)> {
    let indexed = is_indexed_photo_path(state.db_path.clone(), path.to_string()).await?;
    if !indexed {
        return Err((StatusCode::FORBIDDEN, "图片未被索引，拒绝访问".to_string()));
    }

    let requested_path = PathBuf::from(path);
    if !requested_path.exists() {
        return Err((StatusCode::NOT_FOUND, "文件不存在".to_string()));
    }

    requested_path
        .canonicalize()
        .map_err(|e| (StatusCode::BAD_REQUEST, format!("非法路径: {e}")))
}

fn is_heic_file(path: &Path) -> bool {
    let ext = path
        .extension()
        .and_then(|v| v.to_str())
        .map(|v| v.to_ascii_lowercase());
    matches!(ext.as_deref(), Some("heic") | Some("heif"))
}

fn generate_heic_preview(
    source_file: &Path,
    cache_dir: &Path,
    max_edge: u32,
    cache_tag: &str,
) -> anyhow::Result<Vec<u8>> {
    std::fs::create_dir_all(cache_dir)?;

    let metadata = std::fs::metadata(source_file)?;
    let mut hasher = DefaultHasher::new();
    cache_tag.hash(&mut hasher);
    max_edge.hash(&mut hasher);
    source_file.to_string_lossy().hash(&mut hasher);
    metadata.len().hash(&mut hasher);
    metadata
        .modified()
        .ok()
        .and_then(|v| v.duration_since(UNIX_EPOCH).ok())
        .map(|v| v.as_secs())
        .unwrap_or(0)
        .hash(&mut hasher);
    let key = hasher.finish();

    let cache_file = cache_dir.join(format!("{key:x}.jpg"));
    if cache_file.exists() {
        return Ok(std::fs::read(cache_file)?);
    }

    if run_magick_convert(source_file, &cache_file, max_edge)
        || run_legacy_convert(source_file, &cache_file, max_edge)
        || run_ffmpeg_convert(source_file, &cache_file, max_edge)
        || run_heif_convert(source_file, &cache_file)
        || run_vips_convert(source_file, &cache_file, max_edge)
    {
        return Ok(std::fs::read(cache_file)?);
    }

    let tools = available_heic_tools();
    if tools.is_empty() {
        Err(anyhow!(
            "未找到可用 HEIC 转换器，请安装 magick、convert、ffmpeg、heif-convert 或 vipsthumbnail"
        ))
    } else {
        Err(anyhow!("HEIC 转码失败，可用工具: {}", tools.join(", ")))
    }
}

fn generate_raster_preview(
    source_file: &Path,
    cache_dir: &Path,
    max_edge: u32,
    cache_tag: &str,
) -> anyhow::Result<Vec<u8>> {
    use image::codecs::jpeg::JpegEncoder;
    use image::imageops::FilterType;

    std::fs::create_dir_all(cache_dir)?;
    let metadata = std::fs::metadata(source_file)?;
    let mut hasher = DefaultHasher::new();
    cache_tag.hash(&mut hasher);
    max_edge.hash(&mut hasher);
    source_file.to_string_lossy().hash(&mut hasher);
    metadata.len().hash(&mut hasher);
    metadata
        .modified()
        .ok()
        .and_then(|v| v.duration_since(UNIX_EPOCH).ok())
        .map(|v| v.as_secs())
        .unwrap_or(0)
        .hash(&mut hasher);
    let key = hasher.finish();
    let cache_file = cache_dir.join(format!("{key:x}.jpg"));
    if cache_file.exists() {
        return Ok(std::fs::read(cache_file)?);
    }

    let reader = image::ImageReader::open(source_file)?.with_guessed_format()?;
    let image = reader.decode()?;
    let resized = image.resize(max_edge, max_edge, FilterType::Lanczos3);
    let mut bytes = Vec::new();
    {
        let mut encoder = JpegEncoder::new_with_quality(&mut bytes, 86);
        encoder.encode_image(&resized)?;
    }

    std::fs::write(&cache_file, &bytes)?;
    Ok(bytes)
}

fn run_magick_convert(source_file: &Path, output_file: &Path, max_edge: u32) -> bool {
    let _ = std::fs::remove_file(output_file);
    Command::new("magick")
        .arg(source_file)
        .arg("-auto-orient")
        .arg("-thumbnail")
        .arg(format!("{max_edge}x{max_edge}>"))
        .arg("-quality")
        .arg("88")
        .arg(output_file)
        .status()
        .map(|s| s.success() && output_file.exists())
        .unwrap_or(false)
}

fn run_legacy_convert(source_file: &Path, output_file: &Path, max_edge: u32) -> bool {
    let _ = std::fs::remove_file(output_file);
    Command::new("convert")
        .arg(source_file)
        .arg("-auto-orient")
        .arg("-thumbnail")
        .arg(format!("{max_edge}x{max_edge}>"))
        .arg("-quality")
        .arg("88")
        .arg(output_file)
        .status()
        .map(|s| s.success() && output_file.exists())
        .unwrap_or(false)
}

fn run_ffmpeg_convert(source_file: &Path, output_file: &Path, max_edge: u32) -> bool {
    let _ = std::fs::remove_file(output_file);
    Command::new("ffmpeg")
        .arg("-y")
        .arg("-loglevel")
        .arg("error")
        .arg("-i")
        .arg(source_file)
        .arg("-vf")
        .arg(format!(
            "scale='if(gt(iw,ih),min(iw,{m}),-2)':'if(gt(ih,iw),min(ih,{m}),-2)'",
            m = max_edge
        ))
        .arg("-frames:v")
        .arg("1")
        .arg("-q:v")
        .arg("2")
        .arg(output_file)
        .status()
        .map(|s| s.success() && output_file.exists())
        .unwrap_or(false)
}

fn run_heif_convert(source_file: &Path, output_file: &Path) -> bool {
    let _ = std::fs::remove_file(output_file);
    Command::new("heif-convert")
        .arg(source_file)
        .arg(output_file)
        .status()
        .map(|s| s.success() && output_file.exists())
        .unwrap_or(false)
}

fn run_vips_convert(source_file: &Path, output_file: &Path, max_edge: u32) -> bool {
    let _ = std::fs::remove_file(output_file);
    let output = format!("{}[Q=88]", output_file.to_string_lossy());
    Command::new("vipsthumbnail")
        .arg(source_file)
        .arg("--size")
        .arg(format!("{max_edge}x{max_edge}"))
        .arg("-o")
        .arg(output)
        .status()
        .map(|s| s.success() && output_file.exists())
        .unwrap_or(false)
}

fn available_heic_tools() -> Vec<String> {
    let mut tools = Vec::new();
    for tool in [
        "magick",
        "convert",
        "ffmpeg",
        "heif-convert",
        "vipsthumbnail",
    ] {
        if command_exists(tool) {
            tools.push(tool.to_string());
        }
    }
    tools
}

fn command_exists(name: &str) -> bool {
    Command::new(name).arg("--version").status().is_ok() || Command::new(name).status().is_ok()
}

async fn is_indexed_photo_path(
    db_path: PathBuf,
    path: String,
) -> Result<bool, (StatusCode, String)> {
    tokio::task::spawn_blocking(move || {
        let conn = Connection::open(db_path)?;
        let mut stmt = conn.prepare("SELECT EXISTS(SELECT 1 FROM photos WHERE path = ?1)")?;
        let exists: i64 = stmt.query_row(params![path], |row| row.get(0))?;
        Ok::<bool, rusqlite::Error>(exists == 1)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("路径校验任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("路径校验数据库失败: {e}"),
        )
    })
}

async fn require_admin(
    headers: &HeaderMap,
    state: &AppState,
) -> Result<String, (StatusCode, String)> {
    let (username, _) = require_admin_with_expire(headers, state).await?;
    Ok(username)
}

async fn require_admin_with_expire(
    headers: &HeaderMap,
    state: &AppState,
) -> Result<(String, i64), (StatusCode, String)> {
    let token = extract_bearer_token(headers)?;
    let (username, expires_at) = validate_admin_token_with_expire(state, &token)
        .await
        .ok_or((
            StatusCode::UNAUTHORIZED,
            "登录已过期，请重新登录".to_string(),
        ))?;
    Ok((username, expires_at))
}

fn extract_bearer_token(headers: &HeaderMap) -> Result<String, (StatusCode, String)> {
    let auth = headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .ok_or((
            StatusCode::UNAUTHORIZED,
            "缺少 Authorization 头".to_string(),
        ))?;

    let token = auth.strip_prefix("Bearer ").ok_or((
        StatusCode::UNAUTHORIZED,
        "Authorization 格式应为 Bearer token".to_string(),
    ))?;

    if token.is_empty() {
        return Err((StatusCode::UNAUTHORIZED, "token 不能为空".to_string()));
    }

    Ok(token.to_string())
}

async fn validate_admin_token(state: &AppState, token: &str) -> Option<String> {
    validate_admin_token_with_expire(state, token)
        .await
        .map(|(username, _)| username)
}

async fn validate_admin_token_with_expire(state: &AppState, token: &str) -> Option<(String, i64)> {
    let now = now_ts();
    let mut sessions = state.sessions.write().await;
    sessions.retain(|_, session| session.expires_at > now);
    sessions
        .get(token)
        .map(|session| (session.username.clone(), session.expires_at))
}

fn generate_token(state: &AppState, username: &str) -> String {
    let seq = state.token_seq.fetch_add(1, Ordering::Relaxed);
    let now_nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_nanos();

    let mut hasher = DefaultHasher::new();
    username.hash(&mut hasher);
    let user_hash = hasher.finish();

    format!("{:x}{:x}{:x}", now_nanos, seq, user_hash)
}

fn now_ts() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs() as i64
}

fn init_db(db_path: &Path) -> anyhow::Result<()> {
    if let Some(parent) = db_path.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)?;
        }
    }

    let conn = Connection::open(db_path)?;
    conn.execute_batch(
        "
        CREATE TABLE IF NOT EXISTS photos (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            path TEXT NOT NULL UNIQUE,
            file_name TEXT NOT NULL,
            file_size INTEGER NOT NULL,
            modified_ts INTEGER NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        );

        CREATE INDEX IF NOT EXISTS idx_photos_modified_ts ON photos(modified_ts DESC);
        ",
    )?;

    Ok(())
}

fn scan_and_upsert(db_path: &Path, root_path: &Path) -> anyhow::Result<(usize, usize)> {
    let mut scanned_files = 0usize;
    let mut image_files = 0usize;

    let conn = Connection::open(db_path)?;
    let tx = conn.unchecked_transaction()?;

    let now_ts = now_ts();

    for entry in WalkDir::new(root_path).follow_links(false).into_iter() {
        let entry = match entry {
            Ok(v) => v,
            Err(_) => continue,
        };

        if !entry.file_type().is_file() {
            continue;
        }

        scanned_files += 1;
        let path = entry.path();

        if !is_supported_image(path) {
            continue;
        }

        image_files += 1;

        let metadata = match std::fs::metadata(path) {
            Ok(v) => v,
            Err(_) => continue,
        };

        let file_name = path
            .file_name()
            .and_then(|v| v.to_str())
            .unwrap_or_default()
            .to_string();
        let path_str = path.to_string_lossy().to_string();
        let file_size = metadata.len() as i64;
        let modified_ts = metadata
            .modified()
            .ok()
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map(|d| d.as_secs() as i64)
            .unwrap_or(0);

        tx.execute(
            "INSERT INTO photos(path, file_name, file_size, modified_ts, created_at, updated_at)
             VALUES(?1, ?2, ?3, ?4, ?5, ?5)
             ON CONFLICT(path) DO UPDATE SET
                file_name = excluded.file_name,
                file_size = excluded.file_size,
                modified_ts = excluded.modified_ts,
                updated_at = excluded.updated_at",
            params![path_str, file_name, file_size, modified_ts, now_ts],
        )?;
    }

    tx.commit()?;
    Ok((scanned_files, image_files))
}

fn is_supported_image(path: &Path) -> bool {
    let ext = path
        .extension()
        .and_then(|v| v.to_str())
        .map(|v| v.to_ascii_lowercase());

    matches!(
        ext.as_deref(),
        Some("jpg")
            | Some("jpeg")
            | Some("png")
            | Some("webp")
            | Some("bmp")
            | Some("gif")
            | Some("heic")
            | Some("heif")
    )
}
