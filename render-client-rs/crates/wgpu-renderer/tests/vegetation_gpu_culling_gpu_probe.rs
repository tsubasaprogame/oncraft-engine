//! Real-adapter probe for the opt-in GPU vegetation culling path.
//!
//! Renders the same deterministic grass scene twice — once with the CPU
//! frustum/budget path and once with the compute cull + indirect draw — and
//! checks:
//!
//! * the GPU path is active and dispatches the expected workgroup count;
//! * the GPU-written indirect arguments are plausible
//!   (`index_count = 18`, instance count inside the budget);
//! * the compact visible prefix is byte-identical to the CPU placement list;
//! * the two frames differ by at most the documented rounding tolerance;
//! * the default space path stays byte-identical afterwards.
//!
//! `#[ignore]`: requires a real Vulkan adapter. Run:
//! `cargo test -p oncraft-wgpu-renderer --test vegetation_gpu_culling_gpu_probe -- --ignored --nocapture`

use glam::Vec3;
use oncraft_client_core::{
    CameraView, Heightmap, LodCamera, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
};
use oncraft_wgpu_renderer::terrain_render::TerrainLodState;
use oncraft_wgpu_renderer::{
    place_vegetation_with_cache_and_frustum, Frustum, NativeBackend, RendererOptions, TerrainFrame,
    VegetationCellCache, VegetationSettings, WgpuRenderer,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;

/// Documented GPU/CPU tolerance. The compact list is byte-identical, so this
/// only absorbs driver-level rasterisation rounding in the shared pipeline.
const PIXEL_TOLERANCE: usize = 16;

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

fn wave_terrain() -> Terrain {
    let mut config = TerrainConfig::new(4096.0, 16, 16, 120.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::from_fn(33, 33, |x, z| {
        0.45 + 0.12 * ((x as f32 * 0.55).sin() * 0.5 + 0.5)
            + 0.08 * ((z as f32 * 0.37).cos() * 0.5 + 0.5)
    })
    .unwrap();
    Terrain::new(config, heightmap).unwrap()
}

fn gpu_settings(gpu_culling: bool) -> VegetationSettings {
    VegetationSettings {
        enabled: true,
        tufts_per_chunk: 128,
        max_instances: 65_536,
        min_height: 0.8,
        max_height: 1.4,
        min_width: 0.9,
        max_width: 1.5,
        min_distance: 0.0,
        max_distance: 400.0,
        near_radius: 100.0,
        near_density: 1.2,
        far_density: 0.001,
        density_falloff: 60.0,
        mid_distance: 70.0,
        mid_density_scale: 0.65,
        far_scale: 0.6,
        // No shadow retention: the colour frustum alone decides the set, so
        // the probe compares pure visibility.
        shadow_caster_distance: 0.0,
        alpha_cutoff: 0.35,
        wind_strength: 0.4,
        color_variation: 0.35,
        leaf_detail: 0.55,
        fog_density: 0.0002,
        fog_height_falloff: 0.0009,
        base_color: [0.035, 0.11, 0.025],
        tip_color: [0.20, 0.38, 0.09],
        frustum_culling: true,
        gpu_culling,
        occlusion_culling: false,
        occlusion_depth_bias: oncraft_wgpu_renderer::DEFAULT_HIZ_DEPTH_BIAS,
        occlusion_reprojection: false,
    }
}

fn relative_view(direction: Vec3) -> glam::Mat4 {
    use glam::camera::rh::{proj::directx, view::look_at_mat4};
    let view = look_at_mat4(Vec3::ZERO, direction, Vec3::Y);
    let projection = directx::perspective(
        std::f32::consts::FRAC_PI_3,
        WIDTH as f32 / HEIGHT as f32,
        0.5,
        50_000.0,
    );
    projection * view
}

fn changed_pixels(left: &[u8], right: &[u8], threshold: i32) -> usize {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    left.iter()
        .zip(right.iter())
        .filter(|(left, right)| {
            let difference = (0..3)
                .map(|channel| (i32::from(left[channel]) - i32::from(right[channel])).abs())
                .sum::<i32>();
            difference > threshold
        })
        .count()
}

#[test]
#[ignore]
fn gpu_vegetation_culling_matches_cpu_visibility_and_pixels() {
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
        println!("skipping GPU vegetation culling probe: no Vulkan adapter");
        return;
    };

    let prepared = PreparedFrame::default();
    let view = view();
    let terrain = wave_terrain();
    let ground = terrain
        .sample_at(0.0, 250.0)
        .expect("camera above the world")
        * terrain.config().height_scale;
    let camera = Vec3::new(0.0, ground + 2.0, 250.0);
    let target = Vec3::new(0.0, ground + 0.5, 150.0);
    let view_proj = relative_view(target - camera);
    let plain = TerrainFrame::new(
        &terrain,
        [
            f64::from(camera.x),
            f64::from(camera.y),
            f64::from(camera.z),
        ],
        view_proj,
        LodCamera::new(camera),
    )
    .with_max_chunks(64);

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    // CPU reference frame.
    let cpu_frame = plain.clone().with_vegetation(gpu_settings(false));
    renderer
        .render_with_terrain(&prepared, &view, &cpu_frame)
        .expect("CPU-culled vegetation frame");
    let cpu_pixels = renderer
        .read_offscreen_rgba()
        .expect("CPU vegetation readback")
        .2;
    let cpu_visible = renderer.terrain_vegetation_instances();
    let cpu_culling = renderer.terrain_vegetation_culling_stats();
    assert!(cpu_visible > 0, "the probe camera must see grass");
    assert!(
        cpu_culling.culled > 0,
        "the probe camera must cull grass behind it"
    );
    assert_eq!(cpu_culling.visible, cpu_visible);
    assert_eq!(
        false,
        renderer.terrain_vegetation_gpu_culling_stats().requested
    );

    // GPU path with the same scene and settings.
    let gpu_frame = plain.clone().with_vegetation(gpu_settings(true));
    renderer
        .render_with_terrain(&prepared, &view, &gpu_frame)
        .expect("GPU-culled vegetation frame");
    let gpu_pixels = renderer
        .read_offscreen_rgba()
        .expect("GPU vegetation readback")
        .2;

    let stats = renderer.terrain_vegetation_gpu_culling_stats();
    println!("gpu vegetation stats: {stats:?}");
    assert!(stats.requested);
    assert!(
        stats.supported,
        "Vulkan adapter must support compute + indirect"
    );
    assert!(stats.active, "GPU path must be active: {stats:?}");
    assert_eq!(None, stats.fallback_reason);
    assert!(stats.candidate_count > cpu_visible);
    assert_eq!(
        stats.candidate_count, cpu_culling.input,
        "all accepted candidates are uploaded for the GPU cull"
    );
    assert!(stats.indirect_draw);
    assert!(stats.dispatch_workgroups > 0);

    // Indirect arguments and compact prefix.
    let (visible, args) = renderer
        .read_terrain_vegetation_gpu_visible()
        .expect("GPU culling readback");
    println!(
        "indirect args: {args:?}, compact visible: {}",
        visible.len()
    );
    assert_eq!(18, args[0], "indexed draw index count");
    assert_eq!(0, args[2]);
    assert_eq!(0, args[3]);
    assert_eq!(0, args[4]);
    let drawn = args[1] as usize;
    assert!(drawn > 0, "GPU path must draw visible grass");
    assert!(drawn <= stats.candidate_count);
    assert!(drawn <= gpu_settings(true).max_instances);
    assert_eq!(drawn, visible.len(), "instance count matches the prefix");
    assert_eq!(
        drawn, cpu_visible,
        "GPU visible count must match the CPU reference"
    );

    // The compact list must be the same nearest-first CPU list, byte for byte.
    let plans = TerrainLodState::new().plan(&plain);
    let frustum = Frustum::from_planes(*plain.frustum.as_ref().expect("frame frustum").planes());
    let expected = place_vegetation_with_cache_and_frustum(
        &terrain,
        &plans,
        [
            f64::from(camera.x),
            f64::from(camera.y),
            f64::from(camera.z),
        ],
        gpu_settings(true),
        &mut VegetationCellCache::default(),
        Some(&frustum),
    );
    assert_eq!(expected.instances.len(), drawn);
    assert_eq!(
        &visible[..drawn],
        expected.instances.as_slice(),
        "GPU compact order must match the CPU nearest-first list"
    );
    assert_eq!(expected.culling.input, stats.candidate_count);

    // The two frames draw the same instances through the same pipeline.
    let changed = changed_pixels(&cpu_pixels, &gpu_pixels, 2);
    println!("CPU vs GPU vegetation changed pixels: {changed}");
    assert!(
        changed <= PIXEL_TOLERANCE,
        "GPU culling must preserve the CPU image, changed {changed}"
    );

    // The default space path is untouched after the compute/indirect frames.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after GPU culling frames"
    );
}
