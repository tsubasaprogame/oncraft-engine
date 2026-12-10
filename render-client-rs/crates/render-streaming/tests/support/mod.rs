//! Shared test helpers: a minimal OCPK v1 writer, a tiny RGBA PNG and a wgpu
//! device opener.
//!
//! The writer mirrors the container described in `docs/ASSET-PACK.md`; it is
//! intentionally test-only and never ships in the crate.

#![allow(dead_code)]

use oncraft_asset::sha256;
use oncraft_asset::{
    AssetKind, AssetStore, ENTRY_PREFIX_SIZE, HEADER_SIZE, MAGIC, PAYLOAD_ALIGNMENT, VERSION,
};
use oncraft_render_streaming::{CellCoord, CellEntryId, CellPayload};

/// Build a canonical OCPK v1 pack. Entries are sorted by unsigned UTF-8 id.
pub fn build_pack(entries: Vec<(String, AssetKind, Vec<u8>)>) -> Vec<u8> {
    let mut sorted = entries;
    sorted.sort_by(|left, right| left.0.as_bytes().cmp(right.0.as_bytes()));
    for pair in sorted.windows(2) {
        assert_ne!(pair[0].0, pair[1].0, "duplicate pack id");
    }

    let index_size: usize = sorted
        .iter()
        .map(|(id, _, _)| ENTRY_PREFIX_SIZE + id.len())
        .sum();
    let payload_offset = align_up((HEADER_SIZE + index_size) as u64, PAYLOAD_ALIGNMENT) as usize;

    let mut offsets = Vec::with_capacity(sorted.len());
    let mut cursor = payload_offset;
    for (_, _, payload) in &sorted {
        offsets.push(cursor);
        cursor = align_up((cursor + payload.len()) as u64, PAYLOAD_ALIGNMENT) as usize;
    }
    let file_size = match (offsets.last(), sorted.last()) {
        (Some(offset), Some((_, _, payload))) => offset + payload.len(),
        _ => payload_offset,
    };

    let mut bytes = vec![0u8; file_size];
    bytes[..4].copy_from_slice(MAGIC);
    put_u16(&mut bytes, 4, VERSION);
    put_u32(&mut bytes, 8, sorted.len() as u32);
    put_u32(&mut bytes, 12, HEADER_SIZE as u32);
    put_u64(&mut bytes, 16, HEADER_SIZE as u64);
    put_u64(&mut bytes, 24, index_size as u64);
    put_u64(&mut bytes, 32, payload_offset as u64);
    put_u64(&mut bytes, 40, file_size as u64);

    let mut index_cursor = HEADER_SIZE;
    for ((id, kind, payload), offset) in sorted.iter().zip(&offsets) {
        put_u64(&mut bytes, index_cursor, *offset as u64);
        put_u64(&mut bytes, index_cursor + 8, payload.len() as u64);
        bytes[index_cursor + 16..index_cursor + 48].copy_from_slice(&sha256::digest(payload));
        put_u32(&mut bytes, index_cursor + 48, 0);
        put_u16(&mut bytes, index_cursor + 52, id.len() as u16);
        put_u16(&mut bytes, index_cursor + 54, 0);
        bytes[index_cursor + 56] = kind.code();
        bytes[index_cursor + 57] = 0;
        bytes[index_cursor + ENTRY_PREFIX_SIZE..index_cursor + ENTRY_PREFIX_SIZE + id.len()]
            .copy_from_slice(id.as_bytes());
        bytes[*offset..*offset + payload.len()].copy_from_slice(payload);
        index_cursor += ENTRY_PREFIX_SIZE + id.len();
    }
    bytes
}

pub fn store_from_pack(pack: &[u8]) -> AssetStore {
    AssetStore::from_bytes_with_budget(pack.to_vec(), 1024 * 1024).expect("test pack must parse")
}

pub fn texture_id() -> &'static str {
    "textures/checker"
}

pub fn buffer_id() -> &'static str {
    "data/checker"
}

pub fn cell_entry(coord: CellCoord, lod: u32, assets: &[&str]) -> (String, AssetKind, Vec<u8>) {
    let payload = CellPayload::new(
        coord,
        lod,
        assets.iter().map(|asset| (*asset).to_owned()).collect(),
    )
    .expect("valid cell payload");
    (
        CellEntryId::format(coord, lod),
        AssetKind::Raw,
        payload.to_bytes(),
    )
}

/// Pack with the shared texture/buffer assets and one cell entry per
/// `(coord, lod)` pair.
pub fn standard_pack(cells: &[(CellCoord, u32)]) -> Vec<u8> {
    let mut entries = vec![
        (
            buffer_id().to_owned(),
            AssetKind::Raw,
            b"cell-mesh".to_vec(),
        ),
        (texture_id().to_owned(), AssetKind::Texture, png_rgba8_2x2()),
    ];
    for (coord, lod) in cells {
        entries.push(cell_entry(*coord, *lod, &[texture_id(), buffer_id()]));
    }
    build_pack(entries)
}

/// Cells in a square disk around the origin for every requested LOD.
pub fn grid_cells(radius: u32, lods: &[u32]) -> Vec<(CellCoord, u32)> {
    let mut cells = Vec::new();
    for coord in CellCoord::new(0, 0).disk(radius) {
        for lod in lods {
            cells.push((coord, *lod));
        }
    }
    cells
}

/// The PNG used as the test texture: 2x2 RGBA8, 16 accounted bytes.
pub fn png_rgba8_2x2() -> Vec<u8> {
    let mut pixels = Vec::new();
    for row in 0..2u8 {
        pixels.push(0); // filter: none
        for column in 0..2u8 {
            pixels.extend_from_slice(&[row.wrapping_mul(80), column.wrapping_mul(80), 0x40, 0xFF]);
        }
    }
    let mut png = Vec::new();
    png.extend_from_slice(&[0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A]);
    let mut ihdr = Vec::new();
    ihdr.extend_from_slice(&2u32.to_be_bytes());
    ihdr.extend_from_slice(&2u32.to_be_bytes());
    ihdr.extend_from_slice(&[8, 6, 0, 0, 0]);
    png.extend_from_slice(&png_chunk(b"IHDR", &ihdr));
    png.extend_from_slice(&png_chunk(b"IDAT", &zlib_stored(&pixels)));
    png.extend_from_slice(&png_chunk(b"IEND", &[]));
    png
}

pub fn open_device() -> Option<(wgpu::Device, wgpu::Queue, String)> {
    try_open_device(false).or_else(|| try_open_device(true))
}

fn try_open_device(noop: bool) -> Option<(wgpu::Device, wgpu::Queue, String)> {
    let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
    if noop {
        descriptor.backends = wgpu::Backends::NOOP;
        descriptor.backend_options.noop = wgpu::NoopBackendOptions::enabled();
        descriptor.backend_options.noop.features = Some(wgpu::Features::empty());
    } else {
        descriptor.backends = wgpu::Backends::all() & !wgpu::Backends::NOOP;
    }
    let instance = wgpu::Instance::new(descriptor);
    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::LowPower,
        force_fallback_adapter: false,
        compatible_surface: None,
        apply_limit_buckets: false,
    }))
    .ok()?;
    let backend = format!("{:?}", adapter.get_info().backend);
    let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("oncraft-render-streaming-test"),
        required_features: wgpu::Features::empty(),
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .ok()?;
    Some((device, queue, backend))
}

fn zlib_stored(data: &[u8]) -> Vec<u8> {
    assert!(data.len() <= u16::MAX as usize);
    let mut stream = vec![0x78, 0x01, 0x01];
    stream.extend_from_slice(&(data.len() as u16).to_le_bytes());
    stream.extend_from_slice(&(!(data.len() as u16)).to_le_bytes());
    stream.extend_from_slice(data);
    stream.extend_from_slice(&adler32(data).to_be_bytes());
    stream
}

fn png_chunk(kind: &[u8; 4], data: &[u8]) -> Vec<u8> {
    let mut chunk = Vec::with_capacity(12 + data.len());
    chunk.extend_from_slice(&(data.len() as u32).to_be_bytes());
    chunk.extend_from_slice(kind);
    chunk.extend_from_slice(data);
    let mut crc_input = Vec::with_capacity(4 + data.len());
    crc_input.extend_from_slice(kind);
    crc_input.extend_from_slice(data);
    chunk.extend_from_slice(&crc32(&crc_input).to_be_bytes());
    chunk
}

fn adler32(data: &[u8]) -> u32 {
    const MOD: u32 = 65_521;
    let mut a = 1u32;
    let mut b = 0u32;
    for byte in data {
        a = (a + u32::from(*byte)) % MOD;
        b = (b + a) % MOD;
    }
    (b << 16) | a
}

fn crc32(data: &[u8]) -> u32 {
    let mut crc = 0xFFFF_FFFFu32;
    for byte in data {
        crc ^= u32::from(*byte);
        for _ in 0..8 {
            crc = if crc & 1 != 0 {
                (crc >> 1) ^ 0xEDB8_8320
            } else {
                crc >> 1
            };
        }
    }
    !crc
}

fn align_up(value: u64, alignment: u64) -> u64 {
    (value + alignment - 1) & !(alignment - 1)
}

fn put_u16(bytes: &mut [u8], offset: usize, value: u16) {
    bytes[offset..offset + 2].copy_from_slice(&value.to_le_bytes());
}

fn put_u32(bytes: &mut [u8], offset: usize, value: u32) {
    bytes[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
}

fn put_u64(bytes: &mut [u8], offset: usize, value: u64) {
    bytes[offset..offset + 8].copy_from_slice(&value.to_le_bytes());
}

static SERIAL: std::sync::Mutex<()> = std::sync::Mutex::new(());

/// Serializes tests that create wgpu devices and upload GPU resources.
pub fn serial() -> std::sync::MutexGuard<'static, ()> {
    SERIAL
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}
