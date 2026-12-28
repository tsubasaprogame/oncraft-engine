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
    shader_material::{CustomShaderBlend, CustomShaderCull, CustomShaderSpec},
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

fn quad_scene(alpha_mode: ModelAlphaMode) -> ModelScene {
    let material = ModelMaterial {
        base_color: [0.8, 0.2, 0.2, 0.8],
        alpha_mode,
        ..Default::default()
    };
    ModelScene {
        meshes: vec![ModelMesh {
            vertices: vec![
                Vertex {
                    position: [0.0, 0.0, 0.0],
                    normal: [0.0, 0.0, 1.0],
                    uv: [0.0, 0.0],
                },
                Vertex {
                    position: [2.0, 0.0, 0.0],
                    normal: [0.0, 0.0, 1.0],
                    uv: [1.0, 0.0],
                },
                Vertex {
                    position: [2.0, 2.0, 0.0],
                    normal: [0.0, 0.0, 1.0],
                    uv: [1.0, 1.0],
                },
                Vertex {
                    position: [0.0, 2.0, 0.0],
                    normal: [0.0, 0.0, 1.0],
                    uv: [0.0, 1.0],
                },
            ],
            indices: vec![0, 1, 2, 0, 2, 3],
        }],
        materials: vec![material],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    }
}

#[test]
fn noop_upsert_model_asset_replaces_registered_geometry_and_keeps_register_strict() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let id = "iron-yard-dyn-1001";

    // Unknown model id is skipped by set_model_instances before registration/upsert.
    let instances = ModelInstanceFrame::with_instances(vec![
        ModelInstanceDraw::new("a", id, Mat4::IDENTITY),
        ModelInstanceDraw::new("b", id, Mat4::from_translation(Vec3::new(4.0, 0.0, 0.0))),
    ]);
    let before = renderer.set_model_instances(Some(&instances));
    assert_eq!(2, before.skipped_unknown_models);

    // Upsert on a new id inserts it and returns its triangle count.
    let stats = renderer
        .upsert_model_asset(id, &quad_scene(ModelAlphaMode::Opaque))
        .expect("upsert inserts new model");
    assert_eq!(2, stats.triangles);
    assert_eq!(1, stats.draws);
    assert_eq!(1, renderer.registered_model_count());

    // register_model_asset still rejects duplicate ids after upsert.
    assert!(matches!(
        renderer.register_model_asset(id, &quad_scene(ModelAlphaMode::Opaque)),
        Err(ModelSceneError::DuplicateModelId(_))
    ));

    let expanded = renderer.set_model_instances(Some(&instances));
    assert_eq!(0, expanded.skipped_unknown_models);
    assert_eq!(2, expanded.instances);
    assert_eq!(4, expanded.triangles, "2 instances x 2 triangles per quad");
    renderer
        .render_with_presentation(&PreparedFrame::default(), &view(320, 200), None)
        .expect("upserted model encodes");

    // Upsert replacing geometry with a smaller triangle mesh reuses same model id slot.
    let tri = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial::default()],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    let replaced = renderer
        .upsert_model_asset(id, &tri)
        .expect("upsert replaces geometry");
    assert_eq!(1, replaced.triangles);
    assert_eq!(
        1,
        renderer.registered_model_count(),
        "upsert must not grow registry size"
    );

    let expanded2 = renderer.set_model_instances(Some(&instances));
    assert_eq!(
        2, expanded2.triangles,
        "2 instances x 1 triangle after replacement"
    );
    assert_eq!(2, expanded2.instance_draws);
    renderer
        .render_with_presentation(&PreparedFrame::default(), &view(320, 200), None)
        .expect("replaced geometry encodes cleanly");
}

#[test]
fn noop_upsert_model_asset_switches_alpha_mode_and_renders_both_paths() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let id = "iron-yard-dyn-2002";
    for mode in [
        ModelAlphaMode::Opaque,
        ModelAlphaMode::Blend,
        ModelAlphaMode::Opaque,
    ] {
        renderer
            .upsert_model_asset(id, &quad_scene(mode))
            .expect("upsert alpha mode");
        let frame = ModelInstanceFrame::with_instances(vec![
            ModelInstanceDraw::new("x", id, Mat4::IDENTITY),
            ModelInstanceDraw::new("y", id, Mat4::from_translation(Vec3::new(1.0, 1.0, 0.0))),
        ]);
        let stats = renderer.set_model_instances(Some(&frame));
        assert_eq!(2, stats.instances);
        assert_eq!(0, stats.skipped_unknown_models);
        renderer
            .render_with_presentation(&PreparedFrame::default(), &view(320, 200), None)
            .expect("both opaque and blend pipelines encode after upsert");
    }
}

fn two_mesh_two_draw_scene() -> ModelScene {
    ModelScene {
        meshes: vec![triangle_mesh(), triangle_mesh()],
        materials: vec![ModelMaterial::default()],
        textures: Vec::new(),
        draws: vec![
            ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::IDENTITY,
            },
            ModelDraw {
                mesh: 1,
                material: 0,
                model: Mat4::from_translation(Vec3::new(2.0, 0.0, 0.0)),
            },
        ],
    }
}

#[test]
fn noop_upsert_fewer_meshes_before_next_instance_upload_does_not_panic_in_render() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let id = "iron-yard-dyn-shrink";
    renderer
        .register_model_asset(id, &two_mesh_two_draw_scene())
        .expect("register two-draw model");
    let frame =
        ModelInstanceFrame::with_instances(vec![ModelInstanceDraw::new("one", id, Mat4::IDENTITY)]);
    let stats = renderer.set_model_instances(Some(&frame));
    assert_eq!(2, stats.draw_calls);
    renderer
        .render_with_presentation(&PreparedFrame::default(), &view(320, 200), None)
        .expect("baseline two-draw model encodes");

    // Replace with a 1-mesh model without re-uploading instance draws yet.
    let single = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial::default()],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .upsert_model_asset(id, &single)
        .expect("upsert smaller model");
    // Render immediately with stale 2-draw dynamic_draws list: must skip safely.
    renderer
        .render_with_presentation(&PreparedFrame::default(), &view(320, 200), None)
        .expect(
            "render with stale draw indices must skip out-of-range meshes instead of panicking",
        );

    // Next instance upload refreshes draw list cleanly to 1 draw.
    let refreshed = renderer.set_model_instances(Some(&frame));
    assert_eq!(1, refreshed.draw_calls);
    assert_eq!(1, refreshed.triangles);
    renderer
        .render_with_presentation(&PreparedFrame::default(), &view(320, 200), None)
        .expect("refreshed single-draw model encodes");
}

#[test]
fn noop_model_scene_custom_shader_renders_static_draw() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame {
    view_proj: mat4x4<f32>,
    camera_position: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    scene_translation: vec4<f32>,
    light_view_proj: array<mat4x4<f32>, 4>,
    cascade_splits: vec4<f32>,
    shadow_params: vec4<f32>,
};
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;

struct VsIn {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(4) model_0: vec4<f32>,
    @location(5) model_1: vec4<f32>,
    @location(6) model_2: vec4<f32>,
    @location(7) model_3: vec4<f32>,
    @location(8) normal_0: vec4<f32>,
    @location(9) normal_1: vec4<f32>,
    @location(10) normal_2: vec4<f32>,
    @location(11) base_color: vec4<f32>,
    @location(12) emissive_flags: vec4<f32>,
    @location(13) params: vec4<f32>,
    @location(14) texture_flags: vec4<f32>,
    @location(15) material_params_in: vec4<f32>,
};
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut {
    let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3);
    let world = model * vec4<f32>(input.position, 1.0);
    var out: VsOut;
    out.clip = frame.view_proj * world;
    out.color = input.base_color * material_params[0];
    return out;
}
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = CustomShaderSpec::new(
        "tint",
        wgsl,
        [[1.0, 0.5, 0.25, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Back,
    )
    .expect("valid custom shader spec");
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [0.9, 0.4, 0.2, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_translation(Vec3::new(0.0, 0.0, 0.0)),
        }],
    };

    let stats = renderer
        .set_model_scene(Some(&scene))
        .expect("custom shader scene uploads on NOOP");
    assert_eq!(1, stats.draws);

    renderer
        .render(&PreparedFrame::default(), &custom_view(320, 200))
        .expect("custom shader static scene renders on NOOP");

    renderer
        .set_model_scene(None)
        .expect("scene clear after custom shader still works");
}

#[test]
fn noop_dynamic_model_custom_shader_renders_and_casts_shadows() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame {
    view_proj: mat4x4<f32>,
    camera_position: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    scene_translation: vec4<f32>,
    light_view_proj: array<mat4x4<f32>, 4>,
    cascade_splits: vec4<f32>,
    shadow_params: vec4<f32>,
};
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(4) model_0: vec4<f32>,
    @location(5) model_1: vec4<f32>,
    @location(6) model_2: vec4<f32>,
    @location(7) model_3: vec4<f32>,
    @location(8) normal_0: vec4<f32>,
    @location(9) normal_1: vec4<f32>,
    @location(10) normal_2: vec4<f32>,
    @location(11) base_color: vec4<f32>,
    @location(12) emissive_flags: vec4<f32>,
    @location(13) params: vec4<f32>,
    @location(14) texture_flags: vec4<f32>,
    @location(15) material_params_in: vec4<f32>,
};
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut {
    let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3);
    let world = model * vec4<f32>(input.position, 1.0);
    var out: VsOut;
    out.clip = frame.view_proj * world;
    out.color = input.base_color * material_params[0];
    return out;
}
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = CustomShaderSpec::new(
        "tint-dyn",
        wgsl,
        [[0.2, 0.8, 1.0, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Back,
    )
    .expect("valid custom shader spec");
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .register_model_asset("custom-world", &scene)
        .expect("custom model uploads on NOOP");

    let near = ModelInstanceFrame::with_instances(vec![ModelInstanceDraw::new(
        "custom-world",
        "custom-world",
        Mat4::from_translation(Vec3::new(-2.0, -2.5, -5.0)),
    )]);
    renderer.set_model_instances(Some(&near));
    renderer
        .render_with_presentation(&PreparedFrame::default(), &custom_view(320, 200), None)
        .expect("custom dynamic model renders on NOOP");
    assert_eq!(1, renderer.model_scene_visible_draw_count());
    // Custom draws cast shadows via the built-in shadow pipeline + texture_bgl bind group.
    for cascade in 0..4 {
        assert_eq!(1, renderer.model_scene_shadow_caster_count(cascade));
    }
}

#[test]
fn noop_model_scene_custom_shader_alpha_and_additive_blend_render() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    for (name, blend) in [
        ("alpha", CustomShaderBlend::Alpha),
        ("additive", CustomShaderBlend::Additive),
    ] {
        let spec = CustomShaderSpec::new(
            name,
            wgsl,
            [[0.2, 0.6, 1.0, 0.4], [0.0; 4], [0.0; 4], [0.0; 4]],
            blend,
            CustomShaderCull::None,
        )
        .expect("valid blended custom shader");
        let scene = ModelScene {
            meshes: vec![triangle_mesh()],
            materials: vec![ModelMaterial {
                base_color: [1.0, 1.0, 1.0, 1.0],
                custom_shader: Some(std::sync::Arc::new(spec)),
                ..ModelMaterial::default()
            }],
            textures: Vec::new(),
            draws: vec![
                ModelDraw {
                    mesh: 0,
                    material: 0,
                    model: Mat4::from_translation(Vec3::new(0.0, 0.0, 0.0)),
                },
                ModelDraw {
                    mesh: 0,
                    material: 0,
                    model: Mat4::from_translation(Vec3::new(0.2, 0.0, -0.5)),
                },
            ],
        };
        renderer
            .set_model_scene(Some(&scene))
            .expect("blended custom scene uploads");
        renderer
            .render(&PreparedFrame::default(), &custom_view(320, 200))
            .expect("blended custom renders");
        for cascade in 0..4 {
            assert_eq!(
                0,
                renderer.model_scene_shadow_caster_count(cascade),
                "blended custom draw must not cast via the shadow caster pipeline"
            );
        }
    }
}

#[test]
fn noop_model_scene_custom_shader_depth_entry_casts_shadows() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = input.base_color * material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth(input: VsOut, @builtin(front_facing) front_facing: bool) {
    if (!front_facing && material_params[0].a < 0.5) { discard; }
}
"#;
    let spec = CustomShaderSpec::new(
        "tint-depth",
        wgsl,
        [[1.0, 0.5, 0.25, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::None,
    )
    .expect("valid custom shader with depth entry");
    assert!(spec.reflection.has_depth_entry);
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [0.9, 0.4, 0.2, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .register_model_asset("custom-depth", &scene)
        .expect("custom model with depth entry uploads");
    let near = ModelInstanceFrame::with_instances(vec![ModelInstanceDraw::new(
        "custom-depth",
        "custom-depth",
        Mat4::from_translation(Vec3::new(-2.0, -2.5, -5.0)),
    )]);
    renderer.set_model_instances(Some(&near));
    renderer
        .render_with_presentation(&PreparedFrame::default(), &custom_view(320, 200), None)
        .expect("custom model with depth entry renders");
    assert_eq!(1, renderer.model_scene_visible_draw_count());
    for cascade in 0..4 {
        assert_eq!(1, renderer.model_scene_shadow_caster_count(cascade));
    }
}

#[test]
fn noop_model_scene_custom_shader_fs_depth_no_discard_renders_and_casts_shadows() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = input.base_color * material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { /* keep depth */ }
"#;
    let spec = CustomShaderSpec::new(
        "tint-depth-nodiscard",
        wgsl,
        [[1.0, 0.5, 0.25, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::None,
    )
    .expect("valid custom shader with no-discard depth entry");
    assert!(spec.reflection.has_depth_entry);
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [0.9, 0.4, 0.2, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .register_model_asset("custom-depth-nodiscard", &scene)
        .expect("custom model with no-discard depth entry uploads");
    let near = ModelInstanceFrame::with_instances(vec![ModelInstanceDraw::new(
        "custom-depth-nodiscard",
        "custom-depth-nodiscard",
        Mat4::from_translation(Vec3::new(-2.0, -2.5, -5.0)),
    )]);
    renderer.set_model_instances(Some(&near));
    renderer
        .render_with_presentation(&PreparedFrame::default(), &custom_view(320, 200), None)
        .expect("custom model with no-discard depth entry renders");
    assert_eq!(1, renderer.model_scene_visible_draw_count());
    for cascade in 0..4 {
        assert_eq!(1, renderer.model_scene_shadow_caster_count(cascade));
    }
}

#[test]
fn noop_model_scene_custom_shader_front_cull_renders() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = CustomShaderSpec::new(
        "front-cull",
        wgsl,
        [[0.1, 0.9, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Front,
    )
    .expect("valid front-cull custom shader");
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("front-cull scene uploads");
    renderer
        .render(&PreparedFrame::default(), &custom_view(320, 200))
        .expect("front-cull renders");
    assert_eq!(1, renderer.model_scene_draw_count());
}

#[test]
fn noop_model_scene_custom_shader_alpha_no_cull_renders() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = CustomShaderSpec::new(
        "alpha-nocull",
        wgsl,
        [[0.2, 0.4, 0.6, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Alpha,
        CustomShaderCull::None,
    )
    .expect("valid alpha no-cull custom shader");
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("alpha no-cull scene uploads");
    renderer
        .render(&PreparedFrame::default(), &custom_view(320, 200))
        .expect("alpha no-cull renders");
    assert_eq!(1, renderer.model_scene_draw_count());
}

#[test]
fn noop_model_scene_custom_shader_additive_no_cull_renders() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = CustomShaderSpec::new(
        "additive-nocull",
        wgsl,
        [[0.2, 0.4, 0.6, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Additive,
        CustomShaderCull::None,
    )
    .expect("valid additive no-cull custom shader");
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("additive no-cull scene uploads");
    renderer
        .render(&PreparedFrame::default(), &custom_view(320, 200))
        .expect("additive no-cull renders");
    assert_eq!(1, renderer.model_scene_draw_count());
}

#[test]
fn noop_model_scene_custom_shader_opaque_no_cull_renders() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = CustomShaderSpec::new(
        "opaque-nocull",
        wgsl,
        [[0.1, 0.9, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::None,
    )
    .expect("valid opaque no-cull custom shader");
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("opaque no-cull scene uploads");
    renderer
        .render(&PreparedFrame::default(), &custom_view(320, 200))
        .expect("opaque no-cull renders");
    assert_eq!(1, renderer.model_scene_draw_count());
}

#[test]
fn noop_model_scene_custom_shader_alpha_front_cull_renders() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = CustomShaderSpec::new(
        "alpha-front-cull",
        wgsl,
        [[0.2, 0.4, 0.6, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Alpha,
        CustomShaderCull::Front,
    )
    .expect("valid alpha front-cull custom shader");
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("alpha front-cull scene uploads");
    renderer
        .render(&PreparedFrame::default(), &custom_view(320, 200))
        .expect("alpha front-cull renders");
    assert_eq!(1, renderer.model_scene_draw_count());
}

#[test]
fn noop_model_scene_custom_shader_additive_front_cull_renders() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = CustomShaderSpec::new(
        "additive-front-cull",
        wgsl,
        [[0.2, 0.4, 0.6, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Additive,
        CustomShaderCull::Front,
    )
    .expect("valid additive front-cull custom shader");
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("additive front-cull scene uploads");
    renderer
        .render(&PreparedFrame::default(), &custom_view(320, 200))
        .expect("additive front-cull renders");
    assert_eq!(1, renderer.model_scene_draw_count());
}

#[test]
fn noop_model_scene_custom_shader_opaque_no_cull_fs_depth_renders() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { /* keep depth */ }
"#;
    let spec = CustomShaderSpec::new(
        "opaque-nocull-depth",
        wgsl,
        [[0.1, 0.9, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::None,
    )
    .expect("valid opaque no-cull fs_depth custom shader");
    assert!(spec.reflection.has_depth_entry);
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("opaque no-cull fs_depth scene uploads");
    renderer
        .render(&PreparedFrame::default(), &custom_view(320, 200))
        .expect("opaque no-cull fs_depth renders");
    assert_eq!(1, renderer.model_scene_draw_count());
}

#[test]
fn noop_model_scene_custom_shader_opaque_front_cull_fs_depth_renders() {
    let mut renderer = WgpuRenderer::new_headless(RendererOptions::headless_for_tests(), 320, 200)
        .expect("noop renderer");
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { /* keep depth */ }
"#;
    let spec = CustomShaderSpec::new(
        "opaque-front-cull-depth",
        wgsl,
        [[0.1, 0.9, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Front,
    )
    .expect("valid opaque front-cull fs_depth custom shader");
    assert!(spec.reflection.has_depth_entry);
    let scene = ModelScene {
        meshes: vec![triangle_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(std::sync::Arc::new(spec)),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::IDENTITY,
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("opaque front-cull fs_depth scene uploads");
    renderer
        .render(&PreparedFrame::default(), &custom_view(320, 200))
        .expect("opaque front-cull fs_depth renders");
    assert_eq!(1, renderer.model_scene_draw_count());
}

#[test]
fn noop_model_scene_custom_shader_alpha_front_cull_fs_depth_is_rejected() {
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { /* keep depth */ }
"#;
    let err = CustomShaderSpec::new(
        "alpha-front-cull-depth",
        wgsl,
        [[0.2, 0.4, 0.6, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Alpha,
        CustomShaderCull::Front,
    )
    .expect_err("transparent fs_depth must be rejected");
    assert!(err.to_string().contains("fs_depth"));
}

#[test]
fn noop_model_scene_custom_shader_additive_front_cull_fs_depth_is_rejected() {
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { /* keep depth */ }
"#;
    let err = CustomShaderSpec::new(
        "additive-front-cull-depth",
        wgsl,
        [[0.2, 0.4, 0.6, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Additive,
        CustomShaderCull::Front,
    )
    .expect_err("transparent fs_depth must be rejected");
    assert!(err.to_string().contains("fs_depth"));
}
