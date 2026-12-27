//! Real-adapter acceptance probe for the standalone skinning foundation.
//!
//! The probe renders the same two-joint cube twice: once with an identity
//! palette and once with the upper bone translated/rotated. The second image
//! must stay non-black and differ from the first, which proves that the bone
//! palette reached the GPU and that the linear blend changed vertex positions.
//!
//! `#[ignore]`: creates a Vulkan device (DX12 device creation is not allowed on
//! the host). Run:
//! `cargo test -p oncraft-wgpu-renderer --test skinning_gpu_probe -- --ignored --nocapture`
//!
//! If no Vulkan adapter is present the test prints a skip message and returns
//! successfully instead of failing.

use std::sync::Arc;

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat4, Quat, Vec3};
use oncraft_wgpu_renderer::shader_material::{
    CustomShaderBlend, CustomShaderCull, CustomShaderSpec, CustomShaderVelocity, ShaderMaterialAbi,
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
        label: Some("oncraft-skinning-probe"),
        required_features: wgpu::Features::empty(),
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .ok()?;
    Some((device, queue, format!("{} ({:?})", info.name, info.backend)))
}

/// Two-joint cube: every vertex above the equator belongs to joint 1, the rest
/// to joint 0. All weights are rigid (one influence) so the expected GPU result
/// has no interpolation ambiguity.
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

fn skinned_frame(mesh: &SkinnedMesh, palette: Vec<Mat4>) -> SkinnedFrame {
    SkinnedFrame::with_content(
        DirectionalLight {
            direction: [0.45, 0.9, 0.55],
            color: [1.0, 0.97, 0.92],
            intensity: 4.0,
            ambient: [0.045, 0.05, 0.06],
        },
        vec![mesh.clone()],
        vec![SkinnedDraw::new(
            "bar",
            SkinnedMeshHandle::new(0),
            Mat4::from_scale(Vec3::splat(1.15)),
            Material::new([0.85, 0.35, 0.12, 1.0], 0.0, 0.45, [0.0; 3]),
            palette,
        )],
    )
}

fn render(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    renderer: &mut SkinningRenderer,
    frame: &SkinnedFrame,
    view_proj: Mat4,
    eye: Vec3,
) -> Vec<u8> {
    let color = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-probe-color"),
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
        label: Some("oncraft-skinning-probe-depth"),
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

    renderer
        .prepare(device, queue, view_proj, eye, frame)
        .expect("prepare skinned probe frame");

    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-probe-encoder"),
    });
    {
        let _clear = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-probe-clear"),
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

    let readback = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-skinning-probe-readback"),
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
    let data = slice.get_mapped_range().expect("mapped readback").to_vec();
    readback.unmap();
    data
}

fn changed_pixels(left: &[u8], right: &[u8]) -> usize {
    let (left, _) = left.as_chunks::<4>();
    let (right, _) = right.as_chunks::<4>();
    left.iter()
        .zip(right.iter())
        .filter(|(left, right)| {
            let difference = (0..3)
                .map(|channel| (i32::from(left[channel]) - i32::from(right[channel])).abs())
                .sum::<i32>();
            difference > 24
        })
        .count()
}

fn non_black_pixels(rgba: &[u8]) -> usize {
    rgba.as_chunks::<4>()
        .0
        .iter()
        .filter(|pixel| (0..3).map(|channel| pixel[channel] as u32).sum::<u32>() > 30)
        .count()
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn skinned_palette_moves_geometry_and_stays_visible() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping skinning GPU probe: no Vulkan adapter available");
        return;
    };
    println!("skinning GPU probe backend: {backend}");

    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let mesh = skinned_cube();
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);

    let identity = vec![Mat4::IDENTITY, Mat4::IDENTITY];
    let posed = vec![
        Mat4::IDENTITY,
        Mat4::from_rotation_translation(Quat::from_rotation_z(0.65), Vec3::new(0.85, 0.15, 0.0)),
    ];

    let rest_frame = skinned_frame(&mesh, identity);
    let rest = render(&device, &queue, &mut renderer, &rest_frame, view_proj, eye);
    assert_eq!(
        (WIDTH * HEIGHT * 4) as usize,
        rest.len(),
        "readback must contain the whole frame"
    );
    let rest_non_black = non_black_pixels(&rest);

    let posed_frame = skinned_frame(&mesh, posed);
    let posed_image = render(&device, &queue, &mut renderer, &posed_frame, view_proj, eye);
    let posed_non_black = non_black_pixels(&posed_image);
    let changed = changed_pixels(&rest, &posed_image);
    println!(
        "skinning probe: rest non-black {rest_non_black}, posed non-black {posed_non_black}, \
         changed {changed}"
    );

    assert!(
        rest_non_black > 500,
        "identity-palette skinned cube must be visible, got {rest_non_black} non-black pixels"
    );
    assert!(
        posed_non_black > 500,
        "posed skinned cube must stay visible, got {posed_non_black} non-black pixels"
    );
    assert!(
        changed > 200,
        "moving a bone must change the rendered image, got {changed} changed pixels"
    );
}

const CUSTOM_FLAT_CUBE_WGSL: &str = r#"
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
    let joint = input.joint_indices.x;
    let local = palette[input.skin.x + joint] * vec4<f32>(input.position, 1.0);
    let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3);
    var out: VsOut;
    out.clip_position = frame.view_proj * (model * local);
    out.color = material_params[0];
    return out;
}
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> {
    return input.color;
}
"#;

fn render_custom_golden(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    renderer: &mut SkinningRenderer,
    frame: &SkinnedFrame,
    view_proj: Mat4,
    eye: Vec3,
) -> Vec<u8> {
    let color = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-custom-golden-color"),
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
        label: Some("oncraft-skinning-custom-golden-depth"),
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
        .expect("prepare custom skinned golden frame");
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-custom-golden-encoder"),
    });
    {
        let _clear = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-custom-golden-clear"),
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
        label: Some("oncraft-skinning-custom-golden-readback"),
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
    let data = slice.get_mapped_range().expect("mapped readback").to_vec();
    readback.unmap();
    data
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_shader_prepass_outputs_golden_parameter_color() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping custom shader GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom shader GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = CustomShaderSpec::new_with_abi(
        "skinned-flat-golden",
        CUSTOM_FLAT_CUBE_WGSL,
        [[0.25, 0.5, 0.75, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Back,
        ShaderMaterialAbi::Skinned,
    )
    .expect("valid custom skinned shader");
    let mesh = skinned_cube();
    let draw = SkinnedDraw::new(
        "custom-bar",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(DirectionalLight::default(), vec![mesh], vec![draw]);
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);
    let image = render_custom_golden(&device, &queue, &mut renderer, &frame, view_proj, eye);
    let non_black = non_black_pixels(&image);
    assert!(
        non_black > 500,
        "custom skinned cube must render through prepass+equal pass, got {non_black} pixels"
    );
    // param[0] = (0.25, 0.5, 0.75) linear encoded to sRGB is ~(137, 188, 225).
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = &image[center..center + 4];
    println!(
        "custom shader golden center: rgba {:?}, non-black {non_black}",
        pixel
    );
    for (channel, expected) in [137i32, 188, 225].into_iter().enumerate() {
        let delta = (i32::from(pixel[channel]) - expected).abs();
        assert!(
            delta <= 4,
            "custom shader color channel {channel} = {}, expected ~{expected}",
            pixel[channel]
        );
    }
    assert!(pixel[3] >= 250, "custom shader alpha = {}", pixel[3]);
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_additive_blend_accumulates_draws() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping custom additive GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom additive GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = Arc::new(
        CustomShaderSpec::new_with_abi(
            "skinned-additive-golden",
            CUSTOM_FLAT_CUBE_WGSL,
            [[0.25, 0.5, 0.75, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Additive,
            CustomShaderCull::Back,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid additive skinned shader"),
    );
    let make_draw = |name: &str| {
        SkinnedDraw::new(
            name,
            SkinnedMeshHandle::new(0),
            Mat4::from_scale(Vec3::splat(1.15)),
            Material::default(),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )
        .with_pbr(Some(SkinnedPbrMaterial {
            custom_shader: Some(spec.clone()),
            ..SkinnedPbrMaterial::default()
        }))
    };
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);

    let single = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![make_draw("additive-single")],
    );
    let single_image =
        render_custom_golden(&device, &queue, &mut renderer, &single, view_proj, eye);
    let double = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![make_draw("additive-a"), make_draw("additive-b")],
    );
    let double_image =
        render_custom_golden(&device, &queue, &mut renderer, &double, view_proj, eye);

    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let single_pixel = &single_image[center..center + 4];
    let double_pixel = &double_image[center..center + 4];
    println!(
        "custom additive golden center: single {:?}, double {:?}, non-black {}",
        single_pixel,
        double_pixel,
        non_black_pixels(&double_image)
    );
    assert!(
        non_black_pixels(&double_image) > 500,
        "additive skinned cube must render, got {} pixels",
        non_black_pixels(&double_image)
    );
    // param[0] * alpha = (0.125, 0.25, 0.375) linear encoded to sRGB is
    // ~(99, 137, 165); two additive draws sum to (0.25, 0.5, 0.75) ->
    // ~(137, 188, 225). Alpha blending would produce a different result.
    for (channel, expected) in [99i32, 137, 165].into_iter().enumerate() {
        let delta = (i32::from(single_pixel[channel]) - expected).abs();
        assert!(
            delta <= 4,
            "single additive channel {channel} = {}, expected ~{expected}",
            single_pixel[channel]
        );
    }
    for (channel, expected) in [137i32, 188, 225].into_iter().enumerate() {
        let delta = (i32::from(double_pixel[channel]) - expected).abs();
        assert!(
            delta <= 4,
            "double additive channel {channel} = {}, expected ~{expected}",
            double_pixel[channel]
        );
    }
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_alpha_blend_sorts_back_to_front() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping custom alpha ordering GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom alpha ordering GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let make_draw = |name: &str, color: [f32; 4], z: f32| {
        let spec = Arc::new(
            CustomShaderSpec::new_with_abi(
                name,
                CUSTOM_FLAT_CUBE_WGSL,
                [color, [0.0; 4], [0.0; 4], [0.0; 4]],
                CustomShaderBlend::Alpha,
                CustomShaderCull::Back,
                ShaderMaterialAbi::Skinned,
            )
            .expect("valid alpha skinned shader"),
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
    // Submit front first to prove sorting, not submission order, decides compositing.
    let front = make_draw("front-green", [0.0, 1.0, 0.0, 0.5], 0.0);
    let back = make_draw("back-red", [1.0, 0.0, 0.0, 0.5], -1.5);
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![front, back],
    );
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);
    let image = render_custom_golden(&device, &queue, &mut renderer, &frame, view_proj, eye);
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = &image[center..center + 4];
    println!("custom alpha ordering center: rgba {:?}", pixel);
    // Back-to-front: red (0.5,0,0) over black, then green (0,0.5,0) over result
    // => (0.25,0.5,0) -> sRGB ~(137,188,0). Wrong order would give ~(137,137,0).
    for (channel, expected) in [137i32, 188, 0].into_iter().enumerate() {
        let delta = (i32::from(pixel[channel]) - expected).abs();
        assert!(
            delta <= 4,
            "alpha ordering channel {channel} = {}, expected ~{expected} (pixel {:?})",
            pixel[channel],
            pixel
        );
    }
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_alpha_blend_outputs_golden_parameter_color() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping custom alpha GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom alpha GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = Arc::new(
        CustomShaderSpec::new_with_abi(
            "skinned-alpha-golden",
            CUSTOM_FLAT_CUBE_WGSL,
            [[0.25, 0.5, 0.75, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
            CustomShaderBlend::Alpha,
            CustomShaderCull::Back,
            ShaderMaterialAbi::Skinned,
        )
        .expect("valid alpha skinned shader"),
    );
    let draw = SkinnedDraw::new(
        "custom-alpha",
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
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);
    let image = render_custom_golden(&device, &queue, &mut renderer, &frame, view_proj, eye);
    let non_black = non_black_pixels(&image);
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = &image[center..center + 4];
    println!(
        "custom alpha golden center: rgba {:?}, non-black {non_black}",
        pixel
    );
    assert!(
        non_black > 500,
        "alpha skinned cube must render, got {non_black} pixels"
    );
    // Over black: src * src.a + dst * (1-src.a) = (0.125,0.25,0.375) -> sRGB ~(99,137,165).
    for (channel, expected) in [99i32, 137, 165].into_iter().enumerate() {
        let delta = (i32::from(pixel[channel]) - expected).abs();
        assert!(
            delta <= 4,
            "alpha blend channel {channel} = {}, expected ~{expected}",
            pixel[channel]
        );
    }
}

fn decode_f16(bits: u16) -> f32 {
    let sign = if bits & 0x8000 != 0 { -1.0 } else { 1.0 };
    let exponent = (bits >> 10) & 0x1f;
    let mantissa = bits & 0x3ff;
    match exponent {
        0 => sign * f32::from(mantissa) * 2.0_f32.powi(-24),
        31 if mantissa == 0 => sign * f32::INFINITY,
        31 => f32::NAN,
        _ => sign * (1.0 + f32::from(mantissa) / 1024.0) * 2.0_f32.powi(i32::from(exponent) - 15),
    }
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_shader_standard_velocity_writes_motion_vectors() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping custom velocity GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom velocity GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = CustomShaderSpec::new_with_abi(
        "skinned-flat-velocity",
        CUSTOM_FLAT_CUBE_WGSL,
        [[0.25, 0.5, 0.75, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Back,
        ShaderMaterialAbi::Skinned,
    )
    .expect("valid custom skinned shader")
    .with_velocity(CustomShaderVelocity::StandardSkinned);
    let mesh = skinned_cube();
    let frame_at = |translation: Vec3| {
        let draw = SkinnedDraw::new(
            "custom-velocity-bar",
            SkinnedMeshHandle::new(0),
            Mat4::from_translation(translation) * Mat4::from_scale(Vec3::splat(1.15)),
            Material::default(),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )
        .with_pbr(Some(SkinnedPbrMaterial {
            custom_shader: Some(Arc::new(spec.clone())),
            ..SkinnedPbrMaterial::default()
        }));
        SkinnedFrame::with_content(DirectionalLight::default(), vec![mesh.clone()], vec![draw])
    };
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);
    let options = SkinningFrameOptions {
        depth_prepass: true,
        motion_vectors: true,
    };
    // First frame: the cube sits to the right of the origin. Second frame:
    // it moved to the origin, so previous UVs are right of current UVs.
    let previous_frame = frame_at(Vec3::new(0.35, 0.0, 0.0));
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            view_proj,
            view_proj,
            eye,
            &previous_frame,
            None,
            options,
        )
        .expect("prepare previous custom skinned frame");
    let frame = frame_at(Vec3::ZERO);
    renderer
        .prepare_with_shadow_and_options(
            &device, &queue, view_proj, view_proj, eye, &frame, None, options,
        )
        .expect("prepare current custom skinned frame");
    assert!(renderer.velocity_prepared());
    assert_eq!(1, renderer.velocity_draw_count());
    assert_eq!(1, renderer.motion_history_len());

    let color = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-velocity-golden-color"),
        size: wgpu::Extent3d {
            width: WIDTH,
            height: HEIGHT,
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
        label: Some("oncraft-skinning-velocity-golden-depth"),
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
    let velocity = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-velocity-golden-velocity"),
        size: wgpu::Extent3d {
            width: WIDTH,
            height: HEIGHT,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba16Float,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
        view_formats: &[],
    });
    let color_view = color.create_view(&wgpu::TextureViewDescriptor::default());
    let depth_view = depth.create_view(&wgpu::TextureViewDescriptor::default());
    let velocity_view = velocity.create_view(&wgpu::TextureViewDescriptor::default());
    let readback = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-skinning-velocity-golden-readback"),
        size: u64::from(WIDTH * HEIGHT * 8),
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-velocity-golden-encoder"),
    });
    {
        let _clear = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-velocity-golden-clear"),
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
            label: Some("oncraft-skinning-velocity-golden-pass"),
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
    encoder.copy_texture_to_buffer(
        wgpu::TexelCopyTextureInfo {
            texture: &velocity,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        wgpu::TexelCopyBufferInfo {
            buffer: &readback,
            layout: wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(WIDTH * 8),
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
    let bytes = slice.get_mapped_range().expect("mapped readback").to_vec();
    readback.unmap();

    let mut moving_pixels = 0usize;
    for chunk in bytes.chunks_exact(8) {
        let vx = decode_f16(u16::from_le_bytes([chunk[0], chunk[1]]));
        let vy = decode_f16(u16::from_le_bytes([chunk[2], chunk[3]]));
        let vz = decode_f16(u16::from_le_bytes([chunk[4], chunk[5]]));
        if vz > 0.5 && (vx.abs() > 0.005 || vy.abs() > 0.005) {
            moving_pixels += 1;
        }
    }
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 8) as usize;
    let vx = decode_f16(u16::from_le_bytes([bytes[center], bytes[center + 1]]));
    let vy = decode_f16(u16::from_le_bytes([bytes[center + 2], bytes[center + 3]]));
    let vz = decode_f16(u16::from_le_bytes([bytes[center + 4], bytes[center + 5]]));
    println!(
        "custom skinned velocity center: ({vx:.4}, {vy:.4}, {vz:.4}), moving pixels {moving_pixels}"
    );
    assert!(
        moving_pixels > 500,
        "opt-in custom skinned velocity must write motion vectors, got {moving_pixels} pixels"
    );
    assert!(
        vz > 0.5,
        "center pixel must be covered by the velocity pass, got vz={vz}"
    );
    assert!(
        vx > 0.02,
        "previous model was right of the current model, expected positive x velocity, got {vx}"
    );
    assert!(
        vy.abs() < 0.05,
        "horizontal move must not create vertical velocity, got {vy}"
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_additive_blend_skips_velocity_vectors() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping custom additive velocity GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom additive velocity GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = CustomShaderSpec::new_with_abi(
        "skinned-additive-velocity",
        CUSTOM_FLAT_CUBE_WGSL,
        [[0.25, 0.5, 0.75, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Additive,
        CustomShaderCull::Back,
        ShaderMaterialAbi::Skinned,
    )
    .expect("valid additive custom skinned shader");
    let mesh = skinned_cube();
    let frame_at = |translation: Vec3| {
        let draw = SkinnedDraw::new(
            "custom-additive-velocity-bar",
            SkinnedMeshHandle::new(0),
            Mat4::from_translation(translation) * Mat4::from_scale(Vec3::splat(1.15)),
            Material::default(),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )
        .with_pbr(Some(SkinnedPbrMaterial {
            custom_shader: Some(Arc::new(spec.clone())),
            ..SkinnedPbrMaterial::default()
        }));
        SkinnedFrame::with_content(DirectionalLight::default(), vec![mesh.clone()], vec![draw])
    };
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);
    let options = SkinningFrameOptions {
        depth_prepass: true,
        motion_vectors: true,
    };
    let previous_frame = frame_at(Vec3::new(0.35, 0.0, 0.0));
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            view_proj,
            view_proj,
            eye,
            &previous_frame,
            None,
            options,
        )
        .expect("prepare previous additive frame");
    let current_frame = frame_at(Vec3::ZERO);
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            view_proj,
            view_proj,
            eye,
            &current_frame,
            None,
            options,
        )
        .expect("prepare current additive frame");
    assert!(
        !renderer.velocity_prepared(),
        "additive custom skinned draw must not prepare velocity instances"
    );

    let velocity = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-additive-velocity-texture"),
        size: wgpu::Extent3d {
            width: WIDTH,
            height: HEIGHT,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba16Float,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
        view_formats: &[],
    });
    let depth = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-additive-velocity-depth"),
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
    let velocity_view = velocity.create_view(&wgpu::TextureViewDescriptor::default());
    let depth_view = depth.create_view(&wgpu::TextureViewDescriptor::default());
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-additive-velocity-encoder"),
    });
    renderer.encode_depth_prepass(&mut encoder, &depth_view);
    {
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-additive-velocity-pass"),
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
                depth_ops: Some(wgpu::Operations {
                    load: wgpu::LoadOp::Load,
                    store: wgpu::StoreOp::Store,
                }),
                stencil_ops: None,
            }),
            ..Default::default()
        });
        renderer.encode_velocity_into(&mut pass);
    }
    let readback = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-skinning-additive-velocity-readback"),
        size: u64::from(WIDTH * HEIGHT * 8),
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    encoder.copy_texture_to_buffer(
        wgpu::TexelCopyTextureInfo {
            texture: &velocity,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        wgpu::TexelCopyBufferInfo {
            buffer: &readback,
            layout: wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(WIDTH * 8),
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
    let bytes = slice.get_mapped_range().expect("mapped readback").to_vec();
    readback.unmap();
    let moving_pixels = bytes
        .chunks_exact(8)
        .filter(|chunk| {
            let vx = decode_f16(u16::from_le_bytes([chunk[0], chunk[1]]));
            let vy = decode_f16(u16::from_le_bytes([chunk[2], chunk[3]]));
            let vz = decode_f16(u16::from_le_bytes([chunk[4], chunk[5]]));
            vz > 0.5 && (vx.abs() > 0.005 || vy.abs() > 0.005)
        })
        .count();
    println!("custom additive velocity moving pixels: {moving_pixels}");
    assert_eq!(
        moving_pixels, 0,
        "additive custom skinned draw must not emit velocity"
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_alpha_blend_skips_velocity_vectors() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping custom alpha velocity GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom alpha velocity GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let spec = CustomShaderSpec::new_with_abi(
        "skinned-alpha-velocity",
        CUSTOM_FLAT_CUBE_WGSL,
        [[0.25, 0.5, 0.75, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Alpha,
        CustomShaderCull::Back,
        ShaderMaterialAbi::Skinned,
    )
    .expect("valid alpha custom skinned shader");
    let mesh = skinned_cube();
    let frame_at = |translation: Vec3| {
        let draw = SkinnedDraw::new(
            "custom-alpha-velocity-bar",
            SkinnedMeshHandle::new(0),
            Mat4::from_translation(translation) * Mat4::from_scale(Vec3::splat(1.15)),
            Material::default(),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )
        .with_pbr(Some(SkinnedPbrMaterial {
            custom_shader: Some(Arc::new(spec.clone())),
            ..SkinnedPbrMaterial::default()
        }));
        SkinnedFrame::with_content(DirectionalLight::default(), vec![mesh.clone()], vec![draw])
    };
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);
    let options = SkinningFrameOptions {
        depth_prepass: true,
        motion_vectors: true,
    };
    let previous_frame = frame_at(Vec3::new(0.35, 0.0, 0.0));
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            view_proj,
            view_proj,
            eye,
            &previous_frame,
            None,
            options,
        )
        .expect("prepare previous alpha frame");
    let current_frame = frame_at(Vec3::ZERO);
    renderer
        .prepare_with_shadow_and_options(
            &device,
            &queue,
            view_proj,
            view_proj,
            eye,
            &current_frame,
            None,
            options,
        )
        .expect("prepare current alpha frame");
    assert!(
        !renderer.velocity_prepared(),
        "alpha custom skinned draw must not prepare velocity instances"
    );

    let velocity = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-alpha-velocity-texture"),
        size: wgpu::Extent3d {
            width: WIDTH,
            height: HEIGHT,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba16Float,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
        view_formats: &[],
    });
    let depth = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-skinning-alpha-velocity-depth"),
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
    let velocity_view = velocity.create_view(&wgpu::TextureViewDescriptor::default());
    let depth_view = depth.create_view(&wgpu::TextureViewDescriptor::default());
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-skinning-alpha-velocity-encoder"),
    });
    renderer.encode_depth_prepass(&mut encoder, &depth_view);
    {
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-alpha-velocity-pass"),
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
                depth_ops: Some(wgpu::Operations {
                    load: wgpu::LoadOp::Load,
                    store: wgpu::StoreOp::Store,
                }),
                stencil_ops: None,
            }),
            ..Default::default()
        });
        renderer.encode_velocity_into(&mut pass);
    }
    let readback = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-skinning-alpha-velocity-readback"),
        size: u64::from(WIDTH * HEIGHT * 8),
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    encoder.copy_texture_to_buffer(
        wgpu::TexelCopyTextureInfo {
            texture: &velocity,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        wgpu::TexelCopyBufferInfo {
            buffer: &readback,
            layout: wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(WIDTH * 8),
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
    let bytes = slice.get_mapped_range().expect("mapped readback").to_vec();
    readback.unmap();
    let moving_pixels = bytes
        .chunks_exact(8)
        .filter(|chunk| {
            let vx = decode_f16(u16::from_le_bytes([chunk[0], chunk[1]]));
            let vy = decode_f16(u16::from_le_bytes([chunk[2], chunk[3]]));
            let vz = decode_f16(u16::from_le_bytes([chunk[4], chunk[5]]));
            vz > 0.5 && (vx.abs() > 0.005 || vy.abs() > 0.005)
        })
        .count();
    println!("custom alpha velocity moving pixels: {moving_pixels}");
    assert_eq!(
        moving_pixels, 0,
        "alpha custom skinned draw must not emit velocity"
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_skinned_shader_depth_entry_discards_prepass_fragments() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping custom depth-entry GPU probe: no Vulkan adapter available");
        return;
    };
    println!("custom depth-entry GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let wgsl = format!("{CUSTOM_FLAT_CUBE_WGSL}\n@fragment fn fs_depth() {{ discard; }}\n");
    let spec = CustomShaderSpec::new_with_abi(
        "skinned-flat-depth-discard",
        wgsl,
        [[0.25, 0.5, 0.75, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
        CustomShaderBlend::Opaque,
        CustomShaderCull::Back,
        ShaderMaterialAbi::Skinned,
    )
    .expect("valid custom skinned depth-entry shader");
    assert!(spec.reflection.has_depth_entry);
    let mesh = skinned_cube();
    let draw = SkinnedDraw::new(
        "custom-depth-discard",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale(Vec3::splat(1.15)),
        Material::default(),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        custom_shader: Some(Arc::new(spec)),
        ..SkinnedPbrMaterial::default()
    }));
    let frame = SkinnedFrame::with_content(DirectionalLight::default(), vec![mesh], vec![draw]);
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);
    let image = render_custom_golden(&device, &queue, &mut renderer, &frame, view_proj, eye);
    let non_black = non_black_pixels(&image);
    println!("custom depth-entry discard non-black pixels: {non_black}");
    assert_eq!(
        non_black, 0,
        "fs_depth discard must leave prepass depth empty so Equal color pass writes nothing"
    );
}

#[test]
#[ignore = "requires a real Vulkan adapter"]
fn custom_and_standard_alpha_blend_sort_together() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping mixed alpha ordering GPU probe: no Vulkan adapter available");
        return;
    };
    println!("mixed alpha ordering GPU probe backend: {backend}");
    let mut renderer = SkinningRenderer::new(
        &device,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        wgpu::TextureFormat::Rgba16Float,
    );
    let custom_front = {
        let spec = Arc::new(
            CustomShaderSpec::new_with_abi(
                "front-green-custom",
                CUSTOM_FLAT_CUBE_WGSL,
                [[0.0, 1.0, 0.0, 0.5], [0.0; 4], [0.0; 4], [0.0; 4]],
                CustomShaderBlend::Alpha,
                CustomShaderCull::Back,
                ShaderMaterialAbi::Skinned,
            )
            .expect("valid alpha custom shader"),
        );
        SkinnedDraw::new(
            "front-green-custom",
            SkinnedMeshHandle::new(0),
            Mat4::from_scale_rotation_translation(
                Vec3::splat(1.15),
                Quat::IDENTITY,
                Vec3::new(0.0, 0.0, 0.0),
            ),
            Material::default(),
            vec![Mat4::IDENTITY, Mat4::IDENTITY],
        )
        .with_pbr(Some(SkinnedPbrMaterial {
            custom_shader: Some(spec),
            ..SkinnedPbrMaterial::default()
        }))
    };
    let standard_back = SkinnedDraw::new(
        "back-red-standard",
        SkinnedMeshHandle::new(0),
        Mat4::from_scale_rotation_translation(
            Vec3::splat(1.15),
            Quat::IDENTITY,
            Vec3::new(0.0, 0.0, -1.5),
        ),
        Material::new([1.0, 0.0, 0.0, 0.5], 0.0, 1.0, [1.0, 0.0, 0.0]),
        vec![Mat4::IDENTITY, Mat4::IDENTITY],
    )
    .with_pbr(Some(SkinnedPbrMaterial {
        alpha_mode: oncraft_wgpu_renderer::model_scene::ModelAlphaMode::Blend,
        ..SkinnedPbrMaterial::default()
    }));

    // Submit front custom first to prove sorting, not submission order, decides compositing.
    let frame = SkinnedFrame::with_content(
        DirectionalLight::default(),
        vec![skinned_cube()],
        vec![custom_front, standard_back],
    );
    let eye = Vec3::new(2.6, 1.9, 3.6);
    let view_proj = directx::perspective(
        45.0f32.to_radians(),
        WIDTH as f32 / HEIGHT as f32,
        0.1,
        100.0,
    ) * look_at_mat4(eye, Vec3::ZERO, Vec3::Y);
    let image = render_custom_golden(&device, &queue, &mut renderer, &frame, view_proj, eye);
    let center = ((HEIGHT / 2 * WIDTH + WIDTH / 2) * 4) as usize;
    let pixel = &image[center..center + 4];
    println!("mixed alpha ordering center: rgba {:?}", pixel);
    // Correct back-to-front order makes the front green layer dominate.
    // Wrong order (front submitted first, not sorted) would make red dominate.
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
