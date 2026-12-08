//! Стабильные логические id и generational handles runtime-слоя.
//!
//! `AssetId` — это не путь и не индекс в массиве: id остаётся тем же самым
//! после переупаковки пака, а порядок сравнения совпадает с OCPK-индексом
//! (беззнаковые UTF-8 байты).
//!
//! `AssetHandle` связывает id с поколением (`generation`). Поколение меняется
//! при новом владении и при `reload`, поэтому handle из прошлой эпохи нельзя
//! использовать для доступа к уже другим байтам.

use std::fmt;
use std::str::FromStr;
use std::sync::Arc;

/// Максимальная длина id в UTF-8 байтах: столько же, сколько `idLength` в
/// 64-байтовом префиксе записи OCPK.
pub const MAX_ID_BYTES: usize = u16::MAX as usize;

/// Ошибка невалидного стабильного id.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AssetIdError {
    /// Пустая строка не является логическим id.
    Empty,
    /// id не помещается в `u16`-длину индекса OCPK.
    TooLong { bytes: usize },
}

impl fmt::Display for AssetIdError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Empty => write!(formatter, "asset id must not be empty"),
            Self::TooLong { bytes } => write!(
                formatter,
                "asset id is {bytes} bytes, the OCPK limit is {MAX_ID_BYTES}"
            ),
        }
    }
}

impl std::error::Error for AssetIdError {}

/// Стабильный логический идентификатор ассета.
///
/// Внутри — `Arc<str>`, поэтому handle'ы и записи индекса делят одну строку,
/// а не копируют её. `Ord` сравнивает строку побайтово, как и OCPK-индекс.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct AssetId(Arc<str>);

impl AssetId {
    /// Проверить и создать id.
    pub fn new(id: impl AsRef<str>) -> Result<Self, AssetIdError> {
        let text = id.as_ref();
        let bytes = text.len();
        if bytes == 0 {
            return Err(AssetIdError::Empty);
        }
        if bytes > MAX_ID_BYTES {
            return Err(AssetIdError::TooLong { bytes });
        }
        Ok(Self(Arc::from(text)))
    }

    /// Строка id. Всегда непустая и не длиннее [`MAX_ID_BYTES`].
    pub fn as_str(&self) -> &str {
        &self.0
    }

    /// Длина id в UTF-8 байтах.
    pub fn len(&self) -> usize {
        self.0.len()
    }

    pub fn is_empty(&self) -> bool {
        false
    }
}

impl fmt::Display for AssetId {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(&self.0)
    }
}

impl AsRef<str> for AssetId {
    fn as_ref(&self) -> &str {
        &self.0
    }
}

impl FromStr for AssetId {
    type Err = AssetIdError;

    fn from_str(text: &str) -> Result<Self, Self::Err> {
        Self::new(text)
    }
}

/// Поколение слота. Ноль означает «ещё ни разу не выдавался».
pub type Generation = u32;

/// Сильный handle на загруженный ассет.
///
/// Валиден только пока слот жив и `generation` совпадает. `unload`, `reload`
/// и новое владение после нулевого refcount'а меняют поколение, поэтому старый
/// handle отклоняется, а не читает чужие байты.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct AssetHandle {
    id: AssetId,
    generation: Generation,
}

impl AssetHandle {
    pub(crate) fn new(id: AssetId, generation: Generation) -> Self {
        Self { id, generation }
    }

    pub fn id(&self) -> &AssetId {
        &self.id
    }

    pub fn generation(&self) -> Generation {
        self.generation
    }
}

impl fmt::Display for AssetHandle {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(formatter, "{}#{}", self.id, self.generation)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_empty_and_oversized_ids() {
        assert_eq!(Err(AssetIdError::Empty), AssetId::new(""));
        assert!(AssetId::new("a".repeat(MAX_ID_BYTES)).is_ok());
        assert_eq!(
            Err(AssetIdError::TooLong {
                bytes: MAX_ID_BYTES + 1
            }),
            AssetId::new("a".repeat(MAX_ID_BYTES + 1))
        );
    }

    #[test]
    fn ordering_matches_unsigned_utf8_bytes() {
        // U+FFFF -> EF BF BF, emoji -> F0 9F 98 80. UTF-16 would order the
        // emoji first because of the high surrogate.
        let high = AssetId::new("\u{FFFF}").unwrap();
        let emoji = AssetId::new("\u{1F600}").unwrap();
        assert!(high < emoji);
    }

    #[test]
    fn handles_compare_by_id_and_generation() {
        let id = AssetId::new("textures/checker").unwrap();
        let first = AssetHandle::new(id.clone(), 1);
        let second = AssetHandle::new(id, 2);
        assert_ne!(first, second);
        assert_eq!(first.id().as_str(), "textures/checker");
        assert_eq!(second.generation(), 2);
    }
}
