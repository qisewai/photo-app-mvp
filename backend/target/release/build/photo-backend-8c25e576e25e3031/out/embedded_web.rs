// 由 build.rs 自动生成，请勿手工修改。
pub fn embedded_web_asset(path: &str) -> Option<&'static [u8]> {
    match path {
        "assets/index-BJLy9GII.js" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/assets/index-BJLy9GII.js")),
        "assets/index-DfK98hCi.css" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/assets/index-DfK98hCi.css")),
        "index.html" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/index.html")),
        _ => None,
    }
}
