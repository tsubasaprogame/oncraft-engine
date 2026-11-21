//! Embed the checkout commit into the benchmark report.
//!
//! The report must name the code that produced it. A checkout without git
//! metadata gets `unknown` and a limitation instead of a fabricated SHA.

use std::path::Path;
use std::process::Command;

fn main() {
    let manifest = std::env::var("CARGO_MANIFEST_DIR").unwrap_or_default();
    let root = Path::new(&manifest).join("../../..");
    let commit = Command::new("git")
        .args(["rev-parse", "HEAD"])
        .current_dir(&root)
        .output()
        .ok()
        .filter(|output| output.status.success())
        .and_then(|output| String::from_utf8(output.stdout).ok())
        .map(|text| text.trim().to_string())
        .filter(|text| !text.is_empty())
        .unwrap_or_else(|| "unknown".to_string());
    println!("cargo:rustc-env=ONCRAFT_GIT_COMMIT={commit}");
    println!("cargo:rerun-if-changed=../../../.git/HEAD");
}
