//! Integration test: a caller-driven `PackWatcher` poll retires only the GPU
//! resources affected by a pack swap, keeps unchanged resources, rejects stale
//! handles, and preserves everything on a failed candidate.
//!
//! The test prefers a real adapter and falls back to wgpu's CPU NOOP backend.
//! If neither exists it prints a skip message and succeeds.

use std::path::PathBuf;
use std::time::Duration;

use oncraft_asset::{
    AssetPack, AssetStore, PackError, StoreError, SwapError, ENTRY_PREFIX_SIZE, HEADER_SIZE,
};
use oncraft_render_assets::{
    GpuAssetCache, GpuResidencyError, ResidencyError, ResidencyPollOutcome, ResidencyWatcher,
};

#[test]
fn watcher_poll_retires_changed_resources_and_keeps_unchanged() {
    let Some((device, queue, backend)) = open_device() else {
        eprintln!("skipping watcher reload test: no adapter (real or NOOP) available");
        return;
    };
    eprintln!("watcher reload test backend: {backend}");

    let dir = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("render-assets-watcher");
    std::fs::create_dir_all(&dir).expect("create temp dir");
    let path = dir.join("live.ocpk");
    let original = oncraft_asset::read_file(&fixture_path()).expect("read OCPK fixture");
    std::fs::write(&path, &original).expect("write live pack");

    let mut store = AssetStore::open_file_with_budget(&path, 1024 * 1024).expect("open store");
    let checker_id = oncraft_asset::AssetId::new("textures/checker").expect("id");
    let notes_id = oncraft_asset::AssetId::new("data/notes").expect("id");
    let checker = store.load(&checker_id).expect("load checker");
    let notes_v1 = store.load(&notes_id).expect("load notes");
    let notes_generation = notes_v1.generation();

    let mut cache = GpuAssetCache::new(&device, &queue, 1024 * 1024);
    let checker_resident = cache.acquire(&store, &checker).expect("upload checker");
    let notes_resident = cache.acquire(&store, &notes_v1).expect("upload notes");
    assert_eq!(2, cache.stats().entries);
    // Idle resources must still be retired/kept by id; leases do not matter.
    cache.release(notes_resident).expect("release notes");
    cache.release(checker_resident).expect("release checker");
    assert_eq!(0, cache.stats().leases);

    let mut watcher = ResidencyWatcher::from_path(&path, Duration::from_millis(25));
    watcher.prime().expect("prime watcher");

    let result = watcher.poll(&mut cache, &mut store).expect("first poll");
    assert_eq!(ResidencyPollOutcome::Unchanged, result.outcome);
    assert_eq!(2, cache.stats().entries);
    assert_eq!(0, watcher.stats().swaps);

    // Replace the notes payload with different bytes of the same length. The
    // fixture index is patched in place, so the OCPK stays valid and only the
    // notes descriptor changes.
    let mut patched = original.clone();
    patch_payload(&mut patched, "data/notes", &[0xAB; 27]);
    std::fs::write(&path, &patched).expect("write patched pack");

    let result = watcher.poll(&mut cache, &mut store).expect("swap poll");
    let swap = result.outcome.swap().expect("swapped outcome");
    assert_eq!(vec![notes_id.clone()], swap.report.changed);
    assert_eq!(3, swap.report.unchanged);
    assert_eq!(1, swap.report.invalidated_handles, "notes_v1 was live");
    assert_eq!(vec![notes_id.clone()], swap.retirement.retired);
    assert_eq!(1, swap.retirement.dropped_resources);
    assert_eq!(
        28, swap.retirement.dropped_bytes,
        "27 payload bytes pad to 28"
    );
    assert_eq!(0, swap.retirement.dropped_leases, "notes was idle");
    assert_eq!(1, swap.retirement.invalidated_handles);

    assert!(!cache.residency().is_resident(&notes_v1));
    assert!(cache.residency().is_resident(&checker));
    assert_eq!(1, cache.stats().entries);
    assert_eq!(64, cache.stats().resident_bytes);
    assert_eq!(1, cache.stats().retirements);

    let stats = watcher.stats();
    assert_eq!(2, stats.polls);
    assert_eq!(1, stats.swaps);
    assert_eq!(1, stats.unchanged_polls);
    assert_eq!(0, stats.failed_polls);
    assert_eq!(1, stats.retired_resources);
    assert_eq!(28, stats.retired_bytes);
    assert_eq!(0, stats.retired_leases);
    assert_eq!(1, stats.invalidated_handles);
    assert_eq!(Some(swap.report.clone()), stats.last_report);
    assert_eq!(Some(swap.retirement.clone()), stats.last_retirement);

    // The old handle is stale; the next load starts a fresh generation and a
    // fresh upload.
    assert!(!store.is_alive(&notes_v1));
    assert!(matches!(
        cache.acquire(&store, &notes_v1),
        Err(GpuResidencyError::Store(StoreError::StaleHandle { .. }))
    ));
    let notes_v2 = store.load(&notes_id).expect("load fresh notes");
    assert!(notes_v2.generation() > notes_generation);
    let notes_v2_resident = cache
        .acquire(&store, &notes_v2)
        .expect("upload fresh notes");
    assert_eq!(2, cache.stats().entries);
    assert_eq!(3, cache.stats().uploads);

    // No change -> no upload and no retirement; the fresh lease stays.
    let result = watcher.poll(&mut cache, &mut store).expect("idle poll");
    assert_eq!(ResidencyPollOutcome::Unchanged, result.outcome);
    assert_eq!(2, cache.stats().entries);
    assert_eq!(3, cache.stats().uploads);
    assert_eq!(1, cache.stats().leases);
    assert_eq!(1, cache.stats().retirements);

    // A broken candidate is a Failed outcome: GPU resources and the active
    // pack stay exactly as they were.
    let entries = cache.stats().entries;
    let resident_bytes = cache.stats().resident_bytes;
    let truncated = &patched[..patched.len() - 1];
    std::fs::write(&path, truncated).expect("write broken pack");
    let result = watcher.poll(&mut cache, &mut store).expect("failed poll");
    match &result.outcome {
        ResidencyPollOutcome::Failed(SwapError::Pack(PackError::FileSizeMismatch { .. })) => {}
        other => panic!("expected a validation failure, got {other:?}"),
    }
    assert_eq!(entries, cache.stats().entries);
    assert_eq!(resident_bytes, cache.stats().resident_bytes);
    assert!(cache.residency().is_resident(&notes_v2));
    assert_eq!(1, watcher.stats().failed_polls);
    assert_eq!(1, watcher.stats().swaps);
    // The failure did not retire the live lease.
    assert_eq!(1, cache.stats().leases);

    // The same broken fingerprint is not retried on every poll.
    let result = watcher
        .poll(&mut cache, &mut store)
        .expect("failed poll repeat");
    assert_eq!(ResidencyPollOutcome::Unchanged, result.outcome);
    assert_eq!(1, watcher.stats().failed_polls);

    // The simpler `GpuAssetCache::poll_watcher` entry point works too. Patch
    // the notes again and keep the fresh lease alive: retirement must drop it
    // and report the revoke.
    let mut patched_v3 = patched.clone();
    patch_payload(&mut patched_v3, "data/notes", &[0xCD; 27]);
    std::fs::write(&path, &patched_v3).expect("write v3 pack");
    let result = cache
        .poll_watcher(&mut store, watcher.watcher_mut())
        .expect("direct poll");
    let swap = result.outcome.swap().expect("direct swap");
    assert_eq!(vec![notes_id.clone()], swap.report.changed);
    assert_eq!(1, swap.retirement.dropped_resources);
    assert_eq!(28, swap.retirement.dropped_bytes);
    assert_eq!(1, swap.retirement.dropped_leases, "notes_v2 was leased");
    assert_eq!(1, swap.retirement.invalidated_handles);
    assert!(!cache.residency().is_resident(&notes_v2));
    assert!(cache.residency().is_resident(&checker));
    assert!(matches!(
        cache.release(notes_v2_resident),
        Err(GpuResidencyError::Residency(
            ResidencyError::NotResident { .. }
        ))
    ));

    let notes_v3 = store.load(&notes_id).expect("load v3 notes");
    assert!(notes_v3.generation() > notes_v2.generation());
    let notes_v3_resident = cache.acquire(&store, &notes_v3).expect("upload v3 notes");
    assert!(matches!(
        cache.acquire(&store, &notes_v2),
        Err(GpuResidencyError::Store(StoreError::StaleHandle { .. }))
    ));
    cache.release(notes_v3_resident).expect("release v3");
    let entries = cache.stats().entries;
    let resident_bytes = cache.stats().resident_bytes;

    // A missing file is an IO error, not a swap failure: the poll counts as
    // failed but the active pack and every GPU resource stay untouched.
    std::fs::remove_file(&path).expect("remove live pack");
    assert!(matches!(
        watcher.poll(&mut cache, &mut store),
        Err(oncraft_asset::PackError::Io(_))
    ));
    assert_eq!(entries, cache.stats().entries);
    assert_eq!(resident_bytes, cache.stats().resident_bytes);
    assert_eq!(2, watcher.stats().failed_polls);

    let _ = device.poll(wgpu::PollType::wait_indefinitely());
}

fn fixture_path() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../oncraft-asset/tests/fixtures/asset-pack-v1.ocpk")
}

/// Replace one payload in a canonical OCPK buffer without changing its length,
/// then update the SHA-256 stored in the index for that entry.
fn patch_payload(bytes: &mut [u8], target: &str, payload: &[u8]) {
    let (payload_offset, sha_offset, expected_len) = {
        let pack = AssetPack::parse(bytes).expect("parse pack");
        let mut cursor = HEADER_SIZE;
        let mut found = None;
        for entry in pack.entries() {
            if entry.id() == target {
                found = Some((
                    entry.payload_offset() as usize,
                    cursor + 16,
                    entry.byte_length() as usize,
                ));
                break;
            }
            cursor += ENTRY_PREFIX_SIZE
                + entry.id().len()
                + entry.source_path().map_or(0, str::len)
                + entry.metadata().map_or(0, str::len);
        }
        found.expect("target entry exists")
    };
    assert_eq!(expected_len, payload.len(), "patch must keep the length");
    bytes[payload_offset..payload_offset + payload.len()].copy_from_slice(payload);
    let digest = oncraft_asset::sha256::digest(payload);
    bytes[sha_offset..sha_offset + 32].copy_from_slice(&digest);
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
        label: Some("oncraft-render-assets-watcher-test"),
        required_features: wgpu::Features::empty(),
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .ok()?;
    Some((device, queue, backend))
}
