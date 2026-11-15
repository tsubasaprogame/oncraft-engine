//! GPU-проверка облачного прохода на реальном Vulkan-адаптере.
//!
//! `#[ignore]`: тест создаёт устройство, поэтому запускается вручную на
//! хосте, где Vulkan разрешён (DX12 — только в песочнице). Он рендерит
//! облака в offscreen-текстуру и сохраняет PPM — это единственный способ
//! увидеть результат без окна и PrintWindow.
//!
//! Запуск:
//! `cargo test -p oncraft-wgpu-renderer --test cloud_gpu_probe -- --ignored --nocapture`

use std::path::PathBuf;

use glam::Vec3;
use oncraft_wgpu_renderer::cloud::{
    cloud_uniform, CloudRenderer, SUN_DIRECTION,
};

const WIDTH: u32 = 1280;
const HEIGHT: u32 = 720;

fn device() -> (wgpu::Device, wgpu::Queue) {
    let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
    descriptor.backends = wgpu::Backends::VULKAN;
    let instance = wgpu::Instance::new(descriptor);
    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::HighPerformance,
        force_fallback_adapter: false,
        compatible_surface: None,
        apply_limit_buckets: false,
    }))
    .expect("Vulkan adapter");
    pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("cloud-probe"),
        required_features: wgpu::Features::empty(),
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .expect("Vulkan device")
}

#[test]
#[ignore]
fn probe_cloud_frame_offscreen() {
    let (device, queue) = device();

    let target = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("cloud-probe-target"),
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
    let view = target.create_view(&wgpu::TextureViewDescriptor::default());

    let clouds = CloudRenderer::new(
        &device,
        &queue,
        wgpu::TextureFormat::Rgba8UnormSrgb,
        [WIDTH, HEIGHT],
    );
    // Камера из живого кадра: фокус на корабле у Земли, yaw 0.6, distance 70.
    let camera = oncraft_client_core::CameraView {
        focus_x: 740.0,
        focus_y: 500.0,
        zoom: oncraft_client_core::BASE_CAMERA_DISTANCE / 70.0,
        yaw: 0.6,
        view_width: WIDTH as f32,
        view_height: HEIGHT as f32,
    };
    let eye = camera.eye();
    let view_projection = camera.view_projection();
    let center = oncraft_client_core::camera::world_from_map(740.0, 500.0);
    clouds.update(
        &queue,
        &cloud_uniform(
            view_projection,
            center,
            5.0,
            eye,
            Vec3::from(SUN_DIRECTION),
            5.0,
        ),
    );

    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("cloud-probe"),
    });
    {
        // Фон: «океан» под облаками, чтобы видеть композит.
        let _pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("cloud-probe-background"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(wgpu::Color {
                        r: 0.02,
                        g: 0.05,
                        b: 0.15,
                        a: 1.0,
                    }),
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: None,
            ..Default::default()
        });
    }
    clouds.encode(&mut encoder, &view);

    let readback = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("cloud-probe-readback"),
        size: (WIDTH * HEIGHT * 4) as u64,
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    encoder.copy_texture_to_buffer(
        wgpu::TexelCopyTextureInfo {
            texture: &target,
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
    let data = slice.get_mapped_range().expect("mapped range");
    let mut ppm = Vec::with_capacity((WIDTH * HEIGHT * 3 + 64) as usize);
    ppm.extend_from_slice(format!("P6\n{WIDTH} {HEIGHT}\n255\n").as_bytes());
    for pixel in data.chunks_exact(4) {
        ppm.extend_from_slice(&pixel[..3]);
    }
    drop(data);
    readback.unmap();

    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../target/parity/cloud-probe.ppm");
    std::fs::create_dir_all(path.parent().unwrap()).ok();
    std::fs::write(&path, &ppm).expect("write probe image");

    // Сколько пикселей заметно отличается от фона: облака должны покрыть диск.
    // Clear color (0.02, 0.05, 0.15) в линейном пространстве после sRGB-кодирования.
    let background = [39u8, 63u8, 108u8];
    let covered = ppm[ppm.len() - (WIDTH * HEIGHT * 3) as usize..]
        .chunks_exact(3)
        .filter(|pixel| {
            (pixel[0] as i32 - background[0] as i32).abs() > 8
                || (pixel[1] as i32 - background[1] as i32).abs() > 8
                || (pixel[2] as i32 - background[2] as i32).abs() > 8
        })
        .count();
    println!("probe: covered={covered} of {}", WIDTH * HEIGHT);
    // Камера моста даёт маленький диск планеты; проверяем, что облака есть
    // и заметно отличаются от фона, а не площадь покрытия.
    assert!(covered > 1_000, "cloud layer must cover part of the frame");
}
