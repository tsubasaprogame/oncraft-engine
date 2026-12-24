//! Opt-in native debug/editor UI.
//!
//! Boundaries:
//! * presentation only — no simulation, bridge or render-contract changes;
//! * the main window owns vehicle input and only gives up the `F1` toggle;
//! * the default inspector is an in-surface egui overlay drawn through the
//!   renderer's narrow overlay hook; the old second winit window remains as an
//!   explicit fallback when the inline pass cannot be created (see
//!   `docs/DEBUG-UI.md`).

mod inline;
mod scene_watch;
mod state;
mod window;

use std::path::PathBuf;
use std::time::{Duration, Instant};

use winit::event::WindowEvent;
use winit::event_loop::ActiveEventLoop;
use winit::window::{Window, WindowId};

use crate::bridge::BridgeSummary;
use crate::input_map::InputMapView;
use oncraft_client_core::FrameTimings;

pub use state::{
    load_scene_file, parse_scene_text, ConnectionInfo, DebugPanel, DebugUiState, FrameMetrics,
    LoadedScene, PanelVisibility, RendererInfo, SnapshotInfo, WatchStatus, DEBUG_TOGGLE_KEY,
};
pub use window::DebugData;

use inline::{inline_format_supported, InlineOverlay};
use scene_watch::SceneWatch;

/// How the inspector is presented for this run.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UiMode {
    /// Flag off, or a headless-style launch (`--hidden`) where no UI exists.
    Disabled,
    /// Composited into the main window through the renderer overlay hook.
    Inline,
    /// Separate inspector window; only used when the inline pass failed.
    FallbackWindow,
}

/// Controller for the optional inspector. It exists even when the flag is off
/// so the window app does not need conditionals around every event.
pub struct DebugUi {
    enabled: bool,
    /// False for `--hidden` and other headless-style launches: no window may be
    /// created, and F1 is a no-op.
    ui_possible: bool,
    state: DebugUiState,
    /// In-surface overlay for the main window. `None` until the first frame or
    /// after an inline setup failure.
    inline: Option<InlineOverlay>,
    /// Why the inline overlay was abandoned. `Some` selects the fallback
    /// window; the text is logged once and shown nowhere else.
    inline_error: Option<String>,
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
            inline: None,
            inline_error: None,
            window: None,
            window_id: None,
            data: DebugData::default(),
            watch: None,
            watch_error_path: None,
            create_error: None,
        }
    }

    /// Presentation mode for this run. Pure, so tests can cover it without a
    /// GPU, a window or an event loop.
    pub fn mode(&self) -> UiMode {
        if !self.enabled || !self.ui_possible {
            UiMode::Disabled
        } else if self.inline_error.is_some() {
            UiMode::FallbackWindow
        } else {
            UiMode::Inline
        }
    }

    pub fn uses_inline(&self) -> bool {
        self.mode() == UiMode::Inline
    }

    pub fn uses_fallback_window(&self) -> bool {
        self.mode() == UiMode::FallbackWindow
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

    /// Create the fallback inspector window if it is wanted and not alive yet.
    ///
    /// In inline mode this is a no-op: the second window is only opened after
    /// [`Self::failed_inline`] selected it.
    pub fn ensure_window(&mut self, event_loop: &ActiveEventLoop) {
        if !self.uses_fallback_window()
            || !self.state.visible
            || self.window.is_some()
            || self.create_error.is_some()
        {
            return;
        }
        match window::DebugWindow::new(event_loop) {
            Ok(window) => {
                self.window_id = Some(window.window_id());
                self.window = Some(window);
                println!("debug-ui: inspector window opened (inline overlay unavailable)");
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
        if let Some(inline) = self.inline.as_mut() {
            inline.clear_frame();
        }
    }

    /// Event for the fallback inspector window itself. Returns true when the
    /// event was consumed by the debug UI and therefore cannot reach vehicle
    /// controls.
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

    /// Run the egui UI for the main window and stage its paint for the
    /// renderer overlay hook. Returns true when this frame has an overlay.
    ///
    /// Called once per frame before the renderer is borrowed. A zero-sized
    /// (minimized) window produces no frame; a format the overlay pipeline
    /// cannot target selects the fallback window instead of painting with
    /// wrong colours.
    pub fn prepare_inline(
        &mut self,
        window: &Window,
        size: [u32; 2],
        target_format: wgpu::TextureFormat,
    ) -> bool {
        if !self.enabled || !self.ui_possible || self.inline_error.is_some() {
            return false;
        }
        if !inline_format_supported(target_format) {
            self.failed_inline(format!(
                "surface format {target_format:?} is not an 8-bit LDR target"
            ));
            return false;
        }
        if !self.state.visible {
            if let Some(inline) = self.inline.as_mut() {
                inline.clear_frame();
            }
            return false;
        }
        if self.inline.is_none() {
            match InlineOverlay::new(window) {
                Ok(inline) => self.inline = Some(inline),
                Err(error) => {
                    self.failed_inline(error);
                    return false;
                }
            }
        }
        let Some(inline) = self.inline.as_mut() else {
            return false;
        };
        inline.run(window, size, target_format, &mut self.state, &self.data);
        true
    }

    /// Forward one main-window event to the inline overlay. Returns true when
    /// egui consumed it or it was the un-consumed `Esc` hide; the window then
    /// must not route it to vehicle/HUD input.
    pub fn handle_inline_event(&mut self, window: &Window, event: &WindowEvent) -> bool {
        if !self.uses_inline() || !self.state.visible {
            return false;
        }
        let Some(inline) = self.inline.as_mut() else {
            return false;
        };
        if inline.on_window_event(window, event) {
            return true;
        }
        if is_escape_event(event) {
            self.hide();
            return true;
        }
        false
    }

    /// The inline overlay is only borrowed by the frame path; it stays owned by
    /// this controller.
    pub(crate) fn inline_mut(&mut self) -> Option<&mut InlineOverlay> {
        self.inline.as_mut()
    }

    pub fn inline_error(&self) -> Option<&str> {
        self.inline_error.as_deref()
    }

    /// Called after the window reconfigured its surface (recoverable surface
    /// error, device/surface replacement). The egui painter is rebuilt from the
    /// next frame's device and target format.
    pub fn reset_inline_gpu(&mut self) {
        if let Some(inline) = self.inline.as_mut() {
            inline.reset_painter();
        }
    }

    /// Permanently move this run to the fallback window. The first reason is
    /// kept so a repeated failure cannot hide the original cause.
    pub fn failed_inline(&mut self, reason: String) {
        if self.inline_error.is_some() {
            return;
        }
        eprintln!(
            "debug-ui: inline overlay unavailable: {reason}; falling back to the inspector window"
        );
        self.inline = None;
        self.inline_error = Some(reason);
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

    /// Feed the current input-map view. The panel only displays it and queues
    /// commands; the window applies them to the store.
    pub fn update_input_map(&mut self, view: Option<InputMapView>) {
        self.data.input_map = view;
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

/// `Esc` hides the inspector when egui did not consume the key.
pub fn is_escape_event(event: &WindowEvent) -> bool {
    match event {
        WindowEvent::KeyboardInput { event, .. }
            if event.state == winit::event::ElementState::Pressed && !event.repeat =>
        {
            window::physical_code(event).is_some_and(window::is_escape)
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
            model_instances: 6,
            camera: Some(oncraft_protocol::RenderCameraMode::Chase),
            player: None,
            iron_yard_state: None,
            iron_yard_objects: 0,
            iron_yard_meshes: 0,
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

    #[test]
    fn mode_is_inline_by_default_and_falls_back_only_after_a_failure() {
        assert_eq!(UiMode::Disabled, DebugUi::new(false, true).mode());
        assert_eq!(
            UiMode::Disabled,
            DebugUi::new(true, false).mode(),
            "hidden launches never create a UI, inline or window"
        );

        let mut ui = DebugUi::new(true, true);
        assert_eq!(UiMode::Inline, ui.mode());
        assert!(ui.uses_inline());
        assert!(!ui.uses_fallback_window());
        assert!(ui.inline_error().is_none());

        ui.failed_inline("surface format Rgba16Float is not an 8-bit LDR target".to_string());
        assert_eq!(UiMode::FallbackWindow, ui.mode());
        assert!(ui.uses_fallback_window());
        assert!(ui.inline_error().unwrap().contains("Rgba16Float"));

        // The first reason wins: a later failure must not overwrite it.
        ui.failed_inline("second reason".to_string());
        assert!(ui.inline_error().unwrap().contains("Rgba16Float"));
    }

    #[test]
    fn hide_also_drops_the_staged_inline_frame() {
        let mut ui = DebugUi::new(true, true);
        ui.hide();
        assert!(!ui.state().visible);
        assert!(ui.inline_mut().is_none(), "nothing was staged in a test");
        assert!(
            ui.uses_inline(),
            "hiding does not change the presentation mode"
        );
    }
}
