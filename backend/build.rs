use std::env;
use std::fs;
use std::path::{Path, PathBuf};

fn main() {
    let manifest_dir =
        PathBuf::from(env::var("CARGO_MANIFEST_DIR").expect("缺少 CARGO_MANIFEST_DIR"));
    let web_dir = manifest_dir.join("web_dist");
    let out_dir = PathBuf::from(env::var("OUT_DIR").expect("缺少 OUT_DIR"));

    println!("cargo:rerun-if-changed={}", web_dir.display());

    let mut files = Vec::<(String, PathBuf)>::new();
    collect_web_files(&web_dir, &web_dir, &mut files);
    files.sort_by(|a, b| a.0.cmp(&b.0));

    let mut generated = String::new();
    generated.push_str("// 由 build.rs 自动生成，请勿手工修改。\n");
    generated.push_str("pub fn embedded_web_asset(path: &str) -> Option<&'static [u8]> {\n");
    generated.push_str("    match path {\n");

    for (relative, absolute) in files {
        let escaped_abs = absolute
            .to_string_lossy()
            .replace('\\', "\\\\")
            .replace('"', "\\\"");
        generated.push_str(&format!(
            "        {:?} => Some(include_bytes!(\"{}\")),\n",
            relative, escaped_abs
        ));
    }

    generated.push_str("        _ => None,\n");
    generated.push_str("    }\n");
    generated.push_str("}\n");

    let target_file = out_dir.join("embedded_web.rs");
    fs::write(target_file, generated).expect("写入 embedded_web.rs 失败");
}

fn collect_web_files(root: &Path, current: &Path, out: &mut Vec<(String, PathBuf)>) {
    let Ok(entries) = fs::read_dir(current) else {
        return;
    };

    for entry in entries.flatten() {
        let path = entry.path();
        if path.is_dir() {
            collect_web_files(root, &path, out);
            continue;
        }

        if path.is_file() {
            if let Ok(relative) = path.strip_prefix(root) {
                let relative = relative.to_string_lossy().replace('\\', "/");
                out.push((relative, path));
            }
        }
    }
}
