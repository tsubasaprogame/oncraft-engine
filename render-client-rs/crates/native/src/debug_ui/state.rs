//! Presentation-only state for the opt-in debug UI.
//!
//! Nothing in this module talks to the simulation, the bridge or the renderer.
//! It collects values that the window already owns, formats them for egui, and
//! keeps the small amount of local UI state (panel visibility, loaded scene,
//! file-watch status). That makes the model testable without a GPU or a window.

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::time::Duration;

use oncraft_client_core::FrameTimings;
use oncraft_protocol::{RenderCameraMode, RenderLocationKind, RenderWorldPhase};

use crate::bridge::BridgeSummary;
use crate::input_map::InputMapCommand;

/// Key that opens and closes the debug UI. Also handled by the inspector window.
pub const DEBUG_TOGGLE_KEY: &str = "F1";

/// The five panels of the inspector.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DebugPanel {
    Performance,
    Snapshot,
    Connection,
    Controls,
    InputMap,
}

impl DebugPanel {
    pub const ALL: [Self; 5] = [
        Self::Performance,
        Self::Snapshot,
        Self::Connection,
        Self::Controls,
        Self::InputMap,
    ];

    pub fn title(self) -> &'static str {
        match self {
            Self::Performance => "Performance",
            Self::Snapshot => "Snapshot",
            Self::Connection => "Connection",
            Self::Controls => "Controls",
            Self::InputMap => "Input Map",
        }
    }
}

/// Which panels are currently expanded.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PanelVisibility {
    pub performance: bool,
    pub snapshot: bool,
    pub connection: bool,
    pub controls: bool,
    pub input_map: bool,
}

impl Default for PanelVisibility {
    fn default() -> Self {
        Self {
            performance: true,
            snapshot: true,
            connection: true,
            controls: true,
            input_map: true,
        }
    }
}

impl PanelVisibility {
    pub fn is_visible(&self, panel: DebugPanel) -> bool {
        match panel {
            DebugPanel::Performance => self.performance,
            DebugPanel::Snapshot => self.snapshot,
            DebugPanel::Connection => self.connection,
            DebugPanel::Controls => self.controls,
            DebugPanel::InputMap => self.input_map,
        }
    }

    pub fn set(&mut self, panel: DebugPanel, visible: bool) {
        match panel {
            DebugPanel::Performance => self.performance = visible,
            DebugPanel::Snapshot => self.snapshot = visible,
            DebugPanel::Connection => self.connection = visible,
            DebugPanel::Controls => self.controls = visible,
            DebugPanel::InputMap => self.input_map = visible,
        }
    }

    pub fn toggle(&mut self, panel: DebugPanel) -> bool {
        let visible = !self.is_visible(panel);
        self.set(panel, visible);
        visible
    }

    pub fn show_all(&mut self) {
        *self = Self::default();
    }

    pub fn hide_all(&mut self) {
        for panel in DebugPanel::ALL {
            self.set(panel, false);
        }
    }
}

/// Smoothed frame timing, independent of the renderer.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct FrameMetrics {
    pub samples: u64,
    pub frames: u64,
    pub fps: f32,
    pub frame_ms: f32,
    pub cpu_submit_ms: Option<f64>,
    pub gpu_total_ms: Option<f64>,
    pub gpu_pass_ms: BTreeMap<String, f64>,
    pub fxaa_pixels: usize,
    pub taa_pixels: usize,
    pub particles_drawn: usize,
    pub motion_vectors_pixels: usize,
}

impl FrameMetrics {
    /// Exponential moving average with a short window. The first observed frame
    /// seeds the average so the first label is a measurement, not a warm-up 0.
    pub fn observe(&mut self, delta: Duration) {
        self.frames += 1;
        let seconds = delta.as_secs_f32();
        if !seconds.is_finite() || seconds <= 0.0 {
            return;
        }
        let instant_ms = seconds * 1000.0;
        let instant_fps = 1.0 / seconds;
        if self.samples == 0 {
            self.frame_ms = instant_ms;
            self.fps = instant_fps;
        } else {
            self.frame_ms += (instant_ms - self.frame_ms) * 0.1;
            self.fps += (instant_fps - self.fps) * 0.1;
        }
        self.samples += 1;
    }

    /// Mirror the public renderer timings. `gpu_total_ms` may stay `None` when
    /// the adapter has no timestamp support; the label says so instead of
    /// inventing a zero.
    pub fn apply_timings(&mut self, timings: &FrameTimings) {
        self.cpu_submit_ms = Some(timings.cpu_submit_ms);
        self.gpu_total_ms = timings.gpu_total_ms;
        self.gpu_pass_ms = timings.gpu_pass_ms.clone();
        self.fxaa_pixels = timings.fxaa_pixels;
        self.taa_pixels = timings.taa_pixels;
        self.particles_drawn = timings.particles_drawn;
        self.motion_vectors_pixels = timings.motion_vectors_pixels;
    }

    /// GPU time of the frame, falling back to the sum of pass timings when the
    /// encoder-level total is unavailable.
    pub fn gpu_ms(&self) -> Option<f64> {
        self.gpu_total_ms
            .or_else(|| (!self.gpu_pass_ms.is_empty()).then(|| self.gpu_pass_ms.values().sum()))
    }

    pub fn fps_label(&self) -> String {
        format!("{:.1} fps", self.fps)
    }

    pub fn frame_time_label(&self) -> String {
        format!("{:.2} ms", self.frame_ms)
    }

    pub fn gpu_label(&self) -> String {
        match self.gpu_ms() {
            Some(ms) => format!("{ms:.2} ms"),
            None => "n/a (no timestamps)".to_string(),
        }
    }

    pub fn cpu_label(&self) -> String {
        match self.cpu_submit_ms {
            Some(ms) => format!("{ms:.2} ms"),
            None => "n/a".to_string(),
        }
    }

    /// One-line summary used by the panel and by tests.
    pub fn summary_line(&self) -> String {
        format!(
            "{} · frame {} · gpu {}",
            self.fps_label(),
            self.frame_time_label(),
            self.gpu_label()
        )
    }
}

/// Static renderer/adapter values, refreshed after each successful frame.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RendererInfo {
    pub backend: String,
    pub adapter: String,
    pub device_type: String,
    pub frame_index: u64,
    pub size: [u32; 2],
    pub gpu_timers: bool,
}

impl Default for RendererInfo {
    fn default() -> Self {
        Self {
            backend: "none".to_string(),
            adapter: "none".to_string(),
            device_type: String::new(),
            frame_index: 0,
            size: [0, 0],
            gpu_timers: false,
        }
    }
}

impl RendererInfo {
    pub fn backend_label(&self) -> String {
        if self.device_type.is_empty() {
            format!("{} · {}", self.backend, self.adapter)
        } else {
            format!("{} · {} ({})", self.backend, self.adapter, self.device_type)
        }
    }

    pub fn size_label(&self) -> String {
        format!("{}x{}", self.size[0], self.size[1])
    }
}

/// Connection and protocol values from the window/session, never mutated here.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ConnectionInfo {
    pub host: String,
    pub port: u16,
    pub protocol: String,
    pub connected: bool,
    pub demo: bool,
    pub generation: u64,
    pub received: u64,
    pub last_error: Option<String>,
}

impl Default for ConnectionInfo {
    fn default() -> Self {
        Self {
            host: "127.0.0.1".to_string(),
            port: 4747,
            protocol: "json".to_string(),
            connected: false,
            demo: false,
            generation: 0,
            received: 0,
            last_error: None,
        }
    }
}

impl ConnectionInfo {
    pub fn status_label(&self) -> &'static str {
        if self.demo {
            "demo (offline)"
        } else if self.connected {
            "connected"
        } else {
            "reconnecting"
        }
    }

    pub fn endpoint_label(&self) -> String {
        format!("{}:{} · {}", self.host, self.port, self.protocol)
    }

    pub fn error_label(&self) -> String {
        self.last_error
            .clone()
            .unwrap_or_else(|| "none".to_string())
    }
}

/// Snapshot counters shared by the live feed and a file loaded in the UI.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SnapshotInfo {
    pub sequence: i64,
    pub tick: i64,
    pub system: String,
    pub phase: String,
    pub location: String,
    pub planet: Option<String>,
    pub facility: Option<String>,
    pub ships: usize,
    pub bodies: usize,
    pub entities: usize,
    pub skinned_entities: usize,
    pub camera: String,
}

impl SnapshotInfo {
    pub fn from_summary(summary: &BridgeSummary) -> Self {
        Self {
            sequence: summary.sequence,
            tick: summary.tick,
            system: summary.system_id.clone(),
            phase: phase_name(summary.world_phase).to_string(),
            location: location_name(summary.location_kind).to_string(),
            planet: summary.planet_id.clone(),
            facility: summary.facility_id.clone(),
            ships: summary.ships,
            bodies: summary.bodies,
            entities: summary.entities,
            skinned_entities: summary.skinned_entities,
            camera: summary
                .camera
                .map(camera_name)
                .unwrap_or("ORBIT (legacy)")
                .to_string(),
        }
    }

    /// Stable key/value pairs for the egui grid and for tests.
    pub fn rows(&self) -> Vec<(String, String)> {
        vec![
            ("sequence".to_string(), self.sequence.to_string()),
            ("tick".to_string(), self.tick.to_string()),
            ("system".to_string(), self.system.clone()),
            ("phase".to_string(), self.phase.clone()),
            ("location".to_string(), self.location.clone()),
            ("planet".to_string(), option_label(&self.planet)),
            ("facility".to_string(), option_label(&self.facility)),
            ("ships".to_string(), self.ships.to_string()),
            ("bodies".to_string(), self.bodies.to_string()),
            ("entities".to_string(), self.entities.to_string()),
            (
                "skinned entities".to_string(),
                self.skinned_entities.to_string(),
            ),
            ("camera".to_string(), self.camera.clone()),
        ]
    }

    pub fn summary_line(&self) -> String {
        format!(
            "seq={} tick={} system={} phase={} location={} ships={} bodies={} entities={} skinned={} camera={}",
            self.sequence,
            self.tick,
            self.system,
            self.phase,
            self.location,
            self.ships,
            self.bodies,
            self.entities,
            self.skinned_entities,
            self.camera
        )
    }
}

fn option_label(value: &Option<String>) -> String {
    value.clone().unwrap_or_else(|| "—".to_string())
}

fn phase_name(phase: RenderWorldPhase) -> &'static str {
    match phase {
        RenderWorldPhase::Planning => "PLANNING",
        RenderWorldPhase::Resolving => "RESOLVING",
    }
}

fn location_name(kind: RenderLocationKind) -> &'static str {
    match kind {
        RenderLocationKind::Space => "SPACE",
        RenderLocationKind::Planet => "PLANET",
        RenderLocationKind::Facility => "FACILITY",
    }
}

fn camera_name(mode: RenderCameraMode) -> &'static str {
    match mode {
        RenderCameraMode::Orbit => "ORBIT",
        RenderCameraMode::Chase => "CHASE",
        RenderCameraMode::FirstPerson => "FIRST_PERSON",
    }
}

/// A snapshot JSON opened from disk, shown for inspection only.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LoadedScene {
    pub path: PathBuf,
    pub info: SnapshotInfo,
    pub reloads: u64,
}

/// Current state of the file watcher.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum WatchStatus {
    Off,
    Watching,
    Reloaded,
    Error(String),
}

impl WatchStatus {
    pub fn label(&self) -> String {
        match self {
            Self::Off => "off".to_string(),
            Self::Watching => "watching".to_string(),
            Self::Reloaded => "reloaded".to_string(),
            Self::Error(error) => format!("error: {error}"),
        }
    }
}

/// All local debug-UI state. Owned by the window app, never by the session.
#[derive(Debug)]
pub struct DebugUiState {
    pub visible: bool,
    pub panels: PanelVisibility,
    pub loaded: Option<LoadedScene>,
    pub last_scene_error: Option<String>,
    pub watch: WatchStatus,
    /// UI intents for the input map. The panel never mutates the map itself;
    /// the window drains these on the next frame.
    pub input_map_commands: Vec<InputMapCommand>,
}

impl Default for DebugUiState {
    fn default() -> Self {
        Self {
            visible: true,
            panels: PanelVisibility::default(),
            loaded: None,
            last_scene_error: None,
            watch: WatchStatus::Off,
            input_map_commands: Vec::new(),
        }
    }
}

impl DebugUiState {
    /// Queue an input-map intent for the window.
    pub fn queue_input_map(&mut self, command: InputMapCommand) {
        self.input_map_commands.push(command);
    }

    /// Take every queued input-map intent.
    pub fn drain_input_map_commands(&mut self) -> Vec<InputMapCommand> {
        std::mem::take(&mut self.input_map_commands)
    }

    /// Flip visibility and return the new value.
    pub fn toggle(&mut self) -> bool {
        self.visible = !self.visible;
        self.visible
    }

    /// Hide the UI and forget the loaded scene. This is the explicit "clear
    /// overlay" action; it does not touch the live snapshot.
    pub fn clear(&mut self) {
        self.visible = false;
        self.loaded = None;
        self.last_scene_error = None;
        self.watch = WatchStatus::Off;
        self.input_map_commands.clear();
    }

    pub fn has_loaded_scene(&self) -> bool {
        self.loaded.is_some()
    }

    /// Parse and show a snapshot file. The file is not applied to the bridge or
    /// the running scene; it is an inspector view.
    pub fn load_path(&mut self, path: &Path) -> Result<(), String> {
        let info = load_scene_file(path)?;
        let reloads = self
            .loaded
            .as_ref()
            .filter(|scene| scene.path == path)
            .map(|scene| scene.reloads + 1)
            .unwrap_or(0);
        self.loaded = Some(LoadedScene {
            path: path.to_path_buf(),
            info,
            reloads,
        });
        self.last_scene_error = None;
        self.watch = WatchStatus::Watching;
        Ok(())
    }

    /// Re-read the currently opened file.
    pub fn reload(&mut self) -> Result<(), String> {
        let Some(path) = self.loaded.as_ref().map(|scene| scene.path.clone()) else {
            return Err("no scene file is open".to_string());
        };
        self.load_path(&path)
    }

    /// Read a file change reported by the watcher and reload. Called from the
    /// window loop, so it stays on the UI thread.
    pub fn apply_watch_event(&mut self, matched: bool) {
        if !matched || self.loaded.is_none() {
            return;
        }
        match self.reload() {
            Ok(()) => self.watch = WatchStatus::Reloaded,
            Err(error) => {
                self.last_scene_error = Some(error.clone());
                self.watch = WatchStatus::Error(error);
            }
        }
    }
}

/// Parse one JSON snapshot line without touching the running session.
pub fn parse_scene_text(text: &str) -> Result<SnapshotInfo, String> {
    let line = text
        .lines()
        .find(|line| !line.trim().is_empty())
        .ok_or_else(|| "snapshot is empty".to_string())?;
    match oncraft_protocol::decode_server_line(line) {
        Ok(oncraft_protocol::RenderServerMessage::Snapshot(snapshot)) => Ok(
            SnapshotInfo::from_summary(&BridgeSummary::from_snapshot(&snapshot)),
        ),
        Ok(other) => Err(format!("expected a SNAPSHOT message, got {other:?}")),
        Err(error) => Err(error.to_string()),
    }
}

pub fn load_scene_file(path: &Path) -> Result<SnapshotInfo, String> {
    let text =
        std::fs::read_to_string(path).map_err(|error| format!("{}: {error}", path.display()))?;
    parse_scene_text(&text)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fixture_path() -> PathBuf {
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/snapshot-v1.json")
    }

    fn sample_info() -> SnapshotInfo {
        SnapshotInfo {
            sequence: 12,
            tick: 4200,
            system: "sol".to_string(),
            phase: "PLANNING".to_string(),
            location: "SPACE".to_string(),
            planet: None,
            facility: None,
            ships: 3,
            bodies: 7,
            entities: 2,
            skinned_entities: 1,
            camera: "ORBIT".to_string(),
        }
    }

    #[test]
    fn frame_metrics_seed_the_average_with_the_first_frame() {
        let mut metrics = FrameMetrics::default();
        metrics.observe(Duration::from_millis(20));
        assert_eq!(1, metrics.samples);
        assert_eq!(1, metrics.frames);
        assert!((metrics.fps - 50.0).abs() < 0.01, "{}", metrics.fps);
        assert!((metrics.frame_ms - 20.0).abs() < 0.01);
        assert!(metrics.fps_label().contains("50.0 fps"));
        assert!(metrics.frame_time_label().contains("20.00 ms"));
    }

    #[test]
    fn frame_metrics_smooth_towards_slower_frames() {
        let mut metrics = FrameMetrics::default();
        for _ in 0..60 {
            metrics.observe(Duration::from_millis(10));
        }
        let fast = metrics.fps;
        for _ in 0..60 {
            metrics.observe(Duration::from_millis(20));
        }
        assert!(metrics.fps < fast, "{} must be below {fast}", metrics.fps);
        assert!(metrics.gpu_label().contains("no timestamps"));
        assert_eq!(120, metrics.samples, "every positive frame is counted");
    }

    #[test]
    fn timings_fall_back_to_the_pass_sum() {
        let mut metrics = FrameMetrics::default();
        let mut timings = FrameTimings {
            cpu_submit_ms: 1.5,
            ..FrameTimings::default()
        };
        timings.gpu_pass_ms.insert("overlay".to_string(), 0.25);
        timings.gpu_pass_ms.insert("pbr".to_string(), 0.75);
        metrics.apply_timings(&timings);
        assert_eq!(Some(1.0), metrics.gpu_ms());
        assert!(metrics.gpu_label().contains("1.00 ms"));
        assert!(metrics.cpu_label().contains("1.50 ms"));
    }

    #[test]
    fn panel_visibility_toggles_without_touching_other_panels() {
        let mut panels = PanelVisibility::default();
        assert!(panels.is_visible(DebugPanel::Performance));
        assert!(!panels.toggle(DebugPanel::Performance));
        assert!(!panels.is_visible(DebugPanel::Performance));
        assert!(panels.is_visible(DebugPanel::Snapshot));

        panels.hide_all();
        assert!(DebugPanel::ALL
            .iter()
            .all(|panel| !panels.is_visible(*panel)));
        panels.show_all();
        assert!(DebugPanel::ALL
            .iter()
            .all(|panel| panels.is_visible(*panel)));
    }

    #[test]
    fn snapshot_rows_are_stable_and_honest_about_missing_ids() {
        let info = sample_info();
        let rows = info.rows();
        assert_eq!("sequence", rows[0].0);
        assert_eq!("12", rows[0].1);
        assert_eq!("—", rows[5].1, "missing planet is shown, not invented");
        assert!(info.summary_line().contains("seq=12 tick=4200 system=sol"));
    }

    #[test]
    fn connection_status_distinguishes_demo_connected_and_reconnecting() {
        let mut info = ConnectionInfo::default();
        assert_eq!("reconnecting", info.status_label());
        info.connected = true;
        assert_eq!("connected", info.status_label());
        info.demo = true;
        assert_eq!("demo (offline)", info.status_label());
        assert_eq!("none", info.error_label());
        info.last_error = Some("timeout".to_string());
        assert_eq!("timeout", info.error_label());
    }

    #[test]
    fn state_toggle_and_clear_are_local_only() {
        let mut state = DebugUiState::default();
        assert!(state.visible);
        assert!(!state.toggle(), "visible -> hidden");
        assert!(state.toggle(), "hidden -> visible");
        state.load_path(&fixture_path()).unwrap();
        assert!(state.has_loaded_scene());
        state.clear();
        assert!(!state.visible);
        assert!(state.loaded.is_none());
        assert_eq!(WatchStatus::Off, state.watch);
    }

    #[test]
    fn scene_file_parses_the_shared_fixture() {
        let info = load_scene_file(&fixture_path()).unwrap();
        assert_ne!(0, info.sequence);
        assert!(!info.system.is_empty());
        assert!(info.ships > 0);
    }

    #[test]
    fn scene_file_rejects_empty_and_command_documents() {
        assert!(parse_scene_text("").unwrap_err().contains("empty"));
        let command =
            std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/command-v1.json");
        let text = std::fs::read_to_string(command).unwrap();
        assert!(parse_scene_text(&text).is_err());
    }

    #[test]
    fn input_map_commands_are_queued_and_drained_once() {
        let mut state = DebugUiState::default();
        state.queue_input_map(InputMapCommand::BeginRebind("move_forward".to_string()));
        state.queue_input_map(InputMapCommand::Reload);
        let commands = state.drain_input_map_commands();
        assert_eq!(
            vec![
                InputMapCommand::BeginRebind("move_forward".to_string()),
                InputMapCommand::Reload
            ],
            commands
        );
        assert!(state.drain_input_map_commands().is_empty());
        state.queue_input_map(InputMapCommand::CancelRebind);
        state.clear();
        assert!(state.drain_input_map_commands().is_empty());
    }

    #[test]
    fn reload_counts_repeated_reads_of_the_same_file() {
        let mut state = DebugUiState::default();
        let path = fixture_path();
        state.load_path(&path).unwrap();
        state.reload().unwrap();
        state.reload().unwrap();
        assert_eq!(2, state.loaded.as_ref().unwrap().reloads);
        state.apply_watch_event(true);
        assert_eq!(3, state.loaded.as_ref().unwrap().reloads);
        assert_eq!(WatchStatus::Reloaded, state.watch);
    }
}
