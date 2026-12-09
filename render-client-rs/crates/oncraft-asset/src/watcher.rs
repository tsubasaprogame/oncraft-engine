//! Opt-in watcher для cooked OCPK-пака.
//!
//! Watcher не запускает поток и не спит: вызывающий код сам решает, когда
//! звать [`PackWatcher::poll`]. Поэтому тесты детерминированы, а частота
//! опроса остаётся за игровым циклом/инструментом.
//!
//! # Модель
//!
//! - `poll` снимает fingerprint файла: длину, `modified` и (по умолчанию)
//!   SHA-256 всего файла.
//! - Если fingerprint не изменился, возвращается [`WatchOutcome::Unchanged`]
//!   и store не трогается.
//! - Если изменился, выполняется ровно один [`AssetStore::swap_file`]. Успех
//!   возвращает [`WatchOutcome::Swapped`], ошибка валидации —
//!   [`WatchOutcome::Failed`] со старым паком в store.
//! - Fingerprint неудачного кандидата запоминается, чтобы битый файл не
//!   приводил к попытке swap'а на каждом poll'е. После исправления файла
//!   fingerprint изменится и будет новая попытка.
//!
//! `modified`/size дешёвые, но не всегда надёжны: некоторые инструменты
//! сохраняют timestamps при копировании. Поэтому content-hash включён по
//! умолчанию; для больших паков его можно выключить через
//! [`PackWatcher::with_content_hash`] и опрашивать только metadata.

use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime};

use crate::registry::{AssetStore, SwapError, SwapReport};
use crate::sha256;
use crate::PackError;

/// Наблюдаемое состояние файла пака.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PackFingerprint {
    /// Длина файла в байтах.
    pub len: u64,
    /// `modified` из metadata, если файловая система его отдаёт.
    pub modified: Option<SystemTime>,
    /// SHA-256 всего файла; `None`, если watcher работает без content-hash.
    pub sha256: Option<[u8; 32]>,
}

impl PackFingerprint {
    /// Совпадает ли наблюдаемое состояние с прежним.
    ///
    /// Если оба снимка содержат content-hash, решает он: перезапись теми же
    /// байтами с другим `modified` — не изменение. Без хэша сравниваются
    /// длина и `modified`.
    pub fn matches(&self, other: &Self) -> bool {
        match (self.sha256, other.sha256) {
            (Some(left), Some(right)) => left == right && self.len == other.len,
            _ => self.len == other.len && self.modified == other.modified,
        }
    }
}

/// Результат одного [`PackWatcher::poll`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum WatchOutcome {
    /// Fingerprint совпал с прошлым; swap не выполнялся.
    Unchanged,
    /// Пак заменён; отчёт описывает diff.
    Swapped(SwapReport),
    /// Новый файл не прошёл валидацию; активный пак остался прежним.
    Failed(SwapError),
}

impl WatchOutcome {
    pub fn is_unchanged(&self) -> bool {
        matches!(self, Self::Unchanged)
    }
}

/// Caller-driven watcher одного файла пака.
#[derive(Debug)]
pub struct PackWatcher {
    path: PathBuf,
    interval: Duration,
    content_hash: bool,
    last: Option<PackFingerprint>,
    polls: u64,
    swaps: u64,
    failures: u64,
}

impl PackWatcher {
    /// Создать watcher. `interval` хранится как подсказка вызывающему коду;
    /// `poll` никогда не спит.
    pub fn new(path: impl Into<PathBuf>, interval: Duration) -> Self {
        Self {
            path: path.into(),
            interval,
            content_hash: true,
            last: None,
            polls: 0,
            swaps: 0,
            failures: 0,
        }
    }

    /// Включить/выключить SHA-256 всего файла в fingerprint.
    ///
    /// Content-hash ловит замену с теми же size/`modified` (например, copy с
    /// сохранением timestamps), но читает весь пак на каждом poll'е.
    pub fn with_content_hash(mut self, enabled: bool) -> Self {
        self.content_hash = enabled;
        self
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    pub fn interval(&self) -> Duration {
        self.interval
    }

    pub fn content_hash(&self) -> bool {
        self.content_hash
    }

    pub fn last_fingerprint(&self) -> Option<PackFingerprint> {
        self.last
    }

    pub fn polls(&self) -> u64 {
        self.polls
    }

    pub fn swaps(&self) -> u64 {
        self.swaps
    }

    pub fn failures(&self) -> u64 {
        self.failures
    }

    /// Запомнить текущее состояние файла без swap'а.
    ///
    /// Нужен, когда store уже открыт с этого пути: первый `poll` не должен
    /// считать тот же самый файл заменой.
    pub fn prime(&mut self) -> Result<PackFingerprint, PackError> {
        let fingerprint = observe(&self.path, self.content_hash)?;
        self.last = Some(fingerprint);
        Ok(fingerprint)
    }

    /// Проверить файл и выполнить не более одной замены пака.
    ///
    /// Ошибка `Err` означает, что metadata/файл нельзя прочитать (например,
    /// файл удалён); store при этом не меняется. Ошибка валидации нового пака
    /// приходит как [`WatchOutcome::Failed`], потому что это ожидаемое
    /// состояние во время пересборки.
    pub fn poll(&mut self, store: &mut AssetStore) -> Result<WatchOutcome, PackError> {
        self.polls += 1;
        let fingerprint = observe(&self.path, self.content_hash)?;
        if self.last.is_some_and(|last| last.matches(&fingerprint)) {
            self.last = Some(fingerprint);
            return Ok(WatchOutcome::Unchanged);
        }

        // Запоминаем кандидата до swap'а: битый файл репортится один раз и
        // повторяется только после следующего изменения fingerprint'а.
        self.last = Some(fingerprint);
        match store.swap_file(&self.path) {
            Ok(report) => {
                self.swaps += 1;
                Ok(WatchOutcome::Swapped(report))
            }
            Err(error) => {
                self.failures += 1;
                Ok(WatchOutcome::Failed(error))
            }
        }
    }
}

fn observe(path: &Path, content_hash: bool) -> Result<PackFingerprint, PackError> {
    let metadata = std::fs::metadata(path).map_err(|error| io_error(path, &error))?;
    if content_hash {
        let bytes = std::fs::read(path).map_err(|error| io_error(path, &error))?;
        let metadata = std::fs::metadata(path).map_err(|error| io_error(path, &error))?;
        return Ok(PackFingerprint {
            len: bytes.len() as u64,
            modified: metadata.modified().ok(),
            sha256: Some(sha256::digest(&bytes)),
        });
    }
    Ok(PackFingerprint {
        len: metadata.len(),
        modified: metadata.modified().ok(),
        sha256: None,
    })
}

fn io_error(path: &Path, error: &std::io::Error) -> PackError {
    PackError::Io(format!("{}: {error}", path.display()))
}
