//! Persistent line-delimited preview session (protocol v1 + additive v2).
//!
//! Every request is one JSON object per stdin line. A v1 request produces one
//! JSON response line (PNG output path or base64 PNG). A v2 render request
//! produces a JSON frame header line followed immediately by exactly
//! `byteLength` raw top-down RGBA8 bytes, or an error JSON line when the frame
//! was cancelled/rejected. Diagnostics always go to stderr, so a client can
//! treat stdout as protocol-only. The process keeps a single wgpu device alive
//! across requests; see `docs/SCENE_PREVIEW.md` section 7.

use std::io::{BufRead, ErrorKind, Write};
use std::path::PathBuf;
use std::time::{Duration, Instant};

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::base64;
use crate::png_out::{encode_rgba_png, write_atomic};
use crate::render::{HeadlessPreview, LookAtCamera, PreviewCamera};
use crate::scene::{PreviewPlan, SceneDocument};
use crate::sha256::sha256_hex;
use crate::MAX_PREVIEW_DIMENSION;

/// Original PNG/base64 session protocol version.
pub const SESSION_PROTOCOL_VERSION_V1: u32 = 1;
/// Additive raw-RGBA / revisioned session protocol version.
pub const SESSION_PROTOCOL_VERSION_V2: u32 = 2;
/// Highest session protocol version understood by this binary.
pub const SESSION_PROTOCOL_VERSION: u32 = SESSION_PROTOCOL_VERSION_V2;

/// Largest PNG accepted for an inline (`inlinePng: true`) response. Larger
/// frames must use `outputPath` instead of inflating a stdout line.
pub const MAX_INLINE_PNG_BYTES: usize = 32 * 1024 * 1024;

/// Largest requested width/height for inline responses. This is stricter than
/// [`MAX_PREVIEW_DIMENSION`] because the PNG travels through the line protocol.
pub const MAX_INLINE_DIMENSION: u32 = 4_096;

/// Largest width/height accepted by a v2 raw-RGBA render request.
pub const MAX_SESSION_DIMENSION: u32 = 4_096;

/// Largest raw RGBA8 payload accepted for a v2 frame (4096x4096x4).
pub const MAX_RAW_FRAME_BYTES: usize = 64 * 1024 * 1024;

/// Upper bound on rendered v2 frames per second. Requests arriving faster are
/// delayed by the session loop instead of being dropped.
pub const MAX_SESSION_FPS: u32 = 60;

/// Wire format tag of a v2 raw-RGBA frame response header.
pub const RAW_RGBA8_FORMAT: &str = "rawRgba8";

/// Request JSON could not be parsed at all.
pub const CODE_INVALID_JSON: &str = "INVALID_JSON";
/// Request JSON parsed, but `version` is not `1` or `2`.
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
/// A v2 render request was cancelled by revision or superseded as stale.
pub const CODE_CANCELLED: &str = "CANCELLED";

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
            version: SESSION_PROTOCOL_VERSION_V1,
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
            version: SESSION_PROTOCOL_VERSION_V1,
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
        Self::error_with_version(SESSION_PROTOCOL_VERSION_V1, id, code, message)
    }

    /// Error response carrying the protocol version of the failed request.
    pub fn error_with_version(
        version: u32,
        id: impl Into<String>,
        code: impl Into<String>,
        message: impl Into<String>,
    ) -> Self {
        Self::Error(SessionErrorResponse {
            version,
            id: id.into(),
            ok: false,
            error: SessionErrorBody {
                code: code.into(),
                message: message.into(),
            },
        })
    }
}

/// Header of a protocol v2 raw-RGBA8 frame response. It is written as one JSON
/// stdout line and followed immediately by [`Self::byte_length`] raw bytes.
#[derive(Debug, Clone, Serialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct SessionV2Ok {
    pub version: u32,
    pub id: String,
    pub ok: bool,
    /// Always [`RAW_RGBA8_FORMAT`].
    pub format: &'static str,
    pub scene_revision: u64,
    pub request_revision: u64,
    /// `true` when the request was a camera-only delta that reused the cached
    /// scene plan without sending/revalidating `scene`/`scenePath`.
    pub camera_only: bool,
    pub width: u32,
    pub height: u32,
    pub byte_length: usize,
    /// Lowercase SHA-256 of the raw RGBA8 payload bytes.
    pub sha256: String,
}

/// Response to a v2 `cancel` request. Cancel messages are fire-and-forget for
/// the editor, but the session still answers with this JSON line so the stream
/// stays request/response paired.
#[derive(Debug, Clone, Serialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct SessionCancelAck {
    pub version: u32,
    #[serde(rename = "type")]
    pub kind: &'static str,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub id: Option<String>,
    pub revision: u64,
    pub ok: bool,
}

/// One complete unit written to session stdout.
#[derive(Debug)]
pub enum SessionOutput {
    /// A single JSON line (v1 success/error, or v2 error).
    Response(SessionResponse),
    /// v2 success: JSON header line followed by raw RGBA8 payload bytes.
    V2Frame {
        header: SessionV2Ok,
        payload: Vec<u8>,
    },
    /// v2 cancel acknowledgement JSON line.
    CancelAck(SessionCancelAck),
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
struct SessionRequestV2 {
    #[serde(default)]
    id: String,
    #[serde(default, rename = "type")]
    kind: Option<String>,
    #[serde(default)]
    scene_revision: Option<u64>,
    #[serde(default)]
    revision: Option<u64>,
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

/// Parsed v2 render request. `scene == None` is the camera-only delta: the
/// server reuses the cached plan for `scene_revision`.
#[derive(Debug)]
struct ParsedV2Render {
    id: String,
    scene_revision: u64,
    revision: u64,
    scene: Option<SceneSource>,
    camera: LookAtCamera,
    width: u32,
    height: u32,
}

#[derive(Debug)]
struct ParsedV2Cancel {
    id: Option<String>,
    revision: u64,
}

#[derive(Debug)]
enum ParsedMessage {
    V1(ParsedRequest),
    V2Render(ParsedV2Render),
    V2Cancel(ParsedV2Cancel),
}

#[derive(Debug)]
struct ProtocolError {
    version: u32,
    id: String,
    code: &'static str,
    message: String,
}

impl ProtocolError {
    fn new(id: impl Into<String>, code: &'static str, message: impl Into<String>) -> Self {
        Self::for_version(SESSION_PROTOCOL_VERSION_V1, id, code, message)
    }

    fn for_version(
        version: u32,
        id: impl Into<String>,
        code: &'static str,
        message: impl Into<String>,
    ) -> Self {
        Self {
            version,
            id: id.into(),
            code,
            message: message.into(),
        }
    }
}

fn parse_message(line: &str) -> Result<ParsedMessage, ProtocolError> {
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
        Some(1) => parse_v1_request(value, id).map(ParsedMessage::V1),
        Some(2) => parse_v2_request(value, id),
        Some(version) => Err(ProtocolError::new(
            id,
            CODE_UNSUPPORTED_VERSION,
            format!(
                "unsupported session protocol version {version}; this binary supports versions 1 and 2"
            ),
        )),
        None => Err(ProtocolError::new(
            id,
            CODE_UNSUPPORTED_VERSION,
            "missing session protocol version; this binary supports versions 1 and 2".to_string(),
        )),
    }
}

fn parse_scene_source(
    scene: Option<Value>,
    scene_path: Option<String>,
    id: &str,
    version: u32,
    required: bool,
) -> Result<Option<SceneSource>, ProtocolError> {
    match (scene, scene_path) {
        (Some(scene), None) => Ok(Some(SceneSource::Inline(scene))),
        (None, Some(path)) if !path.trim().is_empty() => {
            Ok(Some(SceneSource::Path(PathBuf::from(path))))
        }
        (Some(_), Some(_)) => Err(ProtocolError::for_version(
            version,
            id.to_string(),
            CODE_INVALID_REQUEST,
            "session request must set exactly one of scene or scenePath".to_string(),
        )),
        (None, Some(_)) => Err(ProtocolError::for_version(
            version,
            id.to_string(),
            CODE_INVALID_REQUEST,
            "session request scenePath must not be empty".to_string(),
        )),
        (None, None) if required => Err(ProtocolError::for_version(
            version,
            id.to_string(),
            CODE_INVALID_REQUEST,
            "session request is missing scene or scenePath".to_string(),
        )),
        (None, None) => Ok(None),
    }
}

fn parse_camera(
    camera: Option<CameraRequest>,
    id: &str,
    version: u32,
) -> Result<LookAtCamera, ProtocolError> {
    let camera = camera.ok_or_else(|| {
        ProtocolError::for_version(
            version,
            id.to_string(),
            CODE_INVALID_REQUEST,
            "session request is missing camera".to_string(),
        )
    })?;
    if !camera.position.iter().all(|value| value.is_finite())
        || !camera.target.iter().all(|value| value.is_finite())
    {
        return Err(ProtocolError::for_version(
            version,
            id.to_string(),
            CODE_INVALID_REQUEST,
            "camera position/target must be finite".to_string(),
        ));
    }
    if camera
        .fov_y
        .is_some_and(|fov| !fov.is_finite() || !(0.1..180.0).contains(&fov))
    {
        return Err(ProtocolError::for_version(
            version,
            id.to_string(),
            CODE_INVALID_REQUEST,
            "camera fovY must be in 0.1..180 degrees".to_string(),
        ));
    }
    Ok(LookAtCamera {
        position: camera.position,
        target: camera.target,
        fov_y: camera.fov_y,
    })
}

fn parse_v1_request(value: Value, id: String) -> Result<ParsedRequest, ProtocolError> {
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

    let scene = parse_scene_source(
        request.scene,
        request.scene_path,
        &request.id,
        SESSION_PROTOCOL_VERSION_V1,
        true,
    )?
    .expect("v1 scene source is required");
    let camera = parse_camera(request.camera, &request.id, SESSION_PROTOCOL_VERSION_V1)?;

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
        camera,
        output,
        width,
        height,
    })
}

fn parse_v2_request(value: Value, id: String) -> Result<ParsedMessage, ProtocolError> {
    let request: SessionRequestV2 = serde_json::from_value(value).map_err(|error| {
        ProtocolError::for_version(
            SESSION_PROTOCOL_VERSION_V2,
            id.clone(),
            CODE_INVALID_REQUEST,
            format!("invalid session v2 request: {error}"),
        )
    })?;
    let kind = request.kind.as_deref().unwrap_or("render");
    match kind {
        "cancel" => {
            let revision = request.revision.or(request.scene_revision).ok_or_else(|| {
                ProtocolError::for_version(
                    SESSION_PROTOCOL_VERSION_V2,
                    id,
                    CODE_INVALID_REQUEST,
                    "session v2 cancel request is missing revision".to_string(),
                )
            })?;
            let cancel_id = if request.id.trim().is_empty() {
                None
            } else {
                Some(request.id)
            };
            Ok(ParsedMessage::V2Cancel(ParsedV2Cancel {
                id: cancel_id,
                revision,
            }))
        }
        "render" => {
            if request.id.trim().is_empty() {
                return Err(ProtocolError::for_version(
                    SESSION_PROTOCOL_VERSION_V2,
                    id,
                    CODE_INVALID_REQUEST,
                    "session request id must not be empty".to_string(),
                ));
            }
            let scene_revision = request.scene_revision.ok_or_else(|| {
                ProtocolError::for_version(
                    SESSION_PROTOCOL_VERSION_V2,
                    request.id.clone(),
                    CODE_INVALID_REQUEST,
                    "session v2 render request is missing sceneRevision".to_string(),
                )
            })?;
            let revision = request.revision.unwrap_or(scene_revision);
            if request.inline_png || request.output_path.is_some() {
                return Err(ProtocolError::for_version(
                    SESSION_PROTOCOL_VERSION_V2,
                    request.id.clone(),
                    CODE_INVALID_REQUEST,
                    "session v2 render responses are raw RGBA; use protocol version 1 for PNG or outputPath"
                        .to_string(),
                ));
            }
            let scene = parse_scene_source(
                request.scene,
                request.scene_path,
                &request.id,
                SESSION_PROTOCOL_VERSION_V2,
                false,
            )?;
            let camera = parse_camera(request.camera, &request.id, SESSION_PROTOCOL_VERSION_V2)?;

            let width = request.width.unwrap_or(DEFAULT_WIDTH);
            let height = request.height.unwrap_or(DEFAULT_HEIGHT);
            if width == 0 || height == 0 {
                return Err(ProtocolError::for_version(
                    SESSION_PROTOCOL_VERSION_V2,
                    request.id.clone(),
                    CODE_INVALID_REQUEST,
                    "width and height must be greater than zero".to_string(),
                ));
            }
            if width > MAX_SESSION_DIMENSION || height > MAX_SESSION_DIMENSION {
                return Err(ProtocolError::for_version(
                    SESSION_PROTOCOL_VERSION_V2,
                    request.id.clone(),
                    CODE_INVALID_REQUEST,
                    format!(
                        "requested {width}x{height} exceeds the {MAX_SESSION_DIMENSION} pixel session v2 preview limit"
                    ),
                ));
            }
            let raw_bytes = u64::from(width) * u64::from(height) * 4;
            if raw_bytes > MAX_RAW_FRAME_BYTES as u64 {
                return Err(ProtocolError::for_version(
                    SESSION_PROTOCOL_VERSION_V2,
                    request.id.clone(),
                    CODE_INVALID_REQUEST,
                    format!(
                        "requested {width}x{height} raw RGBA frame is {raw_bytes} bytes, exceeding the {MAX_RAW_FRAME_BYTES} byte session v2 limit"
                    ),
                ));
            }

            Ok(ParsedMessage::V2Render(ParsedV2Render {
                id: request.id,
                scene_revision,
                revision,
                scene,
                camera,
                width,
                height,
            }))
        }
        other => Err(ProtocolError::for_version(
            SESSION_PROTOCOL_VERSION_V2,
            id,
            CODE_INVALID_REQUEST,
            format!("unknown session v2 request type '{other}'"),
        )),
    }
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

struct CachedScene {
    json: String,
    plan: PreviewPlan,
    /// Scene revision of a v2 load; `None` when built by a v1 request or
    /// overwritten by a v1 scene payload.
    revision: Option<u64>,
}

struct SessionEngine<B> {
    backend: B,
    cached_scene: Option<CachedScene>,
    inline_png_limit: usize,
    raw_frame_limit: usize,
    max_fps: u32,
    last_v2_frame_at: Option<Instant>,
    /// Highest revision targeted by a v2 `cancel`; requests at or below it are
    /// dropped without rendering.
    cancelled_through: Option<u64>,
    /// Highest accepted v2 request revision; older requests are stale.
    highest_v2_revision: Option<u64>,
}

impl<B: SessionBackend> SessionEngine<B> {
    fn new(backend: B) -> Self {
        Self::with_limits(
            backend,
            MAX_INLINE_PNG_BYTES,
            MAX_RAW_FRAME_BYTES,
            MAX_SESSION_FPS,
        )
    }

    /// Test-only handle for exercising size/rate limits without allocating
    /// large frames or sleeping.
    #[cfg(test)]
    fn with_inline_png_limit(backend: B, inline_png_limit: usize) -> Self {
        Self::with_limits(backend, inline_png_limit, MAX_RAW_FRAME_BYTES, 0)
    }

    #[cfg(test)]
    fn with_test_limits(
        backend: B,
        inline_png_limit: usize,
        raw_frame_limit: usize,
        max_fps: u32,
    ) -> Self {
        Self::with_limits(backend, inline_png_limit, raw_frame_limit, max_fps)
    }

    fn with_limits(
        backend: B,
        inline_png_limit: usize,
        raw_frame_limit: usize,
        max_fps: u32,
    ) -> Self {
        Self {
            backend,
            cached_scene: None,
            inline_png_limit,
            raw_frame_limit,
            max_fps,
            last_v2_frame_at: None,
            cancelled_through: None,
            highest_v2_revision: None,
        }
    }

    fn handle_line(&mut self, line: &str, stderr: &mut dyn Write) -> SessionOutput {
        match parse_message(line) {
            Ok(ParsedMessage::V1(request)) => {
                SessionOutput::Response(self.handle_v1_request(request, stderr))
            }
            Ok(ParsedMessage::V2Render(request)) => self.handle_v2_render(request, stderr),
            Ok(ParsedMessage::V2Cancel(cancel)) => self.handle_v2_cancel(cancel),
            Err(error) => SessionOutput::Response(SessionResponse::error_with_version(
                error.version,
                error.id,
                error.code,
                error.message,
            )),
        }
    }

    fn scene_json(id: &str, version: u32, scene: &SceneSource) -> Result<String, SessionResponse> {
        match scene {
            SceneSource::Inline(scene) => serde_json::to_string(scene).map_err(|error| {
                SessionResponse::error_with_version(
                    version,
                    id,
                    CODE_SCENE_ERROR,
                    format!("inline scene could not be serialized: {error}"),
                )
            }),
            SceneSource::Path(path) => std::fs::read_to_string(path).map_err(|error| {
                SessionResponse::error_with_version(
                    version,
                    id,
                    CODE_SCENE_ERROR,
                    format!("cannot read scene '{}': {error}", path.display()),
                )
            }),
        }
    }

    fn handle_v1_request(
        &mut self,
        request: ParsedRequest,
        stderr: &mut dyn Write,
    ) -> SessionResponse {
        let id = request.id;
        let json = match Self::scene_json(&id, SESSION_PROTOCOL_VERSION_V1, &request.scene) {
            Ok(json) => json,
            Err(response) => return response,
        };

        let plan = match &self.cached_scene {
            Some(cached) if cached.json == json => {
                // Camera-only update: reuse the parsed scene and preview plan.
                cached.plan.clone()
            }
            _ => match self.rebuild_plan(&json, None, stderr) {
                Ok(plan) => plan,
                Err(message) => return SessionResponse::error(id, CODE_SCENE_ERROR, message),
            },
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

    fn handle_v2_render(
        &mut self,
        request: ParsedV2Render,
        stderr: &mut dyn Write,
    ) -> SessionOutput {
        let ParsedV2Render {
            id,
            scene_revision,
            revision,
            scene,
            camera,
            width,
            height,
        } = request;
        let fail = |code: &'static str, message: String| {
            SessionOutput::Response(SessionResponse::error_with_version(
                SESSION_PROTOCOL_VERSION_V2,
                id.clone(),
                code,
                message,
            ))
        };

        if let Some(cancelled) = self.cancelled_through {
            if revision <= cancelled {
                return fail(
                    CODE_CANCELLED,
                    format!("preview revision {revision} was cancelled"),
                );
            }
        }
        if let Some(highest) = self.highest_v2_revision {
            if revision < highest {
                return fail(
                    CODE_CANCELLED,
                    format!(
                        "stale preview revision {revision}; latest accepted revision is {highest}"
                    ),
                );
            }
        }

        let (plan, camera_only) = if let Some(source) = scene {
            let json = match Self::scene_json(&id, SESSION_PROTOCOL_VERSION_V2, &source) {
                Ok(json) => json,
                Err(response) => return SessionOutput::Response(response),
            };
            let reusable = self.cached_scene.as_ref().is_some_and(|cached| {
                cached.revision == Some(scene_revision) && cached.json == json
            });
            let plan = if reusable {
                self.cached_scene
                    .as_ref()
                    .expect("reusable cache exists")
                    .plan
                    .clone()
            } else {
                match self.rebuild_plan(&json, Some(scene_revision), stderr) {
                    Ok(plan) => plan,
                    Err(message) => return fail(CODE_SCENE_ERROR, message),
                }
            };
            (plan, false)
        } else {
            match &self.cached_scene {
                Some(cached) if cached.revision == Some(scene_revision) => {
                    (cached.plan.clone(), true)
                }
                _ => {
                    return fail(
                        CODE_INVALID_REQUEST,
                        format!(
                            "camera-only request references unknown sceneRevision {scene_revision}; include scene or scenePath"
                        ),
                    )
                }
            }
        };

        self.highest_v2_revision = Some(
            self.highest_v2_revision
                .map_or(revision, |highest| highest.max(revision)),
        );
        self.throttle_v2_frame();

        let rgba = match self.backend.render(&plan, width, height, &camera) {
            Ok(rgba) => rgba,
            Err(render_error) => return fail(CODE_RENDER_ERROR, render_error),
        };
        let expected = width as usize * height as usize * 4;
        if rgba.len() != expected {
            return fail(
                CODE_RENDER_ERROR,
                format!(
                    "session backend returned {} bytes, expected {expected} for {width}x{height} RGBA8",
                    rgba.len()
                ),
            );
        }
        if rgba.len() > self.raw_frame_limit {
            return fail(
                CODE_RENDER_ERROR,
                format!(
                    "raw RGBA frame is {} bytes, exceeding the {} byte session v2 limit",
                    rgba.len(),
                    self.raw_frame_limit
                ),
            );
        }
        let sha256 = sha256_hex(&rgba);
        SessionOutput::V2Frame {
            header: SessionV2Ok {
                version: SESSION_PROTOCOL_VERSION_V2,
                id,
                ok: true,
                format: RAW_RGBA8_FORMAT,
                scene_revision,
                request_revision: revision,
                camera_only,
                width,
                height,
                byte_length: rgba.len(),
                sha256,
            },
            payload: rgba,
        }
    }

    fn handle_v2_cancel(&mut self, cancel: ParsedV2Cancel) -> SessionOutput {
        self.cancelled_through = Some(
            self.cancelled_through
                .map_or(cancel.revision, |through| through.max(cancel.revision)),
        );
        SessionOutput::CancelAck(SessionCancelAck {
            version: SESSION_PROTOCOL_VERSION_V2,
            kind: "cancelAck",
            id: cancel.id,
            revision: cancel.revision,
            ok: true,
        })
    }

    fn throttle_v2_frame(&mut self) {
        if self.max_fps == 0 {
            return;
        }
        let interval = Duration::from_nanos(1_000_000_000u64 / u64::from(self.max_fps));
        if let Some(last) = self.last_v2_frame_at {
            if let Some(remaining) = interval.checked_sub(last.elapsed()) {
                if !remaining.is_zero() {
                    std::thread::sleep(remaining);
                }
            }
        }
        self.last_v2_frame_at = Some(Instant::now());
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

    fn rebuild_plan(
        &mut self,
        json: &str,
        revision: Option<u64>,
        stderr: &mut dyn Write,
    ) -> Result<PreviewPlan, String> {
        let scene = SceneDocument::from_json(json).map_err(|error| error.to_string())?;
        let plan = PreviewPlan::from_scene(&scene);
        for warning in &plan.warnings {
            let _ = writeln!(stderr, "oncraft-scene-preview: note: {warning}");
        }
        self.cached_scene = Some(CachedScene {
            json: json.to_string(),
            plan: plan.clone(),
            revision,
        });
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

        let output = engine.handle_line(line.trim_end_matches(['\r', '\n']), &mut stderr);
        let (json, payload) = match output_json(&output) {
            Ok(serialized) => serialized,
            Err(error) => {
                let _ = writeln!(
                    stderr,
                    "oncraft-scene-preview: cannot serialize session response: {error}"
                );
                return crate::EXIT_RENDER;
            }
        };
        let write_result = (|| -> std::io::Result<()> {
            stdout.write_all(json.as_bytes())?;
            stdout.write_all(b"\n")?;
            if let Some(payload) = payload {
                stdout.write_all(payload)?;
            }
            stdout.flush()
        })();
        if let Err(error) = write_result {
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
}

fn output_json(output: &SessionOutput) -> Result<(String, Option<&[u8]>), serde_json::Error> {
    match output {
        SessionOutput::Response(response) => Ok((serde_json::to_string(response)?, None)),
        SessionOutput::CancelAck(ack) => Ok((serde_json::to_string(ack)?, None)),
        SessionOutput::V2Frame { header, payload } => {
            Ok((serde_json::to_string(header)?, Some(payload.as_slice())))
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

    fn parse_v1_for_test(line: &str) -> Result<ParsedRequest, ProtocolError> {
        match parse_message(line)? {
            ParsedMessage::V1(request) => Ok(request),
            other => panic!("expected a v1 request, got {other:?}"),
        }
    }

    fn handle_response<B: SessionBackend>(
        engine: &mut SessionEngine<B>,
        line: &str,
        stderr: &mut dyn Write,
    ) -> SessionResponse {
        match engine.handle_line(line, stderr) {
            SessionOutput::Response(response) => response,
            other => panic!("expected a JSON response, got {other:?}"),
        }
    }

    fn file_target_of(line: &str) -> PathBuf {
        match parse_v1_for_test(line).expect("valid file request").output {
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
        last_camera: Option<LookAtCamera>,
    }

    impl SessionBackend for FakeBackend {
        fn render(
            &mut self,
            _plan: &PreviewPlan,
            width: u32,
            height: u32,
            camera: &LookAtCamera,
        ) -> Result<Vec<u8>, String> {
            self.calls += 1;
            self.last_camera = Some(*camera);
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
        let parsed = parse_v1_for_test(&request_line("a", Some(60.0))).expect("valid request");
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
        let parsed = parse_v1_for_test(&line).expect("valid request");
        assert!(matches!(parsed.scene, SceneSource::Path(_)));
        assert_eq!(DEFAULT_WIDTH, parsed.width);
        assert_eq!(DEFAULT_HEIGHT, parsed.height);
        assert_eq!(None, parsed.camera.fov_y);
    }

    #[test]
    fn malformed_json_reports_invalid_json() {
        let error = parse_v1_for_test("{ not json").expect_err("must fail");
        assert_eq!(CODE_INVALID_JSON, error.code);
        assert!(error.message.contains("invalid session request JSON"));
    }

    #[test]
    fn unsupported_version_keeps_the_correlation_id() {
        let line = serde_json::json!({
            "version": 3,
            "id": "future-id",
            "scene": {"version": 1, "id": "x", "entities": []},
            "camera": {"position": [1.0, 2.0, 3.0], "target": [0.0, 0.0, 0.0]},
            "outputPath": "out.png"
        })
        .to_string();
        let error = parse_message(&line).expect_err("must fail");
        assert_eq!(CODE_UNSUPPORTED_VERSION, error.code);
        assert_eq!("future-id", error.id);
        assert!(error.message.contains("version 3"));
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
            parse_v1_for_test(&both).expect_err("both sources").code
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
            parse_v1_for_test(&neither).expect_err("no source").code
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
            parse_v1_for_test(&no_camera).expect_err("no camera").code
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
            ..Default::default()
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
        let parsed = parse_v1_for_test(&inline_request_line("inline", 32, 24))
            .expect("valid inline request");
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
        let error = parse_v1_for_test(&conflicting).expect_err("must reject outputPath");
        assert_eq!(CODE_INVALID_REQUEST, error.code);
        assert!(error.message.contains("must not set outputPath"));
    }

    #[test]
    fn inline_png_dimension_limit_is_checked_only_for_inline_requests() {
        let error = parse_v1_for_test(&inline_request_line(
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
        let parsed = parse_v1_for_test(&file_mode).expect("file mode keeps the larger limit");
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

        let oversized = handle_response(
            &mut engine,
            &inline_request_line("too-big", 16, 12),
            &mut stderr,
        );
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
        let response = handle_response(&mut engine, &file_line, &mut stderr);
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

    fn v2_request(
        id: &str,
        scene_revision: u64,
        revision: Option<u64>,
        include_scene: bool,
        width: u32,
        height: u32,
    ) -> String {
        let mut request = serde_json::json!({
            "version": 2,
            "id": id,
            "sceneRevision": scene_revision,
            "camera": {"position": [0.0, 10.0, 30.0], "target": [0.0, 2.0, 0.0]},
            "width": width,
            "height": height
        });
        if include_scene {
            request["scene"] = serde_json::from_str::<Value>(TINY_SCENE).expect("scene");
        }
        if let Some(revision) = revision {
            request["revision"] = serde_json::json!(revision);
        }
        serde_json::to_string(&request).expect("request JSON")
    }

    fn v2_cancel_line(id: Option<&str>, revision: u64) -> String {
        let mut request = serde_json::json!({
            "version": 2,
            "type": "cancel",
            "revision": revision
        });
        if let Some(id) = id {
            request["id"] = serde_json::json!(id);
        }
        serde_json::to_string(&request).expect("cancel JSON")
    }

    #[derive(Debug)]
    enum ParsedOutput {
        Json(Value),
        Frame { header: Value, payload: Vec<u8> },
    }

    fn parse_stdout(bytes: &[u8]) -> Vec<ParsedOutput> {
        let mut cursor = 0usize;
        let mut outputs = Vec::new();
        while cursor < bytes.len() {
            let newline = bytes[cursor..]
                .iter()
                .position(|byte| *byte == b'\n')
                .map(|offset| cursor + offset)
                .expect("response line must end with a newline");
            let line = std::str::from_utf8(&bytes[cursor..newline]).expect("utf8 header");
            let value: Value = serde_json::from_str(line).expect("header JSON");
            cursor = newline + 1;
            if value.get("format").and_then(Value::as_str) == Some(RAW_RGBA8_FORMAT)
                && value.get("ok").and_then(Value::as_bool) == Some(true)
            {
                let byte_length = value["byteLength"].as_u64().expect("byteLength") as usize;
                assert!(
                    cursor + byte_length <= bytes.len(),
                    "truncated raw frame payload"
                );
                let payload = bytes[cursor..cursor + byte_length].to_vec();
                cursor += byte_length;
                outputs.push(ParsedOutput::Frame {
                    header: value,
                    payload,
                });
            } else {
                outputs.push(ParsedOutput::Json(value));
            }
        }
        outputs
    }

    fn run_raw(input: &str, backend: FakeBackend) -> (i32, Vec<ParsedOutput>, String) {
        let mut stdout = Vec::new();
        let mut stderr = Vec::new();
        let code = run_session_with(
            Cursor::new(input.as_bytes().to_vec()),
            &mut stdout,
            &mut stderr,
            backend,
        );
        (
            code,
            parse_stdout(&stdout),
            String::from_utf8(stderr).expect("utf8 stderr"),
        )
    }

    fn expect_frame(output: SessionOutput) -> (SessionV2Ok, Vec<u8>) {
        match output {
            SessionOutput::V2Frame { header, payload } => (header, payload),
            other => panic!("expected a v2 frame, got {other:?}"),
        }
    }

    fn json_value(output: &SessionOutput) -> Value {
        match output {
            SessionOutput::Response(response) => serde_json::to_value(response).expect("serialize"),
            SessionOutput::CancelAck(ack) => serde_json::to_value(ack).expect("serialize"),
            SessionOutput::V2Frame { header, .. } => {
                panic!("expected JSON output, got frame {header:?}")
            }
        }
    }

    fn expect_json_output(output: SessionOutput) -> Value {
        json_value(&output)
    }

    #[test]
    fn v2_parses_camera_only_and_rejects_bad_render_fields() {
        let line = v2_request("delta", 5, Some(7), false, 16, 12);
        match parse_message(&line).expect("valid camera-only request") {
            ParsedMessage::V2Render(request) => {
                assert_eq!("delta", request.id);
                assert_eq!(5, request.scene_revision);
                assert_eq!(7, request.revision);
                assert!(request.scene.is_none());
                assert_eq!((16, 12), (request.width, request.height));
            }
            other => panic!("expected v2 render, got {other:?}"),
        }

        let defaulted = v2_request("default-rev", 9, None, true, 8, 8);
        match parse_message(&defaulted).expect("valid v2 request") {
            ParsedMessage::V2Render(request) => assert_eq!(9, request.revision),
            other => panic!("expected v2 render, got {other:?}"),
        }

        let missing_revision = serde_json::json!({
            "version": 2,
            "id": "missing-rev",
            "scene": {"version": 1, "id": "x", "entities": []},
            "camera": {"position": [0.0, 0.0, 1.0], "target": [0.0, 0.0, 0.0]},
            "width": 8,
            "height": 8
        })
        .to_string();
        let error = parse_message(&missing_revision).expect_err("missing sceneRevision");
        assert_eq!(CODE_INVALID_REQUEST, error.code);
        assert_eq!(SESSION_PROTOCOL_VERSION_V2, error.version);
        assert!(error.message.contains("sceneRevision"));

        for field in [
            serde_json::json!({"inlinePng": true}),
            serde_json::json!({"outputPath": "x.png"}),
        ] {
            let mut request: Value =
                serde_json::from_str(&v2_request("png", 1, Some(1), true, 8, 8)).expect("request");
            for (key, value) in field.as_object().expect("object") {
                request[key] = value.clone();
            }
            let error = parse_message(&request.to_string()).expect_err("v2 must reject PNG fields");
            assert_eq!(CODE_INVALID_REQUEST, error.code);
            assert_eq!(SESSION_PROTOCOL_VERSION_V2, error.version);
        }

        let bad_type = serde_json::json!({
            "version": 2,
            "type": "resize",
            "id": "x",
            "revision": 1
        })
        .to_string();
        assert_eq!(
            CODE_INVALID_REQUEST,
            parse_message(&bad_type).expect_err("unknown type").code
        );

        let bad_cancel =
            serde_json::to_string(&serde_json::json!({"version": 2, "type": "cancel", "id": "c"}))
                .expect("cancel JSON");
        let error = parse_message(&bad_cancel).expect_err("cancel requires revision");
        assert_eq!(CODE_INVALID_REQUEST, error.code);
        assert_eq!(SESSION_PROTOCOL_VERSION_V2, error.version);

        let alias = serde_json::json!({
            "version": 2,
            "type": "cancel",
            "sceneRevision": 11
        })
        .to_string();
        match parse_message(&alias).expect("cancel alias") {
            ParsedMessage::V2Cancel(cancel) => {
                assert_eq!(11, cancel.revision);
                assert!(cancel.id.is_none());
            }
            other => panic!("expected v2 cancel, got {other:?}"),
        }
    }

    #[test]
    fn v2_dimension_limits_are_enforced_and_limits_are_documented() {
        for (width, height) in [
            (0, 16),
            (16, 0),
            (MAX_SESSION_DIMENSION + 1, 16),
            (16, MAX_SESSION_DIMENSION + 1),
        ] {
            let error = parse_message(&v2_request("size", 1, Some(1), true, width, height))
                .expect_err("invalid size");
            assert_eq!(CODE_INVALID_REQUEST, error.code);
            assert_eq!(SESSION_PROTOCOL_VERSION_V2, error.version);
        }
        let max = v2_request(
            "max",
            1,
            Some(1),
            true,
            MAX_SESSION_DIMENSION,
            MAX_SESSION_DIMENSION,
        );
        assert!(
            parse_message(&max).is_ok(),
            "4096x4096 is exactly the raw RGBA limit"
        );
        assert_eq!(64 * 1024 * 1024, MAX_RAW_FRAME_BYTES);
        assert_eq!(60, MAX_SESSION_FPS);
    }

    #[test]
    fn v2_raw_frame_is_header_line_plus_exact_rgba_payload() {
        let line = v2_request("raw-1", 10, Some(3), true, 16, 12);
        let mut stdout = Vec::new();
        let mut stderr = Vec::new();
        let code = run_session_with(
            Cursor::new(format!("{line}\n").into_bytes()),
            &mut stdout,
            &mut stderr,
            FakeBackend::default(),
        );
        assert_eq!(0, code);
        let newline = stdout
            .iter()
            .position(|byte| *byte == b'\n')
            .expect("header newline");
        let header: Value = serde_json::from_slice(&stdout[..newline]).expect("header JSON");
        assert_eq!(2, header["version"]);
        assert_eq!("raw-1", header["id"]);
        assert_eq!(true, header["ok"]);
        assert_eq!(RAW_RGBA8_FORMAT, header["format"]);
        assert_eq!(10, header["sceneRevision"]);
        assert_eq!(3, header["requestRevision"]);
        assert_eq!(false, header["cameraOnly"]);
        assert_eq!(16, header["width"]);
        assert_eq!(12, header["height"]);
        let byte_length = header["byteLength"].as_u64().expect("byteLength") as usize;
        assert_eq!(16 * 12 * 4, byte_length);
        assert_eq!(
            newline + 1 + byte_length,
            stdout.len(),
            "a v2 frame has no trailing newline or padding after the raw payload"
        );
        let payload = &stdout[newline + 1..];
        assert!(payload.iter().all(|byte| *byte == 7));
        assert_eq!(
            sha256_hex(payload),
            header["sha256"].as_str().expect("sha256")
        );
    }

    #[test]
    fn v2_camera_only_delta_reuses_cached_plan_and_passes_the_new_camera() {
        let first = v2_request("scene", 5, Some(1), true, 16, 12);
        let mut delta: Value =
            serde_json::from_str(&v2_request("delta", 5, Some(2), false, 16, 12)).expect("delta");
        delta["camera"]["target"] = serde_json::json!([0.0, 4.0, 0.0]);
        let delta = delta.to_string();
        let unknown_revision = v2_request("unknown", 99, Some(3), false, 16, 12);

        let mut stderr = Vec::new();
        let mut engine = SessionEngine::new(FakeBackend::default());
        let (first_header, first_payload) = expect_frame(engine.handle_line(&first, &mut stderr));
        assert!(!first_header.camera_only);
        assert_eq!(1, first_header.request_revision);
        assert_eq!(16 * 12 * 4, first_payload.len());

        let (delta_header, delta_payload) = expect_frame(engine.handle_line(&delta, &mut stderr));
        assert!(delta_header.camera_only);
        assert_eq!(5, delta_header.scene_revision);
        assert_eq!(2, delta_header.request_revision);
        assert_eq!(first_payload, delta_payload);
        assert_eq!(
            [0.0, 4.0, 0.0],
            engine
                .backend
                .last_camera
                .expect("backend saw a camera")
                .target
        );
        assert_eq!(2, engine.backend.calls);

        let unknown = expect_json_output(engine.handle_line(&unknown_revision, &mut stderr));
        assert_eq!(SESSION_PROTOCOL_VERSION_V2, unknown["version"]);
        assert_eq!("unknown", unknown["id"]);
        assert_eq!(false, unknown["ok"]);
        assert_eq!(CODE_INVALID_REQUEST, unknown["error"]["code"]);
        assert!(unknown["error"]["message"]
            .as_str()
            .expect("message")
            .contains("sceneRevision"));
        assert_eq!(2, engine.backend.calls, "unknown delta must not render");
    }

    #[test]
    fn v2_cancel_acknowledges_and_drops_cancelled_and_stale_revisions() {
        let cancel = v2_cancel_line(Some("cancel-1"), 5);
        let lines = [
            cancel,
            v2_request("cancelled", 1, Some(5), true, 16, 12),
            v2_request("below-cancel", 1, Some(4), true, 16, 12),
            v2_request("accepted", 1, Some(6), true, 16, 12),
            v2_request("stale", 1, Some(5), true, 16, 12),
            v2_cancel_line(None, 8),
            v2_request("cancelled-by-later-ack", 1, Some(7), true, 16, 12),
        ];
        let mut stderr = Vec::new();
        let mut engine = SessionEngine::new(FakeBackend::default());
        let outputs: Vec<SessionOutput> = lines
            .iter()
            .map(|line| engine.handle_line(line, &mut stderr))
            .collect();

        let ack = json_value(&outputs[0]);
        assert_eq!(2, ack["version"]);
        assert_eq!("cancelAck", ack["type"]);
        assert_eq!("cancel-1", ack["id"]);
        assert_eq!(5, ack["revision"]);
        assert_eq!(true, ack["ok"]);

        for (index, expected_id) in [(1, "cancelled"), (2, "below-cancel"), (4, "stale")] {
            let error = json_value(&outputs[index]);
            assert_eq!(expected_id, error["id"]);
            assert_eq!(SESSION_PROTOCOL_VERSION_V2, error["version"]);
            assert_eq!(CODE_CANCELLED, error["error"]["code"]);
        }

        let accepted_header = match &outputs[3] {
            SessionOutput::V2Frame { header, .. } => header,
            other => panic!("expected accepted frame, got {other:?}"),
        };
        assert_eq!("accepted", accepted_header.id);
        assert_eq!(6, accepted_header.request_revision);

        let second_ack = json_value(&outputs[5]);
        assert_eq!(8, second_ack["revision"]);
        assert!(second_ack.get("id").is_none());

        let later = json_value(&outputs[6]);
        assert_eq!("cancelled-by-later-ack", later["id"]);
        assert_eq!(CODE_CANCELLED, later["error"]["code"]);
        assert_eq!(1, engine.backend.calls, "only revision 6 rendered");
    }

    #[test]
    fn v2_raw_frame_limit_reports_render_error_and_keeps_session_alive() {
        let mut stderr = Vec::new();
        let mut engine =
            SessionEngine::with_test_limits(FakeBackend::default(), MAX_INLINE_PNG_BYTES, 300, 0);
        let too_big = expect_json_output(engine.handle_line(
            &v2_request("too-big", 1, Some(1), true, 16, 12),
            &mut stderr,
        ));
        assert_eq!(SESSION_PROTOCOL_VERSION_V2, too_big["version"]);
        assert_eq!(false, too_big["ok"]);
        assert_eq!(CODE_RENDER_ERROR, too_big["error"]["code"]);
        assert!(too_big["error"]["message"]
            .as_str()
            .expect("message")
            .contains("raw RGBA frame"));
        assert_eq!(1, engine.backend.calls);

        let (header, payload) = expect_frame(
            engine.handle_line(&v2_request("small", 1, Some(2), true, 8, 8), &mut stderr),
        );
        assert_eq!("small", header.id);
        assert_eq!(8 * 8 * 4, payload.len());
    }

    #[test]
    fn v2_frame_rate_limit_delays_rapid_frames() {
        let mut stderr = Vec::new();
        let mut engine = SessionEngine::with_test_limits(
            FakeBackend::default(),
            MAX_INLINE_PNG_BYTES,
            MAX_RAW_FRAME_BYTES,
            100,
        );
        let start = Instant::now();
        assert!(matches!(
            engine.handle_line(&v2_request("fps-1", 1, Some(1), true, 8, 8), &mut stderr),
            SessionOutput::V2Frame { .. }
        ));
        assert!(matches!(
            engine.handle_line(&v2_request("fps-2", 1, Some(2), true, 8, 8), &mut stderr),
            SessionOutput::V2Frame { .. }
        ));
        let elapsed = start.elapsed();
        assert!(
            elapsed >= Duration::from_millis(5),
            "100 fps limit should delay two rapid frames by ~10 ms, got {elapsed:?}"
        );
    }

    #[test]
    fn v2_output_is_deterministic_for_the_same_scene_and_camera() {
        let input = format!(
            "{}\n{}\n",
            v2_request("det-1", 1, Some(1), true, 16, 12),
            v2_request("det-2", 1, Some(2), false, 16, 12),
        );
        let mut first_stdout = Vec::new();
        let mut second_stdout = Vec::new();
        let mut first_stderr = Vec::new();
        let mut second_stderr = Vec::new();
        assert_eq!(
            0,
            run_session_with(
                Cursor::new(input.as_bytes().to_vec()),
                &mut first_stdout,
                &mut first_stderr,
                FakeBackend::default(),
            )
        );
        assert_eq!(
            0,
            run_session_with(
                Cursor::new(input.as_bytes().to_vec()),
                &mut second_stdout,
                &mut second_stderr,
                FakeBackend::default(),
            )
        );
        assert_eq!(first_stdout, second_stdout);
        let outputs = parse_stdout(&first_stdout);
        assert_eq!(2, outputs.len());
        match (&outputs[0], &outputs[1]) {
            (
                ParsedOutput::Frame {
                    header: first_header,
                    payload: first_payload,
                },
                ParsedOutput::Frame {
                    header: second_header,
                    payload: second_payload,
                },
            ) => {
                assert_eq!(first_payload, second_payload);
                assert_eq!(
                    first_header["sceneRevision"],
                    second_header["sceneRevision"]
                );
                assert_eq!(first_header["sha256"], second_header["sha256"]);
                assert_eq!(true, second_header["cameraOnly"]);
            }
            other => panic!("expected two raw frames, got {other:?}"),
        }
    }

    #[test]
    fn mixed_v1_and_v2_stream_keeps_framing_aligned() {
        let v1_inline = inline_request_line("v1-inline", 8, 6);
        let v2_raw = v2_request("v2-raw", 1, Some(1), true, 8, 6);
        let v1_file = request_line("v1-file", None);
        let output_path = file_target_of(&v1_file);
        let _ = std::fs::remove_file(&output_path);
        let input = format!("{v1_inline}\n{v2_raw}\n{v1_file}\n");
        let (code, outputs, _) = run_raw(&input, FakeBackend::default());
        assert_eq!(0, code);
        assert_eq!(3, outputs.len());
        match &outputs[0] {
            ParsedOutput::Json(value) => {
                assert_eq!(SESSION_PROTOCOL_VERSION_V1, value["version"]);
                assert_eq!("v1-inline", value["id"]);
                assert_eq!(true, value["inlinePng"]);
            }
            other => panic!("expected v1 JSON response, got {other:?}"),
        }
        match &outputs[1] {
            ParsedOutput::Frame { header, payload } => {
                assert_eq!(SESSION_PROTOCOL_VERSION_V2, header["version"]);
                assert_eq!("v2-raw", header["id"]);
                assert_eq!(RAW_RGBA8_FORMAT, header["format"]);
                assert_eq!(8 * 6 * 4, payload.len());
            }
            other => panic!("expected v2 raw frame, got {other:?}"),
        }
        match &outputs[2] {
            ParsedOutput::Json(value) => {
                assert_eq!(SESSION_PROTOCOL_VERSION_V1, value["version"]);
                assert_eq!("v1-file", value["id"]);
                assert_eq!(true, value["ok"]);
            }
            other => panic!("expected v1 JSON response, got {other:?}"),
        }
        assert!(output_path.exists());
        let _ = std::fs::remove_file(&output_path);
    }
}
