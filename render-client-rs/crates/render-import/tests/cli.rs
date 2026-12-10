mod support;

use std::process::Command;

fn binary() -> &'static str {
    env!("CARGO_BIN_EXE_oncraft-gltf-import")
}

fn run(args: &[&str]) -> std::process::Output {
    Command::new(binary())
        .args(args)
        .output()
        .expect("run oncraft-gltf-import")
}

#[test]
fn help_exits_zero() {
    let output = run(&["--help"]);
    assert_eq!(output.status.code(), Some(0));
    let stdout = String::from_utf8_lossy(&output.stdout);
    assert!(stdout.contains("USAGE"));
    assert!(stdout.contains("--in <PATH>"));
}

#[test]
fn missing_required_argument_is_a_usage_error() {
    let output = run(&["--out", "imported.json"]);
    assert_eq!(output.status.code(), Some(2));
    let stderr = String::from_utf8_lossy(&output.stderr);
    assert!(stderr.contains("missing required --in"));
}

#[test]
fn bad_lod_count_is_a_usage_error() {
    let output = run(&["--in", "x.glb", "--out", "x.json", "--lods", "0"]);
    assert_eq!(output.status.code(), Some(2));
}

#[test]
fn successful_import_writes_json_and_texture_blobs() {
    let dir = support::temp_dir("cli-success");
    let input = dir.write("model.glb", &support::full_glb());
    let output = dir.join("imported.json");
    let result = Command::new(binary())
        .arg("--in")
        .arg(&input)
        .arg("--out")
        .arg(&output)
        .arg("--lods")
        .arg("2")
        .output()
        .expect("run CLI");
    assert_eq!(
        result.status.code(),
        Some(0),
        "stderr: {}",
        String::from_utf8_lossy(&result.stderr)
    );
    assert!(output.exists());
    let json = std::fs::read(&output).expect("read JSON");
    let value: serde_json::Value = serde_json::from_slice(&json).expect("parse JSON");
    assert_eq!(value["format"], "oncraft.gltf");
    assert_eq!(value["version"], 1);
    assert!(json.ends_with(b"\n"));
    let textures_dir = dir.join("textures");
    let entries: Vec<_> = std::fs::read_dir(&textures_dir)
        .expect("textures dir")
        .collect();
    assert_eq!(entries.len(), 1);
    let stdout = String::from_utf8_lossy(&result.stdout);
    assert!(stdout.contains("json-sha256"));
    assert!(stdout.contains("blob textures/"));
    assert!(stdout.contains("triangles source 1 optimized 1"));
}

#[test]
fn unsupported_extension_is_an_import_error() {
    let dir = support::temp_dir("cli-import-error");
    let json = support::minimal_json(false).replacen(
        "{\"asset\"",
        "{\"extensionsUsed\":[\"KHR_draco_mesh_compression\"],\"asset\"",
        1,
    );
    let input = dir.write("model.glb", &support::glb(&json, &support::minimal_bin()));
    let output = dir.join("imported.json");
    let result = Command::new(binary())
        .arg("--in")
        .arg(&input)
        .arg("--out")
        .arg(&output)
        .output()
        .expect("run CLI");
    assert_eq!(result.status.code(), Some(3));
    assert!(!output.exists());
    let stderr = String::from_utf8_lossy(&result.stderr);
    assert!(stderr.contains("KHR_draco_mesh_compression"));
}

#[test]
fn missing_input_is_an_io_error() {
    let dir = support::temp_dir("cli-io-error");
    let output = dir.join("imported.json");
    let missing = dir.join("missing.glb");
    let result = Command::new(binary())
        .arg("--in")
        .arg(&missing)
        .arg("--out")
        .arg(&output)
        .output()
        .expect("run CLI");
    assert_eq!(result.status.code(), Some(4));
}

#[test]
fn no_optimize_flag_is_accepted() {
    let dir = support::temp_dir("cli-no-optimize");
    let input = dir.write("model.glb", &support::minimal_glb());
    let output = dir.join("imported.json");
    let result = Command::new(binary())
        .arg("--in")
        .arg(&input)
        .arg("--out")
        .arg(&output)
        .arg("--no-optimize")
        .output()
        .expect("run CLI");
    assert_eq!(
        result.status.code(),
        Some(0),
        "stderr: {}",
        String::from_utf8_lossy(&result.stderr)
    );
    assert!(output.exists());
}
