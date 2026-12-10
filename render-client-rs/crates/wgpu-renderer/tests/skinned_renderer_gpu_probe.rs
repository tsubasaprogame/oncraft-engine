//! GPU acceptance probe for the integrated skinned renderer path.
//!
//! Renders the empty space frame, then the same frame through
//! `render_with_pbr_and_skinned` with one built-in `BAR`. The skinned draw must
//! stay visible and change pixels; an empty/default skinned frame stays a
//! no-op. Vulkan is requested explicitly, matching the other GPU probes.
//!
//! `#[ignore]`: if no Vulkan adapter exists the test would fail at renderer
//! creation instead of silently passing. Run:
//! `cargo test -p oncraft-wgpu-renderer --test skinned_renderer_gpu_probe -- --ignored --nocapture`

use glam::{Mat4, Vec3};
use oncraft_client_core::{CameraView, PreparedFrame, ViewDescription};
use oncraft_wgpu_renderer::{
    bar_mesh, DirectionalLight, Material, NativeBackend, PbrFrame, RendererOptions, SkinnedDraw,
    SkinnedFrame, SkinnedMeshHandle, WgpuRenderer,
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
fn integrated_skinned_bar_is_visible_and_default_path_is_unchanged() {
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
        .render_with_pbr_and_skinned(&frame, &view, &PbrFrame::default(), None)
        .expect("default path with no skinned frame");
    let unchanged = renderer.read_offscreen_rgba().expect("default readback").2;
    assert_eq!(
        baseline, unchanged,
        "skinned = None must keep the frame byte-identical"
    );
    assert_eq!(0, renderer.skinned_draw_count());

    let skinned = SkinnedFrame::with_content(
        DirectionalLight {
            direction: [0.35, 0.8, 0.5],
            color: [1.0, 0.97, 0.9],
            intensity: 3.5,
            ambient: [0.03, 0.035, 0.045],
        },
        vec![bar_mesh()],
        vec![SkinnedDraw::new(
            SkinnedMeshHandle::new(0),
            Mat4::from_scale_rotation_translation(
                Vec3::new(8.0, 6.0, 8.0),
                glam::Quat::IDENTITY,
                Vec3::new(0.0, -3.0, 0.0),
            ),
            Material::new([0.2, 0.9, 0.4, 1.0], 0.1, 0.4, [0.0; 3]),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )],
    );
    renderer
        .render_with_pbr_and_skinned(&frame, &view, &PbrFrame::default(), Some(&skinned))
        .expect("integrated skinned frame");
    assert_eq!(1, renderer.skinned_draw_count());
    let with_bar = renderer.read_offscreen_rgba().expect("skinned readback").2;

    let changed = changed_pixels(&baseline, &with_bar);
    println!("integrated skinned probe changed pixels: {changed}");
    assert!(
        changed > 500,
        "the skinned BAR must cover a visible area; changed {changed} pixels"
    );
    let total = (WIDTH * HEIGHT) as usize;
    assert!(
        changed < total / 4,
        "the skinned BAR should not rewrite the whole frame: {changed}/{total}"
    );
}
