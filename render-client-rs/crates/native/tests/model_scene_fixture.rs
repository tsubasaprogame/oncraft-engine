//! End-to-end checks for the committed tiny model-scene fixture.
//!
//! The fixture is a 2×2 textured cube with two nodes (parent + scaled child).
//! It exercises hierarchy, material factors and the RGBA8 texture blob without
//! needing a real glTF cook in CI.

use std::path::PathBuf;

use oncraft_asset::AssetKind;
use oncraft_native::model_scene::{
    load_model_scene, load_named_models, NamedModelSpec, SceneSource, SCENE_ENTRY_ID,
};
use oncraft_render_pack::{write, PackEntry};

fn fixture_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/model-scene")
}

#[test]
fn json_fixture_loads_with_hierarchy_and_texture() {
    let loaded = load_model_scene(&fixture_dir().join("scene.json")).expect("fixture loads");
    assert_eq!(2, loaded.summary.source_nodes);
    assert_eq!(2, loaded.summary.mesh_nodes);
    assert_eq!(1, loaded.summary.source_meshes);
    assert_eq!(1, loaded.summary.primitives);
    assert_eq!(1, loaded.summary.materials);
    assert_eq!(1, loaded.summary.textures);
    assert_eq!(2, loaded.summary.draws);
    assert_eq!(24, loaded.summary.triangles, "two nodes × 12 triangles");
    assert_eq!(24, loaded.summary.vertices, "one shared cube mesh");
    assert_eq!(16, loaded.summary.texture_bytes);
    assert_eq!(1, loaded.scene.textures.len());
    // Older cooked JSON without normal_scale/occlusion_strength loads with
    // glTF defaults; base colour is uploaded as sRGB.
    let material = &loaded.scene.materials[0];
    assert_eq!(1.0, material.normal_scale);
    assert_eq!(1.0, material.occlusion_strength);
    assert!(!material.double_sided);
    assert_eq!(Some(0), material.base_color_texture);
    assert!(loaded.scene.textures[0].srgb);
    assert_eq!(24, loaded.scene.meshes[0].vertices.len());
    // The child is translated by +2.4 on X, so the conservative AABB grows to
    // the right while the root cube keeps [-1, 1] on X.
    assert!(loaded.bounds.min[0] <= -1.0 + 1e-5);
    assert!(loaded.bounds.max[0] > 2.0);
    assert!((loaded.bounds.center()[2] - 0.0).abs() < 1e-5);
}

#[test]
fn ocpk_fixture_round_trips_through_the_reader() {
    let directory = fixture_dir();
    let scene = std::fs::read(directory.join("scene.json")).expect("scene JSON");
    let texture = std::fs::read(directory.join("textures/checker.rgba8")).expect("texture blob");
    let pack_path =
        std::env::temp_dir().join(format!("oncraft-model-scene-{}.ocpk", std::process::id()));
    let _ = std::fs::remove_file(&pack_path);
    write(
        &pack_path,
        [
            PackEntry::new(SCENE_ENTRY_ID, AssetKind::Model, scene),
            PackEntry::new("textures/checker.rgba8", AssetKind::Texture, texture),
        ],
    )
    .expect("pack fixture writes");

    let from_pack = load_model_scene(&pack_path).expect("pack scene loads");
    let from_json = load_model_scene(&directory.join("scene.json")).expect("JSON scene loads");
    assert_eq!(from_json.summary, from_pack.summary);
    assert_eq!(from_json.scene, from_pack.scene);
    assert_eq!(
        oncraft_native::model_scene::SceneSource::Ocpk,
        from_pack.source
    );

    let output = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--model-scene")
        .arg(&pack_path)
        .output()
        .expect("headless binary runs on OCPK");
    assert!(
        output.status.success(),
        "stderr={}",
        String::from_utf8_lossy(&output.stderr)
    );
    assert!(
        String::from_utf8_lossy(&output.stdout).contains("source=ocpk"),
        "OCPK source missing: {}",
        String::from_utf8_lossy(&output.stdout)
    );
    let _ = std::fs::remove_file(&pack_path);
}

#[test]
fn headless_hidden_binary_exits_cleanly() {
    // `--hidden` without `--window` is a no-op selection for the headless
    // inspector; the same counts must be printed and the process must exit 0.
    let output = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--model-scene")
        .arg(fixture_dir().join("scene.json"))
        .arg("--hidden")
        .output()
        .expect("headless binary runs");
    assert!(
        output.status.success(),
        "stderr={}",
        String::from_utf8_lossy(&output.stderr)
    );
    let stdout = String::from_utf8_lossy(&output.stdout);
    assert!(stdout.contains("draws=2"), "{stdout}");
}

fn write_edit(directory: &std::path::Path, draw: u32, translation: [f32; 3]) -> PathBuf {
    let base = fixture_dir().join("scene.json");
    let base_bytes = std::fs::read(&base).expect("base bytes");
    let document = serde_json::json!({
        "format": "oncraft.scene-edit",
        "version": 2,
        "baseSha256": oncraft_asset::sha256::hex(&oncraft_asset::sha256::digest(&base_bytes)),
        "base": base.to_string_lossy().replace('\\', "/"),
        "draws": [{
            "draw": draw,
            "model": glam::Mat4::from_translation(glam::Vec3::from_array(translation))
                .to_cols_array(),
        }],
    });
    let path = directory.join("edit.scene-edit.json");
    std::fs::write(
        &path,
        serde_json::to_vec_pretty(&document).expect("edit JSON"),
    )
    .expect("write edit");
    path
}

#[test]
fn bake_scene_cli_writes_a_standalone_pack() {
    let directory =
        std::env::temp_dir().join(format!("oncraft-native-bake-cli-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&directory);
    std::fs::create_dir_all(&directory).expect("temp directory");
    let edit = write_edit(&directory, 1, [3.0, 4.0, 5.0]);
    let baked = directory.join("baked.ocpk");

    let output = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--model-scene")
        .arg(&edit)
        .arg("--bake-scene")
        .arg(&baked)
        .output()
        .expect("bake runs");
    assert!(
        output.status.success(),
        "stderr={}",
        String::from_utf8_lossy(&output.stderr)
    );
    let stdout = String::from_utf8_lossy(&output.stdout);
    assert!(stdout.contains("format=ocpk"), "{stdout}");
    assert!(stdout.contains("edited_draws=1"), "{stdout}");

    let loaded = load_model_scene(&baked).expect("baked pack loads");
    assert_eq!(2, loaded.scene.draws.len());
    let origin = loaded.scene.draws[1].model.w_axis.truncate();
    assert!((origin - glam::Vec3::new(3.0, 4.0, 5.0)).length() < 1.0e-4);

    let inspection = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--model-scene")
        .arg(&baked)
        .output()
        .expect("inspection runs");
    assert!(
        inspection.status.success(),
        "stderr={}",
        String::from_utf8_lossy(&inspection.stderr)
    );
    assert!(String::from_utf8_lossy(&inspection.stdout).contains("source=ocpk"));
    let _ = std::fs::remove_dir_all(directory);
}

#[test]
fn stale_scene_hash_fails_unless_explicitly_ignored() {
    let directory =
        std::env::temp_dir().join(format!("oncraft-native-bake-hash-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&directory);
    std::fs::create_dir_all(&directory).expect("temp directory");
    let edit = write_edit(&directory, 1, [1.0, 0.0, 0.0]);
    let text = std::fs::read_to_string(&edit).expect("edit");
    let text = text.replace(
        &format!(
            "\"baseSha256\": \"{}\"",
            oncraft_asset::sha256::hex(&oncraft_asset::sha256::digest(
                &std::fs::read(fixture_dir().join("scene.json")).expect("base")
            ))
        ),
        &format!("\"baseSha256\": \"{}\"", "0".repeat(64)),
    );
    std::fs::write(&edit, text).expect("stale edit");

    let failed = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--model-scene")
        .arg(&edit)
        .output()
        .expect("headless runs");
    assert!(!failed.status.success());
    assert!(
        String::from_utf8_lossy(&failed.stderr).contains("changed since"),
        "stderr={}",
        String::from_utf8_lossy(&failed.stderr)
    );

    let ignored = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--model-scene")
        .arg(&edit)
        .arg("--ignore-scene-hash")
        .output()
        .expect("headless runs");
    assert!(
        ignored.status.success(),
        "stderr={}",
        String::from_utf8_lossy(&ignored.stderr)
    );
    assert!(
        String::from_utf8_lossy(&ignored.stderr).contains("warning: base scene changed"),
        "stderr={}",
        String::from_utf8_lossy(&ignored.stderr)
    );
    let _ = std::fs::remove_dir_all(directory);
}

fn model_instances_snapshot() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../fixtures/model-instances-snapshot-v1.json")
}

#[test]
fn named_models_load_from_json_and_ocpk() {
    let directory = fixture_dir();
    let scene = std::fs::read(directory.join("scene.json")).expect("scene JSON");
    let texture = std::fs::read(directory.join("textures/checker.rgba8")).expect("texture blob");
    let pack_path =
        std::env::temp_dir().join(format!("oncraft-named-model-{}.ocpk", std::process::id()));
    let _ = std::fs::remove_file(&pack_path);
    write(
        &pack_path,
        [
            PackEntry::new(SCENE_ENTRY_ID, AssetKind::Model, scene),
            PackEntry::new("textures/checker.rgba8", AssetKind::Texture, texture),
        ],
    )
    .expect("pack fixture writes");

    let models = load_named_models(&[
        NamedModelSpec {
            id: "ship".to_string(),
            path: directory.join("scene.json"),
        },
        NamedModelSpec {
            id: "station".to_string(),
            path: pack_path.clone(),
        },
    ])
    .expect("named models load");
    assert_eq!(2, models.len());
    assert_eq!("ship", models[0].id);
    assert_eq!(SceneSource::Json, models[0].loaded.source);
    assert_eq!(SceneSource::Ocpk, models[1].loaded.source);
    assert_eq!(models[0].loaded.scene, models[1].loaded.scene);
    let _ = std::fs::remove_file(&pack_path);
}

#[test]
fn headless_snapshot_models_report_instance_counts() {
    let output = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--snapshot")
        .arg(model_instances_snapshot())
        .arg("--model")
        .arg(format!(
            "ship={}",
            fixture_dir().join("scene.json").display()
        ))
        .arg("--model")
        .arg(format!(
            "station={}",
            fixture_dir().join("scene.json").display()
        ))
        .arg("--presentation")
        .output()
        .expect("headless binary runs");
    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);
    assert!(
        output.status.success(),
        "exit={:?} stderr={stderr}",
        output.status.code()
    );
    assert!(stdout.contains("model-asset: id=ship"), "{stdout}");
    assert!(stdout.contains("model-asset: id=station"), "{stdout}");
    assert!(
        stdout.contains("modelInstances=3"),
        "summary channel missing: {stdout}"
    );
    assert!(
        stdout.contains("model-instances: instances=3 registered=2 unknown=0"),
        "instance diagnostic missing: {stdout}"
    );

    // Unknown ids are reported even in the headless diagnostic.
    let unknown = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--snapshot")
        .arg(model_instances_snapshot())
        .arg("--model")
        .arg(format!(
            "station={}",
            fixture_dir().join("scene.json").display()
        ))
        .output()
        .expect("headless binary runs");
    let stdout = String::from_utf8_lossy(&unknown.stdout);
    assert!(unknown.status.success());
    assert!(
        stdout.contains("model-instances: instances=3 registered=1 unknown=2"),
        "{stdout}"
    );
}

#[test]
#[ignore = "requires a wgpu adapter (WARP on Windows); run for manual acceptance"]
fn hidden_window_smoke_renders_model_instances() {
    let output = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--window")
        .arg("--demo")
        .arg("--scene")
        .arg(model_instances_snapshot())
        .arg("--model")
        .arg(format!(
            "ship={}",
            fixture_dir().join("scene.json").display()
        ))
        .arg("--model")
        .arg(format!(
            "station={}",
            fixture_dir().join("scene.json").display()
        ))
        .arg("--hidden")
        .arg("--connect-seconds")
        .arg("1")
        .arg("--no-audio")
        .arg("--adapter")
        .arg("warp")
        .output()
        .expect("window smoke runs");
    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);
    assert!(
        output.status.success(),
        "exit={:?} stderr={stderr} stdout={stdout}",
        output.status.code()
    );
    assert!(stdout.contains("model-asset-upload: id=ship"), "{stdout}");
    assert!(
        stdout.contains("model-asset-upload: id=station"),
        "{stdout}"
    );
    assert!(
        stdout.contains("model-instances: registered=2 instances=3"),
        "instance draw report missing: {stdout}"
    );
}

fn write_overrides(name: &str, json: &str) -> PathBuf {
    let path = std::env::temp_dir().join(format!("oncraft-{name}-{}.json", std::process::id()));
    std::fs::write(&path, json).expect("override fixture writes");
    path
}

#[test]
fn material_overrides_apply_in_the_headless_binary() {
    let path = write_overrides(
        "materials",
        r#"{
          "format": "oncraft.model-material-overrides",
          "version": 1,
          "materials": [
            {"name": "checker", "patch": {"roughness": 0.25, "metallic": 0.9}}
          ],
          "objects": [
            {"name": "offset-cube", "patch": {
              "alphaMode": "blend",
              "baseColor": [0.3, 0.6, 1.0, 0.35]
            }}
          ]
        }"#,
    );
    let output = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--model-scene")
        .arg(fixture_dir().join("scene.json"))
        .arg("--material-overrides")
        .arg(&path)
        .arg("--presentation")
        .output()
        .expect("headless binary runs with overrides");
    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);
    assert!(
        output.status.success(),
        "exit={:?} stderr={stderr} stdout={stdout}",
        output.status.code()
    );
    assert!(
        stdout.contains("material-overrides: path=")
            && stdout.contains("materials=1")
            && stdout.contains("objects=1")
            && stdout.contains("draw_materials=1"),
        "override diagnostic missing: {stdout}"
    );
    let root = stdout
        .lines()
        .find(|line| line.contains("draw 0:"))
        .expect("root draw row");
    assert!(root.contains("name=root"), "{root}");
    assert!(root.contains("alpha=opaque"), "{root}");
    assert!(root.contains("roughness=0.250"), "{root}");
    assert!(root.contains("metallic=0.900"), "{root}");
    let child = stdout
        .lines()
        .find(|line| line.contains("draw 1:"))
        .expect("child draw row");
    assert!(child.contains("name=offset-cube"), "{child}");
    assert!(child.contains("alpha=blend"), "{child}");
    assert!(
        child.contains("base_color=(0.300, 0.600, 1.000, 0.350)"),
        "{child}"
    );
    // The material override edits the shared source material, so the child
    // inherits metallic/roughness before its object patch is cloned.
    assert!(child.contains("roughness=0.250"), "{child}");

    let missing_path = write_overrides(
        "materials-missing",
        r#"{
          "format": "oncraft.model-material-overrides",
          "version": 1,
          "objects": [{"name": "missing", "patch": {"roughness": 0.5}}]
        }"#,
    );
    let missing = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--model-scene")
        .arg(fixture_dir().join("scene.json"))
        .arg("--material-overrides")
        .arg(&missing_path)
        .output()
        .expect("headless binary runs");
    assert_eq!(Some(2), missing.status.code());
    let stderr = String::from_utf8_lossy(&missing.stderr);
    assert!(stderr.contains("missing"), "{stderr}");
    assert!(stderr.contains("root"), "available names missing: {stderr}");
    let _ = std::fs::remove_file(&path);
    let _ = std::fs::remove_file(&missing_path);
}

#[test]
fn material_overrides_target_named_models_in_the_headless_binary() {
    let path = write_overrides(
        "named-materials",
        r#"{
          "format": "oncraft.model-material-overrides",
          "version": 1,
          "materials": [
            {"modelId": "hero", "name": "checker", "patch": {"roughness": 0.25}}
          ],
          "objects": [
            {"modelId": "hero", "name": "offset-cube", "patch": {
              "alphaMode": "blend",
              "baseColor": [0.3, 0.6, 1.0, 0.35]
            }}
          ]
        }"#,
    );
    let snapshot = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../fixtures/model-instances-snapshot-v1.json");
    let spec = format!("hero={}", fixture_dir().join("scene.json").display());
    let output = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--snapshot")
        .arg(&snapshot)
        .arg("--model")
        .arg(&spec)
        .arg("--material-overrides")
        .arg(&path)
        .arg("--presentation")
        .output()
        .expect("headless binary runs with named model overrides");
    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);
    assert!(
        output.status.success(),
        "exit={:?} stderr={stderr} stdout={stdout}",
        output.status.code()
    );
    assert!(
        stdout.contains("material-overrides: path=")
            && stdout.contains("materials=1")
            && stdout.contains("objects=1")
            && stdout.contains("draw_materials=1"),
        "override report missing: {stdout}"
    );
    assert!(stdout.contains("model-asset: id=hero"), "{stdout}");

    let unknown = write_overrides(
        "named-materials-unknown",
        r#"{
          "format": "oncraft.model-material-overrides",
          "version": 1,
          "materials": [
            {"modelId": "ghost", "name": "checker", "patch": {"roughness": 0.25}}
          ]
        }"#,
    );
    let rejected = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--snapshot")
        .arg(&snapshot)
        .arg("--model")
        .arg(&spec)
        .arg("--material-overrides")
        .arg(&unknown)
        .output()
        .expect("headless binary runs");
    assert_eq!(Some(2), rejected.status.code());
    let stderr = String::from_utf8_lossy(&rejected.stderr);
    assert!(
        stderr.contains("modelId 'ghost' does not match any --model or attachment"),
        "{stderr}"
    );
    assert!(stderr.contains("hero"), "{stderr}");

    let bare = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--material-overrides")
        .arg(&path)
        .output()
        .expect("headless binary runs");
    assert_eq!(Some(2), bare.status.code());
    let stderr = String::from_utf8_lossy(&bare.stderr);
    assert!(
        stderr.contains("--material-overrides requires --model-scene or --model"),
        "{stderr}"
    );
    let _ = std::fs::remove_file(&path);
    let _ = std::fs::remove_file(&unknown);
}

#[test]
fn headless_binary_reports_the_fixture_counts_and_exits_cleanly() {
    let output = std::process::Command::new(env!("CARGO_BIN_EXE_oncraft-native"))
        .arg("--model-scene")
        .arg(fixture_dir().join("scene.json"))
        .arg("--presentation")
        .output()
        .expect("headless binary runs");
    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);
    assert!(
        output.status.success(),
        "exit={:?} stderr={stderr}",
        output.status.code()
    );
    assert!(
        stdout.contains("nodes=2 mesh_nodes=2"),
        "summary line missing: {stdout}"
    );
    assert!(stdout.contains("draws=2"), "draw count missing: {stdout}");
    assert!(
        stdout.contains("triangles=24"),
        "triangle count missing: {stdout}"
    );
    assert!(
        stdout.contains("textures=1"),
        "texture count missing: {stdout}"
    );
    assert!(
        stdout.contains("  draw 0:"),
        "presentation rows missing: {stdout}"
    );
    assert!(stderr.is_empty(), "unexpected stderr: {stderr}");
}
