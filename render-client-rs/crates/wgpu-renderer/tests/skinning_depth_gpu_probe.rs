use std::sync::Arc;

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat4, Quat, Vec3};
use oncraft_wgpu_renderer::shader_material::{
    CustomShaderBlend, CustomShaderCull, CustomShaderSpec, ShaderMaterialAbi,
};
use oncraft_wgpu_renderer::{
    cube_mesh, DirectionalLight, Material, SkinnedDraw, SkinnedFrame, SkinnedMesh,
    SkinnedMeshHandle, SkinnedPbrMaterial, SkinnedVertex, SkinningFrameOptions, SkinningRenderer,
};

const WIDTH: u32 = 320;
const HEIGHT: u32 = 240;

fn open_device() -> Option<(wgpu::Device, wgpu::Queue, String)> {
    let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
    descriptor.backends = wgpu::Backends::VULKAN;
    let instance = wgpu::Instance::new(descriptor);
    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::HighPerformance,
        force_fallback_adapter: false,
        compatible_surface: None,
        apply_limit_buckets: false,
    }))
    .ok()?;
    let info = adapter.get_info();
    let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("oncraft-skinning-depth-probe"),
        required_features: wgpu::Features::empty(),
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .ok()?;
    Some((device, queue, format!("{} ({:?})", info.name, info.backend)))
}

fn skinned_cube() -> SkinnedMesh {
    let (source, indices) = cube_mesh();
    let vertices = source
        .iter()
        .map(|vertex| {
            let joint = if vertex.position[1] >= 0.0 { 1 } else { 0 };
            SkinnedVertex::single_joint(vertex.position, vertex.normal, vertex.uv, joint)
        })
        .collect();
    SkinnedMesh::new(vertices, indices, 2).expect("two-joint cube")
}

fn render_rgba(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    renderer: &mut SkinningRenderer,
    frame: &SkinnedFrame,
) -> Vec<u8> {
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);
    renderer
        .prepare_with_shadow_and_options(
            device,
            queue,
            view_proj,
            Mat4::IDENTITY,
            eye,
            frame,
            None,
            SkinningFrameOptions {
                depth_prepass: true,
                motion_vectors: false,
            },
        )
        .expect("prepare frame");
    let color = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-depth-probe-color"),
        size: wgpu::Extent3d {
            width: WIDTH,
            height: HEIGHT,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8UnormSrgb,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
        view_formats: &[],
    });
    let depth = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-depth-probe-depth"),
        size: wgpu::Extent3d {
            width: WIDTH,
            height: HEIGHT,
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
        label: Some("oncraft-skinning-depth-probe-encoder"),
    });
    {
        let _clear = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-depth-probe-clear"),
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
    let readback = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-skinning-depth-probe-readback"),
        size: u64::from(WIDTH * HEIGHT * 4),
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    encoder.copy_texture_to_buffer(
        wgpu::TexelCopyTextureInfo {
            texture: &color,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        wgpu::TexelCopyBufferInfo {
            buffer: &readback,
            layout: wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(WIDTH * 4),
                rows_per_image: Some(HEIGHT),
            },
        },
        wgpu::Extent3d {
            width: WIDTH,
            height: HEIGHT,
            depth_or_array_layers: 1,
        },
    );
    queue.submit(Some(encoder.finish()));
    let slice = readback.slice(..);
    slice.map_async(wgpu::MapMode::Read, |_| {});
    device
        .poll(wgpu::PollType::wait_indefinitely())
        .expect("device poll");
    let image = slice.get_mapped_range().expect("mapped readback").to_vec();
    readback.unmap();
    image
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_fs_depth_no_discard_renders_parameter_color() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping custom depth nodiscard GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom depth nodiscard GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { /* keep depth */ }
"#;
    let spec = CustomShaderSpec::new_with_abi(
        "skinned-flat-depth-nodiscard",
        wgsl,
        [[0.25, 0.5, 0.75, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Back,
        ShaderMaterialAbi::Skinned,
    )
    .expect("valid custom skinned fs_depth shader");
    assert!(spec.reflection.has_depth_entry);
    let draw = SkinnedDraw::new(
        "custom-depth-nodiscard",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![draw],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = &image[center..center + 4];
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!(
        "custom depth nodiscard center: rgba {:?}, non-black {non_black}",
        pixel
    );
    assert!(
        non_black > 500,
        "fs_depth without discard must keep depth so Equal color pass renders"
    );
    for (ch, expected) in [137i32, 188, 225].into_iter().enumerate() {
        let delta = (i32::from(pixel[ch]) - expected).abs();
        assert!(
            delta <= 4,
            "channel {ch} = {}, expected ~{expected}",
            pixel[ch]
        );
    }
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_alpha_blend_front_does_not_occlude_back_draw() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping alpha depth-write GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom alpha depth-write GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let make = |name: &str, color: [f32; 4], z: f32| {
        let spec = Arc::new(
            CustomShaderSpec::new_with_abi(
                name,
                wgsl,
                [color, [0.0; 4], [0.0; 4], [0.0; 4]],
                CustomShaderBlend::Alpha,
                CustomShaderCull::Back,
                ShaderMaterialAbi::Skinned,
            )
            .expect("valid alpha shader"),
        );
        SkinnedDraw::new(
            name,
            SkinnedMeshHandle::new(0),
            Mat4::from_scale_rotation_translation(
                Vec3::splat(1.15),
                Quat::IDENTITY,
                Vec3::new(0.0, 0.0, z),
            ),
            Material::default(),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )
        .with_pbr(Some(SkinnedPbrMaterial {
            custom_shader: Some(spec),
            ..SkinnedPbrMaterial::default()
        }))
    };
    // Front is invisible but closer; back is green. If front wrote depth, back would be occluded.
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![
            make("front-invisible", [0.0, 0.0, 0.0, 0.0], 0.0),
            make("back-green", [0.0, 1.0, 0.0, 0.5], -1.5),
        ],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = &image[center..center + 4];
    println!("alpha front-no-depth-write center: rgba {:?}", pixel);
    assert!(
        pixel[1] > 140,
        "back green must remain visible, got {:?}",
        pixel
    );
    assert!(
        pixel[1] > pixel[0] + 50,
        "green must dominate, got {:?}",
        pixel
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_additive_blend_front_does_not_occlude_back_draw() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping additive depth-write GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom additive depth-write GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let make = |name: &str, color: [f32; 4], z: f32| {
        let spec = Arc::new(
            CustomShaderSpec::new_with_abi(
                name,
                wgsl,
                [color, [0.0; 4], [0.0; 4], [0.0; 4]],
                CustomShaderBlend::Additive,
                CustomShaderCull::Back,
                ShaderMaterialAbi::Skinned,
            )
            .expect("valid additive shader"),
        );
        SkinnedDraw::new(
            name,
            SkinnedMeshHandle::new(0),
            Mat4::from_scale_rotation_translation(
                Vec3::splat(1.15),
                Quat::IDENTITY,
                Vec3::new(0.0, 0.0, z),
            ),
            Material::default(),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )
        .with_pbr(Some(SkinnedPbrMaterial {
            custom_shader: Some(spec),
            ..SkinnedPbrMaterial::default()
        }))
    };
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![
            make("front-invisible", [0.0, 0.0, 0.0, 0.0], 0.0),
            make("back-green", [0.0, 1.0, 0.0, 0.5], -1.5),
        ],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = &image[center..center + 4];
    println!("additive front-no-depth-write center: rgba {:?}", pixel);
    assert!(
        pixel[1] > 140,
        "back green must remain visible, got {:?}",
        pixel
    );
    assert!(
        pixel[1] > pixel[0] + 50,
        "green must dominate, got {:?}",
        pixel
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_opaque_front_occludes_back_draw() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping opaque depth GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom opaque depth GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let make = |name: &str, color: [f32; 4], z: f32| {
        let spec = Arc::new(
            CustomShaderSpec::new_with_abi(
                name,
                wgsl,
                [color, [0.0; 4], [0.0; 4], [0.0; 4]],
                CustomShaderBlend::Opaque,
                CustomShaderCull::Back,
                ShaderMaterialAbi::Skinned,
            )
            .expect("valid opaque shader"),
        );
        SkinnedDraw::new(
            name,
            SkinnedMeshHandle::new(0),
            Mat4::from_scale_rotation_translation(
                Vec3::splat(1.15),
                Quat::IDENTITY,
                Vec3::new(0.0, 0.0, z),
            ),
            Material::default(),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )
        .with_pbr(Some(SkinnedPbrMaterial {
            custom_shader: Some(spec),
            ..SkinnedPbrMaterial::default()
        }))
    };
    // Front red submitted after back green; depth should still make red win.
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![
            make("back-green", [0.0, 1.0, 0.0, 1.0], -1.5),
            make("front-red", [1.0, 0.0, 0.0, 1.0], 0.0),
        ],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = &image[center..center + 4];
    println!("opaque depth center: rgba {:?}", pixel);
    assert!(
        pixel[0] > 180,
        "front red must win depth test, got {:?}",
        pixel
    );
    assert!(
        pixel[1] < 80,
        "back green must be occluded, got {:?}",
        pixel
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_alpha_front_cull_renders_visible_back_faces() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping alpha front-cull GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom alpha front-cull GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = Arc::new(
        CustomShaderSpec::new_with_abi(
            "skinned-alpha-front-cull",
            wgsl,
            [[0.2, 0.6, 1.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Alpha,
            CustomShaderCull::Front,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid alpha front-cull shader"),
    );
    let draw = SkinnedDraw::new(
        "alpha-front-cull",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(spec),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![draw],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!("alpha front-cull non-black pixels: {non_black}");
    assert!(
        non_black > 100,
        "alpha front-cull should render visible back faces"
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_additive_front_cull_renders_visible_back_faces() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping additive front-cull GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom additive front-cull GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = Arc::new(
        CustomShaderSpec::new_with_abi(
            "skinned-additive-front-cull",
            wgsl,
            [[0.2, 0.6, 1.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Additive,
            CustomShaderCull::Front,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid additive front-cull shader"),
    );
    let draw = SkinnedDraw::new(
        "additive-front-cull",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(spec),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![draw],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!("additive front-cull non-black pixels: {non_black}");
    assert!(
        non_black > 100,
        "additive front-cull should render visible back faces"
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_opaque_front_cull_renders_visible_back_faces() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping opaque front-cull GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom opaque front-cull GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
    let spec = Arc::new(
        CustomShaderSpec::new_with_abi(
            "skinned-opaque-front-cull",
            wgsl,
            [[0.9, 0.35, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Opaque,
            CustomShaderCull::Front,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid opaque front-cull shader"),
    );
    let draw = SkinnedDraw::new(
        "opaque-front-cull",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(spec),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![draw],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!("opaque front-cull non-black pixels: {non_black}");
    assert!(
        non_black > 100,
        "opaque front-cull should render visible back faces"
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_opaque_front_cull_fs_depth_no_discard_renders_back_faces() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping opaque front-cull fs_depth GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom opaque front-cull fs_depth GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { /* keep depth */ }
"#;
    let spec = Arc::new(
        CustomShaderSpec::new_with_abi(
            "skinned-opaque-front-cull-fs-depth",
            wgsl,
            [[0.9, 0.35, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Opaque,
            CustomShaderCull::Front,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid opaque front-cull fs_depth shader"),
    );
    assert!(spec.reflection.has_depth_entry);
    let draw = SkinnedDraw::new(
        "opaque-front-cull-fs-depth",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(spec),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![draw],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = &image[center..center + 4];
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!(
        "opaque front-cull fs_depth center pixel: {:?}, non-black pixels: {non_black}",
        pixel
    );
    assert!(
        pixel[0] > 150,
        "front-cull fs_depth should render visible back faces (center red channel)"
    );
    assert!(
        non_black > 100,
        "front-cull fs_depth should render visible back faces"
    );
}

#[test]
fn custom_skinned_alpha_front_cull_fs_depth_is_rejected() {
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { /* keep depth */ }
"#;
    let err = CustomShaderSpec::new_with_abi(
        "skinned-alpha-front-cull-fs-depth",
        wgsl,
        [[0.2, 0.6, 1.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Alpha,
        CustomShaderCull::Front,
        ShaderMaterialAbi::Skinned,
    )
    .expect_err("transparent fs_depth must be rejected");
    assert!(err.to_string().contains("fs_depth"));
}

#[test]
fn custom_skinned_additive_front_cull_fs_depth_is_rejected() {
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { /* keep depth */ }
"#;
    let err = CustomShaderSpec::new_with_abi(
        "skinned-additive-front-cull-fs-depth",
        wgsl,
        [[0.2, 0.6, 1.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Additive,
        CustomShaderCull::Front,
        ShaderMaterialAbi::Skinned,
    )
    .expect_err("transparent fs_depth must be rejected");
    assert!(err.to_string().contains("fs_depth"));
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_opaque_front_cull_fs_depth_discard_renders_nothing() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!(
            "skipping opaque front-cull fs_depth discard GPU probe: no Vulkan adapter available"
        );
        return;
    };
    println!("custom opaque front-cull fs_depth discard GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { discard; }
"#;
    let spec = Arc::new(
        CustomShaderSpec::new_with_abi(
            "skinned-opaque-front-cull-fs-depth-discard",
            wgsl,
            [[0.9, 0.35, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Opaque,
            CustomShaderCull::Front,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid opaque front-cull fs_depth discard shader"),
    );
    assert!(spec.reflection.has_depth_entry);
    let draw = SkinnedDraw::new(
        "opaque-front-cull-fs-depth-discard",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(spec),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![draw],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!("opaque front-cull fs_depth discard non-black pixels: {non_black}");
    assert_eq!(
        non_black, 0,
        "front-cull fs_depth discard must leave prepass depth empty so color pass writes nothing"
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_opaque_back_cull_fs_depth_discard_renders_nothing() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!(
            "skipping opaque back-cull fs_depth discard GPU probe: no Vulkan adapter available"
        );
        return;
    };
    println!("custom opaque back-cull fs_depth discard GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { discard; }
"#;
    let spec = Arc::new(
        CustomShaderSpec::new_with_abi(
            "skinned-opaque-back-cull-fs-depth-discard",
            wgsl,
            [[0.9, 0.35, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Opaque,
            CustomShaderCull::Back,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid opaque back-cull fs_depth discard shader"),
    );
    assert!(spec.reflection.has_depth_entry);
    let draw = SkinnedDraw::new(
        "opaque-back-cull-fs-depth-discard",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(spec),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![draw],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!("opaque back-cull fs_depth discard non-black pixels: {non_black}");
    assert_eq!(
        non_black, 0,
        "back-cull fs_depth discard must leave prepass depth empty so color pass writes nothing"
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_opaque_no_cull_fs_depth_discard_renders_nothing() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!(
            "skipping opaque no-cull fs_depth discard GPU probe: no Vulkan adapter available"
        );
        return;
    };
    println!("custom opaque no-cull fs_depth discard GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { discard; }
"#;
    let spec = Arc::new(
        CustomShaderSpec::new_with_abi(
            "skinned-opaque-no-cull-fs-depth-discard",
            wgsl,
            [[0.9, 0.35, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Opaque,
            CustomShaderCull::None,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid opaque no-cull fs_depth discard shader"),
    );
    assert!(spec.reflection.has_depth_entry);
    let draw = SkinnedDraw::new(
        "opaque-no-cull-fs-depth-discard",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(spec),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![draw],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!("opaque no-cull fs_depth discard non-black pixels: {non_black}");
    assert_eq!(
        non_black, 0,
        "no-cull fs_depth discard must leave prepass depth empty so color pass writes nothing"
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_opaque_no_cull_fs_depth_no_discard_renders_parameter_color() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping no-cull fs_depth nodiscard GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom no-cull fs_depth nodiscard GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = r#"
struct Frame { view_proj: mat4x4<f32>, camera_position: vec4<f32>, light_direction: vec4<f32>, light_color: vec4<f32>, ambient: vec4<f32>, light_view_proj: array<mat4x4<f32>, 4>, cascade_splits: vec4<f32>, shadow_params: vec4<f32>, };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(0) @binding(1) var<storage, read> palette: array<mat4x4<f32>>;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(3) joint_indices: vec4<u32>, @location(4) weights: vec4<f32>, @location(5) model_0: vec4<f32>, @location(6) model_1: vec4<f32>, @location(7) model_2: vec4<f32>, @location(8) model_3: vec4<f32>, @location(15) skin: vec4<u32>, };
struct VsOut { @builtin(position) clip_position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VsIn) -> VsOut { let joint = input.joint_indices.x; let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0); let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip_position = frame.view_proj * (model * local); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
@fragment fn fs_depth() { /* keep depth */ }
"#;
    let spec = Arc::new(
        CustomShaderSpec::new_with_abi(
            "skinned-opaque-no-cull-fs-depth-nodiscard",
            wgsl,
            [[0.9, 0.35, 0.2, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Opaque,
            CustomShaderCull::None,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid opaque no-cull fs_depth nodiscard shader"),
    );
    assert!(spec.reflection.has_depth_entry);
    let draw = SkinnedDraw::new(
        "opaque-no-cull-fs-depth-nodiscard",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(spec),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![draw],
    );
    let image = render_rgba(&device, &queue, &mut renderer, &frame);
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = &image[center..center + 4];
    let non_black = image
        .chunks_exact(4)
        .filter(|p| p[0] as u32 + p[1] as u32 + p[2] as u32 > 30)
        .count();
    println!(
        "no-cull fs_depth nodiscard center pixel: {:?}, non-black pixels: {non_black}",
        pixel
    );
    assert!(
        pixel[0] > 150,
        "no-cull fs_depth nodiscard should render visible faces (center red channel)"
    );
    assert!(
        non_black > 100,
        "no-cull fs_depth nodiscard should render visible faces"
    );
}
