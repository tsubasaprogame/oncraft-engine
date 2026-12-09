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
        "version": 2,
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
