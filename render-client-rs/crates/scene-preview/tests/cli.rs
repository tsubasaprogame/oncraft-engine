//! End-to-end checks for the frozen `oncraft-scene-preview` command line.
//!
//! GPU tests skip cleanly when the host has no wgpu adapter; the parse/usage
//! tests always run.

use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::{Command, Output, Stdio};

const BIN: &str = env!("CARGO_BIN_EXE_oncraft-scene-preview");

fn fixture_path() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../../editor/src/main/resources/scenes/verdant-basin.scene.json")
}

fn output_dir() -> PathBuf {
    let dir = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("scene-preview-tests");
    fs::create_dir_all(&dir).expect("create test output directory");
    dir
}

fn run(args: &[&str], stdin: Option<&[u8]>) -> Output {
    let mut command = Command::new(BIN);
    command
        .args(args)
        .stdin(if stdin.is_some() {
            Stdio::piped()
        } else {
            Stdio::null()
        })
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    let mut child = command.spawn().expect("spawn scene preview");
    if let Some(input) = stdin {
        child
            .stdin
            .take()
            .expect("piped stdin")
            .write_all(input)
            .expect("write stdin");
    }
    child.wait_with_output().expect("wait for scene preview")
}

fn stderr(output: &Output) -> String {
    String::from_utf8_lossy(&output.stderr).into_owned()
}

fn adapter_missing(output: &Output) -> bool {
    output.status.code() == Some(4) && stderr(output).contains("no headless wgpu adapter")
}

fn exit_code(output: &Output) -> i32 {
    output
        .status
        .code()
        .expect("scene preview terminated by a signal")
}

struct DecodedPng {
    width: u32,
    height: u32,
    rgba: Vec<u8>,
}

fn decode_png(path: &Path) -> DecodedPng {
    let file = fs::File::open(path).expect("open PNG");
    let decoder = png::Decoder::new(file);
    let mut reader = decoder.read_info().expect("PNG header");
    let mut buffer = vec![0; reader.output_buffer_size()];
    let info = reader.next_frame(&mut buffer).expect("PNG frame");
    assert_eq!(png::ColorType::Rgba, info.color_type);
    assert_eq!(png::BitDepth::Eight, info.bit_depth);
    buffer.truncate(info.buffer_size());
    DecodedPng {
        width: info.width,
        height: info.height,
        rgba: buffer,
    }
}

fn non_black_pixels(rgba: &[u8]) -> usize {
    rgba.as_chunks::<4>()
        .0
        .iter()
        .filter(|pixel| (0..3).map(|channel| u32::from(pixel[channel])).sum::<u32>() > 30)
        .count()
}

fn changed_pixels(left: &[u8], right: &[u8]) -> usize {
    left.as_chunks::<4>()
        .0
        .iter()
        .zip(right.as_chunks::<4>().0.iter())
        .filter(|(left, right)| left != right)
        .count()
}

const TINY_SKY_SCENE: &str = r#"{
  "version": 1,
  "id": "tiny-sky",
  "name": "Tiny Sky",
  "entities": [
    {
      "id": "world",
      "components": {
        "lighting": {"enabled": true, "properties": {}},
        "sky": {"enabled": true, "properties": {}}
      }
    }
  ]
}"#;

fn tiny_scene_with_marker() -> String {
    r#"{
      "version": 1,
      "id": "tiny-marker",
      "name": "Tiny Marker",
      "entities": [
        {
          "id": "world",
          "components": {
            "lighting": {"enabled": true, "properties": {}},
            "sky": {"enabled": true, "properties": {}}
          }
        },
        {
          "id": "world/prop",
          "parentId": "world",
          "transform": {
            "position": {"x": 0.0, "y": 4.0, "z": 0.0},
            "rotation": {"x": 0.0, "y": 0.0, "z": 0.0},
            "scale": {"x": 2.0, "y": 2.0, "z": 2.0}
          }
        }
      ]
    }"#
    .to_string()
}

#[test]
fn bundled_scene_parses_and_renders_deterministically() {
    let dir = output_dir();
    let first = dir.join("verdant-first.png");
    let second = dir.join("verdant-second.png");
    let camera = "0,180,260,45,-25";
    let width = "240";
    let height = "160";
    for out in [&first, &second] {
        let result = run(
            &[
                "--scene",
                fixture_path().to_str().expect("fixture path"),
                "--out",
                out.to_str().expect("output path"),
                "--width",
                width,
                "--height",
                height,
                "--camera",
                camera,
            ],
            None,
        );
        if adapter_missing(&result) {
            eprintln!("skipping GPU test: no headless wgpu adapter");
            return;
        }
        assert_eq!(0, exit_code(&result), "render failed: {}", stderr(&result));
    }

    let first_png = decode_png(&first);
    let second_png = decode_png(&second);
    assert_eq!(240, first_png.width);
    assert_eq!(160, first_png.height);
    assert_eq!(
        first_png.rgba, second_png.rgba,
        "same camera must be deterministic"
    );
    let total = (first_png.width * first_png.height) as usize;
    let visible = non_black_pixels(&first_png.rgba);
    assert!(
        visible > total / 10,
        "expected visible content, non-black {visible}/{total}"
    );
}

#[test]
fn stdin_scene_only_lighting_and_sky_renders() {
    let dir = output_dir();
    let out = dir.join("stdin-tiny.png");
    let result = run(
        &[
            "--scene",
            "-",
            "--out",
            out.to_str().expect("output path"),
            "--width",
            "96",
            "--height",
            "64",
        ],
        Some(TINY_SKY_SCENE.as_bytes()),
    );
    if adapter_missing(&result) {
        eprintln!("skipping GPU test: no headless wgpu adapter");
        return;
    }
    assert_eq!(0, exit_code(&result), "render failed: {}", stderr(&result));
    let png = decode_png(&out);
    assert_eq!((96, 64), (png.width, png.height));
    let total = (png.width * png.height) as usize;
    assert!(non_black_pixels(&png.rgba) > total / 5);
}

#[test]
fn empty_scene_still_writes_a_valid_png() {
    let dir = output_dir();
    let out = dir.join("empty-scene.png");
    let result = run(
        &[
            "--scene",
            "-",
            "--out",
            out.to_str().expect("output path"),
            "--width",
            "64",
            "--height",
            "48",
        ],
        Some(&br#"{"version":1,"id":"empty","entities":[]}"#[..]),
    );
    if adapter_missing(&result) {
        eprintln!("skipping GPU test: no headless wgpu adapter");
        return;
    }
    assert_eq!(0, exit_code(&result), "render failed: {}", stderr(&result));
    let png = decode_png(&out);
    assert_eq!((64, 48), (png.width, png.height));
    let total = (png.width * png.height) as usize;
    assert!(non_black_pixels(&png.rgba) > total / 5);
}

#[test]
fn entity_markers_change_pixels() {
    let dir = output_dir();
    let without = dir.join("marker-without.png");
    let with = dir.join("marker-with.png");
    let camera = "0,30,90,0,-20";
    let base = run(
        &[
            "--scene",
            "-",
            "--out",
            without.to_str().expect("output path"),
            "--width",
            "160",
            "--height",
            "120",
            "--camera",
            camera,
        ],
        Some(TINY_SKY_SCENE.as_bytes()),
    );
    if adapter_missing(&base) {
        eprintln!("skipping GPU test: no headless wgpu adapter");
        return;
    }
    assert_eq!(0, exit_code(&base), "base render: {}", stderr(&base));

    let scene = tiny_scene_with_marker();
    let marked = run(
        &[
            "--scene",
            "-",
            "--out",
            with.to_str().expect("output path"),
            "--width",
            "160",
            "--height",
            "120",
            "--camera",
            camera,
        ],
        Some(scene.as_bytes()),
    );
    assert_eq!(0, exit_code(&marked), "marker render: {}", stderr(&marked));

    let base_png = decode_png(&without);
    let marker_png = decode_png(&with);
    assert_eq!(base_png.rgba.len(), marker_png.rgba.len());
    let changed = changed_pixels(&base_png.rgba, &marker_png.rgba);
    assert!(
        changed > 20,
        "a PBR marker must be visible, changed {changed} pixels"
    );
}

#[test]
fn malformed_scene_and_documented_exit_codes() {
    let dir = output_dir();
    let out = dir.join("never-written.png");
    let _ = fs::remove_file(&out);
    let out = out.to_str().expect("output path");

    let malformed = run(
        &[
            "--scene", "-", "--out", out, "--width", "8", "--height", "8",
        ],
        Some(&b"{ definitely not json"[..]),
    );
    assert_eq!(3, exit_code(&malformed));
    assert!(stderr(&malformed).contains("invalid scene JSON"));

    let future = run(
        &[
            "--scene", "-", "--out", out, "--width", "8", "--height", "8",
        ],
        Some(&br#"{"version":2,"id":"future","entities":[]}"#[..]),
    );
    assert_eq!(3, exit_code(&future));
    assert!(stderr(&future).contains("unsupported scene version"));

    let missing_parent = run(
        &[
            "--scene", "-", "--out", out, "--width", "8", "--height", "8",
        ],
        Some(&br#"{"version":1,"id":"x","entities":[{"id":"a","parentId":"nope"}]}"#[..]),
    );
    assert_eq!(3, exit_code(&missing_parent));
    assert!(stderr(&missing_parent).contains("missing parent"));

    let missing_scene_file = run(
        &[
            "--scene",
            dir.join("does-not-exist.scene.json")
                .to_str()
                .expect("path"),
            "--out",
            out,
            "--width",
            "8",
            "--height",
            "8",
        ],
        None,
    );
    assert_eq!(3, exit_code(&missing_scene_file));
    assert!(stderr(&missing_scene_file).contains("cannot read scene"));

    let missing_height = run(&["--scene", "-", "--out", out, "--width", "8"], None);
    assert_eq!(2, exit_code(&missing_height));
    assert!(stderr(&missing_height).contains("missing --height"));

    let zero_size = run(
        &[
            "--scene", "-", "--out", out, "--width", "0", "--height", "8",
        ],
        None,
    );
    assert_eq!(2, exit_code(&zero_size));
    assert!(stderr(&zero_size).contains("greater than zero"));

    let bad_camera = run(
        &[
            "--scene", "-", "--out", out, "--width", "8", "--height", "8", "--camera", "1,2,3,4",
        ],
        None,
    );
    assert_eq!(2, exit_code(&bad_camera));
    assert!(stderr(&bad_camera).contains("--camera"));

    assert!(
        !Path::new(out).exists(),
        "failed runs must not write an output"
    );
}
