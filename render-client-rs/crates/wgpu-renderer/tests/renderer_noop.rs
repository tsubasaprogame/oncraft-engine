//! End-to-end проверка рендерера на NOOP-бэкенде.
//!
//! NOOP не создаёт GPU-устройство, но прогоняет wgpu-core validation:
//! шейдеры, layouts, пайплайны, привязки и render pass. Это единственный
//! способ проверить весь путь на хосте, где создание D3D12 device запрещено.
//! Пиксели здесь не проверяются: их проверка — GPU-приёмка в песочнице.

use oncraft_client_core::{CameraView, PreparedFrame, PreparedShip, ViewDescription};
use oncraft_wgpu_renderer::{RenderError, RendererOptions, WgpuRenderer};

fn ship(id: &str, x: f32, y: f32, player: bool) -> PreparedShip {
    PreparedShip {
        id: id.to_string(),
        x,
        y,
        heading: 0.5,
        model_id: "mk1".to_string(),
        player,
    }
}

fn frame(ships: Vec<PreparedShip>) -> PreparedFrame {
    PreparedFrame {
        visible: ships,
        culled: 0,
    }
}

fn view(width: u32, height: u32) -> ViewDescription {
    let mut view = ViewDescription::new(CameraView::default(), width, height);
    view.elapsed_seconds = 1.5;
    view
}

#[test]
fn noop_renderer_draws_empty_and_populated_frames() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");

    let empty = renderer
        .render(&frame(vec![]), &view(320, 200))
        .expect("empty frame");
    assert!(empty.cpu_submit_ms >= 0.0);
    // GPU-метрик нет: отсутствие не подменяется нулём.
    assert!(empty.gpu_pass_ms.is_empty());

    let populated = renderer
        .render(
            &frame(vec![
                ship("player", 0.0, 0.0, true),
                ship("npc", 100.0, 40.0, false),
            ]),
            &view(320, 200),
        )
        .expect("populated frame");
    assert!(populated.cpu_submit_ms >= 0.0);
    assert_eq!(2, renderer.frame_index());
}

#[test]
fn noop_renderer_survives_resize_and_growth() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 64, 64)
        .expect("noop renderer");

    // Больше, чем начальная ёмкость инстансного буфера (64).
    let ships: Vec<PreparedShip> = (0..200)
        .map(|index| ship(&format!("npc-{index}"), index as f32, 0.0, false))
        .collect();
    let mut view = view(64, 64);
    view.render_size = [800, 600];
    view.display_size = [800, 600];
    renderer
        .render(&frame(ships), &view)
        .expect("render after implicit resize");
    assert_eq!([800, 600], renderer.size());

    renderer.resize(1024, 768).expect("explicit resize");
    assert_eq!([1024, 768], renderer.size());
}

#[test]
fn zero_size_target_is_an_error_not_a_panic() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 100, 100)
        .expect("noop renderer");
    match renderer.resize(0, 100) {
        Err(RenderError::ZeroSize) => {}
        other => panic!("expected ZeroSize, got {other:?}"),
    }
}

#[test]
fn shutdown_is_idempotent_and_stops_rendering() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 100, 100)
        .expect("noop renderer");
    renderer.shutdown();
    assert!(renderer.is_shut_down());
    renderer.shutdown();
    assert!(renderer.is_shut_down());
    match renderer.render(&frame(vec![]), &view(100, 100)) {
        Err(RenderError::Shutdown) => {}
        other => panic!("expected Shutdown, got {other:?}"),
    }
}

#[test]
fn noop_adapter_reports_conservative_capabilities() {
    let renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 100, 100)
        .expect("noop renderer");
    let choice = renderer.adapter_choice();
    assert_eq!(wgpu::Backend::Noop, choice.backend);
    assert!(choice.capabilities.instancing);
    assert!(
        !choice.capabilities.occlusion,
        "occlusion is not promised before a proven HZB path"
    );
    assert!(
        !choice.capabilities.gpu_timestamps,
        "noop exposes no timestamp queries; the capability must stay false"
    );
}
