// 由 build.rs 自动生成，请勿手工修改。
pub fn embedded_web_asset(path: &str) -> Option<&'static [u8]> {
    match path {
        "assets/index-BPtSBzZ4.css" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/assets/index-BPtSBzZ4.css")),
        "assets/index-BQD0KJD-.js" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/assets/index-BQD0KJD-.js")),
        "index.html" => Some(include_bytes!("/home/ning/photo-app-mvp/backend/web_dist/index.html")),
        _ => None,
    }
}
