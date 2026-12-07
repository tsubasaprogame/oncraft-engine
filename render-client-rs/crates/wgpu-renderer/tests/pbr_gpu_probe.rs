//! GPU acceptance probe for the PBR baseline: one cube, one directional light.
//!
//! The probe renders the same empty space frame twice, once without PBR and
//! once with a cube. It then counts pixels that changed. This avoids relying on
//! a hand-picked "expected colour": the invariant is that the PBR node covers a
//! visible area and leaves the rest of the frame alone.
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `cargo test -p oncraft-wgpu-renderer --test pbr_gpu_probe -- --ignored --nocapture`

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

#[test]
#[ignore]
fn pbr_cube_is_visible_with_a_directional_light() {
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

    // An empty PbrFrame must not change a single pixel: the node has to stay
    // a no-op for callers that never use PBR.
    renderer
        .render_with_pbr(&frame, &view, &PbrFrame::default())
        .expect("empty PBR frame");
    let empty = renderer
        .read_offscreen_rgba()
        .expect("empty PBR readback")
        .2;
    assert_eq!(
        baseline, empty,
        "an empty PbrFrame must not change a single pixel"
    );

    let light = DirectionalLight {
        // Front-top-right: the camera at (0, 21, 30) sees a lit top and front.
        direction: [0.35, 0.8, 0.5],
        color: [1.0, 0.97, 0.9],
        intensity: 3.5,
        ambient: [0.03, 0.035, 0.045],
    };
    let pbr = PbrFrame::with_draws(
        light,
        vec![PbrDraw::cube(
            Mat4::from_scale(Vec3::splat(3.5)),
            Material::new([0.9, 0.55, 0.2, 1.0], 0.0, 0.45, [0.0; 3]),
        )],
    );
    renderer
        .render_with_pbr(&frame, &view, &pbr)
        .expect("PBR frame");
    let with_cube = renderer.read_offscreen_rgba().expect("PBR readback").2;

    let changed = changed_pixels(&baseline, &with_cube);
    println!("changed pixels: {changed}");
    assert!(
        changed > 500,
        "PBR cube must cover a visible area; changed {changed} pixels"
    );

    // The rest of the frame must stay identical: the PBR node only adds an
    // opaque object and must not rewrite the sky or touch the HUD path.
    let total = (WIDTH * HEIGHT) as usize;
    assert!(
        changed < total / 4,
        "PBR cube should not rewrite the whole frame: {changed}/{total}"
    );
}
