//! CPU frustum-culling integration on the NOOP backend.
//!
//! The unit tests in `culling.rs` cover plane extraction and the intersection
//! math; this file proves the renderer paths actually consume the pass:
//!
//! * vegetation drops grass behind the camera and reports the counters;
//! * the opt-in PBR cull keeps the visible prop and drops the one behind the
//!   camera while preserving the default unculled frame;
//! * the ship batch culls on the legacy `CameraView` path.
//!
//! All frames are prepared but never submitted to a real GPU, so the checks
//! are deterministic and fast.

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, PreparedShip, Terrain, TerrainConfig,
    ViewDescription, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::{
    Material, PbrDraw, PbrFrame, RendererOptions, TerrainFrame, VegetationSettings, WgpuRenderer,
};

const WIDTH: u32 = 320;
const HEIGHT: u32 = 200;

fn terrain() -> Terrain {
    let mut config = TerrainConfig::new(1024.0, 4, 4, 100.0, 3).unwrap();
    config.base_segments = 4;
    Terrain::new(config, Heightmap::flat(9, 9, 0.5).unwrap()).unwrap()
}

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

fn ground_camera() -> CameraFrame {
    // Eye 50 m above the flat sheet (which sits at y = 0.5 * 100), looking
    // along -Z. Grass in front is visible; grass behind is not.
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

fn vegetation_settings() -> VegetationSettings {
    VegetationSettings {
        enabled: true,
        tufts_per_chunk: 32,
        max_instances: 100_000,
        max_distance: 120.0,
        shadow_caster_distance: 0.0,
        ..VegetationSettings::default()
    }
}

#[test]
fn vegetation_culling_stats_match_the_uploaded_instances() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let terrain = terrain();
    let frame = ground_camera();
    let mut view = view().with_camera_frame(frame);
    view.elapsed_seconds = 2.0;
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(16)
        .with_vegetation(vegetation_settings());

    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &terrain_frame)
        .expect("vegetated terrain frame");

    let instances = renderer.terrain_vegetation_instances();
    let stats = renderer.terrain_vegetation_culling_stats();
    assert!(instances > 0, "visible grass must survive the cull");
    assert!(stats.input > 0);
    assert!(
        stats.culled > 0,
        "grass behind the ground camera must be culled"
    );
    assert_eq!(stats.visible, instances);
    assert_eq!(stats.input, stats.visible + stats.culled);
    assert_eq!(0, stats.invalid);
    assert_eq!(
        stats.visible,
        stats.lod_counts[0] + stats.lod_counts[1],
        "visible near/mid bands must partition the uploaded list"
    );

    // Disabling the frustum in settings keeps the legacy list; the frame's
    // `without_frustum` also disables the pass.
    let unculled = terrain_frame.with_vegetation(VegetationSettings {
        frustum_culling: false,
        ..vegetation_settings()
    });
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &unculled)
        .expect("unculled vegetation frame");
    let unculled_stats = renderer.terrain_vegetation_culling_stats();
    assert_eq!(0, unculled_stats.culled);
    assert_eq!(unculled_stats.input, unculled_stats.visible);
    assert_eq!(
        unculled_stats.visible,
        renderer.terrain_vegetation_instances()
    );
}

#[test]
fn vegetation_shadow_retention_keeps_near_offscreen_casters() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let terrain = terrain();
    let frame = ground_camera();
    let view = view().with_camera_frame(frame);
    let base = TerrainFrame::from_camera_frame(&terrain, &frame).with_max_chunks(16);

    // Without a caster budget, the colour frustum also decides the caster set.
    let no_casters = base.clone().with_vegetation(VegetationSettings {
        max_distance: 300.0,
        shadow_caster_distance: 0.0,
        ..vegetation_settings()
    });
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &no_casters)
        .expect("vegetation without shadow retention");
    let (culled_without, casters_without) = (
        renderer.terrain_vegetation_culling_stats().culled,
        renderer.terrain_vegetation_shadow_casters(),
    );

    // Within 60 m, off-frustum tufts are retained for the shared CSM.
    let with_casters = base.with_vegetation(VegetationSettings {
        max_distance: 300.0,
        shadow_caster_distance: 60.0,
        ..vegetation_settings()
    });
    renderer
        .render_with_terrain(&PreparedFrame::default(), &view, &with_casters)
        .expect("vegetation with shadow retention");
    let stats = renderer.terrain_vegetation_culling_stats();
    let instances = renderer.terrain_vegetation_instances();
    let casters = renderer.terrain_vegetation_shadow_casters();

    assert_eq!(stats.visible, instances);
    assert_eq!(stats.input, stats.visible + stats.culled);
    assert_eq!(0, stats.invalid);
    assert_eq!(stats.visible, stats.lod_counts[0] + stats.lod_counts[1]);
    assert!(
        stats.culled > 0,
        "tufts beyond shadow_caster_distance must still be culled"
    );
    assert!(
        stats.culled < culled_without,
        "shadow retention must keep some off-frustum tufts"
    );
    assert!(
        casters > casters_without,
        "retained off-frustum tufts must join the caster prefix: {casters} vs {casters_without}"
    );
    assert!(casters <= instances);
}

#[test]
fn pbr_culling_is_opt_in_and_drops_offscreen_props() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let view = view();
    let camera = &view.current;
    let target = camera.target();
    let eye = camera.eye();
    let forward = (target - eye).normalize_or_zero();
    let behind = eye - forward * 100.0;
    let material = Material::new([0.5, 0.5, 0.5, 1.0], 0.0, 0.6, [0.0; 3]);
    let draws = vec![
        PbrDraw::cube(Mat4::from_translation(target), material),
        PbrDraw::cube(Mat4::from_translation(behind), material),
    ];
    let frame = PreparedFrame::default();

    let unculled = PbrFrame::with_draws(Default::default(), draws.clone());
    renderer
        .render_with_pbr(&frame, &view, &unculled)
        .expect("unculled PBR frame");
    assert_eq!(2, renderer.pbr_culling_stats().input);
    assert_eq!(2, renderer.pbr_culling_stats().visible);
    assert_eq!(0, renderer.pbr_culling_stats().culled);

    let culled = PbrFrame::with_draws(Default::default(), draws).with_frustum_culling(true);
    renderer
        .render_with_pbr(&frame, &view, &culled)
        .expect("culled PBR frame");
    let stats = renderer.pbr_culling_stats();
    assert_eq!(2, stats.input);
    assert_eq!(1, stats.visible);
    assert_eq!(1, stats.culled);
    assert_eq!(0, stats.invalid);
}

fn ship(id: &str, x: f32, y: f32, player: bool) -> PreparedShip {
    PreparedShip {
        id: id.to_string(),
        x,
        y,
        heading: 0.0,
        model_id: "mk1".to_string(),
        player,
    }
}

#[test]
fn ship_culling_keeps_the_visible_ship_and_drops_the_one_behind() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer");
    let view = view();
    let camera = &view.current;
    // Map y maps to world -z, so `y < 0` is behind the default camera.
    let behind_y = -(camera.eye().z + 50.0) * 10.0;
    let prepared = PreparedFrame {
        visible: vec![
            ship("player", 0.0, 0.0, true),
            ship("offscreen", 0.0, behind_y, false),
        ],
        bodies: Vec::new(),
        culled: 0,
        star_position: None,
    };
    renderer
        .render(&prepared, &view)
        .expect("ship frame on the legacy camera path");
    let stats = renderer.ship_culling_stats();
    assert_eq!(2, stats.input);
    assert_eq!(1, stats.visible);
    assert_eq!(1, stats.culled);
    assert_eq!(0, stats.invalid);
}
