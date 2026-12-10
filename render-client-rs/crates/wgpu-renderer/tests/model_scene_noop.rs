//! NOOP checks for the static imported-model scene path.
//!
//! NOOP validates pipelines, bind groups, buffers and render passes without a
//! real GPU. Pixel output stays a GPU-probe concern; these tests prove the
//! scene uploads once and is encoded into the PBR colour/depth pass.

use glam::{Mat4, Vec3};
use oncraft_client_core::{CameraView, PreparedFrame, ViewDescription};
use oncraft_wgpu_renderer::{
    ModelDraw, ModelFilter, ModelMaterial, ModelMesh, ModelScene, ModelSceneError, ModelTexture,
    ModelWrap, RendererOptions, Vertex, WgpuRenderer,
};

fn view(width: u32, height: u32) -> ViewDescription {
    ViewDescription::new(CameraView::default(), width, height)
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
