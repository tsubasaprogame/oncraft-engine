//! CPU-side tiling albedo layers for the GPU terrain material.
//!
//! The terrain shader samples four tiling RGBA8 sRGB layers from one
//! `texture_2d_array`: sand, grass, rock and snow. This module owns the CPU
//! side of that material: decoding four same-sized layers, validating them,
//! building a deterministic box-filter mip chain and assigning the stable id
//! the renderer uses to cache the GPU texture array.
//!
//! The albedo layers carry no roughness, AO or other PBR channels. Optional
//! tangent-space normal maps live in [`TerrainNormalMaps`]: four RGBA8 layers
//! matching the albedo slots, generated from deterministic height noise or
//! decoded from PNG files. They are opt-in and never required by
//! [`TerrainTextures`], so the default untextured/coloured terrain is
//! unaffected. The default constructors produce small deterministic
//! grain/noise/checker and height-normal patterns so tests and GPU probes do
//! not depend on external asset files.

use std::path::{Path, PathBuf};

/// Number of layers in the terrain albedo array.
pub const TERRAIN_TEXTURE_LAYERS: usize = 4;

/// Number of layers in the terrain normal-map array (sand, grass, rock, snow).
pub const TERRAIN_NORMAL_LAYERS: usize = TERRAIN_TEXTURE_LAYERS;

/// Side length of the deterministic procedural default textures.
pub const DEFAULT_TERRAIN_TEXTURE_SIZE: u32 = 16;

/// Side length of the deterministic procedural default normal maps.
pub const DEFAULT_TERRAIN_NORMAL_SIZE: u32 = 32;

/// Validation or decoding error for [`TerrainTextures`] and
/// [`TerrainNormalMaps`].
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

/// One mip level of the four-layer tangent-space normal array.
///
/// `layers[index]` is tightly packed RGBA8, row-major, for layer `index`
/// (sand, grass, rock, snow). RGB encodes the tangent-space normal as
/// `0.5 + 0.5 * n`; alpha is 255 and unused.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TerrainNormalMip {
    width: u32,
    height: u32,
    layers: [Vec<u8>; TERRAIN_NORMAL_LAYERS],
}

impl TerrainNormalMip {
    pub fn width(&self) -> u32 {
        self.width
    }

    pub fn height(&self) -> u32 {
        self.height
    }

    /// All four RGBA8 normal layers at this mip level.
    pub fn layers(&self) -> &[Vec<u8>; TERRAIN_NORMAL_LAYERS] {
        &self.layers
    }

    /// One RGBA8 normal layer at this mip level.
    pub fn layer(&self, index: usize) -> Option<&[u8]> {
        self.layers.get(index).map(Vec::as_slice)
    }

    /// Decode one texel to a unit tangent-space normal.
    ///
    /// Returns `(0, 0, 1)` for a flat texel and normalizes the decoded vector.
    /// The alpha channel is ignored.
    pub fn normal_at(&self, layer: usize, x: u32, y: u32) -> Option<[f32; 3]> {
        let bytes = self.layer(layer)?;
        if x >= self.width || y >= self.height {
            return None;
        }
        let index = ((y * self.width + x) * 4) as usize;
        decode_normal(&bytes[index..index + 3])
    }
}

/// Validated four-layer tangent-space normal material with a full CPU mip
/// chain.
///
/// This is deliberately separate from [`TerrainTextures`] so albedo-only
/// callers stay byte-identical and no extra data is decoded or uploaded.
/// `id` has the same cache semantics as [`TerrainTextures::id`], but normal
/// maps are cached in their own renderer slot.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TerrainNormalMaps {
    width: u32,
    height: u32,
    id: u64,
    mips: Vec<TerrainNormalMip>,
}

impl TerrainNormalMaps {
    /// Validate four same-sized RGBA8 tangent-space layers and build their mip
    /// chain. Layer order is sand, grass, rock, snow.
    pub fn from_rgba8(
        width: u32,
        height: u32,
        layers: [Vec<u8>; TERRAIN_NORMAL_LAYERS],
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
        let mips = generate_normal_mip_chain(width, height, &layers);
        Ok(Self {
            width,
            height,
            id,
            mips,
        })
    }

    /// Build normal maps with an id derived from dimensions and pixels.
    pub fn from_rgba8_hashed(
        width: u32,
        height: u32,
        layers: [Vec<u8>; TERRAIN_NORMAL_LAYERS],
    ) -> Result<Self, TerrainTextureError> {
        let id = Self::hash_pixels(width, height, &layers);
        Self::from_rgba8(width, height, layers, id)
    }

    /// Decode four PNG byte buffers into normal layers.
    ///
    /// The PNGs use the same accepted layouts as [`TerrainTextures`] and must
    /// share one size. Values are stored as-is; callers are responsible for
    /// the `0.5 + 0.5 * n` tangent-space encoding.
    pub fn from_png_bytes(
        layers: [&[u8]; TERRAIN_NORMAL_LAYERS],
        id: u64,
    ) -> Result<Self, TerrainTextureError> {
        let mut decoded: [Option<Vec<u8>>; TERRAIN_NORMAL_LAYERS] = std::array::from_fn(|_| None);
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
        paths: [P; TERRAIN_NORMAL_LAYERS],
        id: u64,
    ) -> Result<Self, TerrainTextureError> {
        let mut buffers: [Option<Vec<u8>>; TERRAIN_NORMAL_LAYERS] = std::array::from_fn(|_| None);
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

    /// `1x1` fully flat normal layers: `(128, 128, 255, 255)`.
    ///
    /// Sampling these decodes to the 8-bit approximation of the `+Z`
    /// tangent-space normal, so a material can bind detail maps without a
    /// visible perturbation.
    pub fn flat() -> Self {
        let layers = std::array::from_fn(|_| vec![128, 128, 255, 255]);
        Self::from_rgba8_hashed(1, 1, layers).expect("flat terrain normal maps are valid")
    }

    pub fn width(&self) -> u32 {
        self.width
    }

    pub fn height(&self) -> u32 {
        self.height
    }

    /// Cache identity of these normal pixels.
    pub fn id(&self) -> u64 {
        self.id
    }

    pub fn mip_level_count(&self) -> u32 {
        self.mips.len() as u32
    }

    /// Mip levels from level 0 (full size) down to 1x1. Downsampling decodes,
    /// averages and renormalizes so every mip stays a valid normal map.
    pub fn mips(&self) -> &[TerrainNormalMip] {
        &self.mips
    }

    pub fn mip(&self, level: usize) -> Option<&TerrainNormalMip> {
        self.mips.get(level)
    }

    /// Stable FNV-1a 64-bit hash over a normal-specific domain tag, dimensions
    /// and all four layers. The tag keeps albedo and normal ids independent.
    pub fn hash_pixels(width: u32, height: u32, layers: &[Vec<u8>; TERRAIN_NORMAL_LAYERS]) -> u64 {
        const OFFSET_BASIS: u64 = 0xcbf2_9ce4_8422_2325;
        const PRIME: u64 = 0x0000_0100_0000_01b3;
        let mut hash = OFFSET_BASIS;
        let mut add = |bytes: &[u8]| {
            for byte in bytes {
                hash ^= u64::from(*byte);
                hash = hash.wrapping_mul(PRIME);
            }
        };
        add(b"oncraft-terrain-normal");
        add(&width.to_le_bytes());
        add(&height.to_le_bytes());
        add(&(TERRAIN_NORMAL_LAYERS as u32).to_le_bytes());
        for (index, layer) in layers.iter().enumerate() {
            add(&(index as u32).to_le_bytes());
            add(layer);
        }
        hash
    }
}

impl Default for TerrainNormalMaps {
    /// Deterministic height-noise normals generated with central differences.
    ///
    /// Sand gets a fine, shallow grain; grass a medium broken pattern; rock the
    /// strongest low-frequency ridges; snow only a faint drift. Values stay
    /// around the flat `+Z` normal so the splat palette and lighting range are
    /// preserved.
    fn default() -> Self {
        let size = DEFAULT_TERRAIN_NORMAL_SIZE;
        let layers = procedural_normal_layers(size, size);
        let id = Self::hash_pixels(size, size, &layers);
        Self::from_rgba8(size, size, layers, id).expect("default terrain normal maps are valid")
    }
}

fn decode_normal(encoded: &[u8]) -> Option<[f32; 3]> {
    if encoded.len() < 3 {
        return None;
    }
    let decode = |value: u8| f32::from(value) / 255.0 * 2.0 - 1.0;
    let normal = [decode(encoded[0]), decode(encoded[1]), decode(encoded[2])];
    let length = (normal[0] * normal[0] + normal[1] * normal[1] + normal[2] * normal[2]).sqrt();
    if length <= 1e-6 || !length.is_finite() {
        return Some([0.0, 0.0, 1.0]);
    }
    Some([normal[0] / length, normal[1] / length, normal[2] / length])
}

fn encode_normal(normal: [f32; 3]) -> [u8; 4] {
    let encode = |value: f32| ((0.5 + 0.5 * value).clamp(0.0, 1.0) * 255.0 + 0.5) as u8;
    [encode(normal[0]), encode(normal[1]), encode(normal[2]), 255]
}

fn generate_normal_mip_chain(
    width: u32,
    height: u32,
    layers: &[Vec<u8>; TERRAIN_NORMAL_LAYERS],
) -> Vec<TerrainNormalMip> {
    let mut levels = vec![TerrainNormalMip {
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
                downsample_normal_layer(
                    &source.layers[layer],
                    level_width,
                    level_height,
                    next_width,
                    next_height,
                )
            })
        };
        levels.push(TerrainNormalMip {
            width: next_width,
            height: next_height,
            layers: next_layers,
        });
        level_width = next_width;
        level_height = next_height;
    }
    levels
}

/// Decode, average and renormalize a 2x2 normal block with clamped edge
/// sampling. Unlike the albedo box filter this must not average encoded bytes
/// directly: that would shrink the normal and bias it toward flat.
fn downsample_normal_layer(
    source: &[u8],
    width: u32,
    height: u32,
    next_width: u32,
    next_height: u32,
) -> Vec<u8> {
    let mut target = Vec::with_capacity((next_width * next_height * 4) as usize);
    for y in 0..next_height {
        for x in 0..next_width {
            let mut sum = [0.0f32; 3];
            for offset_y in 0..2 {
                for offset_x in 0..2 {
                    let source_x = (x * 2 + offset_x).min(width - 1);
                    let source_y = (y * 2 + offset_y).min(height - 1);
                    let index = ((source_y * width + source_x) * 4) as usize;
                    let normal =
                        decode_normal(&source[index..index + 3]).unwrap_or([0.0, 0.0, 1.0]);
                    sum[0] += normal[0];
                    sum[1] += normal[1];
                    sum[2] += normal[2];
                }
            }
            let average = [sum[0] * 0.25, sum[1] * 0.25, sum[2] * 0.25];
            let length =
                (average[0] * average[0] + average[1] * average[1] + average[2] * average[2])
                    .sqrt();
            let normal = if length > 1e-6 && length.is_finite() {
                [
                    average[0] / length,
                    average[1] / length,
                    average[2] / length,
                ]
            } else {
                [0.0, 0.0, 1.0]
            };
            target.extend_from_slice(&encode_normal(normal));
        }
    }
    target
}

fn procedural_normal_layers(width: u32, height: u32) -> [Vec<u8>; TERRAIN_NORMAL_LAYERS] {
    std::array::from_fn(|layer| {
        let mut rgba = Vec::with_capacity((width * height * 4) as usize);
        for y in 0..height {
            for x in 0..width {
                let height_at = |offset_x: i64, offset_y: i64| {
                    let sample_x = (i64::from(x) + offset_x).rem_euclid(i64::from(width)) as u32;
                    let sample_y = (i64::from(y) + offset_y).rem_euclid(i64::from(height)) as u32;
                    normal_height(layer, sample_x, sample_y)
                };
                // Wrapped central differences keep the normal map tileable.
                let dx = (height_at(1, 0) - height_at(-1, 0)) * 0.5;
                let dy = (height_at(0, 1) - height_at(0, -1)) * 0.5;
                let strength = 4.0;
                let normal = [-dx * strength, -dy * strength, 1.0];
                let length =
                    (normal[0] * normal[0] + normal[1] * normal[1] + normal[2] * normal[2]).sqrt();
                let normal = [normal[0] / length, normal[1] / length, normal[2] / length];
                rgba.extend_from_slice(&encode_normal(normal));
            }
        }
        rgba
    })
}

/// Deterministic height field behind the procedural normal maps.
fn normal_height(layer: usize, x: u32, y: u32) -> f32 {
    let x = x as f32;
    let y = y as f32;
    let phase = layer as f32 * 1.7;
    match layer {
        // Fine warm sand grain.
        0 => {
            0.5 + 0.05 * (x * 0.9 + phase).sin()
                + 0.04 * (y * 1.1 - phase).cos()
                + 0.02 * (x * 0.3 + y * 0.7).sin()
        }
        // Broken grass clumps.
        1 => {
            0.5 + 0.10 * (x * 0.45 + phase).sin() * (y * 0.35 - phase).cos()
                + 0.05 * (x * 0.8 - y * 0.6).cos()
        }
        // Strong, low-frequency rock ridges.
        2 => {
            0.5 + 0.16 * (x * 0.32 + phase).sin()
                + 0.09 * (y * 0.27 - phase).cos()
                + 0.05 * ((x + y) * 0.9).sin()
        }
        // Faint snow drift.
        _ => 0.5 + 0.04 * (x * 0.6 + phase).sin() + 0.03 * (y * 0.5 - phase).cos(),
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
            let value = if noise.is_multiple_of(17) {
                178
            } else {
                192 + (noise % 42) as i32
            };
            [(value - 6) as u8, value as u8, (value - 10) as u8]
        }
        // Two-pixel rock checker with a fine crack.
        2 => {
            let checker = if (x / 2 + y / 2).is_multiple_of(2) {
                206
            } else {
                232
            };
            let value = if noise.is_multiple_of(23) {
                checker - 26
            } else {
                checker + (noise % 9) as i32
            };
            [value as u8, (value + 1) as u8, (value + 3) as u8]
        }
        // Mostly bright snow with sparse cool speckles.
        _ => {
            let value = if noise.is_multiple_of(19) {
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
            assert!(layer.as_chunks::<4>().0.iter().all(|pixel| pixel[3] == 255));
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

    fn decode_error(normal: [f32; 3]) -> f32 {
        let length = (normal[0] * normal[0] + normal[1] * normal[1] + normal[2] * normal[2]).sqrt();
        (length - 1.0).abs()
    }

    #[test]
    fn default_normal_maps_are_deterministic_tangent_space_and_mipped() {
        let left = TerrainNormalMaps::default();
        let right = TerrainNormalMaps::default();
        assert_eq!(left, right);
        assert_eq!(
            (DEFAULT_TERRAIN_NORMAL_SIZE, DEFAULT_TERRAIN_NORMAL_SIZE),
            (left.width(), left.height())
        );
        assert_eq!(left.id(), right.id());
        assert_eq!(6, left.mip_level_count());
        assert!(left.mips().iter().all(|mip| {
            mip.layers()
                .iter()
                .all(|layer| layer.len() == (mip.width() * mip.height() * 4) as usize)
        }));

        let first = left.mip(0).unwrap();
        for layer in first.layers() {
            assert!(layer.as_chunks::<4>().0.iter().all(|pixel| pixel[3] == 255));
            // Tangent-space normals must be mostly +Z, never fully sideways.
            assert!(layer.as_chunks::<4>().0.iter().all(|pixel| pixel[2] >= 96));
        }
        for mip in left.mips() {
            for layer in 0..TERRAIN_NORMAL_LAYERS {
                for y in 0..mip.height() {
                    for x in 0..mip.width() {
                        let normal = mip.normal_at(layer, x, y).unwrap();
                        assert!(decode_error(normal) < 2e-2, "{normal:?}");
                        assert!(normal[2] > 0.0);
                    }
                }
            }
        }
        // The four layers intentionally carry different detail.
        let layers = first.layers();
        assert_ne!(layers[0], layers[1]);
        assert_ne!(layers[1], layers[2]);
        assert_ne!(layers[2], layers[3]);
        // Detail must actually tilt some texels away from flat.
        assert!(layers.iter().all(|layer| layer
            .as_chunks::<4>()
            .0
            .iter()
            .any(|pixel| pixel[0].abs_diff(128) > 8 || pixel[1].abs_diff(128) > 8)));
    }

    #[test]
    fn flat_normal_map_stays_flat_through_the_mip_chain() {
        let normals = TerrainNormalMaps::flat();
        assert_eq!((1, 1), (normals.width(), normals.height()));
        assert_eq!(1, normals.mip_level_count());
        let normal = normals.mip(0).unwrap().normal_at(0, 0, 0).unwrap();
        assert!(normal[0].abs() < 0.02, "{normal:?}");
        assert!(normal[1].abs() < 0.02, "{normal:?}");
        assert!(normal[2] > 0.99, "{normal:?}");

        let layers = std::array::from_fn(|_| [128u8, 128, 255, 255].repeat(4));
        let normals = TerrainNormalMaps::from_rgba8(2, 2, layers, 5).unwrap();
        assert_eq!(2, normals.mip_level_count());
        for mip in normals.mips() {
            for layer in 0..TERRAIN_NORMAL_LAYERS {
                let normal = mip.normal_at(layer, 0, 0).unwrap();
                assert!(normal[0].abs() < 0.02 && normal[1].abs() < 0.02);
            }
        }
    }

    #[test]
    fn normal_mip_filter_renormalizes_instead_of_averaging_encoded_bytes() {
        // Two opposite tilts in one 2x2 block must cancel to a flat normal,
        // not average to the shorter encoded vector.
        let tilts = [
            [255u8, 128, 255, 255],
            [0, 128, 255, 255],
            [255, 128, 255, 255],
            [0, 128, 255, 255],
        ]
        .concat();
        let normals =
            TerrainNormalMaps::from_rgba8(2, 2, std::array::from_fn(|_| tilts.clone()), 1).unwrap();
        let mip = normals.mip(1).unwrap();
        assert_eq!((1, 1), (mip.width(), mip.height()));
        let normal = mip.normal_at(0, 0, 0).unwrap();
        assert!(normal[0].abs() < 0.02, "{normal:?}");
        assert!(normal[2] > 0.99, "{normal:?}");
        assert_eq!(255, mip.layer(0).unwrap()[3]);
    }

    #[test]
    fn invalid_normal_dimensions_sizes_and_pngs_are_rejected() {
        let layers = std::array::from_fn(|_| vec![128u8; 4]);
        assert_eq!(
            Err(TerrainTextureError::ZeroDimension),
            TerrainNormalMaps::from_rgba8(0, 1, layers.clone(), 1)
        );
        assert_eq!(
            Err(TerrainTextureError::LayerSizeMismatch {
                layer: 0,
                expected: 16,
                actual: 4,
            }),
            TerrainNormalMaps::from_rgba8(2, 2, layers, 1)
        );
        let rgba = [128, 128, 255, 255];
        let png = encode_png(1, 1, &rgba);
        let normals = TerrainNormalMaps::from_png_bytes([&png, &png, &png, &png], 42).unwrap();
        assert_eq!((1, 1), (normals.width(), normals.height()));
        assert_eq!(42, normals.id());
        assert_eq!(&rgba, normals.mip(0).unwrap().layer(0).unwrap());

        let large = encode_png(2, 2, &[128u8; 16]);
        assert_eq!(
            Err(TerrainTextureError::MixedDimensions {
                layer: 1,
                width: 2,
                height: 2,
            }),
            TerrainNormalMaps::from_png_bytes([&png, &large, &png, &png], 9)
        );
        assert!(TerrainNormalMaps::from_png_bytes([b"bad png", &png, &png, &png], 9).is_err());
    }

    #[test]
    fn normal_pixel_hash_is_stable_and_domain_separated() {
        let layers = std::array::from_fn(|layer| {
            let mut bytes = solid_layer(2, 2, [128, 128, 255, 255]);
            bytes[0] = layer as u8;
            bytes
        });
        let hash = TerrainNormalMaps::hash_pixels(2, 2, &layers);
        assert_eq!(hash, TerrainNormalMaps::hash_pixels(2, 2, &layers.clone()));
        assert_ne!(0, hash);
        let mut changed = layers.clone();
        changed[3][0] ^= 0x40;
        assert_ne!(hash, TerrainNormalMaps::hash_pixels(2, 2, &changed));
        let normals = TerrainNormalMaps::from_rgba8_hashed(2, 2, layers.clone()).unwrap();
        assert_eq!(hash, normals.id());

        // The same pixel bytes must not collide with the albedo id domain.
        let albedo_hash = TerrainTextures::hash_pixels(2, 2, &layers);
        assert_ne!(albedo_hash, hash);
    }
}
