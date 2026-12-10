//! Детерминированный writer контейнера `OCPK` v1.
//!
//! Формат описан в `docs/ASSET-PACK.md`. Крейт — cook-time пара к reader'у
//! [`oncraft_asset::AssetPack`]:
//!
//! - вход — явный набор [`PackEntry`] с готовыми payload-байтами;
//! - writer сортирует записи по `id` как по беззнаковым UTF-8 байтам, поэтому
//!   один и тот же логический набор всегда даёт один и тот же файл независимо
//!   от порядка аргументов;
//! - заголовок — 64 байта, каждая запись индекса — 64-байтовый префикс и три
//!   строки UTF-8, payload'ы выровнены на 64 байта;
//! - [`write`] пишет соседний tmp-файл и атомарно заменяет цель, с fallback
//!   `remove + rename`.
//!
//! Крейт не использует `unsafe`, wall clock или случайные значения. Верхняя
//! граница собранного файла — 2 GiB ([`MAX_PACK_BYTES`]): writer возвращает
//! канонические байты одним `Vec<u8>`.
//!
//! ```no_run
//! # fn main() -> Result<(), Box<dyn std::error::Error>> {
//! use oncraft_asset::AssetKind;
//! use oncraft_render_pack::{write, PackEntry};
//!
//! let stats = write(
//!     std::path::Path::new("assets.ocpk"),
//!     [
//!         PackEntry::new("scene/imported.json", AssetKind::Model, b"{}".to_vec()),
//!         PackEntry::new("textures/checker", AssetKind::Texture, b"png".to_vec()),
//!     ],
//! )?;
//! println!("{} bytes, {} entries", stats.size, stats.entry_count);
//! # Ok(())
//! # }
//! ```

#![forbid(unsafe_code)]

use std::collections::BTreeSet;
use std::fs;
use std::io::Write as _;
use std::path::{Path, PathBuf};

use oncraft_asset::sha256;
use oncraft_asset::{
    ENTRY_PREFIX_SIZE, HEADER_SIZE, MAGIC, MAX_ENTRY_COUNT, MAX_INDEX_BYTES, PAYLOAD_ALIGNMENT,
    VERSION,
};

/// Re-exported so cookers can construct [`PackEntry`] without depending on
/// `oncraft-asset` directly.
pub use oncraft_asset::AssetKind;

/// Верхняя граница собранного пака: 2 GiB.
///
/// Ограничение связано с тем, что [`build`] возвращает один `Vec<u8>`, как и
/// Kotlin-writer v1. Файлы больше этого размера требуют отдельного streaming
/// writer'а и версии формата.
pub const MAX_PACK_BYTES: u64 = 2 * 1024 * 1024 * 1024;

/// Один вход writer'а: готовые cooked-байты, а не путь.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PackEntry {
    pub id: String,
    pub kind: AssetKind,
    pub bytes: Vec<u8>,
    /// Необязательный исходный путь из манифеста. В пак попадает как есть.
    pub source_path: Option<String>,
    /// Необязательные UTF-8 метаданные (обычно компактный JSON).
    pub metadata: Option<String>,
}

impl PackEntry {
    pub fn new(id: impl Into<String>, kind: AssetKind, bytes: impl Into<Vec<u8>>) -> Self {
        Self {
            id: id.into(),
            kind,
            bytes: bytes.into(),
            source_path: None,
            metadata: None,
        }
    }

    pub fn with_source_path(mut self, source_path: impl Into<String>) -> Self {
        self.source_path = Some(source_path.into());
        self
    }

    pub fn with_metadata(mut self, metadata: impl Into<String>) -> Self {
        self.metadata = Some(metadata.into());
        self
    }
}

/// Ограничения конкретной сборки. Значения могут только ужесточать
/// абсолютные лимиты reader'а и [`MAX_PACK_BYTES`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PackLimits {
    pub max_entry_count: u32,
    pub max_pack_bytes: u64,
}

impl Default for PackLimits {
    fn default() -> Self {
        Self {
            max_entry_count: MAX_ENTRY_COUNT,
            max_pack_bytes: MAX_PACK_BYTES,
        }
    }
}

/// Ошибка сборки или записи пака.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PackError {
    /// Пустой id запрещён и reader'ом, и writer'ом.
    EmptyId,
    /// Два входа с одинаковым id.
    DuplicateId(String),
    /// id не помещается в `u16`-длину записи индекса.
    IdTooLong {
        id: String,
        bytes: usize,
        max: usize,
    },
    /// Записей больше, чем допускает лимит.
    TooManyEntries { count: usize, max: u32 },
    /// `sourcePath` не помещается в `u16`-длину записи индекса.
    SourcePathTooLong {
        id: String,
        bytes: usize,
        max: usize,
    },
    /// metadata не помещается в `u32`-длину записи индекса.
    MetadataTooLarge { id: String, bytes: usize, max: u64 },
    /// Индекс превышает лимит reader'а.
    IndexTooLarge { bytes: u64, max: u64 },
    /// Собранный файл больше разрешённого размера.
    PackTooLarge { bytes: u64, max: u64 },
    /// Переполнение при расчёте раскладки.
    SizeOverflow,
    /// Ошибка файловой системы.
    Io(String),
}

impl PackError {
    /// True для ошибок файловой системы; CLI маппит их в exit code 4.
    pub fn is_io(&self) -> bool {
        matches!(self, Self::Io(_))
    }
}

impl std::fmt::Display for PackError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::EmptyId => write!(formatter, "asset pack id must not be empty"),
            Self::DuplicateId(id) => write!(formatter, "duplicate asset pack id '{id}'"),
            Self::IdTooLong { id, bytes, max } => write!(
                formatter,
                "asset pack id '{id}' is {bytes} bytes, the OCPK limit is {max}"
            ),
            Self::TooManyEntries { count, max } => write!(
                formatter,
                "asset pack has {count} entries, the limit is {max}"
            ),
            Self::SourcePathTooLong { id, bytes, max } => write!(
                formatter,
                "source path for '{id}' is {bytes} bytes, the OCPK limit is {max}"
            ),
            Self::MetadataTooLarge { id, bytes, max } => write!(
                formatter,
                "metadata for '{id}' is {bytes} bytes, the OCPK limit is {max}"
            ),
            Self::IndexTooLarge { bytes, max } => write!(
                formatter,
                "asset pack index is {bytes} bytes, the limit is {max}"
            ),
            Self::PackTooLarge { bytes, max } => {
                write!(formatter, "asset pack is {bytes} bytes, the limit is {max}")
            }
            Self::SizeOverflow => {
                write!(formatter, "asset pack layout overflows its supported range")
            }
            Self::Io(message) => write!(formatter, "asset pack I/O: {message}"),
        }
    }
}

impl std::error::Error for PackError {}

/// Итог записи пака.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PackStats {
    pub sha256: [u8; 32],
    pub size: u64,
    pub entry_count: u32,
}

impl PackStats {
    /// Lowercase SHA-256 всего файла — тот же вид, что `sha256sum`.
    pub fn sha256_hex(&self) -> String {
        sha256::hex(&self.sha256)
    }
}

/// Собрать канонические байты пака с абсолютными лимитами по умолчанию.
pub fn build(entries: impl IntoIterator<Item = PackEntry>) -> Result<Vec<u8>, PackError> {
    Ok(build_inner(entries, PackLimits::default())?.bytes)
}

/// Собрать канонические байты пака с явными ограничениями.
pub fn build_with_limits(
    entries: impl IntoIterator<Item = PackEntry>,
    limits: PackLimits,
) -> Result<Vec<u8>, PackError> {
    Ok(build_inner(entries, limits)?.bytes)
}

/// Собрать и атомарно записать пак.
pub fn write(
    path: &Path,
    entries: impl IntoIterator<Item = PackEntry>,
) -> Result<PackStats, PackError> {
    write_with_limits(path, entries, PackLimits::default())
}

/// Собрать и атомарно записать пак с явными ограничениями.
pub fn write_with_limits(
    path: &Path,
    entries: impl IntoIterator<Item = PackEntry>,
    limits: PackLimits,
) -> Result<PackStats, PackError> {
    let built = build_inner(entries, limits)?;
    write_atomic(path, &built.bytes)?;
    Ok(PackStats {
        sha256: sha256::digest(&built.bytes),
        size: built.bytes.len() as u64,
        entry_count: built.entry_count,
    })
}

struct BuiltPack {
    bytes: Vec<u8>,
    entry_count: u32,
}

struct PreparedEntry {
    id_bytes: Vec<u8>,
    source_bytes: Vec<u8>,
    metadata_bytes: Vec<u8>,
    kind: AssetKind,
    payload: Vec<u8>,
    digest: [u8; 32],
    payload_offset: u64,
}

fn build_inner(
    entries: impl IntoIterator<Item = PackEntry>,
    limits: PackLimits,
) -> Result<BuiltPack, PackError> {
    let max_entries = limits.max_entry_count.min(MAX_ENTRY_COUNT);
    let max_bytes = limits.max_pack_bytes.min(MAX_PACK_BYTES);

    let mut prepared = Vec::new();
    let mut seen = BTreeSet::new();
    for entry in entries {
        let id_bytes = entry.id.into_bytes();
        if id_bytes.is_empty() {
            return Err(PackError::EmptyId);
        }
        if id_bytes.len() > u16::MAX as usize {
            return Err(PackError::IdTooLong {
                id: String::from_utf8_lossy(&id_bytes).into_owned(),
                bytes: id_bytes.len(),
                max: u16::MAX as usize,
            });
        }
        if !seen.insert(id_bytes.clone()) {
            return Err(PackError::DuplicateId(
                String::from_utf8_lossy(&id_bytes).into_owned(),
            ));
        }

        let source_bytes = entry
            .source_path
            .map(String::into_bytes)
            .unwrap_or_default();
        if source_bytes.len() > u16::MAX as usize {
            return Err(PackError::SourcePathTooLong {
                id: String::from_utf8_lossy(&id_bytes).into_owned(),
                bytes: source_bytes.len(),
                max: u16::MAX as usize,
            });
        }
        let metadata_bytes = entry.metadata.map(String::into_bytes).unwrap_or_default();
        if metadata_bytes.len() as u64 > u64::from(u32::MAX) {
            return Err(PackError::MetadataTooLarge {
                id: String::from_utf8_lossy(&id_bytes).into_owned(),
                bytes: metadata_bytes.len(),
                max: u64::from(u32::MAX),
            });
        }

        prepared.push(PreparedEntry {
            id_bytes,
            source_bytes,
            metadata_bytes,
            kind: entry.kind,
            digest: sha256::digest(&entry.bytes),
            payload: entry.bytes,
            payload_offset: 0,
        });
    }

    if prepared.len() > max_entries as usize {
        return Err(PackError::TooManyEntries {
            count: prepared.len(),
            max: max_entries,
        });
    }

    // Canonical order: unsigned UTF-8 bytes, identical to the reader.
    prepared.sort_by(|left, right| left.id_bytes.cmp(&right.id_bytes));

    let mut index_size = 0u64;
    for entry in &prepared {
        let record_size = (ENTRY_PREFIX_SIZE
            + entry.id_bytes.len()
            + entry.source_bytes.len()
            + entry.metadata_bytes.len()) as u64;
        index_size = index_size
            .checked_add(record_size)
            .ok_or(PackError::SizeOverflow)?;
    }
    if index_size > MAX_INDEX_BYTES {
        return Err(PackError::IndexTooLarge {
            bytes: index_size,
            max: MAX_INDEX_BYTES,
        });
    }

    let index_end = (HEADER_SIZE as u64)
        .checked_add(index_size)
        .ok_or(PackError::SizeOverflow)?;
    let payload_offset = align_up(index_end, PAYLOAD_ALIGNMENT).ok_or(PackError::SizeOverflow)?;

    let mut cursor = payload_offset;
    for entry in &mut prepared {
        entry.payload_offset = cursor;
        let length = entry.payload.len() as u64;
        cursor = cursor.checked_add(length).ok_or(PackError::SizeOverflow)?;
        cursor = align_up(cursor, PAYLOAD_ALIGNMENT).ok_or(PackError::SizeOverflow)?;
    }

    let file_size = match prepared.last() {
        Some(entry) => entry
            .payload_offset
            .checked_add(entry.payload.len() as u64)
            .ok_or(PackError::SizeOverflow)?,
        None => payload_offset,
    };
    if file_size > max_bytes {
        return Err(PackError::PackTooLarge {
            bytes: file_size,
            max: max_bytes,
        });
    }
    let file_size_usize = usize::try_from(file_size).map_err(|_| PackError::PackTooLarge {
        bytes: file_size,
        max: max_bytes.min(usize::MAX as u64),
    })?;

    let mut bytes = vec![0u8; file_size_usize];
    write_header(
        &mut bytes,
        prepared.len() as u32,
        index_size,
        payload_offset,
        file_size,
    );

    let mut index_cursor = HEADER_SIZE;
    for entry in &prepared {
        write_index_entry(&mut bytes, index_cursor, entry);
        index_cursor += ENTRY_PREFIX_SIZE
            + entry.id_bytes.len()
            + entry.source_bytes.len()
            + entry.metadata_bytes.len();
        let start = usize::try_from(entry.payload_offset).map_err(|_| PackError::PackTooLarge {
            bytes: file_size,
            max: max_bytes,
        })?;
        let end = start
            .checked_add(entry.payload.len())
            .ok_or(PackError::SizeOverflow)?;
        bytes[start..end].copy_from_slice(&entry.payload);
    }
    debug_assert_eq!(index_cursor, HEADER_SIZE + index_size as usize);

    Ok(BuiltPack {
        bytes,
        entry_count: prepared.len() as u32,
    })
}

fn write_header(
    bytes: &mut [u8],
    entry_count: u32,
    index_size: u64,
    payload_offset: u64,
    file_size: u64,
) {
    bytes[..4].copy_from_slice(MAGIC);
    put_u16(bytes, 4, VERSION);
    put_u16(bytes, 6, 0); // flags
    put_u32(bytes, 8, entry_count);
    put_u32(bytes, 12, HEADER_SIZE as u32);
    put_u64(bytes, 16, HEADER_SIZE as u64);
    put_u64(bytes, 24, index_size);
    put_u64(bytes, 32, payload_offset);
    put_u64(bytes, 40, file_size);
    // bytes[48..64] stay zero (reserved).
}

fn write_index_entry(bytes: &mut [u8], offset: usize, entry: &PreparedEntry) {
    put_u64(bytes, offset, entry.payload_offset);
    put_u64(bytes, offset + 8, entry.payload.len() as u64);
    bytes[offset + 16..offset + 48].copy_from_slice(&entry.digest);
    put_u32(bytes, offset + 48, entry.metadata_bytes.len() as u32);
    put_u16(bytes, offset + 52, entry.id_bytes.len() as u16);
    put_u16(bytes, offset + 54, entry.source_bytes.len() as u16);
    bytes[offset + 56] = entry.kind.code();
    bytes[offset + 57] = 0; // flags
    put_u16(bytes, offset + 58, 0);
    put_u32(bytes, offset + 60, 0);

    let mut cursor = offset + ENTRY_PREFIX_SIZE;
    bytes[cursor..cursor + entry.id_bytes.len()].copy_from_slice(&entry.id_bytes);
    cursor += entry.id_bytes.len();
    bytes[cursor..cursor + entry.source_bytes.len()].copy_from_slice(&entry.source_bytes);
    cursor += entry.source_bytes.len();
    bytes[cursor..cursor + entry.metadata_bytes.len()].copy_from_slice(&entry.metadata_bytes);
}

fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), PackError> {
    let parent = path
        .parent()
        .filter(|parent| !parent.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    fs::create_dir_all(parent)
        .map_err(|error| PackError::Io(format!("{}: {error}", parent.display())))?;

    let file_name = path
        .file_name()
        .ok_or_else(|| PackError::Io(format!("{}: not a file path", path.display())))?;
    let mut tmp_name = std::ffi::OsString::from(".");
    tmp_name.push(file_name);
    tmp_name.push(".tmp");
    let tmp: PathBuf = parent.join(tmp_name);

    let result = write_and_replace(&tmp, path, bytes);
    if result.is_err() {
        let _ = fs::remove_file(&tmp);
    }
    result
}

fn write_and_replace(tmp: &Path, path: &Path, bytes: &[u8]) -> Result<(), PackError> {
    let mut file = fs::File::create(tmp)
        .map_err(|error| PackError::Io(format!("{}: {error}", tmp.display())))?;
    file.write_all(bytes)
        .map_err(|error| PackError::Io(format!("{}: {error}", tmp.display())))?;
    file.sync_all()
        .map_err(|error| PackError::Io(format!("{}: {error}", tmp.display())))?;
    drop(file);

    match fs::rename(tmp, path) {
        Ok(()) => Ok(()),
        Err(first_error) => {
            // Some platforms/filesystems refuse to replace an existing target
            // with rename. Fall back to remove + rename; the tmp file remains
            // the only partially written artifact on failure.
            if path.exists() {
                fs::remove_file(path)
                    .map_err(|error| PackError::Io(format!("{}: {error}", path.display())))?;
                fs::rename(tmp, path)
                    .map_err(|error| PackError::Io(format!("{}: {error}", path.display())))
            } else {
                Err(PackError::Io(format!("{}: {first_error}", path.display())))
            }
        }
    }
}

fn align_up(value: u64, alignment: u64) -> Option<u64> {
    let mask = alignment.checked_sub(1)?;
    value.checked_add(mask).map(|aligned| aligned & !mask)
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

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(id: &str, bytes: &[u8]) -> PackEntry {
        PackEntry::new(id, AssetKind::Raw, bytes.to_vec())
    }

    #[test]
    fn rejects_empty_and_duplicate_ids() {
        assert_eq!(Err(PackError::EmptyId), build([entry("", b"x")]));

        let duplicate = build([entry("a", b"one"), entry("a", b"two")]);
        assert!(matches!(duplicate, Err(PackError::DuplicateId(id)) if id == "a"));
    }

    #[test]
    fn rejects_oversized_ids_and_strings() {
        let oversized = "a".repeat(u16::MAX as usize + 1);
        assert!(matches!(
            build([entry(&oversized, b"x")]),
            Err(PackError::IdTooLong { .. })
        ));

        let source = PackEntry::new("a", AssetKind::Raw, b"x".to_vec())
            .with_source_path("s".repeat(u16::MAX as usize + 1));
        assert!(matches!(
            build([source]),
            Err(PackError::SourcePathTooLong { .. })
        ));
    }

    #[test]
    fn limits_can_only_be_lowered_and_are_enforced() {
        let limits = PackLimits {
            max_entry_count: 1,
            max_pack_bytes: MAX_PACK_BYTES,
        };
        assert!(matches!(
            build_with_limits([entry("a", b"1"), entry("b", b"2")], limits),
            Err(PackError::TooManyEntries { count: 2, max: 1 })
        ));

        let limits = PackLimits {
            max_entry_count: MAX_ENTRY_COUNT,
            max_pack_bytes: HEADER_SIZE as u64,
        };
        assert!(matches!(
            build_with_limits([entry("a", b"payload")], limits),
            Err(PackError::PackTooLarge { .. })
        ));
    }

    #[test]
    fn empty_input_produces_a_64_byte_header() {
        let bytes = build([]).unwrap();
        assert_eq!(HEADER_SIZE, bytes.len());
        assert_eq!(MAGIC, &bytes[..4]);
        assert_eq!(VERSION, u16::from_le_bytes([bytes[4], bytes[5]]));
        assert_eq!(64, u64::from_le_bytes(bytes[32..40].try_into().unwrap()));
        assert_eq!(64, u64::from_le_bytes(bytes[40..48].try_into().unwrap()));
    }
}
