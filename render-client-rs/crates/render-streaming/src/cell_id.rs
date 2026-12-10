//! Cell coordinates and the canonical OCPK cell entry id.
//!
//! The Rust side mirrors the Kotlin `:world-streaming-ocpk` convention v1:
//!
//! ```text
//! cell/<x>/<z>/lod<lod>
//! ```
//!
//! Coordinates are decimal `i64` values and LOD is a non-negative decimal
//! integer that fits a Kotlin `Int`. Only `0` may start with a zero, negative
//! values use exactly one leading `-`, and `-0` is not canonical. The id is
//! ASCII, so OCPK's unsigned UTF-8 byte order is also the natural id order.

use std::fmt;

/// Maximum LOD accepted by the v1 convention (Kotlin `Int.MAX_VALUE`).
pub const MAX_LOD: u32 = i32::MAX as u32;

/// A cell on the horizontal world plane.
///
/// Natural order is `x` ascending, then `z` ascending, matching the Kotlin
/// `CellCoord` and the deterministic tiebreak used by streaming decisions.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Default)]
pub struct CellCoord {
    pub x: i64,
    pub z: i64,
}

impl CellCoord {
    pub const fn new(x: i64, z: i64) -> Self {
        Self { x, z }
    }

    /// Convert a world-plane position in meters to a cell using floor
    /// semantics (`-0.1` with a 10 m cell is cell `-1`).
    ///
    /// Returns `None` for non-finite positions or values outside `i64`.
    pub fn from_world(position: [f64; 2], cell_size: f64) -> Option<Self> {
        if !cell_size.is_finite() || cell_size <= 0.0 {
            return None;
        }
        let fx = (position[0] / cell_size).floor();
        let fz = (position[1] / cell_size).floor();
        if !fx.is_finite() || !fz.is_finite() {
            return None;
        }
        if fx < i64::MIN as f64 || fx > i64::MAX as f64 {
            return None;
        }
        if fz < i64::MIN as f64 || fz > i64::MAX as f64 {
            return None;
        }
        Some(Self::new(fx as i64, fz as i64))
    }

    /// Chebyshev (king-move) distance, saturated at `u64::MAX` so that
    /// extreme coordinates cannot overflow.
    pub fn chebyshev_distance(self, other: Self) -> u64 {
        let dx = (i128::from(self.x) - i128::from(other.x)).unsigned_abs();
        let dz = (i128::from(self.z) - i128::from(other.z)).unsigned_abs();
        let distance = dx.max(dz);
        u64::try_from(distance).unwrap_or(u64::MAX)
    }

    /// All cells within `radius` Chebyshev steps, including the centre,
    /// sorted by [`CellCoord`] order.
    ///
    /// Cells whose coordinates would overflow `i64` are skipped. A radius
    /// this large cannot be described by a realistic config; the guard keeps
    /// the helper total instead of panicking.
    pub fn disk(self, radius: u32) -> Vec<Self> {
        let radius = i64::from(radius);
        let mut cells = Vec::new();
        for dz in -radius..=radius {
            let Some(z) = self.z.checked_add(dz) else {
                continue;
            };
            for dx in -radius..=radius {
                let Some(x) = self.x.checked_add(dx) else {
                    continue;
                };
                cells.push(Self::new(x, z));
            }
        }
        cells.sort_unstable();
        cells
    }

    /// Canonical entry id for this cell at `lod`.
    pub fn entry_id(self, lod: u32) -> String {
        CellEntryId::format(self, lod)
    }

    /// Parse a canonical `cell/<x>/<z>/lod<lod>` id.
    pub fn from_entry_id(id: &str) -> Option<(Self, u32)> {
        CellEntryId::parse(id).map(|reference| (reference.coord, reference.lod))
    }
}

impl fmt::Display for CellCoord {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(formatter, "({}, {})", self.x, self.z)
    }
}

/// A parsed cell entry id.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct CellEntryRef {
    pub coord: CellCoord,
    pub lod: u32,
}

/// Error raised when a string is not a canonical v1 cell entry id.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CellEntryIdError {
    id: String,
    reason: &'static str,
}

impl CellEntryIdError {
    fn new(id: &str, reason: &'static str) -> Self {
        Self {
            id: id.to_owned(),
            reason,
        }
    }

    pub fn reason(&self) -> &'static str {
        self.reason
    }
}

impl fmt::Display for CellEntryIdError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            formatter,
            "invalid cell entry id '{}': {}",
            self.id, self.reason
        )
    }
}

impl std::error::Error for CellEntryIdError {}

/// Namespace for formatting and parsing the canonical v1 cell entry id.
pub struct CellEntryId;

impl CellEntryId {
    /// Fixed first path segment.
    pub const PREFIX: &'static str = "cell";

    /// Format `coord` and `lod` as `cell/<x>/<z>/lod<lod>`.
    ///
    /// Panics only for a LOD above [`MAX_LOD`], which config validation
    /// already rejects; use [`CellEntryId::format_checked`] when the value is
    /// not known to be valid.
    pub fn format(coord: CellCoord, lod: u32) -> String {
        assert!(
            lod <= MAX_LOD,
            "cell LOD {lod} exceeds the v1 maximum {MAX_LOD}"
        );
        format!("{}/{}/{}/lod{}", Self::PREFIX, coord.x, coord.z, lod)
    }

    /// Validating variant of [`CellEntryId::format`].
    pub fn format_checked(coord: CellCoord, lod: u32) -> Result<String, CellEntryIdError> {
        if lod > MAX_LOD {
            return Err(CellEntryIdError::new(
                &format!("lod{lod}"),
                "LOD is above Int.MAX_VALUE",
            ));
        }
        Ok(Self::format(coord, lod))
    }

    /// Parse an id, returning `None` when it is not canonical.
    pub fn parse(id: &str) -> Option<CellEntryRef> {
        let mut parts = id.split('/');
        let prefix = parts.next()?;
        let x_text = parts.next()?;
        let z_text = parts.next()?;
        let lod_text = parts.next()?;
        if parts.next().is_some() || prefix != Self::PREFIX {
            return None;
        }
        let x = parse_canonical_i64(x_text)?;
        let z = parse_canonical_i64(z_text)?;
        let lod_text = lod_text.strip_prefix("lod")?;
        let lod = parse_canonical_u32(lod_text)?;
        if lod > MAX_LOD {
            return None;
        }
        Some(CellEntryRef {
            coord: CellCoord::new(x, z),
            lod,
        })
    }

    /// Parse an id or describe why it is invalid.
    pub fn require_parse(id: &str) -> Result<CellEntryRef, CellEntryIdError> {
        Self::parse(id)
            .ok_or_else(|| CellEntryIdError::new(id, "not a canonical cell/<x>/<z>/lod<lod> id"))
    }

    pub fn is_valid(id: &str) -> bool {
        Self::parse(id).is_some()
    }
}

fn parse_canonical_i64(text: &str) -> Option<i64> {
    if !is_canonical_signed_integer(text) {
        return None;
    }
    text.parse::<i64>().ok()
}

fn parse_canonical_u32(text: &str) -> Option<u32> {
    if !is_canonical_unsigned_integer(text) {
        return None;
    }
    text.parse::<u32>().ok()
}

fn is_canonical_signed_integer(text: &str) -> bool {
    let digits = text.strip_prefix('-').unwrap_or(text);
    if !is_canonical_unsigned_integer(digits) {
        return false;
    }
    // `-0` is a second spelling of zero and is not canonical.
    text != "-0"
}

fn is_canonical_unsigned_integer(text: &str) -> bool {
    match text.as_bytes() {
        [b'0'] => true,
        [first, rest @ ..] if *first >= b'1' && *first <= b'9' => {
            rest.iter().all(u8::is_ascii_digit)
        }
        _ => false,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formats_and_parses_canonical_ids() {
        let cases = [
            (CellCoord::new(0, 0), 0, "cell/0/0/lod0"),
            (CellCoord::new(-1, -2), 0, "cell/-1/-2/lod0"),
            (CellCoord::new(12, -4), 1, "cell/12/-4/lod1"),
            (
                CellCoord::new(i64::MIN, i64::MAX),
                MAX_LOD,
                "cell/-9223372036854775808/9223372036854775807/lod2147483647",
            ),
        ];
        for (coord, lod, text) in cases {
            assert_eq!(text, CellEntryId::format(coord, lod));
            assert_eq!(Some(CellEntryRef { coord, lod }), CellEntryId::parse(text));
            assert_eq!(Some((coord, lod)), CellCoord::from_entry_id(text));
        }
    }

    #[test]
    fn rejects_non_canonical_and_malformed_ids() {
        let invalid = [
            "",
            "cell",
            "cell/0/0",
            "cell/0/0/lod0/extra",
            "Cell/0/0/lod0",
            "cell/0/0/LOD0",
            "cell/0/0/lod",
            "cell/0/0/lod01",
            "cell/0/0/lod-1",
            "cell/01/0/lod0",
            "cell/+1/0/lod0",
            "cell/-0/0/lod0",
            "cell/0/-01/lod0",
            "cell/ 1/0/lod0",
            "cell/1/0/lod2147483648",
            "cell/9223372036854775808/0/lod0",
            "cell/0/-9223372036854775809/lod0",
        ];
        for id in invalid {
            assert_eq!(None, CellEntryId::parse(id), "{id}");
            assert!(!CellEntryId::is_valid(id), "{id}");
            assert!(CellEntryId::require_parse(id).is_err(), "{id}");
        }
    }

    #[test]
    fn disk_is_sorted_and_uses_chebyshev_distance() {
        let centre = CellCoord::new(0, 0);
        let cells = centre.disk(1);
        assert_eq!(9, cells.len());
        assert!(cells.windows(2).all(|pair| pair[0] < pair[1]));
        assert!(cells.contains(&CellCoord::new(-1, -1)));
        assert_eq!(1, CellCoord::new(-1, -1).chebyshev_distance(centre));
    }

    #[test]
    fn world_to_cell_uses_floor_and_rejects_non_finite() {
        assert_eq!(
            Some(CellCoord::new(18, -8)),
            CellCoord::from_world([1200.0, -480.0], 64.0)
        );
        assert_eq!(
            Some(CellCoord::new(-1, 0)),
            CellCoord::from_world([-0.1, 9.999], 10.0)
        );
        assert_eq!(
            Some(CellCoord::new(-1, 0)),
            CellCoord::from_world([-10.0, 0.0], 10.0)
        );
        assert_eq!(None, CellCoord::from_world([f64::NAN, 0.0], 10.0));
        assert_eq!(None, CellCoord::from_world([0.0, 0.0], 0.0));
    }

    #[test]
    fn extreme_distance_saturates_without_overflow() {
        let distance = CellCoord::new(i64::MIN, i64::MIN)
            .chebyshev_distance(CellCoord::new(i64::MAX, i64::MAX));
        assert_eq!(u64::MAX, distance);
    }
}
