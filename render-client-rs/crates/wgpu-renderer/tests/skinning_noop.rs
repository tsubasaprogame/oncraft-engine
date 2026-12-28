//! CPU/NOOP tests for the standalone skinning foundation.
//!
//! These tests never create a real GPU device: the NOOP backend validates
//! descriptors, vertex layouts and WGSL without touching a driver. Real
//! adapter rendering lives in `skinning_gpu_probe.rs`.

use std::sync::Arc;

use glam::{Mat4, Vec3};
use oncraft_client_core::{CAMERA_FAR, CAMERA_NEAR};
use oncraft_wgpu_renderer::device::create_instance;
use oncraft_wgpu_renderer::{
    bone_palette_from_local, capsule_mesh, compose_bone_palette, compose_world_transforms,
    CsmFrame, CsmSettings, DirectionalLight, Material, ModelAlphaMode, ModelFilter, ModelTexture,
    ModelWrap, NativeBackend, SkinnedDraw, SkinnedFrame, SkinnedMesh, SkinnedMeshHandle,
    SkinnedPbrMaterial, SkinnedVertex, SkinningError, SkinningFrameOptions, SkinningRenderer,
    CAPSULE_MESH_JOINTS, MAX_SKIN_JOINTS, SKINNED_INSTANCE_BYTES, SKINNED_VELOCITY_INSTANCE_BYTES,
    SKINNED_VERTEX_BYTES, SKINNING_FRAME_UNIFORM_BYTES, SKINNING_SHADOW_FRAME_UNIFORM_BYTES,
};
use wgpu::{
    DeviceDescriptor, ExperimentalFeatures, Features, Instance, Limits, MemoryHints,
    RequestAdapterOptions, Trace,
};

fn noop_device() -> (Instance, wgpu::Device, wgpu::Queue) {
    let instance = create_instance(NativeBackend::Noop);
    let adapter = pollster::block_on(instance.request_adapter(&RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::LowPower,
        compatible_surface: None,
        force_fallback_adapter: false,
        apply_limit_buckets: false,
    }))
    .expect("noop adapter");
    let (device, queue) = pollster::block_on(adapter.request_device(&DeviceDescriptor {
        label: Some("oncraft-skinning-noop-test"),
        required_features: Features::empty(),
        required_limits: Limits::default(),
        experimental_features: ExperimentalFeatures::disabled(),
        memory_hints: MemoryHints::Performance,
        trace: Trace::Off,
    }))
    .expect("noop device");
    (instance, device, queue)
}

/// Two-joint quad in the XY plane. The two upper vertices belong to joint 1.
fn skinned_quad(joint_count: u32) -> SkinnedMesh {
    let vertices = vec![
        SkinnedVertex::single_joint([-1.0, -1.0, 0.0], [0.0, 0.0, 1.0], [0.0, 1.0], 0),
        SkinnedVertex::single_joint([1.0, -1.0, 0.0], [0.0, 0.0, 1.0], [1.0, 1.0], 0),
        SkinnedVertex::single_joint(
            [1.0, 1.0, 0.0],
            [0.0, 0.0, 1.0],
            [1.0, 0.0],
            joint_count - 1,
        ),
        SkinnedVertex::single_joint(
            [-1.0, 1.0, 0.0],
            [0.0, 0.0, 1.0],
            [0.0, 0.0],
            joint_count - 1,
        ),
    ];
    SkinnedMesh::new(vertices, vec![0, 1, 2, 0, 2, 3], joint_count).expect("valid quad")
}

fn identity_frame() -> SkinnedFrame {
    let mesh = skinned_quad(2);
    SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![mesh],
        vec![SkinnedDraw::new(
            "draw-0",
            SkinnedMeshHandle::new(0),
            Mat4::IDENTITY,
            Material::default(),
            vec![Mat4::IDENTITY; 2],
        )],
    )
}

#[test]
fn vertex_and_instance_layouts_are_stable() {
    assert_eq!(64, SKINNED_VERTEX_BYTES);
    assert_eq!(176, SKINNED_INSTANCE_BYTES);
    assert_eq!(160, SKINNED_VELOCITY_INSTANCE_BYTES);
    assert_eq!(128, SKINNING_FRAME_UNIFORM_BYTES);
    assert_eq!(416, SKINNING_SHADOW_FRAME_UNIFORM_BYTES);
}

#[test]
fn frame_shadows_default_on_and_can_be_disabled() {
    assert!(SkinnedFrame::default().shadows);
    assert!(SkinnedFrame::new(DirectionalLight::default()).shadows);
    assert!(identity_frame().shadows);
    assert!(!identity_frame().without_shadows().shadows);
    assert!(!identity_frame().with_shadows(false).shadows);
    // Toggling shadows does not touch geometry, palette or light.
    let plain = identity_frame();
    let unshadowed = plain.clone().without_shadows();
    assert_eq!(plain.draws, unshadowed.draws);
    assert_eq!(plain.meshes, unshadowed.meshes);
    assert_eq!(plain.light, unshadowed.light);
}

#[test]
fn capsule_mesh_is_valid_two_bone_geometry_with_blended_weights() {
    let mesh = capsule_mesh();
    mesh.validate().expect("built-in capsule must validate");
    assert_eq!(CAPSULE_MESH_JOINTS, mesh.joint_count);
    assert!(
        mesh.triangle_count() >= 12,
        "capsule needs at least 12 triangles, got {}",
        mesh.triangle_count()
    );
    for vertex in &mesh.vertices {
        let sum: f32 = vertex.weights.iter().sum();
        assert!((sum - 1.0).abs() < 1.0e-6, "weights sum to {sum}");
        assert!(vertex.joint_indices.iter().all(|joint| *joint < 2));
    }
    assert!(
        mesh.vertices
            .iter()
            .any(|vertex| vertex.weights[0] > 0.0 && vertex.weights[1] > 0.0),
        "capsule must exercise a blended two-bone ring"
    );
    assert_eq!(
        mesh,
        capsule_mesh(),
        "capsule geometry must be deterministic"
    );
}

#[test]
fn noop_prepare_accepts_a_capsule_frame() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![capsule_mesh()],
        vec![SkinnedDraw::new(
            "capsule",
            SkinnedMeshHandle::new(0),
            Mat4::IDENTITY,
            Material::default(),
            vec![Mat4::IDENTITY; CAPSULE_MESH_JOINTS as usize],
        )],
    );
    renderer
        .prepare(
            &device,
            &queue,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
        )
        .expect("prepare capsule frame");
    assert_eq!(1, renderer.draw_count());
    assert_eq!(CAPSULE_MESH_JOINTS, renderer.palette_joint_count());
    assert_eq!(1, renderer.mesh_count());
}

#[test]
fn csm_without_an_attached_shared_map_keeps_the_unshadowed_path() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let eye = Vec3::new(0.0, 0.0, 4.0);
    let csm = CsmFrame::compute(
        Vec3::ZERO,
        Vec3::NEG_Z,
        Vec3::new(0.45, 1.0, 0.3),
        4.0 / 3.0,
        CAMERA_NEAR,
        CAMERA_FAR,
        CsmSettings::default(),
    );
    assert!(csm.is_enabled());
    let frame = identity_frame();
    renderer
        .prepare_with_shadow(&device, &queue, Mat4::IDENTITY, eye, &frame, Some(&csm))
        .expect("prepare with an unattached CSM");
    assert_eq!(1, renderer.draw_count());
    assert_eq!(
        0,
        renderer.shadow_caster_count(),
        "no shared map was attached, so no skinned caster may be encoded"
    );
    assert!(!renderer.shadow_active());
}

#[test]
fn valid_mesh_validates_all_four_influences() {
    let mut vertices = vec![
        SkinnedVertex::new(
            [0.0, 0.0, 0.0],
            [0.0, 1.0, 0.0],
            [0.0, 0.0],
            [0, 1, 2, 3],
            [0.1, 0.2, 0.3, 0.4],
        ),
        SkinnedVertex::new(
            [1.0, 0.0, 0.0],
            [0.0, 1.0, 0.0],
            [1.0, 0.0],
            [0, 1, 2, 3],
            [0.25, 0.25, 0.25, 0.25],
        ),
        SkinnedVertex::new(
            [1.0, 1.0, 0.0],
            [0.0, 1.0, 0.0],
            [1.0, 1.0],
            [0, 1, 2, 3],
            [1.0, 0.0, 0.0, 0.0],
        ),
    ];
    // The first vertex is slightly off 1.0 by less than the documented epsilon.
    vertices[0].weights = [0.1, 0.2, 0.3, 0.4005];
    let mesh = SkinnedMesh::new(vertices, vec![0, 1, 2], 4).expect("valid mesh");
    assert_eq!(1, mesh.triangle_count());
    assert_eq!(4, mesh.joint_count);
}

#[test]
fn invalid_weight_sum_is_rejected() {
    let mut mesh = skinned_quad(2);
    mesh.vertices[0].weights = [0.5, 0.2, 0.0, 0.0];
    let error = mesh.validate().expect_err("weights must be normalised");
    assert!(matches!(
        error,
        SkinningError::InvalidVertex {
            vertex: 0,
            reason: "weights must sum to 1.0"
        }
    ));
}

#[test]
fn negative_or_non_finite_weights_are_rejected() {
    let mut negative = skinned_quad(2);
    negative.vertices[1].weights = [1.5, -0.5, 0.0, 0.0];
    assert!(matches!(
        negative.validate(),
        Err(SkinningError::InvalidVertex {
            vertex: 1,
            reason: "weights must be finite and non-negative"
        })
    ));

    let mut non_finite = skinned_quad(2);
    non_finite.vertices[2].weights = [f32::NAN, 0.0, 0.0, 0.0];
    assert!(matches!(
        non_finite.validate(),
        Err(SkinningError::InvalidVertex {
            vertex: 2,
            reason: "weights must be finite and non-negative"
        })
    ));
}

#[test]
fn out_of_range_joint_is_rejected() {
    let mut mesh = skinned_quad(2);
    mesh.vertices[3].joint_indices = [0, 2, 0, 0];
    assert!(matches!(
        mesh.validate(),
        Err(SkinningError::InvalidVertex {
            vertex: 3,
            reason: "joint index out of range"
        })
    ));
}

#[test]
fn empty_and_malformed_meshes_are_rejected() {
    assert_eq!(
        Err(SkinningError::EmptyMesh),
        SkinnedMesh::new(Vec::new(), vec![0, 1, 2], 1)
    );
    let vertex = SkinnedVertex::single_joint([0.0; 3], [0.0, 1.0, 0.0], [0.0; 2], 0);
    assert_eq!(
        Err(SkinningError::EmptyMesh),
        SkinnedMesh::new(vec![vertex], Vec::new(), 1)
    );
    assert_eq!(
        Err(SkinningError::IndexCountNotTriangle { index_count: 4 }),
        SkinnedMesh::new(vec![vertex], vec![0, 1, 2, 0], 1)
    );
    assert_eq!(
        Err(SkinningError::IndexOutOfRange {
            index: 1,
            vertex_count: 1
        }),
        SkinnedMesh::new(vec![vertex], vec![0, 0, 1], 1)
    );
}

#[test]
fn joint_count_is_bounded() {
    let vertex = SkinnedVertex::single_joint([0.0; 3], [0.0, 1.0, 0.0], [0.0; 2], 0);
    assert_eq!(
        Err(SkinningError::InvalidJointCount { joint_count: 0 }),
        SkinnedMesh::new(vec![vertex], vec![0, 0, 0], 0)
    );
    let too_many = SkinnedMesh::new(vec![vertex], vec![0, 0, 0], (MAX_SKIN_JOINTS + 1) as u32);
    assert!(matches!(
        too_many,
        Err(SkinningError::InvalidJointCount { .. })
    ));
}

#[test]
fn world_and_palette_composition_is_deterministic() {
    let local = [
        Mat4::from_translation(Vec3::new(1.0, 0.0, 0.0)),
        Mat4::from_translation(Vec3::new(0.0, 2.0, 0.0)),
    ];
    let parents = [-1, 0];
    let world = compose_world_transforms(&local, &parents).expect("valid hierarchy");
    assert_eq!(local[0], world[0]);
    assert_eq!(Mat4::from_translation(Vec3::new(1.0, 2.0, 0.0)), world[1]);

    let inverse_bind = [Mat4::IDENTITY, Mat4::IDENTITY];
    let palette = compose_bone_palette(&world, &inverse_bind).expect("valid palette");
    assert_eq!(world, palette.as_slice());
    let again = bone_palette_from_local(&local, &parents, &inverse_bind).expect("valid palette");
    assert_eq!(palette, again, "composition must be deterministic");

    // A real inverse bind shifts the rest pose back to identity.
    let rest = Mat4::from_translation(Vec3::new(0.0, 2.0, 0.0));
    let rest_palette =
        compose_bone_palette(&[rest, rest], &[rest.inverse(), rest.inverse()]).expect("palette");
    for matrix in rest_palette {
        let columns = matrix.to_cols_array();
        let identity = Mat4::IDENTITY.to_cols_array();
        assert!(
            columns
                .iter()
                .zip(identity)
                .all(|(value, expected)| (*value - expected).abs() < 1.0e-5),
            "rest palette must be identity, got {matrix:?}"
        );
    }
}

#[test]
fn invalid_hierarchies_and_palettes_are_rejected() {
    assert_eq!(
        Err(SkinningError::EmptyPalette),
        compose_world_transforms(&[], &[])
    );
    assert_eq!(
        Err(SkinningError::PaletteLengthMismatch {
            expected: 2,
            actual: 1
        }),
        compose_world_transforms(&[Mat4::IDENTITY; 2], &[-1])
    );
    assert_eq!(
        Err(SkinningError::ParentOutOfRange {
            bone: 1,
            parent: 5,
            bone_count: 2
        }),
        compose_world_transforms(&[Mat4::IDENTITY; 2], &[-1, 5])
    );
    assert_eq!(
        Err(SkinningError::ParentCycle { bone: 0 }),
        compose_world_transforms(&[Mat4::IDENTITY; 2], &[1, 0])
    );
    assert_eq!(
        Err(SkinningError::PaletteLengthMismatch {
            expected: 2,
            actual: 1
        }),
        compose_bone_palette(&[Mat4::IDENTITY; 2], &[Mat4::IDENTITY])
    );
    let non_finite = [Mat4::from_scale(Vec3::new(f32::NAN, 1.0, 1.0))];
    assert_eq!(
        Err(SkinningError::NonFiniteTransform { index: 0 }),
        compose_world_transforms(&non_finite, &[-1])
    );
}

#[test]
fn frame_counts_and_draw_validation() {
    let mut frame = identity_frame();
    assert_eq!(1, frame.draw_count());
    assert!(!frame.is_empty());
    frame.validate().expect("valid frame");

    frame.draws.push(SkinnedDraw::new(
        "draw-1",
        SkinnedMeshHandle::new(0),
        Mat4::from_translation(Vec3::new(1.0, 0.0, 0.0)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    ));
    assert_eq!(2, frame.draw_count());
    frame.validate().expect("second draw is valid");

    let mut wrong_palette = identity_frame();
    wrong_palette.draws[0].bone_palette.pop();
    assert_eq!(
        Err(SkinningError::PaletteLengthMismatch {
            expected: 2,
            actual: 1
        }),
        wrong_palette.validate()
    );

    let mut wrong_handle = identity_frame();
    wrong_handle.draws[0].mesh = SkinnedMeshHandle::new(7);
    assert_eq!(
        Err(SkinningError::MeshHandleOutOfRange {
            handle: 7,
            mesh_count: 1
        }),
        wrong_handle.validate()
    );

    let mut non_finite_model = identity_frame();
    non_finite_model.draws[0].model = Mat4::from_scale(Vec3::new(f32::INFINITY, 1.0, 1.0));
    assert_eq!(
        Err(SkinningError::NonFiniteModel { draw: 0 }),
        non_finite_model.validate()
    );

    let mut non_finite_palette = identity_frame();
    non_finite_palette.draws[0].bone_palette[1] = Mat4::from_scale(Vec3::new(1.0, f32::NAN, 1.0));
    assert_eq!(
        Err(SkinningError::NonFinitePalette { draw: 0, joint: 1 }),
        non_finite_palette.validate()
    );
}

#[test]
fn noop_pipeline_creation_and_prepare_counts() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );

    let mesh = skinned_quad(2);
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![mesh],
        vec![
            SkinnedDraw::new(
                "draw-0",
                SkinnedMeshHandle::new(0),
                Mat4::IDENTITY,
                Material::default(),
                vec![Mat4::IDENTITY, Mat4::IDENTITY],
            ),
            SkinnedDraw::new(
                "draw-1",
                SkinnedMeshHandle::new(0),
                Mat4::from_translation(Vec3::new(0.5, 0.0, 0.0)),
                Material::default(),
                vec![Mat4::IDENTITY, Mat4::from_rotation_z(0.4)],
            ),
        ],
    );
    renderer
        .prepare(
            &device,
            &queue,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
        )
        .expect("prepare skinned frame");
    assert_eq!(2, renderer.draw_count());
    assert_eq!(4, renderer.palette_joint_count());
    assert_eq!(1, renderer.mesh_count());
    assert!(!renderer.is_empty());

    // Encode into NOOP attachments: this exercises the pass, palette binding,
    // instance layout and draw calls through wgpu-core validation.
    let color = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-noop-color"),
        size: wgpu::Extent3d {
            width: 64,
            height: 64,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8UnormSrgb,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT,
        view_formats: &[],
    });
    let depth = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-noop-depth"),
        size: wgpu::Extent3d {
            width: 64,
            height: 64,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT,
        view_formats: &[],
    });
    let color_view = color.create_view(&wgpu::TextureViewDescriptor::default());
    let depth_view = depth.create_view(&wgpu::TextureViewDescriptor::default());
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-encoder"),
    });
    {
        let _clear = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-noop-clear"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &color_view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                view: &depth_view,
                depth_ops: Some(wgpu::Operations {
                    load: wgpu::LoadOp::Clear(1.0),
                    store: wgpu::StoreOp::Store,
                }),
                stencil_ops: None,
            }),
            ..Default::default()
        });
    }
    renderer.encode(&mut encoder, &color_view, &depth_view, false, false);
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());

    // An empty frame clears the prepared state and records no draws.
    renderer
        .prepare(
            &device,
            &queue,
            Mat4::IDENTITY,
            Vec3::ZERO,
            &SkinnedFrame::default(),
        )
        .expect("empty frame");
    assert_eq!(0, renderer.draw_count());
    assert_eq!(0, renderer.palette_joint_count());
    assert!(renderer.is_empty());
}

fn render_target(
    device: &wgpu::Device,
    label: &str,
    format: wgpu::TextureFormat,
    width: u32,
    height: u32,
) -> (wgpu::Texture, wgpu::TextureView) {
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some(label),
        size: wgpu::Extent3d {
            width,
            height,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT,
        view_formats: &[],
    });
    let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
    (texture, view)
}

#[test]
fn empty_skinned_frame_creates_no_prepass_or_velocity_work() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &SkinnedFrame::default(),
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: true,
            },
        )
        .expect("empty frame with temporal options");
    assert_eq!(0, renderer.draw_count());
    assert!(!renderer.depth_prepass_active());
    assert!(!renderer.velocity_prepared());
    assert_eq!(0, renderer.velocity_draw_count());
    assert_eq!(0, renderer.motion_history_len());
}

#[test]
fn noop_prepass_and_velocity_encode_when_requested() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let options = SkinningFrameOptions {
        depth_prepass: true,
        motion_vectors: true,
    };
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &identity_frame(),
            None,
            options,
        )
        .expect("prepare prepass/motion frame");
    assert_eq!(1, renderer.draw_count());
    assert!(renderer.depth_prepass_active());
    assert!(renderer.velocity_prepared());
    assert_eq!(1, renderer.velocity_draw_count());
    assert_eq!(1, renderer.motion_history_len());
    // The diagnostic counts current palettes only; previous palettes are
    // appended to the same storage buffer for the velocity shader.
    assert_eq!(2, renderer.palette_joint_count());

    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-prepass-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-prepass-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let (velocity, velocity_view) = render_target(
        &device,
        "oncraft-skinning-noop-velocity",
        wgpu::TextureFormat::Rgba16Float,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-temporal-encoder"),
    });
    {
        let _clear = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-noop-temporal-clear"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &color_view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                view: &depth_view,
                depth_ops: Some(wgpu::Operations {
                    load: wgpu::LoadOp::Clear(1.0),
                    store: wgpu::StoreOp::Store,
                }),
                stencil_ops: None,
            }),
            ..Default::default()
        });
    }
    renderer.encode_depth_prepass(&mut encoder, &depth_view);
    renderer.encode(&mut encoder, &color_view, &depth_view, false, true);
    {
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-noop-velocity-pass"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &velocity_view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(wgpu::Color::TRANSPARENT),
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                view: &depth_view,
                depth_ops: None,
                stencil_ops: None,
            }),
            ..Default::default()
        });
        renderer.encode_velocity_into(&mut pass);
    }
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, depth, velocity));

    // A later empty frame drops history and both work counters.
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::ZERO,
            &SkinnedFrame::default(),
            None,
            options,
        )
        .expect("empty frame after motion");
    assert_eq!(0, renderer.draw_count());
    assert!(!renderer.depth_prepass_active());
    assert!(!renderer.velocity_prepared());
    assert_eq!(0, renderer.motion_history_len());
}

fn texture(width: u32, height: u32) -> ModelTexture {
    ModelTexture {
        width,
        height,
        rgba: vec![255; (width as usize) * (height as usize) * 4],
        wrap_s: ModelWrap::Repeat,
        wrap_t: ModelWrap::ClampToEdge,
        mag_filter: ModelFilter::Linear,
        min_filter: ModelFilter::Nearest,
        srgb: true,
    }
}

fn pbr_draw(id: &str, alpha_mode: ModelAlphaMode, pbr: SkinnedPbrMaterial) -> SkinnedDraw {
    let material = Material {
        base_color: [0.4, 0.6, 0.8, 0.5],
        ..Default::default()
    };
    SkinnedDraw::new(
        id,
        SkinnedMeshHandle::new(0),
        Mat4::IDENTITY,
        material,
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial { alpha_mode, ..pbr }))
}

#[test]
fn invalid_material_extension_reports_exact_reasons() {
    let mut frame = identity_frame();
    frame.draws[0].material.base_color[0] = f32::NAN;
    let error = frame.validate().expect_err("non-finite factor");
    assert_eq!(
        SkinningError::InvalidMaterial {
            draw: 0,
            reason: "material factors must be finite",
        },
        error
    );
    assert_eq!(
        "draw 0 material: material factors must be finite",
        error.to_string()
    );

    let mut frame = identity_frame();
    frame.draws[0].pbr = Some(SkinnedPbrMaterial {
        normal_scale: f32::INFINITY,
        ..SkinnedPbrMaterial::default()
    });
    let error = frame.validate().expect_err("non-finite normal scale");
    assert_eq!(
        SkinningError::InvalidMaterial {
            draw: 0,
            reason: "normal scale must be finite",
        },
        error
    );

    let mut frame = identity_frame();
    frame.draws[0].pbr = Some(SkinnedPbrMaterial {
        occlusion_strength: f32::NAN,
        ..SkinnedPbrMaterial::default()
    });
    let error = frame.validate().expect_err("non-finite occlusion strength");
    assert_eq!(
        SkinningError::InvalidMaterial {
            draw: 0,
            reason: "occlusion strength must be finite",
        },
        error
    );

    for slot in [
        "base",
        "metallic-roughness",
        "normal",
        "occlusion",
        "emissive",
    ] {
        let empty = Arc::new(texture(0, 2));
        let mut pbr = SkinnedPbrMaterial::default();
        match slot {
            "base" => pbr.base_color_texture = Some(empty.clone()),
            "metallic-roughness" => pbr.metallic_roughness_texture = Some(empty.clone()),
            "normal" => pbr.normal_texture = Some(empty.clone()),
            "occlusion" => pbr.occlusion_texture = Some(empty.clone()),
            _ => pbr.emissive_texture = Some(empty.clone()),
        }
        let mut frame = identity_frame();
        frame.draws[0].pbr = Some(pbr);
        assert_eq!(
            Err(SkinningError::InvalidMaterial {
                draw: 0,
                reason: "texture dimensions must be non-zero",
            }),
            frame.validate(),
            "zero dimension in {slot}"
        );

        let mut short = texture(2, 2);
        short.rgba.pop();
        let mut pbr = SkinnedPbrMaterial::default();
        let short = Arc::new(short);
        match slot {
            "base" => pbr.base_color_texture = Some(short),
            "metallic-roughness" => pbr.metallic_roughness_texture = Some(short),
            "normal" => pbr.normal_texture = Some(short),
            "occlusion" => pbr.occlusion_texture = Some(short),
            _ => pbr.emissive_texture = Some(short),
        }
        let mut frame = identity_frame();
        frame.draws[0].pbr = Some(pbr);
        assert_eq!(
            Err(SkinningError::InvalidMaterial {
                draw: 0,
                reason: "texture RGBA length must equal width * height * 4",
            }),
            frame.validate(),
            "short RGBA in {slot}"
        );
    }

    let mut frame = identity_frame();
    frame.draws[0].pbr = Some(SkinnedPbrMaterial {
        base_color_texture: Some(Arc::new(texture(2, 2))),
        metallic_roughness_texture: Some(Arc::new(texture(2, 2))),
        normal_texture: Some(Arc::new(texture(2, 2))),
        occlusion_texture: Some(Arc::new(texture(2, 2))),
        emissive_texture: Some(Arc::new(texture(2, 2))),
        ..SkinnedPbrMaterial::default()
    });
    frame.validate().expect("valid full PBR material");
}

#[test]
fn blend_draws_are_skipped_by_prepass_and_velocity() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let mask_material = Material {
        alpha_cutoff: 0.4,
        ..Material::default()
    };
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![
            SkinnedDraw::new(
                "opaque",
                SkinnedMeshHandle::new(0),
                Mat4::IDENTITY,
                Material::default(),
                vec![Mat4::IDENTITY; 2],
            ),
            SkinnedDraw::new(
                "mask",
                SkinnedMeshHandle::new(0),
                Mat4::IDENTITY,
                mask_material,
                vec![Mat4::IDENTITY; 2],
            ),
            pbr_draw(
                "blend",
                ModelAlphaMode::Blend,
                SkinnedPbrMaterial::default(),
            ),
        ],
    );
    let options = SkinningFrameOptions {
        depth_prepass: true,
        motion_vectors: true,
    };
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            options,
        )
        .expect("prepare mixed alpha modes");
    assert_eq!(3, renderer.draw_count());
    assert!(renderer.depth_prepass_active());
    assert!(renderer.velocity_prepared());
    assert_eq!(2, renderer.velocity_draw_count());
    assert_eq!(3, renderer.motion_history_len());
    assert_eq!(6, renderer.palette_joint_count());

    let blend_only = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![pbr_draw(
            "blend",
            ModelAlphaMode::Blend,
            SkinnedPbrMaterial::default(),
        )],
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &blend_only,
            None,
            options,
        )
        .expect("prepare blend-only frame");
    assert_eq!(1, renderer.draw_count());
    assert!(!renderer.depth_prepass_active());
    assert!(!renderer.velocity_prepared());
    assert_eq!(0, renderer.velocity_draw_count());
    assert_eq!(1, renderer.motion_history_len());
}

#[test]
fn noop_prepare_and_encode_accepts_full_pbr_materials() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let base = Arc::new(texture(2, 2));
    let orm = Arc::new(ModelTexture {
        srgb: false,
        ..texture(2, 2)
    });
    let mask = pbr_draw(
        "mask",
        ModelAlphaMode::Mask,
        SkinnedPbrMaterial {
            base_color_texture: Some(base.clone()),
            metallic_roughness_texture: Some(orm.clone()),
            normal_texture: Some(orm.clone()),
            occlusion_texture: Some(orm.clone()),
            emissive_texture: Some(base.clone()),
            normal_scale: 0.5,
            occlusion_strength: 0.4,
            double_sided: true,
            ..SkinnedPbrMaterial::default()
        },
    );
    let blend_material = Material {
        base_color: [0.2, 0.4, 0.6, 0.3],
        ..Default::default()
    };
    let blend = SkinnedDraw::new(
        "blend",
        SkinnedMeshHandle::new(0),
        Mat4::from_translation(Vec3::new(0.5, 0.0, 0.0)),
        blend_material,
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        base_color_texture: Some(base.clone()),
        metallic_roughness_texture: Some(orm.clone()),
        normal_texture: Some(orm.clone()),
        occlusion_texture: Some(orm.clone()),
        emissive_texture: Some(base.clone()),
        alpha_mode: ModelAlphaMode::Blend,
        double_sided: true,
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![mask, blend],
    );
    let options = SkinningFrameOptions {
        depth_prepass: true,
        motion_vectors: true,
    };
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            options,
        )
        .expect("prepare PBR frame");
    assert_eq!(2, renderer.draw_count());
    assert_eq!(1, renderer.velocity_draw_count());

    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-pbr-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (hdr, hdr_view) = render_target(
        &device,
        "oncraft-skinning-noop-pbr-hdr",
        wgpu::TextureFormat::Rgba16Float,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-pbr-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let (velocity, velocity_view) = render_target(
        &device,
        "oncraft-skinning-noop-pbr-velocity",
        wgpu::TextureFormat::Rgba16Float,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-pbr-encoder"),
    });
    renderer.encode_depth_prepass(&mut encoder, &depth_view);
    renderer.encode(&mut encoder, &color_view, &depth_view, false, true);
    renderer.encode(&mut encoder, &hdr_view, &depth_view, true, true);
    {
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-noop-pbr-velocity-pass"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &velocity_view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(wgpu::Color::TRANSPARENT),
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                view: &depth_view,
                depth_ops: None,
                stencil_ops: None,
            }),
            ..Default::default()
        });
        renderer.encode_velocity_into(&mut pass);
    }
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, hdr, depth, velocity));
}

const CUSTOM_SKINNED_WGSL: &str = r#"
struct Frame {
    view_proj: mat4x4<f32>,
    camera_position: vec4<f32>,
    light_direction: vec4<f32>,
    light_color: vec4<f32>,
    ambient: vec4<f32>,
    light_view_proj: array<mat4x4<f32>, 4>,
    cascade_splits: vec4<f32>,
    shadow_params: vec4<f32>,
};
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;

struct VsIn {
    @location(0) position: vec3<f32>,
    @location(3) joint_indices: vec4<u32>,
    @location(4) weights: vec4<f32>,
    @location(5) model_0: vec4<f32>,
    @location(6) model_1: vec4<f32>,
    @location(7) model_2: vec4<f32>,
    @location(8) model_3: vec4<f32>,
    @location(15) skin: vec4<u32>,
};
struct VsOut {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) color: vec4<f32>,
};
@vertex fn vs_main(input: VsIn) -> VsOut {
    var blended = mat4x4<f32>(
        vec4<f32>(0.0), vec4<f32>(0.0), vec4<f32>(0.0), vec4<f32>(0.0),
    );
    for (var i = 0u; i < 4u; i = i + 1u) {
        let weight = input.weights[i];
        if (weight > 0.0) {
            blended = blended + palette[input.skin.x + input.joint_indices[i]] * weight;
        }
    }
    let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3);
    let local = blended * vec4<f32>(input.position, 1.0);
    var out: VsOut;
    out.clip_position = frame.view_proj * (model * local);
    out.color = material_params[0];
    return out;
}
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> {
    return input.color;
}
"#;

#[test]
fn noop_custom_skinned_shader_renders_with_params_prepass_and_skips_velocity() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
        "skinned-tint",
        CUSTOM_SKINNED_WGSL,
        [[0.25, 0.5, 0.75, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque,
        oncraft_wgpu_renderer::shader_material::CustomShaderCull::Back,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned,
    )
    .expect("valid skinned custom shader");
    let draw = SkinnedDraw::new(
        "custom",
        SkinnedMeshHandle::new(0),
        Mat4::IDENTITY,
        Material::default(),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![draw],
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: true,
            },
        )
        .expect("prepare custom skinned frame");
    assert_eq!(1, renderer.draw_count());
    assert!(renderer.depth_prepass_active());
    assert!(
        !renderer.velocity_prepared(),
        "custom skinned draws must not emit built-in velocity vectors"
    );
    assert_eq!(0, renderer.velocity_draw_count());
    assert_eq!(1, renderer.motion_history_len());

    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-custom-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (hdr, hdr_view) = render_target(
        &device,
        "oncraft-skinning-noop-custom-hdr",
        wgpu::TextureFormat::Rgba16Float,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-custom-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-custom-encoder"),
    });
    renderer.encode_depth_prepass(&mut encoder, &depth_view);
    renderer.encode(&mut encoder, &color_view, &depth_view, false, true);
    renderer.encode(&mut encoder, &hdr_view, &depth_view, true, true);
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, hdr, depth));
}

#[test]
fn noop_custom_skinned_additive_blend_skips_prepass_and_velocity() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
        "skinned-additive",
        CUSTOM_SKINNED_WGSL,
        [[0.4, 0.3, 0.2, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Additive,
        oncraft_wgpu_renderer::shader_material::CustomShaderCull::Back,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned,
    )
    .expect("valid additive skinned custom shader");
    let draw = SkinnedDraw::new(
        "custom-additive",
        SkinnedMeshHandle::new(0),
        Mat4::IDENTITY,
        Material::default(),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![draw],
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: true,
            },
        )
        .expect("prepare additive custom skinned frame");
    assert_eq!(1, renderer.draw_count());
    assert!(
        !renderer.depth_prepass_active(),
        "additive skinned draws must skip the depth prepass"
    );
    assert!(
        !renderer.velocity_prepared(),
        "additive skinned draws must not emit velocity vectors"
    );
    assert_eq!(0, renderer.velocity_draw_count());
    assert_eq!(1, renderer.motion_history_len());

    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-additive-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (hdr, hdr_view) = render_target(
        &device,
        "oncraft-skinning-noop-additive-hdr",
        wgpu::TextureFormat::Rgba16Float,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-additive-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-additive-encoder"),
    });
    renderer.encode(&mut encoder, &color_view, &depth_view, false, true);
    renderer.encode(&mut encoder, &hdr_view, &depth_view, true, true);
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, hdr, depth));
}

#[test]
fn noop_custom_skinned_shader_opt_in_standard_velocity_emits_instances() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
        "skinned-standard-velocity",
        CUSTOM_SKINNED_WGSL,
        [[0.25, 0.5, 0.75, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque,
        oncraft_wgpu_renderer::shader_material::CustomShaderCull::Back,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned,
    )
    .expect("valid skinned custom shader")
    .with_velocity(oncraft_wgpu_renderer::shader_material::CustomShaderVelocity::StandardSkinned);
    let draw = SkinnedDraw::new(
        "custom-velocity",
        SkinnedMeshHandle::new(0),
        Mat4::IDENTITY,
        Material::default(),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![draw],
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: true,
            },
        )
        .expect("prepare custom skinned frame with opt-in velocity");
    assert_eq!(1, renderer.draw_count());
    assert!(renderer.depth_prepass_active());
    assert!(
        renderer.velocity_prepared(),
        "opt-in custom skinned shader must prepare built-in velocity instances"
    );
    assert_eq!(1, renderer.velocity_draw_count());
    assert_eq!(1, renderer.motion_history_len());
    assert_eq!(2, renderer.palette_joint_count());

    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-custom-velocity-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-custom-velocity-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let (velocity, velocity_view) = render_target(
        &device,
        "oncraft-skinning-noop-custom-velocity-target",
        wgpu::TextureFormat::Rgba16Float,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-custom-velocity-encoder"),
    });
    renderer.encode_depth_prepass(&mut encoder, &depth_view);
    renderer.encode(&mut encoder, &color_view, &depth_view, false, true);
    {
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-noop-custom-velocity-pass"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &velocity_view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(wgpu::Color::TRANSPARENT),
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                view: &depth_view,
                depth_ops: None,
                stencil_ops: None,
            }),
            ..Default::default()
        });
        renderer.encode_velocity_into(&mut pass);
    }
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, depth, velocity));
}

#[test]
fn noop_custom_skinned_shader_depth_entry_builds_prepass() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = format!(
        "{CUSTOM_SKINNED_WGSL}\n@fragment fn fs_depth(input: VsOut, @builtin(front_facing) front_facing: bool) {{\n    if (!front_facing && material_params[0].a < 0.5) {{ discard; }}\n}}\n"
    );
    let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
        "skinned-tint-depth",
        wgsl,
        [[0.25, 0.5, 0.75, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque,
        oncraft_wgpu_renderer::shader_material::CustomShaderCull::None,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned,
    )
    .expect("valid skinned custom shader with depth entry");
    assert!(spec.reflection.has_depth_entry);
    let draw = SkinnedDraw::new(
        "custom-depth",
        SkinnedMeshHandle::new(0),
        Mat4::IDENTITY,
        Material::default(),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![draw],
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: false,
            },
        )
        .expect("prepare custom skinned depth-entry frame");
    assert_eq!(1, renderer.draw_count());
    assert!(renderer.depth_prepass_active());
    assert_eq!(0, renderer.velocity_draw_count());

    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-depth-entry-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-depth-entry-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-depth-entry-encoder"),
    });
    renderer.encode_depth_prepass(&mut encoder, &depth_view);
    renderer.encode(&mut encoder, &color_view, &depth_view, false, true);
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, depth));
}

#[test]
fn custom_skinned_shader_depth_entry_rejects_standard_velocity() {
    let wgsl = format!(
        "{CUSTOM_SKINNED_WGSL}\n@fragment fn fs_depth(input: VsOut, @builtin(front_facing) front_facing: bool) {{\n    if (!front_facing && material_params[0].a < 0.5) {{ discard; }}\n}}\n"
    );
    let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
        "skinned-tint-depth-velocity",
        wgsl,
        [[0.25, 0.5, 0.75, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque,
        oncraft_wgpu_renderer::shader_material::CustomShaderCull::None,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned,
    )
    .expect("valid skinned custom shader with depth entry");
    assert!(spec.reflection.has_depth_entry);
    let err = spec
        .try_with_velocity(
            oncraft_wgpu_renderer::shader_material::CustomShaderVelocity::StandardSkinned,
        )
        .expect_err("fs_depth + standard velocity must be rejected");
    assert_eq!(
        err,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialValidationError::VelocityIncompatibleWithDepthEntry
    );
}

#[test]
fn noop_custom_skinned_shader_fs_depth_no_discard_builds_prepass() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = format!("{CUSTOM_SKINNED_WGSL}\n@fragment fn fs_depth() {{ }}\n");
    let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
        "skinned-depth-nodiscard",
        wgsl,
        [[0.25, 0.5, 0.75, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque,
        oncraft_wgpu_renderer::shader_material::CustomShaderCull::Back,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned,
    )
    .expect("valid skinned custom shader with fs_depth");
    assert!(spec.reflection.has_depth_entry);
    let draw = SkinnedDraw::new(
        "custom-depth-nodiscard",
        SkinnedMeshHandle::new(0),
        Mat4::IDENTITY,
        Material::default(),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![draw],
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: false,
            },
        )
        .expect("prepare custom skinned fs_depth nodiscard frame");
    assert!(renderer.depth_prepass_active());
    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-depth-nodiscard-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-depth-nodiscard-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-depth-nodiscard-encoder"),
    });
    renderer.encode_depth_prepass(&mut encoder, &depth_view);
    renderer.encode(&mut encoder, &color_view, &depth_view, false, true);
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, depth));
}

#[test]
fn noop_custom_skinned_shader_alpha_no_cull_renders() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
        "skinned-alpha-nocull",
        CUSTOM_SKINNED_WGSL,
        [[0.2, 0.4, 0.6, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Alpha,
        oncraft_wgpu_renderer::shader_material::CustomShaderCull::None,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned,
    )
    .expect("valid alpha no-cull skinned custom shader");
    let draw = SkinnedDraw::new(
        "custom-alpha-nocull",
        SkinnedMeshHandle::new(0),
        Mat4::IDENTITY,
        Material::default(),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![draw],
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: false,
            },
        )
        .expect("prepare alpha no-cull custom frame");
    assert_eq!(1, renderer.draw_count());
    assert!(!renderer.depth_prepass_active(), "alpha must skip prepass");

    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-alpha-nocull-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-alpha-nocull-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-alpha-nocull-encoder"),
    });
    renderer.encode(&mut encoder, &color_view, &depth_view, false, false);
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, depth));
}

#[test]
fn noop_custom_skinned_shader_front_cull_renders() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
        "skinned-front-cull",
        CUSTOM_SKINNED_WGSL,
        [[0.3, 0.6, 0.9, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque,
        oncraft_wgpu_renderer::shader_material::CustomShaderCull::Front,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned,
    )
    .expect("valid front-cull skinned custom shader");
    let draw = SkinnedDraw::new(
        "custom-front-cull",
        SkinnedMeshHandle::new(0),
        Mat4::IDENTITY,
        Material::default(),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![draw],
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: false,
            },
        )
        .expect("prepare front-cull custom frame");
    assert_eq!(1, renderer.draw_count());
    assert!(renderer.depth_prepass_active());

    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-front-cull-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-front-cull-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-front-cull-encoder"),
    });
    renderer.encode_depth_prepass(&mut encoder, &depth_view);
    renderer.encode(&mut encoder, &color_view, &depth_view, false, true);
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, depth));
}

#[test]
fn noop_custom_skinned_shader_additive_front_cull_renders() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
        "skinned-additive-front-cull",
        CUSTOM_SKINNED_WGSL,
        [[0.2, 0.4, 0.6, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Additive,
        oncraft_wgpu_renderer::shader_material::CustomShaderCull::Front,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned,
    )
    .expect("valid additive front-cull skinned custom shader");
    let draw = SkinnedDraw::new(
        "custom-additive-front-cull",
        SkinnedMeshHandle::new(0),
        Mat4::IDENTITY,
        Material::default(),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![draw],
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: false,
            },
        )
        .expect("prepare additive front-cull custom frame");
    assert_eq!(1, renderer.draw_count());
    assert!(
        !renderer.depth_prepass_active(),
        "additive must skip prepass"
    );
    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-additive-front-cull-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-additive-front-cull-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-additive-front-cull-encoder"),
    });
    renderer.encode(&mut encoder, &color_view, &depth_view, false, false);
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, depth));
}

#[test]
fn noop_custom_skinned_shader_opaque_no_cull_fs_depth_renders() {
    let (_instance, device, queue) = noop_device();
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = format!("{CUSTOM_SKINNED_WGSL}\n@fragment fn fs_depth() {{ }}\n");
    let spec = oncraft_wgpu_renderer::shader_material::CustomShaderSpec::new_with_abi(
        "skinned-opaque-nocull-depth",
        wgsl,
        [[0.1, 0.9, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        oncraft_wgpu_renderer::shader_material::CustomShaderBlend::Opaque,
        oncraft_wgpu_renderer::shader_material::CustomShaderCull::None,
        oncraft_wgpu_renderer::shader_material::ShaderMaterialAbi::Skinned,
    )
    .expect("valid opaque no-cull fs_depth skinned custom shader");
    assert!(spec.reflection.has_depth_entry);
    let draw = SkinnedDraw::new(
        "custom-opaque-nocull-depth",
        SkinnedMeshHandle::new(0),
        Mat4::IDENTITY,
        Material::default(),
        vec![Mat4::IDENTITY; 2],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_quad(2)],
        vec![draw],
    );
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            Mat4::IDENTITY,
            Mat4::IDENTITY,
            Vec3::new(0.0, 0.0, 4.0),
            &frame,
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: false,
            },
        )
        .expect("prepare opaque no-cull fs_depth custom frame");
    assert!(renderer.depth_prepass_active());
    let (color, color_view) = render_target(
        &device,
        "oncraft-skinning-noop-opaque-nocull-depth-color",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        64,
        64,
    );
    let (depth, depth_view) = render_target(
        &device,
        "oncraft-skinning-noop-opaque-nocull-depth-depth",
        oncraft_wgpu_renderer::renderer::DEPTH_FORMAT,
        64,
        64,
    );
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-noop-opaque-nocull-depth-encoder"),
    });
    renderer.encode_depth_prepass(&mut encoder, &depth_view);
    renderer.encode(&mut encoder, &color_view, &depth_view, false, true);
    queue.submit(Some(encoder.finish()));
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    drop((color, depth));
}
