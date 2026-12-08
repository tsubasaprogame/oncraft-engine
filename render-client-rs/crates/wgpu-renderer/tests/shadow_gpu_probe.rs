//! GPU acceptance probe for cascaded shadow maps.
//!
//! The scene is a broad floor cube plus a floating occluder cube. The probe
//! renders the same geometry twice, once with CSM and once with
//! `PbrFrame::without_shadows()`, and counts changed pixels on the floor. An
//! empty `PbrFrame` must stay pixel-identical to the no-PBR baseline, which
//! proves the graph's `shadow` node does not open a pass by itself.
//!
//! The same A/B is repeated on the opt-in HDR path: both PBR pipelines share
//! the shadow bind group and must show the same shadow coverage.
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `cargo test -p oncraft-wgpu-renderer --test shadow_gpu_probe -- --ignored --nocapture`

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

fn scene(shadows: bool) -> PbrFrame {
    let light = DirectionalLight {
        // Same front-top-right light as the PBR baseline probe.
        direction: [0.35, 0.8, 0.5],
        color: [1.0, 0.97, 0.9],
        intensity: 3.5,
        ambient: [0.03, 0.035, 0.045],
    };
    let draws = vec![
        // Floor: a wide, thin cube. Its top face receives the occluder shadow.
        PbrDraw::cube(
            Mat4::from_translation(Vec3::new(0.0, -2.0, 0.0))
                * Mat4::from_scale(Vec3::new(14.0, 1.0, 14.0)),
            Material::new([0.65, 0.65, 0.68, 1.0], 0.0, 0.8, [0.0; 3]),
        ),
        // Floating occluder above the floor.
        PbrDraw::cube(
            Mat4::from_translation(Vec3::new(0.0, 2.0, 0.0)) * Mat4::from_scale(Vec3::splat(3.0)),
            Material::new([0.9, 0.55, 0.2, 1.0], 0.0, 0.45, [0.0; 3]),
        ),
    ];
    PbrFrame::with_draws(light, draws).with_shadows(shadows)
}

#[test]
#[ignore]
fn csm_changes_floor_pixels_in_srgb_and_hdr_and_empty_frames_stay_identical() {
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
        .expect("empty PBR frame");
    let empty = renderer
        .read_offscreen_rgba()
        .expect("empty PBR readback")
        .2;
    assert_eq!(
        baseline, empty,
        "an empty PbrFrame must not change a pixel when the shadow node exists"
    );

    // sRGB path: shadows off vs on.
    renderer
        .render_with_pbr(&frame, &view, &scene(false))
        .expect("sRGB frame without shadows");
    let srgb_unshadowed = renderer
        .read_offscreen_rgba()
        .expect("sRGB unshadowed readback")
        .2;
    renderer
        .render_with_pbr(&frame, &view, &scene(true))
        .expect("sRGB frame with shadows");
    let srgb_shadowed = renderer
        .read_offscreen_rgba()
        .expect("sRGB shadowed readback")
        .2;
    let srgb_changed = changed_pixels(&srgb_unshadowed, &srgb_shadowed);
    println!("sRGB shadow changed pixels: {srgb_changed}");
    assert!(
        srgb_changed > 200,
        "the floor shadow must be visible in the sRGB path; changed {srgb_changed} pixels"
    );

    // HDR path: the same shadow pass feeds the HDR PBR pipeline.
    renderer
        .render_with_pbr_hdr(&frame, &view, &scene(false))
        .expect("HDR frame without shadows");
    let hdr_unshadowed = renderer
        .read_offscreen_rgba()
        .expect("HDR unshadowed readback")
        .2;
    renderer
        .render_with_pbr_hdr(&frame, &view, &scene(true))
        .expect("HDR frame with shadows");
    let hdr_shadowed = renderer
        .read_offscreen_rgba()
        .expect("HDR shadowed readback")
        .2;
    let hdr_changed = changed_pixels(&hdr_unshadowed, &hdr_shadowed);
    println!("HDR shadow changed pixels: {hdr_changed}");
    assert!(
        hdr_changed > 200,
        "the floor shadow must be visible in the HDR path; changed {hdr_changed} pixels"
    );

    // Neither path may rewrite the whole frame just because CSM is enabled.
    let total = (WIDTH * HEIGHT) as usize;
    assert!(
        srgb_changed < total / 2 && hdr_changed < total / 2,
        "shadows must stay local: sRGB {srgb_changed}, HDR {hdr_changed}, total {total}"
    );
}
