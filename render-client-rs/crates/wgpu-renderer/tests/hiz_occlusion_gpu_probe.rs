//! Real-adapter probe for opt-in Hi-Z occlusion culling on the vegetation
//! GPU path.
//!
//! The same deterministic grass/terrain scene is rendered three times:
//!
//! 1. GPU frustum cull, occlusion off — seeds the depth target;
//! 2. GPU frustum cull again — the depth the Hi-Z frame will consume;
//! 3. GPU frustum cull with Hi-Z occlusion — same camera, so the pyramid comes
//!    from frame 2.
//!
//! The probe checks that occlusion is active, that the frustum-visible list
//! shrinks, that the GPU atomic counters match, and that the final image is
//! byte-identical to the frustum-only frame (conservative max-depth must never
//! hide a visible tuft).
//!
//! `#[ignore]`: requires a real Vulkan adapter. Run:
//! `cargo test -p oncraft-wgpu-renderer --test hiz_occlusion_gpu_probe -- --ignored --nocapture`

use glam::Vec3;
use oncraft_client_core::{
    CameraView, Heightmap, LodCamera, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
};
use oncraft_wgpu_renderer::{
    HiZFrameSource, NativeBackend, RendererOptions, TerrainFrame, VegetationSettings, WgpuRenderer,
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

fn settings() -> VegetationSettings {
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
        gpu_culling: true,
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
fn hiz_occlusion_culls_instances_without_changing_pixels() {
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
        println!("skipping Hi-Z occlusion probe: no Vulkan adapter");
        return;
    };

    let prepared = PreparedFrame::default();
    let view = view();
    let terrain = wave_terrain();
    let ground = terrain
        .sample_at(0.0, 250.0)
        .expect("camera above the world")
        * terrain.config().height_scale;
    let camera = Vec3::new(0.0, ground + 0.7, 250.0);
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
    let frustum_frame = plain.clone().with_vegetation(settings());
    let hiz_frame = plain.clone().with_vegetation(VegetationSettings {
        occlusion_culling: true,
        occlusion_depth_bias: 0.0001,
        ..settings()
    });

    renderer.render(&prepared, &view).expect("baseline frame");
    let baseline = renderer.read_offscreen_rgba().expect("baseline readback").2;

    // Frame 1: frustum-only GPU cull, seeds the depth target.
    renderer
        .render_with_terrain(&prepared, &view, &frustum_frame)
        .expect("frustum-only seed frame");
    assert!(
        renderer.hiz_occlusion_stats().fallback_reason == Some("no depth history")
            || !renderer.hiz_occlusion_stats().requested,
        "sanity: the frustum-only frame does not request Hi-Z"
    );

    let frustum_seed_pixels = renderer
        .read_offscreen_rgba()
        .expect("frustum-only seed readback")
        .2;
    // Frame 2: frustum-only again. This depth is what frame 3 consumes.
    renderer
        .render_with_terrain(&prepared, &view, &frustum_frame)
        .expect("frustum-only depth frame");
    let frustum_pixels = renderer
        .read_offscreen_rgba()
        .expect("frustum-only readback")
        .2;
    println!(
        "control frustum-only frame-to-frame changed pixels: {}",
        changed_pixels(&frustum_seed_pixels, &frustum_pixels)
    );
    let (_, frustum_args) = renderer
        .read_terrain_vegetation_gpu_visible()
        .expect("frustum-only GPU readback");
    let frustum_visible = frustum_args[1] as usize;
    assert!(frustum_visible > 0, "the probe camera must see grass");

    // Frame 3: the same scene and camera with Hi-Z occlusion. Frame 2 supplied
    // the previous-frame depth.
    renderer
        .render_with_terrain(&prepared, &view, &hiz_frame)
        .expect("Hi-Z occlusion frame");
    let hiz_pixels = renderer.read_offscreen_rgba().expect("Hi-Z readback").2;
    let (visible, args) = renderer
        .read_terrain_vegetation_gpu_visible()
        .expect("Hi-Z GPU readback");
    let counters = renderer
        .read_hiz_occlusion_stats()
        .expect("Hi-Z atomic counter readback");
    let stats = renderer.hiz_occlusion_stats();
    let gpu = renderer.terrain_vegetation_gpu_culling_stats();
    println!("Hi-Z stats: {stats:?}");
    println!("Hi-Z counters: {counters:?}");
    println!("GPU culling stats: {gpu:?}");
    println!(
        "frustum visible {frustum_visible}, Hi-Z visible {} (args {args:?})",
        args[1]
    );

    assert!(stats.requested);
    assert!(stats.supported);
    assert!(stats.active, "Hi-Z must be active: {stats:?}");
    assert_eq!(None, stats.fallback_reason);
    assert_eq!(HiZFrameSource::PreviousFrame, stats.frame_source);
    assert!(stats.mip_count > 0);
    assert_eq!(WIDTH.div_ceil(2), stats.pyramid_width);
    assert_eq!(HEIGHT.div_ceil(2), stats.pyramid_height);
    assert!(stats.build_workgroups > 0);
    assert!(
        stats.tested > 0,
        "frustum-visible tufts must reach the test"
    );
    assert!(stats.culled > 0, "the terrain must occlude some tufts");
    assert_eq!(stats.tested, counters[0]);
    assert_eq!(stats.culled, counters[1]);
    assert!(gpu.occlusion_active);
    assert_eq!(stats.culled as usize, gpu.occlusion_culled);

    let hiz_visible = args[1] as usize;
    assert_eq!(hiz_visible, visible.len());
    assert!(
        hiz_visible < frustum_visible,
        "Hi-Z must draw fewer instances than frustum-only: {hiz_visible} vs {frustum_visible}"
    );

    let changed = changed_pixels(&frustum_pixels, &hiz_pixels);
    println!("frustum vs Hi-Z changed pixels: {changed}");
    assert_eq!(
        0, changed,
        "a conservative Hi-Z cull must not change a single pixel"
    );

    // The default path is untouched after the compute/indirect frames.
    renderer
        .render(&prepared, &view)
        .expect("final default frame");
    let final_default = renderer
        .read_offscreen_rgba()
        .expect("final default readback")
        .2;
    assert_eq!(
        baseline, final_default,
        "the default path must stay identical after Hi-Z frames"
    );
}
