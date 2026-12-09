//! File-backed OCPK reader: заголовок и индекс читаются один раз, payload —
//! позиционными чтениями.
//!
//! Это streaming-путь для больших паков: [`FileAssetPack::open`] не загружает
//! payload-блобы, а [`FileAssetPack::read_at`] умеет отдать произвольный
//! диапазон файла. Registry использует тот же тип, поэтому `load(id)` читает
//! только один ассет, а не весь `.ocpk`.

use std::fs::File;
use std::io;
use std::path::{Path, PathBuf};

use crate::sha256;
use crate::{parse_entries, Entry, Header, PackError, HEADER_SIZE};

/// Открытый файл пака с разобранным индексом.
///
/// Держит `File` и не хранит payload'ы. Все чтения идут через `&self` и
/// позиционный доступ ОС, поэтому один читатель не сдвигает курсор другого.
#[derive(Debug)]
pub struct FileAssetPack {
    file: File,
    path: PathBuf,
    header: Header,
    entries: Vec<Entry>,
}

impl FileAssetPack {
    /// Открыть пак и проверить заголовок/индекс. Payload'ы не читаются и не
    /// хэшируются до [`Self::payload`] / [`Self::read_at`].
    pub fn open(path: &Path) -> Result<Self, PackError> {
        let file = File::open(path).map_err(|error| io_error(path, &error))?;
        let file_size = file
            .metadata()
            .map_err(|error| io_error(path, &error))?
            .len();
        if file_size < HEADER_SIZE as u64 {
            return Err(PackError::Truncated {
                what: "asset pack header",
                offset: file_size as usize,
            });
        }

        let mut header_bytes = [0u8; HEADER_SIZE];
        read_exact_at(&file, 0, &mut header_bytes)?;
        let header = Header::parse(&header_bytes, file_size)?;

        let index_size = usize::try_from(header.index_size)
            .map_err(|_| PackError::IndexTooLarge(header.index_size))?;
        let mut index = vec![0u8; index_size];
        if index_size > 0 {
            read_exact_at(&file, HEADER_SIZE as u64, &mut index)?;
        }
        let entries = parse_entries(&index, &header)?;

        Ok(Self {
            file,
            path: path.to_path_buf(),
            header,
            entries,
        })
    }

    /// Путь, с которого был открыт пак. После swap это новый источник.
    pub fn path(&self) -> &Path {
        &self.path
    }

    pub fn entries(&self) -> &[Entry] {
        &self.entries
    }

    pub fn entry(&self, id: &str) -> Option<&Entry> {
        self.entries
            .binary_search_by(|entry| entry.id().as_bytes().cmp(id.as_bytes()))
            .ok()
            .map(|index| &self.entries[index])
    }

    /// Точная длина файла из заголовка.
    pub fn file_size(&self) -> u64 {
        self.header.file_size
    }

    /// Начало payload-региона.
    pub fn payload_offset(&self) -> u64 {
        self.header.payload_offset
    }

    /// Позиционное чтение `length` байт по `offset`.
    ///
    /// Диапазон обязан целиком лежать внутри файла: выход за `file_size`
    /// отклоняется [`PackError::ReadOutOfRange`], короткий файл —
    /// [`PackError::ShortRead`]. Сам `read_at` хэш не проверяет, потому что
    /// диапазон может быть произвольным; для целого payload используйте
    /// [`Self::payload`] / [`Self::payload_of`].
    pub fn read_at(&self, offset: u64, length: u64) -> Result<Vec<u8>, PackError> {
        let end = offset
            .checked_add(length)
            .ok_or(PackError::ReadOutOfRange {
                offset,
                length,
                file_size: self.header.file_size,
            })?;
        if end > self.header.file_size {
            return Err(PackError::ReadOutOfRange {
                offset,
                length,
                file_size: self.header.file_size,
            });
        }
        let length = usize::try_from(length).map_err(|_| PackError::ReadOutOfRange {
            offset,
            length,
            file_size: self.header.file_size,
        })?;
        let mut bytes = vec![0u8; length];
        if length > 0 {
            read_exact_at(&self.file, offset, &mut bytes)?;
        }
        Ok(bytes)
    }

    /// Payload по id; читает только эту запись и проверяет SHA-256.
    pub fn payload(&self, id: &str) -> Result<Vec<u8>, PackError> {
        let entry = self
            .entry(id)
            .ok_or_else(|| PackError::NotFound(id.to_owned()))?;
        self.payload_of(entry)
    }

    /// Payload конкретной записи; проверяет границы и SHA-256.
    pub fn payload_of(&self, entry: &Entry) -> Result<Vec<u8>, PackError> {
        let bytes = self.read_at(entry.payload_offset(), entry.byte_length())?;
        let actual = sha256::digest(&bytes);
        if actual != *entry.sha256() {
            return Err(PackError::HashMismatch {
                id: entry.id().to_owned(),
            });
        }
        Ok(bytes)
    }

    /// Проверить хэши всех payload'ов, читая их по одному.
    pub fn verify_hashes(&self) -> Result<(), PackError> {
        for entry in &self.entries {
            self.payload_of(entry)?;
        }
        Ok(())
    }
}

fn io_error(path: &Path, error: &io::Error) -> PackError {
    PackError::Io(format!("{}: {error}", path.display()))
}

fn read_exact_at(file: &File, offset: u64, buffer: &mut [u8]) -> Result<(), PackError> {
    let mut filled = 0usize;
    while filled < buffer.len() {
        let current = offset
            .checked_add(filled as u64)
            .ok_or_else(|| PackError::Io("asset pack read offset overflow".to_owned()))?;
        let read = read_at_once(file, &mut buffer[filled..], current)
            .map_err(|error| PackError::Io(error.to_string()))?;
        if read == 0 {
            return Err(PackError::ShortRead {
                offset: current,
                expected: buffer.len() - filled,
            });
        }
        filled += read;
    }
    Ok(())
}

#[cfg(unix)]
fn read_at_once(file: &File, buffer: &mut [u8], offset: u64) -> io::Result<usize> {
    use std::os::unix::fs::FileExt;
    file.read_at(buffer, offset)
}

#[cfg(windows)]
fn read_at_once(file: &File, buffer: &mut [u8], offset: u64) -> io::Result<usize> {
    use std::os::windows::fs::FileExt;
    file.seek_read(buffer, offset)
}

#[cfg(not(any(unix, windows)))]
fn read_at_once(file: &File, buffer: &mut [u8], offset: u64) -> io::Result<usize> {
    use std::io::{Read, Seek, SeekFrom};
    let mut clone = file.try_clone()?;
    clone.seek(SeekFrom::Start(offset))?;
    clone.read(buffer)
}
