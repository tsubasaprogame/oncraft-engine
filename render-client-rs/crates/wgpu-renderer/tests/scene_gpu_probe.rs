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
                orbit_radius: None,
                orbit_parent_id: None,
                orbit_center: None,
            },
            PreparedBody {
                id: "luna".to_string(),
                x: 790.0,
                y: 500.0,
                radius: 10.0,
                kind: BodyKind::Moon,
                model_id: "test".to_string(),
                orbit_radius: None,
                orbit_parent_id: None,
                orbit_center: None,
            },
            // Газовый гигант: fallback-сфера + облачный профиль GasGiant.
            PreparedBody {
                id: "jupiter".to_string(),
                x: 640.0,
                y: 390.0,
                radius: 30.0,
                kind: BodyKind::Planet,
                model_id: "gas_giant".to_string(),
                orbit_radius: None,
                orbit_parent_id: None,
                orbit_center: None,
            },
            // Кольцевой гигант: та же сфера плюс планетный аннулус.
            PreparedBody {
                id: "saturn".to_string(),
                x: 860.0,
                y: 380.0,
                radius: 28.0,
                kind: BodyKind::Planet,
                model_id: "saturn".to_string(),
                orbit_radius: None,
                orbit_parent_id: None,
                orbit_center: None,
            },
        ],
        culled: 0,
        star_position: None,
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
    for pixel in rgba.as_chunks::<4>().0 {
        ppm.extend_from_slice(&pixel[..3]);
    }
    let path =
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/parity/scene-probe.ppm");
    std::fs::create_dir_all(path.parent().unwrap()).ok();
    std::fs::write(&path, &ppm).expect("write probe image");
    println!("probe: {width}x{height} -> {}", path.display());
}

/// Тело Солнечной системы на своей орбите (позиция на фазе 0).
fn solar_body(
    id: &str,
    orbit: f32,
    radius: f32,
    model_id: &str,
    phase_degrees: f32,
) -> PreparedBody {
    let center = 2400.0;
    let phase = phase_degrees.to_radians();
    PreparedBody {
        id: id.to_string(),
        x: center + orbit * phase.cos(),
        y: center + orbit * phase.sin(),
        radius,
        kind: BodyKind::Planet,
        model_id: model_id.to_string(),
        orbit_radius: Some(orbit),
        orbit_parent_id: None,
        orbit_center: Some((center, center)),
    }
}

/// Луна вокруг планеты: позиция считается от планеты, орбита — от родителя.
fn solar_moon(
    id: &str,
    parent: &PreparedBody,
    orbit: f32,
    radius: f32,
    phase_degrees: f32,
) -> PreparedBody {
    let phase = phase_degrees.to_radians();
    PreparedBody {
        id: id.to_string(),
        x: parent.x + orbit * phase.cos(),
        y: parent.y + orbit * phase.sin(),
        radius,
        kind: BodyKind::Moon,
        model_id: "moon".to_string(),
        orbit_radius: Some(orbit),
        orbit_parent_id: Some(parent.id.clone()),
        orbit_center: Some((parent.x, parent.y)),
    }
}

#[test]
#[ignore]
fn probe_solar_system_offscreen() {
    let resources =
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../render-lwjgl/src/main/resources");
    let width = 1920;
    let height = 1080;
    let mut renderer = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: Some(resources.join("models")),
            sky_dir: Some(resources.join("render/layered")),
            ..RendererOptions::default()
        },
        width,
        height,
    )
    .expect("Vulkan headless renderer");

    let mut bodies = vec![PreparedBody {
        id: "star".to_string(),
        x: 2400.0,
        y: 2400.0,
        radius: 120.0,
        kind: BodyKind::Star,
        model_id: "G".to_string(),
        orbit_radius: None,
        orbit_parent_id: None,
        orbit_center: None,
    }];
    let planets = [
        ("mercury", 210.0, 14.0, "mercury", 40.0),
        ("venus", 286.0, 30.0, "venus", 120.0),
        ("earth", 381.0, 50.0, "habitable", 0.0),
        ("mars", 510.0, 34.0, "mars", 45.0),
        ("ceres", 605.0, 10.0, "ceres", 205.0),
        ("jupiter", 750.0, 110.0, "jupiter", 145.0),
        ("saturn", 1060.0, 90.0, "saturn", 300.0),
        ("uranus", 1450.0, 55.0, "uranus", 92.0),
        ("neptune", 1700.0, 50.0, "neptune", 224.0),
        ("pluto", 1950.0, 12.0, "pluto", 52.0),
    ];
    let mut by_id = std::collections::HashMap::new();
    for (id, orbit, radius, model, phase) in planets {
        let planet = solar_body(id, orbit, radius, model, phase);
        by_id.insert(id, planet.clone());
        bodies.push(planet);
    }
    let moons = [
        ("luna", "earth", 66.0, 8.0, 30.0),
        ("phobos", "mars", 48.0, 4.0, 10.0),
        ("deimos", "mars", 60.0, 4.0, 200.0),
        ("io", "jupiter", 128.0, 6.0, 20.0),
        ("europa", "jupiter", 145.0, 6.0, 110.0),
        ("ganymede", "jupiter", 165.0, 8.0, 230.0),
        ("callisto", "jupiter", 185.0, 7.0, 300.0),
        ("titan", "saturn", 205.0, 10.0, 80.0),
        ("rhea", "saturn", 220.0, 7.0, 250.0),
        ("titania", "uranus", 66.0, 5.0, 40.0),
        ("oberon", "uranus", 76.0, 5.0, 190.0),
        ("triton", "neptune", 72.0, 6.0, 120.0),
        ("charon", "pluto", 34.0, 6.0, 300.0),
    ];
    for (id, parent, orbit, radius, phase) in moons {
        bodies.push(solar_moon(id, &by_id[parent], orbit, radius, phase));
    }

    let frame = PreparedFrame {
        visible: Vec::new(),
        bodies,
        culled: 0,
        // Солнце системы в центре: проба проверяет терминаторы от звезды.
        star_position: Some((2400.0, 2400.0)),
    };
    let camera = CameraView {
        focus_x: 2400.0,
        focus_y: 2400.0,
        // Максимальная дистанция камеры: видна вся внутренняя система.
        zoom: BASE_CAMERA_DISTANCE / 250.0,
        yaw: 0.35,
        view_width: width as f32,
        view_height: height as f32,
    };
    let mut view = ViewDescription::new(camera, width, height);
    view.elapsed_seconds = 12.0;
    renderer.render(&frame, &view).expect("system frame render");

    let (width, height, rgba) = renderer.read_offscreen_rgba().expect("readback");
    let mut ppm = Vec::with_capacity((width * height * 3 + 64) as usize);
    ppm.extend_from_slice(format!("P6\n{width} {height}\n255\n").as_bytes());
    for pixel in rgba.as_chunks::<4>().0 {
        ppm.extend_from_slice(&pixel[..3]);
    }
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../target/parity/solar-system-probe.ppm");
    std::fs::create_dir_all(path.parent().unwrap()).ok();
    std::fs::write(&path, &ppm).expect("write probe image");
    println!("probe: {width}x{height} -> {}", path.display());
}

/// Плутон-Харон: круг Харона должен быть центрирован на барицентре,
/// который лежит вне Плутона, а не на центре планеты.
#[test]
#[ignore]
fn probe_pluto_barycenter_offscreen() {
    let resources =
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../render-lwjgl/src/main/resources");
    let width = 960;
    let height = 540;
    let mut renderer = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: Some(resources.join("models")),
            // Без неба геометрия пары читается однозначно.
            sky_dir: None,
            ..RendererOptions::default()
        },
        width,
        height,
    )
    .expect("Vulkan headless renderer");

    // Реальные пропорции пары: разделение 198 единиц карты, барицентр
    // в 21.58 единицах от центра Плутона при радиусе Плутона 12.
    const BARYCENTER: (f32, f32) = (500.0, 500.0);
    const SEPARATION: f32 = 198.0;
    const PARENT_SHIFT: f32 = 21.582;
    let pluto_x = BARYCENTER.0 - PARENT_SHIFT;
    let charon_x = BARYCENTER.0 + SEPARATION - PARENT_SHIFT;
    let frame = PreparedFrame {
        visible: Vec::new(),
        bodies: vec![
            PreparedBody {
                id: "pluto".to_string(),
                x: pluto_x,
                y: BARYCENTER.1,
                radius: 12.0,
                kind: BodyKind::Planet,
                model_id: "pluto".to_string(),
                orbit_radius: None,
                orbit_parent_id: None,
                orbit_center: None,
            },
            PreparedBody {
                id: "charon".to_string(),
                x: charon_x,
                y: BARYCENTER.1,
                radius: 6.0,
                kind: BodyKind::Moon,
                model_id: "moon".to_string(),
                orbit_radius: Some(SEPARATION - PARENT_SHIFT),
                orbit_parent_id: Some("pluto".to_string()),
                orbit_center: Some(BARYCENTER),
            },
        ],
        culled: 0,
        // Пара далеко от звезды: свет идёт от солнца, а не от камеры.
        star_position: Some((-1500.0, 900.0)),
    };
    let camera = CameraView {
        focus_x: BARYCENTER.0,
        focus_y: BARYCENTER.1,
        zoom: BASE_CAMERA_DISTANCE / 30.0,
        yaw: 0.0,
        view_width: width as f32,
        view_height: height as f32,
    };
    let mut view = ViewDescription::new(camera, width, height);
    view.elapsed_seconds = 8.0;
    renderer.render(&frame, &view).expect("pluto frame");
    let (width, height, rgba) = renderer.read_offscreen_rgba().expect("readback");
    let mut ppm = Vec::with_capacity((width * height * 3 + 64) as usize);
    ppm.extend_from_slice(format!("P6\n{width} {height}\n255\n").as_bytes());
    for pixel in rgba.as_chunks::<4>().0 {
        ppm.extend_from_slice(&pixel[..3]);
    }
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../target/parity/pluto-barycenter-probe.ppm");
    std::fs::create_dir_all(path.parent().unwrap()).ok();
    std::fs::write(&path, &ppm).expect("write probe image");
    println!("probe: {width}x{height} -> {}", path.display());
}
