//! NOOP coverage for the optional `CameraFrame` shared by PBR and terrain.
//!
//! The NOOP backend validates shaders, layouts, bind groups and render passes
//! without creating pixels. This test proves that a custom frame is accepted
//! end-to-end, that the renderer rejects a terrain frame built from a different
//! camera, and that dropping back to `CameraView` keeps the default path valid.

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, Heightmap, PreparedFrame, Terrain, TerrainConfig, ViewDescription,
    CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::{
    CsmSettings, DirectionalLight, HdrPostSettings, Material, PbrDraw, PbrFrame, RenderError,
    RendererOptions, TerrainFrame, WgpuRenderer,
};

const WIDTH: u32 = 320;
const HEIGHT: u32 = 200;

fn terrain() -> Terrain {
    let mut config = TerrainConfig::new(2_048.0, 8, 8, 80.0, 3).unwrap();
    config.base_segments = 4;
    let heightmap = Heightmap::flat(17, 17, 0.4).unwrap();
    Terrain::new(config, heightmap).unwrap()
}

fn camera_frame() -> CameraFrame {
    CameraFrame::from_look_at(
        Vec3::new(256.0, 120.0, 512.0),
        Vec3::new(256.0, 80.0, 0.0),
        CAMERA_FOV_Y,
        CAMERA_NEAR,
        CAMERA_FAR,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid camera frame")
}

fn custom_view(frame: CameraFrame) -> ViewDescription {
    let mut view =
        ViewDescription::new(CameraView::default(), WIDTH, HEIGHT).with_camera_frame(frame);
    view.elapsed_seconds = 2.0;
    view
}

fn pbr(frame: &CameraFrame) -> PbrFrame {
    let world = Mat4::from_scale_rotation_translation(
        Vec3::splat(8.0),
        glam::Quat::from_rotation_y(0.4),
        Vec3::new(256.0, 90.0, 8.0),
    );
    PbrFrame::with_draws(
        DirectionalLight::default(),
        vec![PbrDraw::cube(
            frame.render_model(world),
            Material::new([0.8, 0.5, 0.2, 1.0], 0.0, 0.5, [0.0; 3]),
        )],
    )
    .with_shadows(true)
}

#[test]
fn noop_custom_camera_frame_prepares_pbr_and_terrain_with_one_camera() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with a custom camera frame");

    let terrain = terrain();
    let frame = camera_frame();
    let view = custom_view(frame);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame)
        .with_max_chunks(16)
        .with_shadows(CsmSettings::default());
    let pbr_frame = pbr(&frame);
    let prepared = PreparedFrame::default();

    renderer
        .render_with_pbr_and_terrain(&prepared, &view, &pbr_frame, &terrain_frame)
        .expect("custom-frame PBR + terrain frame");
    assert!(renderer.terrain_draw_count() > 0);
    assert_eq!(4, renderer.terrain_shadow_cascades());

    renderer
        .render_with_pbr_and_terrain_hdr(
            &prepared,
            &view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
        )
        .expect("custom-frame HDR PBR + terrain frame");
    assert!(renderer.terrain_draw_count() > 0);

    // Dropping the custom frame returns to the untouched default path.
    let default_view = ViewDescription::new(CameraView::default(), WIDTH, HEIGHT);
    renderer
        .render(&prepared, &default_view)
        .expect("default frame after a custom-frame scene");
    assert_eq!(0, renderer.terrain_draw_count());
}

#[test]
fn noop_custom_frame_rejects_a_mismatched_terrain_matrix() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with a custom camera frame");

    let terrain = terrain();
    let frame = camera_frame();
    let view = custom_view(frame);
    let prepared = PreparedFrame::default();

    // Hand-built terrain camera: not derived from the frame, so the renderer
    // must refuse to draw two cameras in one frame.
    let mismatched = TerrainFrame::new(
        &terrain,
        [0.0, 0.0, 0.0],
        frame.view_proj,
        frame.lod_camera(),
    );

    let error = renderer
        .render_with_terrain(&prepared, &view, &mismatched)
        .expect_err("mismatched terrain camera must be rejected");
    assert!(
        matches!(error, RenderError::Validation(ref message) if message.contains("custom camera frame")),
        "unexpected error: {error:?}"
    );
}

#[test]
fn noop_skinned_draws_share_the_pbr_terrain_color_and_depth_pass() {
    use oncraft_wgpu_renderer::{bar_mesh, SkinnedDraw, SkinnedFrame, SkinnedMeshHandle};

    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with skinned draws");

    let terrain = terrain();
    let frame = camera_frame();
    let view = custom_view(frame);
    let terrain_frame = TerrainFrame::from_camera_frame(&terrain, &frame).with_max_chunks(16);
    let pbr_frame = pbr(&frame);
    let prepared = PreparedFrame::default();
    let skinned = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![bar_mesh()],
        vec![SkinnedDraw::new(
            "bar",
            SkinnedMeshHandle::new(0),
            frame.render_model(Mat4::from_translation(Vec3::new(256.0, 90.0, 8.0))),
            Material::new([0.2, 0.9, 0.4, 1.0], 0.1, 0.4, [0.0; 3]),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )],
    );

    renderer
        .render_with_pbr_and_terrain_hdr_and_skinned(
            &prepared,
            &view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
            Some(&skinned),
        )
        .expect("custom-frame HDR PBR + terrain + skinned frame");
    assert_eq!(1, renderer.skinned_draw_count());
    assert!(renderer.terrain_draw_count() > 0);

    // The same call without skinned data must restore the old path exactly.
    renderer
        .render_with_pbr_and_terrain_hdr(
            &prepared,
            &view,
            &pbr_frame,
            &terrain_frame,
            HdrPostSettings::default(),
        )
        .expect("existing HDR PBR + terrain frame stays valid");
    assert_eq!(0, renderer.skinned_draw_count());
}

#[test]
fn noop_custom_frame_validation_error_is_reported_before_encoding() {
    let mut renderer =
        WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), WIDTH, HEIGHT)
            .expect("NOOP renderer with a custom camera frame");

    let mut frame = camera_frame();
    frame.far = frame.near;
    let view = custom_view(frame);
    let prepared = PreparedFrame::default();

    let error = renderer
        .render(&prepared, &view)
        .expect_err("invalid custom frame must be rejected");
    assert!(
        matches!(error, RenderError::Validation(ref message) if message.contains("far")),
        "unexpected error: {error:?}"
    );
}
