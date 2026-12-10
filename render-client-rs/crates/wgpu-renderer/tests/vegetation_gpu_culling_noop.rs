//! NOOP coverage for the opt-in GPU vegetation culling path.
//!
//! The NOOP adapter advertises the downlevel compute and indirect flags, so the
//! renderer builds the three compute pipelines, the storage bind group and the
//! indirect draw while validating every descriptor. Compute is not executed, so
//! these tests assert dispatch/fallback bookkeeping rather than GPU output; the
//! real-adapter probe compares the compact list and pixels.

use glam::Vec3;
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
    CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::{
    CsmSettings, RendererOptions, TerrainFrame, VegetationSettings, WgpuRenderer,
    VEGETATION_CULLING_WORKGROUP_SIZE,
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
    .expect("valid culling camera frame")
}

fn gpu_settings() -> VegetationSettings {
    VegetationSettings {
        enabled: true,
        tufts_per_chunk: 32,
        max_instances: 100_000,
        max_distance: 300.0,
        shadow_caster_distance: 0.0,
        gpu_culling: true,
        ..VegetationSettings::default()
    }
}

#[test]
fn gpu_culling_prepares_compute_and_indirect_on_noop() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let terrain = terrain();
    let camera = ground_camera();
    let view = view(camera);
    let frame = TerrainFrame::from_camera_frame(&terrain, &camera)
        .with_max_chunks(16)
        .with_vegetation(gpu_settings());

    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &frame)
        .expect("GPU-culled vegetation frame");

    let stats = renderer.terrain_vegetation_gpu_culling_stats();
    let culling = renderer.terrain_vegetation_culling_stats();
    println!("gpu culling stats: {stats:?}");
    assert!(stats.requested, "settings asked for the GPU path");
    assert!(stats.supported, "NOOP advertises compute + indirect");
    assert!(stats.active, "a non-empty frame must use the GPU path");
    assert_eq!(None, stats.fallback_reason);
    assert!(stats.candidate_count > 0);
    assert_eq!(
        culling.input, stats.candidate_count,
        "every accepted CPU candidate is uploaded for the GPU cull"
    );
    assert_eq!(
        stats.dispatch_workgroups,
        (stats.candidate_count as u32).div_ceil(VEGETATION_CULLING_WORKGROUP_SIZE)
    );
    assert!(stats.indirect_draw);
    assert!(stats.output_capacity >= stats.candidate_count);
    assert_eq!(stats.cpu_visible, renderer.terrain_vegetation_instances());
    assert_eq!(stats.cpu_culled, culling.culled);
    assert!(culling.culled > 0, "grass behind the camera must be culled");
    assert!(renderer.terrain_vegetation_active());
}

#[test]
fn gpu_culling_empty_input_opens_no_pass() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let terrain = terrain();
    let camera = ground_camera();
    let view = view(camera);
    let frame = TerrainFrame::from_camera_frame(&terrain, &camera)
        .with_max_chunks(16)
        .with_vegetation(VegetationSettings {
            max_instances: 0,
            ..gpu_settings()
        });

    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &frame)
        .expect("empty GPU vegetation frame");

    let stats = renderer.terrain_vegetation_gpu_culling_stats();
    assert!(stats.requested);
    assert!(stats.supported);
    assert!(!stats.active, "no candidates means no compute dispatch");
    assert_eq!(0, stats.candidate_count);
    assert_eq!(0, stats.dispatch_workgroups);
    assert!(!stats.indirect_draw);
    assert!(!renderer.terrain_vegetation_active());
}

#[test]
fn gpu_culling_keeps_per_cascade_shadow_casters_on_the_cpu_path() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let terrain = terrain();
    let camera = ground_camera();
    let view = view(camera);
    let frame = TerrainFrame::from_camera_frame(&terrain, &camera)
        .with_max_chunks(16)
        .with_vegetation(VegetationSettings {
            shadow_caster_distance: 60.0,
            ..gpu_settings()
        })
        .with_shadows(CsmSettings::default());

    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &frame)
        .expect("GPU vegetation with shadows");

    let stats = renderer.terrain_vegetation_gpu_culling_stats();
    assert!(stats.active);
    assert!(stats.indirect_draw);
    let instances = renderer.terrain_vegetation_instances();
    let casters = renderer.terrain_vegetation_shadow_casters();
    assert!(instances > 0);
    assert!(casters > 0, "near tufts must still be shadow casters");
    assert!(casters <= instances);
    assert_eq!(
        0,
        renderer.terrain_vegetation_culling_stats().invalid,
        "the shader and the CPU prefix only see finite candidates"
    );
}
