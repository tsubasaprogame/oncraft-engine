//! NOOP checks for the static imported-model scene path.
//!
//! NOOP validates pipelines, bind groups, buffers and render passes without a
//! real GPU. Pixel output stays a GPU-probe concern; these tests prove the
//! scene uploads once and is encoded into the PBR colour/depth pass.

use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraFrame, CameraView, PreparedFrame, ViewDescription, CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR,
};
use oncraft_wgpu_renderer::{
    ModelAlphaMode, ModelDraw, ModelFilter, ModelInstanceDraw, ModelInstanceFrame, ModelMaterial,
    ModelMesh, ModelScene, ModelSceneError, ModelTexture, ModelWrap, RendererOptions, Vertex,
    WgpuRenderer,
};

fn view(width: u32, height: u32) -> ViewDescription {
    ViewDescription::new(CameraView::default(), width, height)
}

fn custom_view(width: u32, height: u32) -> ViewDescription {
    let frame = CameraFrame::from_look_at(
        Vec3::new(2.0, 3.0, 5.0),
        Vec3::new(0.0, 0.5, 0.0),
        CAMERA_FOV_Y,
        CAMERA_NEAR,
        CAMERA_FAR,
        width as f32,
        height as f32,
    )
    .expect("valid camera frame");
    let mut view = ViewDescription::new(
        CameraView {
            view_width: width as f32,
            view_height: height as f32,
            ..CameraView::default()
        },
        width,
        height,
    )
    .with_camera_frame(frame);
    view.elapsed_seconds = 2.0;
    view
}

fn triangle_mesh() -> ModelMesh {
    ModelMesh {
        vertices: vec![
            Vertex {
                position: [0.0, 0.0, 0.0],
                normal: [0.0, 1.0, 0.0],
                uv: [0.0, 0.0],
            },
            Vertex {
                position: [1.0, 0.0, 0.0],
                normal: [0.0, 1.0, 0.0],
                uv: [1.0, 0.0],
            },
            Vertex {
                position: [0.0, 1.0, 0.0],
                normal: [0.0, 1.0, 0.0],
                uv: [0.0, 1.0],
            },
        ],
        indices: vec![0, 1, 2],
    }
}

fn scene_with_texture() -> ModelScene {
    ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [0.9, 0.4, 0.2, 1.0],
            base_color_texture: Some(0),
            ..ModelMaterial::default()
        }],
        textures: vec![ModelTexture {
            width: 2,
            height: 2,
            rgba: vec![
                255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 0, 255,
            ],
            wrap_s: ModelWrap::Repeat,
            wrap_t: ModelWrap::Repeat,
            mag_filter: ModelFilter::Linear,
            min_filter: ModelFilter::Linear,
            srgb: true,
        }],
        draws: vec![
            ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::from_translation(Vec3::new(-1.0, 0.0, 0.0)),
            },
            ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::from_translation(Vec3::new(1.0, 0.0, 0.0)),
            },
        ],
    }
}

#[test]
fn noop_model_scene_uploads_and_draws_static_geometry() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let scene = scene_with_texture();

    let stats = renderer
        .set_model_scene(Some(&scene))
        .expect("scene uploads on NOOP");
    assert_eq!(2, stats.draws);
    assert_eq!(1, stats.meshes);
    assert_eq!(1, stats.textures);
    assert_eq!(2, stats.triangles);
    assert_eq!(2, renderer.model_scene_draw_count());
    assert_eq!(2, renderer.model_scene_triangle_count());

    renderer
        .render_with_presentation(&PreparedFrame::default(), &view(320, 200), None)
        .expect("model scene encodes inside the PBR node");
    assert_eq!(2, renderer.model_scene_draw_count());

    renderer
        .set_model_scene(None)
        .expect("clearing a scene is infallible");
    assert_eq!(0, renderer.model_scene_draw_count());
    renderer
        .render_with_presentation(&PreparedFrame::default(), &view(320, 200), None)
        .expect("legacy frame still encodes");
}

#[test]
fn noop_dynamic_models_upload_once_and_report_draws() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let scene = scene_with_texture();

    let ship = renderer
        .register_model_asset("ship", &scene)
        .expect("ship uploads on NOOP");
    assert_eq!(2, ship.draws);
    let station = renderer
        .register_model_asset("station", &scene)
        .expect("station uploads on NOOP");
    assert_eq!(2, station.draws);
    assert_eq!(2, renderer.registered_model_count());
    assert!(matches!(
        renderer.register_model_asset("ship", &scene),
        Err(ModelSceneError::DuplicateModelId(_))
    ));

    let frame = ModelInstanceFrame::with_instances(vec![
        ModelInstanceDraw::new("ship-a", "ship", Mat4::IDENTITY),
        ModelInstanceDraw::new(
            "ship-b",
            "ship",
            Mat4::from_translation(Vec3::new(2.0, 0.0, 0.0)),
        ),
        ModelInstanceDraw::new(
            "station-a",
            "station",
            Mat4::from_translation(Vec3::new(0.0, 1.0, 0.0)),
        ),
        ModelInstanceDraw::new("ghost", "missing", Mat4::IDENTITY),
    ]);
    let stats = renderer.set_model_instances(Some(&frame));
    assert_eq!(2, stats.registered_models);
    assert_eq!(3, stats.instances);
    assert_eq!(4, stats.draw_calls, "two draws per model");
    assert_eq!(6, stats.instance_draws);
    assert_eq!(6, stats.triangles);
    assert_eq!(1, stats.skipped_unknown_models);
    assert_eq!(4, renderer.model_scene_draw_count());

    renderer
        .render_with_presentation(&PreparedFrame::default(), &view(320, 200), None)
        .expect("dynamic models encode inside the PBR node");
    assert_eq!(4, renderer.model_scene_draw_count());
    assert_eq!(3, renderer.model_instance_stats().instances);

    // Clearing the frame removes only dynamic draws; registered models stay.
    renderer.set_model_instances(None);
    assert_eq!(0, renderer.model_scene_draw_count());
    assert_eq!(2, renderer.registered_model_count());

    renderer.clear_model_assets();
    assert_eq!(0, renderer.registered_model_count());
    renderer
        .render_with_presentation(&PreparedFrame::default(), &view(320, 200), None)
        .expect("legacy frame still encodes");
}

#[test]
fn noop_model_scene_updates_one_draw_in_place() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let scene = scene_with_texture();
    renderer
        .set_model_scene(Some(&scene))
        .expect("scene upload");

    renderer
        .update_model_scene_draw(0, Mat4::from_translation(Vec3::new(2.0, 0.5, -1.0)))
        .expect("draw update");
    renderer
        .render(&PreparedFrame::default(), &view(320, 200))
        .expect("frame after draw update");

    match renderer.update_model_scene_draw(2, Mat4::IDENTITY) {
        Err(ModelSceneError::DrawOutOfRange { draw: 2, draws: 2 }) => {}
        other => panic!("expected DrawOutOfRange, got {other:?}"),
    }
    match renderer.update_model_scene_draw(0, Mat4::from_scale(Vec3::splat(f32::NAN))) {
        Err(ModelSceneError::NonFiniteDrawTransform(0)) => {}
        other => panic!("expected NonFiniteDrawTransform, got {other:?}"),
    }
}

#[test]
fn noop_dynamic_model_far_instance_is_frustum_culled() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let scene = scene_with_texture();
    renderer
        .register_model_asset("world", &scene)
        .expect("world uploads on NOOP");

    let far = ModelInstanceFrame::with_instances(vec![ModelInstanceDraw::new(
        "world",
        "world",
        Mat4::from_translation(Vec3::new(1_000_000.0, 0.0, 0.0)),
    )]);
    renderer.set_model_instances(Some(&far));
    renderer
        .render_with_presentation(&PreparedFrame::default(), &custom_view(320, 200), None)
        .expect("far dynamic model is culled");
    assert_eq!(2, renderer.model_scene_draw_count());
    assert_eq!(0, renderer.model_scene_visible_draw_count());
    for cascade in 0..4 {
        assert_eq!(0, renderer.model_scene_shadow_caster_count(cascade));
    }

    // Dynamic instances arrive in camera-relative render space: the world
    // target (0, 0.5, 0) minus the custom eye (2, 3, 5).
    let near = ModelInstanceFrame::with_instances(vec![ModelInstanceDraw::new(
        "world",
        "world",
        Mat4::from_translation(Vec3::new(-2.0, -2.5, -5.0)),
    )]);
    renderer.set_model_instances(Some(&near));
    renderer
        .render_with_presentation(&PreparedFrame::default(), &custom_view(320, 200), None)
        .expect("near dynamic model is visible");
    assert_eq!(2, renderer.model_scene_visible_draw_count());
    for cascade in 0..4 {
        assert_eq!(2, renderer.model_scene_shadow_caster_count(cascade));
    }
}

#[test]
fn noop_dynamic_instances_stay_visible_beside_a_static_scene() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let scene = scene_with_texture();
    renderer
        .register_model_asset("world", &scene)
        .expect("world uploads on NOOP");
    renderer
        .set_model_scene(Some(&scene))
        .expect("static scene uploads");
    let near = ModelInstanceFrame::with_instances(vec![ModelInstanceDraw::new(
        "world",
        "world",
        Mat4::from_translation(Vec3::new(-2.0, -2.5, -5.0)),
    )]);
    renderer.set_model_instances(Some(&near));
    renderer
        .render_with_presentation(&PreparedFrame::default(), &custom_view(320, 200), None)
        .expect("static + dynamic frame");
    // Both static draws and both dynamic draws stay visible: the instance
    // matrix is already camera-relative and must not be shifted a second time.
    assert_eq!(4, renderer.model_scene_visible_draw_count());
    for cascade in 0..4 {
        assert_eq!(4, renderer.model_scene_shadow_caster_count(cascade));
    }
}

#[test]
fn noop_model_scene_casts_into_the_shared_csm() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let prepared = PreparedFrame::default();
    renderer
        .set_model_scene(Some(&scene_with_texture()))
        .expect("scene upload");

    // A custom frame with opaque imported draws shares one CSM even without
    // terrain or PBR content: the model scene both receives and casts.
    renderer
        .render_with_presentation(&prepared, &custom_view(320, 200), None)
        .expect("custom-frame model scene with CSM");
    assert!(renderer.shared_shadow_active());
    assert_eq!(1, renderer.shared_shadow_map_allocations());
    assert_eq!(4, renderer.shared_shadow_cascade_count());
    assert_eq!(2, renderer.model_scene_draw_count());

    // The default (non-custom) path keeps its own CSM and clears the shared
    // flag without releasing the map.
    renderer
        .render_with_presentation(&prepared, &view(320, 200), None)
        .expect("default-view model scene with CSM");
    assert!(!renderer.shared_shadow_active());
    assert_eq!(1, renderer.shared_shadow_map_allocations());

    // Blend-only materials cast nothing, so the custom frame does not opt in.
    let mut blend_scene = scene_with_texture();
    blend_scene.materials[0].alpha_mode = ModelAlphaMode::Blend;
    renderer
        .set_model_scene(Some(&blend_scene))
        .expect("blend scene upload");
    renderer
        .render_with_presentation(&prepared, &custom_view(320, 200), None)
        .expect("blend-only custom-frame model scene");
    assert!(!renderer.shared_shadow_active());
}

#[test]
fn noop_model_scene_rejects_a_bad_index_before_creating_gpu_objects() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 64, 64)
        .expect("noop renderer");
    let mut scene = scene_with_texture();
    scene.meshes[0].indices[2] = 42;

    assert!(matches!(
        renderer.set_model_scene(Some(&scene)),
        Err(ModelSceneError::IndexOutOfRange { .. })
    ));
    assert_eq!(0, renderer.model_scene_draw_count());
}

#[test]
fn noop_model_scene_frustum_culls_far_chunks_and_shadow_casters() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let mut scene = scene_with_texture();
    // A chunk far outside both the camera frustum and every CSM cascade.
    scene.draws.push(ModelDraw {
        mesh: 0,
        material: 0,
        model: Mat4::from_translation(Vec3::new(1_000_000.0, 0.0, 0.0)),
    });
    renderer
        .set_model_scene(Some(&scene))
        .expect("scene upload");
    assert_eq!(3, renderer.model_scene_draw_count());
    assert_eq!(3, renderer.model_scene_visible_draw_count());

    renderer
        .render_with_presentation(&PreparedFrame::default(), &custom_view(320, 200), None)
        .expect("custom-frame model scene with culling");
    assert_eq!(2, renderer.model_scene_visible_draw_count());
    for cascade in 0..4 {
        assert_eq!(2, renderer.model_scene_shadow_caster_count(cascade));
    }
}
