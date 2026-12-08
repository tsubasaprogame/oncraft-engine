//! GPU acceptance probe for opt-in IBL.
//!
//! The probe renders the same cube twice: once with the legacy constant
//! ambient and once with SH irradiance plus a prefiltered cubemap. Invariants:
//! IBL must visibly change lit pixels, must not blank or blow out the cube, and
//! removing IBL must restore the exact legacy frame. Both the sRGB and HDR PBR
//! pipelines are exercised because they share the same bind groups.
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `cargo test -p oncraft-wgpu-renderer --test ibl_gpu_probe -- --ignored --nocapture`

use glam::{Mat4, Vec3};
use oncraft_client_core::{CameraView, PreparedFrame, ViewDescription};
use oncraft_wgpu_renderer::{
    DirectionalLight, Ibl, IblSettings, Material, NativeBackend, PbrDraw, PbrFrame,
    RendererOptions, WgpuRenderer,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;

fn view() -> ViewDescription {
    let camera = CameraView {
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
        ..CameraView::default()
    };
    let mut view = ViewDescription::new(camera, WIDTH, HEIGHT);
    view.elapsed_seconds = 1.0;
    view
}

fn pixel_difference(left: &[u8], right: &[u8], index: usize) -> i32 {
    (0..3)
        .map(|channel| {
            (i32::from(left[index * 4 + channel]) - i32::from(right[index * 4 + channel])).abs()
        })
        .sum()
}

fn changed_pixels(left: &[u8], right: &[u8]) -> usize {
    let total = (WIDTH * HEIGHT) as usize;
    (0..total)
        .filter(|index| pixel_difference(left, right, *index) > 24)
        .count()
}

fn scene() -> PbrFrame {
    let light = DirectionalLight {
        direction: [0.35, 0.8, 0.5],
        color: [1.0, 0.97, 0.9],
        intensity: 3.5,
        ambient: [0.03, 0.035, 0.045],
    };
    PbrFrame::with_draws(
        light,
        vec![PbrDraw::cube(
            Mat4::from_scale(Vec3::splat(3.5)),
            Material::new([0.9, 0.55, 0.2, 1.0], 0.0, 0.45, [0.0; 3]),
        )],
    )
    .without_shadows()
}

fn ibl() -> Ibl {
    let settings = IblSettings {
        enabled: true,
        sky_color: [0.12, 0.22, 0.42],
        horizon_color: [0.48, 0.52, 0.56],
        ground_color: [0.08, 0.06, 0.04],
        sun_color: [1.0, 0.9, 0.72],
        sun_direction: [0.35, 0.8, 0.5],
        sun_intensity: 10.0,
        intensity: 1.0,
        cubemap_size: 16,
    };
    Ibl::generate(settings)
}

#[test]
#[ignore]
fn ibl_changes_lit_pixels_and_restores_the_legacy_path() {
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

    let frame = PreparedFrame::default();
    let view = view();
    renderer.render(&frame, &view).expect("baseline frame");
    let empty = renderer.read_offscreen_rgba().expect("baseline readback").2;

    let legacy = scene();
    renderer
        .render_with_pbr(&frame, &view, &legacy)
        .expect("sRGB frame with legacy ambient");
    let legacy_pixels = renderer.read_offscreen_rgba().expect("legacy readback").2;

    let lit = legacy.clone().with_ibl(ibl());
    renderer
        .render_with_pbr(&frame, &view, &lit)
        .expect("sRGB frame with IBL");
    let ibl_pixels = renderer.read_offscreen_rgba().expect("IBL readback").2;

    let changed = changed_pixels(&legacy_pixels, &ibl_pixels);
    println!("IBL changed pixels: {changed}");
    assert!(
        changed > 500,
        "IBL must change visible lit pixels; changed {changed}"
    );

    // The cube is the only PBR geometry: pixels that differ from the empty
    // frame are its footprint. Check that IBL leaves it neither black nor
    // uniformly clipped.
    let total = (WIDTH * HEIGHT) as usize;
    let mut footprint = Vec::new();
    for index in 0..total {
        if pixel_difference(&legacy_pixels, &empty, index) > 8 {
            footprint.push(index);
        }
    }
    assert!(footprint.len() > 500, "cube footprint must be visible");
    let mut brightness = 0_u64;
    let mut black = 0_usize;
    let mut blown = 0_usize;
    for index in footprint.iter().copied() {
        let pixel = &ibl_pixels[index * 4..index * 4 + 4];
        let luminance = (u64::from(pixel[0]) + u64::from(pixel[1]) + u64::from(pixel[2])) / 3;
        brightness += luminance;
        if luminance < 4 {
            black += 1;
        }
        if pixel[0] >= 252 && pixel[1] >= 252 && pixel[2] >= 252 {
            blown += 1;
        }
    }
    let average = brightness as f64 / footprint.len() as f64;
    println!(
        "footprint {} px, average luminance {average:.1}, black {}, blown {}",
        footprint.len(),
        black,
        blown
    );
    assert!(average > 4.0, "IBL frame is black: average {average}");
    assert!(average < 250.0, "IBL frame is blown out: average {average}");
    assert!(
        black * 2 < footprint.len(),
        "IBL leaves most of the cube black: {black}/{}",
        footprint.len()
    );
    assert!(
        blown * 2 < footprint.len(),
        "IBL leaves most of the cube clipped: {blown}/{}",
        footprint.len()
    );

    // The HDR pipeline shares the same group 1; render both variants and
    // require a visible difference after the ACES tonemap.
    renderer
        .render_with_pbr_hdr(&frame, &view, &legacy)
        .expect("HDR legacy frame");
    let hdr_legacy = renderer
        .read_offscreen_rgba()
        .expect("HDR legacy readback")
        .2;
    renderer
        .render_with_pbr_hdr(&frame, &view, &lit)
        .expect("HDR IBL frame");
    let hdr_ibl = renderer.read_offscreen_rgba().expect("HDR IBL readback").2;
    let hdr_changed = changed_pixels(&hdr_legacy, &hdr_ibl);
    println!("HDR IBL changed pixels: {hdr_changed}");
    assert!(
        hdr_changed > 100,
        "HDR IBL must change lit pixels; changed {hdr_changed}"
    );
    assert!(
        hdr_ibl
            .chunks(4)
            .any(|pixel| pixel[0] > 0 || pixel[1] > 0 || pixel[2] > 0),
        "HDR IBL frame must not be entirely black"
    );

    // An empty PBR frame after IBL must match the original empty frame.
    renderer
        .render_with_pbr(&frame, &view, &PbrFrame::default())
        .expect("empty frame after IBL");
    let empty_again = renderer.read_offscreen_rgba().expect("empty readback").2;
    assert_eq!(
        empty, empty_again,
        "an empty PbrFrame must stay pixel-identical after IBL was used"
    );

    // Removing IBL must restore the exact legacy constant-ambient output.
    renderer
        .render_with_pbr(&frame, &view, &legacy)
        .expect("legacy frame after IBL");
    let legacy_again = renderer
        .read_offscreen_rgba()
        .expect("legacy readback after IBL")
        .2;
    assert_eq!(
        legacy_pixels, legacy_again,
        "removing IBL must restore the legacy ambient path pixel-for-pixel"
    );

    // An explicit but disabled bake must take the same legacy branch.
    let disabled = legacy.clone().with_ibl_settings(IblSettings {
        enabled: false,
        cubemap_size: 8,
        ..IblSettings::default()
    });
    renderer
        .render_with_pbr(&frame, &view, &disabled)
        .expect("frame with disabled IBL");
    let disabled_pixels = renderer
        .read_offscreen_rgba()
        .expect("disabled IBL readback")
        .2;
    assert_eq!(
        legacy_pixels, disabled_pixels,
        "a disabled Ibl must keep the legacy ambient path pixel-for-pixel"
    );
}
