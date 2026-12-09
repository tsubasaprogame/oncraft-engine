//! Persistent line-delimited preview session (protocol v1).
//!
//! One JSON object per stdin line in, one JSON response line out. Diagnostics
//! always go to stderr, so a client can treat stdout as protocol-only. The
//! process keeps a single wgpu device alive across requests; see
//! `docs/SCENE_PREVIEW.md` section 7 for the reusable/rebuilt split.

use std::io::{BufRead, ErrorKind, Write};
use std::path::PathBuf;

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::base64;
use crate::png_out::{encode_rgba_png, write_atomic};
use crate::render::{HeadlessPreview, LookAtCamera, PreviewCamera};
use crate::scene::{PreviewPlan, SceneDocument};
use crate::sha256::sha256_hex;
use crate::MAX_PREVIEW_DIMENSION;

/// Session protocol version understood by this binary.
pub const SESSION_PROTOCOL_VERSION: u32 = 1;

/// Largest PNG accepted for an inline (`inlinePng: true`) response. Larger
/// frames must use `outputPath` instead of inflating a stdout line.
pub const MAX_INLINE_PNG_BYTES: usize = 32 * 1024 * 1024;

/// Largest requested width/height for inline responses. This is stricter than
/// [`MAX_PREVIEW_DIMENSION`] because the PNG travels through the line protocol.
pub const MAX_INLINE_DIMENSION: u32 = 4_096;

/// Request JSON could not be parsed at all.
pub const CODE_INVALID_JSON: &str = "INVALID_JSON";
/// Request JSON parsed, but `version` is not [`SESSION_PROTOCOL_VERSION`].
pub const CODE_UNSUPPORTED_VERSION: &str = "UNSUPPORTED_VERSION";
/// Request structure is missing fields, mixes `scene`/`scenePath`, or has an
/// invalid camera/size/output path.
pub const CODE_INVALID_REQUEST: &str = "INVALID_REQUEST";
/// Scene JSON was unreadable, malformed or failed SceneDocument validation.
pub const CODE_SCENE_ERROR: &str = "SCENE_ERROR";
/// GPU render, readback or PNG encoding failed.
pub const CODE_RENDER_ERROR: &str = "RENDER_ERROR";
/// The PNG could not be written to `outputPath`.
pub const CODE_OUTPUT_ERROR: &str = "OUTPUT_ERROR";

const DEFAULT_WIDTH: u32 = 1280;
const DEFAULT_HEIGHT: u32 = 720;

/// One line of the session protocol: either a success or an error response.
#[derive(Debug, Clone, Serialize, PartialEq)]
#[serde(untagged)]
pub enum SessionResponse {
    Ok(SessionOk),
    Error(SessionErrorResponse),
}

impl SessionResponse {
    /// Success response for the file-based (`outputPath`) mode.
    pub fn ok(
        id: impl Into<String>,
        output_path: impl Into<String>,
        width: u32,
        height: u32,
        sha256: impl Into<String>,
    ) -> Self {
        Self::Ok(SessionOk {
            version: SESSION_PROTOCOL_VERSION,
            id: id.into(),
            ok: true,
            inline_png: false,
            output_path: Some(output_path.into()),
            png_base64: None,
            width,
            height,
            sha256: sha256.into(),
        })
    }

    /// Success response for the inline (`inlinePng`) mode. `sha256` covers the
    /// raw PNG bytes, not their base64 encoding.
    pub fn ok_inline(
        id: impl Into<String>,
        png_base64: impl Into<String>,
        width: u32,
        height: u32,
        sha256: impl Into<String>,
    ) -> Self {
        Self::Ok(SessionOk {
            version: SESSION_PROTOCOL_VERSION,
            id: id.into(),
            ok: true,
            inline_png: true,
            output_path: None,
            png_base64: Some(png_base64.into()),
            width,
            height,
            sha256: sha256.into(),
        })
    }

    pub fn error(
        id: impl Into<String>,
        code: impl Into<String>,
        message: impl Into<String>,
    ) -> Self {
        Self::Error(SessionErrorResponse {
            version: SESSION_PROTOCOL_VERSION,
            id: id.into(),
            ok: false,
            error: SessionErrorBody {
                code: code.into(),
                message: message.into(),
            },
        })
    }
}

#[derive(Debug, Clone, Serialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct SessionOk {
    pub version: u32,
    pub id: String,
    pub ok: bool,
    /// `true` only for inline responses. Omitted from file-mode responses so
    /// the original v1 schema stays byte-for-byte compatible.
    #[serde(default, skip_serializing_if = "is_false")]
    pub inline_png: bool,
    /// Present only in file mode.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub output_path: Option<String>,
    /// Present only in inline mode: standard padded RFC 4648 base64.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub png_base64: Option<String>,
    pub width: u32,
    pub height: u32,
    pub sha256: String,
}

fn is_false(value: &bool) -> bool {
    !*value
}

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct SessionErrorResponse {
    pub version: u32,
    pub id: String,
    pub ok: bool,
    pub error: SessionErrorBody,
}

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct SessionErrorBody {
    pub code: String,
    pub message: String,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct SessionRequest {
    #[serde(default)]
    id: String,
    #[serde(default)]
    scene: Option<Value>,
    #[serde(default)]
    scene_path: Option<String>,
    #[serde(default)]
    camera: Option<CameraRequest>,
    #[serde(default)]
    output_path: Option<String>,
    #[serde(default)]
    inline_png: bool,
    #[serde(default)]
    width: Option<u32>,
    #[serde(default)]
    height: Option<u32>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct CameraRequest {
    position: [f64; 3],
    target: [f64; 3],
    #[serde(default)]
    fov_y: Option<f32>,
}

#[derive(Debug)]
enum SceneSource {
    Inline(Value),
    Path(PathBuf),
}

/// Where a successfully encoded PNG goes: an atomic file write (original v1
/// contract) or the base64 payload of the response line.
#[derive(Debug)]
enum OutputTarget {
    File(PathBuf),
    Inline,
}

#[derive(Debug)]
struct ParsedRequest {
    id: String,
    scene: SceneSource,
    camera: LookAtCamera,
    output: OutputTarget,
    width: u32,
    height: u32,
}

#[derive(Debug)]
struct ProtocolError {
    id: String,
    code: &'static str,
    message: String,
}

impl ProtocolError {
    fn new(id: impl Into<String>, code: &'static str, message: impl Into<String>) -> Self {
        Self {
            id: id.into(),
            code,
            message: message.into(),
        }
    }
}

fn parse_request(line: &str) -> Result<ParsedRequest, ProtocolError> {
    let value: Value = serde_json::from_str(line).map_err(|error| {
        ProtocolError::new(
            String::new(),
            CODE_INVALID_JSON,
            format!("invalid session request JSON: {error}"),
        )
    })?;
    let id = value
        .get("id")
        .and_then(Value::as_str)
        .unwrap_or_default()
        .to_string();

    match value.get("version").and_then(Value::as_u64) {
        Some(version) if version == u64::from(SESSION_PROTOCOL_VERSION) => {}
        Some(version) => {
            return Err(ProtocolError::new(
                id,
                CODE_UNSUPPORTED_VERSION,
                format!(
                    "unsupported session protocol version {version}; this binary supports version {SESSION_PROTOCOL_VERSION}"
                ),
            ))
        }
        None => {
            return Err(ProtocolError::new(
                id,
                CODE_UNSUPPORTED_VERSION,
                format!(
                    "missing session protocol version; this binary supports version {SESSION_PROTOCOL_VERSION}"
                ),
            ))
        }
    }

    let request: SessionRequest = serde_json::from_value(value).map_err(|error| {
        ProtocolError::new(
            id.clone(),
            CODE_INVALID_REQUEST,
            format!("invalid session request: {error}"),
        )
    })?;
    if request.id.trim().is_empty() {
        return Err(ProtocolError::new(
            id,
            CODE_INVALID_REQUEST,
            "session request id must not be empty".to_string(),
        ));
    }

    let scene = match (request.scene, request.scene_path) {
        (Some(scene), None) => SceneSource::Inline(scene),
        (None, Some(path)) if !path.trim().is_empty() => SceneSource::Path(PathBuf::from(path)),
        (Some(_), Some(_)) => {
            return Err(ProtocolError::new(
                request.id.clone(),
                CODE_INVALID_REQUEST,
                "session request must set exactly one of scene or scenePath".to_string(),
            ))
        }
        (None, None) => {
            return Err(ProtocolError::new(
                request.id.clone(),
                CODE_INVALID_REQUEST,
                "session request is missing scene or scenePath".to_string(),
            ))
        }
        (None, Some(_)) => {
            return Err(ProtocolError::new(
                request.id.clone(),
                CODE_INVALID_REQUEST,
                "session request scenePath must not be empty".to_string(),
            ))
        }
    };

    let camera = request.camera.ok_or_else(|| {
        ProtocolError::new(
            request.id.clone(),
            CODE_INVALID_REQUEST,
            "session request is missing camera".to_string(),
        )
    })?;
    if !camera.position.iter().all(|value| value.is_finite())
        || !camera.target.iter().all(|value| value.is_finite())
    {
        return Err(ProtocolError::new(
            request.id.clone(),
            CODE_INVALID_REQUEST,
            "camera position/target must be finite".to_string(),
        ));
    }
    if camera
        .fov_y
        .is_some_and(|fov| !fov.is_finite() || !(0.1..180.0).contains(&fov))
    {
        return Err(ProtocolError::new(
            request.id.clone(),
            CODE_INVALID_REQUEST,
            "camera fovY must be in 0.1..180 degrees".to_string(),
        ));
    }

    let output = if request.inline_png {
        if request.output_path.is_some() {
            return Err(ProtocolError::new(
                request.id.clone(),
                CODE_INVALID_REQUEST,
                "session request with inlinePng must not set outputPath".to_string(),
            ));
        }
        OutputTarget::Inline
    } else {
        let output_path = request.output_path.ok_or_else(|| {
            ProtocolError::new(
                request.id.clone(),
                CODE_INVALID_REQUEST,
                "session request is missing outputPath (or set inlinePng for an inline PNG)"
                    .to_string(),
            )
        })?;
        if output_path.trim().is_empty() {
            return Err(ProtocolError::new(
                request.id.clone(),
                CODE_INVALID_REQUEST,
                "session request outputPath must not be empty".to_string(),
            ));
        }
        OutputTarget::File(PathBuf::from(output_path))
    };

    let width = request.width.unwrap_or(DEFAULT_WIDTH);
    let height = request.height.unwrap_or(DEFAULT_HEIGHT);
    if width == 0 || height == 0 {
        return Err(ProtocolError::new(
            request.id.clone(),
            CODE_INVALID_REQUEST,
            "width and height must be greater than zero".to_string(),
        ));
    }
    if width > MAX_PREVIEW_DIMENSION || height > MAX_PREVIEW_DIMENSION {
        return Err(ProtocolError::new(
            request.id.clone(),
            CODE_INVALID_REQUEST,
            format!(
                "requested {width}x{height} exceeds the {MAX_PREVIEW_DIMENSION} pixel preview limit"
            ),
        ));
    }
    if matches!(output, OutputTarget::Inline)
        && (width > MAX_INLINE_DIMENSION || height > MAX_INLINE_DIMENSION)
    {
        return Err(ProtocolError::new(
            request.id.clone(),
            CODE_INVALID_REQUEST,
            format!(
                "requested {width}x{height} exceeds the {MAX_INLINE_DIMENSION} pixel inline preview limit"
            ),
        ));
    }

    Ok(ParsedRequest {
        id: request.id,
        scene,
        camera: LookAtCamera {
            position: camera.position,
            target: camera.target,
            fov_y: camera.fov_y,
        },
        output,
        width,
        height,
    })
}

/// Rendering seam for the session loop. Production uses
/// [`GpuSessionBackend`]; tests inject a CPU fake so request/response handling
/// can be verified without a GPU.
pub trait SessionBackend {
    fn render(
        &mut self,
        plan: &PreviewPlan,
        width: u32,
        height: u32,
        camera: &LookAtCamera,
    ) -> Result<Vec<u8>, String>;
}

/// Lazily owns the single [`HeadlessPreview`] reused by all requests.
#[derive(Default)]
pub struct GpuSessionBackend {
    preview: Option<HeadlessPreview>,
}

impl SessionBackend for GpuSessionBackend {
    fn render(
        &mut self,
        plan: &PreviewPlan,
        width: u32,
        height: u32,
        camera: &LookAtCamera,
    ) -> Result<Vec<u8>, String> {
        if self.preview.is_none() {
            self.preview = Some(HeadlessPreview::new(width, height)?);
        }
        let preview = self
            .preview
            .as_mut()
            .expect("preview was initialized above");
        preview.render(plan, width, height, &PreviewCamera::LookAt(camera))
    }
}

struct SessionEngine<B> {
    backend: B,
    cached_scene: Option<(String, PreviewPlan)>,
    inline_png_limit: usize,
}

impl<B: SessionBackend> SessionEngine<B> {
    fn new(backend: B) -> Self {
        Self {
            backend,
            cached_scene: None,
            inline_png_limit: MAX_INLINE_PNG_BYTES,
        }
    }

    /// Test-only handle for exercising the encoded-size limit without
    /// allocating a 32 MiB PNG.
    #[cfg(test)]
    fn with_inline_png_limit(backend: B, inline_png_limit: usize) -> Self {
        Self {
            backend,
            cached_scene: None,
            inline_png_limit,
        }
    }

    fn handle_line(&mut self, line: &str, stderr: &mut dyn Write) -> SessionResponse {
        match parse_request(line) {
            Ok(request) => self.handle_request(request, stderr),
            Err(error) => SessionResponse::error(error.id, error.code, error.message),
        }
    }

    fn handle_request(
        &mut self,
        request: ParsedRequest,
        stderr: &mut dyn Write,
    ) -> SessionResponse {
        let id = request.id;
        let json = match &request.scene {
            SceneSource::Inline(scene) => match serde_json::to_string(scene) {
                Ok(json) => json,
                Err(error) => {
                    return SessionResponse::error(
                        id,
                        CODE_SCENE_ERROR,
                        format!("inline scene could not be serialized: {error}"),
                    )
                }
            },
            SceneSource::Path(path) => match std::fs::read_to_string(path) {
                Ok(json) => json,
                Err(error) => {
                    return SessionResponse::error(
                        id,
                        CODE_SCENE_ERROR,
                        format!("cannot read scene '{}': {error}", path.display()),
                    )
                }
            },
        };

        let plan = if let Some((cached_json, cached_plan)) = &self.cached_scene {
            if cached_json == &json {
                // Camera-only update: reuse the parsed scene and preview plan.
                cached_plan.clone()
            } else {
                match self.rebuild_plan(&json, stderr) {
                    Ok(plan) => plan,
                    Err(message) => return SessionResponse::error(id, CODE_SCENE_ERROR, message),
                }
            }
        } else {
            match self.rebuild_plan(&json, stderr) {
                Ok(plan) => plan,
                Err(message) => return SessionResponse::error(id, CODE_SCENE_ERROR, message),
            }
        };

        let rgba = match self
            .backend
            .render(&plan, request.width, request.height, &request.camera)
        {
            Ok(rgba) => rgba,
            Err(error) => return SessionResponse::error(id, CODE_RENDER_ERROR, error),
        };
        let png = match encode_rgba_png(request.width, request.height, &rgba) {
            Ok(png) => png,
            Err(error) => return SessionResponse::error(id, CODE_RENDER_ERROR, error),
        };
        let sha256 = sha256_hex(&png);
        match request.output {
            OutputTarget::File(output_path) => {
                if let Err(error) = write_atomic(&output_path, &png) {
                    return SessionResponse::error(id, CODE_OUTPUT_ERROR, error);
                }
                SessionResponse::ok(
                    id,
                    output_path.to_string_lossy(),
                    request.width,
                    request.height,
                    sha256,
                )
            }
            OutputTarget::Inline => {
                self.inline_response(id, request.width, request.height, png, sha256)
            }
        }
    }

    fn inline_response(
        &self,
        id: String,
        width: u32,
        height: u32,
        png: Vec<u8>,
        sha256: String,
    ) -> SessionResponse {
        if png.len() > self.inline_png_limit {
            return SessionResponse::error(
                id,
                CODE_RENDER_ERROR,
                format!(
                    "inline PNG is {} bytes, exceeding the {} byte inline limit; retry with a smaller size or use outputPath",
                    png.len(),
                    self.inline_png_limit
                ),
            );
        }
        let png_base64 = base64::encode(&png);
        SessionResponse::ok_inline(id, png_base64, width, height, sha256)
    }

    fn rebuild_plan(&mut self, json: &str, stderr: &mut dyn Write) -> Result<PreviewPlan, String> {
        let scene = SceneDocument::from_json(json).map_err(|error| error.to_string())?;
        let plan = PreviewPlan::from_scene(&scene);
        for warning in &plan.warnings {
            let _ = writeln!(stderr, "oncraft-scene-preview: note: {warning}");
        }
        self.cached_scene = Some((json.to_string(), plan.clone()));
        Ok(plan)
    }
}

/// Run the persistent session against the real GPU backend.
pub fn run_session<R: BufRead, W: Write, E: Write>(stdin: R, stdout: W, stderr: E) -> i32 {
    run_session_with(stdin, stdout, stderr, GpuSessionBackend::default())
}

/// Testable session loop. Returns the documented process exit code: `0` on
/// EOF, broken pipe or a clean shutdown; `4` only for an stdin I/O failure.
pub fn run_session_with<B, R, W, E>(mut stdin: R, mut stdout: W, mut stderr: E, backend: B) -> i32
where
    B: SessionBackend,
    R: BufRead,
    W: Write,
    E: Write,
{
    let mut engine = SessionEngine::new(backend);
    let mut line = String::new();
    loop {
        line.clear();
        match stdin.read_line(&mut line) {
            Ok(0) => return 0,
            Ok(_) => {}
            Err(error) => {
                let _ = writeln!(
                    stderr,
                    "oncraft-scene-preview: cannot read session stdin: {error}"
                );
                return crate::EXIT_RENDER;
            }
        }

        let response = engine.handle_line(line.trim_end_matches(['\r', '\n']), &mut stderr);
        match serde_json::to_string(&response) {
            Ok(json) => {
                if let Err(error) = writeln!(stdout, "{json}").and_then(|()| stdout.flush()) {
                    if is_closed_pipe(&error) {
                        return 0;
                    }
                    let _ = writeln!(
                        stderr,
                        "oncraft-scene-preview: cannot write session response: {error}"
                    );
                    return crate::EXIT_RENDER;
                }
            }
            Err(error) => {
                let _ = writeln!(
                    stderr,
                    "oncraft-scene-preview: cannot serialize session response: {error}"
                );
                return crate::EXIT_RENDER;
            }
        }
    }
}

fn is_closed_pipe(error: &std::io::Error) -> bool {
    matches!(
        error.kind(),
        ErrorKind::BrokenPipe | ErrorKind::ConnectionReset | ErrorKind::UnexpectedEof
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    const TINY_SCENE: &str = r#"{
        "version": 1,
        "id": "tiny",
        "entities": [
            {"id": "world", "components": {"lighting": {"enabled": true}, "sky": {"enabled": true}}},
            {"id": "world/prop", "parentId": "world", "transform": {"position": {"x": 0.0, "y": 2.0, "z": 0.0}}}
        ]
    }"#;

    fn request_line(id: &str, fov_y: Option<f32>) -> String {
        let output = std::env::temp_dir()
            .join("oncraft-scene-preview-session-tests")
            .join(format!("session-{id}.png"));
        let mut request = serde_json::json!({
            "version": 1,
            "id": id,
            "scene": serde_json::from_str::<Value>(TINY_SCENE).expect("scene"),
            "camera": {
                "position": [0.0, 10.0, 30.0],
                "target": [0.0, 2.0, 0.0]
            },
            "outputPath": output.to_string_lossy(),
            "width": 16,
            "height": 12
        });
        if let Some(fov) = fov_y {
            request["camera"]["fovY"] = serde_json::json!(fov);
        }
        serde_json::to_string(&request).expect("request JSON")
    }

    fn inline_request_line(id: &str, width: u32, height: u32) -> String {
        serde_json::to_string(&serde_json::json!({
            "version": 1,
            "id": id,
            "scene": serde_json::from_str::<Value>(TINY_SCENE).expect("scene"),
            "camera": {"position": [0.0, 10.0, 30.0], "target": [0.0, 2.0, 0.0]},
            "inlinePng": true,
            "width": width,
            "height": height
        }))
        .expect("request JSON")
    }

    fn file_target_of(line: &str) -> PathBuf {
        match parse_request(line).expect("valid file request").output {
            OutputTarget::File(path) => path,
            OutputTarget::Inline => panic!("expected a file target"),
        }
    }

    fn decode_png(bytes: &[u8]) -> (u32, u32, Vec<u8>) {
        let decoder = png::Decoder::new(std::io::Cursor::new(bytes));
        let mut reader = decoder.read_info().expect("PNG header");
        let mut buffer = vec![0; reader.output_buffer_size()];
        let info = reader.next_frame(&mut buffer).expect("PNG frame");
        buffer.truncate(info.buffer_size());
        (info.width, info.height, buffer)
    }

    #[derive(Default)]
    struct FakeBackend {
        calls: usize,
        fail_on_call: Option<usize>,
    }

    impl SessionBackend for FakeBackend {
        fn render(
            &mut self,
            _plan: &PreviewPlan,
            width: u32,
            height: u32,
            _camera: &LookAtCamera,
        ) -> Result<Vec<u8>, String> {
            self.calls += 1;
            if self.fail_on_call == Some(self.calls) {
                return Err("synthetic GPU failure".to_string());
            }
            Ok(vec![7u8; (width * height * 4) as usize])
        }
    }

    fn run_lines(input: &str, backend: FakeBackend) -> (i32, Vec<Value>, String) {
        let mut stdout = Vec::new();
        let mut stderr = Vec::new();
        let code = run_session_with(
            Cursor::new(input.as_bytes().to_vec()),
            &mut stdout,
            &mut stderr,
            backend,
        );
        let lines = String::from_utf8(stdout)
            .expect("utf8 stdout")
            .lines()
            .map(|line| serde_json::from_str::<Value>(line).expect("response JSON"))
            .collect();
        (code, lines, String::from_utf8(stderr).expect("utf8 stderr"))
    }

    #[test]
    fn parses_the_documented_v1_request() {
        let parsed = parse_request(&request_line("a", Some(60.0))).expect("valid request");
        assert_eq!("a", parsed.id);
        assert_eq!(16, parsed.width);
        assert_eq!(12, parsed.height);
        assert_eq!([0.0, 10.0, 30.0], parsed.camera.position);
        assert_eq!([0.0, 2.0, 0.0], parsed.camera.target);
        assert_eq!(Some(60.0), parsed.camera.fov_y);
        assert!(matches!(parsed.scene, SceneSource::Inline(_)));
    }

    #[test]
    fn parses_scene_path_and_default_size() {
        let line = serde_json::json!({
            "version": 1,
            "id": "path",
            "scenePath": "scene.json",
            "camera": {"position": [1.0, 2.0, 3.0], "target": [0.0, 0.0, 0.0]},
            "outputPath": "out.png"
        })
        .to_string();
        let parsed = parse_request(&line).expect("valid request");
        assert!(matches!(parsed.scene, SceneSource::Path(_)));
        assert_eq!(DEFAULT_WIDTH, parsed.width);
        assert_eq!(DEFAULT_HEIGHT, parsed.height);
        assert_eq!(None, parsed.camera.fov_y);
    }

    #[test]
    fn malformed_json_reports_invalid_json() {
        let error = parse_request("{ not json").expect_err("must fail");
        assert_eq!(CODE_INVALID_JSON, error.code);
        assert!(error.message.contains("invalid session request JSON"));
    }

    #[test]
    fn unsupported_version_keeps_the_correlation_id() {
        let line = serde_json::json!({
            "version": 2,
            "id": "future-id",
            "scene": {"version": 1, "id": "x", "entities": []},
            "camera": {"position": [1.0, 2.0, 3.0], "target": [0.0, 0.0, 0.0]},
            "outputPath": "out.png"
        })
        .to_string();
        let error = parse_request(&line).expect_err("must fail");
        assert_eq!(CODE_UNSUPPORTED_VERSION, error.code);
        assert_eq!("future-id", error.id);
        assert!(error.message.contains("version 2"));
    }

    #[test]
    fn missing_or_conflicting_scene_fields_are_invalid_requests() {
        let both = serde_json::json!({
            "version": 1,
            "id": "both",
            "scene": {"version": 1, "id": "x", "entities": []},
            "scenePath": "scene.json",
            "camera": {"position": [1.0, 2.0, 3.0], "target": [0.0, 0.0, 0.0]},
            "outputPath": "out.png"
        })
        .to_string();
        assert_eq!(
            CODE_INVALID_REQUEST,
            parse_request(&both).expect_err("both sources").code
        );

        let neither = serde_json::json!({
            "version": 1,
            "id": "neither",
            "camera": {"position": [1.0, 2.0, 3.0], "target": [0.0, 0.0, 0.0]},
            "outputPath": "out.png"
        })
        .to_string();
        assert_eq!(
            CODE_INVALID_REQUEST,
            parse_request(&neither).expect_err("no source").code
        );

        let no_camera = serde_json::json!({
            "version": 1,
            "id": "no-camera",
            "scene": {"version": 1, "id": "x", "entities": []},
            "outputPath": "out.png"
        })
        .to_string();
        assert_eq!(
            CODE_INVALID_REQUEST,
            parse_request(&no_camera).expect_err("no camera").code
        );
    }

    #[test]
    fn response_serialization_matches_the_v1_schema() {
        let ok = serde_json::to_value(SessionResponse::ok("id-1", "out.png", 16, 12, "abc"))
            .expect("serialize");
        assert_eq!(1, ok["version"]);
        assert_eq!("id-1", ok["id"]);
        assert_eq!(true, ok["ok"]);
        assert_eq!("out.png", ok["outputPath"]);
        assert_eq!(16, ok["width"]);
        assert_eq!(12, ok["height"]);
        assert_eq!("abc", ok["sha256"]);
        assert!(ok.get("inlinePng").is_none(), "file mode keeps v1 shape");
        assert!(ok.get("pngBase64").is_none(), "file mode keeps v1 shape");

        let inline = serde_json::to_value(SessionResponse::ok_inline("id-3", "Zm9v", 8, 6, "def"))
            .expect("serialize");
        assert_eq!(1, inline["version"]);
        assert_eq!("id-3", inline["id"]);
        assert_eq!(true, inline["ok"]);
        assert_eq!(true, inline["inlinePng"]);
        assert_eq!("Zm9v", inline["pngBase64"]);
        assert_eq!(8, inline["width"]);
        assert_eq!(6, inline["height"]);
        assert_eq!("def", inline["sha256"]);
        assert!(
            inline.get("outputPath").is_none(),
            "inline mode has no output file"
        );

        let error = serde_json::to_value(SessionResponse::error(
            "id-2",
            CODE_SCENE_ERROR,
            "bad scene",
        ))
        .expect("serialize");
        assert_eq!(1, error["version"]);
        assert_eq!("id-2", error["id"]);
        assert_eq!(false, error["ok"]);
        assert_eq!(CODE_SCENE_ERROR, error["error"]["code"]);
        assert_eq!("bad scene", error["error"]["message"]);
    }

    #[test]
    fn loop_answers_every_line_in_order_and_survives_malformed_input() {
        let input = format!(
            "{}\n{{ broken\n{}\n",
            request_line("first", None),
            request_line("second", None)
        );
        let (code, lines, _) = run_lines(&input, FakeBackend::default());
        assert_eq!(0, code);
        assert_eq!(3, lines.len());
        assert_eq!("first", lines[0]["id"]);
        assert_eq!(true, lines[0]["ok"]);
        assert_eq!("", lines[1]["id"]);
        assert_eq!(CODE_INVALID_JSON, lines[1]["error"]["code"]);
        assert_eq!("second", lines[2]["id"]);
        assert_eq!(true, lines[2]["ok"]);
    }

    #[test]
    fn render_failure_returns_an_error_response_and_keeps_the_session_alive() {
        let input = format!(
            "{}\n{}\n",
            request_line("broken-render", None),
            request_line("after", None)
        );
        let backend = FakeBackend {
            calls: 0,
            fail_on_call: Some(1),
        };
        let (code, lines, _) = run_lines(&input, backend);
        assert_eq!(0, code);
        assert_eq!(2, lines.len());
        assert_eq!("broken-render", lines[0]["id"]);
        assert_eq!(false, lines[0]["ok"]);
        assert_eq!(CODE_RENDER_ERROR, lines[0]["error"]["code"]);
        assert!(lines[0]["error"]["message"]
            .as_str()
            .expect("message")
            .contains("synthetic GPU failure"));
        assert_eq!("after", lines[1]["id"]);
        assert_eq!(true, lines[1]["ok"]);
    }

    #[test]
    fn bad_scene_returns_scene_error_without_touching_the_backend() {
        let line = serde_json::json!({
            "version": 1,
            "id": "bad-scene",
            "scene": {"version": 1, "id": "x", "entities": [{"id": "a", "parentId": "missing"}]},
            "camera": {"position": [1.0, 2.0, 3.0], "target": [0.0, 0.0, 0.0]},
            "outputPath": "target/never.png",
            "width": 8,
            "height": 8
        })
        .to_string();
        let (code, lines, _) = run_lines(&format!("{line}\n"), FakeBackend::default());
        assert_eq!(0, code);
        assert_eq!(CODE_SCENE_ERROR, lines[0]["error"]["code"]);
        assert!(lines[0]["error"]["message"]
            .as_str()
            .expect("message")
            .contains("missing parent"));
    }

    #[test]
    fn parses_inline_requests_and_rejects_conflicting_output_paths() {
        let parsed =
            parse_request(&inline_request_line("inline", 32, 24)).expect("valid inline request");
        assert!(matches!(parsed.output, OutputTarget::Inline));
        assert_eq!(32, parsed.width);
        assert_eq!(24, parsed.height);

        let conflicting = serde_json::json!({
            "version": 1,
            "id": "conflict",
            "scene": serde_json::from_str::<Value>(TINY_SCENE).expect("scene"),
            "camera": {"position": [0.0, 10.0, 30.0], "target": [0.0, 2.0, 0.0]},
            "inlinePng": true,
            "outputPath": "out.png",
            "width": 16,
            "height": 12
        })
        .to_string();
        let error = parse_request(&conflicting).expect_err("must reject outputPath");
        assert_eq!(CODE_INVALID_REQUEST, error.code);
        assert!(error.message.contains("must not set outputPath"));
    }

    #[test]
    fn inline_png_dimension_limit_is_checked_only_for_inline_requests() {
        let error = parse_request(&inline_request_line(
            "too-wide",
            MAX_INLINE_DIMENSION + 1,
            16,
        ))
        .expect_err("must reject an oversized inline frame");
        assert_eq!(CODE_INVALID_REQUEST, error.code);
        assert!(error.message.contains("inline preview limit"));

        // File mode keeps the larger 16384 px preview limit.
        let file_mode = serde_json::json!({
            "version": 1,
            "id": "file-wide",
            "scene": serde_json::from_str::<Value>(TINY_SCENE).expect("scene"),
            "camera": {"position": [0.0, 10.0, 30.0], "target": [0.0, 2.0, 0.0]},
            "outputPath": "wide.png",
            "width": MAX_INLINE_DIMENSION + 1,
            "height": 16
        })
        .to_string();
        let parsed = parse_request(&file_mode).expect("file mode keeps the larger limit");
        assert!(matches!(parsed.output, OutputTarget::File(_)));
    }

    #[test]
    fn inline_response_carries_a_verifiable_png_payload() {
        let input = format!("{}\n", inline_request_line("inline-1", 16, 12));
        let (code, lines, _) = run_lines(&input, FakeBackend::default());
        assert_eq!(0, code);
        assert_eq!(1, lines.len());
        let response = &lines[0];
        assert_eq!(true, response["ok"]);
        assert_eq!(true, response["inlinePng"]);
        assert_eq!("inline-1", response["id"]);
        assert!(response.get("outputPath").is_none());
        assert_eq!(16, response["width"]);
        assert_eq!(12, response["height"]);

        let encoded = response["pngBase64"].as_str().expect("pngBase64");
        let png = base64::decode(encoded).expect("valid base64");
        assert_eq!(
            sha256_hex(&png),
            response["sha256"].as_str().expect("sha256")
        );
        let (width, height, pixels) = decode_png(&png);
        assert_eq!((16, 12), (width, height));
        assert_eq!(vec![7u8; 16 * 12 * 4], pixels);
    }

    #[test]
    fn file_mode_response_and_output_file_are_unchanged() {
        let line = request_line("file-mode", None);
        let output = file_target_of(&line);
        let _ = std::fs::remove_file(&output);
        assert!(!output.exists());

        let (code, lines, _) = run_lines(&format!("{line}\n"), FakeBackend::default());
        assert_eq!(0, code);
        assert!(output.exists(), "file mode must still write the PNG");
        let response = &lines[0];
        assert_eq!(true, response["ok"]);
        assert_eq!(
            output.to_string_lossy().as_ref(),
            response["outputPath"].as_str().expect("outputPath")
        );
        assert!(response.get("inlinePng").is_none());
        assert!(response.get("pngBase64").is_none());

        let bytes = std::fs::read(&output).expect("read PNG");
        assert_eq!(
            sha256_hex(&bytes),
            response["sha256"].as_str().expect("sha256")
        );
        let _ = std::fs::remove_file(&output);
    }

    #[test]
    fn oversized_inline_png_fails_without_breaking_following_requests() {
        let mut stderr = Vec::new();
        let mut engine = SessionEngine::with_inline_png_limit(FakeBackend::default(), 8);

        let oversized = engine.handle_line(&inline_request_line("too-big", 16, 12), &mut stderr);
        let value = serde_json::to_value(&oversized).expect("serialize");
        assert_eq!(false, value["ok"]);
        assert_eq!(CODE_RENDER_ERROR, value["error"]["code"]);
        assert!(value["error"]["message"]
            .as_str()
            .expect("message")
            .contains("inline limit"));

        // Error isolation: the engine and its cached scene stay usable.
        let file_line = request_line("after-inline-limit", None);
        let output = file_target_of(&file_line);
        let response = engine.handle_line(&file_line, &mut stderr);
        assert!(matches!(response, SessionResponse::Ok(_)), "{response:?}");
        assert!(output.exists());
        let _ = std::fs::remove_file(&output);
    }

    #[test]
    fn blank_lines_are_reported_as_malformed_json() {
        let (code, lines, _) = run_lines("\n", FakeBackend::default());
        assert_eq!(0, code);
        assert_eq!(1, lines.len());
        assert_eq!(CODE_INVALID_JSON, lines[0]["error"]["code"]);
    }

    #[test]
    fn a_broken_stdout_pipe_exits_cleanly() {
        struct ClosedPipe;

        impl Write for ClosedPipe {
            fn write(&mut self, _bytes: &[u8]) -> std::io::Result<usize> {
                Err(std::io::Error::new(ErrorKind::BrokenPipe, "closed"))
            }

            fn flush(&mut self) -> std::io::Result<()> {
                Ok(())
            }
        }

        let mut stderr = Vec::new();
        let code = run_session_with(
            Cursor::new(request_line("pipe", None).into_bytes()),
            ClosedPipe,
            &mut stderr,
            FakeBackend::default(),
        );
        assert_eq!(0, code);
        let text = String::from_utf8(stderr).expect("utf8 stderr");
        assert!(
            !text.contains("cannot write session response"),
            "a closed pipe is not a write error: {text}"
        );
    }
}
