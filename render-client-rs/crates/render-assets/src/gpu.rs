//! Конкретная GPU-загрузка для residency-слоя.
//!
//! [`GpuAssetCache`] связывает [`oncraft_asset::AssetStore`] и wgpu:
//!
//! - `TEXTURE` payload декодируется как RGBA8 PNG и загружается в
//!   `Rgba8UnormSrgb` текстуру (mip 0); в residency учитываются байты
//!   `width * height * 4`.
//! - `MODEL` payload загружается как вершинный буфер (`VERTEX | COPY_DST`),
//!   `RAW`/`AUDIO` — как storage-буфер (`STORAGE | COPY_DST`). В residency
//!   учитывается размер буфера с выравниванием до `COPY_BUFFER_ALIGNMENT`.
//!
//! Формат OCPK и байты payload'а не меняются. Декодирование и все размеры
//! проверяются до создания GPU-объекта, поэтому битый payload возвращает
//! [`GpuResidencyError`], а не панику.

use std::fmt;
use std::io::Cursor;

use oncraft_asset::{
    AssetHandle, AssetKind, AssetStore, PackError, PackWatcher, StoreError, SwapReport,
};
use wgpu::{BufferUsages, TextureFormat, TextureUsages};

use crate::manager::{
    ResidencyError, ResidencyKind, ResidencyManager, ResidencyStats, Resident, Retirement,
};
use crate::residency_watcher::{apply_outcome, ResidencyPollResult};

/// Формат цветовых текстур по умолчанию.
pub const COLOR_TEXTURE_FORMAT: TextureFormat = TextureFormat::Rgba8UnormSrgb;

/// Сколько байтов выравнивания требует `Queue::write_buffer`.
const COPY_ALIGNMENT: usize = wgpu::COPY_BUFFER_ALIGNMENT as usize;

/// Разобранный RGBA8 PNG.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DecodedTexture {
    pub width: u32,
    pub height: u32,
    pub rgba: Vec<u8>,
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

/// Загруженная wgpu-текстура.
pub struct GpuTexture {
    pub texture: wgpu::Texture,
    pub view: wgpu::TextureView,
    pub width: u32,
    pub height: u32,
    pub format: TextureFormat,
}

impl fmt::Debug for GpuTexture {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter
            .debug_struct("GpuTexture")
            .field("width", &self.width)
            .field("height", &self.height)
            .field("format", &self.format)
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
/// слишком больших размеров до аллокации буфера.
pub fn decode_rgba8_png(
    bytes: &[u8],
    max_dimension: u32,
) -> Result<DecodedTexture, GpuResidencyError> {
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
        rgba: buffer,
    })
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

    fn upload_texture(&self, bytes: &[u8]) -> Result<(GpuAsset, u64), GpuResidencyError> {
        let max = self.device.limits().max_texture_dimension_2d;
        let decoded = decode_rgba8_png(bytes, max)?;
        let bytes_per_row = decoded
            .width
            .checked_mul(4)
            .ok_or(GpuResidencyError::ArithmeticOverflow("texture row bytes"))?;
        let size = wgpu::Extent3d {
            width: decoded.width,
            height: decoded.height,
            depth_or_array_layers: 1,
        };
        let texture = self.device.create_texture(&wgpu::TextureDescriptor {
            label: Some("oncraft-render-assets/texture"),
            size,
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: self.texture_format,
            usage: TextureUsages::TEXTURE_BINDING | TextureUsages::COPY_DST,
            view_formats: &[],
        });
        self.queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &texture,
                mip_level: 0,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            &decoded.rgba,
            wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(bytes_per_row),
                rows_per_image: Some(decoded.height),
            },
            size,
        );
        let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
        let accounted = decoded.rgba.len() as u64;
        Ok((
            GpuAsset::Texture(GpuTexture {
                texture,
                view,
                width: decoded.width,
                height: decoded.height,
                format: self.texture_format,
            }),
            accounted,
        ))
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
        assert_eq!(64, decoded.rgba.len());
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
    fn padded_size_rounds_to_the_copy_alignment() {
        assert_eq!(0, padded_size(0).unwrap());
        assert_eq!(4, padded_size(1).unwrap());
        assert_eq!(4, padded_size(4).unwrap());
        assert_eq!(8, padded_size(5).unwrap());
        assert_eq!(12, padded_size(9).unwrap());
    }
}
