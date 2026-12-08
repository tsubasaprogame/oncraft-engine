//! Settings for the opt-in HDR post chain.
//!
//! The default sRGB path never constructs or reads these settings. Only the
//! HDR methods (`render_with_pbr_hdr*`) pass [`HdrPostSettings`] into the frame
//! executor, which selects the HDR graph:
//!
//! `hdr-color` → SSAO → bloom → ACES tonemap → overlay.
//!
//! Every field has a safe default. Setting `enabled = false` on a stage skips
//! its passes entirely, which keeps A/B probes and the previous HDR look
//! available without rebuilding the render graph.

use crate::bloom::BloomSettings;
use crate::ssao::SsaoSettings;

/// Exposure, SSAO and bloom for one HDR frame.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct HdrPostSettings {
    /// Exposure applied before the ACES curve. Clamped to `0..=64`.
    pub exposure: f32,
    /// Depth-based ambient occlusion applied to the HDR colour.
    pub ssao: SsaoSettings,
    /// Threshold + mip-chain bloom added to the HDR colour.
    pub bloom: BloomSettings,
}

impl Default for HdrPostSettings {
    fn default() -> Self {
        Self {
            exposure: 1.0,
            ssao: SsaoSettings::default(),
            bloom: BloomSettings::default(),
        }
    }
}
