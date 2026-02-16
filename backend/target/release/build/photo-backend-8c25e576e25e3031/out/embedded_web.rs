// 由 build.rs 自动生成，请勿手工修改。
pub fn embedded_web_asset(path: &str) -> Option<&'static [u8]> {
    match path {
        "assets/index-LfeZ9Jru.css" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/assets/index-LfeZ9Jru.css")),
        "assets/index-z1x2LHvv.js" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/assets/index-z1x2LHvv.js")),
        "index.html" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/index.html")),
        _ => None,
    }
}
