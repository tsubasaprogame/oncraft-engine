//! Deterministic cell streaming with GPU asset leases.
//!
//! [`CellStreamingManager`] is the render-side counterpart of the Kotlin
//! `:world-streaming` coordinator. It is caller-driven and single-threaded:
//! `update` receives the camera cell (or world position), the simulation tick,
//! `&mut AssetStore` and `&mut GpuAssetCache`. There is no file IO hidden behind
//! the API, no background worker, no wall clock and no RNG.
//!
//! # Lifecycle
//!
//! 1. `update` computes the desired disk and the larger retain disk.
//! 2. Queue entries that left retain (or whose LOD changed) are cancelled.
//! 3. Residents outside retain are unloaded farthest-first, bounded by
//!    `max_unloads_per_tick`.
//! 4. `max_resident_cells` is enforced on non-pinned residents.
//! 5. Resident LOD changes emit `LodChanged`, unload the old resident and queue
//!    a load at the new LOD. Pinned residents keep their current LOD.
//! 6. Desired cells are queued nearest-first and at most `max_loads_per_tick`
//!    loads are attempted.
//!
//! A successful load acquires one GPU lease per unique asset id in the payload
//! and keeps the store handles alive. A failed load or a later unload releases
//! every lease and handle it took. `shutdown` releases the whole resident set.
//!
//! # Determinism
//!
//! Queue order is `(distance, lod, coord)` ascending; unload order is
//! `(distance descending, coord ascending)`. State uses `BTreeMap`/`BTreeSet`,
//! so hash iteration order never reaches the event stream or statistics.

use std::collections::{BTreeMap, BTreeSet, VecDeque};
use std::fmt;

use oncraft_asset::{AssetHandle, AssetId, AssetStore};
use oncraft_render_assets::{GpuAsset, GpuAssetCache, ResidencyStats, Resident};

use crate::cell_id::CellCoord;
use crate::config::{CellStreamingConfig, CellStreamingConfigError};
use crate::diagnostics::{
    CancelReason, CellStreamingEvent, CellStreamingEventKind, CellStreamingStats,
    CellStreamingTick, UnloadReason,
};
use crate::source::{CellSourceError, OcpkCellSource};

/// One GPU lease plus the store handle that keeps its payload alive.
struct AssetLease {
    handle: AssetHandle,
    resident: Resident<GpuAsset>,
}

impl AssetLease {
    fn bytes(&self) -> u64 {
        self.resident.bytes()
    }
}

/// A cell whose assets are resident and leased.
struct ResidentCell {
    lod: u32,
    entry_handle: AssetHandle,
    assets: Vec<AssetLease>,
}

impl ResidentCell {
    fn bytes(&self) -> u64 {
        self.assets
            .iter()
            .fold(0u64, |total, asset| total.saturating_add(asset.bytes()))
    }
}

/// A desired cell waiting for its next load attempt.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct QueuedLoad {
    coord: CellCoord,
    lod: u32,
    attempt: u32,
}

/// Retry bookkeeping for a cell whose last load failed.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct FailureRecord {
    /// Number of failed attempts so far.
    attempts: u32,
    /// First tick at which a retry may run.
    retry_after_tick: u64,
    /// No more automatic retries.
    terminal: bool,
}

#[derive(Debug, Clone, Copy, Default)]
struct Counters {
    requested: u64,
    completed: u64,
    failed: u64,
    retries: u64,
    cancels: u64,
    unloads: u64,
    lod_changes: u64,
    pins: u64,
    unpins: u64,
    release_failures: u64,
}

/// Summary returned by [`CellStreamingManager::shutdown`].
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct CellStreamingShutdown {
    pub tick: u64,
    pub unloaded_cells: usize,
    pub released_assets: usize,
    pub released_bytes: u64,
    pub release_failures: u64,
}

/// Runtime error from [`CellStreamingManager::update`].
///
/// Bad content, missing assets and GPU acquisition failures are diagnostics
/// events, not update errors: one bad cell must not stop the rest of the ring.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CellStreamingError {
    /// The tick passed to `update` is below the previous tick.
    TickWentBackwards { last: u64, tick: u64 },
    /// The camera position was non-finite or outside the `i64` cell range.
    InvalidCameraPosition,
}

impl fmt::Display for CellStreamingError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::TickWentBackwards { last, tick } => {
                write!(
                    formatter,
                    "streaming tick went backwards from {last} to {tick}"
                )
            }
            Self::InvalidCameraPosition => {
                write!(
                    formatter,
                    "camera position is not a finite i64 cell coordinate"
                )
            }
        }
    }
}

impl std::error::Error for CellStreamingError {}

/// Caller-driven cell streamer that holds GPU asset leases while cells are
/// resident.
pub struct CellStreamingManager {
    config: CellStreamingConfig,
    source: OcpkCellSource,
    last_tick: Option<u64>,
    last_cache_stats: ResidencyStats,
    applied_gpu_budget: Option<u64>,
    pinned: BTreeSet<CellCoord>,
    residents: BTreeMap<CellCoord, ResidentCell>,
    queue: Vec<QueuedLoad>,
    failures: BTreeMap<CellCoord, FailureRecord>,
    events: VecDeque<CellStreamingEvent>,
    next_seq: u64,
    counters: Counters,
    last_tick_loads: u32,
    last_tick_unloads: u32,
}

impl CellStreamingManager {
    /// Create a manager after validating `config`.
    pub fn new(config: CellStreamingConfig) -> Result<Self, CellStreamingConfigError> {
        config.validate()?;
        Ok(Self {
            config,
            source: OcpkCellSource::new(),
            last_tick: None,
            last_cache_stats: ResidencyStats::default(),
            applied_gpu_budget: None,
            pinned: BTreeSet::new(),
            residents: BTreeMap::new(),
            queue: Vec::new(),
            failures: BTreeMap::new(),
            events: VecDeque::new(),
            next_seq: 0,
            counters: Counters::default(),
            last_tick_loads: 0,
            last_tick_unloads: 0,
        })
    }

    pub fn config(&self) -> &CellStreamingConfig {
        &self.config
    }

    /// Pin a cell. Pinned cells are always desired, load at LOD `0` when not
    /// resident, keep their current LOD when resident and are never unloaded.
    ///
    /// Returns `false` when the cell was already pinned.
    pub fn pin(&mut self, coord: CellCoord) -> bool {
        if !self.pinned.insert(coord) {
            return false;
        }
        self.counters.pins += 1;
        let tick = self.last_tick.unwrap_or(0);
        self.emit(tick, CellStreamingEventKind::Pinned { coord });
        true
    }

    /// Remove a pin. Returns `false` when the cell was not pinned.
    pub fn unpin(&mut self, coord: CellCoord) -> bool {
        if !self.pinned.remove(&coord) {
            return false;
        }
        self.counters.unpins += 1;
        let tick = self.last_tick.unwrap_or(0);
        self.emit(tick, CellStreamingEventKind::Unpinned { coord });
        true
    }

    pub fn is_pinned(&self, coord: CellCoord) -> bool {
        self.pinned.contains(&coord)
    }

    /// Clear a failure record so the cell may be requested again.
    pub fn retry(&mut self, coord: CellCoord) -> bool {
        self.failures.remove(&coord).is_some()
    }

    pub fn is_resident(&self, coord: CellCoord) -> bool {
        self.residents.contains_key(&coord)
    }

    /// Resident cells and their current LOD, sorted by [`CellCoord`].
    pub fn resident_cells(&self) -> Vec<(CellCoord, u32)> {
        self.residents
            .iter()
            .map(|(coord, cell)| (*coord, cell.lod))
            .collect()
    }

    /// Number of desired cells waiting for a load attempt.
    pub fn queued_loads(&self) -> usize {
        self.queue.len()
    }

    /// Drain the FIFO event queue. Sequence numbers keep increasing across
    /// drains.
    pub fn drain_events(&mut self) -> Vec<CellStreamingEvent> {
        self.events.drain(..).collect()
    }

    /// Deterministic snapshot.
    pub fn stats(&self) -> CellStreamingStats {
        let acquired_assets = self.residents.values().map(|cell| cell.assets.len()).sum();
        let acquired_asset_bytes = self
            .residents
            .values()
            .fold(0u64, |total, cell| total.saturating_add(cell.bytes()));
        CellStreamingStats {
            tick: self.last_tick.unwrap_or(0),
            resident_cells: self.residents.len(),
            loading_cells: self.queue.len(),
            pinned_cells: self.pinned.len(),
            acquired_assets,
            acquired_asset_bytes,
            failed_cells: self
                .failures
                .values()
                .filter(|record| record.terminal)
                .count(),
            loads_requested: self.counters.requested,
            loads_completed: self.counters.completed,
            loads_failed: self.counters.failed,
            load_retries: self.counters.retries,
            load_cancels: self.counters.cancels,
            unloads: self.counters.unloads,
            lod_changes: self.counters.lod_changes,
            pins: self.counters.pins,
            unpins: self.counters.unpins,
            release_failures: self.counters.release_failures,
            last_tick_loads: self.last_tick_loads,
            last_tick_unloads: self.last_tick_unloads,
            max_loads_per_tick: self.config.max_loads_per_tick,
            max_unloads_per_tick: self.config.max_unloads_per_tick,
            max_resident_cells: self.config.max_resident_cells,
            gpu_budget_bytes: self.config.gpu_budget_bytes,
            cache: self.last_cache_stats,
        }
    }

    /// Update from a world-plane camera position in meters.
    pub fn update(
        &mut self,
        camera_position: [f64; 2],
        tick: u64,
        store: &mut AssetStore,
        cache: &mut GpuAssetCache,
    ) -> Result<CellStreamingTick, CellStreamingError> {
        let camera = self
            .config
            .cell_at(camera_position)
            .ok_or(CellStreamingError::InvalidCameraPosition)?;
        self.update_cell(camera, tick, store, cache)
    }

    /// Update from an already converted camera cell.
    pub fn update_cell(
        &mut self,
        camera: CellCoord,
        tick: u64,
        store: &mut AssetStore,
        cache: &mut GpuAssetCache,
    ) -> Result<CellStreamingTick, CellStreamingError> {
        if let Some(last) = self.last_tick {
            if tick < last {
                return Err(CellStreamingError::TickWentBackwards { last, tick });
            }
        }
        if let Some(budget) = self.config.gpu_budget_bytes {
            if self.applied_gpu_budget != Some(budget) {
                cache.set_budget(budget);
                self.applied_gpu_budget = Some(budget);
            }
        }

        let mut frame = CellStreamingTick {
            tick,
            camera,
            ..CellStreamingTick::default()
        };
        let desired = self.desired_cells(camera);
        let retain = self.retain_cells(camera);

        self.prune_failures(&retain);
        self.cancel_stale_queue(&retain, &desired, tick, &mut frame);
        self.unload_outside_retain(camera, &retain, tick, store, cache, &mut frame);
        self.enforce_resident_cap(camera, tick, store, cache, &mut frame);
        self.apply_lod_changes(camera, &desired, tick, store, cache, &mut frame);
        self.enqueue_desired(&desired, camera, tick);
        self.load_queued(tick, store, cache, &mut frame);

        self.last_tick = Some(tick);
        self.last_tick_loads = frame.loads_started;
        self.last_tick_unloads = frame.unloads;
        self.last_cache_stats = cache.stats();
        frame.resident_cells = self.residents.len();
        frame.queued_loads = self.queue.len();
        Ok(frame)
    }

    /// Release every resident, lease, queued load and failure record.
    ///
    /// Pinned cells are unloaded too; pins are cleared. The unload budget is
    /// ignored so the caller can guarantee no leaks before dropping the store
    /// and cache.
    pub fn shutdown(
        &mut self,
        tick: u64,
        store: &mut AssetStore,
        cache: &mut GpuAssetCache,
    ) -> CellStreamingShutdown {
        let mut summary = CellStreamingShutdown {
            tick,
            ..CellStreamingShutdown::default()
        };
        let mut frame = CellStreamingTick {
            tick,
            ..CellStreamingTick::default()
        };
        let coords: Vec<CellCoord> = self.residents.keys().copied().collect();
        summary.released_assets = self.residents.values().map(|cell| cell.assets.len()).sum();
        summary.released_bytes = self
            .residents
            .values()
            .fold(0u64, |total, cell| total.saturating_add(cell.bytes()));
        let failures_before = self.counters.release_failures;
        for coord in coords {
            if self.unload(
                coord,
                UnloadReason::Shutdown,
                tick,
                store,
                cache,
                &mut frame,
            ) {
                summary.unloaded_cells += 1;
            }
        }
        summary.release_failures = self.counters.release_failures - failures_before;
        for queued in std::mem::take(&mut self.queue) {
            self.counters.cancels += 1;
            self.emit(
                tick,
                CellStreamingEventKind::Cancelled {
                    coord: queued.coord,
                    lod: queued.lod,
                    attempt: queued.attempt,
                    reason: CancelReason::Shutdown,
                },
            );
        }
        self.failures.clear();
        self.pinned.clear();
        self.last_cache_stats = cache.stats();
        self.last_tick_loads = 0;
        self.last_tick_unloads = 0;
        summary
    }

    fn desired_cells(&self, camera: CellCoord) -> BTreeMap<CellCoord, u32> {
        let mut desired = BTreeMap::new();
        for cell in camera.disk(self.config.load_radius) {
            let distance = cell.chebyshev_distance(camera);
            desired.insert(cell, self.config.lod_for_distance(distance));
        }
        for coord in &self.pinned {
            desired.entry(*coord).or_insert(0);
        }
        desired
    }

    fn retain_cells(&self, camera: CellCoord) -> BTreeSet<CellCoord> {
        let mut retain: BTreeSet<CellCoord> =
            camera.disk(self.config.retain_radius).into_iter().collect();
        retain.extend(self.pinned.iter().copied());
        retain
    }

    fn prune_failures(&mut self, retain: &BTreeSet<CellCoord>) {
        self.failures.retain(|coord, _| retain.contains(coord));
    }

    fn cancel_stale_queue(
        &mut self,
        retain: &BTreeSet<CellCoord>,
        desired: &BTreeMap<CellCoord, u32>,
        tick: u64,
        frame: &mut CellStreamingTick,
    ) {
        let mut kept = Vec::with_capacity(self.queue.len());
        for queued in std::mem::take(&mut self.queue) {
            if !retain.contains(&queued.coord) {
                self.counters.cancels += 1;
                frame.cancels += 1;
                self.emit(
                    tick,
                    CellStreamingEventKind::Cancelled {
                        coord: queued.coord,
                        lod: queued.lod,
                        attempt: queued.attempt,
                        reason: CancelReason::OutOfRetain,
                    },
                );
            } else if self.residents.contains_key(&queued.coord) {
                // A resident already owns the cell; the queued duplicate is
                // obsolete.
            } else if desired
                .get(&queued.coord)
                .is_some_and(|target| *target != queued.lod)
            {
                self.counters.cancels += 1;
                frame.cancels += 1;
                self.emit(
                    tick,
                    CellStreamingEventKind::Cancelled {
                        coord: queued.coord,
                        lod: queued.lod,
                        attempt: queued.attempt,
                        reason: CancelReason::LodChanged,
                    },
                );
            } else {
                kept.push(queued);
            }
        }
        self.queue = kept;
    }

    fn unload_outside_retain(
        &mut self,
        camera: CellCoord,
        retain: &BTreeSet<CellCoord>,
        tick: u64,
        store: &mut AssetStore,
        cache: &mut GpuAssetCache,
        frame: &mut CellStreamingTick,
    ) {
        let mut candidates: Vec<(u64, CellCoord)> = self
            .residents
            .keys()
            .filter(|coord| !retain.contains(coord) && !self.pinned.contains(coord))
            .map(|coord| (coord.chebyshev_distance(camera), *coord))
            .collect();
        candidates.sort_by(|left, right| right.0.cmp(&left.0).then_with(|| left.1.cmp(&right.1)));
        for (_, coord) in candidates {
            if frame.unloads >= self.config.max_unloads_per_tick {
                break;
            }
            self.unload(coord, UnloadReason::OutOfRetain, tick, store, cache, frame);
        }
    }

    fn enforce_resident_cap(
        &mut self,
        camera: CellCoord,
        tick: u64,
        store: &mut AssetStore,
        cache: &mut GpuAssetCache,
        frame: &mut CellStreamingTick,
    ) {
        while self.residents.len() > self.config.max_resident_cells as usize
            && frame.unloads < self.config.max_unloads_per_tick
        {
            let victim = self
                .residents
                .keys()
                .filter(|coord| !self.pinned.contains(coord))
                .map(|coord| (coord.chebyshev_distance(camera), *coord))
                .max_by(|left, right| left.0.cmp(&right.0).then_with(|| right.1.cmp(&left.1)));
            let Some((_, coord)) = victim else {
                // Only pinned residents remain; they are exempt from the cap.
                break;
            };
            self.unload(coord, UnloadReason::Capacity, tick, store, cache, frame);
        }
    }

    fn apply_lod_changes(
        &mut self,
        camera: CellCoord,
        desired: &BTreeMap<CellCoord, u32>,
        tick: u64,
        store: &mut AssetStore,
        cache: &mut GpuAssetCache,
        frame: &mut CellStreamingTick,
    ) {
        let mut changes: Vec<(u64, CellCoord, u32, u32)> = self
            .residents
            .iter()
            .filter(|(coord, _)| !self.pinned.contains(coord))
            .filter_map(|(coord, cell)| {
                let target = *desired.get(coord)?;
                (target != cell.lod).then_some((
                    coord.chebyshev_distance(camera),
                    *coord,
                    cell.lod,
                    target,
                ))
            })
            .collect();
        changes.sort_by(|left, right| left.0.cmp(&right.0).then_with(|| left.1.cmp(&right.1)));
        for (_, coord, from, to) in changes {
            if frame.unloads >= self.config.max_unloads_per_tick {
                // The old resident stays in place; the change is retried on a
                // later update.
                break;
            }
            self.counters.lod_changes += 1;
            frame.lod_changes += 1;
            self.emit(tick, CellStreamingEventKind::LodChanged { coord, from, to });
            self.unload(coord, UnloadReason::LodChanged, tick, store, cache, frame);
            self.queue.push(QueuedLoad {
                coord,
                lod: to,
                attempt: 0,
            });
        }
    }

    fn enqueue_desired(
        &mut self,
        desired: &BTreeMap<CellCoord, u32>,
        camera: CellCoord,
        tick: u64,
    ) {
        let mut queued: BTreeSet<CellCoord> = self.queue.iter().map(|entry| entry.coord).collect();
        for (coord, lod) in desired {
            if self.residents.contains_key(coord) || queued.contains(coord) {
                continue;
            }
            let attempt = match self.failures.get(coord) {
                None => 0,
                Some(record) => {
                    if record.terminal || tick < record.retry_after_tick {
                        continue;
                    }
                    record.attempts
                }
            };
            self.queue.push(QueuedLoad {
                coord: *coord,
                lod: *lod,
                attempt,
            });
            queued.insert(*coord);
        }
        self.queue.sort_by(|left, right| {
            left.coord
                .chebyshev_distance(camera)
                .cmp(&right.coord.chebyshev_distance(camera))
                .then_with(|| left.lod.cmp(&right.lod))
                .then_with(|| left.coord.cmp(&right.coord))
        });
    }

    fn load_queued(
        &mut self,
        tick: u64,
        store: &mut AssetStore,
        cache: &mut GpuAssetCache,
        frame: &mut CellStreamingTick,
    ) {
        while !self.queue.is_empty() && frame.loads_started < self.config.max_loads_per_tick {
            if self.residents.len() >= self.config.max_resident_cells as usize {
                break;
            }
            let queued = self.queue.remove(0);
            if self.residents.contains_key(&queued.coord) {
                continue;
            }
            if self
                .failures
                .get(&queued.coord)
                .is_some_and(|record| record.terminal)
            {
                continue;
            }

            frame.loads_started += 1;
            self.counters.requested += 1;
            self.emit(
                tick,
                CellStreamingEventKind::Requested {
                    coord: queued.coord,
                    lod: queued.lod,
                    attempt: queued.attempt,
                },
            );

            match self.source.load(store, queued.coord, queued.lod) {
                Ok(loaded) => match load_resident_assets(store, cache, loaded) {
                    Ok(cell) => {
                        let assets = cell.assets.len();
                        let bytes = cell.bytes();
                        let lod = cell.lod;
                        self.residents.insert(queued.coord, cell);
                        self.failures.remove(&queued.coord);
                        self.counters.completed += 1;
                        frame.loads_completed += 1;
                        self.emit(
                            tick,
                            CellStreamingEventKind::Completed {
                                coord: queued.coord,
                                lod,
                                assets,
                                bytes,
                            },
                        );
                    }
                    Err(error) => {
                        self.record_failure(queued, tick, error, frame);
                    }
                },
                Err(error) => {
                    self.record_failure(queued, tick, error, frame);
                }
            }
        }
    }

    fn record_failure(
        &mut self,
        queued: QueuedLoad,
        tick: u64,
        error: CellSourceError,
        frame: &mut CellStreamingTick,
    ) {
        self.counters.failed += 1;
        frame.loads_failed += 1;
        self.emit(
            tick,
            CellStreamingEventKind::Failed {
                coord: queued.coord,
                lod: queued.lod,
                attempt: queued.attempt,
                reason: error.to_string(),
            },
        );
        let attempts = queued.attempt.saturating_add(1);
        let retry = attempts <= self.config.retry_limit;
        let retry_at_tick = tick.saturating_add(1);
        self.failures.insert(
            queued.coord,
            FailureRecord {
                attempts,
                retry_after_tick: retry_at_tick,
                terminal: !retry,
            },
        );
        if retry {
            self.counters.retries += 1;
            self.emit(
                tick,
                CellStreamingEventKind::Retried {
                    coord: queued.coord,
                    lod: queued.lod,
                    attempt: attempts,
                    retry_at_tick,
                },
            );
        }
    }

    /// Release one resident. Returns `false` when the cell was not resident.
    fn unload(
        &mut self,
        coord: CellCoord,
        reason: UnloadReason,
        tick: u64,
        store: &mut AssetStore,
        cache: &mut GpuAssetCache,
        frame: &mut CellStreamingTick,
    ) -> bool {
        let Some(cell) = self.residents.remove(&coord) else {
            return false;
        };
        let assets = cell.assets.len();
        let (bytes, release_failures) = release_assets(store, cache, cell.assets);
        if store.release(cell.entry_handle).is_err() {
            self.counters.release_failures += 1;
        }
        self.counters.release_failures += release_failures;
        self.counters.unloads += 1;
        frame.unloads += 1;
        self.emit(
            tick,
            CellStreamingEventKind::Unloaded {
                coord,
                lod: cell.lod,
                assets,
                bytes,
                reason,
            },
        );
        true
    }

    fn emit(&mut self, tick: u64, kind: CellStreamingEventKind) {
        self.next_seq = self.next_seq.saturating_add(1);
        self.events.push_back(CellStreamingEvent {
            seq: self.next_seq,
            tick,
            kind,
        });
    }
}

fn load_resident_assets(
    store: &mut AssetStore,
    cache: &mut GpuAssetCache,
    loaded: crate::source::LoadedCell,
) -> Result<ResidentCell, CellSourceError> {
    let cell = loaded.entry_id.clone();
    let mut ids = loaded.payload.assets.clone();
    ids.sort();
    ids.dedup();
    let mut leases: Vec<AssetLease> = Vec::with_capacity(ids.len());

    for text in ids {
        let Some(id) = AssetId::new(&text).ok() else {
            rollback_assets(store, cache, &mut leases);
            let _ = store.release(loaded.entry_handle);
            return Err(CellSourceError::InvalidAsset {
                cell,
                asset: text,
                reason: "not a valid OCPK asset id".to_owned(),
            });
        };
        let handle = match store.load(&id) {
            Ok(handle) => handle,
            Err(error) => {
                rollback_assets(store, cache, &mut leases);
                let _ = store.release(loaded.entry_handle);
                if matches!(error, oncraft_asset::StoreError::UnknownAsset(_)) {
                    return Err(CellSourceError::MissingAsset { cell, asset: text });
                }
                return Err(CellSourceError::AssetLoad {
                    cell,
                    asset: text,
                    error,
                });
            }
        };
        match cache.acquire(store, &handle) {
            Ok(resident) => leases.push(AssetLease { handle, resident }),
            Err(error) => {
                let _ = store.release(handle);
                rollback_assets(store, cache, &mut leases);
                let _ = store.release(loaded.entry_handle);
                return Err(CellSourceError::Gpu {
                    cell,
                    asset: text,
                    error,
                });
            }
        }
    }

    Ok(ResidentCell {
        lod: loaded.lod,
        entry_handle: loaded.entry_handle,
        assets: leases,
    })
}

fn rollback_assets(
    store: &mut AssetStore,
    cache: &mut GpuAssetCache,
    leases: &mut Vec<AssetLease>,
) {
    let _ = release_assets(store, cache, std::mem::take(leases));
}

fn release_assets(
    store: &mut AssetStore,
    cache: &mut GpuAssetCache,
    assets: Vec<AssetLease>,
) -> (u64, u64) {
    let mut bytes = 0u64;
    let mut failures = 0u64;
    for asset in assets.into_iter().rev() {
        bytes = bytes.saturating_add(asset.bytes());
        if cache.release(asset.resident).is_err() {
            failures += 1;
        }
        if store.release(asset.handle).is_err() {
            failures += 1;
        }
    }
    (bytes, failures)
}
