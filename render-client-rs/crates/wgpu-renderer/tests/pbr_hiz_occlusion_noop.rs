//! NOOP coverage for PBR Hi-Z occlusion and camera reprojection.
//!
//! The NOOP adapter advertises compute and indirect draws, so the renderer
//! builds the PBR cull pipelines with the shared Hi-Z group, the pyramid and
//! two per-family cull bind groups while validating every descriptor. Compute
//! is not executed here; these tests assert request/fallback bookkeeping, the
//! camera-change rules and the per-family statistics. The real-adapter probe
//! covers the compact PBR list, GPU atomics and pixels.

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, PreparedFrame, ViewDescription, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::{
    FrameOptions, HiZFrameSource, Material, PbrDraw, PbrFrame, RendererOptions, WgpuRenderer,
    PBR_CULLING_WORKGROUP_SIZE,
};

const WIDTH: u32 = 320;
const HEIGHT: u32 = 200;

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
    Material::new([0.5, 0.5, 0.5, 1.0], 0.0, 0.6, [0.0; 3])
}

/// A large world-space occluder in front of a grid of small props. Models are
/// converted into the custom frame's camera-relative space, so a moved camera
/// sees the same static world geometry.
fn scene(camera: &CameraFrame) -> PbrFrame {
    let eye = camera.eye;
    let forward = camera.forward.normalize_or_zero();
    let right = forward.cross(Vec3::Y).normalize_or_zero();
    let up = right.cross(forward).normalize_or_zero();
    let occluder = eye + forward * 14.0;
    let mut draws = vec![PbrDraw::cube(
        camera.render_model(
            Mat4::from_translation(occluder) * Mat4::from_scale(Vec3::new(12.0, 8.0, 0.4)),
        ),
        material(),
    )];
    for row in 0..4 {
        for column in 0..4 {
            let world = eye
                + forward * 22.0
                + right * (column as f32 - 1.5) * 1.2
                + up * (row as f32 - 1.5) * 1.2;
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

fn plain(camera: &CameraFrame) -> PbrFrame {
    scene(camera).with_gpu_culling(true)
}

fn occlusion(camera: &CameraFrame) -> PbrFrame {
    scene(camera)
        .with_gpu_culling(true)
        .with_occlusion_culling(true)
        .with_occlusion_depth_bias(1.0e-4)
}

fn render(renderer: &mut WgpuRenderer, camera: &CameraFrame, frame: &PbrFrame) {
    renderer
        .render_with_pbr(&PreparedFrame::default(), &view(camera.clone()), frame)
        .expect("NOOP PBR frame");
}

#[test]
fn pbr_occlusion_is_disabled_by_default() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let camera = camera(Vec3::new(0.0, 4.0, 20.0), Vec3::new(0.0, 4.0, 0.0));
    render(&mut renderer, &camera, &plain(&camera));

    let hiz = renderer.hiz_occlusion_stats();
    println!("default PBR Hi-Z stats: {hiz:?}");
    assert!(!hiz.requested);
    assert!(!hiz.pbr_requested);
    assert!(!hiz.pbr_active);
    assert!(!hiz.reprojection_requested);
    assert_eq!(None, hiz.fallback_reason);
    assert_eq!(HiZFrameSource::None, hiz.frame_source);

    let gpu = renderer.pbr_gpu_culling_stats();
    assert!(gpu.requested);
    assert!(gpu.active);
    assert!(!gpu.occlusion_requested);
    assert!(!gpu.occlusion_active);
    assert_eq!(0, gpu.occlusion_culled);
}

#[test]
fn pbr_occlusion_waits_for_depth_history_then_uses_the_previous_frame() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let camera = camera(Vec3::new(0.0, 4.0, 20.0), Vec3::new(0.0, 4.0, 0.0));
    let frame = occlusion(&camera);

    render(&mut renderer, &camera, &frame);
    let first = renderer.hiz_occlusion_stats();
    println!("first PBR Hi-Z frame: {first:?}");
    assert!(first.requested);
    assert!(first.pbr_requested);
    assert!(!first.pbr_active);
    assert_eq!(Some("no depth history"), first.pbr_fallback_reason);
    assert_eq!(Some("no depth history"), first.fallback_reason);
    assert_eq!(0, first.build_workgroups);

    let gpu = renderer.pbr_gpu_culling_stats();
    assert!(gpu.active, "frustum-only GPU cull still runs");
    assert!(gpu.occlusion_requested);
    assert!(!gpu.occlusion_active);
    assert_eq!(Some("no depth history"), gpu.occlusion_fallback_reason);
    assert!(gpu.candidate_count > 0);
    assert_eq!(
        gpu.dispatch_workgroups,
        (gpu.cube_candidates as u32).div_ceil(PBR_CULLING_WORKGROUP_SIZE)
            + (gpu.sphere_candidates as u32).div_ceil(PBR_CULLING_WORKGROUP_SIZE)
    );

    render(&mut renderer, &camera, &frame);
    let second = renderer.hiz_occlusion_stats();
    println!("second PBR Hi-Z frame: {second:?}");
    assert!(second.requested);
    assert!(second.active);
    assert!(second.pbr_active);
    assert_eq!(HiZFrameSource::PreviousFrame, second.frame_source);
    assert!(second.build_workgroups > 0);
    assert!(!second.camera_moved);
    assert!(!second.reprojection_active);
    assert_eq!(
        (WIDTH.div_ceil(2), HEIGHT.div_ceil(2)),
        (second.pyramid_width, second.pyramid_height)
    );

    let gpu = renderer.pbr_gpu_culling_stats();
    assert!(gpu.occlusion_active);
    assert_eq!(None, gpu.occlusion_fallback_reason);
    // Counters are only filled by an explicit probe readback.
    assert_eq!(0, gpu.occlusion_culled);
}

#[test]
fn pbr_camera_change_falls_back_without_reprojection_and_recovers() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let first_camera = camera(Vec3::new(0.0, 4.0, 20.0), Vec3::new(0.0, 4.0, 0.0));
    let frame = occlusion(&first_camera);
    render(&mut renderer, &first_camera, &frame);
    render(&mut renderer, &first_camera, &frame);
    assert!(renderer.hiz_occlusion_stats().pbr_active);

    let moved = camera(Vec3::new(0.35, 4.1, 20.2), Vec3::new(0.0, 4.0, 0.0));
    render(&mut renderer, &moved, &occlusion(&moved));
    let moved_stats = renderer.hiz_occlusion_stats();
    println!("moved PBR Hi-Z frame: {moved_stats:?}");
    assert!(moved_stats.requested);
    assert!(moved_stats.camera_moved);
    assert!(!moved_stats.pbr_active);
    assert_eq!(Some("camera view changed"), moved_stats.pbr_fallback_reason);
    assert!(!moved_stats.reprojection_active);
    assert_eq!(0, moved_stats.build_workgroups);

    let gpu = renderer.pbr_gpu_culling_stats();
    assert!(gpu.active, "frustum-only GPU path still runs");
    assert!(!gpu.occlusion_active);
    assert_eq!(Some("camera view changed"), gpu.occlusion_fallback_reason);

    // The moved frame owns the depth target; an identical frame recovers.
    render(&mut renderer, &moved, &occlusion(&moved));
    let recovered = renderer.hiz_occlusion_stats();
    assert!(recovered.pbr_active, "{recovered:?}");
    assert!(!recovered.camera_moved);
}

#[test]
fn pbr_camera_change_uses_reprojection_when_enabled() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let first_camera = camera(Vec3::new(0.0, 4.0, 20.0), Vec3::new(0.0, 4.0, 0.0));
    render(&mut renderer, &first_camera, &plain(&first_camera));

    let moved = camera(Vec3::new(0.35, 4.1, 20.2), Vec3::new(0.0, 4.0, 0.0));
    let reprojected = occlusion(&moved).with_occlusion_reprojection(true);
    render(&mut renderer, &moved, &reprojected);

    let stats = renderer.hiz_occlusion_stats();
    println!("reprojected PBR Hi-Z frame: {stats:?}");
    assert!(stats.requested);
    assert!(stats.camera_moved);
    assert!(stats.reprojection_requested);
    assert!(stats.reprojection_active);
    assert!(stats.pbr_active);
    assert_eq!(None, stats.pbr_fallback_reason);
    assert!(stats.build_workgroups > 0);

    let gpu = renderer.pbr_gpu_culling_stats();
    assert!(gpu.occlusion_active);
    assert!(gpu.occlusion_reprojection);
    assert_eq!(None, gpu.occlusion_fallback_reason);
}

#[test]
fn pbr_occlusion_requires_the_gpu_path_and_motion_vectors_keep_the_cpu_path() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let camera = camera(Vec3::new(0.0, 4.0, 20.0), Vec3::new(0.0, 4.0, 0.0));

    // Occlusion without gpu_culling stays off: the CPU list has no Hi-Z.
    let cpu = scene(&camera).with_occlusion_culling(true);
    render(&mut renderer, &camera, &cpu);
    let hiz = renderer.hiz_occlusion_stats();
    assert!(!hiz.pbr_requested);
    assert!(!renderer.pbr_gpu_culling_stats().occlusion_requested);

    // Motion vectors force the CPU PBR path; the request falls back with the
    // existing reason and no Hi-Z counters are produced.
    renderer
        .render_with_pbr_options(
            &PreparedFrame::default(),
            &view(camera.clone()),
            &occlusion(&camera).with_occlusion_reprojection(true),
            FrameOptions::NONE.with_motion_vectors(),
        )
        .expect("motion-vector PBR frame");
    let hiz = renderer.hiz_occlusion_stats();
    let gpu = renderer.pbr_gpu_culling_stats();
    assert!(!hiz.pbr_requested, "the CPU path never asks for a pyramid");
    assert!(!hiz.pbr_active);
    assert!(!gpu.active);
    assert_eq!(
        Some("motion vectors keep the PBR CPU path"),
        gpu.fallback_reason
    );
}
