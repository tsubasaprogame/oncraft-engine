//! GPU-проверка освещения: терминатор следует за звездой системы.
//!
//! Раньше планеты освещались одним зашитым направлением. Теперь свет идёт
//! от звезды, и проверять это глазами на снимке ненадёжно: разница в
//! несколько пикселей выглядит как «вроде похоже». Здесь яркость половин
//! диска считается численно, и знак разницы обязан меняться вместе с
//! положением звезды.
//!
//! `#[ignore]`: создаёт устройство Vulkan (на хосте разрешён, DX12 — нет).
//! Запуск:
//! `cargo test -p oncraft-wgpu-renderer --test lighting_gpu_probe -- --ignored --nocapture`

use oncraft_client_core::{
    BodyKind, CameraView, PreparedBody, PreparedFrame, ViewDescription, BASE_CAMERA_DISTANCE,
};
use oncraft_wgpu_renderer::{NativeBackend, RendererOptions, WgpuRenderer};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;

/// Отрендерить одну планету при звезде в заданной точке карты по X.
fn render_with_star(star_map_x: f32) -> Vec<u8> {
    let mut renderer = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: None,
            sky_dir: None,
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    )
    .expect("Vulkan headless renderer");

    let frame = PreparedFrame {
        visible: Vec::new(),
        bodies: vec![PreparedBody {
            id: "planet".to_string(),
            x: 0.0,
            y: 0.0,
            radius: 40.0,
            kind: BodyKind::Planet,
            model_id: "rocky".to_string(),
            orbit_radius: None,
            orbit_parent_id: None,
            orbit_center: None,
        }],
        culled: 0,
        star_position: Some((star_map_x, 0.0)),
    };
    let camera = CameraView {
        focus_x: 0.0,
        focus_y: 0.0,
        zoom: BASE_CAMERA_DISTANCE / 30.0,
        yaw: 0.0,
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
    };
    let mut view = ViewDescription::new(camera, WIDTH, HEIGHT);
    view.elapsed_seconds = 1.0;
    renderer.render(&frame, &view).expect("frame render");
    renderer.read_offscreen_rgba().expect("readback").2
}

/// Средняя яркость левой и правой половины кадра по пикселям диска.
///
/// Порог отсекает фон: после sRGB-кодирования пустое небо даёт около 76
/// на пиксель, диск заметно ярче даже в тени.
fn disc_brightness_halves(rgba: &[u8]) -> (f64, f64) {
    let mut left = (0.0f64, 0u32);
    let mut right = (0.0f64, 0u32);
    for y in 0..HEIGHT {
        for x in 0..WIDTH {
            let index = ((y * WIDTH + x) * 4) as usize;
            let pixel = &rgba[index..index + 3];
            let brightness = pixel[0] as f64 + pixel[1] as f64 + pixel[2] as f64;
            if brightness < 200.0 {
                continue;
            }
            if x < WIDTH / 2 {
                left.0 += brightness;
                left.1 += 1;
            } else {
                right.0 += brightness;
                right.1 += 1;
            }
        }
    }
    (
        left.0 / f64::from(left.1.max(1)),
        right.0 / f64::from(right.1.max(1)),
    )
}

#[test]
#[ignore]
fn terminator_follows_the_star() {
    let east = disc_brightness_halves(&render_with_star(2_000.0));
    let west = disc_brightness_halves(&render_with_star(-2_000.0));
    println!("star +x: left {:.1} right {:.1}", east.0, east.1);
    println!("star -x: left {:.1} right {:.1}", west.0, west.1);

    // Освещённая половина обращена к звезде. Камера с yaw 0 смотрит со
    // стороны +z, поэтому мир и экран по X совпадают: звезда в +x светит
    // на правую половину кадра.
    let east_diff = east.1 - east.0;
    let west_diff = west.1 - west.0;
    println!("east_diff {east_diff:.1} west_diff {west_diff:.1}");

    assert!(
        east_diff > 0.0 && west_diff < 0.0,
        "освещённая половина должна быть обращена к звезде: \
         при звезде в +x правая половина ярче, при звезде в -x — левая"
    );
    assert!(
        east_diff.abs() > 40.0 && west_diff.abs() > 40.0,
        "разница половин должна быть заметной, а не шумом: \
         east {east_diff:.1}, west {west_diff:.1}"
    );
}
