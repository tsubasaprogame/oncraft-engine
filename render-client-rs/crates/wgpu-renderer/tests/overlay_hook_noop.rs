//! NOOP-проверки узкого inline-overlay хука рендерера.
//!
//! NOOP-бэкенд не рисует пиксели, но прогоняет wgpu-core validation: колбэк,
//! его render pass и порядок команд проверяются без GPU-устройства.

use oncraft_client_core::{CameraView, PreparedFrame, ViewDescription};
use oncraft_wgpu_renderer::{OverlayCallback, OverlayTarget, RendererOptions, WgpuRenderer};

/// Format of the headless `frame-color` target.
const TARGET_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8UnormSrgb;

fn empty_frame() -> PreparedFrame {
    PreparedFrame::default()
}

fn view(width: u32, height: u32) -> ViewDescription {
    let mut view = ViewDescription::new(CameraView::default(), width, height);
    view.elapsed_seconds = 0.5;
    view
}

fn headless(width: u32, height: u32) -> WgpuRenderer {
    WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), width, height)
        .expect("noop renderer")
}

/// An empty pass with `LoadOp::Load` is the minimum an overlay must be able to
/// encode: it proves the hook hands over a usable encoder and final target
/// without letting the caller clear the tonemapped scene.
fn encode_empty_pass(target: OverlayTarget<'_>) {
    let pass = target
        .encoder
        .begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("test-overlay"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: target.target,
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
    drop(pass);
}

#[test]
fn overlay_callback_runs_once_per_frame_and_never_when_none() {
    let mut renderer = headless(160, 120);
    let calls = std::cell::Cell::new(0u32);
    let mut sizes = Vec::new();
    let mut overlay = |target: OverlayTarget<'_>| {
        calls.set(calls.get() + 1);
        sizes.push([target.width, target.height]);
        encode_empty_pass(target);
    };

    let none: Option<OverlayCallback<'_>> = None;
    renderer
        .render_with_presentation_and_pbr_and_skinned_and_overlay(
            &empty_frame(),
            &view(160, 120),
            None,
            None,
            None,
            none,
        )
        .expect("frame without an overlay");
    assert_eq!(0, calls.get(), "no callback may run when the hook is None");

    for expected in 1..=3u32 {
        renderer
            .render_with_presentation_and_pbr_and_skinned_and_overlay(
                &empty_frame(),
                &view(160, 120),
                None,
                None,
                None,
                Some(&mut overlay),
            )
            .expect("frame with an overlay");
        assert_eq!(expected, calls.get(), "exactly one callback per frame");
    }
    assert_eq!(vec![[160, 120]; 3], sizes);
}

#[test]
fn an_empty_overlay_pass_does_not_change_the_rendered_pixels() {
    let mut renderer = headless(96, 64);

    renderer
        .render_with_presentation_and_pbr_and_skinned_and_overlay(
            &empty_frame(),
            &view(96, 64),
            None,
            None,
            None,
            None,
        )
        .expect("baseline frame");
    let (_, _, baseline) = renderer.read_offscreen_rgba().expect("baseline pixels");

    let calls = std::cell::Cell::new(0u32);
    let mut overlay = |target: OverlayTarget<'_>| {
        calls.set(calls.get() + 1);
        encode_empty_pass(target);
    };
    renderer
        .render_with_presentation_and_pbr_and_skinned_and_overlay(
            &empty_frame(),
            &view(96, 64),
            None,
            None,
            None,
            Some(&mut overlay),
        )
        .expect("frame with an overlay");
    let (_, _, overlay_pixels) = renderer.read_offscreen_rgba().expect("overlay pixels");

    assert_eq!(1, calls.get());
    assert_eq!(
        baseline, overlay_pixels,
        "Load/Store overlay pass must leave the frame identical"
    );
}

#[test]
fn overlay_target_reports_the_renderer_target_format_and_extent() {
    let mut renderer = headless(80, 50);
    assert_eq!(TARGET_FORMAT, renderer.target_format());

    let mut seen: Option<([u32; 2], wgpu::TextureFormat)> = None;
    let mut overlay = |target: OverlayTarget<'_>| {
        seen = Some(([target.width, target.height], target.format));
    };
    renderer
        .render_with_presentation_and_pbr_and_skinned_and_overlay(
            &empty_frame(),
            &view(80, 50),
            None,
            None,
            None,
            Some(&mut overlay),
        )
        .expect("frame with an overlay");

    assert_eq!(
        Some(([80, 50], TARGET_FORMAT)),
        seen,
        "the hook must see the same LDR target the frame was resolved into"
    );
}
