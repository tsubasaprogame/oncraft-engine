//! Integration test: KTX2 texture payloads become wgpu textures through the
//! residency layer and through the standalone upload entry point.
//!
//! NOOP devices are deterministic and available everywhere, so the core
//! coverage does not depend on a GPU:
//! - RGBA8 KTX2 with multiple mips and odd sizes uploads with the right
//!   format/mip count/layer count;
//! - BC payloads fail with a documented error when the device lacks
//!   `TEXTURE_COMPRESSION_BC`;
//! - the same BC payloads upload when the feature is available;
//! - BC mips smaller than a 4x4 block are rejected before any wgpu call.
//!
//! A real-adapter probe uploads RGBA8 (always) and BC7 (when the adapter
//! supports it) and creates a bind group from the resulting view. It skips
//! gracefully when no real adapter exists.

#[path = "support/ktx2_builder.rs"]
mod ktx2_builder;

use oncraft_asset::{sha256, AssetId, AssetStore};
use oncraft_render_assets::{GpuAssetCache, GpuResidencyError, GpuTexture};
use wgpu::{Features, TextureFormat, TextureSampleType, TextureViewDimension};

#[test]
fn noop_uploads_rgba8_ktx2_with_mips_and_odd_sizes() {
    let Some((device, queue)) = noop_device(Features::empty()) else {
        eprintln!("skipping KTX2 upload test: NOOP backend is unavailable");
        return;
    };
    let cache = GpuAssetCache::new(&device, &queue, 1024 * 1024);

    let bytes = ktx2_builder::build(&ktx2_builder::Params {
        width: 5,
        height: 3,
        level_count: 3,
        ..ktx2_builder::Params::default()
    });
    let texture = cache
        .upload_texture_payload(&bytes)
        .expect("upload RGBA8 KTX2");
    assert_eq!(5, texture.width);
    assert_eq!(3, texture.height);
    assert_eq!(TextureFormat::Rgba8Unorm, texture.format);
    assert_eq!(3, texture.mip_levels);
    assert_eq!(1, texture.layers);
    assert_eq!(1, texture.faces);
    assert!(!texture.is_compressed());
    validate_bind_group(&device, &texture, TextureViewDimension::D2);
}

#[test]
fn noop_uploads_srgb_and_array_ktx2() {
    let Some((device, queue)) = noop_device(Features::empty()) else {
        eprintln!("skipping KTX2 upload test: NOOP backend is unavailable");
        return;
    };
    let cache = GpuAssetCache::new(&device, &queue, 1024 * 1024);

    let srgb = ktx2_builder::build(&ktx2_builder::Params {
        vk_format: ktx2_builder::VK_FORMAT_R8G8B8A8_SRGB,
        width: 4,
        height: 4,
        level_count: 1,
        ..ktx2_builder::Params::default()
    });
    let texture = cache.upload_texture_payload(&srgb).expect("sRGB upload");
    assert_eq!(TextureFormat::Rgba8UnormSrgb, texture.format);

    let array = ktx2_builder::build(&ktx2_builder::Params {
        width: 4,
        height: 4,
        layers: 4,
        level_count: 1,
        ..ktx2_builder::Params::default()
    });
    let texture = cache.upload_texture_payload(&array).expect("array upload");
    assert_eq!(4, texture.layers);
    assert_eq!(1, texture.faces);
    assert_eq!(4, texture.image_layers());
    validate_bind_group(&device, &texture, TextureViewDimension::D2Array);
}

#[test]
fn noop_uploads_cubemap_ktx2() {
    let Some((device, queue)) = noop_device(Features::empty()) else {
        eprintln!("skipping KTX2 upload test: NOOP backend is unavailable");
        return;
    };
    let cache = GpuAssetCache::new(&device, &queue, 1024 * 1024);

    let bytes = ktx2_builder::build(&ktx2_builder::Params {
        width: 4,
        height: 4,
        faces: 6,
        level_count: 1,
        ..ktx2_builder::Params::default()
    });
    let texture = cache
        .upload_texture_payload(&bytes)
        .expect("cubemap upload");
    assert_eq!(1, texture.layers);
    assert_eq!(6, texture.faces);
    assert_eq!(6, texture.image_layers());
    validate_bind_group(&device, &texture, TextureViewDimension::Cube);
}

#[test]
fn noop_rejects_bc_without_the_compression_feature() {
    let Some((device, queue)) = noop_device(Features::empty()) else {
        eprintln!("skipping KTX2 upload test: NOOP backend is unavailable");
        return;
    };
    let cache = GpuAssetCache::new(&device, &queue, 1024 * 1024);
    assert!(!cache.supports_compressed_textures());

    let bc7 = ktx2_builder::build(&ktx2_builder::Params {
        vk_format: ktx2_builder::VK_FORMAT_BC7_SRGB_BLOCK,
        width: 8,
        height: 8,
        level_count: 1,
        ..ktx2_builder::Params::default()
    });
    let error = cache
        .upload_texture_payload(&bc7)
        .expect_err("BC7 must not silently fall back");
    assert!(matches!(
        error,
        GpuResidencyError::TextureCompressionUnavailable {
            format: TextureFormat::Bc7RgbaUnormSrgb
        }
    ));

    let bc5 = ktx2_builder::build(&ktx2_builder::Params {
        vk_format: ktx2_builder::VK_FORMAT_BC5_UNORM_BLOCK,
        width: 8,
        height: 4,
        level_count: 1,
        ..ktx2_builder::Params::default()
    });
    assert!(matches!(
        cache.upload_texture_payload(&bc5),
        Err(GpuResidencyError::TextureCompressionUnavailable {
            format: TextureFormat::Bc5RgUnorm
        })
    ));
}

#[test]
fn noop_uploads_bc_ktx2_when_the_feature_is_enabled() {
    let Some((device, queue)) = noop_device(Features::TEXTURE_COMPRESSION_BC) else {
        eprintln!("skipping BC upload test: NOOP backend is unavailable");
        return;
    };
    let cache = GpuAssetCache::new(&device, &queue, 1024 * 1024);
    assert!(cache.supports_compressed_textures());

    let bc7 = ktx2_builder::build(&ktx2_builder::Params {
        vk_format: ktx2_builder::VK_FORMAT_BC7_UNORM_BLOCK,
        width: 8,
        height: 8,
        level_count: 2,
        ..ktx2_builder::Params::default()
    });
    let texture = cache.upload_texture_payload(&bc7).expect("BC7 upload");
    assert_eq!(TextureFormat::Bc7RgbaUnorm, texture.format);
    assert_eq!(2, texture.mip_levels);
    assert!(texture.is_compressed());
    validate_bind_group(&device, &texture, TextureViewDimension::D2);

    let bc5 = ktx2_builder::build(&ktx2_builder::Params {
        vk_format: ktx2_builder::VK_FORMAT_BC5_UNORM_BLOCK,
        width: 8,
        height: 4,
        level_count: 1,
        ..ktx2_builder::Params::default()
    });
    let texture = cache.upload_texture_payload(&bc5).expect("BC5 upload");
    assert_eq!(TextureFormat::Bc5RgUnorm, texture.format);

    let bc3 = ktx2_builder::build(&ktx2_builder::Params {
        vk_format: ktx2_builder::VK_FORMAT_BC3_SRGB_BLOCK,
        width: 8,
        height: 8,
        level_count: 1,
        ..ktx2_builder::Params::default()
    });
    let texture = cache.upload_texture_payload(&bc3).expect("BC3 upload");
    assert_eq!(TextureFormat::Bc3RgbaUnormSrgb, texture.format);
}

#[test]
fn noop_rejects_bc_mips_smaller_than_a_block() {
    let Some((device, queue)) = noop_device(Features::TEXTURE_COMPRESSION_BC) else {
        eprintln!("skipping BC upload test: NOOP backend is unavailable");
        return;
    };
    let cache = GpuAssetCache::new(&device, &queue, 1024 * 1024);

    // 8x8 -> 4x4 -> 2x2 is a legal KTX2 chain, but wgpu's linear texture
    // upload requires block-aligned copy dimensions; 2x2 is one partial block.
    let bc7 = ktx2_builder::build(&ktx2_builder::Params {
        vk_format: ktx2_builder::VK_FORMAT_BC7_UNORM_BLOCK,
        width: 8,
        height: 8,
        level_count: 3,
        ..ktx2_builder::Params::default()
    });
    assert!(matches!(
        cache.upload_texture_payload(&bc7),
        Err(GpuResidencyError::UnsupportedMipAlignment {
            level: 2,
            width: 2,
            height: 2,
            block: 4
        })
    ));
}

#[test]
fn ocpk_texture_payload_is_detected_as_ktx2_by_magic() {
    let Some((device, queue)) = noop_device(Features::empty()) else {
        eprintln!("skipping OCPK KTX2 test: NOOP backend is unavailable");
        return;
    };
    let payload = ktx2_builder::build(&ktx2_builder::Params {
        width: 8,
        height: 8,
        level_count: 2,
        ..ktx2_builder::Params::default()
    });
    let pack = single_texture_pack("textures/ktx2_checker", &payload);
    let mut store = AssetStore::from_bytes(pack).expect("open synthetic OCPK");
    let id = AssetId::new("textures/ktx2_checker").expect("id");
    let handle = store.load(&id).expect("load KTX2 texture");
    let mut cache = GpuAssetCache::new(&device, &queue, 1024 * 1024);

    let resident = cache.acquire(&store, &handle).expect("upload KTX2 asset");
    let texture = resident.resource().as_texture().expect("texture resource");
    assert_eq!(TextureFormat::Rgba8Unorm, texture.format);
    assert_eq!(2, texture.mip_levels);
    assert_eq!(8, texture.width);
    // 8x8 + 4x4 RGBA8.
    assert_eq!(320, resident.bytes());
    cache.release(resident).expect("release");
}

#[test]
fn real_adapter_uploads_ktx2_if_available() {
    let Some((device, queue, backend, bc)) = real_device() else {
        eprintln!("skipping real-adapter KTX2 probe: no real adapter available");
        return;
    };
    eprintln!("real-adapter KTX2 probe backend: {backend} (bc={bc})");
    let cache = GpuAssetCache::new(&device, &queue, 16 * 1024 * 1024);

    let rgba = ktx2_builder::build(&ktx2_builder::Params {
        width: 64,
        height: 33,
        level_count: 3,
        ..ktx2_builder::Params::default()
    });
    let texture = cache
        .upload_texture_payload(&rgba)
        .expect("real RGBA8 KTX2 upload");
    assert_eq!(TextureFormat::Rgba8Unorm, texture.format);
    assert_eq!(3, texture.mip_levels);
    validate_bind_group(&device, &texture, TextureViewDimension::D2);

    if !bc {
        eprintln!("real adapter has no TEXTURE_COMPRESSION_BC; BC7 probe skipped");
        return;
    }
    let bc7 = ktx2_builder::build(&ktx2_builder::Params {
        vk_format: ktx2_builder::VK_FORMAT_BC7_SRGB_BLOCK,
        width: 32,
        height: 32,
        level_count: 2,
        ..ktx2_builder::Params::default()
    });
    let texture = cache
        .upload_texture_payload(&bc7)
        .expect("real BC7 KTX2 upload");
    assert_eq!(TextureFormat::Bc7RgbaUnormSrgb, texture.format);
    assert_eq!(2, texture.mip_levels);
    validate_bind_group(&device, &texture, TextureViewDimension::D2);
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
}

fn validate_bind_group(
    device: &wgpu::Device,
    texture: &GpuTexture,
    dimension: TextureViewDimension,
) {
    let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("oncraft-render-assets/ktx2-test-layout"),
        entries: &[wgpu::BindGroupLayoutEntry {
            binding: 0,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty: wgpu::BindingType::Texture {
                sample_type: TextureSampleType::Float { filterable: false },
                view_dimension: dimension,
                multisampled: false,
            },
            count: None,
        }],
    });
    let _bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-render-assets/ktx2-test-bind-group"),
        layout: &layout,
        entries: &[wgpu::BindGroupEntry {
            binding: 0,
            resource: wgpu::BindingResource::TextureView(&texture.view),
        }],
    });
}

fn noop_device(features: Features) -> Option<(wgpu::Device, wgpu::Queue)> {
    let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
    descriptor.backends = wgpu::Backends::NOOP;
    descriptor.backend_options.noop = wgpu::NoopBackendOptions::enabled();
    descriptor.backend_options.noop.features = Some(features);
    let instance = wgpu::Instance::new(descriptor);
    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::LowPower,
        force_fallback_adapter: false,
        compatible_surface: None,
        apply_limit_buckets: false,
    }))
    .ok()?;
    pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("oncraft-render-assets-ktx2-test"),
        required_features: features,
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .ok()
}

fn real_device() -> Option<(wgpu::Device, wgpu::Queue, String, bool)> {
    let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
    descriptor.backends = wgpu::Backends::all() & !wgpu::Backends::NOOP;
    let instance = wgpu::Instance::new(descriptor);
    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::LowPower,
        force_fallback_adapter: false,
        compatible_surface: None,
        apply_limit_buckets: false,
    }))
    .ok()?;
    let backend = format!("{:?}", adapter.get_info().backend);
    let bc = adapter
        .features()
        .contains(Features::TEXTURE_COMPRESSION_BC);
    let required_features = if bc {
        Features::TEXTURE_COMPRESSION_BC
    } else {
        Features::empty()
    };
    let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("oncraft-render-assets-ktx2-real-test"),
        required_features,
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .ok()?;
    Some((device, queue, backend, bc))
}

/// Build a canonical one-texture OCPK v1 buffer.
fn single_texture_pack(id: &str, payload: &[u8]) -> Vec<u8> {
    const HEADER_SIZE: usize = 64;
    const ENTRY_PREFIX: usize = 64;
    assert!(id.len() < u16::MAX as usize);
    let index_size = ENTRY_PREFIX + id.len();
    let payload_offset = (HEADER_SIZE + index_size).div_ceil(64) * 64;
    let file_size = payload_offset + payload.len();
    let mut out = vec![0u8; file_size];
    out[..4].copy_from_slice(b"OCPK");
    out[4..6].copy_from_slice(&1u16.to_le_bytes());
    out[8..12].copy_from_slice(&1u32.to_le_bytes());
    out[12..16].copy_from_slice(&64u32.to_le_bytes());
    out[16..24].copy_from_slice(&64u64.to_le_bytes());
    out[24..32].copy_from_slice(&(index_size as u64).to_le_bytes());
    out[32..40].copy_from_slice(&(payload_offset as u64).to_le_bytes());
    out[40..48].copy_from_slice(&(file_size as u64).to_le_bytes());

    let entry = HEADER_SIZE;
    out[entry..entry + 8].copy_from_slice(&(payload_offset as u64).to_le_bytes());
    out[entry + 8..entry + 16].copy_from_slice(&(payload.len() as u64).to_le_bytes());
    out[entry + 16..entry + 48].copy_from_slice(&sha256::digest(payload));
    out[entry + 52..entry + 54].copy_from_slice(&(id.len() as u16).to_le_bytes());
    out[entry + 56] = 1; // AssetKind::Texture
    out[entry + 64..entry + 64 + id.len()].copy_from_slice(id.as_bytes());
    out[payload_offset..].copy_from_slice(payload);
    out
}
