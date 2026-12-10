//! Integration tests for OCPK cell streaming and GPU asset leases.

mod support;

use oncraft_asset::{AssetKind, AssetStore};
use oncraft_render_assets::GpuAssetCache;
use oncraft_render_streaming::{
    event_checksum, resident_checksum, CellCoord, CellPayload, CellStreamingConfig,
    CellStreamingEventKind, CellStreamingManager, UnloadReason,
};

use support::{buffer_id, cell_entry, standard_pack, store_from_pack, texture_id};

fn config(load_radius: u32, retain_radius: u32) -> CellStreamingConfig {
    CellStreamingConfig {
        cell_size: 64.0,
        load_radius,
        retain_radius,
        max_loads_per_tick: 32,
        max_unloads_per_tick: 32,
        max_resident_cells: 256,
        // One band covers the whole load radius, so fixtures only need lod0.
        lod_bands: vec![load_radius],
        retry_limit: 0,
        gpu_budget_bytes: None,
    }
}

fn require_device() -> (wgpu::Device, wgpu::Queue) {
    let Some((device, queue, backend)) = support::open_device() else {
        panic!("no wgpu adapter (real or NOOP) is available");
    };
    eprintln!("test backend: {backend}");
    (device, queue)
}

fn count_kind<F: Fn(&CellStreamingEventKind) -> bool>(
    events: &[oncraft_render_streaming::CellStreamingEvent],
    predicate: F,
) -> usize {
    events.iter().filter(|event| predicate(&event.kind)).count()
}

#[test]
fn loads_the_ring_and_holds_one_lease_per_asset() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let pack = standard_pack(&support::grid_cells(1, &[0]));
    let mut store = store_from_pack(&pack);
    let mut cache = GpuAssetCache::new(&device, &queue, 1 << 20);
    let mut manager = CellStreamingManager::new(config(1, 2)).expect("config");

    let frame = manager
        .update_cell(CellCoord::new(0, 0), 1, &mut store, &mut cache)
        .expect("update");
    assert_eq!(9, frame.loads_started);
    assert_eq!(9, frame.loads_completed);
    assert_eq!(0, frame.loads_failed);
    assert_eq!(0, frame.unloads);

    let stats = manager.stats();
    assert_eq!(9, stats.resident_cells);
    assert_eq!(0, stats.loading_cells);
    assert_eq!(18, stats.acquired_assets, "two assets per cell");
    assert_eq!(
        252, stats.acquired_asset_bytes,
        "9 * (16 texture + 12 buffer)"
    );
    assert_eq!(0, stats.failed_cells);

    let cache_stats = cache.stats();
    assert_eq!(2, cache_stats.entries, "texture and buffer are shared");
    assert_eq!(2, cache_stats.uploads);
    assert_eq!(16, cache_stats.cache_hits);
    assert_eq!(18, cache_stats.leases);
    assert_eq!(28, cache_stats.resident_bytes);

    let residents = manager.resident_cells();
    assert_eq!(9, residents.len());
    assert!(residents.windows(2).all(|pair| pair[0].0 < pair[1].0));
    assert_eq!((CellCoord::new(-1, -1), 0), residents[0]);

    let events = manager.drain_events();
    assert_eq!(18, events.len());
    assert_eq!(
        9,
        count_kind(&events, |kind| matches!(
            kind,
            CellStreamingEventKind::Requested { .. }
        ))
    );
    assert_eq!(
        9,
        count_kind(&events, |kind| matches!(
            kind,
            CellStreamingEventKind::Completed { .. }
        ))
    );
    assert!(events.windows(2).all(|pair| pair[0].seq + 1 == pair[1].seq));
    assert!(events.iter().all(|event| event.tick == 1));
    assert!(manager.drain_events().is_empty());

    let summary = manager.shutdown(2, &mut store, &mut cache);
    assert_eq!(9, summary.unloaded_cells);
    assert_eq!(0, cache.stats().leases);
    assert_eq!(0, store.stats().handles);
}

#[test]
fn duplicate_asset_ids_share_one_lease() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let coord = CellCoord::new(0, 0);
    let payload = CellPayload::new(
        coord,
        0,
        vec![
            texture_id().to_owned(),
            texture_id().to_owned(),
            buffer_id().to_owned(),
        ],
    )
    .expect("payload");
    let pack = support::build_pack(vec![
        (
            buffer_id().to_owned(),
            AssetKind::Raw,
            b"cell-mesh".to_vec(),
        ),
        (
            texture_id().to_owned(),
            AssetKind::Texture,
            support::png_rgba8_2x2(),
        ),
        (
            "cell/0/0/lod0".to_owned(),
            AssetKind::Raw,
            payload.to_bytes(),
        ),
    ]);
    let mut store = store_from_pack(&pack);
    let mut cache = GpuAssetCache::new(&device, &queue, 1 << 20);
    let mut manager = CellStreamingManager::new(config(0, 0)).expect("config");

    manager
        .update_cell(coord, 1, &mut store, &mut cache)
        .expect("update");
    let stats = manager.stats();
    assert_eq!(1, stats.resident_cells);
    assert_eq!(2, stats.acquired_assets, "duplicate ids are deduplicated");
    assert_eq!(28, stats.acquired_asset_bytes);
    assert_eq!(2, cache.stats().uploads);
    assert_eq!(0, cache.stats().cache_hits);
    assert_eq!(2, cache.stats().leases);
    manager.shutdown(2, &mut store, &mut cache);
}

#[test]
fn unload_releases_every_lease_and_handle() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let pack = standard_pack(&[(CellCoord::new(0, 0), 0)]);
    let mut store = store_from_pack(&pack);
    let mut cache = GpuAssetCache::new(&device, &queue, 1 << 20);
    let mut manager = CellStreamingManager::new(config(0, 0)).expect("config");

    manager
        .update_cell(CellCoord::new(0, 0), 1, &mut store, &mut cache)
        .expect("update");
    assert_eq!(1, manager.stats().resident_cells);
    assert_eq!(3, store.stats().handles, "cell entry + two assets");

    // (3,0) has no pack entry, so the only resident genuinely leaves.
    let frame = manager
        .update_cell(CellCoord::new(3, 0), 2, &mut store, &mut cache)
        .expect("update");
    assert_eq!(1, frame.unloads);
    assert_eq!(0, manager.stats().resident_cells);
    assert_eq!(0, manager.stats().acquired_assets);
    assert_eq!(0, cache.stats().leases);
    assert_eq!(0, store.stats().handles, "no leaked store references");

    let events = manager.drain_events();
    assert_eq!(
        1,
        count_kind(&events, |kind| matches!(
            kind,
            CellStreamingEventKind::Unloaded {
                reason: UnloadReason::OutOfRetain,
                ..
            }
        ))
    );
    manager.shutdown(3, &mut store, &mut cache);
}

#[test]
fn max_resident_cells_caps_the_ring() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let pack = standard_pack(&support::grid_cells(2, &[0]));
    let mut store = store_from_pack(&pack);
    let mut cache = GpuAssetCache::new(&device, &queue, 1 << 20);
    let mut manager_config = config(2, 2);
    manager_config.max_resident_cells = 3;
    manager_config.max_loads_per_tick = 25;
    let mut manager = CellStreamingManager::new(manager_config).expect("config");

    for tick in 1..=5 {
        manager
            .update_cell(CellCoord::new(0, 0), tick, &mut store, &mut cache)
            .expect("update");
        assert!(
            manager.stats().resident_cells <= 3,
            "tick {tick} exceeded the cap"
        );
    }
    let stats = manager.stats();
    assert_eq!(3, stats.resident_cells);
    assert_eq!(22, stats.loading_cells, "the rest of the disk stays queued");
    assert_eq!(6, stats.acquired_assets);
    manager.shutdown(6, &mut store, &mut cache);
}

#[test]
fn gpu_budget_is_reported_and_unload_sweeps_idle_resources() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let pack = standard_pack(&[(CellCoord::new(0, 0), 0)]);
    let mut store = store_from_pack(&pack);
    let mut cache = GpuAssetCache::new(&device, &queue, 1 << 20);
    let mut manager_config = config(0, 0);
    manager_config.gpu_budget_bytes = Some(1);
    let mut manager = CellStreamingManager::new(manager_config).expect("config");

    manager
        .update_cell(CellCoord::new(0, 0), 1, &mut store, &mut cache)
        .expect("update");
    let stats = manager.stats();
    assert_eq!(28, stats.acquired_asset_bytes);
    assert_eq!(Some(1), stats.gpu_budget_bytes);
    assert!(stats.over_budget(), "leases pin resources above the budget");
    assert_eq!(28, cache.stats().resident_bytes);

    manager.shutdown(2, &mut store, &mut cache);
    let cache_stats = cache.stats();
    assert_eq!(0, cache_stats.leases);
    assert_eq!(0, cache_stats.resident_bytes, "idle resources are swept");
}

#[test]
fn missing_asset_rolls_back_and_retries_before_terminal_failure() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let coord = CellCoord::new(0, 0);
    let pack = support::build_pack(vec![
        (
            texture_id().to_owned(),
            AssetKind::Texture,
            support::png_rgba8_2x2(),
        ),
        cell_entry(coord, 0, &[texture_id(), "textures/missing"]),
    ]);
    let mut store = store_from_pack(&pack);
    let mut cache = GpuAssetCache::new(&device, &queue, 1 << 20);
    let mut manager_config = config(0, 0);
    manager_config.retry_limit = 1;
    let mut manager = CellStreamingManager::new(manager_config).expect("config");

    let first = manager
        .update_cell(coord, 1, &mut store, &mut cache)
        .expect("update");
    assert_eq!(
        (1, 0, 1),
        (
            first.loads_started,
            first.loads_completed,
            first.loads_failed
        )
    );
    assert_eq!(0, manager.stats().resident_cells);
    assert_eq!(
        0,
        cache.stats().leases,
        "partially acquired assets are released"
    );
    assert_eq!(
        0,
        store.stats().handles,
        "cell and asset handles are released"
    );
    let events = manager.drain_events();
    assert_eq!(
        1,
        count_kind(&events, |kind| matches!(
            kind,
            CellStreamingEventKind::Retried { attempt: 1, .. }
        ))
    );

    let second = manager
        .update_cell(coord, 2, &mut store, &mut cache)
        .expect("update");
    assert_eq!(
        (1, 0, 1),
        (
            second.loads_started,
            second.loads_completed,
            second.loads_failed
        )
    );
    let events = manager.drain_events();
    assert_eq!(
        1,
        count_kind(&events, |kind| matches!(
            kind,
            CellStreamingEventKind::Failed { attempt: 1, .. }
        ))
    );
    assert_eq!(
        0,
        count_kind(&events, |kind| matches!(
            kind,
            CellStreamingEventKind::Retried { .. }
        )),
        "the retry limit is exhausted"
    );
    assert_eq!(1, manager.stats().failed_cells);

    let third = manager
        .update_cell(coord, 3, &mut store, &mut cache)
        .expect("update");
    assert_eq!(0, third.loads_started, "terminal failures are not retried");
    manager.shutdown(4, &mut store, &mut cache);
}

#[test]
fn malformed_mismatched_and_missing_entries_fail_without_leaks() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let coord = CellCoord::new(0, 0);
    let malformed = support::build_pack(vec![(
        "cell/0/0/lod0".to_owned(),
        AssetKind::Raw,
        b"{not json".to_vec(),
    )]);
    let mismatched_payload = cell_entry(coord, 0, &[texture_id()]);
    let mismatched = support::build_pack(vec![
        (
            texture_id().to_owned(),
            AssetKind::Texture,
            support::png_rgba8_2x2(),
        ),
        (
            "cell/1/0/lod0".to_owned(),
            mismatched_payload.1,
            mismatched_payload.2,
        ),
    ]);
    let missing = support::build_pack(Vec::new());

    for (pack, coord, needle) in [
        (malformed, coord, "malformed cell payload"),
        (
            mismatched,
            CellCoord::new(1, 0),
            "does not match the request",
        ),
        (missing, coord, "missing cell entry"),
    ] {
        let mut store = store_from_pack(&pack);
        let mut cache = GpuAssetCache::new(&device, &queue, 1 << 20);
        let mut manager = CellStreamingManager::new(config(0, 0)).expect("config");
        let frame = manager
            .update_cell(coord, 1, &mut store, &mut cache)
            .expect("update");
        assert_eq!(1, frame.loads_failed, "{needle}");
        let events = manager.drain_events();
        let reason = events
            .iter()
            .find_map(|event| match &event.kind {
                CellStreamingEventKind::Failed { reason, .. } => Some(reason.clone()),
                _ => None,
            })
            .expect("failure event");
        assert!(reason.contains(needle), "expected '{needle}' in '{reason}'");
        assert_eq!(0, manager.stats().resident_cells);
        assert_eq!(0, cache.stats().leases);
        assert_eq!(0, store.stats().handles);
        manager.shutdown(2, &mut store, &mut cache);
    }
}

#[test]
fn pin_protects_a_cell_outside_the_ring() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let anchor = CellCoord::new(5, 5);
    let pack = standard_pack(&[
        (CellCoord::new(0, 0), 0),
        (anchor, 0),
        (CellCoord::new(20, 20), 0),
    ]);
    let mut store = store_from_pack(&pack);
    let mut cache = GpuAssetCache::new(&device, &queue, 1 << 20);
    let mut manager = CellStreamingManager::new(config(0, 0)).expect("config");

    assert!(manager.pin(anchor));
    assert!(!manager.pin(anchor));
    let pinned_events = manager.drain_events();
    assert_eq!(1, pinned_events.len());
    assert!(matches!(
        pinned_events[0].kind,
        CellStreamingEventKind::Pinned { coord } if coord == anchor
    ));

    manager
        .update_cell(CellCoord::new(0, 0), 1, &mut store, &mut cache)
        .expect("update");
    assert_eq!(2, manager.stats().resident_cells);
    assert!(manager.is_resident(anchor));

    let frame = manager
        .update_cell(CellCoord::new(20, 20), 2, &mut store, &mut cache)
        .expect("update");
    assert_eq!(1, frame.unloads, "only the unpinned (0,0) cell leaves");
    assert!(
        manager.is_resident(anchor),
        "pinned cells are never unloaded"
    );
    assert_eq!(2, manager.stats().resident_cells);
    assert_eq!(1, manager.stats().pinned_cells);

    assert!(manager.unpin(anchor));
    manager
        .update_cell(CellCoord::new(20, 20), 3, &mut store, &mut cache)
        .expect("update");
    assert!(!manager.is_resident(anchor));
    assert!(manager.is_resident(CellCoord::new(20, 20)));
    let stats = manager.stats();
    assert_eq!(1, stats.pins);
    assert_eq!(1, stats.unpins);
    manager.shutdown(4, &mut store, &mut cache);
}

#[test]
fn lod_change_reloads_the_cell() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let pack = standard_pack(&support::grid_cells(2, &[0, 1]));
    let mut store = store_from_pack(&pack);
    let mut cache = GpuAssetCache::new(&device, &queue, 1 << 20);
    let mut manager_config = config(1, 2);
    manager_config.lod_bands = vec![0, 2];
    let mut manager = CellStreamingManager::new(manager_config).expect("config");

    manager
        .update_cell(CellCoord::new(0, 0), 1, &mut store, &mut cache)
        .expect("update");
    let before = manager.resident_cells();
    assert_eq!(
        Some((CellCoord::new(0, 0), 0)),
        before
            .iter()
            .find(|(coord, _)| *coord == CellCoord::new(0, 0))
            .copied()
    );
    assert_eq!(9, before.len());

    let frame = manager
        .update_cell(CellCoord::new(1, 0), 2, &mut store, &mut cache)
        .expect("update");
    assert_eq!(2, frame.lod_changes);
    assert_eq!(
        2, frame.unloads,
        "both changed LODs release the old resident"
    );
    assert_eq!(0, frame.loads_failed);

    let events = manager.drain_events();
    let changed = events
        .iter()
        .position(|event| {
            matches!(
                event.kind,
                CellStreamingEventKind::LodChanged {
                    coord,
                    from: 0,
                    to: 1
                } if coord == CellCoord::new(0, 0)
            )
        })
        .expect("LOD change event");
    assert!(
        events[changed + 1..].iter().any(|event| matches!(
            event.kind,
            CellStreamingEventKind::Unloaded {
                coord,
                lod: 0,
                reason: UnloadReason::LodChanged,
                ..
            } if coord == CellCoord::new(0, 0)
        )),
        "the old resident is unloaded"
    );
    assert!(events.iter().any(|event| matches!(
        event.kind,
        CellStreamingEventKind::Completed {
            coord,
            lod: 1,
            ..
        } if coord == CellCoord::new(0, 0)
    )));
    assert_eq!(
        Some((CellCoord::new(0, 0), 1)),
        manager
            .resident_cells()
            .into_iter()
            .find(|(coord, _)| *coord == CellCoord::new(0, 0))
    );
    assert_eq!(12, manager.stats().resident_cells);
    assert_eq!(24, cache.stats().leases);
    manager.shutdown(3, &mut store, &mut cache);
}

#[test]
fn negative_coordinates_and_duplicate_assets_are_deterministic() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let first = CellCoord::new(-1, -2);
    let second = CellCoord::new(-2, -3);
    let pack = support::build_pack(vec![
        (
            buffer_id().to_owned(),
            AssetKind::Raw,
            b"cell-mesh".to_vec(),
        ),
        (
            texture_id().to_owned(),
            AssetKind::Texture,
            support::png_rgba8_2x2(),
        ),
        cell_entry(first, 0, &[texture_id(), texture_id(), buffer_id()]),
        cell_entry(second, 0, &[texture_id(), buffer_id()]),
    ]);
    let mut store = store_from_pack(&pack);
    assert!(store.entry("cell/-1/-2/lod0").is_some());
    let mut cache = GpuAssetCache::new(&device, &queue, 1 << 20);
    let mut manager = CellStreamingManager::new(config(0, 0)).expect("config");

    manager
        .update_cell(first, 1, &mut store, &mut cache)
        .expect("update");
    assert_eq!(vec![(first, 0)], manager.resident_cells());
    assert_eq!(2, manager.stats().acquired_assets);

    let frame = manager
        .update_cell(second, 2, &mut store, &mut cache)
        .expect("update");
    assert_eq!(1, frame.unloads);
    assert_eq!(vec![(second, 0)], manager.resident_cells());
    assert_eq!(2, cache.stats().leases);
    manager.shutdown(3, &mut store, &mut cache);
}

#[test]
fn repeated_runs_produce_identical_events_residents_and_checksums() {
    let _serial = support::serial();
    let (device, queue) = require_device();
    let pack = standard_pack(&support::grid_cells(1, &[0]));
    let path = [
        CellCoord::new(-1, 0),
        CellCoord::new(0, 0),
        CellCoord::new(1, 0),
        CellCoord::new(2, 0),
        CellCoord::new(2, 1),
    ];

    let first = run_path(&device, &queue, &pack, &path);
    let second = run_path(&device, &queue, &pack, &path);
    assert_eq!(first.0, second.0, "event strings");
    assert_eq!(first.1, second.1, "resident list");
    assert_eq!(first.2, second.2, "stats text");
    assert_eq!(first.3, second.3, "event checksum");
    assert_eq!(first.4, second.4, "resident checksum");
    assert!(!first.0.is_empty());
}

type RunResult = (Vec<String>, Vec<(CellCoord, u32)>, String, u64, u64);

fn run_path(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    pack: &[u8],
    path: &[CellCoord],
) -> RunResult {
    let mut store = AssetStore::from_bytes(pack.to_vec()).expect("pack");
    let mut cache = GpuAssetCache::new(device, queue, 1 << 20);
    let mut manager = CellStreamingManager::new(config(1, 2)).expect("config");
    let mut events = Vec::new();
    for (index, cell) in path.iter().enumerate() {
        manager
            .update_cell(*cell, index as u64 + 1, &mut store, &mut cache)
            .expect("update");
        events.extend(manager.drain_events());
    }
    let residents = manager.resident_cells();
    let stats_text = manager.stats().to_text();
    let event_hash = event_checksum(&events);
    let resident_hash = resident_checksum(&residents);
    let event_texts = events.iter().map(ToString::to_string).collect();
    let summary = manager.shutdown(path.len() as u64 + 1, &mut store, &mut cache);
    assert_eq!(0, cache.stats().leases, "shutdown must not leak leases");
    assert_eq!(0, summary.release_failures);
    (
        event_texts,
        residents,
        stats_text,
        event_hash,
        resident_hash,
    )
}
