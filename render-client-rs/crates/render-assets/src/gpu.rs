//! Конкретная GPU-загрузка для residency-слоя.
//!
//! [`GpuAssetCache`] связывает [`oncraft_asset::AssetStore`] и wgpu:
//!
//! - `TEXTURE` payload определяется по магии: PNG декодируется как RGBA8 в
//!   `Rgba8UnormSrgb` (mip 0), KTX2 разбирается [`crate::ktx2::parse_ktx2`] и
//!   загружается со своим `wgpu::TextureFormat`, mip'ами, array-слоями и
//!   гранями. Подробности — `docs/KTX2.md`.
//! - `MODEL` payload загружается как вершинный буфер (`VERTEX | COPY_DST`),
//!   `RAW`/`AUDIO` — как storage-буфер (`STORAGE | COPY_DST`). В residency
//!   учитывается размер буфера с выравниванием до `COPY_BUFFER_ALIGNMENT`.
//!
//! Формат OCPK и байты payload'а не меняются. Декодирование и все размеры
//! проверяются до создания GPU-объекта, поэтому битый payload возвращает
//! [`GpuResidencyError`], а не панику. BC-текстуры требуют
//! `wgpu::Features::TEXTURE_COMPRESSION_BC`; при отсутствии фичи возвращается
//! [`GpuResidencyError::TextureCompressionUnavailable`] без transcode'а.

use std::borrow::Cow;
use std::fmt;
use std::io::Cursor;

use oncraft_asset::{
    AssetHandle, AssetKind, AssetStore, PackError, PackWatcher, StoreError, SwapReport,
};
use wgpu::{BufferUsages, Features, TextureFormat, TextureUsages};

use crate::ktx2::{is_ktx2, parse_ktx2, Ktx2Error, Ktx2Texture};
use crate::manager::{
    ResidencyError, ResidencyKind, ResidencyManager, ResidencyStats, Resident, Retirement,
};
use crate::residency_watcher::{apply_outcome, ResidencyPollResult};

/// Формат цветовых текстур по умолчанию (PNG-путь).
pub const COLOR_TEXTURE_FORMAT: TextureFormat = TextureFormat::Rgba8UnormSrgb;

/// Сколько байтов выравнивания требует `Queue::write_buffer`.
const COPY_ALIGNMENT: usize = wgpu::COPY_BUFFER_ALIGNMENT as usize;

/// Один mip-уровень декодированной текстуры.
///
/// `data` — плотно упакованные строки. Для сжатых форматов строка — это ряд
/// 4×4-блоков, то есть `ceil(width / 4) * block_bytes` байт. Для слоёв и граней
/// данные лежат подряд: сначала слои, внутри — грани.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TextureMip<'a> {
    pub width: u32,
    pub height: u32,
    pub data: Cow<'a, [u8]>,
}

/// Текстура, готовая к `Queue::write_texture`.
///
/// PNG-путь даёт один owned mip `Rgba8UnormSrgb`; KTX2-путь заимствует payload
/// и сохраняет формат/mip'ы/слои из контейнера. `layers` — число array-слоёв,
/// `faces` — 1 или 6; `layers * faces` уходит в `depth_or_array_layers`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DecodedTexture<'a> {
    pub width: u32,
    pub height: u32,
    pub layers: u32,
    pub faces: u32,
    pub format: TextureFormat,
    /// Уровни от базового к самому маленькому.
    pub mips: Vec<TextureMip<'a>>,
}

impl<'a> DecodedTexture<'a> {
    /// Число образов для `depth_or_array_layers`.
    pub fn image_layers(&self) -> u64 {
        u64::from(self.layers) * u64::from(self.faces)
    }

    /// Число mip-уровней.
    pub fn mip_levels(&self) -> u32 {
        u32::try_from(self.mips.len()).unwrap_or(u32::MAX)
    }
}

/// Ошибка GPU-residency слоя.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum GpuResidencyError {
    /// Ошибка [`AssetStore`]: неизвестный id, stale handle или битый пак.
    Store(StoreError),
    /// Ошибка учёта lease'ов/бюджета.
    Residency(ResidencyError),
    /// PNG не декодировался.
    Decode(String),
    /// PNG валиден, но формат не RGBA8.
    UnsupportedPng(String),
    /// Payload пуст, загружать нечего.
    EmptyPayload(&'static str),
    /// Текстура больше лимита устройства.
    TextureTooLarge { width: u32, height: u32, max: u32 },
    /// Буфер больше лимита устройства.
    BufferTooLarge { size: u64, max: u64 },
    /// Размер не помещается в целевую разрядность.
    ArithmeticOverflow(&'static str),
    /// `upload_buffer` получил kind, который не является буфером.
    UnsupportedKind(&'static str),
    /// KTX2-контейнер не разобрался.
    Ktx2(Ktx2Error),
    /// Для BC-формата у устройства нет `TEXTURE_COMPRESSION_BC`.
    TextureCompressionUnavailable { format: TextureFormat },
    /// Сжатый mip меньше блока либо не кратен ему: `write_texture` не может
    /// загрузить такой регион (в этой волне BC в RGBA не транскодируется).
    UnsupportedMipAlignment {
        level: u32,
        width: u32,
        height: u32,
        block: u32,
    },
    /// Слоёв больше, чем позволяет устройство.
    TextureTooManyLayers { layers: u64, max: u32 },
    /// Декодированные данные не совпадают с заявленными размерами.
    InconsistentTextureData {
        level: u32,
        actual: usize,
        expected: u64,
    },
}

impl fmt::Display for GpuResidencyError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Store(error) => write!(formatter, "{error}"),
            Self::Residency(error) => write!(formatter, "{error}"),
            Self::Decode(message) => write!(formatter, "PNG decode failed: {message}"),
            Self::UnsupportedPng(message) => write!(formatter, "unsupported PNG: {message}"),
            Self::EmptyPayload(what) => write!(formatter, "{what} payload is empty"),
            Self::TextureTooLarge { width, height, max } => write!(
                formatter,
                "texture {width}x{height} exceeds the device limit {max}"
            ),
            Self::BufferTooLarge { size, max } => {
                write!(
                    formatter,
                    "buffer of {size} bytes exceeds the device limit {max}"
                )
            }
            Self::ArithmeticOverflow(what) => {
                write!(formatter, "{what} arithmetic overflowed")
            }
            Self::UnsupportedKind(kind) => {
                write!(
                    formatter,
                    "asset kind {kind} cannot be uploaded as a buffer"
                )
            }
            Self::Ktx2(error) => write!(formatter, "{error}"),
            Self::TextureCompressionUnavailable { format } => write!(
                formatter,
                "texture format {format:?} requires wgpu::Features::TEXTURE_COMPRESSION_BC, \
                 which the device does not enable"
            ),
            Self::UnsupportedMipAlignment {
                level,
                width,
                height,
                block,
            } => write!(
                formatter,
                "compressed mip {level} is {width}x{height}, not a multiple of the {block}x{block} block"
            ),
            Self::TextureTooManyLayers { layers, max } => write!(
                formatter,
                "texture needs {layers} array layers, device limit is {max}"
            ),
            Self::InconsistentTextureData {
                level,
                actual,
                expected,
            } => write!(
                formatter,
                "decoded mip {level} has {actual} bytes, expected {expected}"
            ),
        }
    }
}

impl std::error::Error for GpuResidencyError {}

impl From<StoreError> for GpuResidencyError {
    fn from(error: StoreError) -> Self {
        Self::Store(error)
    }
}

impl From<ResidencyError> for GpuResidencyError {
    fn from(error: ResidencyError) -> Self {
        Self::Residency(error)
    }
}

impl From<Ktx2Error> for GpuResidencyError {
    fn from(error: Ktx2Error) -> Self {
        Self::Ktx2(error)
    }
}

/// Загруженная wgpu-текстура.
pub struct GpuTexture {
    pub texture: wgpu::Texture,
    pub view: wgpu::TextureView,
    pub width: u32,
    pub height: u32,
    pub format: TextureFormat,
    /// Число загруженных mip-уровней.
    pub mip_levels: u32,
    /// Число array-слоёв (1 для обычной текстуры).
    pub layers: u32,
    /// 1 для обычной текстуры, 6 для cubemap.
    pub faces: u32,
}

impl GpuTexture {
    /// Сжатый ли формат (BC*).
    pub fn is_compressed(&self) -> bool {
        self.format.is_compressed()
    }

    /// Число образов (`layers * faces`), загруженных в текстуру.
    pub fn image_layers(&self) -> u64 {
        u64::from(self.layers) * u64::from(self.faces)
    }
}

impl fmt::Debug for GpuTexture {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter
            .debug_struct("GpuTexture")
            .field("width", &self.width)
            .field("height", &self.height)
            .field("format", &self.format)
            .field("mip_levels", &self.mip_levels)
            .field("layers", &self.layers)
            .field("faces", &self.faces)
            .finish_non_exhaustive()
    }
}

/// Загруженный wgpu-буфер.
pub struct GpuBuffer {
    pub buffer: wgpu::Buffer,
    /// Размер буфера с выравниванием до 4 байт.
    pub len: u64,
}

impl fmt::Debug for GpuBuffer {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter
            .debug_struct("GpuBuffer")
            .field("len", &self.len)
            .finish_non_exhaustive()
    }
}

/// GPU-ресурс, которым владеет residency-слой.
#[derive(Debug)]
pub enum GpuAsset {
    Texture(GpuTexture),
    Buffer(GpuBuffer),
}

impl GpuAsset {
    pub fn kind(&self) -> ResidencyKind {
        match self {
            Self::Texture(_) => ResidencyKind::Texture,
            Self::Buffer(_) => ResidencyKind::Buffer,
        }
    }

    pub fn as_texture(&self) -> Option<&GpuTexture> {
        match self {
            Self::Texture(texture) => Some(texture),
            Self::Buffer(_) => None,
        }
    }

    pub fn as_buffer(&self) -> Option<&GpuBuffer> {
        match self {
            Self::Buffer(buffer) => Some(buffer),
            Self::Texture(_) => None,
        }
    }
}

/// Декодировать RGBA8 PNG с проверкой лимита размерности.
///
/// Декодер принимает только `Rgba`/`Eight` и отказывается от нулевых или
/// слишком больших размеров до аллокации буфера. Результат — один owned mip
/// `Rgba8UnormSrgb`, как и раньше; KTX2-путь живёт в [`decode_texture_payload`].
pub fn decode_rgba8_png(
    bytes: &[u8],
    max_dimension: u32,
) -> Result<DecodedTexture<'static>, GpuResidencyError> {
    if bytes.is_empty() {
        return Err(GpuResidencyError::EmptyPayload("texture"));
    }
    let decoder = png::Decoder::new(Cursor::new(bytes));
    let mut reader = decoder
        .read_info()
        .map_err(|error| GpuResidencyError::Decode(error.to_string()))?;
    let width = reader.info().width;
    let height = reader.info().height;
    if width == 0 || height == 0 {
        return Err(GpuResidencyError::Decode(
            "PNG reports zero width or height".to_string(),
        ));
    }
    if width > max_dimension || height > max_dimension {
        return Err(GpuResidencyError::TextureTooLarge {
            width,
            height,
            max: max_dimension,
        });
    }
    if reader.info().color_type != png::ColorType::Rgba
        || reader.info().bit_depth != png::BitDepth::Eight
    {
        return Err(GpuResidencyError::UnsupportedPng(format!(
            "expected RGBA8, got {:?} {:?}",
            reader.info().color_type,
            reader.info().bit_depth
        )));
    }
    let expected = u64::from(width)
        .checked_mul(u64::from(height))
        .and_then(|pixels| pixels.checked_mul(4))
        .ok_or(GpuResidencyError::ArithmeticOverflow("texture size"))?;
    let expected = usize::try_from(expected)
        .map_err(|_| GpuResidencyError::ArithmeticOverflow("texture size"))?;
    let required = reader.output_buffer_size();
    if required > expected {
        return Err(GpuResidencyError::ArithmeticOverflow("texture row packing"));
    }
    let mut buffer = Vec::new();
    buffer
        .try_reserve_exact(expected)
        .map_err(|_| GpuResidencyError::Decode("texture allocation failed".to_string()))?;
    buffer.resize(expected, 0);
    let info = reader
        .next_frame(&mut buffer)
        .map_err(|error| GpuResidencyError::Decode(error.to_string()))?;
    buffer.truncate(info.buffer_size());
    Ok(DecodedTexture {
        width,
        height,
        layers: 1,
        faces: 1,
        format: COLOR_TEXTURE_FORMAT,
        mips: vec![TextureMip {
            width,
            height,
            data: Cow::Owned(buffer),
        }],
    })
}

/// Декодировать texture payload по магии: KTX2 или RGBA8 PNG.
///
/// KTX2-ветка не кодирует и не транскодирует блоки — она лишь валидирует
/// контейнер и заимствует level data. PNG-ветка — прежний RGBA8-путь.
pub fn decode_texture_payload<'a>(
    bytes: &'a [u8],
    max_dimension: u32,
) -> Result<DecodedTexture<'a>, GpuResidencyError> {
    if is_ktx2(bytes) {
        let texture = parse_ktx2(bytes)?;
        Ok(ktx2_texture_to_decoded(&texture))
    } else {
        decode_rgba8_png(bytes, max_dimension)
    }
}

/// Переложить разобранный KTX2 в общий [`DecodedTexture`] без копирования
/// данных уровней.
pub fn ktx2_texture_to_decoded<'a>(texture: &Ktx2Texture<'a>) -> DecodedTexture<'a> {
    DecodedTexture {
        width: texture.width,
        height: texture.height,
        layers: texture.layers,
        faces: texture.faces,
        format: texture.format.wgpu_format(),
        mips: texture
            .levels
            .iter()
            .map(|level| TextureMip {
                width: level.width,
                height: level.height,
                data: Cow::Borrowed(level.data),
            })
            .collect(),
    }
}

/// Residency-кэш GPU-ресурсов поверх [`AssetStore`] и wgpu.
pub struct GpuAssetCache {
    device: wgpu::Device,
    queue: wgpu::Queue,
    residency: ResidencyManager<GpuAsset>,
    texture_format: TextureFormat,
}

impl GpuAssetCache {
    /// Создать кэш с бюджетом в байтах.
    pub fn new(device: &wgpu::Device, queue: &wgpu::Queue, budget: u64) -> Self {
        Self {
            device: device.clone(),
            queue: queue.clone(),
            residency: ResidencyManager::new(budget),
            texture_format: COLOR_TEXTURE_FORMAT,
        }
    }

    /// Формат, в который загружаются `TEXTURE` payload'ы.
    pub fn texture_format(&self) -> TextureFormat {
        self.texture_format
    }

    /// Сменить формат текстур до первой загрузки.
    pub fn set_texture_format(&mut self, format: TextureFormat) {
        self.texture_format = format;
    }

    /// Доступ к residency-слою только для чтения (статистика, проверки).
    pub fn residency(&self) -> &ResidencyManager<GpuAsset> {
        &self.residency
    }

    /// Детерминированная статистика.
    pub fn stats(&self) -> ResidencyStats {
        self.residency.stats()
    }

    /// Изменить бюджет и сразу вытеснить лишние idle-ресурсы.
    pub fn set_budget(&mut self, budget: u64) {
        self.residency.set_budget(budget);
    }

    /// Применить бюджет вручную; возвращает число вытесненных ресурсов.
    pub fn sweep(&mut self) -> usize {
        self.residency.sweep()
    }

    /// Удалить GPU-ресурсы, затронутые swap'ом пака.
    pub fn retire(&mut self, report: &SwapReport) -> Retirement {
        self.residency.retire(report)
    }

    /// Один caller-driven poll [`PackWatcher`]'а с немедленным retirement.
    ///
    /// `Unchanged` ничего не делает, `Swapped` удаляет затронутые ресурсы и
    /// возвращает [`crate::ResidencySwap`], `Failed` сохраняет все ресурсы.
    /// Накопительную статистику watcher'а ведёт
    /// [`crate::ResidencyWatcher`]; этот метод — более простой вариант без неё.
    pub fn poll_watcher(
        &mut self,
        store: &mut AssetStore,
        watcher: &mut PackWatcher,
    ) -> Result<ResidencyPollResult, PackError> {
        let outcome = watcher.poll(store)?;
        Ok(apply_outcome(self, outcome))
    }

    /// Освободить lease; последний release делает ресурс idle.
    pub fn release(&mut self, resident: Resident<GpuAsset>) -> Result<(), GpuResidencyError> {
        self.residency.release(resident).map_err(Into::into)
    }

    /// Получить живой GPU-ресурс для handle.
    ///
    /// Сначала handle проверяется по [`AssetStore`], поэтому stale-поколение
    /// отклоняется ещё до residency. Повторный acquire того же поколения —
    /// cache hit без повторной загрузки. На miss payload декодируется и
    /// загружается в wgpu; ошибки декодирования/лимитов возвращаются как
    /// [`GpuResidencyError`].
    pub fn acquire(
        &mut self,
        store: &AssetStore,
        handle: &AssetHandle,
    ) -> Result<Resident<GpuAsset>, GpuResidencyError> {
        let view = store.get(handle.clone())?;
        if let Some(resident) = self.residency.try_acquire(handle)? {
            return Ok(resident);
        }

        let kind = residency_kind(view.kind());
        let (asset, bytes) = match view.kind() {
            AssetKind::Texture => self.upload_texture(view.bytes())?,
            kind => self.upload_buffer(kind, view.bytes())?,
        };
        Ok(self.residency.insert(handle.clone(), kind, bytes, asset)?)
    }

    /// Поддерживает ли устройство BC-текстуры (`TEXTURE_COMPRESSION_BC`).
    pub fn supports_compressed_textures(&self) -> bool {
        self.device
            .features()
            .contains(Features::TEXTURE_COMPRESSION_BC)
    }

    /// Загрузить standalone texture payload (PNG или KTX2) без residency-учёта.
    ///
    /// Это тот же путь, что использует [`Self::acquire`], но без handle'а и
    /// бюджета: удобно для CLI-инспекции и тестов. Формат KTX2 берётся из
    /// контейнера; `set_texture_format` влияет только на PNG-путь.
    pub fn upload_texture_payload(&self, bytes: &[u8]) -> Result<GpuTexture, GpuResidencyError> {
        let (asset, _) = self.upload_texture(bytes)?;
        match asset {
            GpuAsset::Texture(texture) => Ok(texture),
            GpuAsset::Buffer(_) => Err(GpuResidencyError::UnsupportedKind(
                AssetKind::Texture.as_str(),
            )),
        }
    }

    fn upload_texture(&self, bytes: &[u8]) -> Result<(GpuAsset, u64), GpuResidencyError> {
        let decoded = if is_ktx2(bytes) {
            let texture = parse_ktx2(bytes)?;
            ktx2_texture_to_decoded(&texture)
        } else {
            let max = self.device.limits().max_texture_dimension_2d;
            let mut decoded = decode_rgba8_png(bytes, max)?;
            // PNG-путь сохраняет прежнюю семантику: формат задаёт кэш.
            decoded.format = self.texture_format;
            decoded
        };
        let texture = self.upload_decoded_texture(&decoded)?;
        let accounted = decoded
            .mips
            .iter()
            .map(|mip| mip.data.len() as u64)
            .sum::<u64>();
        Ok((GpuAsset::Texture(texture), accounted))
    }

    fn upload_decoded_texture(
        &self,
        decoded: &DecodedTexture<'_>,
    ) -> Result<GpuTexture, GpuResidencyError> {
        let mip_levels = decoded.mip_levels();
        if mip_levels == 0 {
            return Err(GpuResidencyError::InconsistentTextureData {
                level: 0,
                actual: 0,
                expected: 1,
            });
        }
        if decoded.layers == 0 || !matches!(decoded.faces, 1 | 6) {
            return Err(GpuResidencyError::InconsistentTextureData {
                level: 0,
                actual: usize::try_from(decoded.layers).unwrap_or(usize::MAX),
                expected: 1,
            });
        }
        let compressed = decoded.format.is_compressed();
        if compressed && !self.supports_compressed_textures() {
            return Err(GpuResidencyError::TextureCompressionUnavailable {
                format: decoded.format,
            });
        }

        let limits = self.device.limits();
        if decoded.width > limits.max_texture_dimension_2d
            || decoded.height > limits.max_texture_dimension_2d
        {
            return Err(GpuResidencyError::TextureTooLarge {
                width: decoded.width,
                height: decoded.height,
                max: limits.max_texture_dimension_2d,
            });
        }
        let image_layers = decoded.image_layers();
        if image_layers > u64::from(limits.max_texture_array_layers) {
            return Err(GpuResidencyError::TextureTooManyLayers {
                layers: image_layers,
                max: limits.max_texture_array_layers,
            });
        }
        let (block_width, block_height) = decoded.format.block_dimensions();

        // Проверить все mip'ы и их байтовые размеры до создания текстуры.
        let mut layout = Vec::with_capacity(decoded.mips.len());
        let mut accounted = 0u64;
        for (index, mip) in decoded.mips.iter().enumerate() {
            let level = u32::try_from(index)
                .map_err(|_| GpuResidencyError::ArithmeticOverflow("mip level"))?;
            if mip.width == 0 || mip.height == 0 {
                return Err(GpuResidencyError::InconsistentTextureData {
                    level,
                    actual: 0,
                    expected: 1,
                });
            }
            if compressed && (mip.width % block_width != 0 || mip.height % block_height != 0) {
                return Err(GpuResidencyError::UnsupportedMipAlignment {
                    level,
                    width: mip.width,
                    height: mip.height,
                    block: block_width,
                });
            }
            let row_bytes = texture_row_bytes(decoded.format, mip.width)?;
            let rows = if compressed {
                mip.height.div_ceil(block_height)
            } else {
                mip.height
            };
            let image_bytes = u64::from(row_bytes)
                .checked_mul(u64::from(rows))
                .ok_or(GpuResidencyError::ArithmeticOverflow("texture mip size"))?;
            let expected = image_bytes
                .checked_mul(image_layers)
                .ok_or(GpuResidencyError::ArithmeticOverflow("texture mip size"))?;
            if u64::try_from(mip.data.len()).unwrap_or(u64::MAX) != expected {
                return Err(GpuResidencyError::InconsistentTextureData {
                    level,
                    actual: mip.data.len(),
                    expected,
                });
            }
            accounted = accounted
                .checked_add(expected)
                .ok_or(GpuResidencyError::ArithmeticOverflow("texture bytes"))?;
            layout.push((row_bytes, rows, image_bytes));
        }

        let depth_or_array_layers = u32::try_from(image_layers)
            .map_err(|_| GpuResidencyError::ArithmeticOverflow("texture layers"))?;
        let texture = self.device.create_texture(&wgpu::TextureDescriptor {
            label: Some("oncraft-render-assets/texture"),
            size: wgpu::Extent3d {
                width: decoded.width,
                height: decoded.height,
                depth_or_array_layers,
            },
            mip_level_count: mip_levels,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: decoded.format,
            usage: TextureUsages::TEXTURE_BINDING | TextureUsages::COPY_DST,
            view_formats: &[],
        });

        for (index, mip) in decoded.mips.iter().enumerate() {
            let (row_bytes, rows, image_bytes) = layout[index];
            let mip_level = u32::try_from(index)
                .map_err(|_| GpuResidencyError::ArithmeticOverflow("mip level"))?;
            let image_bytes_usize = usize::try_from(image_bytes)
                .map_err(|_| GpuResidencyError::ArithmeticOverflow("texture mip size"))?;
            for layer in 0..depth_or_array_layers {
                let start = usize::try_from(u64::from(layer) * image_bytes)
                    .map_err(|_| GpuResidencyError::ArithmeticOverflow("texture layer offset"))?;
                let end = start.checked_add(image_bytes_usize).ok_or(
                    GpuResidencyError::ArithmeticOverflow("texture layer offset"),
                )?;
                let data =
                    mip.data
                        .get(start..end)
                        .ok_or(GpuResidencyError::InconsistentTextureData {
                            level: mip_level,
                            actual: mip.data.len(),
                            expected: (start + image_bytes_usize) as u64,
                        })?;
                self.queue.write_texture(
                    wgpu::TexelCopyTextureInfo {
                        texture: &texture,
                        mip_level,
                        origin: wgpu::Origin3d {
                            x: 0,
                            y: 0,
                            z: layer,
                        },
                        aspect: wgpu::TextureAspect::All,
                    },
                    data,
                    wgpu::TexelCopyBufferLayout {
                        offset: 0,
                        bytes_per_row: Some(row_bytes),
                        rows_per_image: Some(rows),
                    },
                    wgpu::Extent3d {
                        width: mip.width,
                        height: mip.height,
                        depth_or_array_layers: 1,
                    },
                );
            }
        }

        let dimension = if decoded.faces == 6 {
            wgpu::TextureViewDimension::Cube
        } else if decoded.layers > 1 {
            wgpu::TextureViewDimension::D2Array
        } else {
            wgpu::TextureViewDimension::D2
        };
        let view = texture.create_view(&wgpu::TextureViewDescriptor {
            label: Some("oncraft-render-assets/texture-view"),
            format: None,
            dimension: Some(dimension),
            usage: None,
            aspect: wgpu::TextureAspect::All,
            base_mip_level: 0,
            mip_level_count: None,
            base_array_layer: 0,
            array_layer_count: None,
        });
        Ok(GpuTexture {
            texture,
            view,
            width: decoded.width,
            height: decoded.height,
            format: decoded.format,
            mip_levels,
            layers: decoded.layers,
            faces: decoded.faces,
        })
    }

    fn upload_buffer(
        &self,
        kind: AssetKind,
        bytes: &[u8],
    ) -> Result<(GpuAsset, u64), GpuResidencyError> {
        if bytes.is_empty() {
            return Err(GpuResidencyError::EmptyPayload("buffer"));
        }
        let usage = match kind {
            AssetKind::Model => BufferUsages::VERTEX | BufferUsages::COPY_DST,
            AssetKind::Raw | AssetKind::Audio => BufferUsages::STORAGE | BufferUsages::COPY_DST,
            AssetKind::Texture => {
                return Err(GpuResidencyError::UnsupportedKind(kind.as_str()));
            }
        };
        let size = padded_size(bytes.len())?;
        let max = self.device.limits().max_buffer_size;
        if size > max {
            return Err(GpuResidencyError::BufferTooLarge { size, max });
        }
        let size_usize = usize::try_from(size)
            .map_err(|_| GpuResidencyError::ArithmeticOverflow("buffer size"))?;
        let buffer = self.device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-render-assets/buffer"),
            size,
            usage,
            mapped_at_creation: false,
        });
        if bytes.len() == size_usize {
            self.queue.write_buffer(&buffer, 0, bytes);
        } else {
            let mut padded = Vec::with_capacity(size_usize);
            padded.extend_from_slice(bytes);
            padded.resize(size_usize, 0);
            self.queue.write_buffer(&buffer, 0, &padded);
        }
        Ok((GpuAsset::Buffer(GpuBuffer { buffer, len: size }), size))
    }
}

fn residency_kind(kind: AssetKind) -> ResidencyKind {
    match kind {
        AssetKind::Texture => ResidencyKind::Texture,
        AssetKind::Model | AssetKind::Audio | AssetKind::Raw => ResidencyKind::Buffer,
    }
}

/// Байты одной строки mip'а. Для BC это ряд 4×4-блоков.
fn texture_row_bytes(format: TextureFormat, width: u32) -> Result<u32, GpuResidencyError> {
    if format.is_compressed() {
        let (block_width, _) = format.block_dimensions();
        let block_bytes = format
            .block_copy_size(None)
            .ok_or(GpuResidencyError::ArithmeticOverflow("texture block size"))?;
        width
            .div_ceil(block_width)
            .checked_mul(block_bytes)
            .ok_or(GpuResidencyError::ArithmeticOverflow("texture row bytes"))
    } else {
        width
            .checked_mul(4)
            .ok_or(GpuResidencyError::ArithmeticOverflow("texture row bytes"))
    }
}

fn padded_size(len: usize) -> Result<u64, GpuResidencyError> {
    let len =
        u64::try_from(len).map_err(|_| GpuResidencyError::ArithmeticOverflow("buffer size"))?;
    let alignment = u64::from(COPY_ALIGNMENT as u32);
    len.checked_add(alignment - 1)
        .map(|value| value & !(alignment - 1))
        .ok_or(GpuResidencyError::ArithmeticOverflow("buffer size"))
}

#[cfg(test)]
mod tests {
    use std::path::PathBuf;

    use oncraft_asset::AssetPack;

    use super::*;

    #[allow(clippy::duplicate_mod)]
    #[path = "../../../tests/support/ktx2_builder.rs"]
    mod fixture;

    fn fixture_path() -> PathBuf {
        PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../oncraft-asset/tests/fixtures/asset-pack-v1.ocpk")
    }

    #[test]
    fn decodes_the_fixture_checker_texture() {
        let bytes = std::fs::read(fixture_path()).expect("read fixture");
        let pack = AssetPack::parse(&bytes).expect("parse fixture");
        let payload = pack.payload("textures/checker").expect("checker payload");
        let decoded = decode_rgba8_png(payload, 8192).expect("decode PNG");
        assert_eq!((4, 4), (decoded.width, decoded.height));
        assert_eq!(1, decoded.mips.len());
        assert_eq!(64, decoded.mips[0].data.len());
        assert_eq!(COLOR_TEXTURE_FORMAT, decoded.format);
    }

    #[test]
    fn malformed_png_is_rejected_without_panicking() {
        assert!(matches!(
            decode_rgba8_png(b"", 8192),
            Err(GpuResidencyError::EmptyPayload(_))
        ));
        assert!(matches!(
            decode_rgba8_png(b"not a png", 8192),
            Err(GpuResidencyError::Decode(_))
        ));
        let mut truncated = vec![0u8; 8];
        truncated[..8].copy_from_slice(&[0x89, b'P', b'N', b'G', 0x0d, 0x0a, 0x1a, 0x0a]);
        assert!(decode_rgba8_png(&truncated, 8192).is_err());
    }

    #[test]
    fn payload_dispatch_detects_png_and_ktx2_by_magic() {
        let png = std::fs::read(fixture_path()).expect("read fixture");
        let pack = AssetPack::parse(&png).expect("parse fixture");
        let payload = pack.payload("textures/checker").expect("checker payload");
        let decoded = decode_texture_payload(payload, 8192).expect("decode PNG payload");
        assert_eq!(TextureFormat::Rgba8UnormSrgb, decoded.format);
        assert_eq!(1, decoded.mips.len());

        let ktx2 = fixture::build(&fixture::Params {
            width: 4,
            height: 4,
            level_count: 1,
            ..fixture::Params::default()
        });
        let decoded = decode_texture_payload(&ktx2, 8192).expect("decode KTX2 payload");
        assert_eq!(TextureFormat::Rgba8Unorm, decoded.format);
        assert_eq!(1, decoded.mips.len());
        assert_eq!(64, decoded.mips[0].data.len());
    }

    #[test]
    fn ktx2_level_rows_use_block_and_texel_pitch() {
        let rgba = fixture::build(&fixture::Params {
            width: 6,
            height: 3,
            level_count: 1,
            ..fixture::Params::default()
        });
        let decoded = decode_texture_payload(&rgba, 8192).expect("rgba");
        assert_eq!(24, texture_row_bytes(decoded.format, 6).unwrap());

        let bc7 = fixture::build(&fixture::Params {
            vk_format: fixture::VK_FORMAT_BC7_UNORM_BLOCK,
            width: 8,
            height: 8,
            level_count: 1,
            ..fixture::Params::default()
        });
        let decoded = decode_texture_payload(&bc7, 8192).expect("bc7");
        assert_eq!(32, texture_row_bytes(decoded.format, 8).unwrap());
        assert!(decoded.format.is_compressed());
    }

    #[test]
    fn padded_size_rounds_to_the_copy_alignment() {
        assert_eq!(0, padded_size(0).unwrap());
        assert_eq!(4, padded_size(1).unwrap());
        assert_eq!(4, padded_size(4).unwrap());
        assert_eq!(8, padded_size(5).unwrap());
        assert_eq!(12, padded_size(9).unwrap());
    }
}
