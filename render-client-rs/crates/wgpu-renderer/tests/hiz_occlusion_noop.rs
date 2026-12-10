//! NOOP coverage for the opt-in Hi-Z occlusion path.
//!
//! The NOOP adapter advertises compute and indirect draws, so the renderer
//! builds the pyramid pipeline, the pyramid/stat buffers and the static group-1
//! bind group while validating every descriptor. Compute is not executed here,
//! so these tests assert request/fallback bookkeeping, deterministic pyramid
//! dimensions and the frame-source/latency contract. The real-adapter probe
//! covers the GPU output and pixels.

use glam::Vec3;
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
    CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::{
    HiZFrameSource, RendererOptions, TerrainFrame, VegetationSettings, WgpuRenderer,
};

const WIDTH: u32 = 320;
const HEIGHT: u32 = 200;

fn terrain() -> Terrain {
    let mut config = TerrainConfig::new(1024.0, 4, 4, 100.0, 3).unwrap();
    config.base_segments = 4;
    Terrain::new(config, Heightmap::flat(9, 9, 0.5).unwrap()).unwrap()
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
    view.elapsed_seconds = 2.0;
    view
}

fn ground_camera() -> CameraFrame {
    CameraFrame::from_look_at(
        Vec3::new(0.0, 50.0, 0.0),
        Vec3::new(0.0, 50.0, -10.0),
        CAMERA_FOV_Y,
        CAMERA_NEAR,
        CAMERA_FAR,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid Hi-Z camera frame")
}

fn settings(gpu_culling: bool, occlusion_culling: bool) -> VegetationSettings {
    VegetationSettings {
        enabled: true,
        tufts_per_chunk: 32,
        max_instances: 100_000,
        max_distance: 300.0,
        shadow_caster_distance: 0.0,
        gpu_culling,
        occlusion_culling,
        ..VegetationSettings::default()
    }
}

fn terrain_frame<'a>(
    terrain: &'a Terrain,
    camera: &CameraFrame,
    settings: VegetationSettings,
) -> TerrainFrame<'a> {
    TerrainFrame::from_camera_frame(terrain, camera)
        .with_max_chunks(16)
        .with_vegetation(settings)
}

#[test]
fn occlusion_is_disabled_by_default_and_builds_no_pyramid_work() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let terrain = terrain();
    let camera = ground_camera();
    let view = view(camera.clone());
    let frame = terrain_frame(&terrain, &camera, settings(true, false));

    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &frame)
        .expect("frustum-only GPU cull");

    let hiz = renderer.hiz_occlusion_stats();
    println!("hiz disabled stats: {hiz:?}");
    assert!(!hiz.requested);
    assert!(hiz.supported, "NOOP exposes compute shaders");
    assert!(!hiz.active);
    assert_eq!(None, hiz.fallback_reason);
    assert_eq!(HiZFrameSource::None, hiz.frame_source);
    assert_eq!(0, hiz.build_workgroups);
    assert_eq!(0, hiz.tested);
    assert_eq!(0, hiz.culled);
    assert!(hiz.mip_count > 0, "resources exist but no work is encoded");

    let gpu = renderer.terrain_vegetation_gpu_culling_stats();
    assert!(gpu.active);
    assert!(!gpu.occlusion_requested);
    assert!(!gpu.occlusion_active);
    assert_eq!(0, gpu.occlusion_culled);
}

#[test]
fn occlusion_waits_for_depth_history_then_uses_the_previous_frame() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let terrain = terrain();
    let camera = ground_camera();
    let view = view(camera.clone());
    let frame = terrain_frame(&terrain, &camera, settings(true, true));

    // First frame: the depth target has never been rendered, so no pyramid is
    // built and the cull stays frustum-only.
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &frame)
        .expect("first Hi-Z frame");
    let first = renderer.hiz_occlusion_stats();
    println!("first Hi-Z frame: {first:?}");
    assert!(first.requested);
    assert!(first.supported);
    assert!(!first.active);
    assert_eq!(Some("no depth history"), first.fallback_reason);
    assert_eq!(HiZFrameSource::None, first.frame_source);
    assert_eq!(0, first.build_workgroups);
    assert_eq!(
        (WIDTH.div_ceil(2), HEIGHT.div_ceil(2)),
        (first.pyramid_width, first.pyramid_height)
    );
    assert!(first.mip_count > 0);

    let gpu = renderer.terrain_vegetation_gpu_culling_stats();
    assert!(gpu.active, "frustum-only GPU cull still runs");
    assert!(gpu.occlusion_requested);
    assert!(!gpu.occlusion_active);

    // Second identical frame: the previous depth is available and the camera
    // did not move, so the pyramid is built and consumed.
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &frame)
        .expect("second Hi-Z frame");
    let second = renderer.hiz_occlusion_stats();
    println!("second Hi-Z frame: {second:?}");
    assert!(second.requested);
    assert!(second.active, "{second:?}");
    assert_eq!(None, second.fallback_reason);
    assert_eq!(HiZFrameSource::PreviousFrame, second.frame_source);
    assert!(second.build_workgroups > 0);
    assert_eq!(
        (WIDTH.div_ceil(2), HEIGHT.div_ceil(2)),
        (second.pyramid_width, second.pyramid_height)
    );

    let gpu = renderer.terrain_vegetation_gpu_culling_stats();
    assert!(gpu.active);
    assert!(gpu.occlusion_requested);
    assert!(gpu.occlusion_active);
    // Counters are only filled by an explicit probe readback.
    assert_eq!(0, gpu.occlusion_culled);
}

#[test]
fn camera_change_falls_back_to_frustum_only_and_recovers() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let terrain = terrain();
    let camera = ground_camera();
    let frame = terrain_frame(&terrain, &camera, settings(true, true));

    renderer
        .render_with_terrain(&PreparedFrame::default(), &view(camera.clone()), &frame)
        .expect("seed depth frame");
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view(camera.clone()), &frame)
        .expect("stable Hi-Z frame");
    assert!(renderer.hiz_occlusion_stats().active);

    // A different camera. The previous depth belongs to the old view, so the
    // path must report the reason and not cull against stale depth.
    let moved = CameraFrame::from_look_at(
        Vec3::new(2.0, 50.0, -3.0),
        Vec3::new(0.0, 50.0, -15.0),
        CAMERA_FOV_Y,
        CAMERA_NEAR,
        CAMERA_FAR,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid moved camera");
    let moved_frame = terrain_frame(&terrain, &moved, settings(true, true));
    renderer
        .render_with_terrain(
            &PreparedFrame::default(),
            &view(moved.clone()),
            &moved_frame,
        )
        .expect("moved Hi-Z frame");
    let moved_stats = renderer.hiz_occlusion_stats();
    println!("moved Hi-Z frame: {moved_stats:?}");
    assert!(moved_stats.requested);
    assert!(!moved_stats.active);
    assert_eq!(Some("camera view changed"), moved_stats.fallback_reason);
    assert_eq!(HiZFrameSource::None, moved_stats.frame_source);
    assert_eq!(0, moved_stats.build_workgroups);

    // The moved frame now owns the depth target; a second frame with the same
    // camera recovers the pyramid.
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view(moved), &moved_frame)
        .expect("recovered Hi-Z frame");
    let recovered = renderer.hiz_occlusion_stats();
    assert!(recovered.active, "{recovered:?}");
    assert_eq!(None, recovered.fallback_reason);
}

#[test]
fn camera_change_uses_reprojection_when_enabled() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let terrain = terrain();
    let camera = ground_camera();
    let reprojected = VegetationSettings {
        occlusion_reprojection: true,
        ..settings(true, true)
    };
    let frame = terrain_frame(&terrain, &camera, reprojected);
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view(camera.clone()), &frame)
        .expect("seed depth frame");
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view(camera.clone()), &frame)
        .expect("stable Hi-Z frame");
    assert!(renderer.hiz_occlusion_stats().active);

    let moved = CameraFrame::from_look_at(
        Vec3::new(0.3, 50.1, -0.8),
        Vec3::new(0.0, 50.0, -10.0),
        CAMERA_FOV_Y,
        CAMERA_NEAR,
        CAMERA_FAR,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid moved camera");
    let moved_frame = terrain_frame(&terrain, &moved, reprojected);
    renderer
        .render_with_terrain(
            &PreparedFrame::default(),
            &view(moved.clone()),
            &moved_frame,
        )
        .expect("reprojected Hi-Z frame");
    let stats = renderer.hiz_occlusion_stats();
    println!("reprojected vegetation Hi-Z frame: {stats:?}");
    assert!(stats.requested);
    assert!(stats.camera_moved);
    assert!(stats.reprojection_requested);
    assert!(stats.reprojection_active);
    assert!(stats.active, "reprojection keeps the pyramid usable");
    assert_eq!(None, stats.fallback_reason);
    assert!(stats.build_workgroups > 0);
}

#[test]
fn empty_candidates_keep_the_culling_dispatch_off() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let terrain = terrain();
    let camera = ground_camera();
    let view = view(camera.clone());
    // Seed one depth frame with normal settings.
    let seeded = terrain_frame(&terrain, &camera, settings(false, false));
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &seeded)
        .expect("seed frame");

    let empty = terrain_frame(
        &terrain,
        &camera,
        VegetationSettings {
            max_instances: 0,
            ..settings(true, true)
        },
    );
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &empty)
        .expect("empty Hi-Z frame");

    let gpu = renderer.terrain_vegetation_gpu_culling_stats();
    assert!(gpu.requested);
    assert!(!gpu.active, "no candidates means no culling dispatch");
    assert_eq!(0, gpu.candidate_count);
    assert_eq!(0, gpu.dispatch_workgroups);
    assert!(!renderer.terrain_vegetation_active());
}
