//! `CellPayload` JSON v1 and its byte-level validation.
//!
//! The document stored under `cell/<x>/<z>/lod<lod>` is the same one the Kotlin
//! `:world-streaming-ocpk` module writes:
//!
//! ```json
//! {
//!   "format": "oncraft-cell-payload",
//!   "version": 1,
//!   "cellX": -1,
//!   "cellZ": 2,
//!   "lod": 1,
//!   "assets": ["textures/checker"],
//!   "bytes": "AQID",
//!   "metadata": {"source": "demo"}
//! }
//! ```
//!
//! Required fields cannot be omitted or the wrong JSON type; coordinates must
//! be integral `i64`, LOD must be a non-negative Kotlin `Int`, asset ids must
//! be non-blank OCPK ids, `bytes` must be canonical Base64 and `metadata` must
//! be a string map. Unknown fields are ignored, matching the Kotlin reader.

use std::collections::BTreeMap;
use std::fmt;

use oncraft_asset::AssetId;
use serde::{Deserialize, Serialize};

use crate::cell_id::{CellCoord, MAX_LOD};

/// Required `format` value.
pub const CELL_PAYLOAD_FORMAT: &str = "oncraft-cell-payload";
/// Required `version` value.
pub const CELL_PAYLOAD_VERSION: u32 = 1;

/// Deterministic cell payload v1.
///
/// Field declaration order is the canonical writer order. `metadata` is a
/// [`BTreeMap`], so serialization sorts keys exactly like the Kotlin writer.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CellPayload {
    pub format: String,
    pub version: u32,
    #[serde(rename = "cellX")]
    pub cell_x: i64,
    #[serde(rename = "cellZ")]
    pub cell_z: i64,
    pub lod: u32,
    pub assets: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub bytes: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub metadata: Option<BTreeMap<String, String>>,
}

impl CellPayload {
    /// Build a payload for `coord`/`lod` with the mandatory v1 markers.
    pub fn new(coord: CellCoord, lod: u32, assets: Vec<String>) -> Result<Self, CellPayloadError> {
        let payload = Self {
            format: CELL_PAYLOAD_FORMAT.to_owned(),
            version: CELL_PAYLOAD_VERSION,
            cell_x: coord.x,
            cell_z: coord.z,
            lod,
            assets,
            bytes: None,
            metadata: None,
        };
        payload.validate()?;
        Ok(payload)
    }

    /// Parse and validate a payload from OCPK entry bytes.
    pub fn from_slice(bytes: &[u8]) -> Result<Self, CellPayloadError> {
        if bytes.iter().all(u8::is_ascii_whitespace) {
            return Err(CellPayloadError::Empty);
        }
        let payload: Self = serde_json::from_slice(bytes)
            .map_err(|error| CellPayloadError::Json(error.to_string()))?;
        payload.validate()?;
        Ok(payload)
    }

    /// Validate format, version, LOD, asset ids and optional Base64.
    pub fn validate(&self) -> Result<(), CellPayloadError> {
        if self.format != CELL_PAYLOAD_FORMAT {
            return Err(CellPayloadError::UnsupportedFormat {
                found: self.format.clone(),
            });
        }
        if self.version != CELL_PAYLOAD_VERSION {
            return Err(CellPayloadError::UnsupportedVersion {
                found: self.version,
            });
        }
        if self.lod > MAX_LOD {
            return Err(CellPayloadError::LodOutOfRange { lod: self.lod });
        }
        for (index, asset) in self.assets.iter().enumerate() {
            if asset.trim().is_empty() {
                return Err(CellPayloadError::BlankAsset { index });
            }
            if let Err(error) = AssetId::new(asset) {
                return Err(CellPayloadError::InvalidAsset {
                    index,
                    id: asset.clone(),
                    reason: error.to_string(),
                });
            }
        }
        if let Some(text) = &self.bytes {
            validate_canonical_base64(text)
                .map_err(|reason| CellPayloadError::NonCanonicalBase64 { reason })?;
        }
        Ok(())
    }

    /// Reject a payload that was written for a different coordinate or LOD.
    pub fn validate_for(&self, coord: CellCoord, lod: u32) -> Result<(), CellPayloadError> {
        self.validate()?;
        if self.cell_x != coord.x || self.cell_z != coord.z {
            return Err(CellPayloadError::CoordinateMismatch {
                payload: (self.cell_x, self.cell_z),
                expected: (coord.x, coord.z),
            });
        }
        if self.lod != lod {
            return Err(CellPayloadError::LodMismatch {
                payload: self.lod,
                expected: lod,
            });
        }
        Ok(())
    }

    /// Canonical compact JSON in declaration order, metadata keys sorted and
    /// `None` optional fields omitted.
    pub fn to_json(&self) -> String {
        serde_json::to_string(self).expect("cell payload serialization is infallible")
    }

    pub fn to_bytes(&self) -> Vec<u8> {
        self.to_json().into_bytes()
    }

    /// Decoded inline bytes, if present. Validation already proved that the
    /// Base64 spelling is canonical.
    pub fn inline_bytes(&self) -> Option<Vec<u8>> {
        self.bytes.as_deref().map(|text| {
            decode_base64(text).expect("CellPayload::validate accepted this Base64 spelling")
        })
    }
}

/// Error raised for malformed or mismatched cell payloads.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum CellPayloadError {
    /// The payload is empty or only whitespace.
    Empty,
    /// Not valid JSON or not a JSON object with the required types.
    Json(String),
    /// `format` is not `oncraft-cell-payload`.
    UnsupportedFormat { found: String },
    /// `version` is not `1`.
    UnsupportedVersion { found: u32 },
    /// `lod` is above the Kotlin `Int` range.
    LodOutOfRange { lod: u32 },
    /// An asset id is empty or whitespace-only.
    BlankAsset { index: usize },
    /// An asset id is not a valid OCPK id.
    InvalidAsset {
        index: usize,
        id: String,
        reason: String,
    },
    /// `bytes` is not canonical Base64.
    NonCanonicalBase64 { reason: &'static str },
    /// The payload belongs to another coordinate.
    CoordinateMismatch {
        payload: (i64, i64),
        expected: (i64, i64),
    },
    /// The payload belongs to another LOD.
    LodMismatch { payload: u32, expected: u32 },
}

impl fmt::Display for CellPayloadError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Empty => write!(formatter, "cell payload is empty"),
            Self::Json(message) => write!(formatter, "cell payload is not valid JSON: {message}"),
            Self::UnsupportedFormat { found } => write!(
                formatter,
                "unsupported cell payload format '{found}', expected '{CELL_PAYLOAD_FORMAT}'"
            ),
            Self::UnsupportedVersion { found } => write!(
                formatter,
                "unsupported cell payload version {found}, expected {CELL_PAYLOAD_VERSION}"
            ),
            Self::LodOutOfRange { lod } => {
                write!(formatter, "cell payload LOD {lod} is above {MAX_LOD}")
            }
            Self::BlankAsset { index } => {
                write!(formatter, "cell payload assets[{index}] is blank")
            }
            Self::InvalidAsset { index, id, reason } => write!(
                formatter,
                "cell payload assets[{index}] '{id}' is not a valid asset id: {reason}"
            ),
            Self::NonCanonicalBase64 { reason } => {
                write!(
                    formatter,
                    "cell payload bytes is not canonical Base64: {reason}"
                )
            }
            Self::CoordinateMismatch { payload, expected } => write!(
                formatter,
                "cell payload coordinates ({}, {}) do not match ({}, {})",
                payload.0, payload.1, expected.0, expected.1
            ),
            Self::LodMismatch { payload, expected } => write!(
                formatter,
                "cell payload LOD {payload} does not match requested LOD {expected}"
            ),
        }
    }
}

impl std::error::Error for CellPayloadError {}

const BASE64_ALPHABET: &[u8; 64] =
    b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

/// Validate Kotlin's standard Base64 spelling (padded, re-encodes identically).
pub fn validate_canonical_base64(text: &str) -> Result<(), &'static str> {
    let decoded = decode_base64(text)?;
    if encode_base64(&decoded) == text {
        Ok(())
    } else {
        Err("spelling is not the canonical padded form")
    }
}

/// Decode standard padded Base64. Rejects non-zero trailing bits, which keeps
/// the spelling canonical.
pub fn decode_base64(text: &str) -> Result<Vec<u8>, &'static str> {
    let bytes = text.as_bytes();
    if !bytes.len().is_multiple_of(4) {
        return Err("length must be a multiple of four");
    }
    let padding = match bytes {
        [.., b'=', b'='] => 2,
        [.., b'='] => 1,
        _ => 0,
    };
    let data_len = bytes.len() - padding;
    let mut output = Vec::with_capacity(data_len / 4 * 3 + 3);
    let mut accumulator: u32 = 0;
    let mut bits = 0u32;
    for (index, byte) in bytes.iter().enumerate() {
        if index >= data_len {
            if *byte != b'=' {
                return Err("padding is only allowed at the end");
            }
            continue;
        }
        let value = base64_value(*byte).ok_or("invalid Base64 character")?;
        accumulator = (accumulator << 6) | u32::from(value);
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            output.push(((accumulator >> bits) & 0xFF) as u8);
        }
    }
    if bits > 0 && (accumulator & ((1 << bits) - 1)) != 0 {
        return Err("trailing Base64 bits must be zero");
    }
    Ok(output)
}

fn encode_base64(bytes: &[u8]) -> String {
    let mut output = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for chunk in bytes.chunks(3) {
        let b0 = u32::from(chunk[0]);
        let b1 = chunk.get(1).copied().map(u32::from);
        let b2 = chunk.get(2).copied().map(u32::from);
        let triple = (b0 << 16) | (b1.unwrap_or(0) << 8) | b2.unwrap_or(0);
        output.push(BASE64_ALPHABET[((triple >> 18) & 0x3F) as usize] as char);
        output.push(BASE64_ALPHABET[((triple >> 12) & 0x3F) as usize] as char);
        if b1.is_some() {
            output.push(BASE64_ALPHABET[((triple >> 6) & 0x3F) as usize] as char);
        } else {
            output.push('=');
        }
        if b2.is_some() {
            output.push(BASE64_ALPHABET[(triple & 0x3F) as usize] as char);
        } else {
            output.push('=');
        }
    }
    output
}

fn base64_value(byte: u8) -> Option<u8> {
    match byte {
        b'A'..=b'Z' => Some(byte - b'A'),
        b'a'..=b'z' => Some(byte - b'a' + 26),
        b'0'..=b'9' => Some(byte - b'0' + 52),
        b'+' => Some(62),
        b'/' => Some(63),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn payload(coord: CellCoord, lod: u32) -> CellPayload {
        CellPayload::new(coord, lod, vec!["textures/checker".to_owned()]).unwrap()
    }

    #[test]
    fn round_trips_and_omits_none_optionals() {
        let mut value = payload(CellCoord::new(-1, 2), 1);
        value.bytes = Some("AQID".to_owned());
        value.metadata = Some(BTreeMap::from([
            ("z".to_owned(), "last".to_owned()),
            ("a".to_owned(), "first".to_owned()),
        ]));
        let json = value.to_json();
        assert!(json.starts_with(
            "{\"format\":\"oncraft-cell-payload\",\"version\":1,\"cellX\":-1,\"cellZ\":2,\"lod\":1,\"assets\":[\"textures/checker\"],\"bytes\":\"AQID\",\"metadata\":{\"a\":\"first\",\"z\":\"last\"}}"
        ));
        assert_eq!(Some(vec![1, 2, 3]), value.inline_bytes());
        assert_eq!(value, CellPayload::from_slice(json.as_bytes()).unwrap());

        let minimal = payload(CellCoord::new(0, 0), 0);
        assert!(!minimal.to_json().contains("bytes"));
        assert!(!minimal.to_json().contains("metadata"));
    }

    #[test]
    fn rejects_bad_format_version_and_lod() {
        let mut value = payload(CellCoord::new(0, 0), 0);
        value.format = "other".to_owned();
        assert!(matches!(
            CellPayload::from_slice(value.to_json().as_bytes()),
            Err(CellPayloadError::UnsupportedFormat { .. })
        ));

        let mut value = payload(CellCoord::new(0, 0), 0);
        value.version = 2;
        assert!(matches!(
            CellPayload::from_slice(value.to_json().as_bytes()),
            Err(CellPayloadError::UnsupportedVersion { found: 2 })
        ));

        let mut value = payload(CellCoord::new(0, 0), 0);
        value.lod = MAX_LOD + 1;
        assert!(matches!(
            value.validate(),
            Err(CellPayloadError::LodOutOfRange { .. })
        ));
    }

    #[test]
    fn required_fields_and_types_are_strict() {
        let missing =
            br#"{"format":"oncraft-cell-payload","version":1,"cellZ":0,"lod":0,"assets":[]}"#;
        assert!(matches!(
            CellPayload::from_slice(missing),
            Err(CellPayloadError::Json(_))
        ));
        let float = br#"{"format":"oncraft-cell-payload","version":1,"cellX":1.5,"cellZ":0,"lod":0,"assets":[]}"#;
        assert!(CellPayload::from_slice(float).is_err());
        let negative = br#"{"format":"oncraft-cell-payload","version":1,"cellX":0,"cellZ":0,"lod":-1,"assets":[]}"#;
        assert!(CellPayload::from_slice(negative).is_err());
        let bad_metadata = br#"{"format":"oncraft-cell-payload","version":1,"cellX":0,"cellZ":0,"lod":0,"assets":[],"metadata":{"a":1}}"#;
        assert!(CellPayload::from_slice(bad_metadata).is_err());
        let blank = br#"{"format":"oncraft-cell-payload","version":1,"cellX":0,"cellZ":0,"lod":0,"assets":["  "]}"#;
        assert!(matches!(
            CellPayload::from_slice(blank),
            Err(CellPayloadError::BlankAsset { index: 0 })
        ));
        assert!(matches!(
            CellPayload::from_slice(b"   "),
            Err(CellPayloadError::Empty)
        ));
    }

    #[test]
    fn base64_must_be_canonical() {
        for good in ["", "AQID", "AQI=", "QUJD", "AA==", "////"] {
            assert!(validate_canonical_base64(good).is_ok(), "{good}");
        }
        for bad in ["AQI", "AQI===", "A===", "AQ=D", "AQ*D", "A Q I D"] {
            assert!(validate_canonical_base64(bad).is_err(), "{bad}");
        }
        // Non-zero trailing bits spell the same bytes with a different string.
        assert!(validate_canonical_base64("AR==").is_err());
    }

    #[test]
    fn requires_matching_coordinate_and_lod() {
        let value = payload(CellCoord::new(-1, 2), 1);
        assert!(value.validate_for(CellCoord::new(-1, 2), 1).is_ok());
        assert!(matches!(
            value.validate_for(CellCoord::new(-1, 3), 1),
            Err(CellPayloadError::CoordinateMismatch { .. })
        ));
        assert!(matches!(
            value.validate_for(CellCoord::new(-1, 2), 0),
            Err(CellPayloadError::LodMismatch { .. })
        ));
    }
}
