//! Validated streaming configuration.

use std::fmt;

use crate::cell_id::{CellCoord, MAX_LOD};

/// Streaming policy for one [`crate::CellStreamingManager`].
///
/// The defaults mirror the headless Kotlin demo: 64 m cells, a one-cell load
/// ring, a two-cell retain ring, four loads/unloads per update and LOD bands
/// `[0, 2, 4, 8]`.
#[derive(Debug, Clone, PartialEq)]
pub struct CellStreamingConfig {
    /// World-plane size of one cell in meters.
    pub cell_size: f64,
    /// Radius of the desired set; `0` means only the camera cell.
    pub load_radius: u32,
    /// Outer radius that protects residents; must be `>= load_radius`.
    pub retain_radius: u32,
    /// Maximum load attempts issued by one `update`.
    pub max_loads_per_tick: u32,
    /// Maximum resident unloads (including LOD reloads) per `update`.
    pub max_unloads_per_tick: u32,
    /// Hard cap on resident cells. Pinned cells are exempt from the cap.
    pub max_resident_cells: u32,
    /// Strictly increasing upper distance for LOD `0`, `1`, ...
    ///
    /// The last band must cover `load_radius`. A single band `[load_radius]`
    /// makes every desired cell LOD `0`.
    pub lod_bands: Vec<u32>,
    /// Retries after the initial failed load; `0` fails permanently at once.
    pub retry_limit: u32,
    /// Optional GPU residency budget applied to the cache on the first
    /// update. `None` leaves the cache budget untouched.
    pub gpu_budget_bytes: Option<u64>,
}

impl Default for CellStreamingConfig {
    fn default() -> Self {
        Self {
            cell_size: 64.0,
            load_radius: 1,
            retain_radius: 2,
            max_loads_per_tick: 4,
            max_unloads_per_tick: 4,
            max_resident_cells: 256,
            lod_bands: vec![0, 2, 4, 8],
            retry_limit: 0,
            gpu_budget_bytes: None,
        }
    }
}

impl CellStreamingConfig {
    /// Validate every invariant. The manager calls this at construction.
    pub fn validate(&self) -> Result<(), CellStreamingConfigError> {
        if !self.cell_size.is_finite() || self.cell_size <= 0.0 {
            return Err(CellStreamingConfigError::InvalidCellSize {
                cell_size: self.cell_size,
            });
        }
        if self.retain_radius < self.load_radius {
            return Err(CellStreamingConfigError::RetainRadiusTooSmall {
                load_radius: self.load_radius,
                retain_radius: self.retain_radius,
            });
        }
        if self.max_loads_per_tick == 0 {
            return Err(CellStreamingConfigError::ZeroLoadBudget);
        }
        if self.max_unloads_per_tick == 0 {
            return Err(CellStreamingConfigError::ZeroUnloadBudget);
        }
        if self.max_resident_cells == 0 {
            return Err(CellStreamingConfigError::ZeroResidentCapacity);
        }
        if self.lod_bands.is_empty() {
            return Err(CellStreamingConfigError::EmptyLodBands);
        }
        let mut previous = None;
        for (index, band) in self.lod_bands.iter().enumerate() {
            if *band > MAX_LOD {
                return Err(CellStreamingConfigError::LodBandOutOfRange { index, band: *band });
            }
            match previous {
                Some(previous) if *band <= previous => {
                    return Err(CellStreamingConfigError::NonIncreasingLodBands {
                        index,
                        previous,
                        band: *band,
                    });
                }
                _ => {}
            }
            previous = Some(*band);
        }
        let last = *self.lod_bands.last().expect("checked non-empty");
        if last < self.load_radius {
            return Err(CellStreamingConfigError::LodBandsDoNotCoverLoadRadius {
                last_band: last,
                load_radius: self.load_radius,
            });
        }
        if self.gpu_budget_bytes.is_some_and(|budget| budget == 0) {
            return Err(CellStreamingConfigError::ZeroGpuBudget);
        }
        Ok(())
    }

    /// Target LOD for a Chebyshev distance from the camera cell.
    ///
    /// The first band whose upper bound covers the distance wins, so
    /// `[0, 2, 4]` maps distances `0`, `1..=2`, `3..=4` to LOD `0`, `1`, `2`.
    /// Callers only pass distances inside the load radius, which validation
    /// guarantees is covered by the last band.
    pub fn lod_for_distance(&self, distance: u64) -> u32 {
        for (index, band) in self.lod_bands.iter().enumerate() {
            if distance <= u64::from(*band) {
                return index as u32;
            }
        }
        (self.lod_bands.len() - 1) as u32
    }

    /// Convert a world-plane position to the owning cell.
    pub fn cell_at(&self, position: [f64; 2]) -> Option<CellCoord> {
        CellCoord::from_world(position, self.cell_size)
    }
}

/// Invalid streaming configuration.
#[derive(Debug, Clone, PartialEq)]
pub enum CellStreamingConfigError {
    InvalidCellSize {
        cell_size: f64,
    },
    RetainRadiusTooSmall {
        load_radius: u32,
        retain_radius: u32,
    },
    ZeroLoadBudget,
    ZeroUnloadBudget,
    ZeroResidentCapacity,
    EmptyLodBands,
    NonIncreasingLodBands {
        index: usize,
        previous: u32,
        band: u32,
    },
    LodBandOutOfRange {
        index: usize,
        band: u32,
    },
    LodBandsDoNotCoverLoadRadius {
        last_band: u32,
        load_radius: u32,
    },
    ZeroGpuBudget,
}

impl fmt::Display for CellStreamingConfigError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::InvalidCellSize { cell_size } => {
                write!(
                    formatter,
                    "cell size must be finite and positive, got {cell_size}"
                )
            }
            Self::RetainRadiusTooSmall {
                load_radius,
                retain_radius,
            } => write!(
                formatter,
                "retain radius {retain_radius} is smaller than load radius {load_radius}"
            ),
            Self::ZeroLoadBudget => write!(formatter, "max_loads_per_tick must be at least 1"),
            Self::ZeroUnloadBudget => write!(formatter, "max_unloads_per_tick must be at least 1"),
            Self::ZeroResidentCapacity => {
                write!(formatter, "max_resident_cells must be at least 1")
            }
            Self::EmptyLodBands => write!(formatter, "lod_bands must not be empty"),
            Self::NonIncreasingLodBands {
                index,
                previous,
                band,
            } => write!(
                formatter,
                "lod_bands[{index}] = {band} must be greater than the previous band {previous}"
            ),
            Self::LodBandOutOfRange { index, band } => write!(
                formatter,
                "lod_bands[{index}] = {band} is above the v1 maximum {MAX_LOD}"
            ),
            Self::LodBandsDoNotCoverLoadRadius {
                last_band,
                load_radius,
            } => write!(
                formatter,
                "lod_bands end at {last_band}, which does not cover load radius {load_radius}"
            ),
            Self::ZeroGpuBudget => write!(formatter, "gpu_budget_bytes must be positive"),
        }
    }
}

impl std::error::Error for CellStreamingConfigError {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_config_is_valid_and_maps_lod() {
        let config = CellStreamingConfig::default();
        config.validate().unwrap();
        assert_eq!(0, config.lod_for_distance(0));
        assert_eq!(1, config.lod_for_distance(1));
        assert_eq!(1, config.lod_for_distance(2));
        assert_eq!(2, config.lod_for_distance(3));
    }

    #[test]
    fn validation_rejects_bad_radii_budgets_and_bands() {
        let cases = [
            CellStreamingConfig {
                cell_size: 0.0,
                ..CellStreamingConfig::default()
            },
            CellStreamingConfig {
                retain_radius: 0,
                load_radius: 1,
                ..CellStreamingConfig::default()
            },
            CellStreamingConfig {
                max_loads_per_tick: 0,
                ..CellStreamingConfig::default()
            },
            CellStreamingConfig {
                max_unloads_per_tick: 0,
                ..CellStreamingConfig::default()
            },
            CellStreamingConfig {
                max_resident_cells: 0,
                ..CellStreamingConfig::default()
            },
            CellStreamingConfig {
                lod_bands: Vec::new(),
                ..CellStreamingConfig::default()
            },
            CellStreamingConfig {
                lod_bands: vec![0, 0],
                ..CellStreamingConfig::default()
            },
            CellStreamingConfig {
                lod_bands: vec![0, 2],
                load_radius: 3,
                retain_radius: 4,
                ..CellStreamingConfig::default()
            },
            CellStreamingConfig {
                gpu_budget_bytes: Some(0),
                ..CellStreamingConfig::default()
            },
        ];
        for config in cases {
            assert!(config.validate().is_err(), "{config:?}");
        }
    }

    #[test]
    fn config_converts_world_positions_with_floor_semantics() {
        let config = CellStreamingConfig {
            cell_size: 10.0,
            ..CellStreamingConfig::default()
        };
        assert_eq!(Some(CellCoord::new(-1, 0)), config.cell_at([-0.1, 0.0]));
    }
}
