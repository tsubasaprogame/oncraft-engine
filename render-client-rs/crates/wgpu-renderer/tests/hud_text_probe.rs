//! GPU-проверка: текст HUD доходит до кадра, а не остаётся только панелями.
//!
//! `#[ignore]`: создаёт устройство Vulkan (на хосте разрешён, DX12 — нет).
//! Запуск:
//! `cargo test -p oncraft-wgpu-renderer --test hud_text_probe -- --ignored --nocapture`

use std::path::PathBuf;

use oncraft_client_core::{
    CameraView, PreparedFrame, PresentationModel, ViewDescription, BASE_CAMERA_DISTANCE,
};
use oncraft_protocol::{decode_server_line, RenderServerMessage};
use oncraft_wgpu_renderer::{NativeBackend, RendererOptions, WgpuRenderer};

const WIDTH: u32 = 1600;
const HEIGHT: u32 = 900;

#[test]
#[ignore]
fn hud_text_reaches_the_frame() {
    for fixture in ["snapshot-v1.json", "demo-scene-v1.json"] {
        let bright = bright_hud_text(fixture);
        println!("{fixture}: bright HUD-text pixels in the top bar: {bright}");
        assert!(
            bright > 50,
            "{fixture}: HUD text did not reach the frame: {bright} bright pixels"
        );
    }
}

#[test]
#[ignore]
fn ship_screen_offscreen_capture() {
    let resources =
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../render-lwjgl/src/main/resources");
    let mut renderer = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: Some(resources.join("models")),
            sky_dir: Some(resources.join("render/layered")),
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    )
    .expect("Vulkan headless renderer");
    let fixture = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/snapshot-v1.json");
    let line = std::fs::read_to_string(fixture).unwrap();
    let snapshot = match decode_server_line(line.trim_end()).unwrap() {
        RenderServerMessage::Snapshot(snapshot) => snapshot,
        other => panic!("fixture must be a snapshot, got {other:?}"),
    };
    let state = oncraft_client_core::SnapshotState::from_full(snapshot);
    let mut presentation = PresentationModel::from_state(&state);
    presentation.ship_screen_open = true;
    presentation.selected_slot = presentation.modules.first().map(|module| module.slot_index);

    let camera = CameraView {
        focus_x: 0.0,
        focus_y: 0.0,
        zoom: BASE_CAMERA_DISTANCE / 70.0,
        yaw: 0.0,
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
    };
    let view = ViewDescription::new(camera, WIDTH, HEIGHT);
    renderer
        .render_with_presentation(&PreparedFrame::default(), &view, Some(&presentation))
        .expect("frame render");
    let (width, height, rgba) = renderer.read_offscreen_rgba().expect("readback");
    let mut ppm = Vec::with_capacity((width * height * 3 + 64) as usize);
    ppm.extend_from_slice(format!("P6\n{width} {height}\n255\n").as_bytes());
    for pixel in rgba.chunks_exact(4) {
        ppm.extend_from_slice(&pixel[..3]);
    }
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../target/captures/ship-screen-probe.ppm");
    std::fs::create_dir_all(path.parent().unwrap()).ok();
    std::fs::write(&path, &ppm).expect("write probe image");
    println!("ship screen probe: {width}x{height} -> {}", path.display());
}

#[test]
#[ignore]
fn market_screen_offscreen_capture() {
    let resources =
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../render-lwjgl/src/main/resources");
    let mut renderer = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: Some(resources.join("models")),
            sky_dir: Some(resources.join("render/layered")),
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    )
    .expect("Vulkan headless renderer");
    let fixture =
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/captures/facility-scene.json");
    let line = std::fs::read_to_string(fixture).unwrap();
    let snapshot = match decode_server_line(line.trim_end()).unwrap() {
        RenderServerMessage::Snapshot(snapshot) => snapshot,
        other => panic!("fixture must be a snapshot, got {other:?}"),
    };
    let state = oncraft_client_core::SnapshotState::from_full(snapshot);
    let mut presentation = PresentationModel::from_state(&state);
    presentation.market_screen_open = true;
    presentation.market_quantity = 2;

    let camera = CameraView {
        focus_x: 0.0,
        focus_y: 0.0,
        zoom: BASE_CAMERA_DISTANCE / 70.0,
        yaw: 0.0,
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
    };
    let view = ViewDescription::new(camera, WIDTH, HEIGHT);
    renderer
        .render_with_presentation(&PreparedFrame::default(), &view, Some(&presentation))
        .expect("frame render");
    let (width, height, rgba) = renderer.read_offscreen_rgba().expect("readback");
    let mut ppm = Vec::with_capacity((width * height * 3 + 64) as usize);
    ppm.extend_from_slice(format!("P6\n{width} {height}\n255\n").as_bytes());
    for pixel in rgba.chunks_exact(4) {
        ppm.extend_from_slice(&pixel[..3]);
    }
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../target/captures/market-screen-probe.ppm");
    std::fs::create_dir_all(path.parent().unwrap()).ok();
    std::fs::write(&path, &ppm).expect("write probe image");
    println!(
        "market screen probe: {width}x{height} -> {}",
        path.display()
    );
}

fn bright_hud_text(name: &str) -> usize {
    let resources =
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../render-lwjgl/src/main/resources");
    let mut renderer = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: Some(resources.join("models")),
            sky_dir: Some(resources.join("render/layered")),
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    )
    .expect("Vulkan headless renderer");

    let fixture = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../fixtures")
        .join(name);
    let line = std::fs::read_to_string(fixture).unwrap();
    let snapshot = match decode_server_line(line.trim_end()).unwrap() {
        RenderServerMessage::Snapshot(snapshot) => snapshot,
        other => panic!("fixture must be a snapshot, got {other:?}"),
    };
    let state = oncraft_client_core::SnapshotState::from_full(snapshot);
    let presentation = PresentationModel::from_state(&state);

    let camera = CameraView {
        focus_x: 0.0,
        focus_y: 0.0,
        zoom: BASE_CAMERA_DISTANCE / 70.0,
        yaw: 0.0,
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
    };
    let view = ViewDescription::new(camera, WIDTH, HEIGHT);
    renderer
        .render_with_presentation(&PreparedFrame::default(), &view, Some(&presentation))
        .expect("frame render");

    let (width, _height, rgba) = renderer.read_offscreen_rgba().expect("readback");
    let bright = (8..34)
        .flat_map(|y| (16..360).map(move |x| (x, y)))
        .filter(|&(x, y)| {
            let index = ((y * width + x) * 4) as usize;
            rgba[index] > 200 && rgba[index + 1] > 200 && rgba[index + 2] > 200
        })
        .count();
    bright
}
