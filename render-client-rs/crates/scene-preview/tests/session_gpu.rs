//! GPU check for the persistent session: one process, one device, two camera
//! requests. Skips cleanly when the host exposes no headless wgpu adapter.

use std::fs;
use std::io::{BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};

use oncraft_scene_preview::sha256::sha256_hex;
use serde_json::{json, Value};

const BIN: &str = env!("CARGO_BIN_EXE_oncraft-scene-preview");

fn output_dir() -> PathBuf {
    let dir = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("scene-preview-session");
    fs::create_dir_all(&dir).expect("create session output directory");
    dir
}

fn fixture_scene() -> Value {
    let path =
        Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/verdant-basin.scene.json");
    let json = fs::read_to_string(path).expect("fixture is readable");
    serde_json::from_str(&json).expect("fixture parses")
}

fn request(id: &str, position: [f64; 3], out: &Path) -> String {
    serde_json::to_string(&json!({
        "version": 1,
        "id": id,
        "scene": fixture_scene(),
        "camera": {
            "position": position,
            "target": [0.0, 24.0, 0.0],
            "fovY": 60.0
        },
        "outputPath": out.to_string_lossy(),
        "width": 160,
        "height": 120
    }))
    .expect("request JSON")
}

fn inline_request(id: &str, position: [f64; 3]) -> String {
    serde_json::to_string(&json!({
        "version": 1,
        "id": id,
        "scene": fixture_scene(),
        "camera": {
            "position": position,
            "target": [0.0, 24.0, 0.0],
            "fovY": 60.0
        },
        "inlinePng": true,
        "width": 160,
        "height": 120
    }))
    .expect("request JSON")
}

fn read_response(reader: &mut BufReader<std::process::ChildStdout>) -> Value {
    let mut line = String::new();
    let read = reader.read_line(&mut line).expect("read response");
    assert!(read > 0, "session process closed stdout before responding");
    serde_json::from_str(&line).expect("response JSON")
}

fn decode_png(path: &Path) -> Vec<u8> {
    let file = fs::File::open(path).expect("open PNG");
    let decoder = png::Decoder::new(file);
    let mut reader = decoder.read_info().expect("PNG header");
    let mut buffer = vec![0; reader.output_buffer_size()];
    let info = reader.next_frame(&mut buffer).expect("PNG frame");
    buffer.truncate(info.buffer_size());
    buffer
}

fn changed_pixels(left: &[u8], right: &[u8]) -> usize {
    left.as_chunks::<4>()
        .0
        .iter()
        .zip(right.as_chunks::<4>().0.iter())
        .filter(|(left, right)| left != right)
        .count()
}

#[test]
fn two_camera_requests_reuse_one_session_process_and_device() {
    let dir = output_dir();
    let first_path = dir.join("session-camera-a.png");
    let second_path = dir.join("session-camera-b.png");
    let _ = fs::remove_file(&first_path);
    let _ = fs::remove_file(&second_path);

    let mut child = Command::new(BIN)
        .arg("--session")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawn session scene preview");
    let mut stdin = child.stdin.take().expect("session stdin");
    let mut stdout = BufReader::new(child.stdout.take().expect("session stdout"));

    let first_request = request("camera-a", [180.0, 180.0, 260.0], &first_path);
    let second_request = request("camera-b", [260.0, 220.0, 40.0], &second_path);
    writeln!(stdin, "{first_request}").expect("write first request");
    writeln!(stdin, "{second_request}").expect("write second request");
    stdin.flush().expect("flush requests");

    let first = read_response(&mut stdout);
    if first["ok"].as_bool() != Some(true) {
        let message = first["error"]["message"].as_str().unwrap_or_default();
        if message.contains("adapter") || message.contains("wgpu") {
            drop(stdin);
            let status = child.wait().expect("session exits after EOF");
            eprintln!(
                "skipping GPU session test: no headless wgpu adapter ({message}); exit {status}"
            );
            return;
        }
    }
    assert_eq!(Some(true), first["ok"].as_bool(), "first: {first}");
    let second = read_response(&mut stdout);
    assert_eq!(Some(true), second["ok"].as_bool(), "second: {second}");
    assert_eq!("camera-a", first["id"]);
    assert_eq!("camera-b", second["id"]);
    assert_eq!(160, first["width"]);
    assert_eq!(120, first["height"]);
    assert_ne!(first["sha256"], second["sha256"]);
    assert!(first_path.exists(), "first PNG must exist");
    assert!(second_path.exists(), "second PNG must exist");

    let first_pixels = decode_png(&first_path);
    let second_pixels = decode_png(&second_path);
    assert_eq!(first_pixels.len(), second_pixels.len());
    let changed = changed_pixels(&first_pixels, &second_pixels);
    assert!(
        changed > 100,
        "different cameras must produce different pixels, changed {changed}"
    );

    drop(stdin);
    let status = child.wait().expect("session exits after EOF");
    assert_eq!(Some(0), status.code(), "EOF must exit cleanly");
}

#[test]
fn two_inline_requests_decode_without_writing_files() {
    let dir = output_dir();
    // Inline mode must not create these; remove leftovers from earlier runs.
    let sentinel_a = dir.join("inline-camera-a.png");
    let sentinel_b = dir.join("inline-camera-b.png");
    let _ = fs::remove_file(&sentinel_a);
    let _ = fs::remove_file(&sentinel_b);

    let mut child = Command::new(BIN)
        .arg("--session")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawn session scene preview");
    let mut stdin = child.stdin.take().expect("session stdin");
    let mut stdout = BufReader::new(child.stdout.take().expect("session stdout"));

    let first_request = inline_request("inline-a", [180.0, 180.0, 260.0]);
    let second_request = inline_request("inline-b", [260.0, 220.0, 40.0]);
    writeln!(stdin, "{first_request}").expect("write first request");
    writeln!(stdin, "{second_request}").expect("write second request");
    stdin.flush().expect("flush requests");

    let first = read_response(&mut stdout);
    if first["ok"].as_bool() != Some(true) {
        let message = first["error"]["message"].as_str().unwrap_or_default();
        if message.contains("adapter") || message.contains("wgpu") {
            drop(stdin);
            let status = child.wait().expect("session exits after EOF");
            eprintln!(
                "skipping inline GPU session test: no headless wgpu adapter ({message}); exit {status}"
            );
            return;
        }
    }
    assert_eq!(Some(true), first["ok"].as_bool(), "first: {first}");
    let second = read_response(&mut stdout);
    assert_eq!(Some(true), second["ok"].as_bool(), "second: {second}");

    for (response, expected_id) in [(&first, "inline-a"), (&second, "inline-b")] {
        assert_eq!(expected_id, response["id"]);
        assert_eq!(Some(true), response["inlinePng"].as_bool());
        assert!(
            response.get("outputPath").is_none(),
            "inline responses must not carry outputPath"
        );
        assert_eq!(160, response["width"]);
        assert_eq!(120, response["height"]);

        let encoded = response["pngBase64"].as_str().expect("pngBase64");
        let png = oncraft_scene_preview::base64::decode(encoded).expect("valid base64");
        assert_eq!(
            oncraft_scene_preview::sha256::sha256_hex(&png),
            response["sha256"].as_str().expect("sha256")
        );
        let decoder = png::Decoder::new(std::io::Cursor::new(png));
        let mut reader = decoder.read_info().expect("PNG header");
        let mut buffer = vec![0; reader.output_buffer_size()];
        let info = reader.next_frame(&mut buffer).expect("PNG frame");
        assert_eq!((160, 120), (info.width, info.height));
    }
    assert_ne!(first["sha256"], second["sha256"]);
    assert!(!sentinel_a.exists(), "inline mode must not write a PNG");
    assert!(!sentinel_b.exists(), "inline mode must not write a PNG");

    drop(stdin);
    let status = child.wait().expect("session exits after EOF");
    assert_eq!(Some(0), status.code(), "EOF must exit cleanly");
}

fn v2_request(
    id: &str,
    scene_revision: u64,
    revision: u64,
    include_scene: bool,
    position: [f64; 3],
) -> String {
    let mut request = json!({
        "version": 2,
        "id": id,
        "sceneRevision": scene_revision,
        "revision": revision,
        "camera": {
            "position": position,
            "target": [0.0, 24.0, 0.0],
            "fovY": 60.0
        },
        "width": 160,
        "height": 120
    });
    if include_scene {
        request["scene"] = fixture_scene();
    }
    serde_json::to_string(&request).expect("v2 request JSON")
}

fn read_raw_frame(stdout: &mut BufReader<std::process::ChildStdout>) -> (Value, Vec<u8>) {
    let header = read_response(stdout);
    assert_eq!(Some(true), header["ok"].as_bool(), "v2 failed: {header}");
    assert_eq!("rawRgba8", header["format"]);
    let byte_length = header["byteLength"].as_u64().expect("byteLength") as usize;
    let mut payload = vec![0u8; byte_length];
    stdout.read_exact(&mut payload).expect("raw RGBA payload");
    (header, payload)
}

#[test]
fn v2_raw_and_camera_only_requests_reuse_one_process_and_device() {
    let mut child = Command::new(BIN)
        .arg("--session")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawn session scene preview");
    let mut stdin = child.stdin.take().expect("session stdin");
    let mut stdout = BufReader::new(child.stdout.take().expect("session stdout"));

    let first_request = v2_request("v2-a", 7, 1, true, [180.0, 180.0, 260.0]);
    let second_request = v2_request("v2-b", 7, 2, false, [260.0, 220.0, 40.0]);
    writeln!(stdin, "{first_request}").expect("write first v2 request");
    writeln!(stdin, "{second_request}").expect("write second v2 request");
    stdin.flush().expect("flush requests");

    let first_header = read_response(&mut stdout);
    if first_header["ok"].as_bool() != Some(true) {
        let message = first_header["error"]["message"]
            .as_str()
            .unwrap_or_default();
        if message.contains("adapter") || message.contains("wgpu") {
            drop(stdin);
            let status = child.wait().expect("session exits after EOF");
            eprintln!(
                "skipping v2 GPU session test: no headless wgpu adapter ({message}); exit {status}"
            );
            return;
        }
        panic!("unexpected v2 first response: {first_header}");
    }
    let first_length = first_header["byteLength"].as_u64().expect("byteLength") as usize;
    let mut first_payload = vec![0u8; first_length];
    stdout
        .read_exact(&mut first_payload)
        .expect("first raw payload");
    let (second_header, second_payload) = read_raw_frame(&mut stdout);

    assert_eq!(2, first_header["version"]);
    assert_eq!("v2-a", first_header["id"]);
    assert_eq!("rawRgba8", first_header["format"]);
    assert_eq!(7, first_header["sceneRevision"]);
    assert_eq!(1, first_header["requestRevision"]);
    assert_eq!(false, first_header["cameraOnly"]);
    assert_eq!(160 * 120 * 4, first_payload.len());
    assert_eq!(
        sha256_hex(&first_payload),
        first_header["sha256"].as_str().expect("sha256")
    );

    assert_eq!("v2-b", second_header["id"]);
    assert_eq!(7, second_header["sceneRevision"]);
    assert_eq!(2, second_header["requestRevision"]);
    assert_eq!(true, second_header["cameraOnly"]);
    assert_eq!(160 * 120 * 4, second_payload.len());
    assert_eq!(
        sha256_hex(&second_payload),
        second_header["sha256"].as_str().expect("sha256")
    );
    let changed = changed_pixels(&first_payload, &second_payload);
    assert!(
        changed > 100,
        "camera-only delta must still change pixels, changed {changed}"
    );

    drop(stdin);
    let status = child.wait().expect("session exits after EOF");
    assert_eq!(Some(0), status.code(), "EOF must exit cleanly");
}
