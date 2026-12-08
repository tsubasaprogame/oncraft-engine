//! GPU acceptance probe for the opt-in HDR path with ACES tonemapping.
//!
//! The probe renders the PBR cube three ways: default sRGB, HDR with an empty
//! PBR frame, and HDR with a deliberately bright cube. Invariants:
//!
//! * the default path is pixel-identical before and after HDR draws;
//! * the tonemap pass changes the sky (it really ran);
//! * a bright HDR cube covers a visible area;
//! * the HDR frame is neither black nor a blown-out white sheet.
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `cargo test -p oncraft-wgpu-renderer --test hdr_gpu_probe -- --ignored --nocapture`

use glam::{Mat4, Vec3};
use oncraft_client_core::{CameraView, PreparedFrame, ViewDescription};
use oncraft_wgpu_renderer::{
    DirectionalLight, Material, NativeBackend, PbrDraw, PbrFrame, RendererOptions, WgpuRenderer,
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

fn changed_pixels(left: &[u8], right: &[u8]) -> usize {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    left.iter()
        .zip(right.iter())
        .filter(|(left, right)| {
            let difference = (0..3)
                .map(|channel| (i32::from(left[channel]) - i32::from(right[channel])).abs())
                .sum::<i32>();
            difference > 24
        })
        .count()
}

fn bright_pbr() -> PbrFrame {
    PbrFrame::with_draws(
        DirectionalLight {
            // Front-top-right: the camera at (0, 21, 30) sees a lit top and
            // front face.
            direction: [0.35, 0.8, 0.5],
            color: [1.0, 0.97, 0.9],
            // Much brighter than the default baseline (3.0) so the default
            // sRGB target would clip, while ACES keeps the cube readable.
            intensity: 8.0,
            ambient: [0.02, 0.025, 0.03],
        },
        vec![PbrDraw::cube(
            Mat4::from_scale(Vec3::splat(3.5)),
            Material::new([1.0, 0.92, 0.85, 1.0], 0.0, 0.3, [0.4, 0.35, 0.3]),
        )],
    )
}

fn non_black_pixels(rgba: &[u8]) -> usize {
    rgba.as_chunks::<4>()
        .0
        .iter()
        .filter(|pixel| (0..3).map(|channel| pixel[channel] as u32).sum::<u32>() > 30)
        .count()
}

fn blown_out_pixels(rgba: &[u8]) -> usize {
    rgba.as_chunks::<4>()
        .0
        .iter()
        .filter(|pixel| (0..3).all(|channel| pixel[channel] >= 250))
        .count()
}

#[test]
#[ignore]
fn hdr_aces_compresses_a_bright_cube_and_default_path_stays_unchanged() {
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
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    renderer
        .render_with_pbr(&frame, &view, &PbrFrame::default())
        .expect("empty default PBR frame");
    let empty_default = renderer
        .read_offscreen_rgba()
        .expect("empty default readback")
        .2;
    assert_eq!(
        baseline, empty_default,
        "an empty PbrFrame must not change a single default-path pixel"
    );

    let pbr = bright_pbr();
    renderer
        .render_with_pbr(&frame, &view, &pbr)
        .expect("default bright PBR frame");
    let default_cube = renderer
        .read_offscreen_rgba()
        .expect("default cube readback")
        .2;
    let default_changed = changed_pixels(&baseline, &default_cube);
    println!("default changed pixels: {default_changed}");
    assert!(
        default_changed > 500,
        "the default PBR cube must cover a visible area"
    );

    // Empty HDR frame: tonemap runs on the sky only. This proves the opt-in
    // path is actually used instead of silently falling back to the old one.
    renderer
        .render_with_pbr_hdr(&frame, &view, &PbrFrame::default())
        .expect("empty HDR frame");
    let hdr_empty = renderer
        .read_offscreen_rgba()
        .expect("empty HDR readback")
        .2;
    assert!(
        changed_pixels(&baseline, &hdr_empty) > 0,
        "the tonemap pass must change the sky"
    );

    renderer
        .render_with_pbr_hdr(&frame, &view, &pbr)
        .expect("HDR bright PBR frame");
    let hdr_cube = renderer.read_offscreen_rgba().expect("HDR cube readback").2;

    let hdr_changed = changed_pixels(&hdr_empty, &hdr_cube);
    println!("HDR changed pixels: {hdr_changed}");
    assert!(
        hdr_changed > 500,
        "the HDR PBR cube must cover a visible area"
    );
    assert!(
        changed_pixels(&default_cube, &hdr_cube) > 500,
        "the HDR path must differ from the default sRGB path"
    );

    let total = (WIDTH * HEIGHT) as usize;
    let non_black = non_black_pixels(&hdr_cube);
    let blown_out = blown_out_pixels(&hdr_cube);
    println!("HDR frame: non-black {non_black}/{total}, blown-out {blown_out}/{total}");
    assert!(
        non_black > total / 2,
        "the HDR frame must not be black: {non_black}/{total} lit pixels"
    );
    assert!(
        blown_out < total / 10,
        "the HDR frame must not be blown out: {blown_out}/{total} white pixels"
    );

    let center = (((HEIGHT / 2) * WIDTH + WIDTH / 2) as usize) * 4;
    let center_sum: u32 = (0..3)
        .map(|channel| hdr_cube[center + channel] as u32)
        .sum();
    println!(
        "HDR cube center: rgb({}, {}, {})",
        hdr_cube[center],
        hdr_cube[center + 1],
        hdr_cube[center + 2]
    );
    assert!(
        center_sum > 30,
        "the cube centre must not be black: {center_sum}"
    );
    assert!(
        center_sum < 250 * 3,
        "the cube centre must not be fully clipped: {center_sum}"
    );

    // Rendering HDR must not leak into the default path: the exact same
    // default frame must still produce the exact same pixels.
    renderer
        .render_with_pbr(&frame, &view, &pbr)
        .expect("default bright PBR frame after HDR");
    let default_again = renderer
        .read_offscreen_rgba()
        .expect("default cube readback after HDR")
        .2;
    assert_eq!(
        default_cube, default_again,
        "HDR mode must not change default-path pixels"
    );
}
