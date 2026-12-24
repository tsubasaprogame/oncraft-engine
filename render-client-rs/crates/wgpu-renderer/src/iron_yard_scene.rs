//! Decoder for the IRON YARD `IYS1` binary scene asset.
//!
//! The asset is a gzip-compressed little-endian binary buffer:
//!
//! * header: `magic "IYS1"` (4 bytes), `geometryCount: u32`,
//!   `objectCount: u32`, `reserved: u32`;
//! * per geometry: `verts: u32`, `indices: u32`, then `verts * 3` positions
//!   (`f32`), `verts * 3` normals (`f32`) and `indices` triangle indices
//!   (`i32`/`u32`);
//! * per object: `nameLen: u16`, UTF-8 name, `type: u8` (0 empty, 1 mesh,
//!   2 camera, 3 light), `visible: u8`, `geometryIndex: i32`,
//!   and 9 `f32` values `px..pz, rx..rz, sx..sz`.

use std::io::Read;

use flate2::read::GzDecoder;

/// Maximum uncompressed payload accepted from one `IYS1` asset.
pub const MAX_IRON_YARD_SCENE_BYTES: usize = 128 * 1024 * 1024;
/// Maximum geometry records accepted by one `IYS1` asset.
pub const MAX_IRON_YARD_GEOMETRIES: usize = 64 * 1024;
/// Maximum object records accepted by one `IYS1` asset.
pub const MAX_IRON_YARD_OBJECTS: usize = 256 * 1024;
/// Maximum vertices accepted per geometry.
pub const MAX_IRON_YARD_VERTICES: usize = 4_000_000;
/// Maximum indices accepted per geometry.
pub const MAX_IRON_YARD_INDICES: usize = 12_000_000;

const MAGIC: &[u8; 4] = b"IYS1";
const HEADER_BYTES: usize = 16;

/// Decoded IRON YARD geometry (indexed triangle mesh).
#[derive(Debug, Clone, PartialEq)]
pub struct IronYardGeometry {
    /// `verts * 3` positions.
    pub positions: Vec<f32>,
    /// `verts * 3` normals.
    pub normals: Vec<f32>,
    /// Triangle indices.
    pub indices: Vec<u32>,
}

impl IronYardGeometry {
    /// Number of vertices in this geometry.
    pub fn vertex_count(&self) -> usize {
        self.positions.len() / 3
    }

    /// Number of triangle indices in this geometry.
    pub fn index_count(&self) -> usize {
        self.indices.len()
    }
}

/// Decoded IRON YARD scene object (transform and visibility only).
#[derive(Debug, Clone, PartialEq)]
pub struct IronYardObject {
    pub name: String,
    /// 0 empty, 1 mesh, 2 camera, 3 light.
    pub kind: u8,
    pub visible: bool,
    /// Index into `IronYardSceneAsset::geometries`, or `-1` for empty nodes.
    pub geometry_index: i32,
    pub position: [f32; 3],
    pub rotation: [f32; 3],
    pub scale: [f32; 3],
}

/// Fully decoded `IYS1` scene asset.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct IronYardSceneAsset {
    pub geometries: Vec<IronYardGeometry>,
    pub objects: Vec<IronYardObject>,
}

/// Why an `IYS1` asset could not be decoded.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum IronYardSceneError {
    /// The gzip stream or its inflated size is invalid.
    Gzip(String),
    /// The payload is shorter than the structure it declares.
    Truncated { offset: usize, needed: usize },
    /// The magic bytes are not `IYS1`.
    BadMagic,
    /// A count or field exceeds a documented limit.
    LimitExceeded { what: &'static str, max: usize },
    /// An object name is not valid UTF-8.
    InvalidName { offset: usize },
    /// A mesh object references a geometry index outside the geometry table.
    InvalidGeometry { object: usize, index: i32 },
    /// An index count is not a multiple of 3.
    InvalidIndexCount { geometry: usize, count: usize },
    /// A triangle index references a vertex beyond the geometry's vertex count.
    IndexOutOfRange {
        geometry: usize,
        offset: usize,
        index: u32,
        vertices: usize,
    },
    /// A geometry contains a non-finite position or normal.
    NonFiniteVertex { geometry: usize, vertex: usize },
    /// Bytes remain after the declared geometries and objects.
    TrailingBytes { remaining: usize },
}

impl std::fmt::Display for IronYardSceneError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Gzip(detail) => write!(formatter, "invalid gzip stream: {detail}"),
            Self::Truncated { offset, needed } => {
                write!(
                    formatter,
                    "truncated IYS1 asset at byte {offset}: need {needed} more bytes"
                )
            }
            Self::BadMagic => write!(formatter, "not an IYS1 asset: bad magic"),
            Self::LimitExceeded { what, max } => {
                write!(formatter, "IYS1 {what} exceeds the limit of {max}")
            }
            Self::InvalidName { offset } => {
                write!(formatter, "object name at byte {offset} is not valid UTF-8")
            }
            Self::InvalidGeometry { object, index } => write!(
                formatter,
                "object {object} references geometry {index}, which does not exist"
            ),
            Self::InvalidIndexCount { geometry, count } => write!(
                formatter,
                "geometry {geometry} has index count {count}, not a multiple of 3"
            ),
            Self::IndexOutOfRange {
                geometry,
                offset,
                index,
                vertices,
            } => write!(
                formatter,
                "geometry {geometry} index {offset} references vertex {index} of {vertices}"
            ),
            Self::NonFiniteVertex { geometry, vertex } => write!(
                formatter,
                "geometry {geometry} vertex {vertex} has a non-finite position or normal"
            ),
            Self::TrailingBytes { remaining } => {
                write!(formatter, "{remaining} trailing bytes after IYS1 payload")
            }
        }
    }
}

impl std::error::Error for IronYardSceneError {}

/// Inflate a gzip `IYS1` payload and decode it.
pub fn decode_iron_yard_scene(gzip_bytes: &[u8]) -> Result<IronYardSceneAsset, IronYardSceneError> {
    let payload = inflate_capped(gzip_bytes)?;
    decode_iron_yard_payload(&payload)
}

fn inflate_capped(gzip_bytes: &[u8]) -> Result<Vec<u8>, IronYardSceneError> {
    let mut decoder = GzDecoder::new(gzip_bytes);
    let mut payload = Vec::new();
    let limit = (MAX_IRON_YARD_SCENE_BYTES as u64) + 1;
    decoder
        .by_ref()
        .take(limit)
        .read_to_end(&mut payload)
        .map_err(|error| IronYardSceneError::Gzip(error.to_string()))?;
    if payload.len() > MAX_IRON_YARD_SCENE_BYTES {
        return Err(IronYardSceneError::LimitExceeded {
            what: "payload",
            max: MAX_IRON_YARD_SCENE_BYTES,
        });
    }
    Ok(payload)
}

struct Cursor<'a> {
    bytes: &'a [u8],
    offset: usize,
}

impl<'a> Cursor<'a> {
    fn new(bytes: &'a [u8]) -> Self {
        Self { bytes, offset: 0 }
    }

    fn take(&mut self, count: usize) -> Result<&'a [u8], IronYardSceneError> {
        let end = self
            .offset
            .checked_add(count)
            .ok_or(IronYardSceneError::Truncated {
                offset: self.offset,
                needed: count,
            })?;
        let slice = self
            .bytes
            .get(self.offset..end)
            .ok_or(IronYardSceneError::Truncated {
                offset: self.offset,
                needed: count,
            })?;
        self.offset = end;
        Ok(slice)
    }

    fn read_u8(&mut self) -> Result<u8, IronYardSceneError> {
        Ok(self.take(1)?[0])
    }

    fn read_u16(&mut self) -> Result<u16, IronYardSceneError> {
        let bytes = self.take(2)?;
        Ok(u16::from_le_bytes([bytes[0], bytes[1]]))
    }

    fn read_u32(&mut self) -> Result<u32, IronYardSceneError> {
        let bytes = self.take(4)?;
        Ok(u32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]))
    }

    fn read_i32(&mut self) -> Result<i32, IronYardSceneError> {
        Ok(self.read_u32()? as i32)
    }

    fn remaining(&self) -> usize {
        self.bytes.len().saturating_sub(self.offset)
    }
}

fn read_f32_vec(cursor: &mut Cursor<'_>, count: usize) -> Result<Vec<f32>, IronYardSceneError> {
    let byte_len = count
        .checked_mul(4)
        .ok_or(IronYardSceneError::LimitExceeded {
            what: "float array",
            max: usize::MAX,
        })?;
    let slice = cursor.take(byte_len)?;
    let mut values = Vec::with_capacity(count);
    for chunk in slice.as_chunks::<4>().0 {
        values.push(f32::from_le_bytes(*chunk));
    }
    Ok(values)
}

fn read_i32_vec(cursor: &mut Cursor<'_>, count: usize) -> Result<Vec<u32>, IronYardSceneError> {
    let byte_len = count
        .checked_mul(4)
        .ok_or(IronYardSceneError::LimitExceeded {
            what: "index array",
            max: usize::MAX,
        })?;
    let slice = cursor.take(byte_len)?;
    let mut values = Vec::with_capacity(count);
    for chunk in slice.as_chunks::<4>().0 {
        values.push(u32::from_le_bytes(*chunk));
    }
    Ok(values)
}

/// Decode an uncompressed `IYS1` payload.
pub fn decode_iron_yard_payload(payload: &[u8]) -> Result<IronYardSceneAsset, IronYardSceneError> {
    let mut cursor = Cursor::new(payload);
    let header = cursor.take(HEADER_BYTES)?;
    if &header[0..4] != MAGIC {
        return Err(IronYardSceneError::BadMagic);
    }
    let geometry_count = u32::from_le_bytes([header[4], header[5], header[6], header[7]]) as usize;
    let object_count = u32::from_le_bytes([header[8], header[9], header[10], header[11]]) as usize;
    if geometry_count > MAX_IRON_YARD_GEOMETRIES {
        return Err(IronYardSceneError::LimitExceeded {
            what: "geometry count",
            max: MAX_IRON_YARD_GEOMETRIES,
        });
    }
    if object_count > MAX_IRON_YARD_OBJECTS {
        return Err(IronYardSceneError::LimitExceeded {
            what: "object count",
            max: MAX_IRON_YARD_OBJECTS,
        });
    }

    let mut geometries = Vec::with_capacity(geometry_count);
    for geometry_index in 0..geometry_count {
        let vertex_count = cursor.read_u32()? as usize;
        let index_count = cursor.read_u32()? as usize;
        if vertex_count > MAX_IRON_YARD_VERTICES {
            return Err(IronYardSceneError::LimitExceeded {
                what: "vertex count",
                max: MAX_IRON_YARD_VERTICES,
            });
        }
        if index_count > MAX_IRON_YARD_INDICES {
            return Err(IronYardSceneError::LimitExceeded {
                what: "index count",
                max: MAX_IRON_YARD_INDICES,
            });
        }
        if !index_count.is_multiple_of(3) {
            return Err(IronYardSceneError::InvalidIndexCount {
                geometry: geometry_index,
                count: index_count,
            });
        }
        let positions = read_f32_vec(&mut cursor, vertex_count * 3)?;
        let normals = read_f32_vec(&mut cursor, vertex_count * 3)?;
        let indices = read_i32_vec(&mut cursor, index_count)?;

        for (vertex, chunks) in positions.as_chunks::<3>().0.iter().enumerate() {
            let normal_start = vertex * 3;
            let normal = &normals[normal_start..normal_start + 3];
            if chunks
                .iter()
                .chain(normal.iter())
                .any(|value| !value.is_finite())
            {
                return Err(IronYardSceneError::NonFiniteVertex {
                    geometry: geometry_index,
                    vertex,
                });
            }
        }
        if let Some((offset, &index)) = indices
            .iter()
            .enumerate()
            .find(|(_, &index)| index as usize >= vertex_count)
        {
            return Err(IronYardSceneError::IndexOutOfRange {
                geometry: geometry_index,
                offset,
                index,
                vertices: vertex_count,
            });
        }
        geometries.push(IronYardGeometry {
            positions,
            normals,
            indices,
        });
    }

    let mut objects = Vec::with_capacity(object_count);
    for object_index in 0..object_count {
        let name_offset = cursor.offset;
        let name_len = cursor.read_u16()? as usize;
        let name_bytes = cursor.take(name_len)?;
        let name = std::str::from_utf8(name_bytes)
            .map_err(|_| IronYardSceneError::InvalidName {
                offset: name_offset,
            })?
            .to_string();
        let kind = cursor.read_u8()?;
        let visible = cursor.read_u8()? != 0;
        let geometry_index = cursor.read_i32()?;
        let mut transforms = [0.0f32; 9];
        for value in &mut transforms {
            *value = f32::from_bits(cursor.read_u32()?);
        }
        if kind == 1 && (geometry_index < 0 || geometry_index as usize >= geometries.len()) {
            return Err(IronYardSceneError::InvalidGeometry {
                object: object_index,
                index: geometry_index,
            });
        }
        objects.push(IronYardObject {
            name,
            kind,
            visible,
            geometry_index,
            position: [transforms[0], transforms[1], transforms[2]],
            rotation: [transforms[3], transforms[4], transforms[5]],
            scale: [transforms[6], transforms[7], transforms[8]],
        });
    }

    let remaining = cursor.remaining();
    if remaining != 0 {
        return Err(IronYardSceneError::TrailingBytes { remaining });
    }
    Ok(IronYardSceneAsset {
        geometries,
        objects,
    })
}

#[cfg(test)]
mod tests {
    use std::io::Write;

    use flate2::write::GzEncoder;
    use flate2::Compression;

    use super::{
        decode_iron_yard_payload, decode_iron_yard_scene, IronYardSceneError,
        MAX_IRON_YARD_GEOMETRIES,
    };

    fn gzip(payload: &[u8]) -> Vec<u8> {
        let mut encoder = GzEncoder::new(Vec::new(), Compression::default());
        encoder.write_all(payload).expect("gzip encode");
        encoder.finish().expect("gzip finish")
    }

    /// Byte offsets of the fixture's interesting fields, computed while the
    /// fixture is built so mutation tests never hardcode layout numbers.
    struct FixtureOffsets {
        geometry: usize,
        object0_name: usize,
        object0_geometry_index: usize,
        object0_index_data: usize,
    }

    fn fixture() -> (Vec<u8>, FixtureOffsets) {
        let mut bytes = Vec::new();
        let push_f32 = |bytes: &mut Vec<u8>, value: f32| {
            bytes.extend_from_slice(&value.to_le_bytes());
        };
        bytes.extend_from_slice(b"IYS1");
        bytes.extend_from_slice(&1u32.to_le_bytes()); // geometryCount
        bytes.extend_from_slice(&2u32.to_le_bytes()); // objectCount
        bytes.extend_from_slice(&0u32.to_le_bytes()); // reserved

        let geometry = bytes.len();
        // Geometry record: verts(4) + indices(4) + positions(verts*12) +
        // normals(verts*12) + indices data. With 2 verts / 3 indices that is
        // 4 + 4 + 24 + 24 + 12 = 68 bytes before the first object name.
        let object0_name = geometry + 8 + 24 + 24 + 12;
        bytes.extend_from_slice(&2u32.to_le_bytes()); // verts
        bytes.extend_from_slice(&3u32.to_le_bytes()); // indices
        for value in [
            0.0f32, 0.0, 0.0, 1.0, 2.0, 3.0, 0.0, 1.0, 0.0, 1.0, 1.0, 1.0,
        ] {
            push_f32(&mut bytes, value);
        }
        let object0_index_data = bytes.len();
        bytes.extend_from_slice(
            &[0u32, 1u32, 0u32]
                .iter()
                .flat_map(|v| v.to_le_bytes())
                .collect::<Vec<_>>(),
        );

        // Object 0: mesh with geometry 0.
        bytes.extend_from_slice(&10u16.to_le_bytes()); // nameLen ("D0/wheelFL")
        bytes.extend_from_slice(b"D0/wheelFL");
        let object0_geometry_index = bytes.len() + 2;
        bytes.push(1); // kind mesh
        bytes.push(1); // visible
        bytes.extend_from_slice(&0i32.to_le_bytes()); // geometryIndex
        for value in [
            0.5f32,
            1.0,
            -2.0,
            0.0,
            std::f32::consts::FRAC_PI_2,
            3.0,
            1.0,
            1.0,
            1.0,
        ] {
            push_f32(&mut bytes, value);
        }

        // Object 1: empty node, geometry -1.
        bytes.extend_from_slice(&3u16.to_le_bytes());
        bytes.extend_from_slice(b"hub");
        bytes.push(0);
        bytes.push(0);
        bytes.extend_from_slice(&(-1i32).to_le_bytes());
        for value in [0.0f32; 9] {
            push_f32(&mut bytes, value);
        }

        (
            bytes,
            FixtureOffsets {
                geometry,
                object0_name,
                object0_geometry_index,
                object0_index_data,
            },
        )
    }

    #[test]
    fn decodes_a_small_iron_yard_asset() {
        let (payload, _) = fixture();
        let asset = decode_iron_yard_scene(&gzip(&payload)).expect("valid fixture");
        assert_eq!(asset.geometries.len(), 1);
        let geometry = &asset.geometries[0];
        assert_eq!(geometry.vertex_count(), 2);
        assert_eq!(geometry.index_count(), 3);
        assert_eq!(geometry.indices, vec![0, 1, 0]);
        assert_eq!(asset.objects.len(), 2);
        let wheel = &asset.objects[0];
        assert_eq!(wheel.name, "D0/wheelFL");
        assert_eq!(wheel.kind, 1);
        assert!(wheel.visible);
        assert_eq!(wheel.geometry_index, 0);
        assert_eq!(wheel.position, [0.5, 1.0, -2.0]);
        assert_eq!(asset.objects[1].name, "hub");
        assert!(!asset.objects[1].visible);
        assert_eq!(asset.objects[1].geometry_index, -1);
    }

    #[test]
    fn decodes_from_an_uncompressed_payload() {
        let (payload, _) = fixture();
        let asset = decode_iron_yard_payload(&payload).expect("valid payload");
        assert_eq!(asset.objects.len(), 2);
    }

    #[test]
    fn rejects_bad_magic() {
        let (mut payload, _) = fixture();
        payload[0] = b'X';
        assert_eq!(
            decode_iron_yard_payload(&payload),
            Err(IronYardSceneError::BadMagic)
        );
    }

    #[test]
    fn rejects_truncated_headers() {
        let (payload, _) = fixture();
        // The 16-byte header cannot be read from an 8-byte payload.
        assert_eq!(
            decode_iron_yard_payload(&payload[..8]),
            Err(IronYardSceneError::Truncated {
                offset: 0,
                needed: 16
            })
        );
    }

    #[test]
    fn rejects_counts_over_the_limit() {
        let mut bytes = Vec::new();
        bytes.extend_from_slice(b"IYS1");
        bytes.extend_from_slice(&(MAX_IRON_YARD_GEOMETRIES as u32 + 1).to_le_bytes());
        bytes.extend_from_slice(&0u32.to_le_bytes());
        bytes.extend_from_slice(&0u32.to_le_bytes());
        assert!(matches!(
            decode_iron_yard_payload(&bytes),
            Err(IronYardSceneError::LimitExceeded { .. })
        ));
    }

    #[test]
    fn rejects_invalid_utf8_names() {
        let (mut payload, offsets) = fixture();
        // First byte of the object name becomes an invalid UTF-8 lead byte.
        payload[offsets.object0_name + 2] = 0xff;
        assert_eq!(
            decode_iron_yard_payload(&payload),
            Err(IronYardSceneError::InvalidName {
                offset: offsets.object0_name
            })
        );
    }

    #[test]
    fn rejects_invalid_geometry_index() {
        let (mut payload, offsets) = fixture();
        payload[offsets.object0_geometry_index] = 5;
        assert_eq!(
            decode_iron_yard_payload(&payload),
            Err(IronYardSceneError::InvalidGeometry {
                object: 0,
                index: 5
            })
        );
    }

    #[test]
    fn rejects_index_count_not_multiple_of_three() {
        let (mut payload, offsets) = fixture();
        payload[offsets.geometry + 4] = 4;
        assert_eq!(
            decode_iron_yard_payload(&payload),
            Err(IronYardSceneError::InvalidIndexCount {
                geometry: 0,
                count: 4
            })
        );
    }

    #[test]
    fn rejects_index_out_of_range() {
        let (mut payload, offsets) = fixture();
        payload[offsets.object0_index_data] = 7;
        assert_eq!(
            decode_iron_yard_payload(&payload),
            Err(IronYardSceneError::IndexOutOfRange {
                geometry: 0,
                offset: 0,
                index: 7,
                vertices: 2,
            })
        );
    }

    #[test]
    fn rejects_non_finite_vertices() {
        let (mut payload, offsets) = fixture();
        // First position x becomes NaN.
        let x = offsets.geometry + 8;
        payload[x] = 0xff;
        payload[x + 1] = 0xff;
        payload[x + 2] = 0xff;
        payload[x + 3] = 0xff;
        assert_eq!(
            decode_iron_yard_payload(&payload),
            Err(IronYardSceneError::NonFiniteVertex {
                geometry: 0,
                vertex: 0
            })
        );
    }

    #[test]
    fn rejects_trailing_bytes() {
        let (mut payload, _) = fixture();
        payload.push(7);
        assert_eq!(
            decode_iron_yard_payload(&payload),
            Err(IronYardSceneError::TrailingBytes { remaining: 1 })
        );
    }

    #[test]
    fn reports_gzip_errors() {
        assert!(matches!(
            decode_iron_yard_scene(&[0u8, 1, 2, 3, 4]),
            Err(IronYardSceneError::Gzip(_))
        ));
    }
}
