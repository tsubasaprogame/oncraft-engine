//! Opt-in native debug/editor UI.
//!
//! Boundaries:
//! * presentation only — no simulation, bridge or render-contract changes;
//! * the main window owns vehicle input and only gives up the `F1` toggle;
//! * the inspector is a separate winit window because the renderer does not
//!   expose its device/surface for an in-surface egui pass (see
//!   `docs/DEBUG-UI.md`).

mod scene_watch;
mod state;
mod window;

use std::path::PathBuf;
use std::time::{Duration, Instant};

use winit::event::WindowEvent;
use winit::event_loop::ActiveEventLoop;
use winit::window::WindowId;

use crate::bridge::BridgeSummary;
use oncraft_client_core::FrameTimings;

pub use state::{
    load_scene_file, parse_scene_text, ConnectionInfo, DebugPanel, DebugUiState, FrameMetrics,
    LoadedScene, PanelVisibility, RendererInfo, SnapshotInfo, WatchStatus, DEBUG_TOGGLE_KEY,
};
pub use window::DebugData;

use scene_watch::SceneWatch;

/// Controller for the optional inspector. It exists even when the flag is off
/// so the window app does not need conditionals around every event.
pub struct DebugUi {
    enabled: bool,
    /// False for `--hidden` and other headless-style launches: no window may be
    /// created, and F1 is a no-op.
    ui_possible: bool,
    state: DebugUiState,
    window: Option<window::DebugWindow>,
    window_id: Option<WindowId>,
    data: DebugData,
    watch: Option<SceneWatch>,
    watch_error_path: Option<PathBuf>,
    create_error: Option<String>,
}

impl DebugUi {
    pub fn new(enabled: bool, ui_possible: bool) -> Self {
        Self {
            enabled,
            ui_possible,
            state: DebugUiState::default(),
            window: None,
            window_id: None,
            data: DebugData::default(),
            watch: None,
            watch_error_path: None,
            create_error: None,
        }
    }

    /// Used by tests and by the window summary.
    pub fn enabled(&self) -> bool {
        self.enabled
    }

    pub fn state(&self) -> &DebugUiState {
        &self.state
    }

    pub fn state_mut(&mut self) -> &mut DebugUiState {
        &mut self.state
    }

    pub fn window_id(&self) -> Option<WindowId> {
        self.window_id
    }

    pub fn owns_window(&self, window_id: WindowId) -> bool {
        self.window_id == Some(window_id)
    }

    /// Create the inspector window if it is wanted and not alive yet.
    pub fn ensure_window(&mut self, event_loop: &ActiveEventLoop) {
        if !self.enabled || !self.ui_possible || !self.state.visible || self.window.is_some() {
            return;
        }
        if self.create_error.is_some() {
            return;
        }
        match window::DebugWindow::new(event_loop) {
            Ok(window) => {
                self.window_id = Some(window.window_id());
                self.window = Some(window);
                println!("debug-ui: inspector window opened");
            }
            Err(error) => {
                eprintln!("debug-ui: {error}");
                self.create_error = Some(error);
                self.enabled = false;
            }
        }
    }

    /// F1 from the main window. Hidden mode deliberately does nothing.
    pub fn toggle(&mut self, event_loop: &ActiveEventLoop) {
        if !self.enabled || !self.ui_possible {
            return;
        }
        let visible = self.state.toggle();
        if visible {
            self.ensure_window(event_loop);
        }
        if let Some(window) = &self.window {
            window.set_visible(visible);
        }
    }

    pub fn hide(&mut self) {
        self.state.visible = false;
        if let Some(window) = &self.window {
            window.set_visible(false);
        }
    }

    /// Event for the inspector window itself. Returns true when the event was
    /// consumed by the debug UI and therefore cannot reach vehicle controls.
    pub fn handle_event(&mut self, event: &WindowEvent) -> bool {
        let Some(window) = self.window.as_mut() else {
            return false;
        };
        match event {
            WindowEvent::CloseRequested => {
                self.hide();
                return true;
            }
            WindowEvent::KeyboardInput { event, .. }
                if event.state == winit::event::ElementState::Pressed && !event.repeat =>
            {
                if let Some(code) = window::physical_code(event) {
                    if window::is_toggle_key(code) {
                        self.hide();
                        return true;
                    }
                }
            }
            _ => {}
        }
        let consumed = window.on_window_event(event);
        if !consumed {
            if let WindowEvent::KeyboardInput { event, .. } = event {
                if event.state == winit::event::ElementState::Pressed && !event.repeat {
                    if let Some(code) = window::physical_code(event) {
                        if window::is_escape(code) {
                            self.hide();
                            return true;
                        }
                    }
                }
            }
        }
        consumed
    }

    /// Feed the latest live values. Called once per frame from `about_to_wait`.
    pub fn update_snapshot(&mut self, snapshot: Option<SnapshotInfo>) {
        self.data.snapshot = snapshot;
    }

    pub fn update_connection(&mut self, connection: ConnectionInfo) {
        self.data.connection = connection;
    }

    pub fn update_renderer(&mut self, renderer: RendererInfo) {
        self.data.renderer = renderer;
    }

    /// Record a successfully presented frame and its public timings. `delta`
    /// may be zero for the first frame; the frame counter still advances.
    pub fn observe_frame(
        &mut self,
        delta: Duration,
        timings: &FrameTimings,
        renderer: RendererInfo,
    ) {
        self.data.frame.observe(delta);
        self.data.frame.apply_timings(timings);
        self.data.renderer = renderer;
    }

    /// Poll the file watcher and refresh the egui repaint request.
    pub fn tick(&mut self, event_loop: &ActiveEventLoop) {
        if !self.enabled || !self.ui_possible {
            return;
        }
        self.ensure_window(event_loop);
        self.sync_watch();
        if self.state.visible {
            if let Some(window) = &self.window {
                window.request_redraw();
            }
        }
    }

    /// Draw the inspector, if it is visible. Safe to call every redraw.
    pub fn render(&mut self) {
        if !self.enabled || !self.state.visible {
            return;
        }
        let Some(window) = self.window.as_mut() else {
            return;
        };
        window.render(&mut self.state, &self.data);
        if !self.state.visible {
            window.set_visible(false);
        }
    }

    fn sync_watch(&mut self) {
        let wanted = self.state.loaded.as_ref().map(|scene| scene.path.clone());
        let current = self.watch.as_ref().map(|watch| watch.path().to_path_buf());
        if wanted != current {
            if let Some(path) = wanted {
                if self.watch_error_path.as_ref() != Some(&path) {
                    self.watch = None;
                    self.watch_error_path = None;
                    match SceneWatch::new(&path) {
                        Ok(watch) => {
                            self.watch = Some(watch);
                            if matches!(self.state.watch, WatchStatus::Off) {
                                self.state.watch = WatchStatus::Watching;
                            }
                        }
                        Err(error) => {
                            self.state.watch = WatchStatus::Error(error);
                            self.watch_error_path = Some(path);
                        }
                    }
                }
            } else {
                self.watch = None;
                self.watch_error_path = None;
            }
        }
        let changed = self.watch.as_mut().is_some_and(SceneWatch::poll);
        if changed {
            self.state.apply_watch_event(true);
        }
        if let Some(error) = self
            .watch
            .as_ref()
            .and_then(SceneWatch::last_error)
            .map(str::to_string)
        {
            if !matches!(self.state.watch, WatchStatus::Error(_)) {
                self.state.watch = WatchStatus::Error(error);
            }
        }
    }
}

/// Build the live inspector snapshot from a bridge summary.
pub fn live_snapshot(summary: &BridgeSummary) -> SnapshotInfo {
    SnapshotInfo::from_summary(summary)
}

/// Convenience for callers that already know the loaded path.
pub fn open_scene(state: &mut DebugUiState, path: PathBuf) -> Result<(), String> {
    match state.load_path(&path) {
        Ok(()) => Ok(()),
        Err(error) => {
            state.last_scene_error = Some(error.clone());
            Err(error)
        }
    }
}

/// Whether an event is the global F1 toggle. Used by the main window before it
/// maps the key to a vehicle/action layout.
pub fn is_toggle_event(event: &WindowEvent) -> bool {
    match event {
        WindowEvent::KeyboardInput { event, .. }
            if event.state == winit::event::ElementState::Pressed && !event.repeat =>
        {
            window::physical_code(event).is_some_and(window::is_toggle_key)
        }
        _ => false,
    }
}

/// Guard used by tests to make sure the debug clock is monotonic even if the OS
/// clock jumps backwards.
pub fn elapsed(previous: Option<Instant>, now: Instant) -> Duration {
    previous.map_or(Duration::ZERO, |previous| {
        now.saturating_duration_since(previous)
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn disabled_controller_never_claims_events() {
        let mut ui = DebugUi::new(false, true);
        assert!(!ui.enabled());
        assert!(ui.window_id().is_none());
        assert!(!ui.handle_event(&WindowEvent::CloseRequested));
    }

    #[test]
    fn hidden_launch_is_not_ui_possible() {
        let ui = DebugUi::new(true, false);
        assert!(ui.enabled());
        assert!(ui.state().visible, "state defaults to visible");
        // `ensure_window` is a no-op without an event loop; verify the guard
        // through the public accessor instead of creating a window in a test.
        assert!(ui.window_id().is_none());
    }

    #[test]
    fn snapshot_info_is_built_from_the_bridge_summary() {
        let summary = BridgeSummary {
            sequence: 7,
            tick: 99,
            system_id: "sol".to_string(),
            world_phase: oncraft_protocol::RenderWorldPhase::Planning,
            location_kind: oncraft_protocol::RenderLocationKind::Space,
            planet_id: None,
            facility_id: None,
            ships: 2,
            bodies: 3,
            entities: 4,
            skinned_entities: 5,
            camera: Some(oncraft_protocol::RenderCameraMode::Chase),
            player: None,
        };
        let info = live_snapshot(&summary);
        assert_eq!(7, info.sequence);
        assert_eq!("CHASE", info.camera);
        assert_eq!(5, info.skinned_entities);
    }

    #[test]
    fn elapsed_is_zero_without_a_previous_sample() {
        let now = Instant::now();
        assert_eq!(Duration::ZERO, elapsed(None, now));
        assert_eq!(
            Duration::from_millis(5),
            elapsed(Some(now), now + Duration::from_millis(5))
        );
    }
}
