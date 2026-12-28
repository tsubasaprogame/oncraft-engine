use std::sync::Arc;

use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::{CameraFrame, CameraView, PreparedFrame, ViewDescription, CAMERA_FOV_Y};
use oncraft_wgpu_renderer::shader_material::{
    CustomShaderBlend, CustomShaderCull, CustomShaderSpec,
};
use oncraft_wgpu_renderer::{
    ModelAlphaMode, ModelDraw, ModelMaterial, ModelMesh, ModelScene, NativeBackend,
    RendererOptions, Vertex, WgpuRenderer,
};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 480;

fn renderer() -> WgpuRenderer {
    WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: NativeBackend::Vulkan,
            model_dir: None,
            sky_dir: None,
            ..RendererOptions::default()
        },
        WIDTH,
        HEIGHT,
    )
    .expect("Vulkan headless renderer")
}

fn view() -> ViewDescription {
    let frame = CameraFrame::from_look_at(
        Vec3::new(0.0, 0.0, 80.0),
        Vec3::ZERO,
        CAMERA_FOV_Y,
        0.5,
        500.0,
        WIDTH as f32,
        HEIGHT as f32,
    )
    .expect("valid camera frame");
    ViewDescription::new(CameraView::default(), WIDTH, HEIGHT).with_camera_frame(frame)
}

fn quad_mesh() -> ModelMesh {
    let mut vertices = Vec::with_capacity(8);
    for y in [0.0f32, 1.0] {
        for (x, z) in [(-0.5f32, -0.5f32), (0.5, -0.5), (0.5, 0.5), (-0.5, 0.5)] {
            vertices.push(Vertex {
                position: [x, y, z],
                normal: [0.0, 1.0, 0.0],
                uv: [x + 0.5, y],
            });
        }
    }
    let indices = vec![
        0, 2, 1, 0, 3, 2, 4, 5, 6, 4, 6, 7, 0, 1, 5, 0, 5, 4, 2, 3, 7, 2, 7, 6, 1, 2, 6, 1, 6, 5,
        3, 0, 4, 3, 4, 7,
    ];
    ModelMesh { vertices, indices }
}

#[test]
#[ignore]
fn custom_model_scene_alpha_blend_sorts_back_to_front() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let make_material = |name: &str, color: [f32; 4]| ModelMaterial {
        base_color: [1.0, 1.0, 1.0, 1.0],
        custom_shader: Some(Arc::new(
            CustomShaderSpec::new(
                name,
                wgsl,
                [color, [0.0; 4], [0.0; 4], [0.0; 4]],
                CustomShaderBlend::Alpha,
                CustomShaderCull::None,
            )
            .expect("valid alpha shader"),
        )),
        ..ModelMaterial::default()
    };
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![
            make_material("front-green", [0.0, 1.0, 0.0, 0.5]),
            make_material("back-red", [1.0, 0.0, 0.0, 0.5]),
        ],
        textures: Vec::new(),
        draws: vec![
            // Submit front first to prove sorting decides compositing.
            ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -10.0),
                ),
            },
            ModelDraw {
                mesh: 0,
                material: 1,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -30.0),
                ),
            },
        ],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("alpha scene uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("alpha scene renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model alpha ordering center: rgba {:?}", pixel);
    // Full render() applies tonemapping, so assert ordering property:
    // back-to-front gives green-dominant result (0.25,0.5,0 linear), while wrong
    // order would make red ~= green (0.25,0.25,0 linear).
    assert!(
        pixel[1] > pixel[0] + 30,
        "green (front) must dominate red (back) after back-to-front sort, got {:?}",
        pixel
    );
    assert!(
        pixel[0] > 20,
        "red contribution must be present, got {:?}",
        pixel
    );
    assert!(pixel[2] < 40, "blue must stay near zero, got {:?}", pixel);
}

#[test]
#[ignore]
fn custom_and_standard_model_scene_alpha_blend_sort_together() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let custom_front = ModelMaterial {
        base_color: [1.0, 1.0, 1.0, 1.0],
        custom_shader: Some(Arc::new(
            CustomShaderSpec::new(
                "front-green-custom",
                wgsl,
                [[0.0, 1.0, 0.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
                CustomShaderBlend::Alpha,
                CustomShaderCull::None,
            )
            .expect("valid alpha custom shader"),
        )),
        ..ModelMaterial::default()
    };
    let standard_back = ModelMaterial {
        base_color: [1.0, 0.0, 0.0, 0.5],
        emissive: [1.0, 0.0, 0.0],
        metallic: 0.0,
        roughness: 1.0,
        alpha_mode: ModelAlphaMode::Blend,
        ..ModelMaterial::default()
    };
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![custom_front, standard_back],
        textures: Vec::new(),
        draws: vec![
            // Submit front custom first to prove sorting decides compositing.
            ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -10.0),
                ),
            },
            ModelDraw {
                mesh: 0,
                material: 1,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -30.0),
                ),
            },
        ],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("mixed alpha scene uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("mixed alpha scene renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("mixed model alpha ordering center: rgba {:?}", pixel);
    assert!(
        pixel[1] > pixel[0] + 30,
        "front green custom draw must dominate back red standard draw, got {:?}",
        pixel
    );
    assert!(
        pixel[0] > 15,
        "back red contribution must be present, got {:?}",
        pixel
    );
    assert!(pixel[2] < 40, "blue must stay near zero, got {:?}", pixel);
}

#[test]
#[ignore]
fn custom_model_scene_opaque_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "opaque-red",
                    wgsl,
                    [[0.9, 0.1, 0.1, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Opaque,
                    CustomShaderCull::None,
                )
                .expect("valid opaque custom shader"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("opaque custom scene uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("opaque custom scene renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model opaque custom center: rgba {:?}", pixel);
    assert!(pixel[0] > 120, "red channel must dominate, got {:?}", pixel);
    assert!(
        pixel[0] > pixel[1] + 60,
        "red must exceed green, got {:?}",
        pixel
    );
    assert!(
        pixel[0] > pixel[2] + 60,
        "red must exceed blue, got {:?}",
        pixel
    );
    assert!(
        pixel[3] >= 250,
        "opaque alpha must be solid, got {:?}",
        pixel
    );
}

#[test]
#[ignore]
fn custom_model_scene_alpha_blend_front_does_not_occlude_back_draw() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let make_material = |name: &str, color: [f32; 4]| ModelMaterial {
        base_color: [1.0, 1.0, 1.0, 1.0],
        custom_shader: Some(Arc::new(
            CustomShaderSpec::new(
                name,
                wgsl,
                [color, [0.0; 4], [0.0; 4], [0.0; 4]],
                CustomShaderBlend::Alpha,
                CustomShaderCull::None,
            )
            .expect("valid alpha shader"),
        )),
        ..ModelMaterial::default()
    };
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![
            make_material("front-invisible", [0.0, 0.0, 0.0, 0.0]),
            make_material("back-green", [0.0, 1.0, 0.0, 0.5]),
        ],
        textures: Vec::new(),
        draws: vec![
            ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -10.0),
                ),
            },
            ModelDraw {
                mesh: 0,
                material: 1,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -30.0),
                ),
            },
        ],
    };
    renderer.set_model_scene(Some(&scene)).expect("uploads");
    renderer.render(&prepared, &scene_view).expect("renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model alpha no-depth-write center: rgba {:?}", pixel);
    assert!(
        pixel[1] > pixel[0] + 40,
        "back green must remain visible, got {:?}",
        pixel
    );
}

#[test]
#[ignore]
fn custom_model_scene_additive_blend_front_does_not_occlude_back_draw() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let make_material = |name: &str, color: [f32; 4]| ModelMaterial {
        base_color: [1.0, 1.0, 1.0, 1.0],
        custom_shader: Some(Arc::new(
            CustomShaderSpec::new(
                name,
                wgsl,
                [color, [0.0; 4], [0.0; 4], [0.0; 4]],
                CustomShaderBlend::Additive,
                CustomShaderCull::None,
            )
            .expect("valid additive shader"),
        )),
        ..ModelMaterial::default()
    };
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![
            make_material("front-invisible", [0.0, 0.0, 0.0, 0.0]),
            make_material("back-green", [0.0, 1.0, 0.0, 0.5]),
        ],
        textures: Vec::new(),
        draws: vec![
            ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -10.0),
                ),
            },
            ModelDraw {
                mesh: 0,
                material: 1,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -30.0),
                ),
            },
        ],
    };
    renderer.set_model_scene(Some(&scene)).expect("uploads");
    renderer.render(&prepared, &scene_view).expect("renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model additive no-depth-write center: rgba {:?}", pixel);
    assert!(
        pixel[1] > pixel[0] + 40,
        "back green must remain visible, got {:?}",
        pixel
    );
}

#[test]
#[ignore]
fn custom_model_scene_opaque_front_occludes_back_draw() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let make_material = |name: &str, color: [f32; 4]| ModelMaterial {
        base_color: [1.0, 1.0, 1.0, 1.0],
        custom_shader: Some(Arc::new(
            CustomShaderSpec::new(
                name,
                wgsl,
                [color, [0.0; 4], [0.0; 4], [0.0; 4]],
                CustomShaderBlend::Opaque,
                CustomShaderCull::None,
            )
            .expect("valid opaque shader"),
        )),
        ..ModelMaterial::default()
    };
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![
            make_material("back-green", [0.0, 1.0, 0.0, 1.0]),
            make_material("front-red", [1.0, 0.0, 0.0, 1.0]),
        ],
        textures: Vec::new(),
        draws: vec![
            ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -30.0),
                ),
            },
            ModelDraw {
                mesh: 0,
                material: 1,
                model: Mat4::from_scale_rotation_translation(
                    Vec3::new(20.0, 20.0, 1.0),
                    Quat::IDENTITY,
                    Vec3::new(0.0, -10.0, -10.0),
                ),
            },
        ],
    };
    renderer.set_model_scene(Some(&scene)).expect("uploads");
    renderer.render(&prepared, &scene_view).expect("renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model opaque depth center: rgba {:?}", pixel);
    assert!(
        pixel[0] > pixel[1] + 80,
        "front red must occlude back green, got {:?}",
        pixel
    );
}

#[test]
#[ignore]
fn custom_model_scene_fs_depth_no_discard_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth(input: VsOut) { let _k = input.color.x; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "opaque-red-depth",
                    wgsl,
                    [[0.9, 0.1, 0.1, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Opaque,
                    CustomShaderCull::None,
                )
                .expect("valid opaque custom shader with fs_depth"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("fs_depth custom scene uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("fs_depth custom scene renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model fs_depth nodiscard center: rgba {:?}", pixel);
    assert!(pixel[0] > 120, "red channel must dominate, got {:?}", pixel);
    assert!(
        pixel[0] > pixel[1] + 60,
        "red must exceed green, got {:?}",
        pixel
    );
    assert!(
        pixel[3] >= 250,
        "opaque alpha must be solid, got {:?}",
        pixel
    );
}

#[test]
#[ignore]
fn custom_model_scene_opaque_no_cull_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "opaque-nocull",
                    wgsl,
                    [[0.9, 0.2, 0.1, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Opaque,
                    CustomShaderCull::None,
                )
                .expect("valid opaque no-cull shader"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("opaque no-cull uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("opaque no-cull renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model opaque nocull center: rgba {:?}", pixel);
    assert!(pixel[0] > 150, "red should dominate, got {:?}", pixel);
    assert!(
        pixel[3] >= 250,
        "opaque alpha must be solid, got {:?}",
        pixel
    );
}

#[test]
#[ignore]
fn custom_model_scene_opaque_back_cull_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "opaque-back-cull",
                    wgsl,
                    [[0.1, 0.8, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Opaque,
                    CustomShaderCull::Back,
                )
                .expect("valid opaque back-cull shader"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("opaque back-cull uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("opaque back-cull renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model opaque back-cull center: rgba {:?}", pixel);
    assert!(
        pixel[1] > pixel[0] + 30,
        "green should dominate, got {:?}",
        pixel
    );
    assert!(
        pixel[3] >= 250,
        "opaque alpha must be solid, got {:?}",
        pixel
    );
}

#[test]
#[ignore]
fn custom_model_scene_alpha_back_cull_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "alpha-back-cull",
                    wgsl,
                    [[0.2, 0.6, 1.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Alpha,
                    CustomShaderCull::Back,
                )
                .expect("valid alpha back-cull shader"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("alpha back-cull uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("alpha back-cull renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model alpha back-cull center: rgba {:?}", pixel);
    assert!(
        pixel[2] > pixel[0] + 20,
        "blue should dominate, got {:?}",
        pixel
    );
    assert!(pixel[1] > 40, "green should be visible, got {:?}", pixel);
}

#[test]
#[ignore]
fn custom_model_scene_alpha_no_cull_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "alpha-nocull",
                    wgsl,
                    [[0.2, 0.6, 1.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Alpha,
                    CustomShaderCull::None,
                )
                .expect("valid alpha no-cull shader"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("alpha no-cull uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("alpha no-cull renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model alpha nocull center: rgba {:?}", pixel);
    assert!(
        pixel[2] > pixel[0] + 20,
        "blue should dominate, got {:?}",
        pixel
    );
    assert!(pixel[1] > 40, "green should be visible, got {:?}", pixel);
}

#[test]
#[ignore]
fn custom_model_scene_additive_back_cull_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "additive-back-cull",
                    wgsl,
                    [[0.2, 0.6, 1.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Additive,
                    CustomShaderCull::Back,
                )
                .expect("valid additive back-cull shader"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("additive back-cull uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("additive back-cull renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model additive back-cull center: rgba {:?}", pixel);
    assert!(
        pixel[2] > pixel[0] + 20,
        "blue should dominate, got {:?}",
        pixel
    );
    assert!(pixel[1] > 40, "green should be visible, got {:?}", pixel);
}

#[test]
#[ignore]
fn custom_model_scene_additive_no_cull_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "additive-nocull",
                    wgsl,
                    [[0.2, 0.6, 1.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Additive,
                    CustomShaderCull::None,
                )
                .expect("valid additive no-cull shader"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("additive no-cull uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("additive no-cull renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = [
        image[center],
        image[center + 1],
        image[center + 2],
        image[center + 3],
    ];
    println!("model additive nocull center: rgba {:?}", pixel);
    assert!(
        pixel[2] > pixel[0] + 20,
        "blue should dominate, got {:?}",
        pixel
    );
    assert!(pixel[1] > 40, "green should be visible, got {:?}", pixel);
}

#[test]
#[ignore]
fn custom_model_scene_opaque_front_cull_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "opaque-front-cull",
                    wgsl,
                    [[0.9, 0.2, 0.1, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Opaque,
                    CustomShaderCull::Front,
                )
                .expect("valid opaque front-cull shader"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("front-cull uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("front-cull renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!("model opaque front-cull non-black pixels: {non_black}");
    assert!(
        non_black > 100,
        "front-cull draw should render visible back faces"
    );
}

#[test]
#[ignore]
fn custom_model_scene_additive_front_cull_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "additive-front-cull",
                    wgsl,
                    [[0.2, 0.6, 1.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Additive,
                    CustomShaderCull::Front,
                )
                .expect("valid additive front-cull shader"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("additive front-cull uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("additive front-cull renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!("model additive front-cull non-black pixels: {non_black}");
    assert!(
        non_black > 100,
        "additive front-cull draw should render visible back faces"
    );
}

#[test]
#[ignore]
fn custom_model_scene_alpha_front_cull_renders_parameter_color() {
    let mut renderer = renderer();
    let prepared = PreparedFrame::default();
    let scene_view = view();
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, scene_translation: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let scene = ModelScene {
        meshes: vec![quad_mesh()],
        materials: vec![ModelMaterial {
            base_color: [1.0, 1.0, 1.0, 1.0],
            custom_shader: Some(Arc::new(
                CustomShaderSpec::new(
                    "alpha-front-cull",
                    wgsl,
                    [[0.2, 0.6, 1.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
                    CustomShaderBlend::Alpha,
                    CustomShaderCull::Front,
                )
                .expect("valid alpha front-cull shader"),
            )),
            ..ModelMaterial::default()
        }],
        textures: Vec::new(),
        draws: vec![ModelDraw {
            mesh: 0,
            material: 0,
            model: Mat4::from_scale_rotation_translation(
                Vec3::new(20.0, 20.0, 1.0),
                Quat::IDENTITY,
                Vec3::new(0.0, -10.0, -10.0),
            ),
        }],
    };
    renderer
        .set_model_scene(Some(&scene))
        .expect("alpha front-cull uploads");
    renderer
        .render(&prepared, &scene_view)
        .expect("alpha front-cull renders");
    let image = renderer.read_offscreen_rgba().expect("readback").2;
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!("model alpha front-cull non-black pixels: {non_black}");
    assert!(
        non_black > 100,
        "alpha front-cull draw should render visible back faces"
    );
}
