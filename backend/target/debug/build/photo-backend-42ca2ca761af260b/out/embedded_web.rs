// 由 build.rs 自动生成，请勿手工修改。
pub fn embedded_web_asset(path: &str) -> Option<&'static [u8]> {
    match path {
        "assets/index-0rAbj4az.css" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/assets/index-0rAbj4az.css")),
        "assets/index-uSh9StXa.js" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/assets/index-uSh9StXa.js")),
        "index.html" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/index.html")),
        _ => None,
    }
}
