//! Читатель детерминированного cooked-пака `OCPK` v1 и runtime-слой ассетов.
//!
//! Формат — один файл: 64-байтовый заголовок, отсортированный индекс и
//! payload-блобы, выровненные на 64 байта. Крейт не использует `unsafe` и
//! поддерживает два режима:
//!
//! - [`AssetPack`] разбирает пак из памяти и возвращает payload как
//!   заимствованный срез входного буфера;
//! - [`FileAssetPack`] открывает пак по пути, читает только заголовок/индекс и
//!   отдаёт payload позиционными чтениями [`FileAssetPack::read_at`].
//!
//! Поверх обоих режимов [`AssetStore`] реализует `AssetId`/`AssetHandle` с
//! generational-семантикой, refcount'ами, LRU-кэшем payload-байтов и
//! детерминированной статистикой. [`PackWatcher`] опрашивает файл и атомарно
//! подменяет источник, сохраняя поколения неизменившихся записей.
//!
//! ```no_run
//! # fn main() -> Result<(), Box<dyn std::error::Error>> {
//! let bytes = oncraft_asset::read_file(std::path::Path::new("assets.ocpk"))?;
//! {
//!     let pack = oncraft_asset::AssetPack::parse(&bytes)?;
//!     let texture = pack.payload("textures/earth")?;
//!     assert!(!texture.is_empty());
//! }
//!
//! let mut store = oncraft_asset::AssetStore::from_bytes_with_budget(bytes, 64 * 1024 * 1024)?;
//! let id = oncraft_asset::AssetId::new("textures/earth")?;
//! let handle = store.load(&id)?;
//! assert!(!store.get_bytes(handle.clone())?.is_empty());
//! store.release(handle)?;
//! # Ok(())
//! # }
//! ```
//!
//! Спецификация: `docs/ASSET-PACK.md`.

#![forbid(unsafe_code)]

pub mod file_pack;
pub mod id;
pub mod registry;
pub mod sha256;
pub mod watcher;

pub use file_pack::FileAssetPack;
pub use id::{AssetHandle, AssetId, AssetIdError, Generation};
pub use registry::{
    AssetStore, AssetStoreStats, AssetView, StoreError, SwapError, SwapReport, SwapValidation,
    DEFAULT_BYTE_BUDGET,
};
pub use watcher::{PackFingerprint, PackWatcher, WatchOutcome};

use std::path::Path;

/// Магия файла.
pub const MAGIC: &[u8; 4] = b"OCPK";
/// Поддерживаемая версия контейнера.
pub const VERSION: u16 = 1;
/// Размер заголовка.
pub const HEADER_SIZE: usize = 64;
/// Размер фиксированного префикса записи индекса.
pub const ENTRY_PREFIX_SIZE: usize = 64;
/// Выравнивание начала каждого payload-блоба.
pub const PAYLOAD_ALIGNMENT: u64 = 64;
/// Верхняя граница числа записей, защищающая от гигантского индекса.
pub const MAX_ENTRY_COUNT: u32 = 1_000_000;
/// Верхняя граница размера индекса.
pub const MAX_INDEX_BYTES: u64 = 64 * 1024 * 1024;

/// Логический вид ресурса.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum AssetKind {
    Texture,
    Model,
    Audio,
    Raw,
}

impl AssetKind {
    pub fn code(self) -> u8 {
        match self {
            Self::Texture => 1,
            Self::Model => 2,
            Self::Audio => 3,
            Self::Raw => 4,
        }
    }

    pub fn from_code(code: u8) -> Option<Self> {
        match code {
            1 => Some(Self::Texture),
            2 => Some(Self::Model),
            3 => Some(Self::Audio),
            4 => Some(Self::Raw),
            _ => None,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Texture => "TEXTURE",
            Self::Model => "MODEL",
            Self::Audio => "AUDIO",
            Self::Raw => "RAW",
        }
    }
}

/// Ошибка разбора или проверки пака.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PackError {
    Truncated {
        what: &'static str,
        offset: usize,
    },
    BadMagic,
    UnsupportedVersion(u16),
    UnsupportedFlags(u16),
    BadHeaderSize(u32),
    ReservedHeaderBytes,
    BadIndexOffset(u64),
    IndexTooLarge(u64),
    FileSizeMismatch {
        declared: u64,
        actual: u64,
    },
    EntryCountTooLarge(u32),
    TruncatedIndex {
        entry: u32,
    },
    EmptyId {
        entry: u32,
    },
    DuplicateId(String),
    UnsortedIndex(String),
    UnknownKind {
        entry: u32,
        code: u8,
    },
    BadEntryFlags {
        entry: u32,
        flags: u8,
    },
    PayloadMisaligned {
        id: String,
        offset: u64,
    },
    NonCanonicalPayloadOffset {
        id: String,
        offset: u64,
        expected: u64,
    },
    PayloadOutOfRange {
        id: String,
        offset: u64,
        length: u64,
        file_size: u64,
    },
    PayloadEndMismatch {
        expected: u64,
        actual: u64,
    },
    EmptyPackTrailingData {
        file_size: u64,
        payload_offset: u64,
    },
    IndexSizeMismatch {
        declared: usize,
        consumed: usize,
    },
    InvalidUtf8 {
        field: &'static str,
    },
    HashMismatch {
        id: String,
    },
    NotFound(String),
    /// Запрошенный диапазон выходит за объявленный размер пака.
    ReadOutOfRange {
        offset: u64,
        length: u64,
        file_size: u64,
    },
    /// Файл короче диапазона, записанного в заголовке/индексе.
    ShortRead {
        offset: u64,
        expected: usize,
    },
    Io(String),
}

impl std::fmt::Display for PackError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Truncated { what, offset } => {
                write!(formatter, "truncated {what} at offset {offset}")
            }
            Self::BadMagic => write!(formatter, "bad asset pack magic, expected OCPK"),
            Self::UnsupportedVersion(version) => write!(
                formatter,
                "unsupported asset pack version {version}, expected {VERSION}"
            ),
            Self::UnsupportedFlags(flags) => {
                write!(formatter, "unsupported asset pack flags {flags}")
            }
            Self::BadHeaderSize(size) => write!(formatter, "unsupported header size {size}"),
            Self::ReservedHeaderBytes => {
                write!(formatter, "reserved header bytes must be zero")
            }
            Self::BadIndexOffset(offset) => {
                write!(
                    formatter,
                    "asset pack index must start at {HEADER_SIZE}, got {offset}"
                )
            }
            Self::IndexTooLarge(size) => {
                write!(formatter, "asset pack index is too large: {size} bytes")
            }
            Self::FileSizeMismatch { declared, actual } => write!(
                formatter,
                "asset pack size mismatch: header says {declared}, buffer has {actual}"
            ),
            Self::EntryCountTooLarge(count) => {
                write!(formatter, "asset pack entry count {count} is too large")
            }
            Self::TruncatedIndex { entry } => {
                write!(formatter, "truncated asset pack index at entry {entry}")
            }
            Self::EmptyId { entry } => {
                write!(formatter, "asset pack entry {entry} has an empty id")
            }
            Self::DuplicateId(id) => write!(formatter, "duplicate asset pack id '{id}'"),
            Self::UnsortedIndex(id) => {
                write!(formatter, "asset pack index is not sorted by id at '{id}'")
            }
            Self::UnknownKind { entry, code } => {
                write!(
                    formatter,
                    "asset pack entry {entry} has unknown kind {code}"
                )
            }
            Self::BadEntryFlags { entry, flags } => write!(
                formatter,
                "asset pack entry {entry} has unsupported flags/reserved bytes ({flags})"
            ),
            Self::PayloadMisaligned { id, offset } => write!(
                formatter,
                "asset pack payload '{id}' at {offset} is not {PAYLOAD_ALIGNMENT}-byte aligned"
            ),
            Self::NonCanonicalPayloadOffset {
                id,
                offset,
                expected,
            } => write!(
                formatter,
                "asset pack payload '{id}' starts at {offset}, expected {expected}"
            ),
            Self::PayloadOutOfRange {
                id,
                offset,
                length,
                file_size,
            } => write!(
                formatter,
                "asset pack payload '{id}' range {offset}+{length} is outside {file_size} bytes"
            ),
            Self::PayloadEndMismatch { expected, actual } => write!(
                formatter,
                "asset pack file size {actual} does not match the last payload end {expected}"
            ),
            Self::EmptyPackTrailingData {
                file_size,
                payload_offset,
            } => write!(
                formatter,
                "empty asset pack has {file_size} bytes, expected {payload_offset}"
            ),
            Self::IndexSizeMismatch { declared, consumed } => write!(
                formatter,
                "asset pack index size mismatch: parsed {consumed} of {declared} bytes"
            ),
            Self::InvalidUtf8 { field } => {
                write!(formatter, "asset pack {field} is not valid UTF-8")
            }
            Self::HashMismatch { id } => write!(formatter, "SHA-256 mismatch for '{id}'"),
            Self::NotFound(id) => write!(formatter, "asset pack entry '{id}' not found"),
            Self::ReadOutOfRange {
                offset,
                length,
                file_size,
            } => write!(
                formatter,
                "read range {offset}+{length} is outside the asset pack ({file_size} bytes)"
            ),
            Self::ShortRead { offset, expected } => write!(
                formatter,
                "short read at offset {offset}: expected {expected} bytes"
            ),
            Self::Io(message) => write!(formatter, "asset pack I/O: {message}"),
        }
    }
}

impl std::error::Error for PackError {}

/// Одна запись индекса.
///
/// Строки принадлежат записи, а не входному буферу: и memory-reader, и
/// file-backed reader, и runtime registry держат индекс без ссылки на весь
/// файл. Payload по-прежнему читается только по запросу.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Entry {
    id: AssetId,
    kind: AssetKind,
    byte_length: u64,
    sha256: [u8; 32],
    source_path: Option<String>,
    metadata: Option<String>,
    payload_offset: u64,
}

impl Entry {
    pub fn id(&self) -> &str {
        self.id.as_str()
    }

    /// Стабильный id в виде типизированного ключа runtime-слоя.
    pub fn asset_id(&self) -> &AssetId {
        &self.id
    }

    pub fn kind(&self) -> AssetKind {
        self.kind
    }

    /// Длина payload в байтах.
    pub fn byte_length(&self) -> u64 {
        self.byte_length
    }

    pub fn sha256(&self) -> &[u8; 32] {
        &self.sha256
    }

    pub fn sha256_hex(&self) -> String {
        sha256::hex(&self.sha256)
    }

    /// Необязательный исходный путь из манифеста.
    pub fn source_path(&self) -> Option<&str> {
        self.source_path.as_deref()
    }

    /// Необязательные UTF-8 метаданные (обычно JSON).
    pub fn metadata(&self) -> Option<&str> {
        self.metadata.as_deref()
    }

    /// Абсолютное смещение payload в файле.
    pub fn payload_offset(&self) -> u64 {
        self.payload_offset
    }
}

/// Разобранный пак, заимствующий исходные байты.
#[derive(Debug, Clone)]
pub struct AssetPack<'a> {
    data: &'a [u8],
    header: Header,
    entries: Vec<Entry>,
}

impl<'a> AssetPack<'a> {
    /// Разобрать и валидировать заголовок и индекс. Payload'ы не хэшируются
    /// до обращения к [`Self::payload`].
    pub fn parse(data: &'a [u8]) -> Result<Self, PackError> {
        let (header, entries) = parse_index(data)?;
        Ok(Self {
            data,
            header,
            entries,
        })
    }

    pub fn entries(&self) -> &[Entry] {
        &self.entries
    }

    pub fn file_size(&self) -> u64 {
        self.header.file_size
    }

    pub fn payload_offset(&self) -> u64 {
        self.header.payload_offset
    }

    pub fn entry(&self, id: &str) -> Option<&Entry> {
        self.entries
            .binary_search_by(|entry| entry.id.as_str().as_bytes().cmp(id.as_bytes()))
            .ok()
            .map(|index| &self.entries[index])
    }

    /// Payload по id; проверяет SHA-256.
    pub fn payload(&self, id: &str) -> Result<&'a [u8], PackError> {
        let entry = self
            .entry(id)
            .ok_or_else(|| PackError::NotFound(id.to_owned()))?;
        self.payload_of(entry)
    }

    /// Payload конкретной записи; проверяет SHA-256 и границы.
    pub fn payload_of(&self, entry: &Entry) -> Result<&'a [u8], PackError> {
        checked_payload(self.data, entry, self.header.file_size)
    }

    /// Проверить хэши всех payload'ов, ничего не кэшируя.
    pub fn verify_hashes(&self) -> Result<(), PackError> {
        for entry in &self.entries {
            self.payload_of(entry)?;
        }
        Ok(())
    }
}

/// Прочитать файл пака. Дальше: [`AssetPack::parse`] по возвращённому буферу.
pub fn read_file(path: &Path) -> Result<Vec<u8>, PackError> {
    std::fs::read(path).map_err(|error| PackError::Io(format!("{}: {error}", path.display())))
}

#[derive(Debug, Clone, Copy)]
pub(crate) struct Header {
    pub(crate) entry_count: u32,
    pub(crate) index_size: u64,
    pub(crate) payload_offset: u64,
    pub(crate) file_size: u64,
}

impl Header {
    pub(crate) fn parse(data: &[u8], actual_file_size: u64) -> Result<Self, PackError> {
        if data.len() < HEADER_SIZE {
            return Err(PackError::Truncated {
                what: "asset pack header",
                offset: data.len(),
            });
        }
        if &data[..4] != MAGIC {
            return Err(PackError::BadMagic);
        }
        let version = read_u16(data, 4)?;
        if version != VERSION {
            return Err(PackError::UnsupportedVersion(version));
        }
        let flags = read_u16(data, 6)?;
        if flags != 0 {
            return Err(PackError::UnsupportedFlags(flags));
        }
        let entry_count = read_u32(data, 8)?;
        if entry_count > MAX_ENTRY_COUNT {
            return Err(PackError::EntryCountTooLarge(entry_count));
        }
        let header_size = read_u32(data, 12)?;
        if header_size != HEADER_SIZE as u32 {
            return Err(PackError::BadHeaderSize(header_size));
        }
        let index_offset = read_u64(data, 16)?;
        if index_offset != HEADER_SIZE as u64 {
            return Err(PackError::BadIndexOffset(index_offset));
        }
        let index_size = read_u64(data, 24)?;
        if index_size > MAX_INDEX_BYTES {
            return Err(PackError::IndexTooLarge(index_size));
        }
        let payload_offset = read_u64(data, 32)?;
        let file_size = read_u64(data, 40)?;
        if file_size != actual_file_size {
            return Err(PackError::FileSizeMismatch {
                declared: file_size,
                actual: actual_file_size,
            });
        }
        if data[48..HEADER_SIZE].iter().any(|byte| *byte != 0) {
            return Err(PackError::ReservedHeaderBytes);
        }
        if index_size < u64::from(entry_count) * ENTRY_PREFIX_SIZE as u64 {
            return Err(PackError::TruncatedIndex { entry: 0 });
        }
        let index_end = (HEADER_SIZE as u64)
            .checked_add(index_size)
            .ok_or(PackError::IndexTooLarge(index_size))?;
        if index_end > file_size {
            return Err(PackError::Truncated {
                what: "asset pack index",
                offset: usize::try_from(index_end).unwrap_or(usize::MAX),
            });
        }
        if payload_offset < index_end {
            return Err(PackError::NonCanonicalPayloadOffset {
                id: "<header>".to_owned(),
                offset: payload_offset,
                expected: index_end,
            });
        }
        if payload_offset % PAYLOAD_ALIGNMENT != 0 {
            return Err(PackError::PayloadMisaligned {
                id: "<header>".to_owned(),
                offset: payload_offset,
            });
        }
        let expected =
            align_up(index_end, PAYLOAD_ALIGNMENT).ok_or(PackError::IndexTooLarge(index_size))?;
        if payload_offset != expected {
            return Err(PackError::NonCanonicalPayloadOffset {
                id: "<header>".to_owned(),
                offset: payload_offset,
                expected,
            });
        }
        if file_size < payload_offset {
            return Err(PackError::PayloadOutOfRange {
                id: "<header>".to_owned(),
                offset: payload_offset,
                length: 0,
                file_size,
            });
        }
        Ok(Self {
            entry_count,
            index_size,
            payload_offset,
            file_size,
        })
    }
}

/// Разобрать заголовок и индекс из полного буфера пака.
pub(crate) fn parse_index(data: &[u8]) -> Result<(Header, Vec<Entry>), PackError> {
    let header = Header::parse(data, data.len() as u64)?;
    let index_start = HEADER_SIZE;
    let index_end = index_start
        .checked_add(
            usize::try_from(header.index_size)
                .map_err(|_| PackError::IndexTooLarge(header.index_size))?,
        )
        .ok_or(PackError::IndexTooLarge(header.index_size))?;
    let index = data
        .get(index_start..index_end)
        .ok_or(PackError::Truncated {
            what: "asset pack index",
            offset: index_start,
        })?;
    let entries = parse_entries(index, &header)?;
    Ok((header, entries))
}

pub(crate) fn parse_entries(index: &[u8], header: &Header) -> Result<Vec<Entry>, PackError> {
    let mut entries = Vec::with_capacity(header.entry_count as usize);
    let mut cursor = 0usize;
    let mut previous_id: Option<&str> = None;
    let mut expected_offset = header.payload_offset;
    let mut last_end = header.payload_offset;

    for number in 0..header.entry_count {
        let prefix_end = cursor
            .checked_add(ENTRY_PREFIX_SIZE)
            .ok_or(PackError::TruncatedIndex { entry: number })?;
        let prefix = index
            .get(cursor..prefix_end)
            .ok_or(PackError::TruncatedIndex { entry: number })?;
        let payload_offset = read_u64(prefix, 0)?;
        let payload_length = read_u64(prefix, 8)?;
        let mut digest = [0u8; 32];
        digest.copy_from_slice(&prefix[16..48]);
        let metadata_length = usize::try_from(read_u32(prefix, 48)?)
            .map_err(|_| PackError::TruncatedIndex { entry: number })?;
        let id_length = usize::from(read_u16(prefix, 52)?);
        let source_length = usize::from(read_u16(prefix, 54)?);
        let kind_code = prefix[56];
        let flags = prefix[57];
        let reserved_a = read_u16(prefix, 58)?;
        let reserved_b = read_u32(prefix, 60)?;

        if id_length == 0 {
            return Err(PackError::EmptyId { entry: number });
        }
        if flags != 0 || reserved_a != 0 || reserved_b != 0 {
            return Err(PackError::BadEntryFlags {
                entry: number,
                flags,
            });
        }
        let kind = AssetKind::from_code(kind_code).ok_or(PackError::UnknownKind {
            entry: number,
            code: kind_code,
        })?;

        let record_size = ENTRY_PREFIX_SIZE
            .checked_add(id_length)
            .and_then(|size| size.checked_add(source_length))
            .and_then(|size| size.checked_add(metadata_length))
            .ok_or(PackError::TruncatedIndex { entry: number })?;
        let record_end = cursor
            .checked_add(record_size)
            .ok_or(PackError::TruncatedIndex { entry: number })?;
        let record = index
            .get(cursor..record_end)
            .ok_or(PackError::TruncatedIndex { entry: number })?;

        let id_start = ENTRY_PREFIX_SIZE;
        let id_end = id_start + id_length;
        let source_start = id_end;
        let source_end = source_start + source_length;
        let metadata_start = source_end;
        let metadata_end = metadata_start + metadata_length;
        let id = std::str::from_utf8(&record[id_start..id_end])
            .map_err(|_| PackError::InvalidUtf8 { field: "id" })?;
        let asset_id = AssetId::new(id).map_err(|_| PackError::EmptyId { entry: number })?;
        let source_path = if source_length == 0 {
            None
        } else {
            Some(
                std::str::from_utf8(&record[source_start..source_end])
                    .map_err(|_| PackError::InvalidUtf8 {
                        field: "source path",
                    })?
                    .to_owned(),
            )
        };
        let metadata = if metadata_length == 0 {
            None
        } else {
            Some(
                std::str::from_utf8(&record[metadata_start..metadata_end])
                    .map_err(|_| PackError::InvalidUtf8 { field: "metadata" })?
                    .to_owned(),
            )
        };

        if let Some(previous) = previous_id {
            if id == previous {
                return Err(PackError::DuplicateId(id.to_owned()));
            }
            if id < previous {
                return Err(PackError::UnsortedIndex(id.to_owned()));
            }
        }
        previous_id = Some(id);

        if payload_offset % PAYLOAD_ALIGNMENT != 0 {
            return Err(PackError::PayloadMisaligned {
                id: id.to_owned(),
                offset: payload_offset,
            });
        }
        if payload_offset != expected_offset {
            return Err(PackError::NonCanonicalPayloadOffset {
                id: id.to_owned(),
                offset: payload_offset,
                expected: expected_offset,
            });
        }
        let end = payload_offset.checked_add(payload_length).ok_or_else(|| {
            PackError::PayloadOutOfRange {
                id: id.to_owned(),
                offset: payload_offset,
                length: payload_length,
                file_size: header.file_size,
            }
        })?;
        if end > header.file_size {
            return Err(PackError::PayloadOutOfRange {
                id: id.to_owned(),
                offset: payload_offset,
                length: payload_length,
                file_size: header.file_size,
            });
        }
        last_end = end;
        expected_offset =
            align_up(end, PAYLOAD_ALIGNMENT).ok_or_else(|| PackError::PayloadOutOfRange {
                id: id.to_owned(),
                offset: payload_offset,
                length: payload_length,
                file_size: header.file_size,
            })?;

        entries.push(Entry {
            id: asset_id,
            kind,
            byte_length: payload_length,
            sha256: digest,
            source_path,
            metadata,
            payload_offset,
        });
        cursor = record_end;
    }

    if cursor != index.len() {
        return Err(PackError::IndexSizeMismatch {
            declared: index.len(),
            consumed: cursor,
        });
    }
    if header.entry_count > 0 && last_end != header.file_size {
        return Err(PackError::PayloadEndMismatch {
            expected: last_end,
            actual: header.file_size,
        });
    }
    if header.entry_count == 0 && header.file_size != header.payload_offset {
        return Err(PackError::EmptyPackTrailingData {
            file_size: header.file_size,
            payload_offset: header.payload_offset,
        });
    }
    Ok(entries)
}

fn align_up(value: u64, alignment: u64) -> Option<u64> {
    let mask = alignment.checked_sub(1)?;
    value.checked_add(mask).map(|aligned| aligned & !mask)
}

/// Проверить границы записи и SHA-256 для уже загруженного буфера.
pub(crate) fn checked_payload<'a>(
    data: &'a [u8],
    entry: &Entry,
    file_size: u64,
) -> Result<&'a [u8], PackError> {
    let out_of_range = || PackError::PayloadOutOfRange {
        id: entry.id().to_owned(),
        offset: entry.payload_offset,
        length: entry.byte_length,
        file_size,
    };
    let start = usize::try_from(entry.payload_offset).map_err(|_| out_of_range())?;
    let length = usize::try_from(entry.byte_length).map_err(|_| out_of_range())?;
    let end = start.checked_add(length).ok_or_else(out_of_range)?;
    let bytes = data.get(start..end).ok_or_else(out_of_range)?;
    let actual = sha256::digest(bytes);
    if actual != entry.sha256 {
        return Err(PackError::HashMismatch {
            id: entry.id().to_owned(),
        });
    }
    Ok(bytes)
}

fn read_u16(data: &[u8], offset: usize) -> Result<u16, PackError> {
    let end = offset.checked_add(2).ok_or(PackError::Truncated {
        what: "u16",
        offset,
    })?;
    let bytes = data.get(offset..end).ok_or(PackError::Truncated {
        what: "u16",
        offset,
    })?;
    Ok(u16::from_le_bytes([bytes[0], bytes[1]]))
}

fn read_u32(data: &[u8], offset: usize) -> Result<u32, PackError> {
    let end = offset.checked_add(4).ok_or(PackError::Truncated {
        what: "u32",
        offset,
    })?;
    let bytes = data.get(offset..end).ok_or(PackError::Truncated {
        what: "u32",
        offset,
    })?;
    Ok(u32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]))
}

fn read_u64(data: &[u8], offset: usize) -> Result<u64, PackError> {
    let end = offset.checked_add(8).ok_or(PackError::Truncated {
        what: "u64",
        offset,
    })?;
    let bytes = data.get(offset..end).ok_or(PackError::Truncated {
        what: "u64",
        offset,
    })?;
    Ok(u64::from_le_bytes([
        bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7],
    ]))
}
