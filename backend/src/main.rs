use std::collections::hash_map::DefaultHasher;
use std::collections::{HashMap, HashSet};
use std::hash::{Hash, Hasher};
use std::io::{BufReader, Read};
use std::net::SocketAddr;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::sync::Mutex;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use anyhow::{anyhow, Context};
use argon2::password_hash::{PasswordHash, PasswordHasher, PasswordVerifier, SaltString};
use argon2::Argon2;
use axum::body::Bytes;
use axum::extract::{DefaultBodyLimit, Path as AxumPath, Query, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post, put};
use axum::{Json, Router};
use rand::rngs::OsRng;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use sysinfo::{CpuRefreshKind, Disks, MemoryRefreshKind, ProcessRefreshKind, RefreshKind, System};
use tokio::io::{AsyncReadExt, AsyncSeekExt, SeekFrom};
use tokio::sync::{OwnedSemaphorePermit, RwLock, Semaphore};
use tower_http::cors::{Any, CorsLayer};
use walkdir::WalkDir;

// 由 build.rs 生成的函数：按相对路径读取内嵌的 Web 资源
include!(concat!(env!("OUT_DIR"), "/embedded_web.rs"));

const SESSION_TTL_SECS: i64 = 24 * 60 * 60;
const MIN_SCAN_INTERVAL_SECS: i64 = 60;
const MAX_SCAN_INTERVAL_SECS: i64 = 24 * 60 * 60;
const GEO_TAG_TASK_TICK_SECS: u64 = 45;
const GEO_TAG_RETRY_MAX: i64 = 3;

#[derive(Clone)]
struct AppState {
    db_path: PathBuf,                                    // SQLite 数据库文件路径
    preview_cache_dir: PathBuf,                          // 预览图缓存目录
    backup_root_dir: PathBuf,                            // 备份上传根目录（按用户隔离）
    preview_workers: Arc<Semaphore>,                     // 预览任务并发闸门
    sessions: Arc<RwLock<HashMap<String, SessionInfo>>>, // token 到会话信息映射
    token_seq: Arc<AtomicU64>,                           // token 序号，保证唯一
    public_user_id: i64,                                 // 兼容 /api/v1/* 的公共用户 ID
    scan_tick_secs: u64,                                 // 定时扫描轮询间隔（秒）
    scan_runtime: Arc<Mutex<ScanRuntime>>,               // 扫描任务运行时状态
    geo_tag_runtime: Arc<Mutex<GeoTagRuntime>>,          // 地名标签任务运行时状态
    geocode_config: GeocodeConfig,                       // 反查地名配置
}

#[derive(Clone)]
struct SessionInfo {
    user_id: i64,     // 登录用户 ID
    username: String, // 登录用户名
    is_admin: bool,   // 是否管理员
    expires_at: i64,  // 过期时间（秒级时间戳）
}

#[derive(Clone)]
struct RootScanTarget {
    root_id: Option<i64>, // 目录记录 ID，临时扫描为 None
    root_path: PathBuf,   // 目录绝对路径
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
    media_files: usize,
}

#[derive(Debug, Deserialize)]
struct PhotoListQuery {
    page: Option<u32>,
    page_size: Option<u32>,
    media_type: Option<String>, // 可选媒体类型筛选（image/video）
    anchor_day: Option<String>,
    // 全局序号锚点：0 表示最新一张，越大越旧。
    // 用于“滑块按照片总数定位”的场景，避免日期不连续导致的跳变。
    anchor_index: Option<i64>,
    anchor_mode: Option<String>,
    tag: Option<QueryStringList>, // 标签筛选，兼容单值与多值
    tag_match: Option<String>,  // 标签匹配模式（all/any）
    tag_source: Option<String>, // 标签来源筛选（manual/location）
}

#[derive(Debug, Deserialize)]
#[serde(untagged)]
enum QueryStringList {
    One(String),
    Many(Vec<String>),
}

impl QueryStringList {
    fn into_vec(self) -> Vec<String> {
        match self {
            QueryStringList::One(value) => vec![value],
            QueryStringList::Many(values) => values,
        }
    }
}

#[derive(Debug, Deserialize)]
struct PhotoIndexQuery {
    page: Option<u32>,
    page_size: Option<u32>,
}

#[derive(Debug, Deserialize)]
struct PhotoWindowQuery {
    start: Option<u32>,
    limit: Option<u32>,
}

#[derive(Debug, Deserialize)]
struct PhotoTimelineQuery {
    mode: Option<String>,
}

#[derive(Debug, Deserialize)]
struct AlbumFolderQuery {
    root_id: i64,
    folder: Option<String>,
    page: Option<u32>,
    page_size: Option<u32>,
}

#[derive(Serialize, Clone)]
struct PhotoItem {
    id: i64,
    file_name: String,
    file_size: i64,
    modified_ts: i64,
    path: String,
    media_type: String,
    duration_ms: Option<i64>,
    width: Option<i64>,
    height: Option<i64>,
    tags: Vec<TagItem>,
    location_label: Option<String>,
}

#[derive(Serialize, Clone)]
struct TagItem {
    id: i64,
    name: String,
    source: String, // 标签来源（manual/location）
}

#[derive(Serialize)]
struct PhotoListResponse {
    page: u32,
    page_size: u32,
    items: Vec<PhotoItem>,
}

#[derive(Serialize)]
struct PhotoIndexResponse {
    page: u32,
    page_size: u32,
    total: usize,
    items: Vec<PhotoItem>,
}

#[derive(Serialize)]
struct PhotoTimelineDayItem {
    day: String,                // 日期（yyyy-MM-dd）
    count: usize,               // 当天照片数
    start_index: Option<usize>, // 该日期在全局序列中的起始索引（0=最新）
}

#[derive(Serialize)]
struct PhotoTimelineResponse {
    min_day: Option<String>,         // 最早日期（yyyy-MM-dd）
    max_day: Option<String>,         // 最晚日期（yyyy-MM-dd）
    days: Vec<PhotoTimelineDayItem>, // 有照片的日期桶
    total_photos: usize,             // 照片总数
}

#[derive(Serialize)]
struct PhotoWindowItem {
    global_index: usize, // 全局序号（0=最新）
    id: i64,
    file_name: String,
    file_size: i64,
    modified_ts: i64,
    path: String,
    media_type: String,
    duration_ms: Option<i64>,
    width: Option<i64>,
    height: Option<i64>,
}

#[derive(Serialize)]
struct PhotoWindowResponse {
    start: usize,
    limit: usize,
    total: usize,
    items: Vec<PhotoWindowItem>,
}

#[derive(Serialize)]
struct AlbumRootItem {
    id: i64,
    root_path: String,
}

#[derive(Serialize)]
struct AlbumBreadcrumbItem {
    name: String,
    relative_path: String,
}

#[derive(Serialize)]
struct AlbumChildFolderItem {
    name: String,
    relative_path: String,
    photo_count: usize,
    cover_path: Option<String>,
}

#[derive(Serialize)]
struct AlbumFolderResponse {
    root_id: i64,
    root_path: String,
    folder: String,
    parent_folder: Option<String>,
    breadcrumbs: Vec<AlbumBreadcrumbItem>,
    children: Vec<AlbumChildFolderItem>,
    page: u32,
    page_size: u32,
    has_more: bool,
    photos: Vec<PhotoItem>,
}

#[derive(Debug, Deserialize)]
struct AdminMapPhotoQuery {
    min_lng: f64,
    min_lat: f64,
    max_lng: f64,
    max_lat: f64,
    limit: Option<u32>,
    zoom: Option<f64>,
}

#[derive(Serialize)]
struct GeoPhotoItem {
    id: i64,
    file_name: String,
    file_size: i64,
    modified_ts: i64,
    path: String,
    media_type: String,
    duration_ms: Option<i64>,
    width: Option<i64>,
    height: Option<i64>,
    latitude: f64,
    longitude: f64,
}

#[derive(Serialize)]
struct GeoPhotoResponse {
    items: Vec<GeoPhotoItem>,
    total_in_bbox: usize,
    truncated: bool,
}

#[derive(Serialize)]
struct PhotoMetaResponse {
    media_type: String,                 // 媒体类型（image/video）
    file_name: String,                  // 文件名
    path: String,                       // 媒体路径
    file_size: i64,                     // 文件大小（字节）
    modified_ts: i64,                   // 文件修改时间（秒）
    duration_ms: Option<i64>,           // 视频时长（毫秒）
    width: Option<u32>,                 // 图片宽度
    height: Option<u32>,                // 图片高度
    video_codec: Option<String>,        // 视频编码
    audio_codec: Option<String>,        // 音频编码
    make: Option<String>,               // 相机品牌
    model: Option<String>,              // 相机型号
    lens_model: Option<String>,         // 镜头型号
    date_time_original: Option<String>, // 原始拍摄时间
    f_number: Option<String>,           // 光圈
    exposure_time: Option<String>,      // 曝光时间
    iso: Option<u32>,                   // ISO
    focal_length: Option<String>,       // 焦距
    orientation: Option<String>,        // 方向
    software: Option<String>,           // 软件信息
    latitude: Option<f64>,              // 纬度
    longitude: Option<f64>,             // 经度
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

#[derive(Debug, Deserialize)]
struct AdminPhotoMetaQuery {
    path: String,
    token: Option<String>,
}

#[derive(Debug, Deserialize)]
struct AdminTagListQuery {
    q: Option<String>,
    source: Option<String>, // manual/location
    limit: Option<u32>,
    offset: Option<u32>,
}

#[derive(Debug, Deserialize)]
struct AdminPhotoTagPath {
    id: i64,
}

#[derive(Debug, Deserialize)]
struct AdminPhotoTagDeletePath {
    id: i64,
    tag_id: i64,
}

#[derive(Debug, Deserialize)]
struct UpdateManualTagsRequest {
    tags: Vec<String>,
}

#[derive(Debug, Deserialize)]
struct BackupUploadQuery {
    relative_path: Option<String>,
    modified_ts: Option<i64>,
    album_name: Option<String>,
    file_name: Option<String>,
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

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum MediaKind {
    Image,
    Video,
}

impl MediaKind {
    fn as_str(self) -> &'static str {
        match self {
            MediaKind::Image => "image",
            MediaKind::Video => "video",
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
    user_id: i64,
    username: String,
    is_admin: bool,
    expires_at: i64,
}

#[derive(Serialize)]
struct HeicToolStatusResponse {
    available: bool,
    tools: Vec<String>,
}

#[derive(Serialize)]
struct BackupStatusResponse {
    backup_root: String,           // 当前用户备份目录
    total_uploads: i64,            // 成功上传文件数
    total_upload_bytes: i64,       // 成功上传字节总量
    indexed_photos: i64,           // 当前用户可见照片总数
    latest_upload_at: Option<i64>, // 最近一次成功上传时间
    last_error: Option<String>,    // 最近一次失败信息
}

#[derive(Serialize)]
struct BackupUploadResponse {
    path: String,         // 服务器落盘后的绝对路径
    file_name: String,    // 文件名
    file_size: i64,       // 文件大小
    modified_ts: i64,     // 修改时间（秒）
    content_hash: String, // 内容哈希（blake3）
    deduped: bool,        // 是否与现有内容去重
}

#[derive(Serialize)]
struct SystemDiskInfo {
    name: String,         // 磁盘名称
    mount_point: String,  // 挂载点
    file_system: String,  // 文件系统类型
    total_bytes: u64,     // 总容量（字节）
    available_bytes: u64, // 可用容量（字节）
    used_bytes: u64,      // 已用容量（字节）
}

#[derive(Serialize)]
struct SystemInfoResponse {
    hostname: String,                  // 主机名
    os_name: String,                   // 操作系统名称
    os_version: String,                // 操作系统版本
    kernel_version: String,            // 内核版本
    uptime_secs: u64,                  // 系统运行秒数
    cpu_cores: usize,                  // CPU 核心数
    cpu_usage_percent: f32,            // CPU 平均占用百分比
    total_memory_bytes: u64,           // 系统总内存（字节）
    used_memory_bytes: u64,            // 系统已用内存（字节）
    total_swap_bytes: u64,             // 系统总交换分区（字节）
    used_swap_bytes: u64,              // 系统已用交换分区（字节）
    process_memory_bytes: u64,         // 本程序常驻内存（字节）
    process_virtual_memory_bytes: u64, // 本程序虚拟内存（字节）
    process_cpu_usage_percent: f32,    // 本程序 CPU 占用百分比
    disks: Vec<SystemDiskInfo>,        // 磁盘信息列表
}

#[derive(Serialize)]
struct RootItem {
    id: i64,
    root_path: String,
    enabled: bool,
    updated_at: i64,
}

#[derive(Debug, Deserialize)]
struct RootCreateRequest {
    root_path: String,
}

#[derive(Serialize)]
struct ScanSettingResponse {
    enabled: bool,
    interval_secs: i64,
    next_scan_at: i64,
}

#[derive(Debug, Deserialize)]
struct ScanSettingUpdateRequest {
    enabled: Option<bool>,
    interval_secs: Option<i64>,
}

#[derive(Serialize)]
struct UserItem {
    id: i64,
    username: String,
    is_admin: bool,
    auto_scan_enabled: bool,
    scan_interval_secs: i64,
}

#[derive(Debug, Deserialize)]
struct UserCreateRequest {
    username: String,
    password: String,
    is_admin: Option<bool>,
}

#[derive(Debug, Deserialize)]
struct PasswordUpdateRequest {
    password: String,
}

#[derive(Clone, Copy)]
enum ScanJobTrigger {
    Manual, // 手动触发
    Auto,   // 定时触发
}

impl ScanJobTrigger {
    fn as_str(self) -> &'static str {
        match self {
            ScanJobTrigger::Manual => "manual",
            ScanJobTrigger::Auto => "auto",
        }
    }
}

#[derive(Clone, Serialize)]
struct ScanJobItem {
    job_id: String,                 // 任务 ID
    user_id: i64,                   // 任务所属用户
    trigger: String,                // 触发方式（manual/auto）
    status: String,                 // 任务状态（queued/running/success/failed）
    root_path: Option<String>,      // 指定扫描目录，None 表示按用户目录扫描
    queued_at: i64,                 // 排队时间
    started_at: Option<i64>,        // 开始时间
    finished_at: Option<i64>,       // 结束时间
    current_file: Option<String>,   // 当前扫描到的文件
    scanned_files: usize,           // 已扫描文件数（含非媒体）
    media_files: usize,             // 已识别媒体数
    indexed_files: usize,           // 新增索引文件数
    updated_files: usize,           // 更新索引文件数
    removed_files: usize,           // 删除索引文件数
    deduped_files: usize,           // 去重跳过文件数
    stop_requested: bool,           // 是否已请求停止
    stop_requested_at: Option<i64>, // 请求停止时间
    error_message: Option<String>,  // 失败错误信息
}

#[derive(Default)]
struct ScanRuntime {
    jobs: HashMap<String, ScanJobItem>, // 所有任务快照
    running_users: HashSet<i64>,        // 当前正在扫描的用户集合
}

#[derive(Clone, Serialize)]
struct GeoTagJobItem {
    job_id: String,                // 任务 ID
    user_id: i64,                  // 用户 ID
    status: String,                // 任务状态（queued/running/success/failed/stopped）
    queued_at: i64,                // 排队时间
    started_at: Option<i64>,       // 开始时间
    finished_at: Option<i64>,      // 完成时间
    total: usize,                  // 总待处理条目数
    processed: usize,              // 已处理条目数
    success: usize,                // 成功条目数
    failed: usize,                 // 失败条目数
    current_photo_id: Option<i64>, // 当前处理的照片 ID
    stop_requested: bool,          // 是否请求停止
    error_message: Option<String>, // 错误信息
}

#[derive(Default)]
struct GeoTagRuntime {
    jobs: HashMap<String, GeoTagJobItem>, // 任务快照
    running_users: HashSet<i64>,          // 当前执行中的用户集合
}

#[derive(Clone)]
struct GeocodeConfig {
    endpoint: String,      // 反查服务地址
    user_agent: String,    // 请求 User-Agent
    lang: String,          // 语言偏好
    timeout_secs: u64,     // 单次请求超时（秒）
    qps_delay_millis: u64, // 单次请求后休眠（限流）
    batch_size: usize,     // 单批处理上限
}

#[derive(Debug, Deserialize)]
struct ScanJobListQuery {
    limit: Option<u32>,
}

#[derive(Clone)]
struct ScanProgressSnapshot {
    current_file: Option<String>, // 当前扫描文件
    scanned_files: usize,         // 已扫描文件数
    media_files: usize,           // 已识别媒体数
    indexed_files: usize,         // 新增索引文件数
    updated_files: usize,         // 更新索引文件数
    removed_files: usize,         // 删除索引文件数
    deduped_files: usize,         // 去重跳过文件数
}

#[derive(Clone, Default)]
struct ScanExecutionStats {
    scanned_files: usize, // 扫描文件总数
    media_files: usize,   // 媒体文件总数
    indexed_files: usize, // 新增索引文件数
    updated_files: usize, // 更新索引文件数
    removed_files: usize, // 删除索引文件数
    deduped_files: usize, // 去重跳过文件数
    stopped: bool,        // 是否被用户中断
}

#[derive(Clone)]
struct GeoTagProgressSnapshot {
    processed: usize,              // 已处理条数
    success: usize,                // 成功条数
    failed: usize,                 // 失败条数
    current_photo_id: Option<i64>, // 当前处理的照片 ID
}

#[derive(Clone, Default)]
struct GeoTagExecutionStats {
    processed: usize, // 已处理条数
    success: usize,   // 成功条数
    failed: usize,    // 失败条数
    stopped: bool,    // 是否已停止
}

#[derive(Clone)]
struct MediaExtractInfo {
    media_type: String,          // 媒体类型（image/video）
    duration_ms: Option<i64>,    // 视频时长（毫秒）
    width: Option<i64>,          // 媒体宽度
    height: Option<i64>,         // 媒体高度
    video_codec: Option<String>, // 视频编码
    audio_codec: Option<String>, // 音频编码
    latitude: Option<f64>,       // 图片 GPS 纬度
    longitude: Option<f64>,      // 图片 GPS 经度
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    let db_path = std::env::var("PHOTO_DB_PATH").unwrap_or_else(|_| "./photo.db".to_string());
    let preview_cache_dir =
        std::env::var("PHOTO_PREVIEW_CACHE_DIR").unwrap_or_else(|_| "./preview_cache".to_string());
    let backup_root_dir =
        std::env::var("PHOTO_BACKUP_ROOT").unwrap_or_else(|_| "./backup_uploads".to_string());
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

    let default_root = std::env::var("PHOTO_ROOT_DIR").unwrap_or_else(|_| "./data".to_string());
    let admin_username = std::env::var("PHOTO_ADMIN_USER").unwrap_or_else(|_| "admin".to_string());
    let admin_password =
        std::env::var("PHOTO_ADMIN_PASS").unwrap_or_else(|_| "admin123".to_string());
    let public_username =
        std::env::var("PHOTO_PUBLIC_USER").unwrap_or_else(|_| "public".to_string());
    let public_password =
        std::env::var("PHOTO_PUBLIC_PASS").unwrap_or_else(|_| "public123".to_string());

    let scan_tick_secs = std::env::var("PHOTO_SCAN_TICK_SECS")
        .ok()
        .and_then(|value| value.parse::<u64>().ok())
        .filter(|value| *value > 0)
        .unwrap_or(30);
    let default_scan_interval_secs = std::env::var("PHOTO_SCAN_DEFAULT_INTERVAL_SECS")
        .ok()
        .and_then(|value| value.parse::<i64>().ok())
        .unwrap_or(900)
        .clamp(MIN_SCAN_INTERVAL_SECS, MAX_SCAN_INTERVAL_SECS);
    let geocode_endpoint = std::env::var("PHOTO_GEOCODE_ENDPOINT")
        .unwrap_or_else(|_| "https://nominatim.openstreetmap.org/reverse".to_string());
    let geocode_user_agent = std::env::var("PHOTO_GEOCODE_USER_AGENT")
        .unwrap_or_else(|_| "photo-app-mvp/1.0".to_string());
    let geocode_lang = std::env::var("PHOTO_GEOCODE_LANG").unwrap_or_else(|_| "zh-CN".to_string());
    let geocode_timeout_secs = std::env::var("PHOTO_GEOCODE_TIMEOUT_MS")
        .ok()
        .and_then(|value| value.parse::<u64>().ok())
        .map(|value| (value / 1000).max(1))
        .unwrap_or(5);
    let geocode_qps = std::env::var("PHOTO_GEOCODE_QPS")
        .ok()
        .and_then(|value| value.parse::<u64>().ok())
        .filter(|value| *value > 0)
        .unwrap_or(1);
    let geocode_delay_millis = (1000 / geocode_qps).max(1);
    let geocode_batch_size = std::env::var("PHOTO_GEOCODE_BACKFILL_BATCH")
        .ok()
        .and_then(|value| value.parse::<usize>().ok())
        .unwrap_or(200)
        .clamp(20, 1000);

    let db_path_buf = PathBuf::from(db_path);
    let preview_cache_dir_buf = resolve_absolute_path(&PathBuf::from(preview_cache_dir))?;
    let backup_root_dir_buf = resolve_absolute_path(&PathBuf::from(backup_root_dir))?;
    init_db(&db_path_buf)?;

    let bootstrap = ensure_bootstrap_users(
        &db_path_buf,
        &admin_username,
        &admin_password,
        &public_username,
        &public_password,
        &default_root,
        default_scan_interval_secs,
    )?;

    std::fs::create_dir_all(&preview_cache_dir_buf)?;
    std::fs::create_dir_all(&backup_root_dir_buf)?;

    let state = AppState {
        db_path: db_path_buf,
        preview_cache_dir: preview_cache_dir_buf,
        backup_root_dir: backup_root_dir_buf,
        preview_workers: Arc::new(Semaphore::new(preview_concurrency)),
        sessions: Arc::new(RwLock::new(HashMap::new())),
        token_seq: Arc::new(AtomicU64::new(1)),
        public_user_id: bootstrap.public_user_id,
        scan_tick_secs,
        scan_runtime: Arc::new(Mutex::new(ScanRuntime::default())),
        geo_tag_runtime: Arc::new(Mutex::new(GeoTagRuntime::default())),
        geocode_config: GeocodeConfig {
            endpoint: geocode_endpoint,
            user_agent: geocode_user_agent,
            lang: geocode_lang,
            timeout_secs: geocode_timeout_secs,
            qps_delay_millis: geocode_delay_millis,
            batch_size: geocode_batch_size,
        },
    };

    let scheduler_state = state.clone();
    tokio::spawn(async move {
        auto_scan_loop(scheduler_state).await;
    });
    let geo_scheduler_state = state.clone();
    tokio::spawn(async move {
        auto_geo_tag_loop(geo_scheduler_state).await;
    });

    let app = Router::new()
        .route("/", get(admin_index))
        .route("/admin", get(admin_index))
        .route("/admin/", get(admin_index))
        .route("/admin/*path", get(admin_spa_fallback))
        .route("/assets/*path", get(web_asset))
        .route("/health", get(health))
        .route("/api/v1/scan", post(scan_photos))
        .route("/api/v1/media", get(list_photos))
        .route("/api/v1/raw", get(get_raw_photo))
        .route("/api/v1/admin/login", post(admin_login))
        .route("/api/v1/admin/me", get(admin_me))
        .route("/api/v1/admin/heic-tools", get(admin_heic_tools))
        .route("/api/v1/admin/backup/status", get(admin_backup_status))
        .route(
            "/api/v1/admin/backup/upload",
            post(admin_backup_upload).layer(DefaultBodyLimit::max(512 * 1024 * 1024)),
        )
        .route("/api/v1/admin/system-info", get(admin_system_info))
        .route("/api/v1/admin/scan", post(admin_scan_photos))
        .route("/api/v1/admin/scan-jobs", get(admin_list_scan_jobs))
        .route("/api/v1/admin/scan-jobs/:id", get(admin_get_scan_job))
        .route(
            "/api/v1/admin/scan-jobs/:id/stop",
            post(admin_stop_scan_job),
        )
        .route("/api/v1/admin/media", get(admin_list_photos))
        .route("/api/v1/admin/photos", get(admin_list_photos))
        .route("/api/v1/admin/media-index", get(admin_list_photos_index))
        .route("/api/v1/admin/media-window", get(admin_list_photos_window))
        .route("/api/v1/admin/media-day-index", get(admin_photos_day_index))
        .route("/api/v1/admin/media-timeline", get(admin_photos_timeline))
        .route("/api/v1/admin/media-map", get(admin_list_map_photos))
        .route("/api/v1/admin/tags", get(admin_list_tags))
        .route("/api/v1/admin/media/:id/tags", get(admin_get_photo_tags))
        .route(
            "/api/v1/admin/media/:id/tags/manual",
            put(admin_update_photo_manual_tags),
        )
        .route(
            "/api/v1/admin/media/:id/tags/manual/:tag_id",
            delete(admin_delete_photo_manual_tag),
        )
        .route(
            "/api/v1/admin/tags/location/backfill",
            post(admin_start_location_backfill),
        )
        .route(
            "/api/v1/admin/tags/location/job/current",
            get(admin_get_current_location_job),
        )
        .route(
            "/api/v1/admin/tags/location/job/stop",
            post(admin_stop_current_location_job),
        )
        .route("/api/v1/admin/albums/roots", get(admin_list_album_roots))
        .route("/api/v1/admin/albums/folder", get(admin_get_album_folder))
        .route("/api/v1/admin/raw", get(admin_get_raw_photo))
        .route("/api/v1/admin/preview", get(admin_get_preview_photo))
        .route("/api/v1/admin/media-meta", get(admin_get_photo_meta))
        .route(
            "/api/v1/admin/roots",
            get(admin_list_roots).post(admin_add_root),
        )
        .route("/api/v1/admin/roots/:id", delete(admin_delete_root))
        .route(
            "/api/v1/admin/scan-settings",
            get(admin_get_scan_settings).put(admin_update_scan_settings),
        )
        .route(
            "/api/v1/admin/users",
            get(admin_list_users).post(admin_create_user),
        )
        .route("/api/v1/admin/users/:id", delete(admin_delete_user))
        .route(
            "/api/v1/admin/users/:id/password",
            put(admin_update_user_password),
        )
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

async fn auto_scan_loop(state: AppState) {
    loop {
        tokio::time::sleep(Duration::from_secs(state.scan_tick_secs)).await;

        let due_users = match claim_due_scan_users(state.db_path.clone()).await {
            Ok(value) => value,
            Err(error) => {
                eprintln!("定时扫描获取任务失败: {error}");
                continue;
            }
        };

        for user_id in due_users {
            if let Err(error) =
                start_scan_job_for_user(&state, user_id, None, ScanJobTrigger::Auto).await
            {
                if error.0 != StatusCode::CONFLICT {
                    eprintln!("定时扫描用户 {user_id} 失败: {}", error.1);
                }
            }
        }
    }
}

async fn auto_geo_tag_loop(state: AppState) {
    loop {
        tokio::time::sleep(Duration::from_secs(GEO_TAG_TASK_TICK_SECS)).await;

        let due_users = match collect_users_with_pending_geo_tasks(state.db_path.clone()).await {
            Ok(value) => value,
            Err(error) => {
                eprintln!("地名标签任务调度失败: {error}");
                continue;
            }
        };

        for user_id in due_users {
            let _ = start_geo_tag_job_for_user(&state, user_id);
        }
    }
}

async fn claim_due_scan_users(db_path: PathBuf) -> Result<Vec<i64>, String> {
    tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path).map_err(|e| e.to_string())?;
        let now = now_ts();
        let tx = conn.unchecked_transaction().map_err(|e| e.to_string())?;

        let mut stmt = tx
            .prepare(
                "SELECT id, scan_interval_secs
                 FROM users
                 WHERE auto_scan_enabled = 1
                   AND next_scan_at <= ?1
                   AND EXISTS(
                     SELECT 1 FROM user_roots r
                     WHERE r.user_id = users.id AND r.enabled = 1
                   )",
            )
            .map_err(|e| e.to_string())?;

        let rows = stmt
            .query_map(params![now], |row| {
                let user_id: i64 = row.get(0)?;
                let interval: i64 = row.get(1)?;
                Ok((user_id, interval))
            })
            .map_err(|e| e.to_string())?;

        let mut user_ids = Vec::new();
        for row in rows {
            let (user_id, interval) = row.map_err(|e| e.to_string())?;
            let next_scan_at = now + interval.clamp(MIN_SCAN_INTERVAL_SECS, MAX_SCAN_INTERVAL_SECS);
            tx.execute(
                "UPDATE users SET next_scan_at = ?1 WHERE id = ?2",
                params![next_scan_at, user_id],
            )
            .map_err(|e| e.to_string())?;
            user_ids.push(user_id);
        }
        drop(stmt);

        tx.commit().map_err(|e| e.to_string())?;
        Ok::<Vec<i64>, String>(user_ids)
    })
    .await
    .map_err(|e| format!("定时任务线程失败: {e}"))?
}

async fn collect_users_with_pending_geo_tasks(db_path: PathBuf) -> Result<Vec<i64>, String> {
    tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path).map_err(|e| e.to_string())?;
        let now = now_ts();
        let mut stmt = conn
            .prepare(
                "SELECT DISTINCT user_id
                 FROM geo_tag_tasks
                 WHERE status IN ('pending', 'failed')
                   AND next_retry_at <= ?1
                 ORDER BY user_id ASC",
            )
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map(params![now], |row| row.get::<_, i64>(0))
            .map_err(|e| e.to_string())?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row.map_err(|e| e.to_string())?);
        }
        Ok::<Vec<i64>, String>(out)
    })
    .await
    .map_err(|e| format!("地名标签线程失败: {e}"))?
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
    let result = run_scan_for_user(&state, state.public_user_id, req.root_path).await?;
    Ok(Json(result))
}

async fn list_photos(
    State(state): State<AppState>,
    Query(query): Query<PhotoListQuery>,
) -> Result<Json<PhotoListResponse>, (StatusCode, String)> {
    let result = list_photos_core(&state, state.public_user_id, query).await?;
    Ok(Json(result))
}

async fn get_raw_photo(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<RawPhotoQuery>,
) -> Result<Response, (StatusCode, String)> {
    read_raw_photo(&state, state.public_user_id, &headers, &query.path).await
}

async fn admin_login(
    State(state): State<AppState>,
    Json(req): Json<AdminLoginRequest>,
) -> Result<Json<AdminLoginResponse>, (StatusCode, String)> {
    let username = req.username.trim();
    if username.is_empty() {
        return Err((StatusCode::BAD_REQUEST, "用户名不能为空".to_string()));
    }

    let db_path = state.db_path.clone();
    let username_for_db = username.to_string();
    let user = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let mut stmt = conn.prepare(
            "SELECT id, username, password_hash, is_admin
             FROM users
             WHERE username = ?1",
        )?;
        let row = stmt
            .query_row(params![username_for_db], |row| {
                Ok((
                    row.get::<_, i64>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, String>(2)?,
                    row.get::<_, i64>(3)? == 1,
                ))
            })
            .optional()?;
        Ok::<Option<(i64, String, String, bool)>, anyhow::Error>(row)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("登录任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询用户失败: {e}"),
        )
    })?
    .ok_or((StatusCode::UNAUTHORIZED, "用户名或密码错误".to_string()))?;

    let pass_ok = verify_password(&req.password, &user.2).map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("密码验证失败: {e}"),
        )
    })?;
    if !pass_ok {
        return Err((StatusCode::UNAUTHORIZED, "用户名或密码错误".to_string()));
    }

    let expires_at = now_ts() + SESSION_TTL_SECS;
    let token = generate_token(&state, &user.1);

    let mut sessions = state.sessions.write().await;
    sessions.insert(
        token.clone(),
        SessionInfo {
            user_id: user.0,
            username: user.1,
            is_admin: user.3,
            expires_at,
        },
    );

    Ok(Json(AdminLoginResponse { token, expires_at }))
}

async fn admin_me(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<AdminMeResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    Ok(Json(AdminMeResponse {
        user_id: session.user_id,
        username: session.username,
        is_admin: session.is_admin,
        expires_at: session.expires_at,
    }))
}

async fn admin_heic_tools(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<HeicToolStatusResponse>, (StatusCode, String)> {
    require_login(&headers, &state).await?;
    let tools = available_preview_tools();
    Ok(Json(HeicToolStatusResponse {
        // 兼容历史语义：available 表示图片缩略图工具可用（vipsthumbnail）。
        available: tools.iter().any(|tool| tool == "vipsthumbnail"),
        tools,
    }))
}

async fn admin_backup_status(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<BackupStatusResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let db_path = state.db_path.clone();
    let backup_root = state
        .backup_root_dir
        .join(format!("user-{}", session.user_id))
        .to_string_lossy()
        .to_string();
    let user_id = session.user_id;

    let status = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;

        let (total_uploads, total_upload_bytes, latest_upload_at): (i64, i64, Option<i64>) = conn
            .query_row(
            "SELECT
                     COUNT(1),
                     COALESCE(SUM(file_size), 0),
                     MAX(created_at)
                 FROM backup_uploads
                 WHERE user_id = ?1 AND status = 'success'",
            params![user_id],
            |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
        )?;

        let indexed_photos: i64 = conn.query_row(
            "SELECT COUNT(1) FROM photos WHERE user_id = ?1",
            params![user_id],
            |row| row.get(0),
        )?;

        let last_error: Option<String> = conn
            .query_row(
                "SELECT error_message
                 FROM backup_uploads
                 WHERE user_id = ?1 AND status = 'failed'
                 ORDER BY id DESC
                 LIMIT 1",
                params![user_id],
                |row| row.get(0),
            )
            .optional()?;

        Ok::<BackupStatusResponse, anyhow::Error>(BackupStatusResponse {
            backup_root,
            total_uploads,
            total_upload_bytes,
            indexed_photos,
            latest_upload_at,
            last_error,
        })
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取备份状态任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取备份状态失败: {e}"),
        )
    })?;

    Ok(Json(status))
}

async fn admin_backup_upload(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<BackupUploadQuery>,
    body: Bytes,
) -> Result<Json<BackupUploadResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    if body.is_empty() {
        return Err((
            StatusCode::BAD_REQUEST,
            "请求体为空，缺少文件内容".to_string(),
        ));
    }
    let modified_ts_override = normalize_modified_ts_override(query.modified_ts)?;

    let header_file_name = headers
        .get("x-file-name")
        .and_then(|value| value.to_str().ok())
        .map(|value| value.to_string());
    let requested_name = query
        .file_name
        .as_deref()
        .or(header_file_name.as_deref())
        .unwrap_or("upload.bin");
    let relative_path = build_upload_relative_path(
        query.relative_path.as_deref(),
        query.album_name.as_deref(),
        requested_name,
    )
    .map_err(|err| (StatusCode::BAD_REQUEST, err))?;

    let user_root = state
        .backup_root_dir
        .join(format!("user-{}", session.user_id));
    let final_path = user_root.join(&relative_path);
    if let Some(parent) = final_path.parent() {
        tokio::fs::create_dir_all(parent).await.map_err(|error| {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("创建上传目录失败: {error}"),
            )
        })?;
    }
    if final_path.exists() {
        let _ = tokio::fs::remove_file(&final_path).await;
    }
    tokio::fs::write(&final_path, &body)
        .await
        .map_err(|error| {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("写入上传文件失败: {error}"),
            )
        })?;

    let db_path = state.db_path.clone();
    let relative_path_text = relative_path.to_string_lossy().to_string();
    let album_name_for_ingest = query
        .album_name
        .as_deref()
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .map(|value| value.to_string());
    let ingest = tokio::task::spawn_blocking(move || {
        ingest_uploaded_photo(
            &db_path,
            session.user_id,
            &final_path,
            &relative_path_text,
            album_name_for_ingest.as_deref(),
            modified_ts_override,
        )
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("上传入库任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("上传入库失败: {e}"),
        )
    })?;

    Ok(Json(BackupUploadResponse {
        path: ingest.path,
        file_name: ingest.file_name,
        file_size: ingest.file_size,
        modified_ts: ingest.modified_ts,
        content_hash: ingest.content_hash,
        deduped: ingest.deduped,
    }))
}

async fn admin_system_info(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<SystemInfoResponse>, (StatusCode, String)> {
    require_login(&headers, &state).await?;

    let info = tokio::task::spawn_blocking(collect_system_info)
        .await
        .map_err(|e| {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("读取系统信息任务失败: {e}"),
            )
        })?
        .map_err(|e| {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("读取系统信息失败: {e}"),
            )
        })?;

    Ok(Json(info))
}

async fn admin_scan_photos(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<ScanRequest>,
) -> Result<Json<ScanJobItem>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let job = start_scan_job_for_user(
        &state,
        session.user_id,
        req.root_path,
        ScanJobTrigger::Manual,
    )
    .await?;
    Ok(Json(job))
}

async fn admin_list_scan_jobs(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<ScanJobListQuery>,
) -> Result<Json<Vec<ScanJobItem>>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let limit = query.limit.unwrap_or(20).clamp(1, 100) as usize;

    let jobs = with_scan_runtime(&state, |runtime| {
        let mut rows = runtime
            .jobs
            .values()
            .filter(|job| job.user_id == session.user_id)
            .cloned()
            .collect::<Vec<_>>();
        rows.sort_by(|a, b| b.queued_at.cmp(&a.queued_at));
        rows.truncate(limit);
        rows
    });

    Ok(Json(jobs))
}

async fn admin_get_scan_job(
    State(state): State<AppState>,
    headers: HeaderMap,
    AxumPath(id): AxumPath<String>,
) -> Result<Json<ScanJobItem>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;

    let item = with_scan_runtime(&state, |runtime| runtime.jobs.get(&id).cloned())
        .ok_or((StatusCode::NOT_FOUND, "扫描任务不存在".to_string()))?;

    if item.user_id != session.user_id {
        return Err((StatusCode::FORBIDDEN, "无权访问该扫描任务".to_string()));
    }

    Ok(Json(item))
}

async fn admin_stop_scan_job(
    State(state): State<AppState>,
    headers: HeaderMap,
    AxumPath(id): AxumPath<String>,
) -> Result<Json<ScanJobItem>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let now = now_ts();

    let updated = with_scan_runtime(&state, |runtime| {
        let item = runtime.jobs.get_mut(&id);
        match item {
            None => Err((StatusCode::NOT_FOUND, "扫描任务不存在".to_string())),
            Some(item) => {
                if item.user_id != session.user_id {
                    return Err((StatusCode::FORBIDDEN, "无权停止该扫描任务".to_string()));
                }
                if item.status == "queued" || item.status == "running" {
                    item.stop_requested = true;
                    if item.stop_requested_at.is_none() {
                        item.stop_requested_at = Some(now);
                    }
                }
                Ok(item.clone())
            }
        }
    });
    let item = updated?;

    Ok(Json(item))
}

async fn admin_list_photos(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<PhotoListQuery>,
) -> Result<Json<PhotoListResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let result = list_photos_core(&state, session.user_id, query).await?;
    Ok(Json(result))
}

async fn admin_list_photos_index(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<PhotoIndexQuery>,
) -> Result<Json<PhotoIndexResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let result = list_photos_index_core(&state, session.user_id, query).await?;
    Ok(Json(result))
}

async fn admin_list_photos_window(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<PhotoWindowQuery>,
) -> Result<Json<PhotoWindowResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let result = list_photos_window_core(&state, session.user_id, query).await?;
    Ok(Json(result))
}

async fn admin_photos_timeline(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<PhotoTimelineQuery>,
) -> Result<Json<PhotoTimelineResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let mode = query.mode.unwrap_or_else(|| "day".to_string());
    if mode != "day" {
        return Err((
            StatusCode::BAD_REQUEST,
            "暂不支持该时间轴粒度，仅支持 day".to_string(),
        ));
    }

    let response = list_photos_day_index_core(&state, session.user_id).await?;

    Ok(Json(response))
}

async fn admin_photos_day_index(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<PhotoTimelineResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let response = list_photos_day_index_core(&state, session.user_id).await?;
    Ok(Json(response))
}

async fn admin_list_map_photos(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<AdminMapPhotoQuery>,
) -> Result<Json<GeoPhotoResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let _zoom = query.zoom.unwrap_or(0.0);
    let limit = query.limit.unwrap_or(2000).clamp(1, 5000) as i64;

    if !query.min_lng.is_finite()
        || !query.max_lng.is_finite()
        || !query.min_lat.is_finite()
        || !query.max_lat.is_finite()
    {
        return Err((StatusCode::BAD_REQUEST, "地图范围参数无效".to_string()));
    }
    if query.min_lng < -180.0
        || query.max_lng > 180.0
        || query.min_lat < -90.0
        || query.max_lat > 90.0
    {
        return Err((
            StatusCode::BAD_REQUEST,
            "地图范围超出经纬度边界".to_string(),
        ));
    }
    if query.min_lng > query.max_lng || query.min_lat > query.max_lat {
        return Err((
            StatusCode::BAD_REQUEST,
            "地图范围最小值不能大于最大值".to_string(),
        ));
    }

    let db_path = state.db_path.clone();
    let user_id = session.user_id;
    let min_lng = query.min_lng;
    let max_lng = query.max_lng;
    let min_lat = query.min_lat;
    let max_lat = query.max_lat;
    let result = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;

        let total_in_bbox: i64 = conn.query_row(
            "SELECT COUNT(1)
             FROM photos
             WHERE user_id = ?1
               AND latitude IS NOT NULL
               AND longitude IS NOT NULL
               AND latitude BETWEEN ?2 AND ?3
               AND longitude BETWEEN ?4 AND ?5",
            params![user_id, min_lat, max_lat, min_lng, max_lng],
            |row| row.get(0),
        )?;

        let mut stmt = conn.prepare(
            "SELECT id, file_name, file_size, modified_ts, path, media_type, duration_ms, width, height, latitude, longitude
             FROM photos
             WHERE user_id = ?1
               AND latitude IS NOT NULL
               AND longitude IS NOT NULL
               AND latitude BETWEEN ?2 AND ?3
               AND longitude BETWEEN ?4 AND ?5
             ORDER BY modified_ts DESC, id DESC
             LIMIT ?6",
        )?;

        let rows = stmt.query_map(
            params![user_id, min_lat, max_lat, min_lng, max_lng, limit],
            |row| {
                Ok(GeoPhotoItem {
                    id: row.get(0)?,
                    file_name: row.get(1)?,
                    file_size: row.get(2)?,
                    modified_ts: row.get(3)?,
                    path: row.get(4)?,
                    media_type: row.get(5)?,
                    duration_ms: row.get(6)?,
                    width: row.get(7)?,
                    height: row.get(8)?,
                    latitude: row.get(9)?,
                    longitude: row.get(10)?,
                })
            },
        )?;

        let mut items = Vec::new();
        for row in rows {
            items.push(row?);
        }
        Ok::<GeoPhotoResponse, anyhow::Error>(GeoPhotoResponse {
            truncated: total_in_bbox > items.len() as i64,
            total_in_bbox: total_in_bbox as usize,
            items,
        })
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询地图点位任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询地图点位失败: {e}"),
        )
    })?;

    Ok(Json(result))
}

async fn admin_list_tags(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<AdminTagListQuery>,
) -> Result<Json<Vec<TagItem>>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let db_path = state.db_path.clone();
    let limit = query.limit.unwrap_or(100).clamp(1, 500) as i64;
    let offset = query.offset.unwrap_or(0) as i64;
    let source_filter = query
        .source
        .map(|value| value.trim().to_ascii_lowercase())
        .filter(|value| !value.is_empty());
    if let Some(source) = source_filter.as_deref() {
        if source != "manual" && source != "location" {
            return Err((
                StatusCode::BAD_REQUEST,
                "source 仅支持 manual 或 location".to_string(),
            ));
        }
    }
    let q_filter = query
        .q
        .and_then(|value| normalize_tag_name(&value))
        .unwrap_or_default();

    let tags = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let like_pattern = if q_filter.is_empty() {
            None
        } else {
            Some(format!("%{}%", escape_sqlite_like_pattern(&q_filter)))
        };
        let mut stmt = conn.prepare(
            "SELECT id, name, source
             FROM tags
             WHERE user_id = ?1
               AND (?2 IS NULL OR source = ?2)
               AND (?3 IS NULL OR name_norm LIKE ?3 ESCAPE '\\')
             ORDER BY updated_at DESC, id DESC
             LIMIT ?4 OFFSET ?5",
        )?;
        let rows = stmt.query_map(
            params![
                session.user_id,
                source_filter.as_deref(),
                like_pattern.as_deref(),
                limit,
                offset
            ],
            |row| {
                Ok(TagItem {
                    id: row.get(0)?,
                    name: row.get(1)?,
                    source: row.get(2)?,
                })
            },
        )?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok::<Vec<TagItem>, anyhow::Error>(out)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取标签任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取标签失败: {e}"),
        )
    })?;

    Ok(Json(tags))
}

async fn admin_get_photo_tags(
    State(state): State<AppState>,
    headers: HeaderMap,
    AxumPath(path): AxumPath<AdminPhotoTagPath>,
) -> Result<Json<Vec<TagItem>>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let db_path = state.db_path.clone();
    let tags = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        fetch_photo_tags_by_photo_id(&conn, session.user_id, path.id)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取照片标签任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        let message = e.to_string();
        if message.contains("照片不存在") {
            (StatusCode::NOT_FOUND, message)
        } else {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("读取照片标签失败: {message}"),
            )
        }
    })?;
    Ok(Json(tags))
}

async fn admin_update_photo_manual_tags(
    State(state): State<AppState>,
    headers: HeaderMap,
    AxumPath(path): AxumPath<AdminPhotoTagPath>,
    Json(req): Json<UpdateManualTagsRequest>,
) -> Result<Json<Vec<TagItem>>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let db_path = state.db_path.clone();
    let tags = req.tags;
    let updated = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        update_manual_tags_for_photo_id(&conn, session.user_id, path.id, &tags)?;
        fetch_photo_tags_by_photo_id(&conn, session.user_id, path.id)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("更新手动标签任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        let message = e.to_string();
        if message.contains("照片不存在") {
            (StatusCode::NOT_FOUND, message)
        } else {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("更新手动标签失败: {message}"),
            )
        }
    })?;
    Ok(Json(updated))
}

async fn admin_delete_photo_manual_tag(
    State(state): State<AppState>,
    headers: HeaderMap,
    AxumPath(path): AxumPath<AdminPhotoTagDeletePath>,
) -> Result<Json<Vec<TagItem>>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let db_path = state.db_path.clone();
    let tags = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        delete_manual_tag_for_photo_id(&conn, session.user_id, path.id, path.tag_id)?;
        fetch_photo_tags_by_photo_id(&conn, session.user_id, path.id)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("删除手动标签任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        let message = e.to_string();
        if message.contains("照片不存在") {
            (StatusCode::NOT_FOUND, message)
        } else {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("删除手动标签失败: {message}"),
            )
        }
    })?;
    Ok(Json(tags))
}

async fn admin_start_location_backfill(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<GeoTagJobItem>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let job = start_geo_tag_job_for_user(&state, session.user_id)?;
    Ok(Json(job))
}

async fn admin_get_current_location_job(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<GeoTagJobItem>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let item = with_geo_tag_runtime(&state, |runtime| {
        runtime
            .jobs
            .values()
            .filter(|job| job.user_id == session.user_id)
            .filter(|job| is_geo_tag_job_active(job))
            .max_by_key(|job| job.queued_at)
            .cloned()
    })
    .ok_or((
        StatusCode::NOT_FOUND,
        "当前没有运行中的地名标签任务".to_string(),
    ))?;
    Ok(Json(item))
}

async fn admin_stop_current_location_job(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<GeoTagJobItem>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let updated = with_geo_tag_runtime(&state, |runtime| {
        let target_id = runtime
            .jobs
            .iter()
            .filter(|(_, job)| job.user_id == session.user_id)
            .filter(|(_, job)| is_geo_tag_job_active(job))
            .max_by_key(|(_, job)| job.queued_at)
            .map(|(id, _)| id.clone());
        let Some(job_id) = target_id else {
            return Err((
                StatusCode::NOT_FOUND,
                "当前没有运行中的地名标签任务".to_string(),
            ));
        };
        let Some(item) = runtime.jobs.get_mut(&job_id) else {
            return Err((StatusCode::NOT_FOUND, "地名标签任务不存在".to_string()));
        };
        item.stop_requested = true;
        Ok(item.clone())
    })?;
    Ok(Json(updated))
}

async fn admin_list_album_roots(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<Vec<AlbumRootItem>>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let db_path = state.db_path.clone();

    let roots = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let mut stmt = conn.prepare(
            "SELECT id, root_path
             FROM user_roots
             WHERE user_id = ?1 AND enabled = 1
             ORDER BY id ASC",
        )?;

        let rows = stmt.query_map(params![session.user_id], |row| {
            Ok(AlbumRootItem {
                id: row.get(0)?,
                root_path: row.get(1)?,
            })
        })?;

        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok::<Vec<AlbumRootItem>, anyhow::Error>(out)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询相册根目录任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询相册根目录失败: {e}"),
        )
    })?;

    Ok(Json(roots))
}

async fn admin_get_album_folder(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<AlbumFolderQuery>,
) -> Result<Json<AlbumFolderResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let page = query.page.unwrap_or(1).max(1);
    let page_size = query.page_size.unwrap_or(60).clamp(1, 200);
    let folder_rel_path = normalize_album_relative_folder(query.folder.as_deref())?;

    let db_path = state.db_path.clone();
    let user_id = session.user_id;
    let root_id = query.root_id;

    let response = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;

        let root_path_text: Option<String> = conn
            .query_row(
                "SELECT root_path
                 FROM user_roots
                 WHERE id = ?1 AND user_id = ?2 AND enabled = 1",
                params![root_id, user_id],
                |row| row.get(0),
            )
            .optional()?;
        let root_path_text = root_path_text.ok_or_else(|| anyhow!("根目录不存在或未启用"))?;

        let root_path = PathBuf::from(&root_path_text);
        let folder_text = pathbuf_to_relative_text(&folder_rel_path);
        let current_abs = if folder_rel_path.as_os_str().is_empty() {
            root_path.clone()
        } else {
            root_path.join(&folder_rel_path)
        };
        let current_abs_text = current_abs.to_string_lossy().to_string();
        let like_prefix = format!(
            "{}/%",
            escape_sqlite_like_pattern(current_abs_text.trim_end_matches('/'))
        );

        let mut stmt = conn.prepare(
            "SELECT id, path, file_name, file_size, modified_ts, media_type, duration_ms, width, height
             FROM photo_sources
             WHERE user_id = ?1
               AND root_id = ?2
               AND (path = ?3 OR path LIKE ?4 ESCAPE '\\')
             ORDER BY modified_ts DESC, id DESC",
        )?;

        let rows = stmt.query_map(
            params![user_id, root_id, current_abs_text, like_prefix],
            |row| {
                Ok((
                    row.get::<_, i64>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, String>(2)?,
                    row.get::<_, i64>(3)?,
                    row.get::<_, i64>(4)?,
                    row.get::<_, String>(5)?,
                    row.get::<_, Option<i64>>(6)?,
                    row.get::<_, Option<i64>>(7)?,
                    row.get::<_, Option<i64>>(8)?,
                ))
            },
        )?;

        #[derive(Clone)]
        struct FolderAcc {
            name: String,
            relative_path: String,
            photo_count: usize,
            latest_modified_ts: i64,
            cover_path: Option<String>,
        }

        let mut child_map = HashMap::<String, FolderAcc>::new();
        let mut direct_photos = Vec::<PhotoItem>::new();

        for row in rows {
            let (id, path, file_name, file_size, modified_ts, media_type, duration_ms, width, height) = row?;
            let photo_path = PathBuf::from(&path);
            let rel_to_current = match photo_path.strip_prefix(&current_abs) {
                Ok(value) => value,
                Err(_) => continue,
            };
            let components = rel_to_current
                .components()
                .filter_map(|component| match component {
                    std::path::Component::Normal(seg) => Some(seg.to_string_lossy().to_string()),
                    _ => None,
                })
                .collect::<Vec<_>>();
            if components.is_empty() {
                continue;
            }

            if components.len() == 1 {
                direct_photos.push(PhotoItem {
                    id,
                    file_name,
                    file_size,
                    modified_ts,
                    path,
                    media_type,
                    duration_ms,
                    width,
                    height,
                    tags: Vec::new(),
                    location_label: None,
                });
            } else {
                let child_name = components[0].clone();
                let child_relative_path = if folder_rel_path.as_os_str().is_empty() {
                    child_name.clone()
                } else {
                    format!("{folder_text}/{child_name}")
                };
                let entry = child_map
                    .entry(child_relative_path.clone())
                    .or_insert(FolderAcc {
                        name: child_name,
                        relative_path: child_relative_path,
                        photo_count: 0,
                        latest_modified_ts: i64::MIN,
                        cover_path: None,
                    });
                entry.photo_count += 1;
                if modified_ts >= entry.latest_modified_ts {
                    entry.latest_modified_ts = modified_ts;
                    entry.cover_path = Some(path);
                }
            }
        }

        let mut children = child_map
            .into_values()
            .map(|value| AlbumChildFolderItem {
                name: value.name,
                relative_path: value.relative_path,
                photo_count: value.photo_count,
                cover_path: value.cover_path,
            })
            .collect::<Vec<_>>();
        children.sort_by(|a, b| a.name.cmp(&b.name));

        direct_photos.sort_by(|a, b| b.modified_ts.cmp(&a.modified_ts).then(b.id.cmp(&a.id)));

        let offset = ((page - 1) * page_size) as usize;
        let page_size_usize = page_size as usize;
        let total = direct_photos.len();
        let has_more = offset.saturating_add(page_size_usize) < total;
        let photos = if offset >= total {
            Vec::new()
        } else {
            let end = (offset + page_size_usize).min(total);
            direct_photos[offset..end].to_vec()
        };

        let parent_folder = if folder_rel_path.as_os_str().is_empty() {
            None
        } else {
            Some(pathbuf_to_relative_text(
                folder_rel_path.parent().unwrap_or_else(|| Path::new("")),
            ))
        };

        let mut breadcrumbs = vec![AlbumBreadcrumbItem {
            name: "根目录".to_string(),
            relative_path: "".to_string(),
        }];
        let mut acc = PathBuf::new();
        for component in folder_rel_path.components() {
            let std::path::Component::Normal(seg) = component else {
                continue;
            };
            acc.push(seg);
            breadcrumbs.push(AlbumBreadcrumbItem {
                name: seg.to_string_lossy().to_string(),
                relative_path: pathbuf_to_relative_text(&acc),
            });
        }

        Ok::<AlbumFolderResponse, anyhow::Error>(AlbumFolderResponse {
            root_id,
            root_path: root_path_text,
            folder: folder_text,
            parent_folder,
            breadcrumbs,
            children,
            page,
            page_size,
            has_more,
            photos,
        })
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取相册目录任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        let msg = e.to_string();
        if msg.contains("根目录不存在或未启用") {
            (StatusCode::NOT_FOUND, msg)
        } else {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("读取相册目录失败: {msg}"),
            )
        }
    })?;

    Ok(Json(response))
}

async fn admin_get_raw_photo(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<AdminRawPhotoQuery>,
) -> Result<Response, (StatusCode, String)> {
    let session =
        require_login_with_optional_token(&headers, query.token.as_deref(), &state).await?;
    read_raw_photo(&state, session.user_id, &headers, &query.path).await
}

async fn admin_get_preview_photo(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<AdminPreviewPhotoQuery>,
) -> Result<Response, (StatusCode, String)> {
    let session =
        require_login_with_optional_token(&headers, query.token.as_deref(), &state).await?;
    let size = PreviewSize::from_query(query.size.as_deref());
    read_preview_photo(&state, session.user_id, &headers, &query.path, size).await
}

async fn admin_get_photo_meta(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<AdminPhotoMetaQuery>,
) -> Result<Json<PhotoMetaResponse>, (StatusCode, String)> {
    let session =
        require_login_with_optional_token(&headers, query.token.as_deref(), &state).await?;
    let canonical_file = resolve_indexed_photo_path(&state, session.user_id, &query.path).await?;

    let response = tokio::task::spawn_blocking(move || {
        let metadata = std::fs::metadata(&canonical_file)?;
        let media_kind =
            detect_media_kind(&canonical_file).ok_or_else(|| anyhow!("不支持的媒体格式"))?;
        let file_name = canonical_file
            .file_name()
            .and_then(|name| name.to_str())
            .unwrap_or_default()
            .to_string();
        let modified_ts = metadata
            .modified()
            .ok()
            .and_then(|value| value.duration_since(UNIX_EPOCH).ok())
            .map(|value| value.as_secs() as i64)
            .unwrap_or(0);
        let file_size = metadata.len() as i64;
        let mut duration_ms: Option<i64> = None;
        let mut video_codec: Option<String> = None;
        let mut audio_codec: Option<String> = None;

        let mut width: Option<u32> = None;
        let mut height: Option<u32> = None;
        let mut make: Option<String> = None;
        let mut model: Option<String> = None;
        let mut lens_model: Option<String> = None;
        let mut date_time_original: Option<String> = None;
        let mut f_number: Option<String> = None;
        let mut exposure_time: Option<String> = None;
        let mut iso: Option<u32> = None;
        let mut focal_length: Option<String> = None;
        let mut orientation: Option<String> = None;
        let mut software: Option<String> = None;
        let mut latitude: Option<f64> = None;
        let mut longitude: Option<f64> = None;

        match media_kind {
            MediaKind::Image => {
                if let Ok(file) = std::fs::File::open(&canonical_file) {
                    let mut reader = BufReader::new(file);
                    if let Ok(exif) = exif::Reader::new().read_from_container(&mut reader) {
                        width = exif_u32(&exif, exif::Tag::PixelXDimension)
                            .or_else(|| exif_u32(&exif, exif::Tag::ImageWidth));
                        height = exif_u32(&exif, exif::Tag::PixelYDimension)
                            .or_else(|| exif_u32(&exif, exif::Tag::ImageLength));
                        make = exif_text(&exif, exif::Tag::Make);
                        model = exif_text(&exif, exif::Tag::Model);
                        lens_model = exif_text(&exif, exif::Tag::LensModel);
                        date_time_original = exif_text(&exif, exif::Tag::DateTimeOriginal);
                        f_number = exif_text(&exif, exif::Tag::FNumber);
                        exposure_time = exif_text(&exif, exif::Tag::ExposureTime);
                        iso = exif_u32(&exif, exif::Tag::PhotographicSensitivity)
                            .or_else(|| exif_u32(&exif, exif::Tag::ISOSpeed));
                        focal_length = exif_text(&exif, exif::Tag::FocalLength);
                        orientation = exif_text(&exif, exif::Tag::Orientation);
                        software = exif_text(&exif, exif::Tag::Software);
                        let gps = exif_gps(&exif);
                        latitude = gps.map(|value| value.0);
                        longitude = gps.map(|value| value.1);
                    }
                }
            }
            MediaKind::Video => {
                if let Ok(video_meta) = extract_video_metadata(&canonical_file) {
                    duration_ms = video_meta.duration_ms;
                    width = video_meta.width.and_then(|v| u32::try_from(v).ok());
                    height = video_meta.height.and_then(|v| u32::try_from(v).ok());
                    video_codec = video_meta.video_codec;
                    audio_codec = video_meta.audio_codec;
                }
            }
        }

        Ok::<PhotoMetaResponse, anyhow::Error>(PhotoMetaResponse {
            media_type: media_kind.as_str().to_string(),
            file_name,
            path: canonical_file.to_string_lossy().to_string(),
            file_size,
            modified_ts,
            duration_ms,
            width,
            height,
            video_codec,
            audio_codec,
            make,
            model,
            lens_model,
            date_time_original,
            f_number,
            exposure_time,
            iso,
            focal_length,
            orientation,
            software,
            latitude,
            longitude,
        })
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取照片元信息任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取照片元信息失败: {e}"),
        )
    })?;

    Ok(Json(response))
}

async fn admin_list_roots(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<Vec<RootItem>>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let db_path = state.db_path.clone();

    let items = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let mut stmt = conn.prepare(
            "SELECT id, root_path, enabled, updated_at
             FROM user_roots
             WHERE user_id = ?1
               AND enabled = 1
             ORDER BY id ASC",
        )?;

        let rows = stmt.query_map(params![session.user_id], |row| {
            Ok(RootItem {
                id: row.get(0)?,
                root_path: row.get(1)?,
                enabled: row.get::<_, i64>(2)? == 1,
                updated_at: row.get(3)?,
            })
        })?;

        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok::<Vec<RootItem>, anyhow::Error>(out)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询目录任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询目录失败: {e}"),
        )
    })?;

    Ok(Json(items))
}

async fn admin_add_root(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<RootCreateRequest>,
) -> Result<Json<RootItem>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let trimmed = req.root_path.trim();
    if trimmed.is_empty() {
        return Err((StatusCode::BAD_REQUEST, "目录不能为空".to_string()));
    }

    let canonical = PathBuf::from(trimmed).canonicalize().map_err(|e| {
        (
            StatusCode::BAD_REQUEST,
            format!("目录不存在或不可访问: {e}"),
        )
    })?;
    if !canonical.is_dir() {
        return Err((StatusCode::BAD_REQUEST, "必须是目录路径".to_string()));
    }

    let canonical_text = canonical.to_string_lossy().to_string();
    let db_path = state.db_path.clone();
    let now = now_ts();

    let item = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        conn.execute(
            "INSERT INTO user_roots(user_id, root_path, enabled, created_at, updated_at)
             VALUES(?1, ?2, 1, ?3, ?3)
             ON CONFLICT(user_id, root_path)
             DO UPDATE SET enabled = 1, updated_at = excluded.updated_at",
            params![session.user_id, canonical_text, now],
        )?;

        let mut stmt = conn.prepare(
            "SELECT id, root_path, enabled, updated_at
             FROM user_roots
             WHERE user_id = ?1 AND root_path = ?2",
        )?;
        let row = stmt.query_row(params![session.user_id, canonical_text], |row| {
            Ok(RootItem {
                id: row.get(0)?,
                root_path: row.get(1)?,
                enabled: row.get::<_, i64>(2)? == 1,
                updated_at: row.get(3)?,
            })
        })?;

        Ok::<RootItem, anyhow::Error>(row)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("新增目录任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        let text = e.to_string();
        if text.contains("UNIQUE") {
            (StatusCode::CONFLICT, "目录已存在，请勿重复添加".to_string())
        } else {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("新增目录失败: {e}"),
            )
        }
    })?;

    Ok(Json(item))
}

async fn admin_delete_root(
    State(state): State<AppState>,
    headers: HeaderMap,
    AxumPath(id): AxumPath<i64>,
) -> Result<StatusCode, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let db_path = state.db_path.clone();

    let changed = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let now = now_ts();

        let changed = conn.execute(
            "UPDATE user_roots
             SET enabled = 0, updated_at = ?1
             WHERE id = ?2 AND user_id = ?3",
            params![now, id, session.user_id],
        )?;
        Ok::<usize, anyhow::Error>(changed)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("删除目录任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("删除目录失败: {e}"),
        )
    })?;

    if changed == 0 {
        return Err((StatusCode::NOT_FOUND, "目录不存在".to_string()));
    }

    Ok(StatusCode::NO_CONTENT)
}

async fn admin_get_scan_settings(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<ScanSettingResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let db_path = state.db_path.clone();

    let row = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let mut stmt = conn.prepare(
            "SELECT auto_scan_enabled, scan_interval_secs, next_scan_at
             FROM users
             WHERE id = ?1",
        )?;

        let value = stmt.query_row(params![session.user_id], |row| {
            Ok(ScanSettingResponse {
                enabled: row.get::<_, i64>(0)? == 1,
                interval_secs: row.get(1)?,
                next_scan_at: row.get(2)?,
            })
        })?;

        Ok::<ScanSettingResponse, anyhow::Error>(value)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取扫描设置任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取扫描设置失败: {e}"),
        )
    })?;

    Ok(Json(row))
}

async fn admin_update_scan_settings(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<ScanSettingUpdateRequest>,
) -> Result<Json<ScanSettingResponse>, (StatusCode, String)> {
    let session = require_login(&headers, &state).await?;
    let db_path = state.db_path.clone();

    let updated = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let now = now_ts();

        let mut stmt = conn.prepare(
            "SELECT auto_scan_enabled, scan_interval_secs
             FROM users
             WHERE id = ?1",
        )?;
        let current = stmt.query_row(params![session.user_id], |row| {
            Ok((row.get::<_, i64>(0)? == 1, row.get::<_, i64>(1)?))
        })?;

        let enabled = req.enabled.unwrap_or(current.0);
        let interval_secs = req
            .interval_secs
            .unwrap_or(current.1)
            .clamp(MIN_SCAN_INTERVAL_SECS, MAX_SCAN_INTERVAL_SECS);
        let next_scan_at = if enabled { now } else { 0 };

        conn.execute(
            "UPDATE users
             SET auto_scan_enabled = ?1,
                 scan_interval_secs = ?2,
                 next_scan_at = ?3,
                 updated_at = ?4
             WHERE id = ?5",
            params![
                if enabled { 1 } else { 0 },
                interval_secs,
                next_scan_at,
                now,
                session.user_id
            ],
        )?;

        Ok::<ScanSettingResponse, anyhow::Error>(ScanSettingResponse {
            enabled,
            interval_secs,
            next_scan_at,
        })
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("更新扫描设置任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("更新扫描设置失败: {e}"),
        )
    })?;

    Ok(Json(updated))
}

async fn admin_list_users(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<Vec<UserItem>>, (StatusCode, String)> {
    require_admin(&headers, &state).await?;
    let db_path = state.db_path.clone();

    let users = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let mut stmt = conn.prepare(
            "SELECT id, username, is_admin, auto_scan_enabled, scan_interval_secs
             FROM users
             ORDER BY id ASC",
        )?;

        let rows = stmt.query_map([], |row| {
            Ok(UserItem {
                id: row.get(0)?,
                username: row.get(1)?,
                is_admin: row.get::<_, i64>(2)? == 1,
                auto_scan_enabled: row.get::<_, i64>(3)? == 1,
                scan_interval_secs: row.get(4)?,
            })
        })?;

        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok::<Vec<UserItem>, anyhow::Error>(out)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询用户任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询用户失败: {e}"),
        )
    })?;

    Ok(Json(users))
}

async fn admin_create_user(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<UserCreateRequest>,
) -> Result<Json<UserItem>, (StatusCode, String)> {
    require_admin(&headers, &state).await?;

    let username = req.username.trim();
    if username.is_empty() {
        return Err((StatusCode::BAD_REQUEST, "用户名不能为空".to_string()));
    }
    if req.password.trim().is_empty() {
        return Err((StatusCode::BAD_REQUEST, "密码不能为空".to_string()));
    }

    let password_hash = hash_password(&req.password).map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("密码加密失败: {e}"),
        )
    })?;

    let db_path = state.db_path.clone();
    let now = now_ts();
    let is_admin = req.is_admin.unwrap_or(false);
    let username_text = username.to_string();

    let user = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        conn.execute(
            "INSERT INTO users(
                username, password_hash, is_admin, auto_scan_enabled,
                scan_interval_secs, next_scan_at, created_at, updated_at
             ) VALUES(?1, ?2, ?3, 0, ?4, 0, ?5, ?5)",
            params![
                username_text,
                password_hash,
                if is_admin { 1 } else { 0 },
                900,
                now
            ],
        )?;

        let id = conn.last_insert_rowid();
        Ok::<UserItem, anyhow::Error>(UserItem {
            id,
            username: username_text,
            is_admin,
            auto_scan_enabled: false,
            scan_interval_secs: 900,
        })
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("创建用户任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        let text = e.to_string();
        if text.contains("UNIQUE") {
            (StatusCode::CONFLICT, "用户名已存在".to_string())
        } else {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("创建用户失败: {e}"),
            )
        }
    })?;

    Ok(Json(user))
}

async fn admin_update_user_password(
    State(state): State<AppState>,
    headers: HeaderMap,
    AxumPath(id): AxumPath<i64>,
    Json(req): Json<PasswordUpdateRequest>,
) -> Result<StatusCode, (StatusCode, String)> {
    require_admin(&headers, &state).await?;

    if req.password.trim().is_empty() {
        return Err((StatusCode::BAD_REQUEST, "密码不能为空".to_string()));
    }

    let password_hash = hash_password(&req.password).map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("密码加密失败: {e}"),
        )
    })?;

    let db_path = state.db_path.clone();
    let changed = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let now = now_ts();
        let changed = conn.execute(
            "UPDATE users
             SET password_hash = ?1, updated_at = ?2
             WHERE id = ?3",
            params![password_hash, now, id],
        )?;
        Ok::<usize, anyhow::Error>(changed)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("更新密码任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("更新密码失败: {e}"),
        )
    })?;

    if changed == 0 {
        return Err((StatusCode::NOT_FOUND, "用户不存在".to_string()));
    }

    Ok(StatusCode::NO_CONTENT)
}

async fn admin_delete_user(
    State(state): State<AppState>,
    headers: HeaderMap,
    AxumPath(id): AxumPath<i64>,
) -> Result<StatusCode, (StatusCode, String)> {
    let session = require_admin(&headers, &state).await?;
    if id == session.user_id {
        return Err((
            StatusCode::BAD_REQUEST,
            "不允许删除当前登录用户".to_string(),
        ));
    }

    enum DeleteUserResult {
        Deleted,
        NotFound,
        LastAdmin,
    }

    let db_path = state.db_path.clone();
    let result = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;

        let target_is_admin = conn
            .query_row(
                "SELECT is_admin FROM users WHERE id = ?1",
                params![id],
                |row| Ok(row.get::<_, i64>(0)? == 1),
            )
            .optional()?;
        let Some(target_is_admin) = target_is_admin else {
            return Ok::<DeleteUserResult, anyhow::Error>(DeleteUserResult::NotFound);
        };

        if target_is_admin {
            let admin_count: i64 =
                conn.query_row("SELECT COUNT(1) FROM users WHERE is_admin = 1", [], |row| {
                    row.get(0)
                })?;
            if admin_count <= 1 {
                return Ok(DeleteUserResult::LastAdmin);
            }
        }

        let deleted = conn.execute("DELETE FROM users WHERE id = ?1", params![id])?;
        if deleted == 0 {
            return Ok(DeleteUserResult::NotFound);
        }

        Ok(DeleteUserResult::Deleted)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("删除用户任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("删除用户失败: {e}"),
        )
    })?;

    match result {
        DeleteUserResult::Deleted => {
            // 用户已删除后，清理该用户所有会话，避免旧 token 继续访问。
            let mut sessions = state.sessions.write().await;
            sessions.retain(|_, value| value.user_id != id);
            Ok(StatusCode::NO_CONTENT)
        }
        DeleteUserResult::NotFound => Err((StatusCode::NOT_FOUND, "用户不存在".to_string())),
        DeleteUserResult::LastAdmin => {
            Err((StatusCode::CONFLICT, "不能删除最后一个管理员".to_string()))
        }
    }
}

fn with_scan_runtime<T>(state: &AppState, f: impl FnOnce(&mut ScanRuntime) -> T) -> T {
    let mut guard = state
        .scan_runtime
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    f(&mut guard)
}

fn with_geo_tag_runtime<T>(state: &AppState, f: impl FnOnce(&mut GeoTagRuntime) -> T) -> T {
    let mut guard = state
        .geo_tag_runtime
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    f(&mut guard)
}

fn new_geo_tag_job_id(state: &AppState, user_id: i64) -> String {
    let seq = state.token_seq.fetch_add(1, Ordering::Relaxed);
    format!("geotag-{}-{user_id}-{seq:x}", now_ts())
}

fn prune_geo_tag_jobs(runtime: &mut GeoTagRuntime) {
    const MAX_JOB_COUNT: usize = 400;
    if runtime.jobs.len() <= MAX_JOB_COUNT {
        return;
    }

    let mut finished_ids = runtime
        .jobs
        .iter()
        .filter_map(|(job_id, job)| {
            if job.status == "running" || job.status == "queued" {
                None
            } else {
                Some((job_id.clone(), job.queued_at))
            }
        })
        .collect::<Vec<_>>();
    finished_ids.sort_by(|a, b| a.1.cmp(&b.1));

    let remove_count = runtime.jobs.len().saturating_sub(MAX_JOB_COUNT);
    for (job_id, _) in finished_ids.into_iter().take(remove_count) {
        runtime.jobs.remove(&job_id);
    }
}

fn is_geo_tag_job_active(job: &GeoTagJobItem) -> bool {
    job.status == "queued" || job.status == "running"
}

fn new_scan_job_id(state: &AppState, user_id: i64) -> String {
    let seq = state.token_seq.fetch_add(1, Ordering::Relaxed);
    format!("job-{}-{user_id}-{seq:x}", now_ts())
}

fn prune_scan_jobs(runtime: &mut ScanRuntime) {
    const MAX_JOB_COUNT: usize = 600;
    if runtime.jobs.len() <= MAX_JOB_COUNT {
        return;
    }

    let mut finished_ids = runtime
        .jobs
        .iter()
        .filter_map(|(job_id, job)| {
            if job.status == "running" || job.status == "queued" {
                None
            } else {
                Some((job_id.clone(), job.queued_at))
            }
        })
        .collect::<Vec<_>>();
    finished_ids.sort_by(|a, b| a.1.cmp(&b.1));

    let remove_count = runtime.jobs.len().saturating_sub(MAX_JOB_COUNT);
    for (job_id, _) in finished_ids.into_iter().take(remove_count) {
        runtime.jobs.remove(&job_id);
    }
}

fn is_scan_job_active(job: &ScanJobItem) -> bool {
    job.status == "queued" || job.status == "running"
}

fn scan_root_conflicts(existing_root: Option<&str>, request_root: Option<&str>) -> bool {
    match (existing_root, request_root) {
        // None 表示“按用户所有目录扫描”，与任意目录任务都冲突。
        (None, _) | (_, None) => true,
        (Some(existing), Some(request)) => existing == request,
    }
}

async fn start_scan_job_for_user(
    state: &AppState,
    user_id: i64,
    override_root: Option<String>,
    trigger: ScanJobTrigger,
) -> Result<ScanJobItem, (StatusCode, String)> {
    let targets = resolve_scan_targets(state, user_id, override_root.clone()).await?;
    if targets.is_empty() {
        return Err((StatusCode::BAD_REQUEST, "没有可扫描目录".to_string()));
    }

    // 任务展示路径统一使用规范化绝对路径，避免同一目录不同写法导致漏判。
    let root_path = override_root.as_ref().and_then(|value| {
        let trimmed = value.trim();
        if trimmed.is_empty() {
            None
        } else {
            targets
                .first()
                .map(|target| target.root_path.to_string_lossy().to_string())
        }
    });
    let job_id = new_scan_job_id(state, user_id);
    let queued_at = now_ts();
    let job = ScanJobItem {
        job_id: job_id.clone(),
        user_id,
        trigger: trigger.as_str().to_string(),
        status: "queued".to_string(),
        root_path,
        queued_at,
        started_at: None,
        finished_at: None,
        current_file: None,
        scanned_files: 0,
        media_files: 0,
        indexed_files: 0,
        updated_files: 0,
        removed_files: 0,
        deduped_files: 0,
        stop_requested: false,
        stop_requested_at: None,
        error_message: None,
    };

    enum InsertScanJobResult {
        Inserted,
        RootConflict,
        UserBusy,
    }

    let inserted = with_scan_runtime(state, |runtime| {
        let has_same_root_job = runtime.jobs.values().any(|existing| {
            existing.user_id == user_id
                && is_scan_job_active(existing)
                && scan_root_conflicts(existing.root_path.as_deref(), job.root_path.as_deref())
        });
        if has_same_root_job {
            return InsertScanJobResult::RootConflict;
        }

        if runtime.running_users.contains(&user_id) {
            return InsertScanJobResult::UserBusy;
        }
        runtime.running_users.insert(user_id);
        runtime.jobs.insert(job_id.clone(), job.clone());
        prune_scan_jobs(runtime);
        InsertScanJobResult::Inserted
    });
    match inserted {
        InsertScanJobResult::Inserted => {}
        InsertScanJobResult::RootConflict => {
            return Err((
                StatusCode::CONFLICT,
                "该目录已有扫描任务在执行，请勿重复启动".to_string(),
            ));
        }
        InsertScanJobResult::UserBusy => {
            return Err((StatusCode::CONFLICT, "已有扫描任务正在执行".to_string()));
        }
    }

    let state_clone = state.clone();
    tokio::spawn(async move {
        let started_at = now_ts();
        let should_skip = with_scan_runtime(&state_clone, |runtime| {
            let Some(item) = runtime.jobs.get_mut(&job_id) else {
                runtime.running_users.remove(&user_id);
                return true;
            };

            if item.stop_requested {
                // 任务还未真正执行即收到停止请求，直接结束。
                item.status = "stopped".to_string();
                item.finished_at = Some(started_at);
                runtime.running_users.remove(&user_id);
                return true;
            }

            item.status = "running".to_string();
            item.started_at = Some(started_at);
            false
        });
        if should_skip {
            return;
        }

        let db_path = state_clone.db_path.clone();
        let progress_state = state_clone.clone();
        let progress_job_id = job_id.clone();
        let scan_result = tokio::task::spawn_blocking(move || {
            scan_and_upsert_with_progress(
                &db_path,
                user_id,
                &targets,
                |snapshot| {
                    with_scan_runtime(&progress_state, |runtime| {
                        if let Some(item) = runtime.jobs.get_mut(&progress_job_id) {
                            item.current_file = snapshot.current_file.clone();
                            item.scanned_files = snapshot.scanned_files;
                            item.media_files = snapshot.media_files;
                            item.indexed_files = snapshot.indexed_files;
                            item.updated_files = snapshot.updated_files;
                            item.removed_files = snapshot.removed_files;
                            item.deduped_files = snapshot.deduped_files;
                        }
                    });
                },
                || {
                    with_scan_runtime(&progress_state, |runtime| {
                        runtime
                            .jobs
                            .get(&progress_job_id)
                            .map(|item| item.stop_requested)
                            .unwrap_or(false)
                    })
                },
            )
        })
        .await;

        let should_schedule_geo = matches!(&scan_result, Ok(Ok(stats)) if !stats.stopped);
        let finished_at = now_ts();
        with_scan_runtime(&state_clone, |runtime| {
            runtime.running_users.remove(&user_id);
            if let Some(item) = runtime.jobs.get_mut(&job_id) {
                item.finished_at = Some(finished_at);
                item.current_file = None;
                match scan_result {
                    Ok(Ok(stats)) => {
                        item.status = if stats.stopped {
                            "stopped".to_string()
                        } else {
                            "success".to_string()
                        };
                        item.scanned_files = stats.scanned_files;
                        item.media_files = stats.media_files;
                        item.indexed_files = stats.indexed_files;
                        item.updated_files = stats.updated_files;
                        item.removed_files = stats.removed_files;
                        item.deduped_files = stats.deduped_files;
                        item.error_message = None;
                    }
                    Ok(Err(error)) => {
                        item.status = "failed".to_string();
                        item.error_message = Some(format!("扫描执行失败: {error}"));
                    }
                    Err(error) => {
                        item.status = "failed".to_string();
                        item.error_message = Some(format!("扫描任务失败: {error}"));
                    }
                }
            }
            prune_scan_jobs(runtime);
        });
        if should_schedule_geo {
            let _ = start_geo_tag_job_for_user(&state_clone, user_id);
        }
    });

    Ok(job)
}

fn start_geo_tag_job_for_user(
    state: &AppState,
    user_id: i64,
) -> Result<GeoTagJobItem, (StatusCode, String)> {
    let job_id = new_geo_tag_job_id(state, user_id);
    let queued_at = now_ts();
    let job = GeoTagJobItem {
        job_id: job_id.clone(),
        user_id,
        status: "queued".to_string(),
        queued_at,
        started_at: None,
        finished_at: None,
        total: 0,
        processed: 0,
        success: 0,
        failed: 0,
        current_photo_id: None,
        stop_requested: false,
        error_message: None,
    };

    enum InsertGeoJobResult {
        Inserted,
        UserBusy,
    }

    let inserted = with_geo_tag_runtime(state, |runtime| {
        let has_active = runtime
            .jobs
            .values()
            .any(|existing| existing.user_id == user_id && is_geo_tag_job_active(existing));
        if has_active || runtime.running_users.contains(&user_id) {
            return InsertGeoJobResult::UserBusy;
        }
        runtime.running_users.insert(user_id);
        runtime.jobs.insert(job_id.clone(), job.clone());
        prune_geo_tag_jobs(runtime);
        InsertGeoJobResult::Inserted
    });
    match inserted {
        InsertGeoJobResult::Inserted => {}
        InsertGeoJobResult::UserBusy => {
            return Err((StatusCode::CONFLICT, "已有地名标签任务正在执行".to_string()));
        }
    }

    let state_clone = state.clone();
    tokio::spawn(async move {
        let started_at = now_ts();
        let should_skip = with_geo_tag_runtime(&state_clone, |runtime| {
            let Some(item) = runtime.jobs.get_mut(&job_id) else {
                runtime.running_users.remove(&user_id);
                return true;
            };
            if item.stop_requested {
                item.status = "stopped".to_string();
                item.finished_at = Some(started_at);
                runtime.running_users.remove(&user_id);
                return true;
            }
            item.status = "running".to_string();
            item.started_at = Some(started_at);
            false
        });
        if should_skip {
            return;
        }

        let db_path = state_clone.db_path.clone();
        let config = state_clone.geocode_config.clone();
        let progress_state = state_clone.clone();
        let progress_job_id = job_id.clone();
        let run_result = tokio::task::spawn_blocking(move || {
            process_geo_tag_tasks_with_progress(
                &db_path,
                user_id,
                &config,
                |snapshot, total| {
                    with_geo_tag_runtime(&progress_state, |runtime| {
                        if let Some(item) = runtime.jobs.get_mut(&progress_job_id) {
                            item.total = total;
                            item.processed = snapshot.processed;
                            item.success = snapshot.success;
                            item.failed = snapshot.failed;
                            item.current_photo_id = snapshot.current_photo_id;
                        }
                    });
                },
                || {
                    with_geo_tag_runtime(&progress_state, |runtime| {
                        runtime
                            .jobs
                            .get(&progress_job_id)
                            .map(|item| item.stop_requested)
                            .unwrap_or(false)
                    })
                },
            )
        })
        .await;

        let finished_at = now_ts();
        with_geo_tag_runtime(&state_clone, |runtime| {
            runtime.running_users.remove(&user_id);
            if let Some(item) = runtime.jobs.get_mut(&job_id) {
                item.finished_at = Some(finished_at);
                item.current_photo_id = None;
                match run_result {
                    Ok(Ok(stats)) => {
                        item.processed = stats.processed;
                        item.success = stats.success;
                        item.failed = stats.failed;
                        item.status = if stats.stopped {
                            "stopped".to_string()
                        } else {
                            "success".to_string()
                        };
                        item.error_message = None;
                    }
                    Ok(Err(error)) => {
                        item.status = "failed".to_string();
                        item.error_message = Some(format!("地名标签执行失败: {error}"));
                    }
                    Err(error) => {
                        item.status = "failed".to_string();
                        item.error_message = Some(format!("地名标签任务失败: {error}"));
                    }
                }
            }
            prune_geo_tag_jobs(runtime);
        });
    });

    Ok(job)
}

fn process_geo_tag_tasks_with_progress<F, S>(
    db_path: &Path,
    user_id: i64,
    config: &GeocodeConfig,
    mut on_progress: F,
    mut should_stop: S,
) -> anyhow::Result<GeoTagExecutionStats>
where
    F: FnMut(GeoTagProgressSnapshot, usize),
    S: FnMut() -> bool,
{
    let conn = open_db(db_path)?;
    let mut stats = GeoTagExecutionStats::default();
    let total = count_due_geo_tasks(&conn, user_id)?;
    on_progress(
        GeoTagProgressSnapshot {
            processed: 0,
            success: 0,
            failed: 0,
            current_photo_id: None,
        },
        total,
    );

    loop {
        if should_stop() {
            stats.stopped = true;
            break;
        }
        let now = now_ts();
        let next_task = next_due_geo_task(&conn, user_id, now)?;
        let Some(task) = next_task else {
            break;
        };

        conn.execute(
            "UPDATE geo_tag_tasks
             SET status = 'running', updated_at = ?1
             WHERE id = ?2",
            params![now, task.task_id],
        )?;
        update_photo_geo_status(
            &conn,
            user_id,
            &task.content_hash,
            &PhotoGeoStatusUpdate {
                status: "running",
                retry_count: task.retry_count,
                next_retry_at: task.next_retry_at,
                last_error: None,
                updated_at: now,
            },
        )?;

        let result =
            reverse_geocode_labels_with_cache(&conn, config, task.latitude, task.longitude);
        match result {
            Ok(labels) => {
                apply_location_tags_for_content_hash(
                    &conn,
                    user_id,
                    &task.content_hash,
                    &labels,
                    now,
                )?;
                conn.execute(
                    "UPDATE geo_tag_tasks
                     SET status = 'success',
                         retry_count = 0,
                         next_retry_at = 0,
                         last_error = NULL,
                         updated_at = ?1
                     WHERE id = ?2",
                    params![now, task.task_id],
                )?;
                update_photo_geo_status(
                    &conn,
                    user_id,
                    &task.content_hash,
                    &PhotoGeoStatusUpdate {
                        status: "success",
                        retry_count: 0,
                        next_retry_at: 0,
                        last_error: None,
                        updated_at: now,
                    },
                )?;
                stats.success += 1;
            }
            Err(error) => {
                let retry_count = task.retry_count + 1;
                let (status, next_retry_at) = if retry_count >= GEO_TAG_RETRY_MAX {
                    ("failed", now + 1800)
                } else {
                    ("pending", now + geo_retry_backoff_secs(retry_count))
                };
                conn.execute(
                    "UPDATE geo_tag_tasks
                     SET status = ?1,
                         retry_count = ?2,
                         next_retry_at = ?3,
                         last_error = ?4,
                         updated_at = ?5
                     WHERE id = ?6",
                    params![
                        status,
                        retry_count,
                        next_retry_at,
                        error.to_string(),
                        now,
                        task.task_id
                    ],
                )?;
                update_photo_geo_status(
                    &conn,
                    user_id,
                    &task.content_hash,
                    &PhotoGeoStatusUpdate {
                        status,
                        retry_count,
                        next_retry_at,
                        last_error: Some(error.to_string()),
                        updated_at: now,
                    },
                )?;
                stats.failed += 1;
            }
        }

        stats.processed += 1;
        on_progress(
            GeoTagProgressSnapshot {
                processed: stats.processed,
                success: stats.success,
                failed: stats.failed,
                current_photo_id: task.photo_id,
            },
            total,
        );

        if config.qps_delay_millis > 0 {
            std::thread::sleep(Duration::from_millis(config.qps_delay_millis));
        }
        if stats.processed >= config.batch_size {
            break;
        }
    }

    on_progress(
        GeoTagProgressSnapshot {
            processed: stats.processed,
            success: stats.success,
            failed: stats.failed,
            current_photo_id: None,
        },
        total,
    );
    Ok(stats)
}

#[derive(Clone)]
struct GeoTagTaskRow {
    task_id: i64,
    photo_id: Option<i64>,
    content_hash: String,
    latitude: f64,
    longitude: f64,
    retry_count: i64,
    next_retry_at: i64,
}

fn count_due_geo_tasks(conn: &Connection, user_id: i64) -> anyhow::Result<usize> {
    let now = now_ts();
    let total: i64 = conn.query_row(
        "SELECT COUNT(1)
         FROM geo_tag_tasks
         WHERE user_id = ?1
           AND status IN ('pending', 'failed')
           AND next_retry_at <= ?2
           AND latitude IS NOT NULL
           AND longitude IS NOT NULL",
        params![user_id, now],
        |row| row.get(0),
    )?;
    Ok(total.max(0) as usize)
}

fn next_due_geo_task(
    conn: &Connection,
    user_id: i64,
    now: i64,
) -> anyhow::Result<Option<GeoTagTaskRow>> {
    conn.query_row(
        "SELECT t.id,
                p.id,
                t.content_hash,
                t.latitude,
                t.longitude,
                t.retry_count,
                t.next_retry_at
         FROM geo_tag_tasks t
         LEFT JOIN photos p
           ON p.user_id = t.user_id
          AND p.content_hash = t.content_hash
         WHERE t.user_id = ?1
           AND t.status IN ('pending', 'failed')
           AND t.next_retry_at <= ?2
           AND t.latitude IS NOT NULL
           AND t.longitude IS NOT NULL
         ORDER BY t.updated_at ASC, t.id ASC
         LIMIT 1",
        params![user_id, now],
        |row| {
            Ok(GeoTagTaskRow {
                task_id: row.get(0)?,
                photo_id: row.get(1)?,
                content_hash: row.get(2)?,
                latitude: row.get(3)?,
                longitude: row.get(4)?,
                retry_count: row.get(5)?,
                next_retry_at: row.get(6)?,
            })
        },
    )
    .optional()
    .map_err(Into::into)
}

fn geo_retry_backoff_secs(retry_count: i64) -> i64 {
    match retry_count {
        1 => 60,
        2 => 5 * 60,
        _ => 30 * 60,
    }
}

async fn run_scan_for_user(
    state: &AppState,
    user_id: i64,
    override_root: Option<String>,
) -> Result<ScanResponse, (StatusCode, String)> {
    let targets = resolve_scan_targets(state, user_id, override_root).await?;
    if targets.is_empty() {
        return Ok(ScanResponse {
            scanned_files: 0,
            media_files: 0,
        });
    }

    let db_path = state.db_path.clone();
    let result = tokio::task::spawn_blocking(move || {
        scan_and_upsert(&db_path, user_id, &targets).map(|stats| ScanResponse {
            scanned_files: stats.scanned_files,
            media_files: stats.media_files,
        })
    })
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

    Ok(result)
}

async fn resolve_scan_targets(
    state: &AppState,
    user_id: i64,
    override_root: Option<String>,
) -> Result<Vec<RootScanTarget>, (StatusCode, String)> {
    if let Some(root) = override_root {
        let trimmed = root.trim();
        if trimmed.is_empty() {
            return Ok(Vec::new());
        }

        let canonical = PathBuf::from(trimmed).canonicalize().map_err(|e| {
            (
                StatusCode::BAD_REQUEST,
                format!("扫描目录不存在或不可访问: {e}"),
            )
        })?;
        if !canonical.is_dir() {
            return Err((StatusCode::BAD_REQUEST, "扫描路径必须是目录".to_string()));
        }

        return Ok(vec![RootScanTarget {
            root_id: None,
            root_path: canonical,
        }]);
    }

    let db_path = state.db_path.clone();
    tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let mut stmt = conn.prepare(
            "SELECT id, root_path
             FROM user_roots
             WHERE user_id = ?1 AND enabled = 1
             ORDER BY id ASC",
        )?;

        let rows = stmt.query_map(params![user_id], |row| {
            let root_id: i64 = row.get(0)?;
            let root_path: String = row.get(1)?;
            Ok((root_id, root_path))
        })?;

        let mut out = Vec::new();
        for row in rows {
            let (root_id, root_path) = row?;
            let canonical = match PathBuf::from(&root_path).canonicalize() {
                Ok(value) if value.is_dir() => value,
                _ => continue,
            };
            out.push(RootScanTarget {
                root_id: Some(root_id),
                root_path: canonical,
            });
        }

        Ok::<Vec<RootScanTarget>, anyhow::Error>(out)
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取扫描目录任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取扫描目录失败: {e}"),
        )
    })
}

async fn list_photos_core(
    state: &AppState,
    user_id: i64,
    query: PhotoListQuery,
) -> Result<PhotoListResponse, (StatusCode, String)> {
    let page = query.page.unwrap_or(1).max(1);
    let page_size = query.page_size.unwrap_or(30).clamp(1, 200);
    let offset = ((page - 1) * page_size) as i64;
    let anchor_day = query
        .anchor_day
        .map(|value| value.trim().to_string())
        .filter(|value| !value.is_empty());
    let anchor_index = query.anchor_index.filter(|value| *value >= 0);
    let anchor_mode = query
        .anchor_mode
        .map(|value| value.trim().to_string())
        .filter(|value| !value.is_empty());
    let media_type_filter = query
        .media_type
        .map(|value| value.trim().to_string())
        .filter(|value| !value.is_empty());
    let tag_match_mode = query
        .tag_match
        .map(|value| value.trim().to_ascii_lowercase())
        .filter(|value| !value.is_empty())
        .unwrap_or_else(|| "all".to_string());
    let tag_source_filter = query
        .tag_source
        .map(|value| value.trim().to_ascii_lowercase())
        .filter(|value| !value.is_empty());
    let mut tag_filters = query
        .tag
        .map(|value| value.into_vec())
        .unwrap_or_default()
        .into_iter()
        .filter_map(|value| normalize_tag_name(&value))
        .collect::<Vec<_>>();
    tag_filters.sort();
    tag_filters.dedup();

    if anchor_day.is_some() && anchor_index.is_some() {
        return Err((
            StatusCode::BAD_REQUEST,
            "anchor_day 与 anchor_index 不能同时使用".to_string(),
        ));
    }

    if let Some(mode) = anchor_mode.as_deref() {
        if mode != "day" && mode != "index" {
            return Err((
                StatusCode::BAD_REQUEST,
                "anchor_mode 仅支持 day 或 index".to_string(),
            ));
        }
    }
    if let Some(day) = anchor_day.as_deref() {
        if !is_valid_day_literal(day) {
            return Err((
                StatusCode::BAD_REQUEST,
                "anchor_day 格式无效，应为 yyyy-MM-dd".to_string(),
            ));
        }
    }
    if anchor_index.is_some() && anchor_mode.as_deref() == Some("day") {
        return Err((
            StatusCode::BAD_REQUEST,
            "使用 anchor_index 时 anchor_mode 应为 index".to_string(),
        ));
    }
    if anchor_day.is_some() && anchor_mode.as_deref() == Some("index") {
        return Err((
            StatusCode::BAD_REQUEST,
            "使用 anchor_day 时 anchor_mode 应为 day".to_string(),
        ));
    }
    if let Some(media_type) = media_type_filter.as_deref() {
        if media_type != "image" && media_type != "video" {
            return Err((
                StatusCode::BAD_REQUEST,
                "media_type 仅支持 image 或 video".to_string(),
            ));
        }
    }
    if tag_match_mode != "all" && tag_match_mode != "any" {
        return Err((
            StatusCode::BAD_REQUEST,
            "tag_match 仅支持 all 或 any".to_string(),
        ));
    }
    if let Some(source) = tag_source_filter.as_deref() {
        if source != "manual" && source != "location" {
            return Err((
                StatusCode::BAD_REQUEST,
                "tag_source 仅支持 manual 或 location".to_string(),
            ));
        }
    }
    if !tag_filters.is_empty() && anchor_day.is_some() {
        return Err((
            StatusCode::BAD_REQUEST,
            "标签筛选暂不支持 anchor_day".to_string(),
        ));
    }

    let db_path = state.db_path.clone();
    let items = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        if !tag_filters.is_empty() {
            let mut stmt = conn.prepare(
                "SELECT id, file_name, file_size, modified_ts, path, media_type, duration_ms, width, height
                 FROM photos
                 WHERE user_id = ?1
                   AND (?2 IS NULL OR media_type = ?2)
                 ORDER BY modified_ts DESC, id DESC",
            )?;
            let rows = stmt.query_map(params![user_id, media_type_filter.as_deref()], |row| {
                Ok(PhotoItem {
                    id: row.get(0)?,
                    file_name: row.get(1)?,
                    file_size: row.get(2)?,
                    modified_ts: row.get(3)?,
                    path: row.get(4)?,
                    media_type: row.get(5)?,
                    duration_ms: row.get(6)?,
                    width: row.get(7)?,
                    height: row.get(8)?,
                    tags: Vec::new(),
                    location_label: None,
                })
            })?;
            let mut all_items = Vec::new();
            for row in rows {
                all_items.push(row?);
            }
            fill_photo_tags(&conn, user_id, &mut all_items)?;

            let source_filter = tag_source_filter.as_deref();
            let mut filtered = all_items
                .into_iter()
                .filter(|item| {
                    let matched_count = tag_filters
                        .iter()
                        .filter(|name_norm| {
                            item.tags.iter().any(|tag| {
                                source_filter.map(|source| tag.source == source).unwrap_or(true)
                                    && normalize_tag_name(&tag.name)
                                        .as_deref()
                                        .map(|value| value == name_norm.as_str())
                                        .unwrap_or(false)
                            })
                        })
                        .count();
                    if tag_match_mode == "all" {
                        matched_count == tag_filters.len()
                    } else {
                        matched_count > 0
                    }
                })
                .collect::<Vec<_>>();

            let mut effective_offset = offset.max(0) as usize;
            if let Some(anchor_index_value) = anchor_index {
                if !filtered.is_empty() {
                    let clamped = anchor_index_value.clamp(0, filtered.len() as i64 - 1) as usize;
                    effective_offset = clamped.saturating_add(offset.max(0) as usize);
                }
            }
            if effective_offset >= filtered.len() {
                return Ok::<Vec<PhotoItem>, anyhow::Error>(Vec::new());
            }
            let end = (effective_offset + page_size as usize).min(filtered.len());
            filtered.truncate(end);
            let out = filtered.into_iter().skip(effective_offset).collect::<Vec<_>>();
            return Ok::<Vec<PhotoItem>, anyhow::Error>(out);
        }

        let mut effective_offset = offset;
        if let Some(anchor_index_value) = anchor_index {
            // 以“全局序号”定位锚点：0=最新，total-1=最旧。
            // 这样滑块可以按“照片总数进度”跳转，不受日期不连续影响。
            let total: i64 = conn.query_row(
                "SELECT COUNT(1)
                 FROM photos
                 WHERE user_id = ?1
                   AND (?2 IS NULL OR media_type = ?2)",
                params![user_id, media_type_filter.as_deref()],
                |row| row.get(0),
            )?;
            if total > 0 {
                let clamped = anchor_index_value.clamp(0, total - 1);
                effective_offset = clamped + offset;
            }
        } else if let Some(anchor_day_value) = anchor_day.as_deref() {
            // 按“目标日期及之前最近一天”定位锚点，避免无照片日期跳转为空。
            let anchor_row = conn
                .query_row(
                    "SELECT id, modified_ts
                     FROM photos
                     WHERE user_id = ?1
                       AND (?3 IS NULL OR media_type = ?3)
                       AND strftime('%Y-%m-%d', modified_ts, 'unixepoch', 'localtime') <= ?2
                     ORDER BY modified_ts DESC, id DESC
                     LIMIT 1",
                    params![user_id, anchor_day_value, media_type_filter.as_deref()],
                    |row| Ok((row.get::<_, i64>(0)?, row.get::<_, i64>(1)?)),
                )
                .optional()?;

            let fallback_anchor_row = if anchor_row.is_none() {
                conn.query_row(
                    "SELECT id, modified_ts
                     FROM photos
                     WHERE user_id = ?1
                       AND (?2 IS NULL OR media_type = ?2)
                     ORDER BY modified_ts ASC, id ASC
                     LIMIT 1",
                    params![user_id, media_type_filter.as_deref()],
                    |row| Ok((row.get::<_, i64>(0)?, row.get::<_, i64>(1)?)),
                )
                .optional()?
            } else {
                None
            };

            if let Some((anchor_id, anchor_ts)) = anchor_row.or(fallback_anchor_row) {
                let anchor_offset: i64 = conn.query_row(
                    "SELECT COUNT(1)
                     FROM photos
                     WHERE user_id = ?1
                       AND (?4 IS NULL OR media_type = ?4)
                       AND (modified_ts > ?2 OR (modified_ts = ?2 AND id > ?3))",
                    params![user_id, anchor_ts, anchor_id, media_type_filter.as_deref()],
                    |row| row.get(0),
                )?;
                effective_offset = anchor_offset + offset;
            }
        }

        let mut stmt = conn.prepare(
            "SELECT id, file_name, file_size, modified_ts, path, media_type, duration_ms, width, height
             FROM photos
             WHERE user_id = ?1
               AND (?2 IS NULL OR media_type = ?2)
             ORDER BY modified_ts DESC, id DESC
             LIMIT ?3 OFFSET ?4",
        )?;

        let rows = stmt.query_map(
            params![
                user_id,
                media_type_filter.as_deref(),
                page_size as i64,
                effective_offset
            ],
            |row| {
                Ok(PhotoItem {
                    id: row.get(0)?,
                    file_name: row.get(1)?,
                    file_size: row.get(2)?,
                    modified_ts: row.get(3)?,
                    path: row.get(4)?,
                    media_type: row.get(5)?,
                    duration_ms: row.get(6)?,
                    width: row.get(7)?,
                    height: row.get(8)?,
                    tags: Vec::new(),
                    location_label: None,
                })
            },
        )?;

        let mut out = Vec::new();
        for item in rows {
            out.push(item?);
        }
        fill_photo_tags(&conn, user_id, &mut out)?;
        Ok::<Vec<PhotoItem>, anyhow::Error>(out)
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

async fn list_photos_index_core(
    state: &AppState,
    user_id: i64,
    query: PhotoIndexQuery,
) -> Result<PhotoIndexResponse, (StatusCode, String)> {
    let page = query.page.unwrap_or(1).max(1);
    let page_size = query.page_size.unwrap_or(500).clamp(1, 1000);
    let offset = ((page - 1) * page_size) as i64;
    let db_path = state.db_path.clone();

    let response = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let total: i64 = conn.query_row(
            "SELECT COUNT(1) FROM photos WHERE user_id = ?1",
            params![user_id],
            |row| row.get(0),
        )?;

        let mut stmt = conn.prepare(
            "SELECT id, file_name, file_size, modified_ts, path, media_type, duration_ms, width, height
             FROM photos
             WHERE user_id = ?1
             ORDER BY modified_ts DESC, id DESC
             LIMIT ?2 OFFSET ?3",
        )?;

        let rows = stmt.query_map(params![user_id, page_size as i64, offset], |row| {
            Ok(PhotoItem {
                id: row.get(0)?,
                file_name: row.get(1)?,
                file_size: row.get(2)?,
                modified_ts: row.get(3)?,
                path: row.get(4)?,
                media_type: row.get(5)?,
                duration_ms: row.get(6)?,
                width: row.get(7)?,
                height: row.get(8)?,
                tags: Vec::new(),
                location_label: None,
            })
        })?;

        let mut items = Vec::new();
        for item in rows {
            items.push(item?);
        }

        Ok::<PhotoIndexResponse, anyhow::Error>(PhotoIndexResponse {
            page,
            page_size,
            total: total.max(0) as usize,
            items,
        })
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询照片索引任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询照片索引失败: {e}"),
        )
    })?;

    Ok(response)
}

async fn list_photos_window_core(
    state: &AppState,
    user_id: i64,
    query: PhotoWindowQuery,
) -> Result<PhotoWindowResponse, (StatusCode, String)> {
    let start = query.start.unwrap_or(0) as i64;
    let limit = query.limit.unwrap_or(120).clamp(1, 400) as i64;
    let db_path = state.db_path.clone();

    let response = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let total: i64 = conn.query_row(
            "SELECT COUNT(1) FROM photos WHERE user_id = ?1",
            params![user_id],
            |row| row.get(0),
        )?;
        let total_usize = total.max(0) as usize;
        if total_usize == 0 {
            return Ok::<PhotoWindowResponse, anyhow::Error>(PhotoWindowResponse {
                start: 0,
                limit: limit as usize,
                total: 0,
                items: Vec::new(),
            });
        }

        let safe_start = start.clamp(0, total - 1);
        let mut stmt = conn.prepare(
            "SELECT id, file_name, file_size, modified_ts, path, media_type, duration_ms, width, height
             FROM photos
             WHERE user_id = ?1
             ORDER BY modified_ts DESC, id DESC
             LIMIT ?2 OFFSET ?3",
        )?;

        let rows = stmt.query_map(params![user_id, limit, safe_start], |row| {
            Ok(PhotoItem {
                id: row.get(0)?,
                file_name: row.get(1)?,
                file_size: row.get(2)?,
                modified_ts: row.get(3)?,
                path: row.get(4)?,
                media_type: row.get(5)?,
                duration_ms: row.get(6)?,
                width: row.get(7)?,
                height: row.get(8)?,
                tags: Vec::new(),
                location_label: None,
            })
        })?;

        let mut items = Vec::new();
        for (offset, row) in rows.enumerate() {
            let item = row?;
            items.push(PhotoWindowItem {
                global_index: (safe_start as usize) + offset,
                id: item.id,
                file_name: item.file_name,
                file_size: item.file_size,
                modified_ts: item.modified_ts,
                path: item.path,
                media_type: item.media_type,
                duration_ms: item.duration_ms,
                width: item.width,
                height: item.height,
            });
        }

        Ok::<PhotoWindowResponse, anyhow::Error>(PhotoWindowResponse {
            start: safe_start as usize,
            limit: limit as usize,
            total: total_usize,
            items,
        })
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询窗口任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询窗口失败: {e}"),
        )
    })?;

    Ok(response)
}

async fn list_photos_day_index_core(
    state: &AppState,
    user_id: i64,
) -> Result<PhotoTimelineResponse, (StatusCode, String)> {
    let db_path = state.db_path.clone();
    let response = tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let mut stmt = conn.prepare(
            "SELECT strftime('%Y-%m-%d', modified_ts, 'unixepoch', 'localtime') AS day,
                    COUNT(1) AS photo_count
             FROM photos
             WHERE user_id = ?1
             GROUP BY day
             ORDER BY day DESC",
        )?;

        let rows = stmt.query_map(params![user_id], |row| {
            let day: String = row.get(0)?;
            let count: i64 = row.get(1)?;
            Ok((day, count.max(0) as usize))
        })?;

        let mut days_desc = Vec::new();
        let mut total_photos = 0usize;
        let mut next_start_index = 0usize;
        for row in rows {
            let (day, count) = row?;
            total_photos += count;
            days_desc.push(PhotoTimelineDayItem {
                day,
                count,
                start_index: Some(next_start_index),
            });
            next_start_index += count;
        }
        // 兼容旧行为：按日期升序返回（最早 -> 最晚）。
        let days = days_desc.into_iter().rev().collect::<Vec<_>>();

        Ok::<PhotoTimelineResponse, anyhow::Error>(PhotoTimelineResponse {
            min_day: days.first().map(|item| item.day.clone()),
            max_day: days.last().map(|item| item.day.clone()),
            days,
            total_photos,
        })
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询按天索引任务失败: {e}"),
        )
    })?
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("查询按天索引失败: {e}"),
        )
    })?;

    Ok(response)
}

fn is_valid_day_literal(input: &str) -> bool {
    if input.len() != 10 {
        return false;
    }
    let bytes = input.as_bytes();
    if bytes[4] != b'-' || bytes[7] != b'-' {
        return false;
    }
    if !bytes
        .iter()
        .enumerate()
        .all(|(idx, ch)| idx == 4 || idx == 7 || ch.is_ascii_digit())
    {
        return false;
    }

    let year = input[0..4].parse::<i32>().ok().unwrap_or(0);
    let month = input[5..7].parse::<u32>().ok().unwrap_or(0);
    let day = input[8..10].parse::<u32>().ok().unwrap_or(0);
    if !(1..=12).contains(&month) || day == 0 {
        return false;
    }

    let day_limit = match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 => {
            if is_leap_year(year) {
                29
            } else {
                28
            }
        }
        _ => 0,
    };
    day <= day_limit
}

fn is_leap_year(year: i32) -> bool {
    (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
}

fn parse_http_byte_range(raw: Option<&str>, file_len: u64) -> Result<Option<(u64, u64)>, String> {
    let Some(raw_range) = raw.map(str::trim).filter(|value| !value.is_empty()) else {
        return Ok(None);
    };
    if file_len == 0 {
        return Err("空文件不支持 Range 请求".to_string());
    }
    let Some(spec) = raw_range.strip_prefix("bytes=") else {
        return Err("仅支持 bytes Range".to_string());
    };
    if spec.contains(',') {
        return Err("暂不支持多段 Range".to_string());
    }
    let Some((start_raw, end_raw)) = spec.split_once('-') else {
        return Err("Range 格式无效".to_string());
    };

    if start_raw.is_empty() {
        let suffix = end_raw
            .parse::<u64>()
            .map_err(|_| "Range 后缀长度无效".to_string())?;
        if suffix == 0 {
            return Err("Range 后缀长度必须大于 0".to_string());
        }
        let size = suffix.min(file_len);
        let start = file_len - size;
        let end = file_len - 1;
        return Ok(Some((start, end)));
    }

    let start = start_raw
        .parse::<u64>()
        .map_err(|_| "Range 起始位置无效".to_string())?;
    if start >= file_len {
        return Err("Range 起始位置超出文件长度".to_string());
    }

    let end = if end_raw.is_empty() {
        file_len - 1
    } else {
        end_raw
            .parse::<u64>()
            .map_err(|_| "Range 结束位置无效".to_string())?
            .min(file_len - 1)
    };
    if end < start {
        return Err("Range 结束位置不能小于起始位置".to_string());
    }
    Ok(Some((start, end)))
}

async fn read_raw_photo(
    state: &AppState,
    user_id: i64,
    request_headers: &HeaderMap,
    path: &str,
) -> Result<Response, (StatusCode, String)> {
    let canonical_file = resolve_indexed_photo_path(state, user_id, path).await?;
    let metadata = tokio::fs::metadata(&canonical_file).await.map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取文件元数据失败: {e}"),
        )
    })?;
    let etag = build_file_etag(&canonical_file, &metadata, "raw");
    let range_header = request_headers
        .get(header::RANGE)
        .and_then(|value| value.to_str().ok());

    if range_header.is_none() && is_not_modified(request_headers, &etag) {
        return Ok(build_not_modified_response(&etag));
    }

    let mime = mime_guess::from_path(&canonical_file).first_or_octet_stream();
    let file_len = metadata.len();
    let requested_range = parse_http_byte_range(range_header, file_len)
        .map_err(|message| (StatusCode::RANGE_NOT_SATISFIABLE, message))?;

    if let Some((start, end)) = requested_range {
        let mut file = tokio::fs::File::open(&canonical_file).await.map_err(|e| {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("打开文件失败: {e}"),
            )
        })?;
        file.seek(SeekFrom::Start(start)).await.map_err(|e| {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("定位文件失败: {e}"),
            )
        })?;
        let size = end.saturating_sub(start).saturating_add(1);
        let mut bytes = vec![0u8; size as usize];
        file.read_exact(&mut bytes).await.map_err(|e| {
            (
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("读取分段文件失败: {e}"),
            )
        })?;

        let mut response = (StatusCode::PARTIAL_CONTENT, bytes).into_response();
        let headers = response.headers_mut();
        headers.insert(
            header::CONTENT_TYPE,
            HeaderValue::from_str(mime.as_ref())
                .unwrap_or_else(|_| HeaderValue::from_static("application/octet-stream")),
        );
        headers.insert(header::ACCEPT_RANGES, HeaderValue::from_static("bytes"));
        headers.insert(
            header::CONTENT_RANGE,
            HeaderValue::from_str(&format!("bytes {start}-{end}/{file_len}"))
                .unwrap_or_else(|_| HeaderValue::from_static("bytes */*")),
        );
        headers.insert(
            header::CONTENT_LENGTH,
            HeaderValue::from_str(&size.to_string())
                .unwrap_or_else(|_| HeaderValue::from_static("0")),
        );
        return Ok(attach_image_cache_headers(response, &etag));
    }

    let bytes = tokio::fs::read(&canonical_file).await.map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("读取文件失败: {e}"),
        )
    })?;
    let mut response = ([(header::CONTENT_TYPE, mime.as_ref())], bytes).into_response();
    response
        .headers_mut()
        .insert(header::ACCEPT_RANGES, HeaderValue::from_static("bytes"));
    Ok(attach_image_cache_headers(response, &etag))
}

async fn read_preview_photo(
    state: &AppState,
    user_id: i64,
    request_headers: &HeaderMap,
    path: &str,
    size: PreviewSize,
) -> Result<Response, (StatusCode, String)> {
    let canonical_file = resolve_indexed_photo_path(state, user_id, path).await?;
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

    let source_file = canonical_file.clone();
    let cache_dir = state.preview_cache_dir.clone();
    let max_edge = size.max_edge();
    let cache_tag = size.cache_tag().to_string();
    let media_kind = detect_media_kind(&canonical_file)
        .ok_or((StatusCode::BAD_REQUEST, "不支持的媒体类型".to_string()))?;
    let _permit = acquire_preview_permit(state).await?;

    let preview_result = tokio::task::spawn_blocking({
        let source_file = source_file.clone();
        let cache_dir = cache_dir.clone();
        let cache_tag = cache_tag.clone();
        move || match media_kind {
            MediaKind::Image => {
                generate_vips_preview(&source_file, &cache_dir, max_edge, &cache_tag)
            }
            MediaKind::Video => {
                generate_ffmpeg_preview(&source_file, &cache_dir, max_edge, &cache_tag)
            }
        }
    })
    .await
    .map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("媒体预览任务失败: {e}"),
        )
    })?;
    let bytes = preview_result.map_err(|e| {
        (
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("生成预览失败: {e}"),
        )
    })?;

    let response = ([(header::CONTENT_TYPE, "image/jpeg")], bytes).into_response();
    Ok(attach_image_cache_headers(response, &etag))
}

async fn acquire_preview_permit(
    state: &AppState,
) -> Result<OwnedSemaphorePermit, (StatusCode, String)> {
    state
        .preview_workers
        .clone()
        .acquire_owned()
        .await
        .map_err(|e| {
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
    user_id: i64,
    path: &str,
) -> Result<PathBuf, (StatusCode, String)> {
    let canonical = PathBuf::from(path)
        .canonicalize()
        .map_err(|_| (StatusCode::NOT_FOUND, "文件不存在或路径非法".to_string()))?;
    let canonical_text = canonical.to_string_lossy().to_string();

    let indexed = is_indexed_photo_path(state.db_path.clone(), user_id, canonical_text).await?;
    if !indexed {
        return Err((StatusCode::FORBIDDEN, "媒体未被索引，拒绝访问".to_string()));
    }

    Ok(canonical)
}

fn generate_vips_preview(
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
    let cache_file = resolve_absolute_path(&cache_dir.join(format!("{key:x}.jpg")))?;
    if let Some(parent) = cache_file.parent() {
        // 兜底确保输出目录始终存在，避免 vipsthumbnail 写文件失败。
        std::fs::create_dir_all(parent)?;
    }
    if cache_file.exists() {
        let cached = std::fs::read(&cache_file)?;
        if is_valid_preview_bytes(&cached) {
            return Ok(cached);
        }
        // 命中坏缓存：删除后重建，避免客户端持续拿到不可解码数据。
        let _ = std::fs::remove_file(&cache_file);
    }

    if !command_exists("vipsthumbnail") {
        return Err(anyhow!(
            "未检测到 vipsthumbnail，请先安装 libvips-tools 或等效命令"
        ));
    }

    run_vips_convert(source_file, &cache_file, max_edge)
}

fn generate_ffmpeg_preview(
    source_file: &Path,
    cache_dir: &Path,
    max_edge: u32,
    cache_tag: &str,
) -> anyhow::Result<Vec<u8>> {
    std::fs::create_dir_all(cache_dir)?;

    let metadata = std::fs::metadata(source_file)?;
    let mut hasher = DefaultHasher::new();
    "ffmpeg".hash(&mut hasher);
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
    let cache_file = resolve_absolute_path(&cache_dir.join(format!("{key:x}.jpg")))?;
    if cache_file.exists() {
        let cached = std::fs::read(&cache_file)?;
        if is_valid_preview_bytes(&cached) {
            return Ok(cached);
        }
        let _ = std::fs::remove_file(&cache_file);
    }

    if !command_exists("ffmpeg") {
        return Err(anyhow!("未检测到 ffmpeg，无法生成视频封面"));
    }

    run_ffmpeg_convert(source_file, &cache_file, max_edge)
}

fn run_vips_convert(
    source_file: &Path,
    output_file: &Path,
    max_edge: u32,
) -> anyhow::Result<Vec<u8>> {
    if let Some(parent) = output_file.parent() {
        std::fs::create_dir_all(parent)?;
    }

    let unique = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|value| value.as_nanos())
        .unwrap_or(0);
    let tmp_name = format!(
        "{}.tmp-{}-{unique}.jpg",
        output_file
            .file_name()
            .and_then(|name| name.to_str())
            .unwrap_or("preview"),
        std::process::id()
    );
    let tmp_file = output_file.with_file_name(tmp_name);
    let output = format!("{}[Q=88]", tmp_file.to_string_lossy());
    let status = Command::new("vipsthumbnail")
        .arg(source_file)
        .arg("--size")
        .arg(format!("{max_edge}x{max_edge}"))
        .arg("-o")
        .arg(output)
        .status()
        .with_context(|| "调用 vipsthumbnail 失败")?;

    if !status.success() || !tmp_file.exists() {
        let _ = std::fs::remove_file(&tmp_file);
        return Err(anyhow!("vipsthumbnail 执行失败，无法生成预览图"));
    }

    let generated = std::fs::read(&tmp_file)?;
    if !is_valid_preview_bytes(&generated) {
        let _ = std::fs::remove_file(&tmp_file);
        return Err(anyhow!("vipsthumbnail 输出无效或不完整"));
    }

    // 若其他并发请求已写入有效缓存，直接复用，避免相互覆盖。
    if output_file.exists() {
        if let Ok(existing) = std::fs::read(output_file) {
            if is_valid_preview_bytes(&existing) {
                let _ = std::fs::remove_file(&tmp_file);
                return Ok(existing);
            }
        }
    }

    // 原子替换：避免读取到“写入中的半文件”。
    let _ = std::fs::remove_file(output_file);
    std::fs::rename(&tmp_file, output_file).or_else(|_| {
        std::fs::write(output_file, &generated)?;
        let _ = std::fs::remove_file(&tmp_file);
        Ok::<(), std::io::Error>(())
    })?;

    Ok(generated)
}

fn run_ffmpeg_convert(
    source_file: &Path,
    output_file: &Path,
    max_edge: u32,
) -> anyhow::Result<Vec<u8>> {
    if let Some(parent) = output_file.parent() {
        std::fs::create_dir_all(parent)?;
    }

    let unique = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|value| value.as_nanos())
        .unwrap_or(0);
    let tmp_name = format!(
        "{}.tmp-{}-{unique}.jpg",
        output_file
            .file_name()
            .and_then(|name| name.to_str())
            .unwrap_or("preview"),
        std::process::id()
    );
    let tmp_file = output_file.with_file_name(tmp_name);
    let scale_filter = format!("{max_edge}:{max_edge}:force_original_aspect_ratio=decrease");
    let status = Command::new("ffmpeg")
        .arg("-hide_banner")
        .arg("-loglevel")
        .arg("error")
        .arg("-ss")
        .arg("1")
        .arg("-i")
        .arg(source_file)
        .arg("-vf")
        .arg(format!("scale={scale_filter}"))
        .arg("-frames:v")
        .arg("1")
        .arg("-q:v")
        .arg("4")
        .arg("-y")
        .arg(&tmp_file)
        .status()
        .with_context(|| "调用 ffmpeg 失败")?;

    if !status.success() || !tmp_file.exists() {
        let _ = std::fs::remove_file(&tmp_file);
        return Err(anyhow!("ffmpeg 执行失败，无法生成视频封面"));
    }

    let generated = std::fs::read(&tmp_file)?;
    if !is_valid_preview_bytes(&generated) {
        let _ = std::fs::remove_file(&tmp_file);
        return Err(anyhow!("ffmpeg 输出无效或不完整"));
    }

    if output_file.exists() {
        if let Ok(existing) = std::fs::read(output_file) {
            if is_valid_preview_bytes(&existing) {
                let _ = std::fs::remove_file(&tmp_file);
                return Ok(existing);
            }
        }
    }

    let _ = std::fs::remove_file(output_file);
    std::fs::rename(&tmp_file, output_file).or_else(|_| {
        std::fs::write(output_file, &generated)?;
        let _ = std::fs::remove_file(&tmp_file);
        Ok::<(), std::io::Error>(())
    })?;

    Ok(generated)
}

fn is_valid_preview_bytes(bytes: &[u8]) -> bool {
    // 最小 JPEG 结构校验：SOI + EOI，过滤截断/坏缓存。
    if bytes.len() < 4 {
        return false;
    }
    bytes[0] == 0xFF
        && bytes[1] == 0xD8
        && bytes[bytes.len() - 2] == 0xFF
        && bytes[bytes.len() - 1] == 0xD9
}

fn available_preview_tools() -> Vec<String> {
    let mut out = Vec::new();
    if command_exists("vipsthumbnail") {
        out.push("vipsthumbnail".to_string());
    }
    if command_exists("ffmpeg") {
        out.push("ffmpeg".to_string());
    }
    if command_exists("ffprobe") {
        out.push("ffprobe".to_string());
    }
    out
}

fn command_exists(name: &str) -> bool {
    Command::new(name).arg("--version").status().is_ok() || Command::new(name).status().is_ok()
}

fn resolve_absolute_path(path: &Path) -> anyhow::Result<PathBuf> {
    if path.is_absolute() {
        Ok(path.to_path_buf())
    } else {
        Ok(std::env::current_dir()?.join(path))
    }
}

async fn is_indexed_photo_path(
    db_path: PathBuf,
    user_id: i64,
    path: String,
) -> Result<bool, (StatusCode, String)> {
    tokio::task::spawn_blocking(move || {
        let conn = open_db(&db_path)?;
        let mut stmt = conn.prepare(
            "SELECT EXISTS(
               SELECT 1 FROM photo_sources
               WHERE user_id = ?1 AND path = ?2
             )",
        )?;
        let exists: i64 = stmt.query_row(params![user_id, path], |row| row.get(0))?;
        Ok::<bool, anyhow::Error>(exists == 1)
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
            format!("路径校验失败: {e}"),
        )
    })
}

async fn require_login(
    headers: &HeaderMap,
    state: &AppState,
) -> Result<SessionInfo, (StatusCode, String)> {
    let token = extract_bearer_token(headers)?;
    validate_session(state, &token).await.ok_or((
        StatusCode::UNAUTHORIZED,
        "登录已过期，请重新登录".to_string(),
    ))
}

async fn require_admin(
    headers: &HeaderMap,
    state: &AppState,
) -> Result<SessionInfo, (StatusCode, String)> {
    let session = require_login(headers, state).await?;
    if !session.is_admin {
        return Err((StatusCode::FORBIDDEN, "仅管理员可执行该操作".to_string()));
    }
    Ok(session)
}

async fn require_login_with_optional_token(
    headers: &HeaderMap,
    token: Option<&str>,
    state: &AppState,
) -> Result<SessionInfo, (StatusCode, String)> {
    if let Some(token) = token {
        if token.is_empty() {
            return Err((StatusCode::UNAUTHORIZED, "token 不能为空".to_string()));
        }

        return validate_session(state, token).await.ok_or((
            StatusCode::UNAUTHORIZED,
            "登录已过期，请重新登录".to_string(),
        ));
    }

    require_login(headers, state).await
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

async fn validate_session(state: &AppState, token: &str) -> Option<SessionInfo> {
    let now = now_ts();
    let mut sessions = state.sessions.write().await;
    sessions.retain(|_, session| session.expires_at > now);
    sessions.get(token).cloned()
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

fn collect_system_info() -> anyhow::Result<SystemInfoResponse> {
    let refresh_kind = RefreshKind::new()
        .with_cpu(CpuRefreshKind::everything())
        .with_memory(MemoryRefreshKind::everything())
        .with_processes(ProcessRefreshKind::everything());
    let mut system = System::new_with_specifics(refresh_kind);

    system.refresh_memory();
    system.refresh_cpu();
    // CPU 占用率需要两次采样间隔才能更准确。
    std::thread::sleep(Duration::from_millis(180));
    system.refresh_cpu();
    system.refresh_processes_specifics(ProcessRefreshKind::everything());

    let cpu_cores = system.cpus().len();
    let cpu_usage_percent = if cpu_cores == 0 {
        0.0
    } else {
        system.cpus().iter().map(|cpu| cpu.cpu_usage()).sum::<f32>() / cpu_cores as f32
    };

    let process = sysinfo::get_current_pid()
        .ok()
        .and_then(|pid| system.process(pid));
    let process_memory_bytes = process.map(|p| p.memory()).unwrap_or(0);
    let process_virtual_memory_bytes = process.map(|p| p.virtual_memory()).unwrap_or(0);
    let process_cpu_usage_percent = process.map(|p| p.cpu_usage()).unwrap_or(0.0);

    let disks = Disks::new_with_refreshed_list();
    let disk_infos = disks
        .list()
        .iter()
        .map(|disk| {
            let total = disk.total_space();
            let available = disk.available_space();
            SystemDiskInfo {
                name: disk.name().to_string_lossy().to_string(),
                mount_point: disk.mount_point().to_string_lossy().to_string(),
                file_system: disk.file_system().to_string_lossy().to_string(),
                total_bytes: total,
                available_bytes: available,
                used_bytes: total.saturating_sub(available),
            }
        })
        .collect::<Vec<_>>();

    Ok(SystemInfoResponse {
        hostname: System::host_name().unwrap_or_else(|| "unknown".to_string()),
        os_name: System::name().unwrap_or_else(|| "unknown".to_string()),
        os_version: System::os_version().unwrap_or_else(|| "unknown".to_string()),
        kernel_version: System::kernel_version().unwrap_or_else(|| "unknown".to_string()),
        uptime_secs: System::uptime(),
        cpu_cores,
        cpu_usage_percent,
        total_memory_bytes: system.total_memory(),
        used_memory_bytes: system.used_memory(),
        total_swap_bytes: system.total_swap(),
        used_swap_bytes: system.used_swap(),
        process_memory_bytes,
        process_virtual_memory_bytes,
        process_cpu_usage_percent,
        disks: disk_infos,
    })
}

struct IngestedUpload {
    path: String,         // 绝对路径
    file_name: String,    // 文件名
    file_size: i64,       // 文件字节数
    modified_ts: i64,     // 文件修改时间（秒）
    content_hash: String, // 内容哈希
    deduped: bool,        // 是否和已有内容去重
}

fn normalize_modified_ts_override(raw: Option<i64>) -> Result<Option<i64>, (StatusCode, String)> {
    let Some(parsed) = raw else {
        return Ok(None);
    };
    if parsed < 0 {
        return Err((
            StatusCode::BAD_REQUEST,
            "modified_ts 不能小于 0".to_string(),
        ));
    }

    // 兼容毫秒时间戳，统一转换成秒。
    let normalized = if parsed > 10_000_000_000 {
        parsed / 1000
    } else {
        parsed
    };
    Ok(Some(normalized))
}

fn normalize_album_relative_folder(raw: Option<&str>) -> Result<PathBuf, (StatusCode, String)> {
    let Some(value) = raw else {
        return Ok(PathBuf::new());
    };
    let trimmed = value.trim();
    if trimmed.is_empty() {
        return Ok(PathBuf::new());
    }

    sanitize_relative_path(trimmed)
        .map_err(|error| (StatusCode::BAD_REQUEST, format!("folder 参数非法: {error}")))
}

fn pathbuf_to_relative_text(path: &Path) -> String {
    if path.as_os_str().is_empty() {
        return String::new();
    }
    path.to_string_lossy().replace('\\', "/")
}

fn escape_sqlite_like_pattern(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for ch in raw.chars() {
        match ch {
            '%' | '_' | '\\' => {
                out.push('\\');
                out.push(ch);
            }
            _ => out.push(ch),
        }
    }
    out
}

fn sanitize_file_name(file_name: &str) -> String {
    let cleaned = file_name
        .chars()
        .map(|ch| match ch {
            '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|' => '_',
            _ if ch.is_control() => '_',
            _ => ch,
        })
        .collect::<String>();
    cleaned.trim().to_string()
}

fn sanitize_relative_path(input: &str) -> anyhow::Result<PathBuf> {
    let normalized = input.replace('\\', "/");
    let mut out = PathBuf::new();
    for component in Path::new(&normalized).components() {
        match component {
            std::path::Component::Normal(segment) => out.push(segment),
            std::path::Component::CurDir => {}
            _ => return Err(anyhow!("路径不能包含绝对路径或父级跳转")),
        }
    }

    if out.as_os_str().is_empty() {
        return Err(anyhow!("相对路径不能为空"));
    }
    Ok(out)
}

fn build_upload_relative_path(
    relative_path: Option<&str>,
    album_name: Option<&str>,
    original_name: &str,
) -> Result<PathBuf, String> {
    if let Some(raw_relative_path) = relative_path {
        let trimmed = raw_relative_path.trim();
        if !trimmed.is_empty() {
            return sanitize_relative_path(trimmed).map_err(|e| format!("relative_path 非法: {e}"));
        }
    }

    let safe_file_name = {
        let cleaned = sanitize_file_name(original_name);
        if cleaned.is_empty() {
            format!("upload-{}.bin", now_ts())
        } else {
            cleaned
        }
    };

    if let Some(raw_album_name) = album_name {
        let trimmed = raw_album_name.trim();
        if !trimmed.is_empty() {
            let mut base =
                sanitize_relative_path(trimmed).map_err(|e| format!("album_name 非法: {e}"))?;
            base.push(safe_file_name);
            return Ok(base);
        }
    }

    Ok(PathBuf::from(safe_file_name))
}

fn normalize_tag_name(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let collapsed = trimmed
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .to_ascii_lowercase();
    if collapsed.is_empty() {
        None
    } else {
        Some(collapsed)
    }
}

fn fill_photo_tags(conn: &Connection, user_id: i64, items: &mut [PhotoItem]) -> anyhow::Result<()> {
    for item in items.iter_mut() {
        let tags = fetch_photo_tags_by_photo_id(conn, user_id, item.id).unwrap_or_default();
        let location_names = tags
            .iter()
            .filter(|tag| tag.source == "location")
            .map(|tag| tag.name.clone())
            .collect::<Vec<_>>();
        item.location_label = if location_names.is_empty() {
            None
        } else {
            Some(location_names.join(" / "))
        };
        item.tags = tags;
    }
    Ok(())
}

fn resolve_photo_hash_by_id(
    conn: &Connection,
    user_id: i64,
    photo_id: i64,
) -> anyhow::Result<String> {
    conn.query_row(
        "SELECT content_hash
         FROM photos
         WHERE user_id = ?1 AND id = ?2",
        params![user_id, photo_id],
        |row| row.get::<_, String>(0),
    )
    .optional()?
    .ok_or_else(|| anyhow!("照片不存在"))
}

fn resolve_photo_hash_by_id_tx(
    tx: &rusqlite::Transaction<'_>,
    user_id: i64,
    photo_id: i64,
) -> anyhow::Result<String> {
    tx.query_row(
        "SELECT content_hash
         FROM photos
         WHERE user_id = ?1 AND id = ?2",
        params![user_id, photo_id],
        |row| row.get::<_, String>(0),
    )
    .optional()?
    .ok_or_else(|| anyhow!("照片不存在"))
}

fn fetch_photo_tags_by_photo_id(
    conn: &Connection,
    user_id: i64,
    photo_id: i64,
) -> anyhow::Result<Vec<TagItem>> {
    let content_hash = resolve_photo_hash_by_id(conn, user_id, photo_id)?;
    let mut stmt = conn.prepare(
        "SELECT t.id, t.name, t.source
         FROM photo_tags pt
         JOIN tags t
           ON t.id = pt.tag_id
          AND t.user_id = pt.user_id
         WHERE pt.user_id = ?1
           AND pt.content_hash = ?2
         ORDER BY t.source ASC, t.name COLLATE NOCASE ASC, t.id ASC",
    )?;
    let rows = stmt.query_map(params![user_id, content_hash], |row| {
        Ok(TagItem {
            id: row.get(0)?,
            name: row.get(1)?,
            source: row.get(2)?,
        })
    })?;
    let mut out = Vec::new();
    for row in rows {
        out.push(row?);
    }
    Ok(out)
}

fn upsert_tag(
    tx: &rusqlite::Transaction<'_>,
    user_id: i64,
    name: &str,
    source: &str,
    now: i64,
) -> anyhow::Result<i64> {
    let name_norm = normalize_tag_name(name).ok_or_else(|| anyhow!("标签名不能为空"))?;
    tx.execute(
        "INSERT INTO tags(user_id, name, name_norm, source, created_at, updated_at)
         VALUES(?1, ?2, ?3, ?4, ?5, ?5)
         ON CONFLICT(user_id, name_norm, source)
         DO UPDATE SET name = excluded.name, updated_at = excluded.updated_at",
        params![user_id, name.trim(), name_norm, source, now],
    )?;
    let tag_id: i64 = tx.query_row(
        "SELECT id
         FROM tags
         WHERE user_id = ?1 AND name_norm = ?2 AND source = ?3",
        params![user_id, name_norm, source],
        |row| row.get(0),
    )?;
    Ok(tag_id)
}

fn cleanup_unused_tags_with_tx(tx: &rusqlite::Transaction<'_>, user_id: i64) -> anyhow::Result<()> {
    tx.execute(
        "DELETE FROM tags
         WHERE user_id = ?1
           AND id NOT IN (
             SELECT tag_id
             FROM photo_tags
             WHERE user_id = ?1
           )",
        params![user_id],
    )?;
    Ok(())
}

fn update_manual_tags_for_photo_id(
    conn: &Connection,
    user_id: i64,
    photo_id: i64,
    tags: &[String],
) -> anyhow::Result<()> {
    let now = now_ts();
    let tx = conn.unchecked_transaction()?;
    let content_hash = resolve_photo_hash_by_id_tx(&tx, user_id, photo_id)?;

    tx.execute(
        "DELETE FROM photo_tags
         WHERE user_id = ?1
           AND content_hash = ?2
           AND tag_id IN (
             SELECT id
             FROM tags
             WHERE user_id = ?1 AND source = 'manual'
           )",
        params![user_id, content_hash],
    )?;

    let mut seen = HashSet::<String>::new();
    for raw in tags {
        let normalized = normalize_tag_name(raw);
        let Some(name_norm) = normalized else {
            continue;
        };
        if !seen.insert(name_norm) {
            continue;
        }
        let tag_id = upsert_tag(&tx, user_id, raw, "manual", now)?;
        tx.execute(
            "INSERT INTO photo_tags(user_id, content_hash, tag_id, created_at, updated_at)
             VALUES(?1, ?2, ?3, ?4, ?4)
             ON CONFLICT(user_id, content_hash, tag_id)
             DO UPDATE SET updated_at = excluded.updated_at",
            params![user_id, content_hash, tag_id, now],
        )?;
    }
    cleanup_unused_tags_with_tx(&tx, user_id)?;
    tx.commit()?;
    Ok(())
}

fn delete_manual_tag_for_photo_id(
    conn: &Connection,
    user_id: i64,
    photo_id: i64,
    tag_id: i64,
) -> anyhow::Result<()> {
    let tx = conn.unchecked_transaction()?;
    let content_hash = resolve_photo_hash_by_id_tx(&tx, user_id, photo_id)?;
    tx.execute(
        "DELETE FROM photo_tags
         WHERE user_id = ?1
           AND content_hash = ?2
           AND tag_id = ?3
           AND tag_id IN (
             SELECT id
             FROM tags
             WHERE user_id = ?1 AND source = 'manual'
           )",
        params![user_id, content_hash, tag_id],
    )?;
    cleanup_unused_tags_with_tx(&tx, user_id)?;
    tx.commit()?;
    Ok(())
}

fn apply_location_tags_for_content_hash(
    conn: &Connection,
    user_id: i64,
    content_hash: &str,
    labels: &[String],
    now: i64,
) -> anyhow::Result<()> {
    let tx = conn.unchecked_transaction()?;
    tx.execute(
        "DELETE FROM photo_tags
         WHERE user_id = ?1
           AND content_hash = ?2
           AND tag_id IN (
             SELECT id
             FROM tags
             WHERE user_id = ?1 AND source = 'location'
           )",
        params![user_id, content_hash],
    )?;

    let mut seen = HashSet::<String>::new();
    for label in labels {
        let normalized = normalize_tag_name(label);
        let Some(name_norm) = normalized else {
            continue;
        };
        if !seen.insert(name_norm) {
            continue;
        }
        let tag_id = upsert_tag(&tx, user_id, label, "location", now)?;
        tx.execute(
            "INSERT INTO photo_tags(user_id, content_hash, tag_id, created_at, updated_at)
             VALUES(?1, ?2, ?3, ?4, ?4)
             ON CONFLICT(user_id, content_hash, tag_id)
             DO UPDATE SET updated_at = excluded.updated_at",
            params![user_id, content_hash, tag_id, now],
        )?;
    }
    cleanup_unused_tags_with_tx(&tx, user_id)?;
    tx.commit()?;
    Ok(())
}

#[derive(Clone, Default)]
struct GeoAddressParts {
    country: Option<String>,
    state: Option<String>,
    city: Option<String>,
    district: Option<String>,
}

impl GeoAddressParts {
    fn labels(&self) -> Vec<String> {
        let mut out = Vec::new();
        let mut seen = HashSet::new();
        for text in [
            self.country.as_ref(),
            self.state.as_ref(),
            self.city.as_ref(),
            self.district.as_ref(),
        ]
        .into_iter()
        .flatten()
        {
            let key = normalize_tag_name(text).unwrap_or_default();
            if key.is_empty() || !seen.insert(key) {
                continue;
            }
            out.push(text.clone());
        }
        out
    }
}

fn pick_json_text(address: &serde_json::Value, keys: &[&str]) -> Option<String> {
    for key in keys {
        let value = address.get(*key).and_then(|item| item.as_str())?;
        let trimmed = value.trim();
        if !trimmed.is_empty() {
            return Some(trimmed.to_string());
        }
    }
    None
}

fn fetch_reverse_geocode_via_curl(
    config: &GeocodeConfig,
    latitude: f64,
    longitude: f64,
) -> anyhow::Result<GeoAddressParts> {
    if !command_exists("curl") {
        return Err(anyhow!("未检测到 curl，无法执行地名反查"));
    }
    let sep = if config.endpoint.contains('?') {
        "&"
    } else {
        "?"
    };
    let url = format!(
        "{}{}lat={:.7}&lon={:.7}&format=jsonv2&addressdetails=1&accept-language={}",
        config.endpoint, sep, latitude, longitude, config.lang
    );
    let output = Command::new("curl")
        .arg("-sS")
        .arg("--max-time")
        .arg(config.timeout_secs.to_string())
        .arg("-A")
        .arg(&config.user_agent)
        .arg(url)
        .output()
        .with_context(|| "调用反查服务失败")?;
    if !output.status.success() {
        return Err(anyhow!("反查服务返回失败状态"));
    }
    let payload: serde_json::Value =
        serde_json::from_slice(&output.stdout).with_context(|| "解析反查响应失败")?;
    let address = payload
        .get("address")
        .ok_or_else(|| anyhow!("反查响应缺少 address 字段"))?;

    let mut parts = GeoAddressParts {
        country: pick_json_text(address, &["country"]),
        state: pick_json_text(address, &["state", "province", "region"]),
        city: pick_json_text(address, &["city", "town", "village", "municipality"]),
        district: pick_json_text(address, &["district", "city_district", "county", "suburb"]),
    };

    if parts.country.is_none()
        && parts.state.is_none()
        && parts.city.is_none()
        && parts.district.is_none()
    {
        if let Some(display_name) = payload.get("display_name").and_then(|item| item.as_str()) {
            let first = display_name
                .split(',')
                .next()
                .map(str::trim)
                .filter(|value| !value.is_empty())
                .map(|value| value.to_string());
            parts.city = first;
        }
    }

    Ok(parts)
}

fn reverse_geocode_labels_with_cache(
    conn: &Connection,
    config: &GeocodeConfig,
    latitude: f64,
    longitude: f64,
) -> anyhow::Result<Vec<String>> {
    let now = now_ts();
    let lat_bucket = (latitude * 10_000.0).round() as i64;
    let lng_bucket = (longitude * 10_000.0).round() as i64;

    let cached = conn
        .query_row(
            "SELECT country, state, city, district, status, retry_count, next_retry_at
             FROM geo_reverse_cache
             WHERE lat_bucket = ?1 AND lng_bucket = ?2 AND lang = ?3",
            params![lat_bucket, lng_bucket, config.lang],
            |row| {
                Ok((
                    row.get::<_, Option<String>>(0)?,
                    row.get::<_, Option<String>>(1)?,
                    row.get::<_, Option<String>>(2)?,
                    row.get::<_, Option<String>>(3)?,
                    row.get::<_, String>(4)?,
                    row.get::<_, i64>(5)?,
                    row.get::<_, i64>(6)?,
                ))
            },
        )
        .optional()?;

    if let Some((country, state, city, district, status, _retry_count, next_retry_at)) =
        cached.as_ref()
    {
        if status == "success" {
            let parts = GeoAddressParts {
                country: country.clone(),
                state: state.clone(),
                city: city.clone(),
                district: district.clone(),
            };
            return Ok(parts.labels());
        }
        if status == "failed" && *next_retry_at > now {
            return Err(anyhow!("反查缓存尚未到重试时间"));
        }
    }

    match fetch_reverse_geocode_via_curl(config, latitude, longitude) {
        Ok(parts) => {
            conn.execute(
                "INSERT INTO geo_reverse_cache(
                    lat_bucket, lng_bucket, lang,
                    country, state, city, district,
                    status, retry_count, next_retry_at, last_error, resolved_at
                 ) VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, 'success', 0, 0, NULL, ?8)
                 ON CONFLICT(lat_bucket, lng_bucket, lang)
                 DO UPDATE SET
                    country = excluded.country,
                    state = excluded.state,
                    city = excluded.city,
                    district = excluded.district,
                    status = 'success',
                    retry_count = 0,
                    next_retry_at = 0,
                    last_error = NULL,
                    resolved_at = excluded.resolved_at",
                params![
                    lat_bucket,
                    lng_bucket,
                    config.lang,
                    parts.country,
                    parts.state,
                    parts.city,
                    parts.district,
                    now
                ],
            )?;
            Ok(parts.labels())
        }
        Err(error) => {
            let retry_count = cached.as_ref().map(|row| row.5).unwrap_or(0) + 1;
            let next_retry_at = now + geo_retry_backoff_secs(retry_count);
            conn.execute(
                "INSERT INTO geo_reverse_cache(
                    lat_bucket, lng_bucket, lang,
                    country, state, city, district,
                    status, retry_count, next_retry_at, last_error, resolved_at
                 ) VALUES(?1, ?2, ?3, NULL, NULL, NULL, NULL, 'failed', ?4, ?5, ?6, ?7)
                 ON CONFLICT(lat_bucket, lng_bucket, lang)
                 DO UPDATE SET
                    status = 'failed',
                    retry_count = excluded.retry_count,
                    next_retry_at = excluded.next_retry_at,
                    last_error = excluded.last_error,
                    resolved_at = excluded.resolved_at",
                params![
                    lat_bucket,
                    lng_bucket,
                    config.lang,
                    retry_count,
                    next_retry_at,
                    error.to_string(),
                    now
                ],
            )?;
            Err(error)
        }
    }
}

fn update_photo_geo_status(
    conn: &Connection,
    user_id: i64,
    content_hash: &str,
    payload: &PhotoGeoStatusUpdate<'_>,
) -> anyhow::Result<()> {
    conn.execute(
        "UPDATE photos
         SET geo_tag_status = ?1,
             geo_retry_count = ?2,
             geo_next_retry_at = ?3,
             geo_last_error = ?4,
             geo_tag_updated_at = ?5
         WHERE user_id = ?6 AND content_hash = ?7",
        params![
            payload.status,
            payload.retry_count,
            payload.next_retry_at,
            payload.last_error.clone(),
            payload.updated_at,
            user_id,
            content_hash
        ],
    )?;
    Ok(())
}

struct PhotoGeoStatusUpdate<'a> {
    status: &'a str,
    retry_count: i64,
    next_retry_at: i64,
    last_error: Option<String>,
    updated_at: i64,
}

fn sync_geo_tag_tasks(conn: &Connection, user_id: Option<i64>, now: i64) -> anyhow::Result<()> {
    if let Some(uid) = user_id {
        sync_geo_tag_tasks_for_user(conn, uid, now)?;
    } else {
        let mut stmt = conn.prepare("SELECT id FROM users")?;
        let rows = stmt.query_map([], |row| row.get::<_, i64>(0))?;
        for row in rows {
            sync_geo_tag_tasks_for_user(conn, row?, now)?;
        }
    }
    Ok(())
}

fn sync_geo_tag_tasks_for_user(conn: &Connection, user_id: i64, now: i64) -> anyhow::Result<()> {
    conn.execute(
        "DELETE FROM geo_tag_tasks
         WHERE user_id = ?1
           AND content_hash NOT IN (
             SELECT content_hash
             FROM photos
             WHERE user_id = ?1
           )",
        params![user_id],
    )?;
    conn.execute(
        "INSERT INTO geo_tag_tasks(
            user_id, content_hash, latitude, longitude,
            status, retry_count, next_retry_at, last_error, created_at, updated_at
         )
         SELECT user_id, content_hash, latitude, longitude,
                CASE
                  WHEN latitude IS NULL OR longitude IS NULL THEN 'no_geo'
                  ELSE 'pending'
                END,
                0, 0, NULL, ?2, ?2
         FROM photos
         WHERE user_id = ?1
         ON CONFLICT(user_id, content_hash)
         DO UPDATE SET
            latitude = excluded.latitude,
            longitude = excluded.longitude,
            status = CASE
              WHEN excluded.latitude IS NULL OR excluded.longitude IS NULL THEN 'no_geo'
              WHEN geo_tag_tasks.status = 'running' THEN 'pending'
              WHEN geo_tag_tasks.latitude IS NULL OR geo_tag_tasks.longitude IS NULL THEN 'pending'
              WHEN abs(geo_tag_tasks.latitude - excluded.latitude) > 0.000001
                OR abs(geo_tag_tasks.longitude - excluded.longitude) > 0.000001 THEN 'pending'
              ELSE geo_tag_tasks.status
            END,
            retry_count = CASE
              WHEN excluded.latitude IS NULL OR excluded.longitude IS NULL THEN 0
              WHEN geo_tag_tasks.status = 'running' THEN 0
              WHEN geo_tag_tasks.latitude IS NULL OR geo_tag_tasks.longitude IS NULL THEN 0
              WHEN abs(geo_tag_tasks.latitude - excluded.latitude) > 0.000001
                OR abs(geo_tag_tasks.longitude - excluded.longitude) > 0.000001 THEN 0
              ELSE geo_tag_tasks.retry_count
            END,
            next_retry_at = CASE
              WHEN excluded.latitude IS NULL OR excluded.longitude IS NULL THEN 0
              WHEN geo_tag_tasks.status = 'running' THEN 0
              WHEN geo_tag_tasks.latitude IS NULL OR geo_tag_tasks.longitude IS NULL THEN 0
              WHEN abs(geo_tag_tasks.latitude - excluded.latitude) > 0.000001
                OR abs(geo_tag_tasks.longitude - excluded.longitude) > 0.000001 THEN 0
              ELSE geo_tag_tasks.next_retry_at
            END,
            last_error = CASE
              WHEN excluded.latitude IS NULL OR excluded.longitude IS NULL THEN NULL
              WHEN geo_tag_tasks.status = 'running' THEN NULL
              WHEN geo_tag_tasks.latitude IS NULL OR geo_tag_tasks.longitude IS NULL THEN NULL
              WHEN abs(geo_tag_tasks.latitude - excluded.latitude) > 0.000001
                OR abs(geo_tag_tasks.longitude - excluded.longitude) > 0.000001 THEN NULL
              ELSE geo_tag_tasks.last_error
            END,
            updated_at = ?2",
        params![user_id, now],
    )?;

    conn.execute(
        "UPDATE photos
         SET geo_tag_status = COALESCE((
                 SELECT status
                 FROM geo_tag_tasks g
                 WHERE g.user_id = photos.user_id
                   AND g.content_hash = photos.content_hash
             ), 'pending'),
             geo_retry_count = COALESCE((
                 SELECT retry_count
                 FROM geo_tag_tasks g
                 WHERE g.user_id = photos.user_id
                   AND g.content_hash = photos.content_hash
             ), 0),
             geo_next_retry_at = COALESCE((
                 SELECT next_retry_at
                 FROM geo_tag_tasks g
                 WHERE g.user_id = photos.user_id
                   AND g.content_hash = photos.content_hash
             ), 0),
             geo_last_error = (
                 SELECT last_error
                 FROM geo_tag_tasks g
                 WHERE g.user_id = photos.user_id
                   AND g.content_hash = photos.content_hash
             ),
             geo_tag_updated_at = ?2
         WHERE user_id = ?1",
        params![user_id, now],
    )?;

    conn.execute(
        "DELETE FROM photo_tags
         WHERE user_id = ?1
           AND content_hash NOT IN (
             SELECT content_hash
             FROM photos
             WHERE user_id = ?1
           )",
        params![user_id],
    )?;
    conn.execute(
        "DELETE FROM tags
         WHERE user_id = ?1
           AND id NOT IN (
             SELECT tag_id
             FROM photo_tags
             WHERE user_id = ?1
           )",
        params![user_id],
    )?;
    Ok(())
}

fn refresh_user_photo_by_hash(
    tx: &rusqlite::Transaction<'_>,
    user_id: i64,
    content_hash: &str,
    now: i64,
) -> anyhow::Result<()> {
    let latest_source = {
        let mut stmt = tx.prepare(
            "SELECT path, file_name, file_size, modified_ts,
                    media_type, duration_ms, width, height, video_codec, audio_codec,
                    latitude, longitude
             FROM photo_sources
             WHERE user_id = ?1 AND content_hash = ?2
             ORDER BY modified_ts DESC, id DESC
             LIMIT 1",
        )?;
        stmt.query_row(params![user_id, content_hash], |row| {
            Ok((
                row.get::<_, String>(0)?,
                row.get::<_, String>(1)?,
                row.get::<_, i64>(2)?,
                row.get::<_, i64>(3)?,
                row.get::<_, String>(4)?,
                row.get::<_, Option<i64>>(5)?,
                row.get::<_, Option<i64>>(6)?,
                row.get::<_, Option<i64>>(7)?,
                row.get::<_, Option<String>>(8)?,
                row.get::<_, Option<String>>(9)?,
                row.get::<_, Option<f64>>(10)?,
                row.get::<_, Option<f64>>(11)?,
            ))
        })
        .optional()?
    };

    if let Some((
        path,
        file_name,
        file_size,
        modified_ts,
        media_type,
        duration_ms,
        width,
        height,
        video_codec,
        audio_codec,
        latitude,
        longitude,
    )) = latest_source
    {
        tx.execute(
            "INSERT INTO photos(
                user_id, content_hash, path, file_name,
                file_size, modified_ts,
                media_type, duration_ms, width, height, video_codec, audio_codec,
                latitude, longitude,
                created_at, updated_at
             ) VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?15)
             ON CONFLICT(user_id, content_hash)
             DO UPDATE SET
                path = excluded.path,
                file_name = excluded.file_name,
                file_size = excluded.file_size,
                modified_ts = excluded.modified_ts,
                media_type = excluded.media_type,
                duration_ms = excluded.duration_ms,
                width = excluded.width,
                height = excluded.height,
                video_codec = excluded.video_codec,
                audio_codec = excluded.audio_codec,
                latitude = excluded.latitude,
                longitude = excluded.longitude,
                updated_at = excluded.updated_at",
            params![
                user_id,
                content_hash,
                path,
                file_name,
                file_size,
                modified_ts,
                media_type,
                duration_ms,
                width,
                height,
                video_codec,
                audio_codec,
                latitude,
                longitude,
                now
            ],
        )?;
    } else {
        tx.execute(
            "DELETE FROM photos
             WHERE user_id = ?1 AND content_hash = ?2",
            params![user_id, content_hash],
        )?;
    }

    Ok(())
}

fn ingest_uploaded_photo(
    db_path: &Path,
    user_id: i64,
    file_path: &Path,
    relative_path: &str,
    album_name: Option<&str>,
    modified_ts_override: Option<i64>,
) -> anyhow::Result<IngestedUpload> {
    let conn = open_db(db_path)?;
    let tx = conn.unchecked_transaction()?;
    let now = now_ts();

    let canonical_file = file_path.canonicalize()?;
    let path_text = canonical_file.to_string_lossy().to_string();
    let metadata = std::fs::metadata(&canonical_file)?;

    let file_name = canonical_file
        .file_name()
        .and_then(|v| v.to_str())
        .unwrap_or_default()
        .to_string();
    let file_size = metadata.len() as i64;
    let modified_ts_fs = metadata
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0);
    let modified_ts = modified_ts_override.unwrap_or(modified_ts_fs);
    let media_info =
        extract_media_info(&canonical_file).ok_or_else(|| anyhow!("暂不支持该媒体格式"))?;
    let content_hash = compute_content_hash(&canonical_file)?;

    let old_hash: Option<String> = {
        let mut stmt = tx.prepare(
            "SELECT content_hash
             FROM photo_sources
             WHERE user_id = ?1 AND path = ?2",
        )?;
        stmt.query_row(params![user_id, &path_text], |row| row.get(0))
            .optional()?
    };

    tx.execute(
        "INSERT INTO photo_sources(
            user_id, root_id, path, content_hash,
            file_name, file_size, modified_ts,
            media_type, duration_ms, width, height, video_codec, audio_codec,
            latitude, longitude,
            last_seen_ts, created_at, updated_at
         ) VALUES(?1, NULL, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?15, ?15)
         ON CONFLICT(user_id, path)
         DO UPDATE SET
            content_hash = excluded.content_hash,
            file_name = excluded.file_name,
            file_size = excluded.file_size,
            modified_ts = excluded.modified_ts,
            media_type = excluded.media_type,
            duration_ms = excluded.duration_ms,
            width = excluded.width,
            height = excluded.height,
            video_codec = excluded.video_codec,
            audio_codec = excluded.audio_codec,
            latitude = excluded.latitude,
            longitude = excluded.longitude,
            last_seen_ts = excluded.last_seen_ts,
            updated_at = excluded.updated_at",
        params![
            user_id,
            &path_text,
            &content_hash,
            &file_name,
            file_size,
            modified_ts,
            &media_info.media_type,
            media_info.duration_ms,
            media_info.width,
            media_info.height,
            media_info.video_codec.clone(),
            media_info.audio_codec.clone(),
            media_info.latitude,
            media_info.longitude,
            now,
        ],
    )?;

    refresh_user_photo_by_hash(&tx, user_id, &content_hash, now)?;
    if let Some(old_hash) = old_hash {
        if old_hash != content_hash {
            refresh_user_photo_by_hash(&tx, user_id, &old_hash, now)?;
        }
    }

    let same_hash_count: i64 = tx.query_row(
        "SELECT COUNT(1)
         FROM photo_sources
         WHERE user_id = ?1 AND content_hash = ?2",
        params![user_id, &content_hash],
        |row| row.get(0),
    )?;

    tx.execute(
        "INSERT INTO backup_uploads(
            user_id, path, relative_path, album_name,
            file_size, modified_ts, content_hash,
            status, error_message, created_at, updated_at
         ) VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, 'success', NULL, ?8, ?8)",
        params![
            user_id,
            &path_text,
            relative_path,
            album_name,
            file_size,
            modified_ts,
            &content_hash,
            now
        ],
    )?;

    tx.commit()?;
    sync_geo_tag_tasks_for_user(&conn, user_id, now)?;

    Ok(IngestedUpload {
        path: canonical_file.to_string_lossy().to_string(),
        file_name,
        file_size,
        modified_ts,
        content_hash,
        deduped: same_hash_count > 1,
    })
}

fn open_db(db_path: &Path) -> anyhow::Result<Connection> {
    let conn = Connection::open(db_path)?;
    // 扫描期间会有长事务，适当拉长等待时间，减少瞬时写锁冲突导致的失败。
    conn.busy_timeout(Duration::from_secs(30))?;
    conn.execute_batch(
        "PRAGMA synchronous = NORMAL;
         PRAGMA foreign_keys = ON;",
    )?;
    Ok(conn)
}

fn init_db(db_path: &Path) -> anyhow::Result<()> {
    if let Some(parent) = db_path.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)?;
        }
    }

    let conn = open_db(db_path)?;
    // WAL 只需初始化设置一次。若每次新建连接都切换 journal_mode，容易在并发访问时触发锁竞争。
    conn.execute_batch("PRAGMA journal_mode = WAL;")?;

    if table_exists(&conn, "photos")? && !column_exists(&conn, "photos", "user_id")? {
        let legacy_name = format!("photos_legacy_{}", now_ts());
        conn.execute(&format!("ALTER TABLE photos RENAME TO {legacy_name}"), [])?;
    }

    conn.execute_batch(
        "
        CREATE TABLE IF NOT EXISTS users (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            username TEXT NOT NULL UNIQUE,
            password_hash TEXT NOT NULL,
            is_admin INTEGER NOT NULL DEFAULT 0,
            auto_scan_enabled INTEGER NOT NULL DEFAULT 0,
            scan_interval_secs INTEGER NOT NULL DEFAULT 900,
            next_scan_at INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS user_roots (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id INTEGER NOT NULL,
            root_path TEXT NOT NULL,
            enabled INTEGER NOT NULL DEFAULT 1,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            UNIQUE(user_id, root_path),
            FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS photo_sources (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id INTEGER NOT NULL,
            root_id INTEGER,
            path TEXT NOT NULL,
            content_hash TEXT NOT NULL,
            file_name TEXT NOT NULL,
            file_size INTEGER NOT NULL,
            modified_ts INTEGER NOT NULL,
            media_type TEXT NOT NULL DEFAULT 'image',
            duration_ms INTEGER,
            width INTEGER,
            height INTEGER,
            video_codec TEXT,
            audio_codec TEXT,
            latitude REAL,
            longitude REAL,
            last_seen_ts INTEGER NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            UNIQUE(user_id, path),
            FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE,
            FOREIGN KEY(root_id) REFERENCES user_roots(id) ON DELETE SET NULL
        );

        CREATE TABLE IF NOT EXISTS photos (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id INTEGER NOT NULL,
            content_hash TEXT NOT NULL,
            path TEXT NOT NULL,
            file_name TEXT NOT NULL,
            file_size INTEGER NOT NULL,
            modified_ts INTEGER NOT NULL,
            media_type TEXT NOT NULL DEFAULT 'image',
            duration_ms INTEGER,
            width INTEGER,
            height INTEGER,
            video_codec TEXT,
            audio_codec TEXT,
            latitude REAL,
            longitude REAL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            UNIQUE(user_id, content_hash),
            FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS backup_uploads (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id INTEGER NOT NULL,
            path TEXT NOT NULL,
            relative_path TEXT NOT NULL,
            album_name TEXT,
            file_size INTEGER NOT NULL,
            modified_ts INTEGER NOT NULL,
            content_hash TEXT NOT NULL,
            status TEXT NOT NULL,
            error_message TEXT,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS tags (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id INTEGER NOT NULL,
            name TEXT NOT NULL,
            name_norm TEXT NOT NULL,
            source TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            UNIQUE(user_id, name_norm, source),
            FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS photo_tags (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id INTEGER NOT NULL,
            content_hash TEXT NOT NULL,
            tag_id INTEGER NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            UNIQUE(user_id, content_hash, tag_id),
            FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE,
            FOREIGN KEY(tag_id) REFERENCES tags(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS geo_reverse_cache (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            lat_bucket INTEGER NOT NULL,
            lng_bucket INTEGER NOT NULL,
            lang TEXT NOT NULL,
            country TEXT,
            state TEXT,
            city TEXT,
            district TEXT,
            status TEXT NOT NULL,
            retry_count INTEGER NOT NULL DEFAULT 0,
            next_retry_at INTEGER NOT NULL DEFAULT 0,
            last_error TEXT,
            resolved_at INTEGER NOT NULL,
            UNIQUE(lat_bucket, lng_bucket, lang)
        );

        CREATE TABLE IF NOT EXISTS geo_tag_tasks (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id INTEGER NOT NULL,
            content_hash TEXT NOT NULL,
            latitude REAL,
            longitude REAL,
            status TEXT NOT NULL,
            retry_count INTEGER NOT NULL DEFAULT 0,
            next_retry_at INTEGER NOT NULL DEFAULT 0,
            last_error TEXT,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            UNIQUE(user_id, content_hash),
            FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
        );

        CREATE INDEX IF NOT EXISTS idx_users_next_scan_at
            ON users(auto_scan_enabled, next_scan_at);

        CREATE INDEX IF NOT EXISTS idx_roots_user_enabled
            ON user_roots(user_id, enabled);

        CREATE INDEX IF NOT EXISTS idx_sources_user_root_seen
            ON photo_sources(user_id, root_id, last_seen_ts);

        CREATE INDEX IF NOT EXISTS idx_sources_user_hash
            ON photo_sources(user_id, content_hash);

        CREATE INDEX IF NOT EXISTS idx_photos_user_modified
            ON photos(user_id, modified_ts DESC, id DESC);

        CREATE INDEX IF NOT EXISTS idx_photos_user_media_modified
            ON photos(user_id, media_type, modified_ts DESC, id DESC);

        CREATE INDEX IF NOT EXISTS idx_photos_user_geo
            ON photos(user_id, latitude, longitude);

        CREATE INDEX IF NOT EXISTS idx_backup_uploads_user_created
            ON backup_uploads(user_id, created_at DESC);

        CREATE INDEX IF NOT EXISTS idx_backup_uploads_user_status
            ON backup_uploads(user_id, status);

        CREATE INDEX IF NOT EXISTS idx_tags_user_source_name
            ON tags(user_id, source, name_norm);

        CREATE INDEX IF NOT EXISTS idx_photo_tags_user_hash
            ON photo_tags(user_id, content_hash);

        CREATE INDEX IF NOT EXISTS idx_photo_tags_user_tag
            ON photo_tags(user_id, tag_id);

        CREATE INDEX IF NOT EXISTS idx_geo_tag_tasks_user_status_retry
            ON geo_tag_tasks(user_id, status, next_retry_at);
        ",
    )?;

    ensure_column(&conn, "photo_sources", "latitude", "REAL")?;
    ensure_column(&conn, "photo_sources", "longitude", "REAL")?;
    ensure_column(
        &conn,
        "photo_sources",
        "media_type",
        "TEXT NOT NULL DEFAULT 'image'",
    )?;
    ensure_column(&conn, "photo_sources", "duration_ms", "INTEGER")?;
    ensure_column(&conn, "photo_sources", "width", "INTEGER")?;
    ensure_column(&conn, "photo_sources", "height", "INTEGER")?;
    ensure_column(&conn, "photo_sources", "video_codec", "TEXT")?;
    ensure_column(&conn, "photo_sources", "audio_codec", "TEXT")?;
    ensure_column(&conn, "photos", "latitude", "REAL")?;
    ensure_column(&conn, "photos", "longitude", "REAL")?;
    ensure_column(
        &conn,
        "photos",
        "media_type",
        "TEXT NOT NULL DEFAULT 'image'",
    )?;
    ensure_column(&conn, "photos", "duration_ms", "INTEGER")?;
    ensure_column(&conn, "photos", "width", "INTEGER")?;
    ensure_column(&conn, "photos", "height", "INTEGER")?;
    ensure_column(&conn, "photos", "video_codec", "TEXT")?;
    ensure_column(&conn, "photos", "audio_codec", "TEXT")?;
    ensure_column(
        &conn,
        "photos",
        "geo_tag_status",
        "TEXT NOT NULL DEFAULT 'pending'",
    )?;
    ensure_column(
        &conn,
        "photos",
        "geo_retry_count",
        "INTEGER NOT NULL DEFAULT 0",
    )?;
    ensure_column(
        &conn,
        "photos",
        "geo_next_retry_at",
        "INTEGER NOT NULL DEFAULT 0",
    )?;
    ensure_column(&conn, "photos", "geo_last_error", "TEXT")?;
    ensure_column(
        &conn,
        "photos",
        "geo_tag_updated_at",
        "INTEGER NOT NULL DEFAULT 0",
    )?;

    sync_geo_tag_tasks(&conn, None, now_ts())?;

    Ok(())
}

fn table_exists(conn: &Connection, table_name: &str) -> anyhow::Result<bool> {
    let mut stmt = conn.prepare(
        "SELECT EXISTS(
            SELECT 1 FROM sqlite_master
            WHERE type='table' AND name = ?1
        )",
    )?;
    let exists: i64 = stmt.query_row(params![table_name], |row| row.get(0))?;
    Ok(exists == 1)
}

fn column_exists(conn: &Connection, table_name: &str, column_name: &str) -> anyhow::Result<bool> {
    let mut stmt = conn.prepare(&format!("PRAGMA table_info({table_name})"))?;
    let rows = stmt.query_map([], |row| row.get::<_, String>(1))?;
    for row in rows {
        if row? == column_name {
            return Ok(true);
        }
    }
    Ok(false)
}

fn ensure_column(
    conn: &Connection,
    table_name: &str,
    column_name: &str,
    column_type: &str,
) -> anyhow::Result<()> {
    if column_exists(conn, table_name, column_name)? {
        return Ok(());
    }
    conn.execute(
        &format!("ALTER TABLE {table_name} ADD COLUMN {column_name} {column_type}"),
        [],
    )?;
    Ok(())
}

struct BootstrapUsers {
    public_user_id: i64,
}

fn ensure_bootstrap_users(
    db_path: &Path,
    admin_username: &str,
    admin_password: &str,
    public_username: &str,
    public_password: &str,
    default_root: &str,
    default_scan_interval_secs: i64,
) -> anyhow::Result<BootstrapUsers> {
    let conn = open_db(db_path)?;
    let now = now_ts();

    let admin_id = ensure_user(
        &conn,
        admin_username,
        admin_password,
        true,
        default_scan_interval_secs,
        now,
    )?;

    let public_id = if public_username == admin_username {
        admin_id
    } else {
        ensure_user(
            &conn,
            public_username,
            public_password,
            false,
            default_scan_interval_secs,
            now,
        )?
    };

    let default_root_path = PathBuf::from(default_root);
    std::fs::create_dir_all(&default_root_path)?;
    let canonical_root = default_root_path.canonicalize()?;
    let canonical_text = canonical_root.to_string_lossy().to_string();

    ensure_user_root(&conn, admin_id, &canonical_text, now)?;
    ensure_user_root(&conn, public_id, &canonical_text, now)?;

    Ok(BootstrapUsers {
        public_user_id: public_id,
    })
}

fn ensure_user(
    conn: &Connection,
    username: &str,
    password: &str,
    is_admin: bool,
    scan_interval_secs: i64,
    now: i64,
) -> anyhow::Result<i64> {
    let mut stmt = conn.prepare("SELECT id FROM users WHERE username = ?1")?;
    if let Some(id) = stmt
        .query_row(params![username], |row| row.get::<_, i64>(0))
        .optional()?
    {
        return Ok(id);
    }

    let password_hash = hash_password(password)?;
    conn.execute(
        "INSERT INTO users(
            username, password_hash, is_admin,
            auto_scan_enabled, scan_interval_secs, next_scan_at,
            created_at, updated_at
         ) VALUES(?1, ?2, ?3, 0, ?4, 0, ?5, ?5)",
        params![
            username,
            password_hash,
            if is_admin { 1 } else { 0 },
            scan_interval_secs,
            now,
        ],
    )?;
    Ok(conn.last_insert_rowid())
}

fn ensure_user_root(
    conn: &Connection,
    user_id: i64,
    root_path: &str,
    now: i64,
) -> anyhow::Result<()> {
    conn.execute(
        "INSERT INTO user_roots(user_id, root_path, enabled, created_at, updated_at)
         VALUES(?1, ?2, 1, ?3, ?3)
         ON CONFLICT(user_id, root_path)
         DO UPDATE SET enabled = 1, updated_at = excluded.updated_at",
        params![user_id, root_path, now],
    )?;
    Ok(())
}

fn hash_password(password: &str) -> anyhow::Result<String> {
    let salt = SaltString::generate(&mut OsRng);
    let hash = Argon2::default()
        .hash_password(password.as_bytes(), &salt)
        .map_err(|e| anyhow!("密码哈希失败: {e}"))?
        .to_string();
    Ok(hash)
}

fn verify_password(password: &str, password_hash: &str) -> anyhow::Result<bool> {
    let parsed = PasswordHash::new(password_hash).map_err(|e| anyhow!("密码哈希格式无效: {e}"))?;
    Ok(Argon2::default()
        .verify_password(password.as_bytes(), &parsed)
        .is_ok())
}

fn scan_and_upsert(
    db_path: &Path,
    user_id: i64,
    targets: &[RootScanTarget],
) -> anyhow::Result<ScanExecutionStats> {
    scan_and_upsert_with_progress(db_path, user_id, targets, |_| {}, || false)
}

fn scan_and_upsert_with_progress<F, S>(
    db_path: &Path,
    user_id: i64,
    targets: &[RootScanTarget],
    mut on_progress: F,
    mut should_stop: S,
) -> anyhow::Result<ScanExecutionStats>
where
    F: FnMut(ScanProgressSnapshot),
    S: FnMut() -> bool,
{
    let mut scanned_files = 0usize;
    let mut media_files = 0usize;
    let mut indexed_files = 0usize;
    let mut updated_files = 0usize;
    let mut removed_files = 0usize;
    let mut deduped_files = 0usize;
    let mut stopped = false;

    let conn = open_db(db_path)?;
    let tx = conn.unchecked_transaction()?;
    let now = now_ts();

    let mut stop_current_scan = false;
    for target in targets {
        if !target.root_path.exists() || !target.root_path.is_dir() {
            continue;
        }

        let mut root_completed = true;
        for entry in WalkDir::new(&target.root_path)
            .follow_links(false)
            .into_iter()
            .filter_entry(should_keep_walk_entry)
        {
            if should_stop() {
                stopped = true;
                root_completed = false;
                stop_current_scan = true;
                break;
            }

            let entry = match entry {
                Ok(value) => value,
                Err(_) => continue,
            };

            if !entry.file_type().is_file() {
                continue;
            }

            scanned_files += 1;
            let path = entry.path();

            let Some(media_kind) = detect_media_kind(path) else {
                if scanned_files.is_multiple_of(16) {
                    on_progress(ScanProgressSnapshot {
                        current_file: Some(path.to_string_lossy().to_string()),
                        scanned_files,
                        media_files,
                        indexed_files,
                        updated_files,
                        removed_files,
                        deduped_files,
                    });
                }
                continue;
            };
            media_files += 1;

            let canonical_file = match path.canonicalize() {
                Ok(value) => value,
                Err(_) => continue,
            };
            let path_text = canonical_file.to_string_lossy().to_string();

            let metadata = match std::fs::metadata(&canonical_file) {
                Ok(value) => value,
                Err(_) => continue,
            };

            let file_name = canonical_file
                .file_name()
                .and_then(|v| v.to_str())
                .unwrap_or_default()
                .to_string();
            let file_size = metadata.len() as i64;
            let modified_ts = metadata
                .modified()
                .ok()
                .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                .map(|d| d.as_secs() as i64)
                .unwrap_or(0);

            let existing = {
                let mut stmt = tx.prepare(
                    "SELECT file_size, modified_ts, content_hash,
                            media_type, duration_ms, width, height, video_codec, audio_codec,
                            latitude, longitude
                     FROM photo_sources
                     WHERE user_id = ?1 AND path = ?2",
                )?;
                stmt.query_row(params![user_id, path_text], |row| {
                    Ok((
                        row.get::<_, i64>(0)?,
                        row.get::<_, i64>(1)?,
                        row.get::<_, String>(2)?,
                        row.get::<_, String>(3)?,
                        row.get::<_, Option<i64>>(4)?,
                        row.get::<_, Option<i64>>(5)?,
                        row.get::<_, Option<i64>>(6)?,
                        row.get::<_, Option<String>>(7)?,
                        row.get::<_, Option<String>>(8)?,
                        row.get::<_, Option<f64>>(9)?,
                        row.get::<_, Option<f64>>(10)?,
                    ))
                })
                .optional()?
            };

            let mut is_new_entry = false;
            let mut is_updated_entry = false;
            let (
                content_hash,
                media_type,
                duration_ms,
                width,
                height,
                video_codec,
                audio_codec,
                latitude,
                longitude,
            ) = if let Some((
                old_size,
                old_modified,
                old_hash,
                old_media_type,
                old_duration_ms,
                old_width,
                old_height,
                old_video_codec,
                old_audio_codec,
                old_lat,
                old_lng,
            )) = existing
            {
                if old_size == file_size && old_modified == modified_ts {
                    (
                        old_hash,
                        old_media_type,
                        old_duration_ms,
                        old_width,
                        old_height,
                        old_video_codec,
                        old_audio_codec,
                        old_lat,
                        old_lng,
                    )
                } else {
                    is_updated_entry = true;
                    let info = extract_media_info_with_kind(&canonical_file, media_kind);
                    (
                        compute_content_hash(&canonical_file)?,
                        info.media_type,
                        info.duration_ms,
                        info.width,
                        info.height,
                        info.video_codec,
                        info.audio_codec,
                        info.latitude,
                        info.longitude,
                    )
                }
            } else {
                is_new_entry = true;
                let info = extract_media_info_with_kind(&canonical_file, media_kind);
                (
                    compute_content_hash(&canonical_file)?,
                    info.media_type,
                    info.duration_ms,
                    info.width,
                    info.height,
                    info.video_codec,
                    info.audio_codec,
                    info.latitude,
                    info.longitude,
                )
            };

            tx.execute(
                "INSERT INTO photo_sources(
                    user_id, root_id, path, content_hash,
                    file_name, file_size, modified_ts,
                    media_type, duration_ms, width, height, video_codec, audio_codec,
                    latitude, longitude,
                    last_seen_ts, created_at, updated_at
                 ) VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?16, ?16)
                 ON CONFLICT(user_id, path)
                 DO UPDATE SET
                    root_id = COALESCE(excluded.root_id, photo_sources.root_id),
                    content_hash = excluded.content_hash,
                    file_name = excluded.file_name,
                    file_size = excluded.file_size,
                    modified_ts = excluded.modified_ts,
                    media_type = excluded.media_type,
                    duration_ms = excluded.duration_ms,
                    width = excluded.width,
                    height = excluded.height,
                    video_codec = excluded.video_codec,
                    audio_codec = excluded.audio_codec,
                    latitude = excluded.latitude,
                    longitude = excluded.longitude,
                    last_seen_ts = excluded.last_seen_ts,
                    updated_at = excluded.updated_at",
                params![
                    user_id,
                    target.root_id,
                    path_text,
                    content_hash,
                    file_name,
                    file_size,
                    modified_ts,
                    media_type,
                    duration_ms,
                    width,
                    height,
                    video_codec,
                    audio_codec,
                    latitude,
                    longitude,
                    now,
                ],
            )?;
            if is_new_entry {
                indexed_files += 1;
            } else if is_updated_entry {
                updated_files += 1;
            }

            if scanned_files.is_multiple_of(8) {
                on_progress(ScanProgressSnapshot {
                    current_file: Some(path_text),
                    scanned_files,
                    media_files,
                    indexed_files,
                    updated_files,
                    removed_files,
                    deduped_files,
                });
            }
        }

        if root_completed {
            if let Some(root_id) = target.root_id {
                let removed = tx.execute(
                    "DELETE FROM photo_sources
                 WHERE user_id = ?1
                   AND root_id = ?2
                   AND last_seen_ts < ?3",
                    params![user_id, root_id, now],
                )?;
                removed_files += removed;
                on_progress(ScanProgressSnapshot {
                    current_file: None,
                    scanned_files,
                    media_files,
                    indexed_files,
                    updated_files,
                    removed_files,
                    deduped_files,
                });
            }
        }

        if stop_current_scan {
            break;
        }
    }

    let rebuild = rebuild_user_photos(&tx, user_id, now)?;
    deduped_files = rebuild.deduped_files;
    tx.commit()?;
    sync_geo_tag_tasks_for_user(&conn, user_id, now)?;

    let final_stats = ScanExecutionStats {
        scanned_files,
        media_files,
        indexed_files,
        updated_files,
        removed_files,
        deduped_files,
        stopped,
    };
    on_progress(ScanProgressSnapshot {
        current_file: None,
        scanned_files: final_stats.scanned_files,
        media_files: final_stats.media_files,
        indexed_files: final_stats.indexed_files,
        updated_files: final_stats.updated_files,
        removed_files: final_stats.removed_files,
        deduped_files: final_stats.deduped_files,
    });
    Ok(final_stats)
}

#[derive(Default)]
struct RebuildStats {
    deduped_files: usize, // 去重跳过数量
}

fn rebuild_user_photos(
    tx: &rusqlite::Transaction<'_>,
    user_id: i64,
    now: i64,
) -> anyhow::Result<RebuildStats> {
    tx.execute("DELETE FROM photos WHERE user_id = ?1", params![user_id])?;

    let mut stmt = tx.prepare(
        "SELECT content_hash, path, file_name, file_size, modified_ts,
                media_type, duration_ms, width, height, video_codec, audio_codec,
                latitude, longitude
         FROM photo_sources
         WHERE user_id = ?1
         ORDER BY modified_ts DESC, id DESC",
    )?;

    let rows = stmt.query_map(params![user_id], |row| {
        Ok((
            row.get::<_, String>(0)?,
            row.get::<_, String>(1)?,
            row.get::<_, String>(2)?,
            row.get::<_, i64>(3)?,
            row.get::<_, i64>(4)?,
            row.get::<_, String>(5)?,
            row.get::<_, Option<i64>>(6)?,
            row.get::<_, Option<i64>>(7)?,
            row.get::<_, Option<i64>>(8)?,
            row.get::<_, Option<String>>(9)?,
            row.get::<_, Option<String>>(10)?,
            row.get::<_, Option<f64>>(11)?,
            row.get::<_, Option<f64>>(12)?,
        ))
    })?;

    let mut seen_hashes = HashSet::new();
    let mut deduped_files = 0usize;
    for row in rows {
        let (
            content_hash,
            path,
            file_name,
            file_size,
            modified_ts,
            media_type,
            duration_ms,
            width,
            height,
            video_codec,
            audio_codec,
            latitude,
            longitude,
        ) = row?;
        if !seen_hashes.insert(content_hash.clone()) {
            deduped_files += 1;
            continue;
        }

        tx.execute(
            "INSERT INTO photos(
                user_id, content_hash, path, file_name,
                file_size, modified_ts,
                media_type, duration_ms, width, height, video_codec, audio_codec,
                latitude, longitude,
                created_at, updated_at
             ) VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?15)",
            params![
                user_id,
                content_hash,
                path,
                file_name,
                file_size,
                modified_ts,
                media_type,
                duration_ms,
                width,
                height,
                video_codec,
                audio_codec,
                latitude,
                longitude,
                now,
            ],
        )?;
    }

    Ok(RebuildStats { deduped_files })
}

fn compute_content_hash(path: &Path) -> anyhow::Result<String> {
    let mut file = std::fs::File::open(path)?;
    let mut hasher = blake3::Hasher::new();
    let mut buffer = [0u8; 256 * 1024];

    loop {
        let size = file.read(&mut buffer)?;
        if size == 0 {
            break;
        }
        hasher.update(&buffer[..size]);
    }

    Ok(hasher.finalize().to_hex().to_string())
}

fn extract_photo_gps(path: &Path) -> Option<(f64, f64)> {
    let file = std::fs::File::open(path).ok()?;
    let mut reader = BufReader::new(file);
    let exif = exif::Reader::new().read_from_container(&mut reader).ok()?;
    exif_gps(&exif)
}

fn exif_gps(exif: &exif::Exif) -> Option<(f64, f64)> {
    let lat_field = exif.get_field(exif::Tag::GPSLatitude, exif::In::PRIMARY)?;
    let lat_ref_field = exif.get_field(exif::Tag::GPSLatitudeRef, exif::In::PRIMARY)?;
    let lng_field = exif.get_field(exif::Tag::GPSLongitude, exif::In::PRIMARY)?;
    let lng_ref_field = exif.get_field(exif::Tag::GPSLongitudeRef, exif::In::PRIMARY)?;

    let mut latitude = parse_gps_coordinate(lat_field)?;
    let mut longitude = parse_gps_coordinate(lng_field)?;

    match parse_gps_ref(lat_ref_field)? {
        'S' => latitude = -latitude,
        'N' => {}
        _ => return None,
    }
    match parse_gps_ref(lng_ref_field)? {
        'W' => longitude = -longitude,
        'E' => {}
        _ => return None,
    }

    if !latitude.is_finite() || !longitude.is_finite() {
        return None;
    }
    if !(-90.0..=90.0).contains(&latitude) || !(-180.0..=180.0).contains(&longitude) {
        return None;
    }

    Some((latitude, longitude))
}

fn exif_text(exif: &exif::Exif, tag: exif::Tag) -> Option<String> {
    let field = exif.get_field(tag, exif::In::PRIMARY)?;
    let text = field.display_value().with_unit(exif).to_string();
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return None;
    }
    Some(trimmed.to_string())
}

fn exif_u32(exif: &exif::Exif, tag: exif::Tag) -> Option<u32> {
    let field = exif.get_field(tag, exif::In::PRIMARY)?;
    match &field.value {
        exif::Value::Byte(values) => values.first().copied().map(|value| value as u32),
        exif::Value::Short(values) => values.first().copied().map(|value| value as u32),
        exif::Value::Long(values) => values.first().copied(),
        exif::Value::Rational(values) => values
            .first()
            .and_then(|value| rational_to_f64(*value))
            .map(|value| value.round() as u32),
        _ => None,
    }
}

fn parse_gps_ref(field: &exif::Field) -> Option<char> {
    let exif::Value::Ascii(values) = &field.value else {
        return None;
    };
    let first = values.first()?;
    let byte = first
        .iter()
        .copied()
        .find(|value| *value != 0 && !value.is_ascii_whitespace())?;
    Some((byte as char).to_ascii_uppercase())
}

fn parse_gps_coordinate(field: &exif::Field) -> Option<f64> {
    let exif::Value::Rational(values) = &field.value else {
        return None;
    };
    if values.len() < 3 {
        return None;
    }

    let degree = rational_to_f64(values[0])?;
    let minute = rational_to_f64(values[1])?;
    let second = rational_to_f64(values[2])?;
    Some(degree + minute / 60.0 + second / 3600.0)
}

fn rational_to_f64(value: exif::Rational) -> Option<f64> {
    if value.denom == 0 {
        return None;
    }
    Some(value.num as f64 / value.denom as f64)
}

fn should_keep_walk_entry(entry: &walkdir::DirEntry) -> bool {
    if entry.depth() == 0 {
        // 根目录必须保留，否则 WalkDir 不会继续向下遍历。
        return true;
    }

    if entry.file_type().is_dir() {
        // 仅跳过隐藏目录（如 .git、.cache），普通目录继续扫描。
        return entry
            .file_name()
            .to_str()
            .map(|name| !name.starts_with('.'))
            .unwrap_or(true);
    }

    // 文件条目保留，后续再按扩展名筛选媒体类型。
    true
}

fn detect_media_kind(path: &Path) -> Option<MediaKind> {
    let ext = path
        .extension()
        .and_then(|v| v.to_str())
        .map(|v| v.to_ascii_lowercase());

    match ext.as_deref() {
        Some("jpg") | Some("jpeg") | Some("png") | Some("webp") | Some("bmp") | Some("gif")
        | Some("heic") | Some("heif") | Some("tif") | Some("tiff") => Some(MediaKind::Image),
        Some("mp4") | Some("mov") | Some("m4v") | Some("webm") | Some("mkv") => {
            Some(MediaKind::Video)
        }
        _ => None,
    }
}

fn extract_media_info(path: &Path) -> Option<MediaExtractInfo> {
    let kind = detect_media_kind(path)?;
    Some(extract_media_info_with_kind(path, kind))
}

fn extract_media_info_with_kind(path: &Path, kind: MediaKind) -> MediaExtractInfo {
    match kind {
        MediaKind::Image => {
            let gps = extract_photo_gps(path);
            let mut width = None;
            let mut height = None;
            if let Ok(file) = std::fs::File::open(path) {
                let mut reader = BufReader::new(file);
                if let Ok(exif) = exif::Reader::new().read_from_container(&mut reader) {
                    width = exif_u32(&exif, exif::Tag::PixelXDimension)
                        .or_else(|| exif_u32(&exif, exif::Tag::ImageWidth))
                        .map(|value| value as i64);
                    height = exif_u32(&exif, exif::Tag::PixelYDimension)
                        .or_else(|| exif_u32(&exif, exif::Tag::ImageLength))
                        .map(|value| value as i64);
                }
            }
            MediaExtractInfo {
                media_type: MediaKind::Image.as_str().to_string(),
                duration_ms: None,
                width,
                height,
                video_codec: None,
                audio_codec: None,
                latitude: gps.map(|value| value.0),
                longitude: gps.map(|value| value.1),
            }
        }
        MediaKind::Video => {
            let meta = extract_video_metadata(path).ok();
            MediaExtractInfo {
                media_type: MediaKind::Video.as_str().to_string(),
                duration_ms: meta.as_ref().and_then(|value| value.duration_ms),
                width: meta.as_ref().and_then(|value| value.width),
                height: meta.as_ref().and_then(|value| value.height),
                video_codec: meta.as_ref().and_then(|value| value.video_codec.clone()),
                audio_codec: meta.as_ref().and_then(|value| value.audio_codec.clone()),
                latitude: None,
                longitude: None,
            }
        }
    }
}

#[derive(Clone)]
struct VideoMetadata {
    duration_ms: Option<i64>,
    width: Option<i64>,
    height: Option<i64>,
    video_codec: Option<String>,
    audio_codec: Option<String>,
}

fn extract_video_metadata(path: &Path) -> anyhow::Result<VideoMetadata> {
    if !command_exists("ffprobe") {
        return Err(anyhow!("未检测到 ffprobe"));
    }

    let output = Command::new("ffprobe")
        .arg("-v")
        .arg("error")
        .arg("-print_format")
        .arg("json")
        .arg("-show_streams")
        .arg("-show_format")
        .arg(path)
        .output()
        .with_context(|| "调用 ffprobe 失败")?;
    if !output.status.success() {
        return Err(anyhow!("ffprobe 执行失败"));
    }

    let payload: serde_json::Value =
        serde_json::from_slice(&output.stdout).with_context(|| "解析 ffprobe 输出失败")?;
    let streams = payload
        .get("streams")
        .and_then(|value| value.as_array())
        .cloned()
        .unwrap_or_default();

    let mut duration_ms = None;
    let mut width = None;
    let mut height = None;
    let mut video_codec = None;
    let mut audio_codec = None;

    for stream in streams {
        let codec_type = stream.get("codec_type").and_then(|value| value.as_str());
        if codec_type == Some("video") {
            if video_codec.is_none() {
                video_codec = stream
                    .get("codec_name")
                    .and_then(|value| value.as_str())
                    .map(|value| value.to_string());
            }
            if width.is_none() {
                width = stream.get("width").and_then(|value| value.as_i64());
            }
            if height.is_none() {
                height = stream.get("height").and_then(|value| value.as_i64());
            }
            if duration_ms.is_none() {
                duration_ms = parse_duration_ms_from_value(stream.get("duration"));
            }
        } else if codec_type == Some("audio") && audio_codec.is_none() {
            audio_codec = stream
                .get("codec_name")
                .and_then(|value| value.as_str())
                .map(|value| value.to_string());
        }
    }

    if duration_ms.is_none() {
        duration_ms = parse_duration_ms_from_value(
            payload
                .get("format")
                .and_then(|value| value.get("duration")),
        );
    }

    Ok(VideoMetadata {
        duration_ms,
        width,
        height,
        video_codec,
        audio_codec,
    })
}

fn parse_duration_ms_from_value(raw: Option<&serde_json::Value>) -> Option<i64> {
    let value = match raw? {
        serde_json::Value::String(text) => text.trim().parse::<f64>().ok()?,
        serde_json::Value::Number(num) => num.as_f64()?,
        _ => return None,
    };
    if !value.is_finite() || value < 0.0 {
        return None;
    }
    Some((value * 1000.0).round() as i64)
}
