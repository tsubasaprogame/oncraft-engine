//! Integration test: an OCPK texture and model payload become wgpu resources
//! through the deterministic residency layer, share on a second acquire, and
//! are retired on a `SwapReport`.
//!
//! The test prefers a real adapter and falls back to wgpu's CPU NOOP backend.
//! If neither exists it prints a skip message and succeeds.

use std::path::PathBuf;

use oncraft_asset::{AssetId, AssetStore, StoreError, SwapReport};
use oncraft_render_assets::{GpuAssetCache, GpuResidencyError, ResidencyKind};

#[test]
fn ocpk_texture_and_buffer_follow_residency_lifecycle() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping GPU residency test: no adapter (real or NOOP) available");
        return;
    };
    eprintln!("GPU residency test backend: {backend}");

    let fixture = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../oncraft-asset/tests/fixtures/asset-pack-v1.ocpk");
    let bytes = oncraft_asset::read_file(&fixture).expect("read OCPK fixture");
    let mut store = AssetStore::from_bytes(bytes).expect("open OCPK store");

    let checker_id = AssetId::new("textures/checker").expect("id");
    let checker = store.load(&checker_id).expect("load checker");
    let mut cache = GpuAssetCache::new(&device, &queue, 1024 * 1024);

    // First acquire uploads the PNG as an sRGB texture.
    let first = cache.acquire(&store, &checker).expect("upload checker");
    assert_eq!(checker, first.handle().clone());
    assert_eq!(checker.generation(), first.generation());
    assert_eq!(ResidencyKind::Texture, first.kind());
    let texture = first.resource().as_texture().expect("texture resource");
    assert_eq!((4, 4), (texture.width, texture.height));
    assert_eq!(oncraft_render_assets::COLOR_TEXTURE_FORMAT, texture.format);
    assert_eq!(64, first.bytes());

    let stats = cache.stats();
    assert_eq!(1, stats.uploads);
    assert_eq!(0, stats.cache_hits);
    assert_eq!(1, stats.entries);
    assert_eq!(1, stats.leases);

    // Second acquire of the same handle/generation is a cache hit.
    let second = cache.acquire(&store, &checker).expect("share checker");
    assert_eq!(first.handle(), second.handle());
    assert_eq!(2, cache.stats().leases);
    assert_eq!(1, cache.stats().cache_hits);
    assert_eq!(1, cache.stats().uploads);
    assert_eq!(1, cache.stats().entries);

    // Two buffer flavours exercise both usage paths: MODEL -> VERTEX and
    // RAW -> STORAGE. The raw payload is 27 bytes, so accounting shows the
    // COPY_BUFFER_ALIGNMENT padding.
    let probe_id = AssetId::new("models/probe").expect("id");
    let probe_handle = store.load(&probe_id).expect("load probe");
    let probe = cache.acquire(&store, &probe_handle).expect("upload probe");
    assert_eq!(ResidencyKind::Buffer, probe.kind());
    assert_eq!(124, probe.bytes(), "124 is already COPY_BUFFER_ALIGNMENT");
    let buffer = probe.resource().as_buffer().expect("buffer resource");
    assert_eq!(124, buffer.len);

    let notes_id = AssetId::new("data/notes").expect("id");
    let notes_handle = store.load(&notes_id).expect("load notes");
    let notes = cache.acquire(&store, &notes_handle).expect("upload notes");
    assert_eq!(ResidencyKind::Buffer, notes.kind());
    assert_eq!(28, notes.bytes(), "27 payload bytes pad to 28");
    let notes_buffer = notes.resource().as_buffer().expect("notes buffer");
    assert_eq!(28, notes_buffer.len);

    assert_eq!(3, cache.stats().uploads);
    assert_eq!(3, cache.stats().entries);
    assert_eq!(216, cache.stats().resident_bytes);

    // Releasing leases leaves all resources idle and accounted for.
    cache.release(first).expect("release first");
    cache.release(second).expect("release second");
    cache.release(probe).expect("release probe");
    cache.release(notes).expect("release notes");
    assert_eq!(0, cache.stats().leases);
    assert_eq!(3, cache.stats().entries);
    assert_eq!(216, cache.stats().resident_bytes);

    // A synthetic swap report changes only the checker; the buffers stay
    // resident and are not touched.
    let report = SwapReport {
        changed: vec![checker_id.clone()],
        unchanged: 2,
        invalidated_handles: 1,
        hashes_verified: true,
        ..SwapReport::default()
    };
    let retirement = cache.retire(&report);
    assert_eq!(vec![checker_id.clone()], retirement.retired);
    assert_eq!(1, retirement.dropped_resources);
    assert_eq!(64, retirement.dropped_bytes);
    assert_eq!(1, retirement.invalidated_handles);
    assert_eq!(2, cache.stats().entries);
    assert_eq!(152, cache.stats().resident_bytes);
    assert_eq!(1, cache.stats().retirements);
    assert!(!cache.residency().is_resident(&checker));
    assert!(cache.residency().is_resident(&probe_handle));
    assert!(cache.residency().is_resident(&notes_handle));

    // Move the store to the next epoch: the retired generation is gone, and a
    // fresh handle uploads a new texture.
    store.reload(&checker_id).expect("reload checker");
    let fresh = store.load(&checker_id).expect("load fresh checker");
    assert!(fresh.generation() > checker.generation());
    assert!(matches!(
        cache.acquire(&store, &checker),
        Err(GpuResidencyError::Store(StoreError::StaleHandle { .. }))
    ));

    let refreshed = cache.acquire(&store, &fresh).expect("re-upload checker");
    assert_eq!(4, cache.stats().uploads);
    assert_eq!(3, cache.stats().entries);
    cache.release(refreshed).expect("release refreshed");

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
        label: Some("oncraft-render-assets-test"),
        required_features: wgpu::Features::empty(),
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .ok()?;
    Some((device, queue, backend))
}
