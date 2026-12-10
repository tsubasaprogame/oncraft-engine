mod support;

use std::process::Command;

use oncraft_asset::{sha256, AssetKind, AssetPack};

fn binary() -> &'static str {
    env!("CARGO_BIN_EXE_oncraft-gltf-import")
}

fn run(args: &[std::ffi::OsString]) -> std::process::Output {
    Command::new(binary())
        .args(args)
        .output()
        .expect("run oncraft-gltf-import")
}

fn os(value: impl AsRef<std::ffi::OsStr>) -> std::ffi::OsString {
    value.as_ref().to_os_string()
}

#[test]
fn full_import_pack_read_flow() {
    let dir = support::temp_dir("ocpk-full");
    let input = dir.write("model.glb", &support::full_glb());
    let output = dir.join("assets.ocpk");
    let result = run(&[
        os("--in"),
        input.as_os_str().to_os_string(),
        os("--ocpk"),
        output.as_os_str().to_os_string(),
    ]);
    assert_eq!(
        result.status.code(),
        Some(0),
        "stderr: {}",
        String::from_utf8_lossy(&result.stderr)
    );

    let stdout = String::from_utf8_lossy(&result.stdout);
    assert!(stdout.contains("pack "), "stdout: {stdout}");
    assert!(stdout.contains("sha256="), "stdout: {stdout}");
    assert!(stdout.contains("entries="), "stdout: {stdout}");

    let bytes = oncraft_asset::read_file(&output).expect("read pack");
    let pack = AssetPack::parse(&bytes).expect("parse pack");
    assert_eq!(2, pack.entries().len());
    pack.verify_hashes().expect("hashes");

    let scene_bytes = pack.payload("scene/imported.json").expect("scene payload");
    let scene: serde_json::Value = serde_json::from_slice(scene_bytes).expect("scene JSON");
    assert_eq!("oncraft.gltf", scene["format"]);
    assert_eq!(1, scene["version"]);
    assert!(scene_bytes.ends_with(b"\n"));
    let scene_entry = pack.entry("scene/imported.json").unwrap();
    assert_eq!(AssetKind::Model, scene_entry.kind());
    assert_eq!(
        Some(r#"{"importerId":"gltf","importerVersion":1}"#),
        scene_entry.metadata()
    );

    let blob = scene["textures"][0]["blob"].as_str().expect("texture blob");
    assert!(blob.starts_with("textures/"));
    assert!(blob.ends_with(".rgba8"));
    assert!(scene["textures"][0].get("encoding").is_none());
    let texture_entry = pack.entry(blob).expect("texture entry");
    assert_eq!(AssetKind::Texture, texture_entry.kind());
    let texture = pack.payload(blob).expect("texture payload");
    assert_eq!(texture_entry.byte_length() as usize, texture.len());
    assert_eq!(
        scene["textures"][0]["sha256"].as_str().unwrap(),
        texture_entry.sha256_hex()
    );
    assert_eq!(
        sha256::hex(&sha256::digest(texture)),
        texture_entry.sha256_hex()
    );
}

#[test]
fn pack_bytes_are_stable_across_runs_and_json_key_order() {
    let dir = support::temp_dir("ocpk-deterministic");
    let first_input = dir.write("first.glb", &support::minimal_glb());
    let second_input = dir.write("second.glb", &support::minimal_glb_reversed());
    let first_output = dir.join("first.ocpk");
    let second_output = dir.join("second.ocpk");
    let third_output = dir.join("third.ocpk");

    for (input, output) in [
        (&first_input, &first_output),
        (&second_input, &second_output),
        (&first_input, &third_output),
    ] {
        let result = run(&[
            os("--in"),
            input.as_os_str().to_os_string(),
            os("--ocpk"),
            output.as_os_str().to_os_string(),
        ]);
        assert_eq!(
            result.status.code(),
            Some(0),
            "stderr: {}",
            String::from_utf8_lossy(&result.stderr)
        );
    }

    let first = std::fs::read(&first_output).unwrap();
    let second = std::fs::read(&second_output).unwrap();
    let third = std::fs::read(&third_output).unwrap();
    assert_eq!(first, second, "JSON key order must not change pack bytes");
    assert_eq!(first, third, "repeated import must be byte-identical");
}

#[test]
fn out_and_ocpk_can_be_written_together_with_identical_scene_json() {
    let dir = support::temp_dir("ocpk-both");
    let input = dir.write("model.glb", &support::full_glb());
    let json_path = dir.join("imported.json");
    let pack_path = dir.join("assets.ocpk");
    let result = run(&[
        os("--in"),
        input.as_os_str().to_os_string(),
        os("--out"),
        json_path.as_os_str().to_os_string(),
        os("--ocpk"),
        pack_path.as_os_str().to_os_string(),
    ]);
    assert_eq!(
        result.status.code(),
        Some(0),
        "stderr: {}",
        String::from_utf8_lossy(&result.stderr)
    );

    let json = std::fs::read(&json_path).unwrap();
    let bytes = std::fs::read(&pack_path).unwrap();
    let pack = AssetPack::parse(&bytes).unwrap();
    assert_eq!(json, pack.payload("scene/imported.json").unwrap());
}

#[test]
fn missing_out_and_ocpk_is_a_usage_error() {
    let dir = support::temp_dir("ocpk-usage");
    let input = dir.write("model.glb", &support::minimal_glb());
    let result = run(&[os("--in"), input.as_os_str().to_os_string()]);
    assert_eq!(result.status.code(), Some(2));
    let stderr = String::from_utf8_lossy(&result.stderr);
    assert!(stderr.contains("missing required --out <PATH> or --ocpk <PATH>"));
}

#[test]
fn unwritable_pack_target_is_an_io_error() {
    let dir = support::temp_dir("ocpk-io");
    let input = dir.write("model.glb", &support::minimal_glb());
    // Point the pack at an existing directory; the atomic replace cannot
    // replace a directory with a file.
    let target = dir.join("pack-target");
    std::fs::create_dir_all(&target).unwrap();
    let result = run(&[
        os("--in"),
        input.as_os_str().to_os_string(),
        os("--ocpk"),
        target.as_os_str().to_os_string(),
    ]);
    assert_eq!(result.status.code(), Some(4));
}
