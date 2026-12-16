//! NOOP coverage for the opt-in atmosphere path.
//!
//! The NOOP backend validates the atmosphere sky pipeline, its bind group and
//! the terrain group-2 uniform without creating a real GPU device. Pixel
//! acceptance lives in `atmosphere_gpu_probe.rs`.

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraView, Heightmap, LodCamera, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
};
use oncraft_wgpu_renderer::{
    AtmosphereSettings, HdrPostSettings, RendererOptions, SkyMode, TerrainFrame, WgpuRenderer,
};

const WIDTH: u32 = 320;
const HEIGHT: u32 = 200;

fn terrain() -> Terrain {
    let mut config = TerrainConfig::new(1024.0, 4, 4, 100.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::flat(9, 9, 0.5).unwrap();
    Terrain::new(config, heightmap).unwrap()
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

fn frame<'a>(terrain: &'a Terrain) -> TerrainFrame<'a> {
    TerrainFrame::new(
        terrain,
        [0.0, 120.0, 0.0],
        Mat4::IDENTITY,
        LodCamera::new(Vec3::ZERO),
    )
    .without_frustum()
}

#[test]
fn noop_atmosphere_sky_and_terrain_fog_pipelines_construct_and_toggle() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with atmosphere pipelines");
    let terrain = terrain();
    let prepared = PreparedFrame::default();
    let view = view();
    let plain = frame(&terrain).with_max_chunks(4);

    // Default terrain without atmosphere keeps the space sky.
    renderer
        .render_with_terrain(&prepared, &view, &plain)
        .expect("plain terrain frame");
    assert!(!renderer.terrain_atmosphere_active());
    assert_eq!(4, renderer.terrain_draw_count());

    // Opt-in atmosphere selects the sky pipeline and terrain group 2.
    let with_atmosphere = plain.clone().with_atmosphere(AtmosphereSettings::default());
    renderer
        .render_with_terrain(&prepared, &view, &with_atmosphere)
        .expect("atmosphere terrain frame");
    assert!(renderer.terrain_atmosphere_active());
    assert_eq!(4, renderer.terrain_draw_count());

    // Empty terrain with atmosphere still draws the sky but opens no terrain
    // pass.
    renderer
        .render_with_terrain(&prepared, &view, &with_atmosphere.clone().empty())
        .expect("empty atmosphere terrain frame");
    assert!(renderer.terrain_atmosphere_active());
    assert_eq!(0, renderer.terrain_draw_count());

    // HDR uses the atmosphere HDR pipeline and the same empty-frame rule.
    renderer
        .render_with_terrain_hdr(
            &prepared,
            &view,
            &with_atmosphere.clone().empty(),
            HdrPostSettings::default(),
        )
        .expect("HDR empty atmosphere frame");
    assert!(renderer.terrain_atmosphere_active());

    // without_atmosphere restores the space sky and the old terrain path.
    renderer
        .render_with_terrain(&prepared, &view, &plain.clone().without_atmosphere())
        .expect("atmosphere disabled again");
    assert!(!renderer.terrain_atmosphere_active());

    // A non-terrain render also clears the toggle.
    renderer
        .render_with_terrain(&prepared, &view, &with_atmosphere)
        .expect("atmosphere frame before default");
    assert!(renderer.terrain_atmosphere_active());
    renderer.render(&prepared, &view).expect("default frame");
    assert!(!renderer.terrain_atmosphere_active());
}

#[test]
fn noop_sky_mode_atmosphere_activates_the_analytic_sky_without_terrain() {
    let prepared = PreparedFrame::default();
    let view = view();
    let options = RendererOptions::headless_for_tests();
    assert_eq!(SkyMode::Space, options.sky_mode);

    let mut space =
        WgpuRenderer::new_headless(options, WIDTH, HEIGHT).expect("NOOP default space renderer");
    space.render(&prepared, &view).expect("space frame");
    assert!(!space.terrain_atmosphere_active());

    let mut outdoor = WgpuRenderer::new_headless(
        RendererOptions {
            sky_mode: SkyMode::Atmosphere,
            ..RendererOptions::headless_for_tests()
        },
        WIDTH,
        HEIGHT,
    )
    .expect("NOOP atmosphere fallback renderer");
    outdoor.render(&prepared, &view).expect("atmosphere frame");
    assert!(outdoor.terrain_atmosphere_active());
}
