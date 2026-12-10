//! Rust-side bridge between OCPK cell packs and GPU residency.
//!
//! This crate is the render-side layer after the Kotlin `:world-streaming-ocpk`
//! adapter. It reads the same `cell/<x>/<z>/lod<lod>` OCPK entries and
//! `CellPayload` JSON v1, then acquires the referenced assets through
//! [`oncraft_render_assets::GpuAssetCache`]. A cell holds those GPU leases while
//! it is resident and releases them when it unloads.
//!
//! ```no_run
//! # fn main() -> Result<(), Box<dyn std::error::Error>> {
//! use oncraft_render_streaming::{CellCoord, CellStreamingConfig, CellStreamingManager};
//!
//! let mut store = oncraft_asset::AssetStore::open_file(std::path::Path::new("cells.ocpk"))?;
//! # let instance = wgpu::Instance::default();
//! # let adapter = pollster::block_on(instance.request_adapter(&Default::default()))?;
//! # let (device, queue) = pollster::block_on(adapter.request_device(&Default::default()))?;
//! let mut cache = oncraft_render_assets::GpuAssetCache::new(&device, &queue, 64 << 20);
//!
//! let mut manager = CellStreamingManager::new(CellStreamingConfig::default())?;
//! manager.update_cell(CellCoord::new(0, 0), 1, &mut store, &mut cache)?;
//! for event in manager.drain_events() {
//!     println!("{event}");
//! }
//! manager.shutdown(2, &mut store, &mut cache);
//! # Ok(())
//! # }
//! ```
//!
//! No renderer integration, terrain synthesis, async IO, threads, wall clock or
//! RNG is involved. The caller owns file IO, the GPU device and the tick.
//!
//! See `docs/RENDER-STREAMING.md`.

#![forbid(unsafe_code)]

pub mod cell_id;
pub mod cli;
pub mod config;
pub mod diagnostics;
pub mod manager;
pub mod payload;
pub mod source;

pub use cell_id::{CellCoord, CellEntryId, CellEntryIdError, CellEntryRef, MAX_LOD};
pub use cli::{run_cli, CliOptions, USAGE as CLI_USAGE};
pub use config::{CellStreamingConfig, CellStreamingConfigError};
pub use diagnostics::{
    event_checksum, resident_checksum, CancelReason, CellStreamingEvent, CellStreamingEventKind,
    CellStreamingStats, CellStreamingTick, UnloadReason,
};
pub use manager::{CellStreamingError, CellStreamingManager, CellStreamingShutdown};
pub use payload::{
    validate_canonical_base64, CellPayload, CellPayloadError, CELL_PAYLOAD_FORMAT,
    CELL_PAYLOAD_VERSION,
};
pub use source::{CellSourceError, LoadedCell, OcpkCellSource};
