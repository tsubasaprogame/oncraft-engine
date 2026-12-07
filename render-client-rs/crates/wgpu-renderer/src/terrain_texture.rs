//! CPU-side tiling albedo layers for the GPU terrain material.
//!
//! The terrain shader samples four tiling RGBA8 sRGB layers from one
//! `texture_2d_array`: sand, grass, rock and snow. This module owns the CPU
//! side of that material: decoding four same-sized layers, validating them,
//! building a deterministic box-filter mip chain and assigning the stable id
//! the renderer uses to cache the GPU texture array.
//!
//! Textures here are albedo only. They carry no normal maps, roughness, AO or
//! other PBR channels; those remain separate slices. The default constructor
//! produces small deterministic grain/noise/checker patterns so tests and GPU
//! probes do not depend on external asset files.

use std::path::{Path, PathBuf};

/// Number of layers in the terrain albedo array.
pub const TERRAIN_TEXTURE_LAYERS: usize = 4;

/// Side length of the deterministic procedural default textures.
pub const DEFAULT_TERRAIN_TEXTURE_SIZE: u32 = 16;

/// Validation or decoding error for [`TerrainTextures`].
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum TerrainTextureError {
    /// Width or height is zero.
    ZeroDimension,
    /// `width * height * 4` does not fit the address space.
    DimensionOverflow { width: u32, height: u32 },
    /// One layer does not hold exactly `width * height * 4` bytes.
    LayerSizeMismatch {
        layer: usize,
        expected: usize,
        actual: usize,
    },
    /// PNG layers have different dimensions.
    MixedDimensions {
        layer: usize,
        width: u32,
        height: u32,
    },
    /// One PNG layer is unreadable or has an unsupported layout.
    Png { layer: usize, message: String },
    /// One PNG file could not be read from disk.
    Io {
        layer: usize,
        path: PathBuf,
        message: String,
    },
}

impl std::fmt::Display for TerrainTextureError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::ZeroDimension => write!(formatter, "terrain texture dimensions must be non-zero"),
            Self::DimensionOverflow { width, height } => write!(
                formatter,
                "terrain texture {width}x{height} exceeds the addressable RGBA8 size"
            ),
            Self::LayerSizeMismatch {
                layer,
                expected,
                actual,
            } => write!(
                formatter,
                "terrain texture layer {layer} holds {actual} bytes, expected {expected}"
            ),
            Self::MixedDimensions {
                layer,
                width,
                height,
            } => write!(
                formatter,
                "terrain texture layer {layer} is {width}x{height}, expected the first layer's size"
            ),
            Self::Png { layer, message } => {
                write!(formatter, "terrain texture layer {layer} PNG: {message}")
            }
            Self::Io {
                layer,
                path,
                message,
            } => write!(
                formatter,
                "terrain texture layer {layer} at {}: {message}",
                path.display()
            ),
        }
    }
}

impl std::error::Error for TerrainTextureError {}

/// One mip level of the four-layer array. `layers[index]` is tightly packed
/// RGBA8, row-major, for layer `index` (sand, grass, rock, snow).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TerrainTextureMip {
    width: u32,
    height: u32,
    layers: [Vec<u8>; TERRAIN_TEXTURE_LAYERS],
}

impl TerrainTextureMip {
    pub fn width(&self) -> u32 {
        self.width
    }

    pub fn height(&self) -> u32 {
        self.height
    }

    /// All four RGBA8 layer buffers at this mip level.
    pub fn layers(&self) -> &[Vec<u8>; TERRAIN_TEXTURE_LAYERS] {
        &self.layers
    }

    /// One RGBA8 layer at this mip level.
    pub fn layer(&self, index: usize) -> Option<&[u8]> {
        self.layers.get(index).map(Vec::as_slice)
    }
}

/// Validated four-layer terrain albedo material with a full CPU mip chain.
///
/// The `id` is the cache identity of the pixels. Callers may pass their own
/// stable id or use [`Self::from_rgba8_hashed`] / [`Self::hash_pixels`]. The
/// renderer uploads a new GPU array only when the id changes, so two different
/// pixel buffers that deliberately share an id also share the GPU texture.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TerrainTextures {
    width: u32,
    height: u32,
    id: u64,
    mips: Vec<TerrainTextureMip>,
}

impl TerrainTextures {
    /// Validate four same-sized RGBA8 layers and build their mip chain.
    ///
    /// Layer order is sand, grass, rock, snow. Every layer must contain
    /// exactly `width * height * 4` bytes.
    pub fn from_rgba8(
        width: u32,
        height: u32,
        layers: [Vec<u8>; TERRAIN_TEXTURE_LAYERS],
        id: u64,
    ) -> Result<Self, TerrainTextureError> {
        if width == 0 || height == 0 {
            return Err(TerrainTextureError::ZeroDimension);
        }
        let expected = width
            .checked_mul(height)
            .and_then(|texels| texels.checked_mul(4))
            .and_then(|bytes| usize::try_from(bytes).ok())
            .ok_or(TerrainTextureError::DimensionOverflow { width, height })?;
        for (layer, bytes) in layers.iter().enumerate() {
            if bytes.len() != expected {
                return Err(TerrainTextureError::LayerSizeMismatch {
                    layer,
                    expected,
                    actual: bytes.len(),
                });
            }
        }
        let mips = generate_mip_chain(width, height, &layers);
        Ok(Self {
            width,
            height,
            id,
            mips,
        })
    }

    /// Build textures with an id derived from dimensions and pixels.
    ///
    /// The hash is the stable FNV-1a 64-bit function in [`Self::hash_pixels`],
    /// not `DefaultHasher`, so the id survives process restarts and platforms.
    pub fn from_rgba8_hashed(
        width: u32,
        height: u32,
        layers: [Vec<u8>; TERRAIN_TEXTURE_LAYERS],
    ) -> Result<Self, TerrainTextureError> {
        let id = Self::hash_pixels(width, height, &layers);
        Self::from_rgba8(width, height, layers, id)
    }

    /// Decode four PNG byte buffers into RGBA8 layers.
    ///
    /// PNGs may be RGB/RGBA/grayscale; 16-bit samples are reduced to 8-bit and
    /// palettes are expanded by the `png` crate. All four must decode to the
    /// same dimensions.
    pub fn from_png_bytes(
        layers: [&[u8]; TERRAIN_TEXTURE_LAYERS],
        id: u64,
    ) -> Result<Self, TerrainTextureError> {
        let mut decoded: [Option<Vec<u8>>; TERRAIN_TEXTURE_LAYERS] = std::array::from_fn(|_| None);
        let mut dimensions: Option<(u32, u32)> = None;
        for (layer, bytes) in layers.iter().enumerate() {
            let (width, height, rgba) = decode_png_rgba8(layer, bytes)?;
            if let Some((expected_width, expected_height)) = dimensions {
                if (width, height) != (expected_width, expected_height) {
                    return Err(TerrainTextureError::MixedDimensions {
                        layer,
                        width,
                        height,
                    });
                }
            } else {
                dimensions = Some((width, height));
            }
            decoded[layer] = Some(rgba);
        }
        let (width, height) = dimensions.expect("four layers always set the first dimensions");
        let layers = decoded.map(|layer| layer.expect("every layer was decoded above"));
        Self::from_rgba8(width, height, layers, id)
    }

    /// Read four PNG files and decode them like [`Self::from_png_bytes`].
    pub fn from_png<P: AsRef<Path>>(
        paths: [P; TERRAIN_TEXTURE_LAYERS],
        id: u64,
    ) -> Result<Self, TerrainTextureError> {
        let mut buffers: [Option<Vec<u8>>; TERRAIN_TEXTURE_LAYERS] = std::array::from_fn(|_| None);
        for (layer, path) in paths.iter().enumerate() {
            let path = path.as_ref();
            let bytes = std::fs::read(path).map_err(|error| TerrainTextureError::Io {
                layer,
                path: path.to_path_buf(),
                message: error.to_string(),
            })?;
            buffers[layer] = Some(bytes);
        }
        let layers = std::array::from_fn(|layer| {
            buffers[layer]
                .as_deref()
                .expect("every path was read above")
        });
        Self::from_png_bytes(layers, id)
    }

    pub fn width(&self) -> u32 {
        self.width
    }

    pub fn height(&self) -> u32 {
        self.height
    }

    /// Caller-provided or hashed cache identity of these pixels.
    pub fn id(&self) -> u64 {
        self.id
    }

    pub fn mip_level_count(&self) -> u32 {
        self.mips.len() as u32
    }

    /// Mip levels from level 0 (full size) down to 1x1.
    pub fn mips(&self) -> &[TerrainTextureMip] {
        &self.mips
    }

    pub fn mip(&self, level: usize) -> Option<&TerrainTextureMip> {
        self.mips.get(level)
    }

    /// Stable FNV-1a 64-bit hash over dimensions and all four layers.
    pub fn hash_pixels(width: u32, height: u32, layers: &[Vec<u8>; TERRAIN_TEXTURE_LAYERS]) -> u64 {
        const OFFSET_BASIS: u64 = 0xcbf2_9ce4_8422_2325;
        const PRIME: u64 = 0x0000_0100_0000_01b3;
        let mut hash = OFFSET_BASIS;
        let mut add = |bytes: &[u8]| {
            for byte in bytes {
                hash ^= u64::from(*byte);
                hash = hash.wrapping_mul(PRIME);
            }
        };
        add(&width.to_le_bytes());
        add(&height.to_le_bytes());
        add(&(TERRAIN_TEXTURE_LAYERS as u32).to_le_bytes());
        for (index, layer) in layers.iter().enumerate() {
            add(&(index as u32).to_le_bytes());
            add(layer);
        }
        hash
    }
}

impl Default for TerrainTextures {
    /// Small deterministic procedural patterns: sand grain, grass noise, a
    /// rock checker and snow speckle. Values stay near white so multiplying by
    /// [`crate::TerrainMaterial`] tints preserves the material palette.
    fn default() -> Self {
        let size = DEFAULT_TERRAIN_TEXTURE_SIZE;
        let layers = procedural_layers(size, size);
        let id = Self::hash_pixels(size, size, &layers);
        Self::from_rgba8(size, size, layers, id).expect("default terrain textures are valid")
    }
}

fn decode_png_rgba8(
    layer: usize,
    bytes: &[u8],
) -> Result<(u32, u32, Vec<u8>), TerrainTextureError> {
    let mut decoder = png::Decoder::new(std::io::Cursor::new(bytes));
    decoder.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
    let mut reader = decoder
        .read_info()
        .map_err(|error| TerrainTextureError::Png {
            layer,
            message: format!("header: {error}"),
        })?;
    let mut buffer = vec![0u8; reader.output_buffer_size()];
    let info = reader
        .next_frame(&mut buffer)
        .map_err(|error| TerrainTextureError::Png {
            layer,
            message: format!("data: {error}"),
        })?;
    buffer.truncate(info.buffer_size());
    if info.bit_depth != png::BitDepth::Eight {
        return Err(TerrainTextureError::Png {
            layer,
            message: format!("expected 8-bit samples, got {:?}", info.bit_depth),
        });
    }
    let rgba = match info.color_type {
        png::ColorType::Rgba => buffer,
        png::ColorType::Rgb => {
            let mut rgba = Vec::with_capacity(info.width as usize * info.height as usize * 4);
            for pixel in buffer.as_chunks::<3>().0 {
                rgba.extend_from_slice(&[pixel[0], pixel[1], pixel[2], 255]);
            }
            rgba
        }
        png::ColorType::Grayscale => {
            let mut rgba = Vec::with_capacity(info.width as usize * info.height as usize * 4);
            for value in buffer {
                rgba.extend_from_slice(&[value, value, value, 255]);
            }
            rgba
        }
        png::ColorType::GrayscaleAlpha => {
            let mut rgba = Vec::with_capacity(info.width as usize * info.height as usize * 4);
            for pixel in buffer.as_chunks::<2>().0 {
                rgba.extend_from_slice(&[pixel[0], pixel[0], pixel[0], pixel[1]]);
            }
            rgba
        }
        png::ColorType::Indexed => {
            return Err(TerrainTextureError::Png {
                layer,
                message: "indexed PNG did not expand to RGB(A)".to_string(),
            });
        }
    };
    Ok((info.width, info.height, rgba))
}

fn generate_mip_chain(
    width: u32,
    height: u32,
    layers: &[Vec<u8>; TERRAIN_TEXTURE_LAYERS],
) -> Vec<TerrainTextureMip> {
    let mut levels = vec![TerrainTextureMip {
        width,
        height,
        layers: layers.clone(),
    }];
    let (mut level_width, mut level_height) = (width, height);
    while level_width > 1 || level_height > 1 {
        let next_width = (level_width / 2).max(1);
        let next_height = (level_height / 2).max(1);
        let next_layers = {
            let source = levels.last().expect("the chain starts with level zero");
            std::array::from_fn(|layer| {
                downsample_layer(
                    &source.layers[layer],
                    level_width,
                    level_height,
                    next_width,
                    next_height,
                )
            })
        };
        levels.push(TerrainTextureMip {
            width: next_width,
            height: next_height,
            layers: next_layers,
        });
        level_width = next_width;
        level_height = next_height;
    }
    levels
}

/// Deterministic 2x2 box filter with clamped edge sampling and rounded
/// averages, matching the sky atlas mip generator.
fn downsample_layer(
    source: &[u8],
    width: u32,
    height: u32,
    next_width: u32,
    next_height: u32,
) -> Vec<u8> {
    let mut target = Vec::with_capacity((next_width * next_height * 4) as usize);
    for y in 0..next_height {
        for x in 0..next_width {
            let mut sum = [0u32; 4];
            let mut count = 0u32;
            for offset_y in 0..2 {
                for offset_x in 0..2 {
                    let source_x = (x * 2 + offset_x).min(width - 1);
                    let source_y = (y * 2 + offset_y).min(height - 1);
                    let index = ((source_y * width + source_x) * 4) as usize;
                    for channel in 0..4 {
                        sum[channel] += u32::from(source[index + channel]);
                    }
                    count += 1;
                }
            }
            for channel in sum {
                target.push(((channel + count / 2) / count) as u8);
            }
        }
    }
    target
}

fn procedural_layers(width: u32, height: u32) -> [Vec<u8>; TERRAIN_TEXTURE_LAYERS] {
    std::array::from_fn(|layer| {
        let mut rgba = Vec::with_capacity((width * height * 4) as usize);
        for y in 0..height {
            for x in 0..width {
                let noise = grain(layer, x, y);
                let [red, green, blue] = procedural_texel(layer, x, y, noise);
                rgba.extend_from_slice(&[red, green, blue, 255]);
            }
        }
        rgba
    })
}

fn grain(layer: usize, x: u32, y: u32) -> u32 {
    let seed = 0x9e37_79b9u32.wrapping_mul(layer as u32 + 1);
    let mut value = x
        .wrapping_mul(0x85eb_ca6b)
        .wrapping_add(y.wrapping_mul(0xc2b2_ae35))
        .wrapping_add(seed);
    value ^= value >> 16;
    value = value.wrapping_mul(0x7feb_352d);
    value ^= value >> 15;
    value = value.wrapping_mul(0x846c_a68b);
    value ^ (value >> 16)
}

fn procedural_texel(layer: usize, x: u32, y: u32, noise: u32) -> [u8; 3] {
    match layer {
        // Fine warm sand grain.
        0 => {
            let value = 216 + (noise % 26) as i32;
            [value as u8, (value - 2) as u8, (value - 8) as u8]
        }
        // Broken grass noise with an occasional darker blade.
        1 => {
            let value = if noise % 17 == 0 {
                178
            } else {
                192 + (noise % 42) as i32
            };
            [(value - 6) as u8, value as u8, (value - 10) as u8]
        }
        // Two-pixel rock checker with a fine crack.
        2 => {
            let checker = if (x / 2 + y / 2) % 2 == 0 { 206 } else { 232 };
            let value = if noise % 23 == 0 {
                checker - 26
            } else {
                checker + (noise % 9) as i32
            };
            [value as u8, (value + 1) as u8, (value + 3) as u8]
        }
        // Mostly bright snow with sparse cool speckles.
        _ => {
            let value = if noise % 19 == 0 {
                208
            } else {
                240 + (noise % 13) as i32
            };
            [(value - 3) as u8, (value - 1) as u8, value as u8]
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn solid_layer(width: u32, height: u32, rgba: [u8; 4]) -> Vec<u8> {
        let mut bytes = Vec::with_capacity((width * height * 4) as usize);
        for _ in 0..width * height {
            bytes.extend_from_slice(&rgba);
        }
        bytes
    }

    fn encode_png(width: u32, height: u32, rgba: &[u8]) -> Vec<u8> {
        let mut bytes = Vec::new();
        {
            let mut encoder = png::Encoder::new(&mut bytes, width, height);
            encoder.set_color(png::ColorType::Rgba);
            encoder.set_depth(png::BitDepth::Eight);
            let mut writer = encoder.write_header().unwrap();
            writer.write_image_data(rgba).unwrap();
        }
        bytes
    }

    #[test]
    fn default_textures_are_deterministic_and_non_empty() {
        let left = TerrainTextures::default();
        let right = TerrainTextures::default();
        assert_eq!(left, right);
        assert_eq!(
            (DEFAULT_TERRAIN_TEXTURE_SIZE, DEFAULT_TERRAIN_TEXTURE_SIZE),
            (left.width(), left.height())
        );
        assert_eq!(left.id(), right.id());
        assert_eq!(5, left.mip_level_count());
        assert!(left.mips().iter().all(|mip| {
            mip.layers()
                .iter()
                .all(|layer| layer.len() == (mip.width() * mip.height() * 4) as usize)
        }));
        let first = left.mip(0).unwrap();
        for (index, layer) in first.layers().iter().enumerate() {
            assert!(layer.chunks_exact(4).all(|pixel| pixel[3] == 255));
            assert_ne!(
                solid_layer(first.width(), first.height(), [0, 0, 0, 255]),
                *layer,
                "layer {index} must not be uniformly black"
            );
        }
        // The four default layers intentionally look different.
        let layers = first.layers();
        assert_ne!(layers[0], layers[1]);
        assert_ne!(layers[1], layers[2]);
        assert_ne!(layers[2], layers[3]);
    }

    #[test]
    fn mip_chain_halves_until_one_by_one() {
        let layers = std::array::from_fn(|_| solid_layer(5, 3, [10, 20, 30, 255]));
        let textures = TerrainTextures::from_rgba8(5, 3, layers, 7).unwrap();
        let sizes: Vec<(u32, u32)> = textures
            .mips()
            .iter()
            .map(|mip| (mip.width(), mip.height()))
            .collect();
        assert_eq!(vec![(5, 3), (2, 1), (1, 1)], sizes);
        assert_eq!(3, textures.mip_level_count());
        for mip in textures.mips() {
            for layer in mip.layers() {
                assert_eq!((mip.width() * mip.height() * 4) as usize, layer.len());
            }
        }
    }

    #[test]
    fn box_filter_averages_two_by_two_texels() {
        let layer = vec![
            0, 0, 0, 255, 100, 100, 100, 255, // top row
            200, 200, 200, 255, 40, 40, 40, 255, // bottom row
        ];
        let textures =
            TerrainTextures::from_rgba8(2, 2, std::array::from_fn(|_| layer.clone()), 1).unwrap();
        let mip = textures.mip(1).unwrap();
        assert_eq!((1, 1), (mip.width(), mip.height()));
        // (0 + 100 + 200 + 40) / 4 = 85, rounded the same way for RGB and A.
        assert_eq!(&[85, 85, 85, 255], mip.layers()[0].as_slice());
    }

    #[test]
    fn invalid_dimensions_and_layer_sizes_are_rejected() {
        let layers = std::array::from_fn(|_| vec![255u8; 4]);
        assert_eq!(
            Err(TerrainTextureError::ZeroDimension),
            TerrainTextures::from_rgba8(0, 1, layers.clone(), 1)
        );
        assert_eq!(
            Err(TerrainTextureError::ZeroDimension),
            TerrainTextures::from_rgba8(1, 0, layers.clone(), 1)
        );
        assert_eq!(
            Err(TerrainTextureError::LayerSizeMismatch {
                layer: 0,
                expected: 16,
                actual: 4,
            }),
            TerrainTextures::from_rgba8(2, 2, layers, 1)
        );
        assert_eq!(
            Err(TerrainTextureError::DimensionOverflow {
                width: u32::MAX,
                height: u32::MAX,
            }),
            TerrainTextures::from_rgba8(u32::MAX, u32::MAX, std::array::from_fn(|_| Vec::new()), 1)
        );
    }

    #[test]
    fn pixel_hash_is_stable_and_changes_with_content() {
        let layers = std::array::from_fn(|layer| solid_layer(2, 2, [layer as u8, 2, 3, 255]));
        let hash = TerrainTextures::hash_pixels(2, 2, &layers);
        assert_eq!(hash, TerrainTextures::hash_pixels(2, 2, &layers.clone()));
        assert_ne!(0, hash);
        let mut changed = layers.clone();
        changed[3][0] ^= 0xff;
        assert_ne!(hash, TerrainTextures::hash_pixels(2, 2, &changed));
        let textures = TerrainTextures::from_rgba8_hashed(2, 2, layers).unwrap();
        assert_eq!(hash, textures.id());
    }

    #[test]
    fn png_bytes_decode_to_rgba8_layers() {
        let rgba = [
            255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 255, 255,
        ];
        let png = encode_png(2, 2, &rgba);
        let textures = TerrainTextures::from_png_bytes([&png, &png, &png, &png], 42).unwrap();
        assert_eq!((2, 2), (textures.width(), textures.height()));
        assert_eq!(42, textures.id());
        assert_eq!(&rgba, textures.mip(0).unwrap().layers()[0].as_slice());
    }

    #[test]
    fn png_layers_must_share_dimensions() {
        let small = encode_png(1, 1, &[255, 255, 255, 255]);
        let large = encode_png(2, 2, &[255u8; 16]);
        assert_eq!(
            Err(TerrainTextureError::MixedDimensions {
                layer: 1,
                width: 2,
                height: 2,
            }),
            TerrainTextures::from_png_bytes([&small, &large, &small, &small], 9)
        );
        assert!(
            TerrainTextures::from_png_bytes([b"not a png", &small, &small, &small], 9).is_err()
        );
    }
}
