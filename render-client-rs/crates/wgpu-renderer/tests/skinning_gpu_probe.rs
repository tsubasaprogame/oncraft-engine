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

use glam::camera::rh::{proj::directx, view::look_at_mat4};
use glam::{Mat4, Quat, Vec3};
use oncraft_wgpu_renderer::{
    cube_mesh, DirectionalLight, Material, SkinnedDraw, SkinnedFrame, SkinnedMesh,
    SkinnedMeshHandle, SkinnedVertex, SkinningRenderer,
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
