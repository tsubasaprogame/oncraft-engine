//! Opt-in loopback control endpoint for the thin native client.
//!
//! The endpoint is a **local debug/automation surface**, not a game channel:
//!
//! * it binds `127.0.0.1` only and requires a shared token before any request;
//! * it can only invoke actions that are present in the currently rendered
//!   `oncraft.ui-document` overlay (the same hit regions a mouse click would
//!   reach), plus `close-selection`; gameplay actions such as `BuyItem` or
//!   `ChooseDialogue` are never listed and cannot be invoked;
//! * it never touches the renderer, the window or the bridge from its threads:
//!   requests are forwarded to the winit event loop, which applies them on the
//!   main thread through the same dispatcher as a click.
//!
//! Wire format is newline-delimited JSON over TCP. One request per line, one
//! response per line, `id` is echoed verbatim.
//!
//! ```text
//! -> {"op":"auth","token":"…"}
//! <- {"ok":true,"protocol":1,"role":"local-ui"}
//! -> {"id":1,"op":"list"}
//! <- {"id":1,"ok":true,"frame":42,"actions":[{"index":0,"id":"nudge",…}]}
//! -> {"id":2,"op":"invoke","action":{"index":0,"id":"nudge","payload":"x"}}
//! <- {"id":2,"ok":true,"applied":true}
//! ```
//!
//! Limits are deliberate: 64 KiB per line, 8 concurrent connections, a bounded
//! request queue and a per-connection rate window. A slow or hostile local
//! client cannot stall the frame: the main thread only drains queued requests.

use std::io::{self, BufRead, BufReader, Write};
use std::net::{Ipv4Addr, SocketAddr, TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::mpsc::{self, Receiver, Sender, SyncSender, TrySendError};
use std::sync::Arc;
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use serde_json::{json, Value};

use crate::ui::UiScreenSnapshot;

/// Wire protocol version reported by `auth` and `ping`.
pub const PROTOCOL_VERSION: u32 = 1;
/// Default loopback port; distinct from the render bridge (`4747`).
pub const DEFAULT_PORT: u16 = 4750;
/// Maximum request/response line, in bytes, excluding the newline.
pub const MAX_LINE_BYTES: usize = 64 * 1024;
/// Maximum concurrent control connections.
pub const MAX_CONNECTIONS: usize = 8;
/// Maximum queued requests waiting for the main thread.
pub const MAX_PENDING_REQUESTS: usize = 128;
/// Requests allowed per connection per [`RATE_WINDOW`].
pub const REQUESTS_PER_WINDOW: u32 = 240;
/// Rate window for one connection.
pub const RATE_WINDOW: Duration = Duration::from_secs(1);
/// How long a connection waits for the main thread to answer.
pub const REPLY_TIMEOUT: Duration = Duration::from_secs(2);
/// How long a new connection may take to authenticate.
pub const AUTH_TIMEOUT: Duration = Duration::from_secs(5);
/// Minimum accepted token length.
pub const MIN_TOKEN_LEN: usize = 8;
/// Maximum accepted token length.
pub const MAX_TOKEN_LEN: usize = 128;

/// Options resolved by the CLI.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UiControlOptions {
    /// Loopback port; `0` asks the OS for an ephemeral port.
    pub port: u16,
    /// Shared secret; never logged.
    pub token: String,
}

impl UiControlOptions {
    /// Reject weak or malformed tokens before the listener is created.
    pub fn validate(&self) -> Result<(), UiControlError> {
        if !(MIN_TOKEN_LEN..=MAX_TOKEN_LEN).contains(&self.token.len()) {
            return Err(UiControlError::InvalidOptions(format!(
                "token length must be {MIN_TOKEN_LEN}..={MAX_TOKEN_LEN} bytes"
            )));
        }
        if self
            .token
            .chars()
            .any(|c| c.is_whitespace() || c.is_control())
        {
            return Err(UiControlError::InvalidOptions(
                "token must not contain whitespace or control characters".to_string(),
            ));
        }
        Ok(())
    }
}

/// Startup failure of the control endpoint.
#[derive(Debug)]
pub enum UiControlError {
    InvalidOptions(String),
    Io(io::Error),
}

impl std::fmt::Display for UiControlError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::InvalidOptions(detail) => write!(f, "invalid ui-control options: {detail}"),
            Self::Io(error) => write!(f, "ui-control io: {error}"),
        }
    }
}

impl std::error::Error for UiControlError {}

impl From<io::Error> for UiControlError {
    fn from(error: io::Error) -> Self {
        Self::Io(error)
    }
}

/// Protocol-level denial. Codes are stable strings on the wire.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ControlError {
    Unauthorized,
    BadRequest,
    UnknownOp,
    UiNotReady,
    StaleAction,
    NotAllowed,
    QueueFull,
    Timeout,
    ClientClosed,
    RateLimited,
    LineTooLong,
}

impl ControlError {
    pub fn code(self) -> &'static str {
        match self {
            Self::Unauthorized => "unauthorized",
            Self::BadRequest => "bad_request",
            Self::UnknownOp => "unknown_op",
            Self::UiNotReady => "ui_not_ready",
            Self::StaleAction => "stale_action",
            Self::NotAllowed => "not_allowed",
            Self::QueueFull => "queue_full",
            Self::Timeout => "timeout",
            Self::ClientClosed => "client_closed",
            Self::RateLimited => "rate_limited",
            Self::LineTooLong => "line_too_long",
        }
    }
}

/// Where an invokable action comes from.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ActionSource {
    /// Action declared by the rendered `oncraft.ui-document`.
    Document,
    /// Built-in native overlay action.
    Builtin,
}

impl ActionSource {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Document => "document",
            Self::Builtin => "builtin",
        }
    }
}

/// One action an agent may invoke, as currently rendered.
#[derive(Debug, Clone, PartialEq)]
pub struct ControlAction {
    pub id: String,
    pub payload: Option<String>,
    /// Logical HUD rectangle `[x0, y0, x1, y1]`, y grows down. Same units as
    /// `oncraft.ui-document`; multiply by the display scale for physical pixels.
    pub rect: [f32; 4],
    pub source: ActionSource,
}

/// Fresh listing returned by `list`.
#[derive(Debug, Clone, PartialEq)]
pub struct ControlListing {
    pub frame: u64,
    pub actions: Vec<ControlAction>,
}

/// Read-only overlay frame returned by `overlay`.
///
/// It pairs the rendered hit regions with the semantic document screen they came from, so an
/// agent can read the frame (screens, windows, rows, substituted text) and still address an
/// action by its stable `id` plus `screen` instead of a frame-local index.
#[derive(Debug, Clone, PartialEq)]
pub struct OverlaySnapshot {
    pub frame: u64,
    pub screen: String,
    pub document: UiScreenSnapshot,
    pub actions: Vec<ControlAction>,
}

/// Read-only client state returned by `state`.
#[derive(Debug, Clone, PartialEq)]
pub struct ClientState {
    pub connected: bool,
    pub frames: u64,
    pub screen: String,
    pub external_ui: bool,
    pub selection: Option<String>,
    pub ready: bool,
    pub actions: usize,
    /// `oncraft.ui-document` schema version of the active document.
    pub document_version: u32,
}

/// Optional stale-action guard supplied with `invoke`.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct ActionExpectation {
    /// Expected action id, if the caller pins it.
    pub id: Option<String>,
    /// Outer `None` — do not check the payload; `Some(None)` — expect no
    /// payload; `Some(Some(..))` — expect this exact payload.
    pub payload: Option<Option<String>>,
}

/// Request from a connection to the main thread.
pub enum ControlRequest {
    List {
        reply: Sender<Result<ControlListing, ControlError>>,
    },
    Overlay {
        reply: Sender<Result<OverlaySnapshot, ControlError>>,
    },
    State {
        reply: Sender<Result<ClientState, ControlError>>,
    },
    Invoke {
        /// Frame-local index from `list`/`overlay`, if the caller pinned one.
        index: Option<usize>,
        /// Current screen the caller saw; a mismatch is a stale action.
        screen: Option<String>,
        expected: ActionExpectation,
        reply: Sender<Result<(), ControlError>>,
    },
}

/// Wakes the winit event loop after a request was queued.
pub type Wake = Arc<dyn Fn() -> bool + Send + Sync>;

/// Running listener. Dropping it stops the accept loop.
pub struct UiControlServer {
    port: u16,
    shutdown: Arc<AtomicBool>,
    thread: Option<JoinHandle<()>>,
}

impl UiControlServer {
    /// Bind the loopback listener and start the accept thread.
    pub fn spawn(
        options: UiControlOptions,
        requests: SyncSender<ControlRequest>,
        wake: Wake,
    ) -> Result<Self, UiControlError> {
        options.validate()?;
        let listener = TcpListener::bind(SocketAddr::from((Ipv4Addr::LOCALHOST, options.port)))?;
        listener.set_nonblocking(true)?;
        let port = listener.local_addr()?.port();
        let shutdown = Arc::new(AtomicBool::new(false));
        let stop = shutdown.clone();
        let token = Arc::new(options.token.into_bytes());
        let active = Arc::new(AtomicUsize::new(0));
        let thread = thread::Builder::new()
            .name("oncraft-ui-control".to_string())
            .spawn(move || accept_loop(listener, token, requests, wake, stop, active))?;
        Ok(Self {
            port,
            shutdown,
            thread: Some(thread),
        })
    }

    /// Effective port, useful when `0` requested an ephemeral one.
    pub fn port(&self) -> u16 {
        self.port
    }
}

impl Drop for UiControlServer {
    fn drop(&mut self) {
        self.shutdown.store(true, Ordering::SeqCst);
        if let Some(thread) = self.thread.take() {
            let _ = thread.join();
        }
    }
}

fn accept_loop(
    listener: TcpListener,
    token: Arc<Vec<u8>>,
    requests: SyncSender<ControlRequest>,
    wake: Wake,
    shutdown: Arc<AtomicBool>,
    active: Arc<AtomicUsize>,
) {
    while !shutdown.load(Ordering::SeqCst) {
        match listener.accept() {
            Ok((stream, _)) => {
                // Winsock may hand out a socket that inherits the listener's
                // non-blocking mode; the connection thread relies on blocking
                // reads with an explicit timeout.
                let _ = stream.set_nonblocking(false);
                if active.fetch_add(1, Ordering::SeqCst) >= MAX_CONNECTIONS {
                    active.fetch_sub(1, Ordering::SeqCst);
                    let mut stream = stream;
                    let _ = write_json(
                        &mut stream,
                        &json!({"ok": false, "error": "too_many_connections"}),
                    );
                    continue;
                }
                let token = token.clone();
                let requests = requests.clone();
                let wake = wake.clone();
                let guard_counter = active.clone();
                let spawned = thread::Builder::new()
                    .name("oncraft-ui-control-conn".to_string())
                    .spawn(move || {
                        let _guard = ActiveGuard(guard_counter);
                        serve_connection(stream, &token, &requests, &wake);
                    });
                if spawned.is_err() {
                    // The guard lives inside the closure; a failed spawn never
                    // ran it, so undo the increment here.
                    active.fetch_sub(1, Ordering::SeqCst);
                }
            }
            Err(error) if error.kind() == io::ErrorKind::WouldBlock => {
                thread::sleep(Duration::from_millis(20));
            }
            Err(error) => {
                eprintln!("ui-control: accept failed: {error}");
                break;
            }
        }
    }
}

struct ActiveGuard(Arc<AtomicUsize>);

impl Drop for ActiveGuard {
    fn drop(&mut self) {
        self.0.fetch_sub(1, Ordering::SeqCst);
    }
}

fn serve_connection(
    stream: TcpStream,
    token: &[u8],
    requests: &SyncSender<ControlRequest>,
    wake: &Wake,
) {
    let _ = stream.set_read_timeout(Some(AUTH_TIMEOUT));
    let _ = stream.set_write_timeout(Some(REPLY_TIMEOUT));
    let mut writer = match stream.try_clone() {
        Ok(writer) => writer,
        Err(_) => return,
    };
    let mut reader = BufReader::new(stream);
    if !authenticate(&mut reader, &mut writer, token) {
        return;
    }
    let _ = reader.get_ref().set_read_timeout(None);
    let mut rate = RateWindow::new();

    loop {
        let line = match read_limited_line(&mut reader) {
            Ok(Some(line)) => line,
            Ok(None) => return,
            Err(error) if error.kind() == io::ErrorKind::WouldBlock => return,
            Err(error) if error.kind() == io::ErrorKind::TimedOut => return,
            Err(_) => {
                let _ = write_json(
                    &mut writer,
                    &json!({"ok": false, "error": ControlError::LineTooLong.code()}),
                );
                return;
            }
        };
        if line.is_empty() {
            continue;
        }
        if !rate.allow() {
            let _ = write_json(
                &mut writer,
                &json!({"ok": false, "error": ControlError::RateLimited.code()}),
            );
            return;
        }
        let request: Value = match serde_json::from_slice(&line) {
            Ok(value) => value,
            Err(_) => {
                let _ = write_json(
                    &mut writer,
                    &json!({"ok": false, "error": ControlError::BadRequest.code()}),
                );
                continue;
            }
        };
        let id = request.get("id").cloned().unwrap_or(Value::Null);
        let op = request
            .get("op")
            .and_then(Value::as_str)
            .unwrap_or_default();
        match op {
            "ping" => {
                let _ = write_json(
                    &mut writer,
                    &json!({"id": id, "ok": true, "protocol": PROTOCOL_VERSION}),
                );
            }
            "list" => {
                let response =
                    match round_trip(requests, wake, |reply| ControlRequest::List { reply }) {
                        Ok(listing) => json!({
                            "id": id,
                            "ok": true,
                            "frame": listing.frame,
                            "actions": listing
                                .actions
                                .iter()
                                .enumerate()
                                .map(|(index, action)| action_json(index, action))
                                .collect::<Vec<_>>(),
                        }),
                        Err(error) => denial(id, error),
                    };
                let _ = write_json(&mut writer, &response);
            }
            "overlay" => {
                let response =
                    match round_trip(requests, wake, |reply| ControlRequest::Overlay { reply }) {
                        Ok(overlay) => json!({
                            "id": id,
                            "ok": true,
                            "frame": overlay.frame,
                            "screen": overlay.screen,
                            "document": overlay.document,
                            "actions": overlay
                                .actions
                                .iter()
                                .enumerate()
                                .map(|(index, action)| action_json(index, action))
                                .collect::<Vec<_>>(),
                        }),
                        Err(error) => denial(id, error),
                    };
                let _ = write_json(&mut writer, &response);
            }
            "state" => {
                let response =
                    match round_trip(requests, wake, |reply| ControlRequest::State { reply }) {
                        Ok(state) => json!({
                            "id": id,
                            "ok": true,
                            "state": {
                                "connected": state.connected,
                                "frames": state.frames,
                                "screen": state.screen,
                                "external_ui": state.external_ui,
                                "selection": state.selection,
                                "ready": state.ready,
                                "actions": state.actions,
                                "document_version": state.document_version,
                            },
                        }),
                        Err(error) => denial(id, error),
                    };
                let _ = write_json(&mut writer, &response);
            }
            "invoke" => {
                let Some(action) = request.get("action").and_then(Value::as_object) else {
                    let _ = write_json(&mut writer, &denial(id, ControlError::BadRequest));
                    continue;
                };
                let index = match action.get("index") {
                    None | Some(Value::Null) => None,
                    Some(value) => {
                        match value.as_u64().and_then(|index| usize::try_from(index).ok()) {
                            Some(index) => Some(index),
                            None => {
                                let _ =
                                    write_json(&mut writer, &denial(id, ControlError::BadRequest));
                                continue;
                            }
                        }
                    }
                };
                let screen = match action.get("screen") {
                    None | Some(Value::Null) => None,
                    Some(Value::String(screen)) if !screen.is_empty() => Some(screen.clone()),
                    Some(_) => {
                        let _ = write_json(&mut writer, &denial(id, ControlError::BadRequest));
                        continue;
                    }
                };
                let expected = match expectation(action) {
                    Ok(expected) => expected,
                    Err(error) => {
                        let _ = write_json(&mut writer, &denial(id, error));
                        continue;
                    }
                };
                if index.is_none() && expected.id.is_none() {
                    // An invoke must name the action: an index or a stable id, never neither.
                    let _ = write_json(&mut writer, &denial(id, ControlError::BadRequest));
                    continue;
                }
                let response = match round_trip(requests, wake, |reply| ControlRequest::Invoke {
                    index,
                    screen,
                    expected,
                    reply,
                }) {
                    Ok(()) => json!({"id": id, "ok": true, "applied": true}),
                    Err(error) => denial(id, error),
                };
                let _ = write_json(&mut writer, &response);
            }
            "quit" => {
                let _ = write_json(&mut writer, &json!({"id": id, "ok": true}));
                return;
            }
            "" => {
                let _ = write_json(&mut writer, &denial(id, ControlError::BadRequest));
            }
            _ => {
                let _ = write_json(&mut writer, &denial(id, ControlError::UnknownOp));
            }
        }
    }
}

fn authenticate<R: BufRead>(reader: &mut R, writer: &mut TcpStream, token: &[u8]) -> bool {
    let line = match read_limited_line(reader) {
        Ok(Some(line)) => line,
        _ => return false,
    };
    let request: Value = match serde_json::from_slice(&line) {
        Ok(value) => value,
        Err(_) => {
            let _ = write_json(
                writer,
                &json!({"ok": false, "error": ControlError::Unauthorized.code()}),
            );
            return false;
        }
    };
    let supplied = request
        .get("token")
        .and_then(Value::as_str)
        .unwrap_or_default();
    if request.get("op").and_then(Value::as_str) != Some("auth")
        || !constant_time_eq(supplied.as_bytes(), token)
    {
        let _ = write_json(
            writer,
            &json!({"ok": false, "error": ControlError::Unauthorized.code()}),
        );
        return false;
    }
    write_json(
        writer,
        &json!({"ok": true, "protocol": PROTOCOL_VERSION, "role": "local-ui"}),
    )
    .is_ok()
}

fn expectation(action: &serde_json::Map<String, Value>) -> Result<ActionExpectation, ControlError> {
    let id = match action.get("id") {
        None | Some(Value::Null) => None,
        Some(Value::String(id)) => Some(id.clone()),
        Some(_) => return Err(ControlError::BadRequest),
    };
    let payload = match action.get("payload") {
        None => None,
        Some(Value::Null) => Some(None),
        Some(Value::String(payload)) => Some(Some(payload.clone())),
        Some(_) => return Err(ControlError::BadRequest),
    };
    Ok(ActionExpectation { id, payload })
}

/// Resolve the action an `invoke` addresses against the current frame.
///
/// An index is frame-local; an `id` plus `screen` is stable across frames and is the preferred
/// selector for agents. A screen mismatch means the caller saw another frame, so it is a
/// [`ControlError::StaleAction`] even when the id happens to exist again.
pub fn resolve_action(
    actions: &[ControlAction],
    index: Option<usize>,
    expected: &ActionExpectation,
    screen: Option<&str>,
    current_screen: &str,
) -> Result<ControlAction, ControlError> {
    if screen.is_some_and(|screen| screen != current_screen) {
        return Err(ControlError::StaleAction);
    }
    let action = match index {
        Some(index) => actions.get(index).ok_or(ControlError::StaleAction)?,
        None => {
            let Some(id) = expected.id.as_deref() else {
                return Err(ControlError::StaleAction);
            };
            actions
                .iter()
                .find(|action| action.id == id)
                .ok_or(ControlError::StaleAction)?
        }
    };
    if let Some(id) = &expected.id {
        if &action.id != id {
            return Err(ControlError::StaleAction);
        }
    }
    match &expected.payload {
        None => {}
        Some(None) if action.payload.is_some() => return Err(ControlError::StaleAction),
        Some(Some(payload)) if action.payload.as_deref() != Some(payload.as_str()) => {
            return Err(ControlError::StaleAction);
        }
        _ => {}
    }
    Ok(action.clone())
}

fn round_trip<T>(
    requests: &SyncSender<ControlRequest>,
    wake: &Wake,
    build: impl FnOnce(Sender<Result<T, ControlError>>) -> ControlRequest,
) -> Result<T, ControlError> {
    let (reply, receiver) = mpsc::channel();
    requests
        .try_send(build(reply))
        .map_err(|error| match error {
            TrySendError::Full(_) => ControlError::QueueFull,
            TrySendError::Disconnected(_) => ControlError::ClientClosed,
        })?;
    if !wake() {
        return Err(ControlError::ClientClosed);
    }
    receiver
        .recv_timeout(REPLY_TIMEOUT)
        .map_err(|_| ControlError::Timeout)?
}

fn denial(id: Value, error: ControlError) -> Value {
    json!({"id": id, "ok": false, "error": error.code()})
}

fn action_json(index: usize, action: &ControlAction) -> Value {
    json!({
        "index": index,
        "id": action.id,
        "payload": action.payload,
        "rect": action.rect,
        "source": action.source.as_str(),
    })
}

fn write_json(stream: &mut TcpStream, value: &Value) -> io::Result<()> {
    let mut text = serde_json::to_string(value)
        .unwrap_or_else(|_| "{\"ok\":false,\"error\":\"internal\"}".to_string());
    text.push('\n');
    stream.write_all(text.as_bytes())?;
    stream.flush()
}

/// Read one line with a hard byte cap. Returns `Ok(None)` on clean EOF.
///
/// `BufRead::read_line` is avoided because it grows without a limit before the
/// caller can reject a hostile client.
fn read_limited_line<R: BufRead>(reader: &mut R) -> io::Result<Option<Vec<u8>>> {
    let mut line = Vec::new();
    loop {
        let buffer = reader.fill_buf()?;
        if buffer.is_empty() {
            return Ok(if line.is_empty() { None } else { Some(line) });
        }
        if let Some(position) = buffer.iter().position(|byte| *byte == b'\n') {
            if line.len() + position > MAX_LINE_BYTES {
                reader.consume(position + 1);
                return Err(io::Error::new(
                    io::ErrorKind::InvalidData,
                    "line exceeds MAX_LINE_BYTES",
                ));
            }
            line.extend_from_slice(&buffer[..position]);
            reader.consume(position + 1);
            if line.last() == Some(&b'\r') {
                line.pop();
            }
            return Ok(Some(line));
        }
        let available = buffer.len();
        if line.len() + available > MAX_LINE_BYTES {
            reader.consume(available);
            drain_to_newline(reader)?;
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "line exceeds MAX_LINE_BYTES",
            ));
        }
        line.extend_from_slice(buffer);
        reader.consume(available);
    }
}

fn drain_to_newline<R: BufRead>(reader: &mut R) -> io::Result<()> {
    loop {
        let buffer = reader.fill_buf()?;
        if buffer.is_empty() {
            return Ok(());
        }
        if let Some(position) = buffer.iter().position(|byte| *byte == b'\n') {
            reader.consume(position + 1);
            return Ok(());
        }
        let available = buffer.len();
        reader.consume(available);
    }
}

fn constant_time_eq(supplied: &[u8], expected: &[u8]) -> bool {
    if supplied.len() != expected.len() {
        return false;
    }
    let mut difference = 0u8;
    for (left, right) in supplied.iter().zip(expected) {
        difference |= left ^ right;
    }
    difference == 0
}

struct RateWindow {
    started: Instant,
    used: u32,
}

impl RateWindow {
    fn new() -> Self {
        Self {
            started: Instant::now(),
            used: 0,
        }
    }

    fn allow(&mut self) -> bool {
        if self.started.elapsed() >= RATE_WINDOW {
            self.started = Instant::now();
            self.used = 0;
        }
        if self.used >= REQUESTS_PER_WINDOW {
            return false;
        }
        self.used += 1;
        true
    }
}

/// Receive side kept by the window app. Dropping it unblocks pending replies.
pub type ControlReceiver = Receiver<ControlRequest>;

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ui::{UiActionSnapshot, UiWidgetSnapshot, UiWindowSnapshot};
    use std::io::BufReader;
    use std::sync::mpsc::sync_channel;

    fn options() -> UiControlOptions {
        UiControlOptions {
            port: 0,
            token: "test-token-123".to_string(),
        }
    }

    fn connect(server: &UiControlServer) -> (BufReader<TcpStream>, TcpStream) {
        let stream = TcpStream::connect((Ipv4Addr::LOCALHOST, server.port())).unwrap();
        stream
            .set_read_timeout(Some(Duration::from_secs(5)))
            .unwrap();
        let writer = stream.try_clone().unwrap();
        (BufReader::new(stream), writer)
    }

    fn send(writer: &mut TcpStream, value: Value) {
        let mut text = serde_json::to_string(&value).unwrap();
        text.push('\n');
        writer.write_all(text.as_bytes()).unwrap();
        writer.flush().unwrap();
    }

    fn receive(reader: &mut BufReader<TcpStream>) -> Value {
        let mut line = String::new();
        reader.read_line(&mut line).unwrap();
        assert!(!line.is_empty(), "server closed before a response");
        serde_json::from_str(&line).unwrap()
    }

    fn no_wake() -> Wake {
        Arc::new(|| true)
    }

    #[test]
    fn token_validation_rejects_short_and_spaced_tokens() {
        let mut short = options();
        short.token = "short".to_string();
        assert!(matches!(
            short.validate(),
            Err(UiControlError::InvalidOptions(_))
        ));

        let mut spaced = options();
        spaced.token = "has space in it".to_string();
        assert!(matches!(
            spaced.validate(),
            Err(UiControlError::InvalidOptions(_))
        ));

        assert!(options().validate().is_ok());
    }

    #[test]
    fn constant_time_comparison_handles_lengths_and_values() {
        assert!(constant_time_eq(b"secret-123", b"secret-123"));
        assert!(!constant_time_eq(b"secret-123", b"secret-124"));
        assert!(!constant_time_eq(b"secret-123", b"secret-1234"));
        assert!(!constant_time_eq(b"", b"secret-123"));
    }

    #[test]
    fn line_reader_enforces_the_cap_and_keeps_crlf_out() {
        let mut reader = BufReader::new(&b"hello\r\nworld\n"[..]);
        assert_eq!(
            Some(b"hello".to_vec()),
            read_limited_line(&mut reader).unwrap()
        );
        assert_eq!(
            Some(b"world".to_vec()),
            read_limited_line(&mut reader).unwrap()
        );
        assert_eq!(None, read_limited_line(&mut reader).unwrap());

        let oversized = vec![b'a'; MAX_LINE_BYTES + 1];
        let mut reader = BufReader::new(&oversized[..]);
        assert!(read_limited_line(&mut reader).is_err());
    }

    #[test]
    fn connection_requires_auth_before_listing() {
        let (sender, _requests) = sync_channel(MAX_PENDING_REQUESTS);
        let server = UiControlServer::spawn(options(), sender, no_wake()).unwrap();
        let (mut reader, mut writer) = connect(&server);

        send(&mut writer, json!({"id": 1, "op": "list"}));
        let denied = receive(&mut reader);
        assert_eq!(
            Some("unauthorized"),
            denied.get("error").and_then(Value::as_str)
        );

        // A failed handshake closes the connection, so the wrong-token probe
        // needs its own socket.
        drop((reader, writer));
        let (mut reader, mut writer) = connect(&server);
        send(&mut writer, json!({"op": "auth", "token": "wrong-token"}));
        let denied = receive(&mut reader);
        assert_eq!(
            Some("unauthorized"),
            denied.get("error").and_then(Value::as_str)
        );
    }

    #[test]
    fn list_and_invoke_round_trip_through_the_main_thread_queue() {
        let (sender, requests) = sync_channel(MAX_PENDING_REQUESTS);
        let server = UiControlServer::spawn(options(), sender, no_wake()).unwrap();
        let responder = thread::spawn(move || {
            let ControlRequest::List { reply } = requests.recv().unwrap() else {
                panic!("expected list");
            };
            reply
                .send(Ok(ControlListing {
                    frame: 7,
                    actions: vec![ControlAction {
                        id: "nudge".to_string(),
                        payload: Some("x".to_string()),
                        rect: [1.0, 2.0, 3.0, 4.0],
                        source: ActionSource::Document,
                    }],
                }))
                .unwrap();

            let ControlRequest::Invoke {
                index,
                screen,
                expected,
                reply,
            } = requests.recv().unwrap()
            else {
                panic!("expected invoke");
            };
            assert_eq!(Some(0), index);
            assert_eq!(None, screen);
            assert_eq!(Some("nudge".to_string()), expected.id);
            assert_eq!(Some(Some("x".to_string())), expected.payload);
            reply.send(Ok(())).unwrap();
        });

        let (mut reader, mut writer) = connect(&server);
        send(&mut writer, json!({"op": "auth", "token": options().token}));
        let auth = receive(&mut reader);
        assert_eq!(Some(true), auth.get("ok").and_then(Value::as_bool));

        send(&mut writer, json!({"id": 1, "op": "list"}));
        let listing = receive(&mut reader);
        assert_eq!(Some(7), listing.get("frame").and_then(Value::as_u64));
        let action = &listing["actions"][0];
        assert_eq!(Some("nudge"), action.get("id").and_then(Value::as_str));
        assert_eq!(
            Some("document"),
            action.get("source").and_then(Value::as_str)
        );

        send(
            &mut writer,
            json!({"id": 2, "op": "invoke", "action": {"index": 0, "id": "nudge", "payload": "x"}}),
        );
        let applied = receive(&mut reader);
        assert_eq!(Some(true), applied.get("ok").and_then(Value::as_bool));
        assert_eq!(Some(true), applied.get("applied").and_then(Value::as_bool));
        responder.join().unwrap();
    }

    #[test]
    fn invoke_reports_stale_actions_and_bad_shapes() {
        let (sender, requests) = sync_channel(MAX_PENDING_REQUESTS);
        let server = UiControlServer::spawn(options(), sender, no_wake()).unwrap();
        let responder = thread::spawn(move || {
            let ControlRequest::Invoke { reply, .. } = requests.recv().unwrap() else {
                panic!("expected invoke");
            };
            reply.send(Err(ControlError::StaleAction)).unwrap();
        });

        let (mut reader, mut writer) = connect(&server);
        send(&mut writer, json!({"op": "auth", "token": options().token}));
        receive(&mut reader);

        send(
            &mut writer,
            json!({"id": 1, "op": "invoke", "action": {"index": 9}}),
        );
        let stale = receive(&mut reader);
        assert_eq!(
            Some("stale_action"),
            stale.get("error").and_then(Value::as_str)
        );

        send(
            &mut writer,
            json!({"id": 2, "op": "invoke", "action": {"index": "zero"}}),
        );
        let bad = receive(&mut reader);
        assert_eq!(
            Some("bad_request"),
            bad.get("error").and_then(Value::as_str)
        );
        responder.join().unwrap();
    }

    #[test]
    fn resolve_action_prefers_id_and_rejects_stale_screens() {
        let actions = vec![action("nudge", Some("x")), action("close-selection", None)];
        assert_eq!(
            Ok(actions[1].clone()),
            resolve_action(
                &actions,
                Some(1),
                &ActionExpectation::default(),
                None,
                "selection"
            )
        );

        let by_id = ActionExpectation {
            id: Some("nudge".to_string()),
            payload: Some(Some("x".to_string())),
        };
        assert_eq!(
            Ok(actions[0].clone()),
            resolve_action(&actions, None, &by_id, Some("selection"), "selection")
        );

        assert_eq!(
            Err(ControlError::StaleAction),
            resolve_action(
                &actions,
                Some(0),
                &ActionExpectation::default(),
                Some("other"),
                "selection"
            )
        );
        assert_eq!(
            Err(ControlError::StaleAction),
            resolve_action(
                &actions,
                Some(9),
                &ActionExpectation::default(),
                None,
                "selection"
            )
        );

        let missing = ActionExpectation {
            id: Some("missing".to_string()),
            payload: None,
        };
        assert_eq!(
            Err(ControlError::StaleAction),
            resolve_action(&actions, None, &missing, None, "selection")
        );

        let wrong_payload = ActionExpectation {
            id: Some("nudge".to_string()),
            payload: Some(Some("y".to_string())),
        };
        assert_eq!(
            Err(ControlError::StaleAction),
            resolve_action(&actions, Some(0), &wrong_payload, None, "selection")
        );
        assert_eq!(
            Err(ControlError::StaleAction),
            resolve_action(
                &actions,
                None,
                &ActionExpectation::default(),
                None,
                "selection"
            )
        );
    }

    #[test]
    fn overlay_is_read_only_and_invoke_resolves_by_id_and_screen() {
        let (sender, requests) = sync_channel(MAX_PENDING_REQUESTS);
        let server = UiControlServer::spawn(options(), sender, no_wake()).unwrap();
        let responder = thread::spawn(move || {
            let ControlRequest::Overlay { reply } = requests.recv().unwrap() else {
                panic!("expected overlay");
            };
            reply
                .send(Ok(OverlaySnapshot {
                    frame: 11,
                    screen: "selection".to_string(),
                    document: snapshot("selection"),
                    actions: vec![action("nudge", Some("x"))],
                }))
                .unwrap();

            let ControlRequest::Invoke {
                index,
                screen,
                expected,
                reply,
            } = requests.recv().unwrap()
            else {
                panic!("expected invoke");
            };
            assert_eq!(None, index);
            assert_eq!(Some("selection".to_string()), screen);
            assert_eq!(Some("nudge".to_string()), expected.id);
            reply.send(Ok(())).unwrap();

            let ControlRequest::State { reply } = requests.recv().unwrap() else {
                panic!("expected state");
            };
            reply
                .send(Ok(ClientState {
                    connected: true,
                    frames: 11,
                    screen: "selection".to_string(),
                    external_ui: true,
                    selection: None,
                    ready: true,
                    actions: 1,
                    document_version: 2,
                }))
                .unwrap();
        });

        let (mut reader, mut writer) = connect(&server);
        send(&mut writer, json!({"op": "auth", "token": options().token}));
        receive(&mut reader);

        send(&mut writer, json!({"id": 1, "op": "overlay"}));
        let overlay = receive(&mut reader);
        assert_eq!(Some(11), overlay.get("frame").and_then(Value::as_u64));
        assert_eq!(
            Some("selection"),
            overlay.get("screen").and_then(Value::as_str)
        );
        assert_eq!(
            Some(u64::from(crate::ui::VERSION)),
            overlay["document"]["version"].as_u64()
        );
        assert_eq!(
            Some("selection"),
            overlay["document"]["screens"][0].as_str()
        );
        assert_eq!(
            Some("Nudge"),
            overlay["document"]["windows"][0]["rows"][0]["text"].as_str()
        );
        assert_eq!(Some("nudge"), overlay["actions"][0]["id"].as_str());

        send(
            &mut writer,
            json!({"id": 2, "op": "invoke", "action": {"id": "nudge", "screen": "selection"}}),
        );
        let applied = receive(&mut reader);
        assert_eq!(Some(true), applied.get("applied").and_then(Value::as_bool));

        send(&mut writer, json!({"id": 3, "op": "state"}));
        let state = receive(&mut reader);
        assert_eq!(Some(2), state["state"]["document_version"].as_u64());
        responder.join().unwrap();
    }

    #[test]
    fn invoke_requires_an_index_or_an_id() {
        let (sender, requests) = sync_channel(MAX_PENDING_REQUESTS);
        let server = UiControlServer::spawn(options(), sender, no_wake()).unwrap();
        let (mut reader, mut writer) = connect(&server);
        send(&mut writer, json!({"op": "auth", "token": options().token}));
        receive(&mut reader);

        send(
            &mut writer,
            json!({"id": 1, "op": "invoke", "action": {"payload": "x"}}),
        );
        let bad = receive(&mut reader);
        assert_eq!(
            Some("bad_request"),
            bad.get("error").and_then(Value::as_str)
        );

        send(
            &mut writer,
            json!({"id": 2, "op": "invoke", "action": {"screen": 7}}),
        );
        let bad = receive(&mut reader);
        assert_eq!(
            Some("bad_request"),
            bad.get("error").and_then(Value::as_str)
        );

        // Neither request reached the queue, so the receiver is still empty.
        assert!(requests.try_recv().is_err());
    }

    fn action(id: &str, payload: Option<&str>) -> ControlAction {
        ControlAction {
            id: id.to_string(),
            payload: payload.map(str::to_string),
            rect: [1.0, 2.0, 3.0, 4.0],
            source: ActionSource::Document,
        }
    }

    fn snapshot(screen: &str) -> UiScreenSnapshot {
        UiScreenSnapshot {
            format: crate::ui::FORMAT.to_string(),
            version: crate::ui::VERSION,
            screen: screen.to_string(),
            screens: vec![screen.to_string()],
            windows: vec![UiWindowSnapshot {
                id: "panel".to_string(),
                title: "Panel".to_string(),
                anchor: "top-right",
                width: 340.0,
                offset: [0.0, 0.0],
                rows: vec![UiWidgetSnapshot {
                    kind: "button",
                    text: Some("Nudge".to_string()),
                    action: Some(UiActionSnapshot {
                        id: "nudge".to_string(),
                        payload: Some("x".to_string()),
                    }),
                    ..UiWidgetSnapshot::default()
                }],
                ..UiWindowSnapshot::default()
            }],
        }
    }

    #[test]
    fn unknown_operations_are_rejected_without_touching_the_queue() {
        let (sender, _requests) = sync_channel(MAX_PENDING_REQUESTS);
        let server = UiControlServer::spawn(options(), sender, no_wake()).unwrap();
        let (mut reader, mut writer) = connect(&server);
        send(&mut writer, json!({"op": "auth", "token": options().token}));
        receive(&mut reader);

        send(&mut writer, json!({"id": 5, "op": "buy"}));
        let response = receive(&mut reader);
        assert_eq!(Some(5), response.get("id").and_then(Value::as_u64));
        assert_eq!(
            Some("unknown_op"),
            response.get("error").and_then(Value::as_str)
        );
    }

    #[test]
    fn ephemeral_port_is_reported() {
        let (sender, _requests) = sync_channel(MAX_PENDING_REQUESTS);
        let server = UiControlServer::spawn(options(), sender, no_wake()).unwrap();
        assert!(server.port() > 0);
    }
}
