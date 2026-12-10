//! Cook-time RGBA8 → BC7 KTX2 encoder.
//!
//! The heavy lifting (UASTC encoding and BC7 transcoding) lives in
//! [`oncraft_basis_encode`], a small crate that isolates the `unsafe` calls
//! into the permissive basis-universal C++ codec. This module owns the
//! deterministic KTX2 muxer and the import-facing configuration.
//!
//! The encoded output is a standard KTX2 container with
//! `VK_FORMAT_BC7_UNORM_BLOCK` or `VK_FORMAT_BC7_SRGB_BLOCK`, one image, one
//! layer and no supercompression. `oncraft-render-assets::parse_ktx2` can read
//! it directly, so the runtime upload path needs no transcoder.

use serde::{Deserialize, Serialize};

use crate::schema::TextureEncoding;

#[cfg(feature = "texture-encode")]
use oncraft_basis_encode::{encode_bc7, Bc7Level, ENCODER_NAME, ENCODER_VERSION};

/// Default UASTC pack quality (upstream `PackUASTCLevelDefault`).
pub const DEFAULT_QUALITY: u8 = 2;
/// Lowest accepted UASTC pack quality.
pub const MIN_QUALITY: u8 = 0;
/// Highest accepted UASTC pack quality.
pub const MAX_QUALITY: u8 = 4;
/// BC7 uploads require block-aligned mip levels, so the default chain stops
/// at 4×4 instead of 1×1.
pub const DEFAULT_MIN_MIP_DIMENSION: u32 = 4;
/// Highest texture dimension accepted by the encoder.
pub const MAX_DIMENSION: u32 = 16_384;

/// Final block-compressed format written into KTX2.
///
/// Only BC7 is exposed today: the renderer already uploads BC7 KTX2 as-is and
/// has no BasisLZ/UASTC transcoder. The encoder uses UASTC internally and then
/// transcode to BC7.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TextureEncodeFormat {
    /// `VK_FORMAT_BC7_UNORM_BLOCK` / `VK_FORMAT_BC7_SRGB_BLOCK`.
    #[default]
    Bc7,
}

impl TextureEncodeFormat {
    /// Parse a CLI value. `ktx2` and `bc7` are accepted aliases.
    pub fn parse(value: &str) -> Option<Self> {
        match value.to_ascii_lowercase().as_str() {
            "bc7" | "ktx2" => Some(Self::Bc7),
            _ => None,
        }
    }

    /// Stable short name written to metadata.
    pub fn name(self) -> &'static str {
        match self {
            Self::Bc7 => "bc7",
        }
    }

    /// Vulkan format for the requested colour space.
    pub fn vk_format(self, srgb: bool) -> u32 {
        match self {
            Self::Bc7 if srgb => 146,
            Self::Bc7 => 145,
        }
    }
}

/// How a texture is used by the material graph. The importer derives this
/// from the material's texture slots so colour and normal maps get different
/// colour-space treatment automatically.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum TextureUsage {
    /// Data texture (metallic/roughness, occlusion, unknown slot).
    #[default]
    Linear,
    /// Colour texture (base colour, emissive).
    Srgb,
    /// Tangent-space normal map; always linear with normal-map tuning.
    Normal,
}

/// Import-facing encode options.
///
/// `srgb` and `normal_map` are optional overrides. `None` means "derive from
/// the material slot", which is the useful default for mixed material sets.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TextureEncodeConfig {
    pub format: TextureEncodeFormat,
    /// UASTC pack level, `0..=4` (default `2`).
    pub quality: u8,
    /// Generate a mip chain. The chain stops at [`Self::min_mip_dimension`].
    pub mipmaps: bool,
    /// Override sRGB encoding. `None` derives it from the material slot.
    pub srgb: Option<bool>,
    /// Override normal-map tuning. `None` derives it from the material slot.
    pub normal_map: Option<bool>,
    /// Smallest mip dimension to generate. Defaults to 4 so BC7 levels stay
    /// uploadable by wgpu.
    pub min_mip_dimension: u32,
}

impl Default for TextureEncodeConfig {
    fn default() -> Self {
        Self {
            format: TextureEncodeFormat::Bc7,
            quality: DEFAULT_QUALITY,
            mipmaps: true,
            srgb: None,
            normal_map: None,
            min_mip_dimension: DEFAULT_MIN_MIP_DIMENSION,
        }
    }
}

impl TextureEncodeConfig {
    /// Validate scalar options before any image is decoded or encoded.
    pub fn validate(&self) -> Result<(), TextureEncodeError> {
        if !(MIN_QUALITY..=MAX_QUALITY).contains(&self.quality) {
            return Err(TextureEncodeError::InvalidConfig(format!(
                "quality {} is outside {MIN_QUALITY}..={MAX_QUALITY}",
                self.quality
            )));
        }
        if self.min_mip_dimension == 0 || self.min_mip_dimension > MAX_DIMENSION {
            return Err(TextureEncodeError::InvalidConfig(format!(
                "minimum mip dimension {} is outside 1..={MAX_DIMENSION}",
                self.min_mip_dimension
            )));
        }
        if self.srgb == Some(true) && self.normal_map == Some(true) {
            return Err(TextureEncodeError::InvalidConfig(
                "a normal map must be linear; srgb and normal_map cannot both be true".to_owned(),
            ));
        }
        Ok(())
    }
}

/// Result of one texture encode.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EncodedTexture {
    pub bytes: Vec<u8>,
    pub vk_format: u32,
    pub mip_levels: u32,
    pub width: u32,
    pub height: u32,
    pub srgb: bool,
    pub normal_map: bool,
    pub encoding: TextureEncoding,
}

/// Encode one tightly packed RGBA8 image for the given material usage.
pub fn encode_texture(
    rgba: &[u8],
    width: u32,
    height: u32,
    config: &TextureEncodeConfig,
    usage: TextureUsage,
) -> Result<EncodedTexture, TextureEncodeError> {
    config.validate()?;
    if width == 0 || height == 0 {
        return Err(TextureEncodeError::InvalidInput(format!(
            "texture dimensions must be non-zero, got {width}x{height}"
        )));
    }
    if width > MAX_DIMENSION || height > MAX_DIMENSION {
        return Err(TextureEncodeError::InvalidInput(format!(
            "texture dimensions {width}x{height} exceed {MAX_DIMENSION}"
        )));
    }
    let expected = (width as usize)
        .checked_mul(height as usize)
        .and_then(|pixels| pixels.checked_mul(4))
        .ok_or_else(|| {
            TextureEncodeError::InvalidInput("pixel count overflows usize".to_owned())
        })?;
    if rgba.len() != expected {
        return Err(TextureEncodeError::InvalidInput(format!(
            "RGBA8 payload has {} bytes, expected {expected}",
            rgba.len()
        )));
    }

    let (srgb, normal_map) = resolve_color_space(config, usage);
    #[cfg(feature = "texture-encode")]
    {
        let levels = encode_bc7(
            rgba,
            width,
            height,
            config.quality,
            srgb,
            normal_map,
            config.mipmaps,
            config.min_mip_dimension,
        )
        .map_err(|error| TextureEncodeError::Encoder(error.to_string()))?;

        let vk_format = config.format.vk_format(srgb);
        let bytes = write_ktx2(width, height, srgb, &levels)?;
        validate_container(&bytes, vk_format, levels.len())?;
        let mip_levels = u32::try_from(levels.len()).map_err(|_| {
            TextureEncodeError::Container("mip level count overflows u32".to_owned())
        })?;

        let encoding = TextureEncoding {
            encoder: ENCODER_NAME.to_owned(),
            encoder_version: ENCODER_VERSION.to_owned(),
            source_format: "rgba8".to_owned(),
            basis_format: "uastc4x4".to_owned(),
            output_format: if srgb { "bc7_srgb" } else { "bc7" }.to_owned(),
            vk_format,
            mip_levels,
            srgb,
            normal_map,
        };
        Ok(EncodedTexture {
            bytes,
            vk_format,
            mip_levels,
            width,
            height,
            srgb,
            normal_map,
            encoding,
        })
    }
    #[cfg(not(feature = "texture-encode"))]
    {
        let _ = (srgb, normal_map);
        Err(TextureEncodeError::EncoderUnavailable(
            "this build of oncraft-render-import was compiled without the \
             'texture-encode' feature (basis-universal); rebuild with default features"
                .to_owned(),
        ))
    }
}

/// Resolve per-texture sRGB/normal-map flags from explicit overrides and the
/// material slot. Normal maps always win and are forced linear.
pub fn resolve_color_space(config: &TextureEncodeConfig, usage: TextureUsage) -> (bool, bool) {
    let normal_map = config.normal_map.unwrap_or(usage == TextureUsage::Normal);
    let srgb = if normal_map {
        false
    } else {
        config.srgb.unwrap_or(usage == TextureUsage::Srgb)
    };
    (srgb, normal_map)
}

/// Stable error type for cook logs and CLI output.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum TextureEncodeError {
    #[error("invalid texture encode config: {0}")]
    InvalidConfig(String),
    #[error("invalid RGBA8 texture input: {0}")]
    InvalidInput(String),
    #[error("texture encoder unavailable: {0}")]
    EncoderUnavailable(String),
    #[error("texture encoding failed: {0}")]
    Encoder(String),
    #[error("KTX2 container error: {0}")]
    Container(String),
}

#[cfg(feature = "texture-encode")]
fn write_ktx2(
    width: u32,
    height: u32,
    srgb: bool,
    levels: &[Bc7Level],
) -> Result<Vec<u8>, TextureEncodeError> {
    use ktx2::dfd::{Basic, Block};
    use ktx2::{Format, Header, Index, LevelIndex};

    if levels.is_empty() {
        return Err(TextureEncodeError::Container(
            "cannot write a KTX2 with no mip levels".to_owned(),
        ));
    }
    let format = if srgb {
        Format::BC7_SRGB_BLOCK
    } else {
        Format::BC7_UNORM_BLOCK
    };
    let (basic, type_size) = Basic::from_format(format).map_err(|error| {
        TextureEncodeError::Container(format!("cannot build BC7 DFD: {error:?}"))
    })?;
    let dfd_block = Block::Basic(basic).to_vec();
    let dfd_length = 4usize
        .checked_add(dfd_block.len())
        .ok_or_else(|| TextureEncodeError::Container("DFD length overflow".to_owned()))?;
    let mut dfd = Vec::with_capacity(dfd_length);
    dfd.extend_from_slice(
        &u32::try_from(dfd_length)
            .map_err(|_| TextureEncodeError::Container("DFD is too large".to_owned()))?
            .to_le_bytes(),
    );
    dfd.extend_from_slice(&dfd_block);

    let kvd = build_kvd(&[
        ("KTXorientation", "rd"),
        (
            "KTXwriter",
            concat!("oncraft-gltf-import ", env!("CARGO_PKG_VERSION")),
        ),
    ]);

    let level_count = u32::try_from(levels.len())
        .map_err(|_| TextureEncodeError::Container("mip level count overflows u32".to_owned()))?;
    let index_size = levels
        .len()
        .checked_mul(LevelIndex::LENGTH)
        .ok_or_else(|| TextureEncodeError::Container("level index size overflow".to_owned()))?;
    let dfd_offset = Header::LENGTH
        .checked_add(index_size)
        .ok_or_else(|| TextureEncodeError::Container("DFD offset overflow".to_owned()))?;
    let kvd_offset = align_up(
        dfd_offset
            .checked_add(dfd.len())
            .ok_or_else(|| TextureEncodeError::Container("KVD offset overflow".to_owned()))?,
        4,
    );
    let data_start = align_up(
        kvd_offset
            .checked_add(kvd.len())
            .ok_or_else(|| TextureEncodeError::Container("level offset overflow".to_owned()))?,
        16,
    );

    let mut offsets = Vec::with_capacity(levels.len());
    let mut cursor = data_start;
    for level in levels {
        offsets.push(cursor);
        cursor = cursor
            .checked_add(level.blocks.len())
            .ok_or_else(|| TextureEncodeError::Container("file size overflow".to_owned()))?;
        if level.blocks.len() % 16 != 0 {
            return Err(TextureEncodeError::Container(format!(
                "BC7 level is {} bytes, not a multiple of 16",
                level.blocks.len()
            )));
        }
    }
    let file_size = cursor;

    let header = Header {
        format: Some(format),
        type_size,
        pixel_width: width,
        pixel_height: height,
        pixel_depth: 0,
        layer_count: 0,
        face_count: 1,
        level_count,
        supercompression_scheme: None,
        index: Index {
            dfd_byte_offset: u32::try_from(dfd_offset).map_err(|_| {
                TextureEncodeError::Container("DFD offset overflows u32".to_owned())
            })?,
            dfd_byte_length: u32::try_from(dfd.len())
                .map_err(|_| TextureEncodeError::Container("DFD is too large".to_owned()))?,
            kvd_byte_offset: u32::try_from(kvd_offset).map_err(|_| {
                TextureEncodeError::Container("KVD offset overflows u32".to_owned())
            })?,
            kvd_byte_length: u32::try_from(kvd.len())
                .map_err(|_| TextureEncodeError::Container("KVD is too large".to_owned()))?,
            sgd_byte_offset: 0,
            sgd_byte_length: 0,
        },
    };

    let mut bytes = Vec::with_capacity(file_size);
    bytes.extend_from_slice(&header.as_bytes());
    for (level, offset) in levels.iter().zip(&offsets) {
        let length = u64::try_from(level.blocks.len())
            .map_err(|_| TextureEncodeError::Container("level length overflow".to_owned()))?;
        let entry = LevelIndex {
            byte_offset: u64::try_from(*offset)
                .map_err(|_| TextureEncodeError::Container("level offset overflow".to_owned()))?,
            byte_length: length,
            uncompressed_byte_length: length,
        };
        bytes.extend_from_slice(&entry.as_bytes());
    }
    bytes.resize(dfd_offset, 0);
    bytes.extend_from_slice(&dfd);
    bytes.resize(kvd_offset, 0);
    bytes.extend_from_slice(&kvd);
    bytes.resize(data_start, 0);
    for (level, offset) in levels.iter().zip(&offsets) {
        bytes.resize(*offset, 0);
        bytes.extend_from_slice(&level.blocks);
    }
    if bytes.len() != file_size {
        return Err(TextureEncodeError::Container(format!(
            "wrote {} bytes, expected {file_size}",
            bytes.len()
        )));
    }
    Ok(bytes)
}

#[cfg(feature = "texture-encode")]
fn build_kvd(entries: &[(&str, &str)]) -> Vec<u8> {
    let mut out = Vec::new();
    for (key, value) in entries {
        let mut entry = Vec::with_capacity(key.len() + value.len() + 2);
        entry.extend_from_slice(key.as_bytes());
        entry.push(0);
        entry.extend_from_slice(value.as_bytes());
        entry.push(0);
        let length =
            u32::try_from(entry.len()).expect("KTX2 key/value entry fits in u32 for built-in keys");
        out.extend_from_slice(&length.to_le_bytes());
        out.extend_from_slice(&entry);
        while out.len() % 4 != 0 {
            out.push(0);
        }
    }
    out
}

#[cfg(feature = "texture-encode")]
fn validate_container(
    bytes: &[u8],
    vk_format: u32,
    level_count: usize,
) -> Result<(), TextureEncodeError> {
    let reader = ktx2::Reader::new(bytes)
        .map_err(|error| TextureEncodeError::Container(format!("{error:?}")))?;
    let header = reader.header();
    if header.format.map(|format| format.value()) != Some(vk_format) {
        return Err(TextureEncodeError::Container(format!(
            "header VkFormat {:?} does not match {vk_format}",
            header.format.map(|format| format.value())
        )));
    }
    if header.level_count as usize != level_count {
        return Err(TextureEncodeError::Container(format!(
            "header levelCount {} does not match {level_count}",
            header.level_count
        )));
    }
    if reader.levels().len() != level_count {
        return Err(TextureEncodeError::Container(format!(
            "level index has {} entries, expected {level_count}",
            reader.levels().len()
        )));
    }
    Ok(())
}

#[cfg(feature = "texture-encode")]
fn align_up(value: usize, alignment: usize) -> usize {
    debug_assert!(alignment.is_power_of_two());
    (value + alignment - 1) & !(alignment - 1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_quality_and_color_space() {
        let mut config = TextureEncodeConfig {
            quality: MAX_QUALITY + 1,
            ..TextureEncodeConfig::default()
        };
        assert!(matches!(
            config.validate(),
            Err(TextureEncodeError::InvalidConfig(_))
        ));

        config = TextureEncodeConfig {
            srgb: Some(true),
            normal_map: Some(true),
            ..TextureEncodeConfig::default()
        };
        assert!(matches!(
            config.validate(),
            Err(TextureEncodeError::InvalidConfig(_))
        ));
    }

    #[test]
    fn resolves_usage_and_overrides() {
        let config = TextureEncodeConfig::default();
        assert_eq!(
            (true, false),
            resolve_color_space(&config, TextureUsage::Srgb)
        );
        assert_eq!(
            (false, false),
            resolve_color_space(&config, TextureUsage::Linear)
        );
        assert_eq!(
            (false, true),
            resolve_color_space(&config, TextureUsage::Normal)
        );

        let forced = TextureEncodeConfig {
            srgb: Some(false),
            ..config
        };
        assert_eq!(
            (false, false),
            resolve_color_space(&forced, TextureUsage::Srgb)
        );
    }

    #[cfg(feature = "texture-encode")]
    fn gradient(width: u32, height: u32) -> Vec<u8> {
        let mut pixels = Vec::with_capacity(width as usize * height as usize * 4);
        for y in 0..height {
            for x in 0..width {
                pixels.extend_from_slice(&[
                    (x * 255 / width.max(1)) as u8,
                    (y * 255 / height.max(1)) as u8,
                    128,
                    255,
                ]);
            }
        }
        pixels
    }

    #[cfg(feature = "texture-encode")]
    #[test]
    fn writes_rgba8_to_bc7_ktx2_with_mips() {
        let config = TextureEncodeConfig::default();
        let encoded = encode_texture(&gradient(8, 8), 8, 8, &config, TextureUsage::Srgb).unwrap();
        assert_eq!(146, encoded.vk_format);
        assert_eq!(2, encoded.mip_levels);
        assert_eq!("bc7_srgb", encoded.encoding.output_format);
        assert_eq!("basis-universal", encoded.encoding.encoder);
        assert_eq!("0.3.1", encoded.encoding.encoder_version);
        let parsed = ktx2::Reader::new(encoded.bytes.as_slice()).unwrap();
        assert_eq!(2, parsed.levels().len());
        assert_eq!(64, parsed.levels().next().unwrap().data.len());
        assert_eq!(16, parsed.levels().nth(1).unwrap().data.len());
    }

    #[cfg(feature = "texture-encode")]
    #[test]
    fn normal_map_is_linear_and_deterministic() {
        let config = TextureEncodeConfig::default();
        let first = encode_texture(&gradient(8, 8), 8, 8, &config, TextureUsage::Normal).unwrap();
        let second = encode_texture(&gradient(8, 8), 8, 8, &config, TextureUsage::Normal).unwrap();
        assert_eq!(145, first.vk_format);
        assert!(first.normal_map);
        assert!(!first.srgb);
        assert_eq!(
            first.bytes, second.bytes,
            "same input must encode identically"
        );
    }

    #[test]
    fn rejects_mismatched_payload_before_encoding() {
        let config = TextureEncodeConfig::default();
        let error = encode_texture(&[0; 15], 2, 2, &config, TextureUsage::Linear).unwrap_err();
        assert!(matches!(error, TextureEncodeError::InvalidInput(_)));
    }
}
