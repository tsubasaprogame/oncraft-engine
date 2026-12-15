//! Process-level checks for the persistent session protocol that need no GPU.
//! All requests here fail during parsing/validation, before the render backend.

use std::io::{BufRead, BufReader, Write};
use std::process::{Command, Stdio};

use serde_json::{json, Value};

const BIN: &str = env!("CARGO_BIN_EXE_oncraft-scene-preview");

#[test]
fn malformed_unsupported_and_blank_lines_get_error_responses_and_keep_the_process_alive() {
    let mut child = Command::new(BIN)
        .arg("--session")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawn session scene preview");
    let mut stdin = child.stdin.take().expect("stdin");
    let mut stdout = BufReader::new(child.stdout.take().expect("stdout"));

    let unsupported = json!({
        "version": 3,
        "id": "future",
        "scene": {"version": 1, "id": "x", "entities": []},
        "camera": {"position": [1.0, 2.0, 3.0], "target": [0.0, 0.0, 0.0]},
        "outputPath": "unused.png"
    });
    writeln!(stdin, "{{ definitely not json").expect("malformed line");
    writeln!(stdin, "{unsupported}").expect("future version line");
    writeln!(stdin).expect("blank line");
    stdin.flush().expect("flush");
    drop(stdin);

    let mut responses = Vec::new();
    let mut line = String::new();
    while stdout.read_line(&mut line).expect("read response") > 0 {
        responses.push(serde_json::from_str::<Value>(&line).expect("stdout line is JSON"));
        line.clear();
    }
    assert_eq!(3, responses.len());
    assert_eq!("", responses[0]["id"]);
    assert_eq!("INVALID_JSON", responses[0]["error"]["code"]);
    assert_eq!("future", responses[1]["id"]);
    assert_eq!("UNSUPPORTED_VERSION", responses[1]["error"]["code"]);
    assert_eq!("INVALID_JSON", responses[2]["error"]["code"]);

    let status = child.wait().expect("session exits after EOF");
    assert_eq!(Some(0), status.code(), "EOF must exit 0");
}

#[test]
fn inline_requests_are_validated_before_any_gpu_work() {
    let mut child = Command::new(BIN)
        .arg("--session")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawn session scene preview");
    let mut stdin = child.stdin.take().expect("stdin");
    let mut stdout = BufReader::new(child.stdout.take().expect("stdout"));

    let camera = json!({"position": [1.0, 2.0, 3.0], "target": [0.0, 0.0, 0.0]});
    let scene = json!({"version": 1, "id": "scene", "entities": []});
    let oversized = json!({
        "version": 1,
        "id": "inline-oversized",
        "scene": scene,
        "camera": camera,
        "inlinePng": true,
        "width": 4097,
        "height": 16
    });
    let conflicting = json!({
        "version": 1,
        "id": "inline-conflict",
        "scene": scene,
        "camera": camera,
        "inlinePng": true,
        "outputPath": "unused.png",
        "width": 16,
        "height": 16
    });
    let bad_scene = json!({
        "version": 1,
        "id": "inline-bad-scene",
        "scene": {"version": 1, "id": "x", "entities": [{"id": "a", "parentId": "missing"}]},
        "camera": camera,
        "inlinePng": true,
        "width": 16,
        "height": 16
    });
    writeln!(stdin, "{oversized}").expect("oversized line");
    writeln!(stdin, "{conflicting}").expect("conflicting line");
    writeln!(stdin, "{bad_scene}").expect("bad scene line");
    stdin.flush().expect("flush");
    drop(stdin);

    let mut responses = Vec::new();
    let mut line = String::new();
    while stdout.read_line(&mut line).expect("read response") > 0 {
        responses.push(serde_json::from_str::<Value>(&line).expect("stdout line is JSON"));
        line.clear();
    }
    assert_eq!(3, responses.len());
    assert_eq!("inline-oversized", responses[0]["id"]);
    assert_eq!("INVALID_REQUEST", responses[0]["error"]["code"]);
    assert_eq!("inline-conflict", responses[1]["id"]);
    assert_eq!("INVALID_REQUEST", responses[1]["error"]["code"]);
    // Reaching SCENE_ERROR proves an inline request does not need outputPath
    // and that no GPU/encoder step ran for it.
    assert_eq!("inline-bad-scene", responses[2]["id"]);
    assert_eq!("SCENE_ERROR", responses[2]["error"]["code"]);

    let status = child.wait().expect("session exits after EOF");
    assert_eq!(Some(0), status.code(), "EOF must exit 0");
}

#[test]
fn v2_requests_are_validated_before_any_gpu_work() {
    let mut child = Command::new(BIN)
        .arg("--session")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawn session scene preview");
    let mut stdin = child.stdin.take().expect("stdin");
    let mut stdout = BufReader::new(child.stdout.take().expect("stdout"));

    let camera = json!({"position": [1.0, 2.0, 3.0], "target": [0.0, 0.0, 0.0]});
    let scene = json!({"version": 1, "id": "scene", "entities": []});
    let missing_revision = json!({
        "version": 2,
        "id": "v2-missing-revision",
        "scene": scene,
        "camera": camera,
        "width": 16,
        "height": 16
    });
    let png_field = json!({
        "version": 2,
        "id": "v2-png-field",
        "sceneRevision": 1,
        "scene": scene,
        "camera": camera,
        "inlinePng": true,
        "width": 16,
        "height": 16
    });
    let output_path = json!({
        "version": 2,
        "id": "v2-output-path",
        "sceneRevision": 1,
        "scene": scene,
        "camera": camera,
        "outputPath": "unused.png",
        "width": 16,
        "height": 16
    });
    let oversized = json!({
        "version": 2,
        "id": "v2-oversized",
        "sceneRevision": 1,
        "scene": scene,
        "camera": camera,
        "width": 4097,
        "height": 16
    });
    let unknown_delta = json!({
        "version": 2,
        "id": "v2-unknown-delta",
        "sceneRevision": 1,
        "camera": camera,
        "width": 16,
        "height": 16
    });
    let bad_cancel = json!({"version": 2, "type": "cancel", "id": "v2-bad-cancel"});
    let bad_scene = json!({
        "version": 2,
        "id": "v2-bad-scene",
        "sceneRevision": 1,
        "scene": {"version": 1, "id": "x", "entities": [{"id": "a", "parentId": "missing"}]},
        "camera": camera,
        "width": 16,
        "height": 16
    });
    let unknown_type = json!({
        "version": 2,
        "type": "resize",
        "id": "v2-unknown-type",
        "revision": 1
    });

    for request in [
        &missing_revision,
        &png_field,
        &output_path,
        &oversized,
        &unknown_delta,
        &bad_cancel,
        &bad_scene,
        &unknown_type,
    ] {
        writeln!(stdin, "{request}").expect("write v2 request");
    }
    stdin.flush().expect("flush");
    drop(stdin);

    let mut responses = Vec::new();
    let mut line = String::new();
    while stdout.read_line(&mut line).expect("read response") > 0 {
        responses.push(serde_json::from_str::<Value>(&line).expect("stdout line is JSON"));
        line.clear();
    }
    assert_eq!(8, responses.len());
    let expected = [
        ("v2-missing-revision", "INVALID_REQUEST"),
        ("v2-png-field", "INVALID_REQUEST"),
        ("v2-output-path", "INVALID_REQUEST"),
        ("v2-oversized", "INVALID_REQUEST"),
        ("v2-unknown-delta", "INVALID_REQUEST"),
        ("v2-bad-cancel", "INVALID_REQUEST"),
        ("v2-bad-scene", "SCENE_ERROR"),
        ("v2-unknown-type", "INVALID_REQUEST"),
    ];
    for (response, (id, code)) in responses.iter().zip(expected) {
        assert_eq!(
            Some(2),
            response["version"].as_u64(),
            "response: {response}"
        );
        assert_eq!(id, response["id"]);
        assert_eq!(false, response["ok"]);
        assert_eq!(code, response["error"]["code"]);
    }
    assert!(responses[4]["error"]["message"]
        .as_str()
        .expect("message")
        .contains("sceneRevision"));

    let status = child.wait().expect("session exits after EOF");
    assert_eq!(Some(0), status.code(), "EOF must exit 0");
}

#[test]
fn v2_cancel_round_trips_without_a_gpu() {
    let mut child = Command::new(BIN)
        .arg("--session")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawn session scene preview");
    let mut stdin = child.stdin.take().expect("stdin");
    let mut stdout = BufReader::new(child.stdout.take().expect("stdout"));

    let cancel = json!({"version": 2, "type": "cancel", "id": "c1", "revision": 4});
    let cancelled_render = json!({
        "version": 2,
        "id": "render-after-cancel",
        "sceneRevision": 1,
        "revision": 4,
        "scene": {"version": 1, "id": "scene", "entities": []},
        "camera": {"position": [1.0, 2.0, 3.0], "target": [0.0, 0.0, 0.0]},
        "width": 16,
        "height": 16
    });
    writeln!(stdin, "{cancel}").expect("cancel line");
    writeln!(stdin, "{cancelled_render}").expect("render line");
    stdin.flush().expect("flush");
    drop(stdin);

    let mut line = String::new();
    assert!(stdout.read_line(&mut line).expect("read ack") > 0);
    let ack: Value = serde_json::from_str(&line).expect("ack JSON");
    assert_eq!(Some(2), ack["version"].as_u64());
    assert_eq!("cancelAck", ack["type"]);
    assert_eq!("c1", ack["id"]);
    assert_eq!(Some(4), ack["revision"].as_u64());
    assert_eq!(Some(true), ack["ok"].as_bool());

    line.clear();
    assert!(stdout.read_line(&mut line).expect("read error") > 0);
    let error: Value = serde_json::from_str(&line).expect("error JSON");
    assert_eq!("render-after-cancel", error["id"]);
    assert_eq!("CANCELLED", error["error"]["code"]);

    let status = child.wait().expect("session exits after EOF");
    assert_eq!(Some(0), status.code(), "EOF must exit 0");
}

#[test]
fn session_flag_rejects_other_arguments_as_a_usage_error() {
    let output = Command::new(BIN)
        .args(["--session", "--scene", "unused.json"])
        .stdin(Stdio::null())
        .output()
        .expect("run session usage error");
    assert_eq!(Some(2), output.status.code());
    let stderr = String::from_utf8_lossy(&output.stderr);
    assert!(
        stderr.contains("--session does not accept other arguments"),
        "stderr was: {stderr}"
    );
    assert!(
        output.stdout.is_empty(),
        "usage errors must not write stdout"
    );
}
