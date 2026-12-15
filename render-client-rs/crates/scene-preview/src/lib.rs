//! Headless SceneDocument v1 preview renderer.
//!
//! This crate is read-only: it does not touch gameplay, protocol, editor or
//! save state. It parses the same authoring JSON the editor writes, builds one
//! deterministic frame through `oncraft-wgpu-renderer` and writes a PNG.

pub mod base64;
pub mod cli;
pub mod png_out;
pub mod render;
pub mod scene;
pub mod session;
pub mod sha256;

use std::io::{self, Read, Write};

pub use cli::{CameraSpec, CliArgs, UsageError, SESSION_USAGE, USAGE};
pub use png_out::{encode_rgba_png, write_atomic};
pub use render::{
    render_to_rgba, render_to_rgba_look_at, HeadlessPreview, LookAtCamera, PreviewCamera,
    MAX_PREVIEW_DIMENSION,
};
pub use scene::{
    PreviewPlan, SceneDocument, SceneError, SceneMetadata, SceneTransform, ValidatedScene,
    SCENE_FORMAT_VERSION,
};
pub use session::{
    run_session, run_session_with, GpuSessionBackend, SessionBackend, SessionCancelAck,
    SessionOutput, SessionResponse, SessionV2Ok, CODE_CANCELLED, CODE_INVALID_JSON,
    CODE_INVALID_REQUEST, CODE_OUTPUT_ERROR, CODE_RENDER_ERROR, CODE_SCENE_ERROR,
    CODE_UNSUPPORTED_VERSION, MAX_INLINE_DIMENSION, MAX_INLINE_PNG_BYTES, MAX_RAW_FRAME_BYTES,
    MAX_SESSION_DIMENSION, MAX_SESSION_FPS, RAW_RGBA8_FORMAT, SESSION_PROTOCOL_VERSION,
    SESSION_PROTOCOL_VERSION_V1, SESSION_PROTOCOL_VERSION_V2,
};

/// `--scene`/`--out`/`--width`/`--height` usage error.
pub const EXIT_USAGE: i32 = 2;
/// Scene JSON parse or SceneDocument validation error.
pub const EXIT_SCENE: i32 = 3;
/// Render, PNG encoding or output I/O error.
pub const EXIT_RENDER: i32 = 4;

/// Parse the process arguments, read stdin when requested and run the preview.
///
/// `--session` / `--serve` switch to the persistent line protocol: stdout is
/// protocol-only, diagnostics go to stderr, EOF exits `0`.
pub fn run_from_args<I, S>(args: I) -> i32
where
    I: IntoIterator<Item = S>,
    S: Into<String>,
{
    let args: Vec<String> = args.into_iter().map(Into::into).collect();
    let stdin = io::stdin();
    let stdout = io::stdout();
    let stderr = io::stderr();

    if args
        .iter()
        .any(|arg| arg == "--session" || arg == "--serve")
    {
        if args.len() != 1 {
            let mut stderr = stderr.lock();
            let _ = writeln!(
                stderr,
                "oncraft-scene-preview: --session does not accept other arguments"
            );
            let _ = writeln!(stderr, "{SESSION_USAGE}");
            return EXIT_USAGE;
        }
        return session::run_session(stdin.lock(), stdout.lock(), stderr.lock());
    }

    let mut stdin = stdin.lock();
    let mut stderr = stderr.lock();
    run(args, &mut stdin, &mut stderr)
}

/// Testable entry point. Returns one of the documented exit codes.
pub fn run<I, S>(args: I, stdin: &mut dyn Read, stderr: &mut dyn Write) -> i32
where
    I: IntoIterator<Item = S>,
    S: Into<String>,
{
    let args = match CliArgs::parse(args) {
        Ok(args) => args,
        Err(error) => {
            let _ = writeln!(stderr, "oncraft-scene-preview: {error}");
            let _ = writeln!(stderr, "{USAGE}");
            return EXIT_USAGE;
        }
    };

    let json = if args.scene == "-" {
        let mut json = String::new();
        if let Err(error) = stdin.read_to_string(&mut json) {
            let _ = writeln!(
                stderr,
                "oncraft-scene-preview: cannot read scene from stdin: {error}"
            );
            return EXIT_SCENE;
        }
        json
    } else {
        match std::fs::read_to_string(&args.scene) {
            Ok(json) => json,
            Err(error) => {
                let _ = writeln!(
                    stderr,
                    "oncraft-scene-preview: cannot read scene '{}': {error}",
                    args.scene
                );
                return EXIT_SCENE;
            }
        }
    };

    let scene = match SceneDocument::from_json(&json) {
        Ok(scene) => scene,
        Err(error) => {
            let _ = writeln!(stderr, "oncraft-scene-preview: scene error: {error}");
            return EXIT_SCENE;
        }
    };

    let plan = PreviewPlan::from_scene(&scene);
    for warning in &plan.warnings {
        let _ = writeln!(stderr, "oncraft-scene-preview: note: {warning}");
    }

    let rgba = match render_to_rgba(&plan, args.width, args.height, args.camera.as_ref()) {
        Ok(rgba) => rgba,
        Err(error) => {
            let _ = writeln!(stderr, "oncraft-scene-preview: render error: {error}");
            return EXIT_RENDER;
        }
    };

    let png = match encode_rgba_png(args.width, args.height, &rgba) {
        Ok(png) => png,
        Err(error) => {
            let _ = writeln!(stderr, "oncraft-scene-preview: {error}");
            return EXIT_RENDER;
        }
    };

    if let Err(error) = write_atomic(&args.out, &png) {
        let _ = writeln!(stderr, "oncraft-scene-preview: {error}");
        return EXIT_RENDER;
    }

    0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn usage_errors_return_two_without_touching_the_output() {
        let mut stdin = io::empty();
        let mut stderr = Vec::new();
        let code = run(
            [
                "--scene",
                "unused",
                "--out",
                "unused.png",
                "--width",
                "0",
                "--height",
                "10",
            ],
            &mut stdin,
            &mut stderr,
        );
        assert_eq!(EXIT_USAGE, code);
        let text = String::from_utf8(stderr).expect("utf8");
        assert!(text.contains("greater than zero"));
    }

    #[test]
    fn malformed_json_and_future_versions_return_three() {
        for (json, needle) in [
            ("{not json", "invalid scene JSON"),
            (
                r#"{"version":2,"id":"future","entities":[]}"#,
                "unsupported scene version",
            ),
            (
                r#"{"version":1,"id":"x","entities":[{"id":"a","parentId":"missing"}]}"#,
                "missing parent",
            ),
        ] {
            let mut stdin = io::Cursor::new(json.as_bytes().to_vec());
            let mut stderr = Vec::new();
            let code = run(
                [
                    "--scene",
                    "-",
                    "--out",
                    "unused.png",
                    "--width",
                    "8",
                    "--height",
                    "8",
                ],
                &mut stdin,
                &mut stderr,
            );
            assert_eq!(EXIT_SCENE, code, "{json}");
            let text = String::from_utf8(stderr).expect("utf8");
            assert!(text.contains(needle), "stderr was: {text}");
        }
    }
}
