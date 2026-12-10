//! In-surface egui overlay for the main wgpu window.
//!
//! The renderer owns its device, queue and swapchain, so this module never
//! touches them directly. It runs the egui pass through the narrow
//! [`oncraft_wgpu_renderer::OverlayTarget`] callback, which the renderer invokes
//! after every scene/post pass and before its single `Queue::submit`.
//!
//! Everything that is not "run egui and paint it" lives elsewhere:
//! * panels and state are shared with the second-window fallback
//!   (`debug_ui/window.rs`, `debug_ui/state.rs`);
//! * the decision to fall back is taken in `debug_ui/mod.rs`.
//!
//! The overlay only reads state and returns nothing: it cannot mutate the
//! scene, the bridge, the frame plan or the render contract.

use egui::Context;
use oncraft_wgpu_renderer::OverlayTarget;
use winit::event::WindowEvent;
use winit::window::Window;

use super::window::{configure_style, draw_panels, DebugData};
use super::DebugUiState;

/// Formats the overlay pipeline can be built for.
///
/// The renderer's final target is always LDR (`surface` format or
/// `Rgba8UnormSrgb` headless). egui-wgpu handles both the storage-sRGB and the
/// plain 8-bit flavours; anything else (16-bit, HDR) would silently produce
/// wrong colours, so the caller falls back to the inspector window instead.
pub(crate) fn inline_format_supported(format: wgpu::TextureFormat) -> bool {
    matches!(
        format,
        wgpu::TextureFormat::Rgba8Unorm
            | wgpu::TextureFormat::Rgba8UnormSrgb
            | wgpu::TextureFormat::Bgra8Unorm
            | wgpu::TextureFormat::Bgra8UnormSrgb
    )
}

/// One tessellated egui frame waiting for the renderer hook.
struct PendingFrame {
    paint_jobs: Vec<egui::ClippedPrimitive>,
    textures_delta: egui::TexturesDelta,
    screen: egui_wgpu::ScreenDescriptor,
}

/// egui context, winit input bridge and wgpu painter for the main window.
pub(crate) struct InlineOverlay {
    context: Context,
    state: egui_winit::State,
    painter: Option<egui_wgpu::Renderer>,
    /// Target format the current `painter` was built for.
    format: wgpu::TextureFormat,
    pending: Option<PendingFrame>,
    size: [u32; 2],
    pixels_per_point: f32,
}

impl InlineOverlay {
    pub(crate) fn new(window: &Window) -> Result<Self, String> {
        let context = Context::default();
        configure_style(&context);
        let pixels_per_point = window.scale_factor() as f32;
        context.set_pixels_per_point(pixels_per_point);
        let state = egui_winit::State::new(
            context.clone(),
            egui::ViewportId::ROOT,
            window,
            Some(pixels_per_point),
            window.theme(),
            Some(2048),
        );
        let size = window.inner_size();
        Ok(Self {
            context,
            state,
            painter: None,
            format: wgpu::TextureFormat::Rgba8UnormSrgb,
            pending: None,
            size: [size.width.max(1), size.height.max(1)],
            pixels_per_point,
        })
    }

    /// Forward one main-window event to egui. Returns true when egui consumed
    /// it; the caller then keeps the event away from vehicle/HUD input.
    pub(crate) fn on_window_event(&mut self, window: &Window, event: &WindowEvent) -> bool {
        self.state.on_window_event(window, event).consumed
    }

    /// Drop the pending frame so a hidden overlay records no pass at all.
    pub(crate) fn clear_frame(&mut self) {
        self.pending = None;
    }

    /// Forget the GPU painter after a surface/device reconfigure. The painter is
    /// rebuilt lazily from the next hook call, so it can never keep pipelines or
    /// textures that belonged to a lost device or a replaced attachment.
    pub(crate) fn reset_painter(&mut self) {
        self.pending = None;
        self.painter = None;
    }

    /// Run the egui UI for this frame and tessellate it.
    ///
    /// Zero-sized (minimized) windows produce no frame instead of a zero-width
    /// pass. Scale changes are applied to the context before the raw input is
    /// taken, so pointer positions and the screen rect use the same value.
    pub(crate) fn run(
        &mut self,
        window: &Window,
        size: [u32; 2],
        target_format: wgpu::TextureFormat,
        ui_state: &mut DebugUiState,
        data: &DebugData,
    ) {
        self.size = size;
        let scale = window.scale_factor() as f32;
        if (scale - self.pixels_per_point).abs() > f32::EPSILON {
            self.pixels_per_point = scale;
            self.context.set_pixels_per_point(scale);
        }
        if target_format != self.format {
            // The format is fixed per surface, but a recreated surface may
            // differ; the pipeline must be rebuilt for the new attachment.
            self.format = target_format;
            self.painter = None;
        }
        if size[0] == 0 || size[1] == 0 {
            self.pending = None;
            return;
        }
        let raw_input = self.state.take_egui_input(window);
        let output = self
            .context
            .run_ui(raw_input, |ui| draw_panels(ui, ui_state, data));
        self.state
            .handle_platform_output(window, output.platform_output);
        let pixels_per_point = output.pixels_per_point;
        let paint_jobs = self.context.tessellate(output.shapes, pixels_per_point);
        self.pending = Some(PendingFrame {
            paint_jobs,
            textures_delta: output.textures_delta,
            screen: egui_wgpu::ScreenDescriptor {
                size_in_pixels: self.size,
                pixels_per_point,
            },
        });
    }

    /// Paint the pending frame into the renderer's final target.
    ///
    /// Called from inside the renderer hook: `LoadOp::Load` keeps the
    /// tonemapped scene and the glyph HUD, no depth attachment is bound, and
    /// the encoder is not submitted here.
    pub(crate) fn paint(&mut self, frame: OverlayTarget<'_>) {
        let Some(pending) = self.pending.take() else {
            return;
        };
        if !inline_format_supported(frame.format) {
            self.painter = None;
            return;
        }
        let format = frame.format;
        if self.painter.is_none() || format != self.format {
            self.format = format;
            self.painter = Some(egui_wgpu::Renderer::new(
                frame.device,
                format,
                egui_wgpu::RendererOptions::default(),
            ));
        }
        let Some(painter) = self.painter.as_mut() else {
            return;
        };

        for (id, deltas) in &pending.textures_delta.set {
            for delta in deltas {
                painter.update_texture(frame.device, frame.queue, *id, delta);
            }
        }
        // egui returns preparation buffers for custom paint callbacks. The
        // inspector registers none, so the list is normally empty; if a future
        // panel adds one, submit it before the frame that consumes it.
        let callbacks = painter.update_buffers(
            frame.device,
            frame.queue,
            frame.encoder,
            &pending.paint_jobs,
            &pending.screen,
        );
        if !callbacks.is_empty() {
            frame.queue.submit(callbacks);
        }

        let pass = frame
            .encoder
            .begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("oncraft-egui-overlay"),
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: frame.target,
                    depth_slice: None,
                    resolve_target: None,
                    ops: wgpu::Operations {
                        load: wgpu::LoadOp::Load,
                        store: wgpu::StoreOp::Store,
                    },
                })],
                depth_stencil_attachment: None,
                ..Default::default()
            });
        let mut pass = pass.forget_lifetime();
        painter.render(&mut pass, &pending.paint_jobs, &pending.screen);
        drop(pass);

        for id in &pending.textures_delta.free {
            painter.free_texture(id);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_ldr_eight_bit_targets_support_the_inline_overlay() {
        assert!(inline_format_supported(wgpu::TextureFormat::Bgra8UnormSrgb));
        assert!(inline_format_supported(wgpu::TextureFormat::Rgba8UnormSrgb));
        assert!(inline_format_supported(wgpu::TextureFormat::Bgra8Unorm));
        assert!(!inline_format_supported(wgpu::TextureFormat::Rgba16Float));
        assert!(!inline_format_supported(wgpu::TextureFormat::Rgba32Float));
    }

    #[test]
    fn renderer_target_format_helper_is_reexported() {
        // Compile-time guard: the native overlay only needs an immutable
        // getter, not access to renderer internals.
        use oncraft_wgpu_renderer::WgpuRenderer;
        fn _assert(_: fn(&WgpuRenderer) -> wgpu::TextureFormat) {}
        _assert(WgpuRenderer::target_format);
    }
}
