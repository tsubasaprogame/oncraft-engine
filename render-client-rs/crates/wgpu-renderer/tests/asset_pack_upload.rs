//! Smoke test: a TEXTURE payload from the Kotlin-produced OCPK pack decodes
//! as PNG and can be uploaded to wgpu without copying through an asset cache.
//!
//! The test prefers a real adapter and falls back to wgpu's CPU NOOP backend,
//! so it also runs on machines without a GPU. It never touches the main
//! renderer or frame graph.

use std::path::PathBuf;

use oncraft_asset::AssetPack;
use oncraft_wgpu_renderer::model_asset::load_png;

#[test]
fn texture_payload_uploads_to_wgpu() {
    let fixture = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../oncraft-asset/tests/fixtures/asset-pack-v1.ocpk");
    let bytes = oncraft_asset::read_file(&fixture).expect("read OCPK fixture");
    let pack = AssetPack::parse(&bytes).expect("parse OCPK fixture");
    let entry = pack.entry("textures/checker").expect("texture entry");
    assert_eq!(
        0,
        entry.payload_offset() % oncraft_asset::PAYLOAD_ALIGNMENT,
        "payload must be aligned for direct upload"
    );

    let payload = pack.payload("textures/checker").expect("texture payload");
    let image = load_png(payload).expect("RGBA8 PNG payload");
    assert_eq!((4, 4), (image.width, image.height));
    assert_eq!((image.width * image.height * 4) as usize, image.rgba.len());

    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping wgpu upload: no adapter (real or NOOP) available");
        return;
    };
    eprintln!("uploading OCPK texture through wgpu backend {backend}");

    let size = wgpu::Extent3d {
        width: image.width,
        height: image.height,
        depth_or_array_layers: 1,
    };
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-asset-pack-upload"),
        size,
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8UnormSrgb,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    // A 4-pixel-wide row is deliberately not 256-byte aligned: write_texture
    // stages rows itself, so a mapped/borrowed payload needs only the OCPK
    // 64-byte payload alignment.
    queue.write_texture(
        wgpu::TexelCopyTextureInfo {
            texture: &texture,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        &image.rgba,
        wgpu::TexelCopyBufferLayout {
            offset: 0,
            bytes_per_row: Some(4 * image.width),
            rows_per_image: Some(image.height),
        },
        size,
    );
    let _view = texture.create_view(&wgpu::TextureViewDescriptor::default());
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
}

fn open_device() -> Option<(wgpu::Device, wgpu::Queue, String)> {
    let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
    descriptor.backends = wgpu::Backends::all() | wgpu::Backends::NOOP;
    descriptor.backend_options.noop = wgpu::NoopBackendOptions::enabled();
    descriptor.backend_options.noop.features = Some(wgpu::Features::empty());
    let instance = wgpu::Instance::new(descriptor);

    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::LowPower,
        force_fallback_adapter: false,
        compatible_surface: None,
        apply_limit_buckets: false,
    }))
    .ok()?;
    let backend = format!("{:?}", adapter.get_info().backend);
    let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("oncraft-asset-pack-test"),
        required_features: wgpu::Features::empty(),
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .ok()?;
    Some((device, queue, backend))
}
