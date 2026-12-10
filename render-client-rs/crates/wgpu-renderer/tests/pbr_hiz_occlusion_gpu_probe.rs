//! Real-adapter probe for PBR Hi-Z occlusion culling and camera reprojection.
//!
//! The scene is a large opaque cube wall at 14 units with a 4x4 grid of small
//! cubes/spheres 8 units behind it. From the probe camera the wall covers the
//! whole viewport, so every small prop is genuinely hidden.
//!
//! 1. Frustum-only GPU cull from camera B -> control pixels and visible count;
//! 2. frustum-only GPU cull from camera A -> seeds the depth target;
//! 3. camera B + PBR Hi-Z with reprojection -> consumes A's depth after a
//!    camera change and must produce zero changed pixels versus step 1.
//!
//! `#[ignore]`: requires a real Vulkan adapter. Run:
//! `cargo test -p oncraft-wgpu-renderer --test pbr_hiz_occlusion_gpu_probe -- --ignored --nocapture`

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, PreparedFrame, ViewDescription, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::{
    HiZFrameSource, Material, NativeBackend, PbrDraw, PbrFrame, RendererOptions, WgpuRenderer,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;

fn camera(eye: Vec3, target: Vec3) -> CameraFrame {
    CameraFrame::from_look_at(
        eye,
        target,
        CAMERA_FOV_Y,
        CAMERA_NEAR,
        CAMERA_FAR,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid PBR Hi-Z camera")
}

fn view(camera: CameraFrame) -> ViewDescription {
    let mut view = ViewDescription::new(
        CameraView {
            view_width: WIDTH as f32,
            view_height: HEIGHT as f32,
            ..CameraView::default()
        },
        WIDTH,
        HEIGHT,
    )
    .with_camera_frame(camera);
    view.elapsed_seconds = 1.0;
    view
}

fn material() -> Material {
    Material::new([0.55, 0.5, 0.7, 1.0], 0.1, 0.55, [0.0; 3])
}

/// Static world-space geometry converted into the camera's relative space.
fn scene(camera: &CameraFrame) -> PbrFrame {
    let occluder = Vec3::new(0.0, 4.0, 6.0);
    let props = Vec3::new(0.0, 4.0, -2.0);
    let mut draws = vec![PbrDraw::cube(
        camera.render_model(
            Mat4::from_translation(occluder) * Mat4::from_scale(Vec3::new(12.0, 8.0, 0.4)),
        ),
        material(),
    )];
    for row in 0..4 {
        for column in 0..4 {
            let world =
                props + Vec3::X * (column as f32 - 1.5) * 1.2 + Vec3::Y * (row as f32 - 1.5) * 1.2;
            let model = camera
                .render_model(Mat4::from_translation(world) * Mat4::from_scale(Vec3::splat(0.4)));
            if (row + column) % 2 == 0 {
                draws.push(PbrDraw::cube(model, material()));
            } else {
                draws.push(PbrDraw::sphere(model, material()));
            }
        }
    }
    PbrFrame::with_draws(Default::default(), draws).with_frustum_culling(true)
}

fn frustum_frame(camera: &CameraFrame) -> PbrFrame {
    scene(camera).with_gpu_culling(true)
}

fn hiz_frame(camera: &CameraFrame) -> PbrFrame {
    scene(camera)
        .with_gpu_culling(true)
        .with_occlusion_culling(true)
        .with_occlusion_depth_bias(1.0e-4)
        .with_occlusion_reprojection(true)
}

fn changed_pixels(left: &[u8], right: &[u8]) -> usize {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    left.iter()
        .zip(right.iter())
        .filter(|(left, right)| (0..3).any(|channel| left[channel] != right[channel]))
        .count()
}

#[test]
#[ignore]
fn pbr_hiz_occlusion_reprojects_and_preserves_pixels() {
    let Ok(mut renderer) = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: None,
            sky_dir: None,
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    ) else {
        println!("skipping PBR Hi-Z probe: no Vulkan adapter");
        return;
    };

    let prepared = PreparedFrame::default();
    let camera_a = camera(Vec3::new(0.0, 4.0, 20.0), Vec3::new(0.0, 4.0, 0.0));
    let camera_b = camera(Vec3::new(0.35, 4.1, 20.2), Vec3::new(0.0, 4.0, 0.0));
    let view_a = view(camera_a.clone());
    let view_b = view(camera_b.clone());

    // Default-path baseline for the byte-identical check at the end.
    renderer
        .render(&prepared, &view_b)
        .expect("baseline default frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    // 1. Frustum-only control from camera B.
    renderer
        .render_with_pbr(&prepared, &view_b, &frustum_frame(&camera_b))
        .expect("frustum-only PBR frame B");
    let frustum_pixels = renderer
        .read_offscreen_rgba()
        .expect("frustum-only readback")
        .2;
    let frustum_visible = renderer
        .read_pbr_gpu_visible()
        .expect("frustum-only GPU readback");
    let frustum_visible = frustum_visible.cube.len() + frustum_visible.sphere.len();
    assert!(frustum_visible > 0, "the probe camera must see props");

    // 2. Frustum-only depth seed from camera A.
    renderer
        .render_with_pbr(&prepared, &view_a, &frustum_frame(&camera_a))
        .expect("frustum-only PBR frame A");

    // 3. Camera B with Hi-Z reprojection against A's depth.
    renderer
        .render_with_pbr(&prepared, &view_b, &hiz_frame(&camera_b))
        .expect("PBR Hi-Z reprojected frame");

    let hiz_pixels = renderer.read_offscreen_rgba().expect("PBR Hi-Z readback").2;
    let visible = renderer
        .read_pbr_gpu_visible()
        .expect("PBR Hi-Z GPU readback");
    let hiz_visible = visible.cube.len() + visible.sphere.len();
    let counters = renderer
        .read_hiz_occlusion_stats()
        .expect("Hi-Z atomic counter readback");
    let stats = renderer.hiz_occlusion_stats();
    let gpu = renderer.pbr_gpu_culling_stats();
    println!("PBR Hi-Z stats: {stats:?}");
    println!("PBR Hi-Z counters: {counters:?}");
    println!("PBR GPU culling stats: {gpu:?}");
    println!(
        "frustum visible {frustum_visible}, Hi-Z visible {hiz_visible} (cube {:?}, sphere {:?})",
        visible.cube_args, visible.sphere_args
    );

    assert!(stats.requested);
    assert!(stats.supported);
    assert!(stats.active, "Hi-Z must be active: {stats:?}");
    assert!(stats.pbr_active);
    assert_eq!(None, stats.fallback_reason);
    assert_eq!(None, stats.pbr_fallback_reason);
    assert_eq!(HiZFrameSource::PreviousFrame, stats.frame_source);
    assert!(stats.mip_count > 0);
    assert_eq!(WIDTH.div_ceil(2), stats.pyramid_width);
    assert_eq!(HEIGHT.div_ceil(2), stats.pyramid_height);
    assert!(stats.build_workgroups > 0);
    assert!(
        stats.camera_moved,
        "camera B must differ from the depth frame"
    );
    assert!(stats.reprojection_requested);
    assert!(stats.reprojection_active, "reprojection must be used");
    assert!(
        stats.pbr_tested > 0,
        "frustum-visible PBR props must reach the test"
    );
    assert!(stats.pbr_culled > 0, "the wall must hide some props");
    assert_eq!(stats.pbr_tested, counters[2]);
    assert_eq!(stats.pbr_culled, counters[3]);
    assert_eq!(stats.tested, stats.pbr_tested + stats.vegetation_tested);
    assert_eq!(stats.culled, stats.pbr_culled + stats.vegetation_culled);
    assert!(gpu.occlusion_active);
    assert!(gpu.occlusion_reprojection);
    assert_eq!(stats.pbr_culled as usize, gpu.occlusion_culled);
    assert_eq!(stats.pbr_tested as usize, gpu.occlusion_tested);
    assert_eq!(None, gpu.occlusion_fallback_reason);

    assert!(
        hiz_visible < frustum_visible,
        "Hi-Z must draw fewer PBR instances than frustum-only: {hiz_visible} vs {frustum_visible}"
    );

    let changed = changed_pixels(&frustum_pixels, &hiz_pixels);
    println!("frustum vs PBR Hi-Z changed pixels: {changed}");
    assert_eq!(
        0, changed,
        "a conservative PBR Hi-Z reprojection must not change a single pixel"
    );

    // The default path is untouched after the compute/indirect frames.
    renderer
        .render(&prepared, &view_b)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after PBR Hi-Z frames"
    );
}
