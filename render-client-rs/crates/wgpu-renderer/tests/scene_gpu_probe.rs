//! GPU-проверка полного кадра на Vulkan без окна.
//!
//! `#[ignore]`: создаёт устройство Vulkan (на хосте разрешён, DX12 — нет).
//! Рендерит тот же кадр, что снимается с окна, в offscreen-текстуру и
//! сохраняет PPM. Это устраняет PrintWindow/DWM из диагностики.
//!
//! Запуск:
//! `cargo test -p oncraft-wgpu-renderer --test scene_gpu_probe -- --ignored --nocapture`

use std::path::PathBuf;

use oncraft_client_core::{
    BodyKind, CameraView, PreparedBody, PreparedFrame, PreparedShip, ViewDescription,
    BASE_CAMERA_DISTANCE,
};
use oncraft_wgpu_renderer::{NativeBackend, RendererOptions, WgpuRenderer};

const WIDTH: u32 = 1280;
const HEIGHT: u32 = 720;

#[test]
#[ignore]
fn probe_bridge_frame_offscreen() {
    let resources = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../../render-lwjgl/src/main/resources");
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

    let frame = PreparedFrame {
        visible: vec![PreparedShip {
            id: "player".to_string(),
            x: 740.0,
            y: 500.0,
            heading: 0.0,
            model_id: "starter_ship".to_string(),
            player: true,
        }],
        bodies: vec![
            PreparedBody {
                id: "earth".to_string(),
                x: 740.0,
                y: 500.0,
                radius: 50.0,
                kind: BodyKind::Planet,
                model_id: "habitable".to_string(),
            },
            PreparedBody {
                id: "luna".to_string(),
                x: 790.0,
                y: 500.0,
                radius: 10.0,
                kind: BodyKind::Moon,
                model_id: "test".to_string(),
            },
        ],
        culled: 0,
    };
    let camera = CameraView {
        focus_x: 740.0,
        focus_y: 500.0,
        zoom: BASE_CAMERA_DISTANCE / 70.0,
        yaw: 0.6,
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
    };
    let mut view = ViewDescription::new(camera, WIDTH, HEIGHT);
    view.elapsed_seconds = 5.0;
    renderer.render(&frame, &view).expect("frame render");

    let (width, height, rgba) = renderer.read_offscreen_rgba().expect("readback");
    let mut ppm = Vec::with_capacity((width * height * 3 + 64) as usize);
    ppm.extend_from_slice(format!("P6\n{width} {height}\n255\n").as_bytes());
    for pixel in rgba.chunks_exact(4) {
        ppm.extend_from_slice(&pixel[..3]);
    }
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/parity/scene-probe.ppm");
    std::fs::create_dir_all(path.parent().unwrap()).ok();
    std::fs::write(&path, &ppm).expect("write probe image");
    println!("probe: {width}x{height} -> {}", path.display());
}
