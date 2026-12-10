//! Cell entry loading and payload validation over an [`AssetStore`].
//!
//! [`OcpkCellSource`] is stateless and caller-driven: it formats the canonical
//! `cell/<x>/<z>/lod<lod>` id, loads that entry, parses [`CellPayload`] v1 and
//! checks that the payload matches the requested coordinate/LOD. It keeps the
//! entry handle alive in [`LoadedCell`] so the caller owns the payload lifetime
//! and can release it after the cell leaves the resident set.
//!
//! No GPU work happens here. [`crate::CellStreamingManager`] uses this source
//! and then acquires GPU leases through
//! [`oncraft_render_assets::GpuAssetCache`].

use std::fmt;

use oncraft_asset::{AssetHandle, AssetId, AssetStore, StoreError};
use oncraft_render_assets::GpuResidencyError;

use crate::cell_id::{CellCoord, CellEntryId};
use crate::payload::{CellPayload, CellPayloadError};

/// A loaded, validated cell payload and the entry handle that owns its bytes.
#[derive(Debug)]
pub struct LoadedCell {
    pub coord: CellCoord,
    pub lod: u32,
    /// Canonical OCPK entry id, e.g. `cell/-1/2/lod0`.
    pub entry_id: String,
    /// Strong handle to the cell JSON entry; release it when the cell unloads.
    pub entry_handle: AssetHandle,
    pub payload: CellPayload,
    /// Size of the OCPK entry payload in bytes.
    pub payload_bytes: u64,
}

impl LoadedCell {
    /// Unique, sorted asset ids referenced by the payload.
    pub fn asset_ids(&self) -> Vec<AssetId> {
        let mut ids: Vec<AssetId> = self
            .payload
            .assets
            .iter()
            .map(|text| AssetId::new(text).expect("payload validation checked asset ids"))
            .collect();
        ids.sort();
        ids.dedup();
        ids
    }
}

/// Stateless reader for v1 cell payloads in an OCPK [`AssetStore`].
#[derive(Debug, Clone, Copy, Default)]
pub struct OcpkCellSource;

impl OcpkCellSource {
    pub const fn new() -> Self {
        Self
    }

    /// Load and validate one cell entry.
    ///
    /// The returned [`LoadedCell`] owns a store handle. Every error path
    /// releases the handle it took, so a failed load never leaks a store
    /// reference.
    pub fn load(
        &self,
        store: &mut AssetStore,
        coord: CellCoord,
        lod: u32,
    ) -> Result<LoadedCell, CellSourceError> {
        let entry_id = CellEntryId::format_checked(coord, lod)
            .map_err(|error| CellSourceError::InvalidEntryId(error.to_string()))?;
        if store.entry(&entry_id).is_none() {
            return Err(CellSourceError::MissingEntry { id: entry_id });
        }
        let asset_id = AssetId::new(&entry_id)
            .map_err(|error| CellSourceError::InvalidEntryId(error.to_string()))?;
        let handle = store
            .load(&asset_id)
            .map_err(|error| CellSourceError::EntryLoad {
                id: entry_id.clone(),
                error,
            })?;

        let (payload, payload_bytes) = {
            let bytes = match store.get_bytes(handle.clone()) {
                Ok(bytes) => bytes,
                Err(error) => {
                    let _ = store.release(handle);
                    return Err(CellSourceError::EntryRead {
                        id: entry_id,
                        error,
                    });
                }
            };
            let byte_length = u64::try_from(bytes.len()).unwrap_or(u64::MAX);
            match CellPayload::from_slice(bytes) {
                Ok(payload) => (payload, byte_length),
                Err(error) => {
                    let _ = store.release(handle);
                    return Err(CellSourceError::MalformedPayload {
                        id: entry_id,
                        error,
                    });
                }
            }
        };
        if let Err(error) = payload.validate_for(coord, lod) {
            let _ = store.release(handle);
            return Err(CellSourceError::PayloadMismatch {
                id: entry_id,
                error,
            });
        }
        Ok(LoadedCell {
            coord,
            lod,
            entry_id,
            entry_handle: handle,
            payload,
            payload_bytes,
        })
    }
}

/// Error loading a cell entry or its payload.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum CellSourceError {
    /// The id could not be formatted (LOD above `Int.MAX_VALUE`).
    InvalidEntryId(String),
    /// The pack has no entry for the canonical id.
    MissingEntry { id: String },
    /// The store could not load the entry.
    EntryLoad { id: String, error: StoreError },
    /// The entry payload could not be read after loading.
    EntryRead { id: String, error: StoreError },
    /// The entry is not a valid cell payload v1.
    MalformedPayload { id: String, error: CellPayloadError },
    /// The payload coordinate/LOD does not match the entry id.
    PayloadMismatch { id: String, error: CellPayloadError },
    /// An asset id inside the payload is invalid.
    InvalidAsset {
        cell: String,
        asset: String,
        reason: String,
    },
    /// The pack has no entry for an asset referenced by the payload.
    MissingAsset { cell: String, asset: String },
    /// The store could not load an asset referenced by the payload.
    AssetLoad {
        cell: String,
        asset: String,
        error: StoreError,
    },
    /// The GPU cache could not acquire an asset referenced by the payload.
    Gpu {
        cell: String,
        asset: String,
        error: GpuResidencyError,
    },
}

impl fmt::Display for CellSourceError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::InvalidEntryId(reason) => write!(formatter, "invalid cell entry id: {reason}"),
            Self::MissingEntry { id } => write!(formatter, "missing cell entry '{id}'"),
            Self::EntryLoad { id, error } => {
                write!(formatter, "cannot load cell entry '{id}': {error}")
            }
            Self::EntryRead { id, error } => {
                write!(formatter, "cannot read cell entry '{id}': {error}")
            }
            Self::MalformedPayload { id, error } => {
                write!(formatter, "malformed cell payload '{id}': {error}")
            }
            Self::PayloadMismatch { id, error } => {
                write!(
                    formatter,
                    "cell payload '{id}' does not match the request: {error}"
                )
            }
            Self::InvalidAsset {
                cell,
                asset,
                reason,
            } => write!(
                formatter,
                "cell '{cell}' references invalid asset id '{asset}': {reason}"
            ),
            Self::MissingAsset { cell, asset } => {
                write!(
                    formatter,
                    "cell '{cell}' references missing asset '{asset}'"
                )
            }
            Self::AssetLoad { cell, asset, error } => write!(
                formatter,
                "cell '{cell}' asset '{asset}' cannot be loaded: {error}"
            ),
            Self::Gpu { cell, asset, error } => write!(
                formatter,
                "cell '{cell}' asset '{asset}' cannot be acquired on the GPU: {error}"
            ),
        }
    }
}

impl std::error::Error for CellSourceError {}
