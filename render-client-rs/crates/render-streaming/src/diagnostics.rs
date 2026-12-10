//! Stable diagnostics: events, counters, per-tick outcome and checksums.
//!
//! Everything here is deterministic. Sequence numbers never rewind, the event
//! queue is FIFO, and the counters only depend on the call sequence — no wall
//! clock, RNG or hash iteration order.

use std::fmt;

use oncraft_render_assets::ResidencyStats;

use crate::cell_id::CellCoord;

/// Why a queued load was dropped before it was attempted.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CancelReason {
    /// The cell left the retain region.
    OutOfRetain,
    /// The desired LOD changed while the load was queued.
    LodChanged,
    /// An explicit shutdown dropped the queued load.
    Shutdown,
}

impl fmt::Display for CancelReason {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::OutOfRetain => formatter.write_str("out-of-retain"),
            Self::LodChanged => formatter.write_str("lod-changed"),
            Self::Shutdown => formatter.write_str("shutdown"),
        }
    }
}

/// Why a resident cell was released.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UnloadReason {
    /// The cell left the retain region.
    OutOfRetain,
    /// The resident LOD changed and the cell is being reloaded.
    LodChanged,
    /// `max_resident_cells` was exceeded.
    Capacity,
    /// Explicit shutdown or unload-all.
    Shutdown,
}

impl fmt::Display for UnloadReason {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::OutOfRetain => formatter.write_str("out-of-retain"),
            Self::LodChanged => formatter.write_str("lod-changed"),
            Self::Capacity => formatter.write_str("capacity"),
            Self::Shutdown => formatter.write_str("shutdown"),
        }
    }
}

/// One streaming event payload.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum CellStreamingEventKind {
    /// A load attempt started.
    Requested {
        coord: CellCoord,
        lod: u32,
        attempt: u32,
    },
    /// A cell became resident with its GPU leases.
    Completed {
        coord: CellCoord,
        lod: u32,
        assets: usize,
        bytes: u64,
    },
    /// A load attempt failed; the cell may be retried.
    Failed {
        coord: CellCoord,
        lod: u32,
        attempt: u32,
        reason: String,
    },
    /// A failed cell was scheduled for another attempt.
    Retried {
        coord: CellCoord,
        lod: u32,
        attempt: u32,
        retry_at_tick: u64,
    },
    /// A queued load was dropped before it was attempted.
    Cancelled {
        coord: CellCoord,
        lod: u32,
        attempt: u32,
        reason: CancelReason,
    },
    /// A resident cell released its leases and handles.
    Unloaded {
        coord: CellCoord,
        lod: u32,
        assets: usize,
        bytes: u64,
        reason: UnloadReason,
    },
    /// A resident cell's target LOD changed; it is reloaded at the new LOD.
    LodChanged {
        coord: CellCoord,
        from: u32,
        to: u32,
    },
    /// A cell was pinned.
    Pinned { coord: CellCoord },
    /// A cell was unpinned.
    Unpinned { coord: CellCoord },
}

/// Event with a monotonically increasing sequence number and the caller tick.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CellStreamingEvent {
    pub seq: u64,
    pub tick: u64,
    pub kind: CellStreamingEventKind,
}

impl fmt::Display for CellStreamingEventKind {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            CellStreamingEventKind::Requested {
                coord,
                lod,
                attempt,
            } => write!(
                formatter,
                "requested cell={coord} lod={lod} attempt={attempt}"
            ),
            CellStreamingEventKind::Completed {
                coord,
                lod,
                assets,
                bytes,
            } => write!(
                formatter,
                "completed cell={coord} lod={lod} assets={assets} bytes={bytes}"
            ),
            CellStreamingEventKind::Failed {
                coord,
                lod,
                attempt,
                reason,
            } => write!(
                formatter,
                "failed cell={coord} lod={lod} attempt={attempt} reason={reason}"
            ),
            CellStreamingEventKind::Retried {
                coord,
                lod,
                attempt,
                retry_at_tick,
            } => write!(
                formatter,
                "retried cell={coord} lod={lod} attempt={attempt} at_tick={retry_at_tick}"
            ),
            CellStreamingEventKind::Cancelled {
                coord,
                lod,
                attempt,
                reason,
            } => write!(
                formatter,
                "cancelled cell={coord} lod={lod} attempt={attempt} reason={reason}"
            ),
            CellStreamingEventKind::Unloaded {
                coord,
                lod,
                assets,
                bytes,
                reason,
            } => write!(
                formatter,
                "unloaded cell={coord} lod={lod} assets={assets} bytes={bytes} reason={reason}"
            ),
            CellStreamingEventKind::LodChanged { coord, from, to } => {
                write!(formatter, "lod-changed cell={coord} from={from} to={to}")
            }
            CellStreamingEventKind::Pinned { coord } => write!(formatter, "pinned cell={coord}"),
            CellStreamingEventKind::Unpinned { coord } => {
                write!(formatter, "unpinned cell={coord}")
            }
        }
    }
}

impl fmt::Display for CellStreamingEvent {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            formatter,
            "seq={} tick={} {}",
            self.seq, self.tick, self.kind
        )
    }
}

/// Result of one `update` call.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct CellStreamingTick {
    pub tick: u64,
    pub camera: CellCoord,
    /// Attempts issued this update (successes + failures).
    pub loads_started: u32,
    pub loads_completed: u32,
    pub loads_failed: u32,
    /// Cells released this update, including LOD reloads.
    pub unloads: u32,
    pub cancels: u32,
    pub lod_changes: u32,
    pub resident_cells: usize,
    pub queued_loads: usize,
}

/// Stable diagnostic snapshot. All lists are sorted by [`CellCoord`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CellStreamingStats {
    pub tick: u64,
    pub resident_cells: usize,
    /// Desired cells waiting for a load attempt ("loading" in the caller's
    /// synchronous model). Failed cells waiting for a retry are included.
    pub loading_cells: usize,
    pub pinned_cells: usize,
    /// Live GPU leases across all residents (one per unique asset id).
    pub acquired_assets: usize,
    /// GPU bytes accounted by those live leases.
    pub acquired_asset_bytes: u64,
    /// Cumulative cells that entered a terminal failure state.
    pub failed_cells: usize,
    pub loads_requested: u64,
    pub loads_completed: u64,
    pub loads_failed: u64,
    pub load_retries: u64,
    pub load_cancels: u64,
    pub unloads: u64,
    pub lod_changes: u64,
    pub pins: u64,
    pub unpins: u64,
    /// Release calls that hit a stale/retired entry during unload.
    pub release_failures: u64,
    pub last_tick_loads: u32,
    pub last_tick_unloads: u32,
    pub max_loads_per_tick: u32,
    pub max_unloads_per_tick: u32,
    pub max_resident_cells: u32,
    pub gpu_budget_bytes: Option<u64>,
    /// `GpuAssetCache::stats()` observed at the end of the last update.
    pub cache: ResidencyStats,
}

impl CellStreamingStats {
    /// Whether the cache holds more bytes than the configured GPU budget.
    ///
    /// Leases pin resources, so the cache cannot evict them and the resident
    /// set may legitimately exceed the budget; this flag makes that visible.
    pub fn over_budget(&self) -> bool {
        self.gpu_budget_bytes
            .is_some_and(|budget| self.cache.resident_bytes > budget)
    }

    /// Stable single-line layout for logs and tests, not a machine format.
    pub fn to_text(&self) -> String {
        format!(
            "tick={} resident={} loading={} pinned={} acquired_assets={} acquired_bytes={} failed={} \
requested={} completed={} failed_loads={} retried={} cancelled={} unloaded={} lod_changed={} \
pinned_events={} unpinned_events={} release_failures={} last_loads={} last_unloads={} \
budgets=({},{},{}) gpu_budget={} gpu_entries={} gpu_bytes={} gpu_leases={} over_budget={}",
            self.tick,
            self.resident_cells,
            self.loading_cells,
            self.pinned_cells,
            self.acquired_assets,
            self.acquired_asset_bytes,
            self.failed_cells,
            self.loads_requested,
            self.loads_completed,
            self.loads_failed,
            self.load_retries,
            self.load_cancels,
            self.unloads,
            self.lod_changes,
            self.pins,
            self.unpins,
            self.release_failures,
            self.last_tick_loads,
            self.last_tick_unloads,
            self.max_loads_per_tick,
            self.max_unloads_per_tick,
            self.max_resident_cells,
            self.gpu_budget_bytes
                .map_or_else(|| "none".to_owned(), |value| value.to_string()),
            self.cache.entries,
            self.cache.resident_bytes,
            self.cache.leases,
            self.over_budget(),
        )
    }
}

/// FNV-1a over the display form of every event, in FIFO order.
pub fn event_checksum(events: &[CellStreamingEvent]) -> u64 {
    let mut hash = FNV_OFFSET;
    for event in events {
        hash = fnv_update(hash, event.to_string().as_bytes());
        hash = fnv_update(hash, b"\n");
    }
    hash
}

/// FNV-1a over `(x, z, lod)` of a sorted resident list.
pub fn resident_checksum(cells: &[(CellCoord, u32)]) -> u64 {
    let mut hash = FNV_OFFSET;
    for (coord, lod) in cells {
        hash = fnv_update(hash, coord.x.to_string().as_bytes());
        hash = fnv_update(hash, b",");
        hash = fnv_update(hash, coord.z.to_string().as_bytes());
        hash = fnv_update(hash, b",");
        hash = fnv_update(hash, lod.to_string().as_bytes());
        hash = fnv_update(hash, b"\n");
    }
    hash
}

const FNV_OFFSET: u64 = 0xcbf2_9ce4_8422_2325;
const FNV_PRIME: u64 = 0x0000_0100_0000_01b3;

fn fnv_update(mut hash: u64, bytes: &[u8]) -> u64 {
    for byte in bytes {
        hash ^= u64::from(*byte);
        hash = hash.wrapping_mul(FNV_PRIME);
    }
    hash
}
