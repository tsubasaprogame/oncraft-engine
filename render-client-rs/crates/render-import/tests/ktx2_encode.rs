#![cfg(feature = "texture-encode")]

mod support;

use std::process::Command;

use oncraft_asset::{AssetKind, AssetPack};
use oncraft_render_assets::{parse_ktx2, Ktx2Format};
use oncraft_render_import::schema::{ImportedScene, TextureFormat};
use oncraft_render_import::{import_path, ImportOptions, TextureEncodeConfig, TextureEncodeError};

fn options(encode: TextureEncodeConfig) -> ImportOptions {
    ImportOptions {
        texture_encode: Some(encode),
        ..ImportOptions::default()
    }
}

fn import_external(
    label: &str,
    png: &[u8],
    json_override: Option<fn(&str) -> String>,
    encode: TextureEncodeConfig,
) -> ImportedScene {
    let dir = support::temp_dir(label);
    let (json, bin, _) = support::external_gltf_files();
    let json = json_override.map_or(json.clone(), |edit| edit(&json));
    let model = dir.write("model.gltf", json.as_bytes());
    dir.write("data.bin", &bin);
    dir.write("textures/tex.png", png);
    import_path(&model, &options(encode))
        .expect("encoded import")
        .scene
}

fn binary() -> &'static str {
    env!("CARGO_BIN_EXE_oncraft-gltf-import")
}

fn os(value: impl AsRef<std::ffi::OsStr>) -> std::ffi::OsString {
    value.as_ref().to_os_string()
}

#[test]
fn color_png_encodes_to_bc7_ktx2_with_mips() {
    let scene = import_external(
        "encode-color",
        &support::png_rgba(8, 8),
        None,
        TextureEncodeConfig::default(),
    );
    let texture = &scene.textures[0];
    assert_eq!(TextureFormat::Ktx2, texture.format);
    assert_eq!("image/png", texture.source_mime);
    assert!(texture.blob.starts_with("textures/"));
    assert!(texture.blob.ends_with(".ktx2"));
    assert_eq!(texture.bytes().len() as u64, texture.byte_length);

    let encoding = texture.encoding.as_ref().expect("encoding metadata");
    assert_eq!("basis-universal", encoding.encoder);
    assert_eq!("0.3.1", encoding.encoder_version);
    assert_eq!("rgba8", encoding.source_format);
    assert_eq!("uastc4x4", encoding.basis_format);
    assert_eq!("bc7_srgb", encoding.output_format);
    assert_eq!(146, encoding.vk_format);
    assert_eq!(2, encoding.mip_levels);
    assert!(encoding.srgb);
    assert!(!encoding.normal_map);

    let parsed = parse_ktx2(texture.bytes()).expect("valid KTX2");
    assert_eq!((8, 8), (parsed.width, parsed.height));
    assert_eq!(Ktx2Format::Bc7RgbaUnormSrgb, parsed.format);
    assert_eq!(2, parsed.mip_levels());
    assert_eq!(64, parsed.levels[0].data.len());
    assert_eq!((4, 4), (parsed.levels[1].width, parsed.levels[1].height));
    assert_eq!(16, parsed.levels[1].data.len());
}

#[test]
fn normal_map_png_encodes_linear_to_bc7() {
    let edit = |json: &str| {
        let mut value: serde_json::Value = serde_json::from_str(json).expect("fixture JSON");
        value["materials"][0] = serde_json::json!({ "normalTexture": { "index": 0 } });
        serde_json::to_string(&value).expect("fixture JSON")
    };
    let scene = import_external(
        "encode-normal",
        &support::png_rgba(8, 8),
        Some(edit),
        TextureEncodeConfig::default(),
    );
    let material = &scene.materials[0];
    assert!(material.base_color_texture.is_none());
    assert_eq!(material.normal_texture.expect("normal texture").texture, 0);

    let texture = &scene.textures[0];
    let encoding = texture.encoding.as_ref().expect("encoding metadata");
    assert!(encoding.normal_map);
    assert!(!encoding.srgb);
    assert_eq!("bc7", encoding.output_format);
    assert_eq!(145, encoding.vk_format);

    let parsed = parse_ktx2(texture.bytes()).expect("valid KTX2");
    assert_eq!(Ktx2Format::Bc7RgbaUnorm, parsed.format);
    assert_eq!(2, parsed.mip_levels());
}

#[test]
fn same_input_and_config_are_byte_deterministic() {
    let first = import_external(
        "encode-deterministic-a",
        &support::png_rgba(8, 8),
        None,
        TextureEncodeConfig {
            quality: 1,
            ..TextureEncodeConfig::default()
        },
    );
    let second = import_external(
        "encode-deterministic-b",
        &support::png_rgba(8, 8),
        None,
        TextureEncodeConfig {
            quality: 1,
            ..TextureEncodeConfig::default()
        },
    );
    assert_eq!(first.textures[0].bytes(), second.textures[0].bytes());
    assert_eq!(
        serde_json::to_vec_pretty(&first).unwrap(),
        serde_json::to_vec_pretty(&second).unwrap()
    );
}

#[test]
fn cli_ktx2_pack_is_readable_and_records_metadata() {
    let dir = support::temp_dir("encode-ocpk");
    let input = dir.write("model.glb", &support::full_glb());
    let output = dir.join("assets.ocpk");
    let result = Command::new(binary())
        .args([
            os("--in"),
            input.as_os_str().to_os_string(),
            os("--ocpk"),
            output.as_os_str().to_os_string(),
            os("--ktx2"),
            os("--texture-quality"),
            os("1"),
        ])
        .output()
        .expect("run oncraft-gltf-import");
    assert_eq!(
        result.status.code(),
        Some(0),
        "stderr: {}",
        String::from_utf8_lossy(&result.stderr)
    );
    let stdout = String::from_utf8_lossy(&result.stdout);
    assert!(stdout.contains("texture-encode"), "stdout: {stdout}");
    assert!(stdout.contains("format=bc7"), "stdout: {stdout}");

    let bytes = std::fs::read(&output).expect("read pack");
    let pack = AssetPack::parse(&bytes).expect("parse pack");
    pack.verify_hashes().expect("hashes");

    let scene_bytes = pack.payload("scene/imported.json").expect("scene");
    let scene: serde_json::Value = serde_json::from_slice(scene_bytes).expect("scene JSON");
    let texture = &scene["textures"][0];
    assert_eq!("ktx2", texture["format"]);
    assert_eq!("bc7_srgb", texture["encoding"]["output_format"]);
    let blob = texture["blob"].as_str().expect("blob id");
    assert!(blob.ends_with(".ktx2"));

    let entry = pack.entry(blob).expect("texture entry");
    assert_eq!(AssetKind::Texture, entry.kind());
    let metadata = entry.metadata().expect("texture metadata");
    assert!(metadata.contains("\"encoder\":\"basis-universal\""));
    assert!(metadata.contains("\"output_format\":\"bc7_srgb\""));
    assert!(metadata.contains("\"vk_format\":146"));

    let payload = pack.payload(blob).expect("texture payload");
    let parsed = parse_ktx2(payload).expect("packed KTX2");
    assert_eq!(Ktx2Format::Bc7RgbaUnormSrgb, parsed.format);
    assert_eq!((2, 2), (parsed.width, parsed.height));
    assert_eq!(1, parsed.mip_levels());
    assert_eq!(16, parsed.levels[0].data.len());
}

#[test]
fn cli_out_writes_ktx2_blobs() {
    let dir = support::temp_dir("encode-out");
    let input = dir.write("model.glb", &support::full_glb());
    let output = dir.join("imported.json");
    let result = Command::new(binary())
        .args([
            os("--in"),
            input.as_os_str().to_os_string(),
            os("--out"),
            output.as_os_str().to_os_string(),
            os("--texture-format"),
            os("ktx2"),
        ])
        .output()
        .expect("run oncraft-gltf-import");
    assert_eq!(
        result.status.code(),
        Some(0),
        "stderr: {}",
        String::from_utf8_lossy(&result.stderr)
    );

    let json = std::fs::read(&output).expect("read scene JSON");
    let scene: serde_json::Value = serde_json::from_slice(&json).expect("scene JSON");
    let blob = scene["textures"][0]["blob"].as_str().expect("blob");
    assert!(blob.ends_with(".ktx2"));
    let payload = std::fs::read(dir.join(blob)).expect("read blob");
    let parsed = parse_ktx2(&payload).expect("written KTX2");
    assert!(parsed.is_compressed());
}

#[test]
fn invalid_cli_texture_options_are_usage_errors() {
    let dir = support::temp_dir("encode-usage");
    let input = dir.write("model.glb", &support::full_glb());
    let output = dir.join("assets.ocpk");

    for args in [
        vec!["--ktx2", "--texture-quality", "9"],
        vec!["--texture-format", "astc"],
        vec!["--ktx2", "--texture-srgb", "--texture-normal-map"],
        vec!["--texture-quality", "2"],
    ] {
        let mut command = Command::new(binary());
        command
            .args([os("--in"), input.as_os_str().to_os_string()])
            .args([os("--ocpk"), output.as_os_str().to_os_string()])
            .args(args.iter().map(os));
        let result = command.output().expect("run CLI");
        assert_eq!(result.status.code(), Some(2), "args: {args:?}");
        assert!(!output.exists());
    }
}

#[test]
fn invalid_config_and_oversized_texture_fail_without_output() {
    let config = TextureEncodeConfig {
        quality: 9,
        ..TextureEncodeConfig::default()
    };
    let error = config.validate().unwrap_err();
    assert!(matches!(error, TextureEncodeError::InvalidConfig(_)));

    let dir = support::temp_dir("encode-oversized");
    let input = dir.write("model.glb", &support::full_glb());
    let output = dir.join("imported.json");
    // The fixture PNG is 2×2, so cap the limit at 1×1 to fail before encoding.
    let result = Command::new(binary())
        .args([
            os("--in"),
            input.as_os_str().to_os_string(),
            os("--out"),
            output.as_os_str().to_os_string(),
            os("--ktx2"),
            os("--max-texture"),
            os("1"),
        ])
        .output()
        .expect("run CLI");
    assert_eq!(result.status.code(), Some(3));
    assert!(!output.exists());
}
