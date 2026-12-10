//! Synthetic KTX2 fixtures shared by unit and integration tests.
//!
//! The builder writes a minimal but spec-shaped KTX2 container: header, level
//! index, a 28-byte DFD, an optional `KTXorientation` key/value entry, and
//! tightly packed level payloads with `mipPadding` aligned to
//! `lcm(texel_block_size, 4)`. Level bytes are deterministic filler; tests that
//! care about malformed data patch the returned buffer in place.

#![allow(dead_code)]

pub const HEADER_SIZE: usize = 80;
pub const LEVEL_INDEX_ENTRY_SIZE: usize = 24;
pub const MAGIC: [u8; 12] = [
    0xAB, 0x4B, 0x54, 0x58, 0x20, 0x32, 0x30, 0xBB, 0x0D, 0x0A, 0x1A, 0x0A,
];

pub const VK_FORMAT_R8G8B8A8_UNORM: u32 = 37;
pub const VK_FORMAT_R8G8B8A8_SRGB: u32 = 43;
pub const VK_FORMAT_BC3_UNORM_BLOCK: u32 = 137;
pub const VK_FORMAT_BC3_SRGB_BLOCK: u32 = 138;
pub const VK_FORMAT_BC4_UNORM_BLOCK: u32 = 139;
pub const VK_FORMAT_BC5_UNORM_BLOCK: u32 = 141;
pub const VK_FORMAT_BC6H_UFLOAT_BLOCK: u32 = 143;
pub const VK_FORMAT_BC6H_SFLOAT_BLOCK: u32 = 144;
pub const VK_FORMAT_BC7_UNORM_BLOCK: u32 = 145;
pub const VK_FORMAT_BC7_SRGB_BLOCK: u32 = 146;

#[derive(Debug, Clone, Copy)]
pub struct Params {
    pub vk_format: u32,
    pub width: u32,
    pub height: u32,
    pub depth: u32,
    /// 0 means "not an array", matching the KTX2 header convention.
    pub layers: u32,
    pub faces: u32,
    /// Raw header value; 0 means base level only and stays 0 in the header.
    pub level_count: u32,
    pub supercompression: u32,
    pub type_size: u32,
    pub orientation: Option<&'static str>,
}

impl Default for Params {
    fn default() -> Self {
        Self {
            vk_format: VK_FORMAT_R8G8B8A8_UNORM,
            width: 4,
            height: 4,
            depth: 0,
            layers: 0,
            faces: 1,
            level_count: 1,
            supercompression: 0,
            type_size: 1,
            orientation: None,
        }
    }
}

pub fn is_compressed(vk_format: u32) -> bool {
    matches!(
        vk_format,
        VK_FORMAT_BC3_UNORM_BLOCK
            | VK_FORMAT_BC3_SRGB_BLOCK
            | VK_FORMAT_BC4_UNORM_BLOCK
            | VK_FORMAT_BC5_UNORM_BLOCK
            | VK_FORMAT_BC6H_UFLOAT_BLOCK
            | VK_FORMAT_BC6H_SFLOAT_BLOCK
            | VK_FORMAT_BC7_UNORM_BLOCK
            | VK_FORMAT_BC7_SRGB_BLOCK
    )
}

pub fn block_bytes(vk_format: u32) -> u32 {
    match vk_format {
        VK_FORMAT_R8G8B8A8_UNORM | VK_FORMAT_R8G8B8A8_SRGB => 4,
        VK_FORMAT_BC4_UNORM_BLOCK => 8,
        _ => 16,
    }
}

pub fn mip_extent(base: u32, level: u32) -> u32 {
    base.checked_shr(level).unwrap_or(0).max(1)
}

/// Expected tightly packed byte length of one mip level (all layers and faces).
pub fn level_data_size(params: &Params, level: u32) -> usize {
    let width = mip_extent(params.width, level);
    let height = mip_extent(params.height, level);
    let layers = params.layers.max(1);
    let faces = params.faces.max(1);
    let image_bytes = if is_compressed(params.vk_format) {
        let blocks_x = width.div_ceil(4);
        let blocks_y = height.div_ceil(4);
        u64::from(blocks_x) * u64::from(blocks_y) * u64::from(block_bytes(params.vk_format))
    } else {
        u64::from(width) * u64::from(height) * 4
    };
    usize::try_from(image_bytes * u64::from(layers) * u64::from(faces)).expect("fixture size")
}

pub fn level_index_offset(level: usize) -> usize {
    HEADER_SIZE + level * LEVEL_INDEX_ENTRY_SIZE
}

pub fn write_u32(bytes: &mut [u8], offset: usize, value: u32) {
    bytes[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
}

pub fn write_u64(bytes: &mut [u8], offset: usize, value: u64) {
    bytes[offset..offset + 8].copy_from_slice(&value.to_le_bytes());
}

fn align_up(value: usize, alignment: usize) -> usize {
    value.div_ceil(alignment) * alignment
}

pub fn build(params: &Params) -> Vec<u8> {
    let levels_to_write = match params.level_count {
        0 => 1,
        count => usize::try_from(count.min(8)).expect("level count"),
    };
    let alignment = if params.supercompression == 0 {
        // Every supported format has a texel block that is already a multiple
        // of 4, so lcm(block, 4) == block for this fixture builder.
        usize::try_from(block_bytes(params.vk_format)).expect("block size")
    } else {
        1
    };

    let index_bytes = levels_to_write * LEVEL_INDEX_ENTRY_SIZE;
    let mut out = vec![0u8; HEADER_SIZE + index_bytes];
    out[..MAGIC.len()].copy_from_slice(&MAGIC);
    write_u32(&mut out, 12, params.vk_format);
    write_u32(&mut out, 16, params.type_size);
    write_u32(&mut out, 20, params.width);
    write_u32(&mut out, 24, params.height);
    write_u32(&mut out, 28, params.depth);
    write_u32(&mut out, 32, params.layers);
    write_u32(&mut out, 36, params.faces);
    write_u32(&mut out, 40, params.level_count);
    write_u32(&mut out, 44, params.supercompression);

    // DFD: dfdTotalSize + one 24-byte descriptor block.
    let dfd_offset = align_up(out.len(), 4);
    out.resize(dfd_offset, 0);
    let mut dfd = [0u8; 28];
    dfd[0..4].copy_from_slice(&28u32.to_le_bytes());
    // vendorId(0) | descriptorType(0) | version(2) | blockSize(24).
    dfd[4..6].copy_from_slice(&0u16.to_le_bytes());
    dfd[6..8].copy_from_slice(&0u16.to_le_bytes());
    dfd[8..10].copy_from_slice(&2u16.to_le_bytes());
    dfd[10..12].copy_from_slice(&24u16.to_le_bytes());
    out.extend_from_slice(&dfd);
    write_u32(&mut out, 48, u32::try_from(dfd_offset).expect("dfd offset"));
    write_u32(&mut out, 52, 28);

    // Optional KTXorientation key/value pair.
    let kvd_offset = out.len();
    if let Some(orientation) = params.orientation {
        let mut entry = Vec::new();
        entry.extend_from_slice(b"KTXorientation");
        entry.push(0);
        entry.extend_from_slice(orientation.as_bytes());
        entry.push(0);
        out.extend_from_slice(&u32::try_from(entry.len()).expect("kvd size").to_le_bytes());
        out.extend_from_slice(&entry);
        while !out.len().is_multiple_of(4) {
            out.push(0);
        }
    }
    let kvd_length = out.len() - kvd_offset;
    write_u32(
        &mut out,
        56,
        if kvd_length == 0 {
            0
        } else {
            u32::try_from(kvd_offset).expect("kvd offset")
        },
    );
    write_u32(&mut out, 60, u32::try_from(kvd_length).expect("kvd length"));
    write_u64(&mut out, 64, 0);
    write_u64(&mut out, 72, 0);

    for level in 0..levels_to_write {
        let start = align_up(out.len(), alignment);
        out.resize(start, 0);
        let index = level_index_offset(level);
        let byte_offset = u64::try_from(out.len()).expect("level offset");
        let size = level_data_size(params, u32::try_from(level).expect("level"));
        let fill = u8::try_from(level).expect("level fill").wrapping_add(1);
        out.resize(out.len() + size, fill);
        let byte_length = u64::try_from(size).expect("level size");
        write_u64(&mut out, index, byte_offset);
        write_u64(&mut out, index + 8, byte_length);
        write_u64(&mut out, index + 16, byte_length);
    }
    out
}

/// Replace the file identifier bytes after the first one so the payload still
/// has a plausible KTX2 length but a broken magic/version marker.
pub fn corrupt_magic(bytes: &mut [u8]) {
    bytes[1] = b'X';
}
