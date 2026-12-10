//! Panels and the second-window fallback presenter.
//!
//! The default inspector is composited into the main window by
//! `debug_ui/inline.rs`; this module owns the shared panel drawing plus the
//! fallback `DebugWindow` used only when the inline pass cannot be created.
//! Both presenters read the same [`DebugData`] and mutate the same
//! [`super::DebugUiState`], so hot reload, panel toggles and the file dialog
//! behave identically in either mode.
//!
//! The fallback keeps its own winit window with its own `egui-wgpu` surface and
//! device. See `docs/DEBUG-UI.md` for the trade-off.

use std::sync::Arc;

use egui::{
    Align, Button, CollapsingHeader, Context, Grid, Layout, Panel, RichText, ScrollArea, Ui,
};
use winit::dpi::{LogicalSize, PhysicalSize};
use winit::event::WindowEvent;
use winit::event_loop::ActiveEventLoop;
use winit::keyboard::{KeyCode, PhysicalKey};
use winit::window::{Window, WindowId};

use super::state::{ConnectionInfo, FrameMetrics, RendererInfo, SnapshotInfo, DEBUG_TOGGLE_KEY};
use crate::input_map::{InputMapCommand, InputMapView};

/// Default size of the inspector window, in logical points.
const DEBUG_WINDOW_SIZE: LogicalSize<f64> = LogicalSize::new(420.0, 680.0);

/// Everything the panels display for one frame.
#[derive(Debug, Clone, Default)]
pub struct DebugData {
    pub frame: FrameMetrics,
    pub renderer: RendererInfo,
    pub snapshot: Option<SnapshotInfo>,
    pub connection: ConnectionInfo,
    pub input_map: Option<InputMapView>,
}

pub struct DebugWindow {
    window: Arc<Window>,
    context: Context,
    state: egui_winit::State,
    painter: egui_wgpu::winit::Painter,
    size: [u32; 2],
    pixels_per_point: f32,
}

impl DebugWindow {
    pub(crate) fn new(event_loop: &ActiveEventLoop) -> Result<Self, String> {
        let attributes = Window::default_attributes()
            .with_title("OnCraft — debug UI")
            .with_inner_size(DEBUG_WINDOW_SIZE)
            .with_min_inner_size(LogicalSize::new(320.0, 240.0))
            .with_resizable(true)
            .with_active(false)
            .with_visible(true);
        let window = Arc::new(
            event_loop
                .create_window(attributes)
                .map_err(|error| format!("cannot create debug window: {error}"))?,
        );
        let size = window.inner_size();
        let pixels_per_point = window.scale_factor() as f32;
        let context = Context::default();
        configure_style(&context);
        let state = egui_winit::State::new(
            context.clone(),
            egui::ViewportId::ROOT,
            window.as_ref(),
            Some(pixels_per_point),
            window.theme(),
            Some(2048),
        );

        let configuration = egui_wgpu::WgpuConfiguration {
            wgpu_setup: egui_wgpu::WgpuSetup::from_display_handle(
                event_loop.owned_display_handle(),
            ),
            ..egui_wgpu::WgpuConfiguration::default()
        };
        let mut painter = pollster::block_on(egui_wgpu::winit::Painter::new(
            context.clone(),
            configuration,
            false,
            egui_wgpu::RendererOptions::default(),
        ));
        pollster::block_on(painter.set_window(egui::ViewportId::ROOT, Some(window.clone())))
            .map_err(|error| format!("cannot create debug UI surface: {error}"))?;

        Ok(Self {
            window,
            context,
            state,
            painter,
            size: [size.width.max(1), size.height.max(1)],
            pixels_per_point,
        })
    }

    pub(crate) fn window_id(&self) -> WindowId {
        self.window.id()
    }

    pub(crate) fn set_visible(&self, visible: bool) {
        self.window.set_visible(visible);
        if visible {
            self.window.request_redraw();
        }
    }

    pub(crate) fn request_redraw(&self) {
        self.window.request_redraw();
    }

    pub(crate) fn resize(&mut self, size: PhysicalSize<u32>) {
        let width = size.width.max(1);
        let height = size.height.max(1);
        if width == 0 || height == 0 {
            return;
        }
        self.size = [width, height];
        if let (Some(width), Some(height)) = (
            std::num::NonZeroU32::new(width),
            std::num::NonZeroU32::new(height),
        ) {
            self.painter
                .on_window_resized(egui::ViewportId::ROOT, width, height);
        }
    }

    pub(crate) fn set_pixels_per_point(&mut self, scale: f64) {
        self.pixels_per_point = scale as f32;
        self.context.set_pixels_per_point(self.pixels_per_point);
    }

    /// Forward one winit event to egui. Returns true when egui consumed it.
    /// The debug window has no gameplay handler, so consumed events are simply
    /// not forwarded anywhere else.
    pub(crate) fn on_window_event(&mut self, event: &WindowEvent) -> bool {
        match event {
            WindowEvent::Resized(size) => self.resize(*size),
            WindowEvent::ScaleFactorChanged { scale_factor, .. } => {
                self.set_pixels_per_point(*scale_factor);
            }
            _ => {}
        }
        self.state.on_window_event(&self.window, event).consumed
    }

    /// Draw one frame. Zero-sized/minimized windows skip the paint instead of
    /// configuring a zero-width surface.
    pub(crate) fn render(&mut self, ui_state: &mut super::DebugUiState, data: &DebugData) {
        if self.size[0] == 0 || self.size[1] == 0 {
            return;
        }
        let raw_input = self.state.take_egui_input(&self.window);
        let output = self
            .context
            .run_ui(raw_input, |ui| draw_panels(ui, ui_state, data));
        self.state
            .handle_platform_output(&self.window, output.platform_output);
        let clipped = self
            .context
            .tessellate(output.shapes, output.pixels_per_point);
        let mut textures = output.textures_delta;
        self.painter.paint_and_update_textures(
            egui::ViewportId::ROOT,
            output.pixels_per_point,
            [0.02, 0.02, 0.03, 1.0],
            &clipped,
            &mut textures,
            Vec::new(),
            &self.window,
        );
    }
}

pub(crate) fn configure_style(context: &Context) {
    context.set_theme(egui::ThemePreference::Dark);
    context.style_mut_of(egui::Theme::Dark, |style| {
        style.visuals = egui::Visuals::dark();
        style.visuals.panel_fill = egui::Color32::from_rgb(18, 20, 26);
        style.spacing.item_spacing = egui::vec2(6.0, 4.0);
    });
}

pub(crate) fn draw_panels(root: &mut Ui, ui_state: &mut super::DebugUiState, data: &DebugData) {
    Panel::left("oncraft_debug_panel")
        .resizable(true)
        .default_size(400.0)
        .show(root, |ui| {
            ScrollArea::vertical()
                .auto_shrink([false, false])
                .show(ui, |ui| {
                    header(ui, ui_state, data);
                    ui.separator();
                    for panel in super::DebugPanel::ALL {
                        if !ui_state.panels.is_visible(panel) {
                            continue;
                        }
                        CollapsingHeader::new(panel.title())
                            .default_open(true)
                            .show(ui, |ui| match panel {
                                super::DebugPanel::Performance => performance_panel(ui, data),
                                super::DebugPanel::Snapshot => {
                                    snapshot_panel(ui, ui_state, data);
                                }
                                super::DebugPanel::Connection => connection_panel(ui, data),
                                super::DebugPanel::Controls => controls_panel(ui, ui_state, data),
                                super::DebugPanel::InputMap => {
                                    input_map_panel(ui, ui_state, data);
                                }
                            });
                    }
                });
        });
}

fn header(ui: &mut Ui, ui_state: &mut super::DebugUiState, data: &DebugData) {
    ui.horizontal(|ui| {
        ui.heading("OnCraft debug");
        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
            if ui
                .button("×")
                .on_hover_text(format!("Hide the overlay ({DEBUG_TOGGLE_KEY})"))
                .clicked()
            {
                ui_state.visible = false;
            }
        });
    });
    ui.label(
        RichText::new(format!(
            "{} · frame {} · {}",
            data.frame.fps_label(),
            data.frame.frames,
            data.frame.frame_time_label()
        ))
        .monospace(),
    );
    ui.label(
        RichText::new(format!("[{DEBUG_TOGGLE_KEY}] toggle · Esc hide"))
            .small()
            .weak(),
    );
    ui.horizontal_wrapped(|ui| {
        for panel in super::DebugPanel::ALL {
            let mut visible = ui_state.panels.is_visible(panel);
            if ui.checkbox(&mut visible, panel.title()).changed() {
                ui_state.panels.set(panel, visible);
            }
        }
    });
}

fn performance_panel(ui: &mut Ui, data: &DebugData) {
    Grid::new("oncraft_debug_performance")
        .num_columns(2)
        .striped(true)
        .show(ui, |ui| {
            row(ui, "FPS", &data.frame.fps_label());
            row(ui, "frame time", &data.frame.frame_time_label());
            row(ui, "frames", &data.frame.frames.to_string());
            row(ui, "CPU submit", &data.frame.cpu_label());
            row(ui, "GPU frame", &data.frame.gpu_label());
            row(ui, "backend", &data.renderer.backend_label());
            row(ui, "surface", &data.renderer.size_label());
            row(ui, "renderer frame", &data.renderer.frame_index.to_string());
            row(
                ui,
                "GPU timestamps",
                if data.renderer.gpu_timers {
                    "available"
                } else {
                    "unavailable"
                },
            );
            row(ui, "FXAA pixels", &data.frame.fxaa_pixels.to_string());
            row(ui, "TAA pixels", &data.frame.taa_pixels.to_string());
            row(ui, "particles", &data.frame.particles_drawn.to_string());
            row(
                ui,
                "motion vectors",
                &data.frame.motion_vectors_pixels.to_string(),
            );
        });

    if !data.frame.gpu_pass_ms.is_empty() {
        CollapsingHeader::new("GPU passes")
            .default_open(false)
            .show(ui, |ui| {
                Grid::new("oncraft_debug_gpu_passes")
                    .num_columns(2)
                    .striped(true)
                    .show(ui, |ui| {
                        for (pass, ms) in &data.frame.gpu_pass_ms {
                            row(ui, pass, &format!("{ms:.3} ms"));
                        }
                    });
            });
    }
}

fn snapshot_panel(ui: &mut Ui, ui_state: &super::DebugUiState, data: &DebugData) {
    match &data.snapshot {
        Some(info) => {
            ui.label(RichText::new("live snapshot").strong());
            snapshot_grid(ui, "oncraft_debug_live_snapshot", info);
        }
        None => {
            ui.label(RichText::new("no snapshot received").weak());
        }
    }

    if let Some(scene) = &ui_state.loaded {
        ui.separator();
        ui.label(RichText::new("inspecting file").strong());
        ui.label(RichText::new(scene.path.display().to_string()).monospace());
        snapshot_grid(ui, "oncraft_debug_file_snapshot", &scene.info);
        ui.label(format!("reloads: {}", scene.reloads));
    }
    if let Some(error) = &ui_state.last_scene_error {
        ui.colored_label(egui::Color32::from_rgb(240, 120, 100), error);
    }
}

fn snapshot_grid(ui: &mut Ui, id: &str, info: &SnapshotInfo) {
    Grid::new(id).num_columns(2).striped(true).show(ui, |ui| {
        for (key, value) in info.rows() {
            row(ui, &key, &value);
        }
    });
}

fn connection_panel(ui: &mut Ui, data: &DebugData) {
    Grid::new("oncraft_debug_connection")
        .num_columns(2)
        .striped(true)
        .show(ui, |ui| {
            row(ui, "status", data.connection.status_label());
            row(ui, "endpoint", &data.connection.endpoint_label());
            row(ui, "generation", &data.connection.generation.to_string());
            row(ui, "received", &data.connection.received.to_string());
            row(ui, "last error", &data.connection.error_label());
        });
}

fn controls_panel(ui: &mut Ui, ui_state: &mut super::DebugUiState, data: &DebugData) {
    ui.horizontal(|ui| {
        if ui
            .add(Button::new("Open scene JSON…"))
            .on_hover_text("Inspect a snapshot file without applying it to the session")
            .clicked()
        {
            open_file_dialog(ui_state);
        }
        let reload = ui.add_enabled(ui_state.has_loaded_scene(), Button::new("Reload last file"));
        if reload.clicked() {
            if let Err(error) = ui_state.reload() {
                ui_state.last_scene_error = Some(error);
            }
        }
    });
    if ui
        .add(Button::new("Clear overlay"))
        .on_hover_text("Hide the UI and forget the opened file")
        .clicked()
    {
        ui_state.clear();
    }

    ui.separator();
    if let Some(scene) = &ui_state.loaded {
        ui.label(format!("watching: {}", scene.path.display()));
    } else {
        ui.label(RichText::new("no file watched").weak());
    }
    ui.label(format!("watch status: {}", ui_state.watch.label()));
    ui.label(
        RichText::new(
            "File changes only refresh the inspector copy; the running scene is untouched.",
        )
        .small()
        .weak(),
    );

    ui.separator();
    ui.label(RichText::new("Read-only").strong());
    ui.label(
        RichText::new(
            "Renderer options (FXAA, TAA, particles, CSM) have no safe runtime setter in the public renderer API, so the inspector only reports the values that were actually rendered.",
        )
        .small()
        .weak(),
    );
    if data.snapshot.is_none() {
        ui.label(
            RichText::new("Waiting for the first snapshot from the bridge.")
                .small()
                .weak(),
        );
    }
}

/// Input Map panel: lists actions and their bindings, arms a rebind capture
/// and asks the window to reload the file. It queues intents only; the window
/// owns the store, the resolver and the atomic save.
fn input_map_panel(ui: &mut Ui, ui_state: &mut super::DebugUiState, data: &DebugData) {
    let Some(view) = &data.input_map else {
        ui.label(RichText::new("input map unavailable").weak());
        return;
    };

    ui.label(RichText::new(&view.path).monospace());
    ui.label(format!("source: {}", view.source));
    if view.gamepad_connected {
        ui.label(
            RichText::new(format!(
                "gamepad: {}",
                view.gamepad_name.as_deref().unwrap_or("connected")
            ))
            .monospace(),
        );
    } else {
        ui.label(RichText::new("gamepad: not connected (keyboard-only)").weak());
    }
    if !view.gamepad_controls.is_empty() {
        ui.label(
            RichText::new(format!(
                "gamepad state: {}",
                view.gamepad_controls.join(", ")
            ))
            .monospace()
            .small(),
        );
    }
    if let Some(message) = &view.message {
        ui.label(RichText::new(message).small());
    }
    if let Some(error) = &view.error {
        ui.colored_label(egui::Color32::from_rgb(240, 120, 100), error);
    }
    for warning in &view.warnings {
        ui.colored_label(egui::Color32::from_rgb(220, 190, 90), warning);
    }

    ui.horizontal(|ui| {
        if ui
            .add(Button::new("Reload from disk"))
            .on_hover_text("Re-read the JSON; an invalid file keeps the active map")
            .clicked()
        {
            ui_state.queue_input_map(InputMapCommand::Reload);
        }
        if view.pending_rebind.is_some() {
            if ui.button("Cancel capture").clicked() {
                ui_state.queue_input_map(InputMapCommand::CancelRebind);
            }
            ui.label(RichText::new("press the new key…").strong());
        }
    });

    ui.separator();
    Grid::new("oncraft_debug_input_map")
        .num_columns(3)
        .striped(true)
        .show(ui, |ui| {
            for action in &view.actions {
                ui.label(RichText::new(&action.id).monospace());
                let bindings = if action.bindings.is_empty() {
                    "—".to_string()
                } else {
                    action.bindings.join(", ")
                };
                let colour = if action.is_down {
                    egui::Color32::from_rgb(130, 220, 140)
                } else {
                    egui::Color32::GRAY
                };
                ui.label(RichText::new(bindings).monospace().color(colour));
                let capturing = view.pending_rebind.as_deref() == Some(action.id.as_str());
                let label = if capturing {
                    "press a key…"
                } else {
                    "Rebind"
                };
                if ui
                    .add_enabled(!capturing, Button::new(label))
                    .on_hover_text("Capture the next key and save the map")
                    .clicked()
                {
                    ui_state.queue_input_map(InputMapCommand::BeginRebind(action.id.clone()));
                }
                ui.end_row();
            }
        });

    ui.label(
        RichText::new(
            "F1 toggles this panel before the input map, so it cannot be rebound. Keyboard and gamepad bindings drive the vehicle; rebind capture is keyboard-only. Mouse bindings are parsed but inactive.",
        )
        .small()
        .weak(),
    );
}

fn open_file_dialog(ui_state: &mut super::DebugUiState) {
    let mut dialog = rfd::FileDialog::new()
        .set_title("Open snapshot JSON")
        .add_filter("Snapshot JSON", &["json"]);
    if let Some(scene) = &ui_state.loaded {
        if let Some(directory) = scene.path.parent() {
            dialog = dialog.set_directory(directory);
        }
    }
    let Some(path) = dialog.pick_file() else {
        return;
    };
    if let Err(error) = ui_state.load_path(&path) {
        ui_state.last_scene_error = Some(error);
        ui_state.watch = super::WatchStatus::Off;
    }
}

fn row(ui: &mut Ui, key: &str, value: &str) {
    ui.label(key);
    ui.label(RichText::new(value).monospace());
    ui.end_row();
}

/// F1 is the only key the debug controller claims unconditionally.
pub(crate) fn is_toggle_key(code: KeyCode) -> bool {
    code == KeyCode::F1
}

pub(crate) fn is_escape(code: KeyCode) -> bool {
    code == KeyCode::Escape
}

/// Read a physical key from a winit key event without depending on the main
/// input layout.
pub(crate) fn physical_code(event: &winit::event::KeyEvent) -> Option<KeyCode> {
    match event.physical_key {
        PhysicalKey::Code(code) => Some(code),
        PhysicalKey::Unidentified(_) => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_f1_is_the_global_toggle() {
        assert!(is_toggle_key(KeyCode::F1));
        assert!(!is_toggle_key(KeyCode::Escape));
        assert!(is_escape(KeyCode::Escape));
    }

    #[test]
    fn debug_data_defaults_do_not_invent_a_snapshot() {
        let data = DebugData::default();
        assert!(data.snapshot.is_none());
        assert!(data.input_map.is_none());
        assert_eq!("reconnecting", data.connection.status_label());
        assert_eq!("none", data.renderer.backend);
        assert_eq!("n/a (no timestamps)", data.frame.gpu_label());
    }
}
