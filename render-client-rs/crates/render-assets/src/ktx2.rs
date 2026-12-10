//! Разбор KTX2-контейнера для уже сжатых текстур.
//!
//! Модуль читает стандартный KTX2 (Khronos Texture 2.0) без `unsafe` и без
//! runtime-кодера: payload'ы уровней копируются в GPU как есть. Поддержаны
//! только форматы, которые напрямую отображаются в [`wgpu::TextureFormat`];
//! всё остальное отклоняется явной ошибкой, без догадок и transcode'а.
//!
//! # Что проверяется
//!
//! - 12-байтовый идентификатор `«KTX 20»\r\n\x1A\n`;
//! - фиксированный 80-байтовый заголовок и все поля index'а;
//! - `levelCount` (0 допустим только для несжатых форматов), порядок уровней
//!   и максимально возможное число mip'ов для размеров текстуры;
//! - границы DFD/KVD/SGD, `dfdTotalSize == dfdByteLength`;
//! - границы, выравнивание `lcm(texel_block_size, 4)` и точная длина данных
//!   каждого уровня (с учётом слоёв и граней);
//! - отсутствие перекрытия секций;
//! - `uncompressedByteLength == byteLength` при
//!   `supercompressionScheme == 0`.
//!
//! Supercompression (BasisLZ/Zstandard/ZLIB) не поддерживается: для неё нужен
//! декодер/transcoder, а этот слой принципиально не кодирует и не декодирует
//! блоки. 3D-текстуры и cubemap-массивы тоже отклоняются; 2D, 2D-массив и
//! одиночный cubemap загружаются.

use std::fmt;

/// Идентификатор KTX2: `«KTX 20»\r\n\x1A\n`.
pub const KTX2_IDENTIFIER: [u8; 12] = [
    0xAB, 0x4B, 0x54, 0x58, 0x20, 0x32, 0x30, 0xBB, 0x0D, 0x0A, 0x1A, 0x0A,
];

/// Размер фиксированного заголовка KTX2.
pub const KTX2_HEADER_SIZE: usize = 80;

/// Размер одной записи level index.
pub const KTX2_LEVEL_INDEX_ENTRY_SIZE: usize = 24;

/// Максимальное число mip-уровней, которое может описать `u32`-размер.
pub const KTX2_MAX_LEVELS: u32 = 32;

/// Быстрая проверка магии без полного разбора.
pub fn is_ktx2(bytes: &[u8]) -> bool {
    bytes.starts_with(&KTX2_IDENTIFIER)
}

/// Формат KTX2-текстуры, который слой умеет отдать в wgpu как есть.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Ktx2Format {
    Rgba8Unorm,
    Rgba8UnormSrgb,
    Bc3RgbaUnorm,
    Bc3RgbaUnormSrgb,
    Bc4RUnorm,
    Bc5RgUnorm,
    Bc6hRgbUfloat,
    Bc6hRgbFloat,
    Bc7RgbaUnorm,
    Bc7RgbaUnormSrgb,
}

impl Ktx2Format {
    /// Отобразить `VkFormat` в поддерживаемый формат; `None` — формат не
    /// поддерживается (никакого неявного fallback'а нет).
    pub fn from_vk_format(vk_format: u32) -> Option<Self> {
        match vk_format {
            37 => Some(Self::Rgba8Unorm),
            43 => Some(Self::Rgba8UnormSrgb),
            137 => Some(Self::Bc3RgbaUnorm),
            138 => Some(Self::Bc3RgbaUnormSrgb),
            139 => Some(Self::Bc4RUnorm),
            141 => Some(Self::Bc5RgUnorm),
            143 => Some(Self::Bc6hRgbUfloat),
            144 => Some(Self::Bc6hRgbFloat),
            145 => Some(Self::Bc7RgbaUnorm),
            146 => Some(Self::Bc7RgbaUnormSrgb),
            _ => None,
        }
    }

    /// Обратное отображение в `VkFormat`.
    pub fn vk_format(self) -> u32 {
        match self {
            Self::Rgba8Unorm => 37,
            Self::Rgba8UnormSrgb => 43,
            Self::Bc3RgbaUnorm => 137,
            Self::Bc3RgbaUnormSrgb => 138,
            Self::Bc4RUnorm => 139,
            Self::Bc5RgUnorm => 141,
            Self::Bc6hRgbUfloat => 143,
            Self::Bc6hRgbFloat => 144,
            Self::Bc7RgbaUnorm => 145,
            Self::Bc7RgbaUnormSrgb => 146,
        }
    }

    /// Формат wgpu, в который загружается текстура.
    pub fn wgpu_format(self) -> wgpu::TextureFormat {
        match self {
            Self::Rgba8Unorm => wgpu::TextureFormat::Rgba8Unorm,
            Self::Rgba8UnormSrgb => wgpu::TextureFormat::Rgba8UnormSrgb,
            Self::Bc3RgbaUnorm => wgpu::TextureFormat::Bc3RgbaUnorm,
            Self::Bc3RgbaUnormSrgb => wgpu::TextureFormat::Bc3RgbaUnormSrgb,
            Self::Bc4RUnorm => wgpu::TextureFormat::Bc4RUnorm,
            Self::Bc5RgUnorm => wgpu::TextureFormat::Bc5RgUnorm,
            Self::Bc6hRgbUfloat => wgpu::TextureFormat::Bc6hRgbUfloat,
            Self::Bc6hRgbFloat => wgpu::TextureFormat::Bc6hRgbFloat,
            Self::Bc7RgbaUnorm => wgpu::TextureFormat::Bc7RgbaUnorm,
            Self::Bc7RgbaUnormSrgb => wgpu::TextureFormat::Bc7RgbaUnormSrgb,
        }
    }

    /// Человекочитаемое имя для логов и CLI.
    pub fn name(self) -> &'static str {
        match self {
            Self::Rgba8Unorm => "RGBA8 UNORM",
            Self::Rgba8UnormSrgb => "RGBA8 sRGB",
            Self::Bc3RgbaUnorm => "BC3 UNORM",
            Self::Bc3RgbaUnormSrgb => "BC3 sRGB",
            Self::Bc4RUnorm => "BC4 UNORM",
            Self::Bc5RgUnorm => "BC5 UNORM",
            Self::Bc6hRgbUfloat => "BC6H UFLOAT",
            Self::Bc6hRgbFloat => "BC6H SFLOAT",
            Self::Bc7RgbaUnorm => "BC7 UNORM",
            Self::Bc7RgbaUnormSrgb => "BC7 sRGB",
        }
    }

    /// Блочный ли формат (BC*).
    pub fn is_compressed(self) -> bool {
        !matches!(self, Self::Rgba8Unorm | Self::Rgba8UnormSrgb)
    }

    /// Размер texel-блока в пикселях.
    pub fn block_dimensions(self) -> (u32, u32) {
        if self.is_compressed() {
            (4, 4)
        } else {
            (1, 1)
        }
    }

    /// Размер texel-блока в байтах (для RGBA8 — 4 байта на пиксель).
    pub fn block_bytes(self) -> u32 {
        match self {
            Self::Rgba8Unorm | Self::Rgba8UnormSrgb => 4,
            Self::Bc4RUnorm => 8,
            Self::Bc3RgbaUnorm
            | Self::Bc3RgbaUnormSrgb
            | Self::Bc5RgUnorm
            | Self::Bc6hRgbUfloat
            | Self::Bc6hRgbFloat
            | Self::Bc7RgbaUnorm
            | Self::Bc7RgbaUnormSrgb => 16,
        }
    }
}

impl fmt::Display for Ktx2Format {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(self.name())
    }
}

/// Один mip-уровень KTX2. `data` — все слои и грани, плотно упакованные.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ktx2Level<'a> {
    /// Номер уровня: 0 — базовый, дальше по уменьшению.
    pub level: u32,
    pub width: u32,
    pub height: u32,
    /// Всегда 1: 3D-текстуры отклоняются.
    pub depth: u32,
    pub data: &'a [u8],
}

/// Разобранный KTX2-контейнер, заимствующий исходный payload.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ktx2Texture<'a> {
    /// Ширина базового уровня.
    pub width: u32,
    /// Высота базового уровня.
    pub height: u32,
    /// Глубина: 1 для 2D; 3D-текстуры отклоняются.
    pub depth: u32,
    /// Число array-слоёв; 1 для не-массива.
    pub layers: u32,
    /// 1 для обычной текстуры, 6 для cubemap.
    pub faces: u32,
    /// `VkFormat` из заголовка.
    pub vk_format: u32,
    /// Поддерживаемый формат, отображённый в wgpu.
    pub format: Ktx2Format,
    /// `supercompressionScheme`; сейчас всегда 0.
    pub supercompression_scheme: u32,
    /// `KTXorientation`, если он есть в key/value data (например `"rd"`).
    /// Значение информационное: uploader не переворачивает строки.
    pub orientation: Option<String>,
    /// Уровни от базового к самому маленькому.
    pub levels: Vec<Ktx2Level<'a>>,
}

impl<'a> Ktx2Texture<'a> {
    /// Число mip-уровней.
    pub fn mip_levels(&self) -> u32 {
        u32::try_from(self.levels.len()).unwrap_or(u32::MAX)
    }

    /// Число образов (array-слои × грани), которое уходит в
    /// `depth_or_array_layers`.
    pub fn image_layers(&self) -> u64 {
        u64::from(self.layers) * u64::from(self.faces)
    }

    /// Cubemap ли это.
    pub fn is_cubemap(&self) -> bool {
        self.faces == 6
    }

    /// Сжатый ли формат.
    pub fn is_compressed(&self) -> bool {
        self.format.is_compressed()
    }

    /// Уровень по индексу.
    pub fn level(&self, level: u32) -> Option<&Ktx2Level<'a>> {
        self.levels.get(usize::try_from(level).ok()?)
    }
}

/// Стабильная ошибка разбора KTX2.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Ktx2Error {
    /// Payload пуст.
    Empty,
    /// Идентификатор не `«KTX 20»\r\n\x1A\n`.
    BadMagic,
    /// Идентификатор похож на KTX, но версия не 2.0 (например KTX1).
    UnsupportedVersion { major: u8, minor: u8 },
    /// Файл короче обязательного поля.
    Truncated {
        what: &'static str,
        offset: usize,
        needed: usize,
    },
    /// `VkFormat`, который слой не умеет загружать.
    UnsupportedVkFormat(u32),
    /// Supercompression требует декодера/transcoder'а.
    UnsupportedSupercompression(u32),
    /// `typeSize` не соответствует формату.
    UnsupportedTypeSize {
        format: &'static str,
        type_size: u32,
    },
    /// `pixelWidth == 0`.
    ZeroWidth,
    /// `pixelHeight == 0` у блочно-сжатого формата.
    ZeroHeightForCompressed,
    /// 3D-текстуры не входят в эту волну.
    UnsupportedDepth(u32),
    /// `faceCount` не 1 и не 6.
    UnsupportedFaceCount(u32),
    /// Cubemap-массивы не входят в эту волну.
    UnsupportedCubemapArray { layers: u32, faces: u32 },
    /// У cubemap ширина не равна высоте.
    CubemapNotSquare { width: u32, height: u32 },
    /// `levelCount` больше максимально возможного для размеров текстуры.
    LevelCountTooLarge { count: u32, max: u32 },
    /// `levelCount == 0` запрещён для блочно-сжатых форматов.
    LevelCountZeroForCompressed,
    /// Секция (DFD/KVD/SGD) выходит за файл.
    SectionOutOfRange {
        section: &'static str,
        offset: u64,
        length: u64,
        file_size: usize,
    },
    /// Неверная структура секции.
    MalformedSection {
        section: &'static str,
        reason: &'static str,
    },
    /// Данные уровня выходят за файл.
    LevelOutOfRange {
        level: u32,
        offset: u64,
        length: u64,
        file_size: usize,
    },
    /// Начало данных уровня не выровнено на `alignment`.
    LevelMisaligned {
        level: u32,
        offset: u64,
        alignment: u64,
    },
    /// `byteLength` не совпадает с ожидаемым размером изображения.
    LevelLengthMismatch {
        level: u32,
        actual: u64,
        expected: u64,
    },
    /// `uncompressedByteLength` не совпадает с `byteLength`.
    LevelUncompressedLengthMismatch {
        level: u32,
        actual: u64,
        byte_length: u64,
    },
    /// Секции/уровни перекрываются.
    LevelOverlap(u32),
    /// Арифметика размеров переполнилась.
    ArithmeticOverflow(&'static str),
}

impl fmt::Display for Ktx2Error {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Empty => formatter.write_str("KTX2 payload is empty"),
            Self::BadMagic => formatter.write_str("bad KTX2 identifier"),
            Self::UnsupportedVersion { major, minor } => write!(
                formatter,
                "unsupported KTX version {major}.{minor}, expected 2.0"
            ),
            Self::Truncated {
                what,
                offset,
                needed,
            } => write!(
                formatter,
                "truncated {what} at offset {offset}, need {needed} bytes"
            ),
            Self::UnsupportedVkFormat(vk_format) => {
                write!(formatter, "unsupported KTX2 VkFormat {vk_format}")
            }
            Self::UnsupportedSupercompression(scheme) => write!(
                formatter,
                "unsupported KTX2 supercompression scheme {scheme}; no transcoder is built in"
            ),
            Self::UnsupportedTypeSize { format, type_size } => write!(
                formatter,
                "unsupported KTX2 typeSize {type_size} for {format}, expected 1"
            ),
            Self::ZeroWidth => formatter.write_str("KTX2 pixelWidth must not be 0"),
            Self::ZeroHeightForCompressed => {
                formatter.write_str("KTX2 pixelHeight must not be 0 for block-compressed formats")
            }
            Self::UnsupportedDepth(depth) => {
                write!(formatter, "unsupported KTX2 pixelDepth {depth}; only 2D is supported")
            }
            Self::UnsupportedFaceCount(faces) => {
                write!(formatter, "unsupported KTX2 faceCount {faces}, expected 1 or 6")
            }
            Self::UnsupportedCubemapArray { layers, faces } => write!(
                formatter,
                "cubemap arrays are not supported (layers {layers}, faces {faces})"
            ),
            Self::CubemapNotSquare { width, height } => write!(
                formatter,
                "KTX2 cubemap must be square, got {width}x{height}"
            ),
            Self::LevelCountTooLarge { count, max } => write!(
                formatter,
                "KTX2 levelCount {count} exceeds the maximum {max} for these dimensions"
            ),
            Self::LevelCountZeroForCompressed => formatter.write_str(
                "KTX2 levelCount 0 is not allowed for block-compressed formats",
            ),
            Self::SectionOutOfRange {
                section,
                offset,
                length,
                file_size,
            } => write!(
                formatter,
                "KTX2 {section} range {offset}+{length} is outside {file_size} bytes"
            ),
            Self::MalformedSection { section, reason } => {
                write!(formatter, "malformed KTX2 {section}: {reason}")
            }
            Self::LevelOutOfRange {
                level,
                offset,
                length,
                file_size,
            } => write!(
                formatter,
                "KTX2 level {level} range {offset}+{length} is outside {file_size} bytes"
            ),
            Self::LevelMisaligned {
                level,
                offset,
                alignment,
            } => write!(
                formatter,
                "KTX2 level {level} starts at {offset}, not aligned to {alignment}"
            ),
            Self::LevelLengthMismatch {
                level,
                actual,
                expected,
            } => write!(
                formatter,
                "KTX2 level {level} has {actual} bytes, expected {expected}"
            ),
            Self::LevelUncompressedLengthMismatch {
                level,
                actual,
                byte_length,
            } => write!(
                formatter,
                "KTX2 level {level} uncompressedByteLength {actual} does not match byteLength {byte_length}"
            ),
            Self::LevelOverlap(level) => {
                write!(formatter, "KTX2 level {level} overlaps another section")
            }
            Self::ArithmeticOverflow(what) => {
                write!(formatter, "KTX2 {what} arithmetic overflowed")
            }
        }
    }
}

impl std::error::Error for Ktx2Error {}

/// Разобрать и провалидировать KTX2-контейнер.
pub fn parse_ktx2(bytes: &[u8]) -> Result<Ktx2Texture<'_>, Ktx2Error> {
    if bytes.is_empty() {
        return Err(Ktx2Error::Empty);
    }
    if bytes.len() < KTX2_IDENTIFIER.len() {
        return Err(Ktx2Error::Truncated {
            what: "KTX2 identifier",
            offset: bytes.len(),
            needed: KTX2_IDENTIFIER.len(),
        });
    }
    if !bytes.starts_with(&KTX2_IDENTIFIER) {
        // Distinguish an older KTX version from arbitrary non-KTX bytes: same
        // wrapper bytes, different "major.minor" digits at offsets 5/6.
        if bytes[1..5] == KTX2_IDENTIFIER[1..5] && bytes[7..12] == KTX2_IDENTIFIER[7..12] {
            return Err(Ktx2Error::UnsupportedVersion {
                major: bytes[5],
                minor: bytes[6],
            });
        }
        return Err(Ktx2Error::BadMagic);
    }
    if bytes.len() < KTX2_HEADER_SIZE {
        return Err(Ktx2Error::Truncated {
            what: "KTX2 header",
            offset: bytes.len(),
            needed: KTX2_HEADER_SIZE,
        });
    }

    let vk_format = read_u32(bytes, 12)?;
    let type_size = read_u32(bytes, 16)?;
    let pixel_width = read_u32(bytes, 20)?;
    let pixel_height = read_u32(bytes, 24)?;
    let pixel_depth = read_u32(bytes, 28)?;
    let layer_count = read_u32(bytes, 32)?;
    let face_count = read_u32(bytes, 36)?;
    let raw_level_count = read_u32(bytes, 40)?;
    let supercompression_scheme = read_u32(bytes, 44)?;
    let dfd_offset = read_u32(bytes, 48)?;
    let dfd_length = read_u32(bytes, 52)?;
    let kvd_offset = read_u32(bytes, 56)?;
    let kvd_length = read_u32(bytes, 60)?;
    let sgd_offset = read_u64(bytes, 64)?;
    let sgd_length = read_u64(bytes, 72)?;

    let format =
        Ktx2Format::from_vk_format(vk_format).ok_or(Ktx2Error::UnsupportedVkFormat(vk_format))?;
    if supercompression_scheme != 0 {
        return Err(Ktx2Error::UnsupportedSupercompression(
            supercompression_scheme,
        ));
    }
    if type_size != 1 {
        return Err(Ktx2Error::UnsupportedTypeSize {
            format: format.name(),
            type_size,
        });
    }
    if pixel_width == 0 {
        return Err(Ktx2Error::ZeroWidth);
    }
    if pixel_depth != 0 {
        return Err(Ktx2Error::UnsupportedDepth(pixel_depth));
    }
    let compressed = format.is_compressed();
    let height = if pixel_height == 0 {
        if compressed {
            return Err(Ktx2Error::ZeroHeightForCompressed);
        }
        1
    } else {
        pixel_height
    };
    let level_count = if raw_level_count == 0 {
        if compressed {
            return Err(Ktx2Error::LevelCountZeroForCompressed);
        }
        1
    } else {
        raw_level_count
    };
    let max_levels = KTX2_MAX_LEVELS - pixel_width.max(height).leading_zeros();
    if level_count > max_levels {
        return Err(Ktx2Error::LevelCountTooLarge {
            count: level_count,
            max: max_levels,
        });
    }
    let layers = layer_count.max(1);
    if face_count != 1 && face_count != 6 {
        return Err(Ktx2Error::UnsupportedFaceCount(face_count));
    }
    if face_count == 6 {
        if layers > 1 {
            return Err(Ktx2Error::UnsupportedCubemapArray {
                layers,
                faces: face_count,
            });
        }
        if pixel_width != height {
            return Err(Ktx2Error::CubemapNotSquare {
                width: pixel_width,
                height,
            });
        }
    }

    let index_start = KTX2_HEADER_SIZE;
    let index_size = usize::try_from(level_count)
        .ok()
        .and_then(|count| count.checked_mul(KTX2_LEVEL_INDEX_ENTRY_SIZE))
        .ok_or(Ktx2Error::ArithmeticOverflow("level index size"))?;
    let index_end = index_start
        .checked_add(index_size)
        .ok_or(Ktx2Error::ArithmeticOverflow("level index size"))?;
    if index_end > bytes.len() {
        return Err(Ktx2Error::SectionOutOfRange {
            section: "level index",
            offset: index_start as u64,
            length: index_size as u64,
            file_size: bytes.len(),
        });
    }

    if dfd_length == 0 {
        return Err(Ktx2Error::MalformedSection {
            section: "data format descriptor",
            reason: "dfdByteLength must not be 0",
        });
    }
    let (dfd_start, dfd_end) = checked_region(
        "data format descriptor",
        u64::from(dfd_offset),
        u64::from(dfd_length),
        bytes.len(),
    )?;
    if dfd_length < 4 {
        return Err(Ktx2Error::MalformedSection {
            section: "data format descriptor",
            reason: "too short for dfdTotalSize",
        });
    }
    let dfd_total = read_u32(bytes, dfd_start)?;
    if dfd_total != dfd_length {
        return Err(Ktx2Error::MalformedSection {
            section: "data format descriptor",
            reason: "dfdTotalSize does not match dfdByteLength",
        });
    }

    let (kvd_start, kvd_end) = if kvd_length == 0 {
        if kvd_offset != 0 {
            return Err(Ktx2Error::MalformedSection {
                section: "key/value data",
                reason: "kvdByteOffset must be 0 when kvdByteLength is 0",
            });
        }
        (0, 0)
    } else {
        checked_region(
            "key/value data",
            u64::from(kvd_offset),
            u64::from(kvd_length),
            bytes.len(),
        )?
    };

    if sgd_length != 0 {
        return Err(Ktx2Error::MalformedSection {
            section: "supercompression global data",
            reason: "must be empty when supercompressionScheme is 0",
        });
    }
    if sgd_offset != 0 {
        return Err(Ktx2Error::MalformedSection {
            section: "supercompression global data",
            reason: "sgdByteOffset must be 0 when sgdByteLength is 0",
        });
    }

    let orientation = if kvd_length == 0 {
        None
    } else {
        parse_orientation(&bytes[kvd_start..kvd_end])?
    };

    let mut levels = Vec::with_capacity(usize::try_from(level_count).expect("level count"));
    let mut regions: Vec<(u64, u64, Option<u32>)> = vec![
        (0, index_end as u64, None),
        (dfd_start as u64, dfd_end as u64, None),
    ];
    if kvd_length != 0 {
        regions.push((kvd_start as u64, kvd_end as u64, None));
    }

    for level in 0..level_count {
        let entry =
            index_start + usize::try_from(level).expect("level") * KTX2_LEVEL_INDEX_ENTRY_SIZE;
        let byte_offset = read_u64(bytes, entry)?;
        let byte_length = read_u64(bytes, entry + 8)?;
        let uncompressed_length = read_u64(bytes, entry + 16)?;

        let width = mip_extent(pixel_width, level);
        let height = mip_extent(height, level);
        let expected = expected_level_bytes(format, width, height, layers, face_count)?;
        if byte_length != expected {
            return Err(Ktx2Error::LevelLengthMismatch {
                level,
                actual: byte_length,
                expected,
            });
        }
        if uncompressed_length != byte_length {
            return Err(Ktx2Error::LevelUncompressedLengthMismatch {
                level,
                actual: uncompressed_length,
                byte_length,
            });
        }

        let alignment = u64::from(format.block_bytes()).max(4);
        if byte_offset % alignment != 0 {
            return Err(Ktx2Error::LevelMisaligned {
                level,
                offset: byte_offset,
                alignment,
            });
        }

        let (start, end) = checked_region("level data", byte_offset, byte_length, bytes.len())
            .map_err(|_| Ktx2Error::LevelOutOfRange {
                level,
                offset: byte_offset,
                length: byte_length,
                file_size: bytes.len(),
            })?;
        regions.push((start as u64, end as u64, Some(level)));
        levels.push(Ktx2Level {
            level,
            width,
            height,
            depth: 1,
            data: &bytes[start..end],
        });
    }

    regions.sort_unstable();
    for pair in regions.windows(2) {
        let (_, left_end, left_level) = pair[0];
        let (right_start, _, right_level) = pair[1];
        if right_start < left_end {
            let level = match (left_level, right_level) {
                (Some(left), Some(right)) => Some(left.max(right)),
                (Some(level), None) | (None, Some(level)) => Some(level),
                (None, None) => None,
            };
            return match level {
                Some(level) => Err(Ktx2Error::LevelOverlap(level)),
                None => Err(Ktx2Error::MalformedSection {
                    section: "index",
                    reason: "sections overlap",
                }),
            };
        }
    }

    Ok(Ktx2Texture {
        width: pixel_width,
        height,
        depth: 1,
        layers,
        faces: face_count,
        vk_format,
        format,
        supercompression_scheme,
        orientation,
        levels,
    })
}

fn checked_region(
    section: &'static str,
    offset: u64,
    length: u64,
    file_size: usize,
) -> Result<(usize, usize), Ktx2Error> {
    let out_of_range = || Ktx2Error::SectionOutOfRange {
        section,
        offset,
        length,
        file_size,
    };
    let start = usize::try_from(offset).map_err(|_| out_of_range())?;
    let length = usize::try_from(length).map_err(|_| out_of_range())?;
    let end = start.checked_add(length).ok_or_else(out_of_range)?;
    if end > file_size {
        return Err(out_of_range());
    }
    Ok((start, end))
}

fn mip_extent(base: u32, level: u32) -> u32 {
    base.checked_shr(level).unwrap_or(0).max(1)
}

fn expected_level_bytes(
    format: Ktx2Format,
    width: u32,
    height: u32,
    layers: u32,
    faces: u32,
) -> Result<u64, Ktx2Error> {
    let (block_width, block_height) = format.block_dimensions();
    let image_bytes = if format.is_compressed() {
        u64::from(width.div_ceil(block_width))
            .checked_mul(u64::from(height.div_ceil(block_height)))
            .and_then(|blocks| blocks.checked_mul(u64::from(format.block_bytes())))
    } else {
        u64::from(width)
            .checked_mul(u64::from(height))
            .and_then(|pixels| pixels.checked_mul(4))
    }
    .ok_or(Ktx2Error::ArithmeticOverflow("level image size"))?;
    image_bytes
        .checked_mul(u64::from(layers))
        .and_then(|bytes| bytes.checked_mul(u64::from(faces)))
        .ok_or(Ktx2Error::ArithmeticOverflow("level data size"))
}

fn parse_orientation(kvd: &[u8]) -> Result<Option<String>, Ktx2Error> {
    let malformed = |reason| Ktx2Error::MalformedSection {
        section: "key/value data",
        reason,
    };
    let mut cursor = 0usize;
    let mut orientation = None;
    while cursor < kvd.len() {
        let header = kvd
            .get(cursor..cursor + 4)
            .ok_or_else(|| malformed("truncated keyAndValueByteLength"))?;
        let length = usize::try_from(u32::from_le_bytes([
            header[0], header[1], header[2], header[3],
        ]))
        .map_err(|_| malformed("keyAndValueByteLength"))?;
        cursor += 4;
        let end = cursor
            .checked_add(length)
            .ok_or_else(|| malformed("keyAndValueByteLength"))?;
        let entry = kvd
            .get(cursor..end)
            .ok_or_else(|| malformed("key/value entry is truncated"))?;
        let key_end = entry
            .iter()
            .position(|byte| *byte == 0)
            .ok_or_else(|| malformed("key has no NUL terminator"))?;
        let key =
            std::str::from_utf8(&entry[..key_end]).map_err(|_| malformed("key is not UTF-8"))?;
        if key == "KTXorientation" {
            let value = &entry[key_end + 1..];
            let value_end = value
                .iter()
                .position(|byte| *byte == 0)
                .unwrap_or(value.len());
            orientation = Some(
                std::str::from_utf8(&value[..value_end])
                    .map_err(|_| malformed("KTXorientation is not UTF-8"))?
                    .to_owned(),
            );
        }
        cursor = end
            .checked_add(3)
            .map(|value| value & !3)
            .ok_or_else(|| malformed("key/value padding"))?;
        if cursor > kvd.len() {
            return Err(malformed("key/value padding exceeds kvdByteLength"));
        }
    }
    Ok(orientation)
}

fn read_u32(bytes: &[u8], offset: usize) -> Result<u32, Ktx2Error> {
    let slice = bytes.get(offset..offset + 4).ok_or(Ktx2Error::Truncated {
        what: "u32",
        offset,
        needed: 4,
    })?;
    Ok(u32::from_le_bytes([slice[0], slice[1], slice[2], slice[3]]))
}

fn read_u64(bytes: &[u8], offset: usize) -> Result<u64, Ktx2Error> {
    let slice = bytes.get(offset..offset + 8).ok_or(Ktx2Error::Truncated {
        what: "u64",
        offset,
        needed: 8,
    })?;
    Ok(u64::from_le_bytes([
        slice[0], slice[1], slice[2], slice[3], slice[4], slice[5], slice[6], slice[7],
    ]))
}

#[cfg(test)]
mod tests {
    #[allow(clippy::duplicate_mod)]
    #[path = "../../../tests/support/ktx2_builder.rs"]
    mod fixture;

    use super::*;

    fn params() -> fixture::Params {
        fixture::Params {
            width: 8,
            height: 8,
            level_count: 2,
            ..fixture::Params::default()
        }
    }

    fn parse(bytes: &[u8]) -> Ktx2Texture<'_> {
        parse_ktx2(bytes).expect("valid KTX2 fixture")
    }

    #[test]
    fn parses_rgba8_with_two_mips() {
        let bytes = fixture::build(&params());
        let texture = parse(&bytes);
        assert_eq!((8, 8), (texture.width, texture.height));
        assert_eq!(1, texture.layers);
        assert_eq!(1, texture.faces);
        assert_eq!(2, texture.mip_levels());
        assert_eq!(Ktx2Format::Rgba8Unorm, texture.format);
        assert_eq!(fixture::VK_FORMAT_R8G8B8A8_UNORM, texture.vk_format);
        assert_eq!(8 * 8 * 4, texture.levels[0].data.len());
        assert_eq!(4 * 4 * 4, texture.levels[1].data.len());
        assert_eq!((4, 4), (texture.levels[1].width, texture.levels[1].height));
        assert_eq!(1, texture.levels[0].data[0], "level 0 fill");
        assert_eq!(2, texture.levels[1].data[0], "level 1 fill");
    }

    #[test]
    fn parses_odd_sized_rgba8_mip_chain() {
        let bytes = fixture::build(&fixture::Params {
            width: 5,
            height: 3,
            level_count: 3,
            ..fixture::Params::default()
        });
        let texture = parse(&bytes);
        let extents: Vec<(u32, u32)> = texture
            .levels
            .iter()
            .map(|level| (level.width, level.height))
            .collect();
        assert_eq!(vec![(5, 3), (2, 1), (1, 1)], extents);
        assert_eq!(5 * 3 * 4, texture.levels[0].data.len());
        assert_eq!(8, texture.levels[1].data.len(), "2x1 RGBA8");
        assert_eq!(4, texture.levels[2].data.len(), "1x1 RGBA8");
    }

    #[test]
    fn parses_bc7_and_bc5_block_payloads() {
        let bc7 = fixture::build(&fixture::Params {
            vk_format: fixture::VK_FORMAT_BC7_SRGB_BLOCK,
            width: 8,
            height: 8,
            level_count: 2,
            ..fixture::Params::default()
        });
        let texture = parse(&bc7);
        assert_eq!(Ktx2Format::Bc7RgbaUnormSrgb, texture.format);
        assert_eq!(64, texture.levels[0].data.len(), "4 BC7 blocks");
        assert_eq!(16, texture.levels[1].data.len(), "1 BC7 block");

        let bc5 = fixture::build(&fixture::Params {
            vk_format: fixture::VK_FORMAT_BC5_UNORM_BLOCK,
            width: 8,
            height: 4,
            level_count: 1,
            ..fixture::Params::default()
        });
        let texture = parse(&bc5);
        assert_eq!(Ktx2Format::Bc5RgUnorm, texture.format);
        assert_eq!(
            Ktx2Format::Bc5RgUnorm.wgpu_format(),
            wgpu::TextureFormat::Bc5RgUnorm
        );
        assert_eq!(32, texture.levels[0].data.len(), "2 BC5 blocks");
    }

    #[test]
    fn parses_single_cubemap_and_array_layers() {
        let cubemap = fixture::build(&fixture::Params {
            width: 4,
            height: 4,
            faces: 6,
            level_count: 1,
            ..fixture::Params::default()
        });
        let texture = parse(&cubemap);
        assert!(texture.is_cubemap());
        assert_eq!(6, texture.image_layers());
        assert_eq!(6 * 4 * 4 * 4, texture.levels[0].data.len());

        let array = fixture::build(&fixture::Params {
            width: 4,
            height: 4,
            layers: 3,
            level_count: 1,
            ..fixture::Params::default()
        });
        let texture = parse(&array);
        assert_eq!(3, texture.layers);
        assert_eq!(3, texture.image_layers());
        assert_eq!(3 * 4 * 4 * 4, texture.levels[0].data.len());
    }

    #[test]
    fn parses_orientation_metadata() {
        let bytes = fixture::build(&fixture::Params {
            width: 4,
            height: 4,
            orientation: Some("rd"),
            ..fixture::Params::default()
        });
        assert_eq!(Some("rd".to_owned()), parse(&bytes).orientation);
    }

    #[test]
    fn rejects_bad_magic_and_truncation() {
        assert_eq!(Err(Ktx2Error::Empty), parse_ktx2(b""));
        assert_eq!(Err(Ktx2Error::BadMagic), parse_ktx2(b"not a texture"));

        let mut bytes = fixture::build(&params());
        fixture::corrupt_magic(&mut bytes);
        assert_eq!(Err(Ktx2Error::BadMagic), parse_ktx2(&bytes));

        let mut ktx1 = fixture::build(&params());
        ktx1[5] = b'1';
        ktx1[6] = b'1';
        assert_eq!(
            Err(Ktx2Error::UnsupportedVersion {
                major: b'1',
                minor: b'1'
            }),
            parse_ktx2(&ktx1)
        );

        let mut truncated = fixture::build(&params());
        truncated.truncate(40);
        assert!(matches!(
            parse_ktx2(&truncated),
            Err(Ktx2Error::Truncated { .. })
        ));

        let bytes = fixture::build(&params());
        assert!(parse_ktx2(&bytes[..bytes.len() - 1]).is_err());
    }

    #[test]
    fn rejects_unsupported_formats_and_supercompression() {
        let mut bytes = fixture::build(&params());
        fixture::write_u32(&mut bytes, 12, 131); // BC1 is deliberately unsupported.
        assert_eq!(Err(Ktx2Error::UnsupportedVkFormat(131)), parse_ktx2(&bytes));

        let mut bytes = fixture::build(&params());
        fixture::write_u32(&mut bytes, 44, 2);
        assert_eq!(
            Err(Ktx2Error::UnsupportedSupercompression(2)),
            parse_ktx2(&bytes)
        );
    }

    #[test]
    fn rejects_bad_type_size_and_level_counts() {
        let mut bytes = fixture::build(&params());
        fixture::write_u32(&mut bytes, 16, 2);
        assert!(matches!(
            parse_ktx2(&bytes),
            Err(Ktx2Error::UnsupportedTypeSize { type_size: 2, .. })
        ));

        let mut bytes = fixture::build(&params());
        fixture::write_u32(&mut bytes, 40, 40);
        assert!(matches!(
            parse_ktx2(&bytes),
            Err(Ktx2Error::LevelCountTooLarge { count: 40, .. })
        ));

        let bc7 = fixture::build(&fixture::Params {
            vk_format: fixture::VK_FORMAT_BC7_UNORM_BLOCK,
            width: 8,
            height: 8,
            level_count: 0,
            ..fixture::Params::default()
        });
        assert_eq!(
            Err(Ktx2Error::LevelCountZeroForCompressed),
            parse_ktx2(&bc7)
        );

        // levelCount 0 is legal for uncompressed data and means base level only.
        let rgba = fixture::build(&fixture::Params {
            width: 4,
            height: 4,
            level_count: 0,
            ..fixture::Params::default()
        });
        let texture = parse(&rgba);
        assert_eq!(1, texture.mip_levels());
    }

    #[test]
    fn rejects_3d_and_cubemap_shape_violations() {
        let mut bytes = fixture::build(&params());
        fixture::write_u32(&mut bytes, 28, 4);
        assert_eq!(Err(Ktx2Error::UnsupportedDepth(4)), parse_ktx2(&bytes));

        let mut bytes = fixture::build(&params());
        fixture::write_u32(&mut bytes, 36, 3);
        assert_eq!(Err(Ktx2Error::UnsupportedFaceCount(3)), parse_ktx2(&bytes));

        let cubemap_array = fixture::build(&fixture::Params {
            width: 4,
            height: 4,
            layers: 2,
            faces: 6,
            ..fixture::Params::default()
        });
        assert!(matches!(
            parse_ktx2(&cubemap_array),
            Err(Ktx2Error::UnsupportedCubemapArray { layers: 2, .. })
        ));

        let mut non_square = fixture::build(&fixture::Params {
            width: 8,
            height: 4,
            faces: 6,
            ..fixture::Params::default()
        });
        // Keep the header square check deterministic independent of level sizes.
        fixture::write_u32(&mut non_square, 24, 4);
        assert!(matches!(
            parse_ktx2(&non_square),
            Err(Ktx2Error::CubemapNotSquare { .. })
        ));
    }

    #[test]
    fn rejects_malformed_index_and_level_ranges() {
        let valid = fixture::build(&params());

        let mut bytes = valid.clone();
        fixture::write_u32(&mut bytes, 52, 1_000_000);
        assert!(matches!(
            parse_ktx2(&bytes),
            Err(Ktx2Error::SectionOutOfRange {
                section: "data format descriptor",
                ..
            })
        ));

        let mut bytes = valid.clone();
        let dfd_offset = u64::from(u32::from_le_bytes([
            bytes[48], bytes[49], bytes[50], bytes[51],
        ]));
        let dfd_offset = usize::try_from(dfd_offset).unwrap();
        fixture::write_u32(&mut bytes, dfd_offset, 24);
        assert!(matches!(
            parse_ktx2(&bytes),
            Err(Ktx2Error::MalformedSection {
                section: "data format descriptor",
                ..
            })
        ));

        let mut bytes = valid.clone();
        fixture::write_u64(&mut bytes, fixture::level_index_offset(0), 10_000);
        assert!(matches!(
            parse_ktx2(&bytes),
            Err(Ktx2Error::LevelOutOfRange { level: 0, .. })
        ));

        let mut bytes = valid.clone();
        fixture::write_u64(&mut bytes, fixture::level_index_offset(0) + 8, 3);
        assert!(matches!(
            parse_ktx2(&bytes),
            Err(Ktx2Error::LevelLengthMismatch { level: 0, .. })
        ));

        let mut bytes = valid.clone();
        fixture::write_u64(&mut bytes, fixture::level_index_offset(0) + 16, 3);
        assert!(matches!(
            parse_ktx2(&bytes),
            Err(Ktx2Error::LevelUncompressedLengthMismatch { level: 0, .. })
        ));

        let mut bytes = valid.clone();
        let level0 = u64::from_le_bytes(
            bytes[fixture::level_index_offset(0)..fixture::level_index_offset(0) + 8]
                .try_into()
                .unwrap(),
        );
        fixture::write_u64(&mut bytes, fixture::level_index_offset(1), level0);
        assert_eq!(Err(Ktx2Error::LevelOverlap(1)), parse_ktx2(&bytes));

        let mut bytes = valid.clone();
        let level0 = u64::from_le_bytes(
            bytes[fixture::level_index_offset(0)..fixture::level_index_offset(0) + 8]
                .try_into()
                .unwrap(),
        );
        fixture::write_u64(&mut bytes, fixture::level_index_offset(1), level0 + 1);
        assert!(matches!(
            parse_ktx2(&bytes),
            Err(Ktx2Error::LevelMisaligned { level: 1, .. })
        ));
    }

    #[test]
    fn rejects_truncated_level_index_and_data() {
        let bytes = fixture::build(&params());
        let truncated_index = &bytes[..fixture::HEADER_SIZE + 8];
        assert!(matches!(
            parse_ktx2(truncated_index),
            Err(Ktx2Error::SectionOutOfRange {
                section: "level index",
                ..
            })
        ));
    }

    #[test]
    fn format_table_round_trips() {
        for format in [
            Ktx2Format::Rgba8Unorm,
            Ktx2Format::Rgba8UnormSrgb,
            Ktx2Format::Bc3RgbaUnorm,
            Ktx2Format::Bc3RgbaUnormSrgb,
            Ktx2Format::Bc4RUnorm,
            Ktx2Format::Bc5RgUnorm,
            Ktx2Format::Bc6hRgbUfloat,
            Ktx2Format::Bc6hRgbFloat,
            Ktx2Format::Bc7RgbaUnorm,
            Ktx2Format::Bc7RgbaUnormSrgb,
        ] {
            assert_eq!(Some(format), Ktx2Format::from_vk_format(format.vk_format()));
            assert_eq!(
                format.block_bytes(),
                format.wgpu_format().block_copy_size(None).unwrap()
            );
            assert_eq!(
                format.block_dimensions(),
                format.wgpu_format().block_dimensions()
            );
            assert_eq!(format.is_compressed(), format.wgpu_format().is_compressed());
        }
    }
}
