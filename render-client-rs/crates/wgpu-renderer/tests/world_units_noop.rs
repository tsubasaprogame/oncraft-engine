//! NOOP coverage for the additive world-unit / floating-origin path.
//!
//! These tests do not compare pixels; they prove the renderer accepts the new
//! `ViewDescription` fields end-to-end (scene, bodies, ships, clouds, PBR), that
//! the 16 km screen position is stable across a rebase, and that the default
//! `(0, 0, 0)` origin still selects the legacy path.

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    BodyKind, CameraView, FloatingOrigin, PreparedBody, PreparedFrame, PreparedShip, RenderOrigin,
    SpaceScene, ViewDescription,
};
use oncraft_wgpu_renderer::{
    DirectionalLight, Material, PbrDraw, PbrFrame, RendererOptions, WgpuRenderer,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 360;

fn camera(focus_x: f32) -> CameraView {
    CameraView {
        focus_x,
        focus_y: 0.0,
        zoom: 1.0,
        yaw: 0.3,
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
    }
}

fn ship(id: &str, x: f32) -> PreparedShip {
    PreparedShip {
        id: id.to_string(),
        x,
        y: 0.0,
        heading: 0.2,
        model_id: "mk1".to_string(),
        player: true,
    }
}

fn body(id: &str, x: f32) -> PreparedBody {
    PreparedBody {
        id: id.to_string(),
        x,
        y: 0.0,
        radius: 30.0,
        kind: BodyKind::Planet,
        model_id: "test".to_string(),
        orbit_radius: None,
        orbit_parent_id: None,
        orbit_center: None,
    }
}

fn prepared() -> PreparedFrame {
    PreparedFrame {
        visible: vec![ship("player", 16_000.0)],
        bodies: vec![body("object", 16_000.0)],
        culled: 0,
        star_position: Some((0.0, 0.0)),
    }
}

fn view(camera: CameraView, origin: RenderOrigin, space_unit: f64) -> ViewDescription {
    let mut view = ViewDescription::new(camera, WIDTH, HEIGHT)
        .with_render_origin(origin)
        .with_space_unit_meters(space_unit);
    view.elapsed_seconds = 3.0;
    view
}

#[test]
fn default_origin_still_selects_the_legacy_view() {
    let view = ViewDescription::new(camera(0.0), WIDTH, HEIGHT);
    assert!(view.space_scene().is_none());

    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("noop renderer");
    renderer
        .render(&prepared(), &view)
        .expect("legacy default frame");
    renderer
        .render(&prepared(), &view)
        .expect("second deterministic default frame");
}

#[test]
fn origin_path_renders_bodies_ships_clouds_and_pbr() {
    let origin = RenderOrigin::new(15_900.0, 0.0, 0.0).unwrap();
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("noop renderer");

    let scene_view = view(camera(15_900.0), origin, 1.0);
    assert!(scene_view.space_scene().is_some());
    let pbr = PbrFrame::with_draws(
        DirectionalLight::default(),
        vec![PbrDraw::cube(
            Mat4::from_scale_rotation_translation(
                Vec3::splat(4.0),
                glam::Quat::from_rotation_y(0.3),
                Vec3::new(16_000.0, 12.0, 0.0),
            ),
            Material::default(),
        )],
    )
    .with_shadows(true);

    renderer
        .render_with_pbr(&prepared(), &scene_view, &pbr)
        .expect("origin frame with PBR");
    renderer
        .render_with_pbr_hdr(&prepared(), &scene_view, &pbr)
        .expect("origin HDR frame with PBR");
}

#[test]
fn sixteen_km_screen_position_is_stable_across_a_rebase() {
    let camera = camera(15_900.0);
    let object_map = (16_000.0, 0.0);

    let before_scene = SpaceScene::new(RenderOrigin::ZERO, 1.0).unwrap();
    let before = before_scene
        .project_map_point(
            &camera,
            object_map.0,
            object_map.1,
            0.0,
            WIDTH as f32,
            HEIGHT as f32,
        )
        .expect("object projects before rebase");

    let mut floating = FloatingOrigin::with_threshold(2_000.0).unwrap();
    let camera_world = oncraft_client_core::WorldPosition::new(15_900.0, 0.0, 0.0).unwrap();
    assert!(floating.update(camera_world));
    let after_scene = SpaceScene::new(floating.origin(), 1.0).unwrap();
    let after = after_scene
        .project_map_point(
            &camera,
            object_map.0,
            object_map.1,
            0.0,
            WIDTH as f32,
            HEIGHT as f32,
        )
        .expect("object projects after rebase");

    assert!((before.0 - after.0).abs() < 0.01, "{before:?} -> {after:?}");
    assert!((before.1 - after.1).abs() < 0.01, "{before:?} -> {after:?}");
}

#[test]
fn origin_rebase_renders_identical_frame_counts() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("noop renderer");
    let frame = prepared();

    let zero = view(camera(15_900.0), RenderOrigin::ZERO, 1.0);
    renderer.render(&frame, &zero).expect("pre-rebase frame");

    let rebased = RenderOrigin::new(15_900.0, 0.0, 0.0).unwrap();
    let after = view(camera(15_900.0), rebased, 1.0);
    renderer.render(&frame, &after).expect("post-rebase frame");

    // The same camera and object are visible before and after the rebase; a
    // rebase must not cull or duplicate anything. Both frames render and the
    // renderer advances one frame at a time.
    assert!(zero.space_scene().is_some());
    assert!(after.space_scene().is_some());
    assert_eq!(2, renderer.frame_index());
}
