//! Runtime-слой поверх OCPK: handles, refcount'ы, LRU-кэш и статистика.
//!
//! `AssetStore` не является renderer'ом и не знает про GPU: он отдаёт
//! байтовое/типизированное представление payload'а и следит за временем жизни.
//! Один и тот же store работает с memory-паком и с файлом; в файловом режиме
//! `load` читает только запрошенную запись.
//!
//! # Модель поколений
//!
//! - `load` из состояния «refcount = 0» начинает новую эпоху владения и
//!   увеличивает `generation`; handle'ы прошлой эпохи становятся stale.
//! - Пока refcount > 0, повторный `load` того же id делит текущее поколение и
//!   просто увеличивает refcount (cache hit).
//! - `release` уменьшает refcount; на нуле handle'ы этого поколения мертвы.
//!   Payload остаётся в LRU-кэше, пока не превышен бюджет.
//! - `unload` требует refcount = 0, выбрасывает байты и меняет поколение.
//! - `reload` перечитывает payload с проверкой SHA-256, меняет поколение и
//!   сбрасывает refcount; живые handle'ы прошлой эпохи после этого stale.
//! - `swap_file` атомарно подменяет файловый источник: новый пак сначала
//!   валидируется, а поколения меняются только у changed/removed записей.
//!   Неизменившиеся записи сохраняют handle'ы и закэшированные байты.

use std::cmp::Ordering;
use std::collections::HashMap;
use std::fmt;
use std::path::Path;
use std::sync::Arc;

use crate::file_pack::FileAssetPack;
use crate::id::{AssetHandle, AssetId, AssetIdError, Generation};
use crate::{checked_payload, parse_index, AssetKind, Entry, PackError};

/// Бюджет LRU-кэша payload-байтов по умолчанию: 64 MiB.
pub const DEFAULT_BYTE_BUDGET: u64 = 64 * 1024 * 1024;

/// Ошибка runtime-слоя.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum StoreError {
    /// id отсутствует в индексе пака.
    UnknownAsset(String),
    /// Строка не является валидным стабильным id.
    InvalidId(AssetIdError),
    /// Handle из прошлой эпохи или уже освобождённый.
    StaleHandle {
        id: String,
        generation: Generation,
        current: Option<Generation>,
    },
    /// `unload` вызван, пока у слота есть владельцы.
    InUse { id: String, refcount: u32 },
    /// Ошибка чтения/валидации пака.
    Pack(PackError),
}

impl fmt::Display for StoreError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::UnknownAsset(id) => write!(formatter, "asset '{id}' is not in the pack"),
            Self::InvalidId(error) => write!(formatter, "invalid asset id: {error}"),
            Self::StaleHandle {
                id,
                generation,
                current,
            } => match current {
                Some(current) => write!(
                    formatter,
                    "stale asset handle {id}#{generation}, current generation is {current}"
                ),
                None => write!(
                    formatter,
                    "stale asset handle {id}#{generation}, asset is not loaded"
                ),
            },
            Self::InUse { id, refcount } => write!(
                formatter,
                "asset '{id}' still has {refcount} active handle(s)"
            ),
            Self::Pack(error) => write!(formatter, "{error}"),
        }
    }
}

impl std::error::Error for StoreError {}

impl From<PackError> for StoreError {
    fn from(error: PackError) -> Self {
        Self::Pack(error)
    }
}

/// Насколько глубоко проверяется заменяющий пак до подмены источника.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum SwapValidation {
    /// Только заголовок и индекс; payload-хэши откладываются до `load`.
    Index,
    /// Заголовок, индекс и SHA-256 каждого payload'а. Режим по умолчанию.
    #[default]
    Hashes,
}

/// Ошибка атомарной замены пака.
///
/// Любая ошибка означает, что старый источник и все слоты остались нетронутыми.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SwapError {
    /// Новый пак не открылся, не прошёл валидацию или не читается.
    Pack(PackError),
}

impl fmt::Display for SwapError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Pack(error) => write!(formatter, "asset pack swap failed: {error}"),
        }
    }
}

impl std::error::Error for SwapError {}

impl From<PackError> for SwapError {
    fn from(error: PackError) -> Self {
        Self::Pack(error)
    }
}

/// Что изменилось при успешной замене пака.
///
/// `changed` включает записи, у которых изменились payload, kind, source path
/// или metadata. `removed` и `added` — разница множеств id. Все перечисленные
/// id получили новую эпоху; `unchanged` сохранили поколение, refcount и
/// resident-байты.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct SwapReport {
    /// id, которых не было в старом паке.
    pub added: Vec<AssetId>,
    /// id, чей descriptor или payload изменился.
    pub changed: Vec<AssetId>,
    /// id, удалённые из пака.
    pub removed: Vec<AssetId>,
    /// Число записей, оставшихся байт-в-байт и по descriptor'у прежними.
    pub unchanged: usize,
    /// Сколько живых handle'ов инвалидировано этим swap'ом.
    pub invalidated_handles: u64,
    /// Был ли включён режим [`SwapValidation::Hashes`] при проверке.
    pub hashes_verified: bool,
}

impl SwapReport {
    /// Ни одна запись не добавилась, не изменилась и не удалилась.
    pub fn is_unchanged(&self) -> bool {
        self.added.is_empty() && self.changed.is_empty() && self.removed.is_empty()
    }

    /// Суммарное число затронутых записей (added + changed + removed).
    pub fn affected_entries(&self) -> usize {
        self.added.len() + self.changed.len() + self.removed.len()
    }
}

/// Детерминированный снимок состояния store.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct AssetStoreStats {
    /// Число записей в индексе пака.
    pub entries: usize,
    /// Байты payload'ов, лежащие в кэше (включая idle-записи).
    pub resident_bytes: u64,
    /// Сумма refcount'ов по всем слотам.
    pub handles: u64,
    /// `load`/`reload`, которым хватило закэшированных байтов.
    pub hits: u64,
    /// `load`/`reload`, которым пришлось читать payload из пака.
    pub misses: u64,
    /// Сколько раз LRU выбросил idle-payload.
    pub evictions: u64,
    /// Сколько раз вызывался `reload`.
    pub reloads: u64,
    /// Сколько раз вызывался `unload`.
    pub unloads: u64,
    /// Успешные замены пака (`swap_file` / `reload_from_file`).
    pub swaps: u64,
    /// Неудачные замены пака; старый пак при этом остаётся активным.
    pub swap_failures: u64,
    /// Живые handle'ы, инвалидированные заменами пака (накопительно).
    pub invalidated_handles: u64,
}

/// Типизированное представление загруженного payload'а.
///
/// Время жизни связано с `AssetStore`; view не продлевает refcount. Держите
/// его только пока владеете handle'ом.
#[derive(Debug, Clone, Copy)]
pub struct AssetView<'a> {
    id: &'a AssetId,
    generation: Generation,
    kind: AssetKind,
    bytes: &'a [u8],
}

impl<'a> AssetView<'a> {
    pub fn id(&self) -> &'a AssetId {
        self.id
    }

    pub fn generation(&self) -> Generation {
        self.generation
    }

    pub fn kind(&self) -> AssetKind {
        self.kind
    }

    pub fn bytes(&self) -> &'a [u8] {
        self.bytes
    }

    pub fn len(&self) -> usize {
        self.bytes.len()
    }

    pub fn is_empty(&self) -> bool {
        self.bytes.is_empty()
    }
}

impl AsRef<[u8]> for AssetView<'_> {
    fn as_ref(&self) -> &[u8] {
        self.bytes
    }
}

/// Store ассетов: index + slots + LRU.
pub struct AssetStore {
    backing: Backing,
    slots: HashMap<AssetId, Slot>,
    byte_budget: u64,
    resident_clock: u64,
    swap_validation: SwapValidation,
    counters: Counters,
}

#[derive(Debug, Clone, Copy, Default)]
struct Counters {
    hits: u64,
    misses: u64,
    evictions: u64,
    reloads: u64,
    unloads: u64,
    swaps: u64,
    swap_failures: u64,
    invalidated_handles: u64,
}

struct Slot {
    generation: Generation,
    refcount: u32,
    resident: Option<Arc<[u8]>>,
    last_used: u64,
}

impl Slot {
    fn empty() -> Self {
        Self {
            generation: 0,
            refcount: 0,
            resident: None,
            last_used: 0,
        }
    }
}

enum Backing {
    Memory { bytes: Vec<u8>, entries: Vec<Entry> },
    File(FileAssetPack),
}

impl Backing {
    fn entries(&self) -> &[Entry] {
        match self {
            Self::Memory { entries, .. } => entries,
            Self::File(pack) => pack.entries(),
        }
    }

    fn entry(&self, id: &str) -> Option<&Entry> {
        self.entries()
            .binary_search_by(|entry| entry.id().as_bytes().cmp(id.as_bytes()))
            .ok()
            .map(|index| &self.entries()[index])
    }

    fn read_payload(&self, entry: &Entry) -> Result<Arc<[u8]>, PackError> {
        match self {
            Self::Memory { bytes, .. } => {
                let slice = checked_payload(bytes, entry, bytes.len() as u64)?;
                Ok(Arc::from(slice))
            }
            Self::File(pack) => Ok(Arc::from(pack.payload_of(entry)?)),
        }
    }
}

impl AssetStore {
    /// Store поверх уже прочитанного пака с бюджетом по умолчанию.
    pub fn from_bytes(bytes: Vec<u8>) -> Result<Self, PackError> {
        Self::from_bytes_with_budget(bytes, DEFAULT_BYTE_BUDGET)
    }

    /// Store поверх байтов пака. Бюджет ограничивает resident payload-байты.
    pub fn from_bytes_with_budget(bytes: Vec<u8>, byte_budget: u64) -> Result<Self, PackError> {
        let (_, entries) = parse_index(&bytes)?;
        Ok(Self::new(Backing::Memory { bytes, entries }, byte_budget))
    }

    /// Store поверх файла: заголовок/индекс читаются сразу, payload — по
    /// запросу через позиционные чтения.
    pub fn open_file(path: &Path) -> Result<Self, PackError> {
        Self::open_file_with_budget(path, DEFAULT_BYTE_BUDGET)
    }

    pub fn open_file_with_budget(path: &Path, byte_budget: u64) -> Result<Self, PackError> {
        let pack = FileAssetPack::open(path)?;
        Ok(Self::new(Backing::File(pack), byte_budget))
    }

    fn new(backing: Backing, byte_budget: u64) -> Self {
        Self {
            backing,
            slots: HashMap::new(),
            byte_budget,
            resident_clock: 0,
            swap_validation: SwapValidation::default(),
            counters: Counters::default(),
        }
    }

    pub fn entries(&self) -> &[Entry] {
        self.backing.entries()
    }

    /// Путь активного файлового источника; `None` для memory-store.
    pub fn source_path(&self) -> Option<&Path> {
        match &self.backing {
            Backing::Memory { .. } => None,
            Backing::File(pack) => Some(pack.path()),
        }
    }

    /// Режим проверки, применяемый следующими [`Self::swap_file`].
    pub fn swap_validation(&self) -> SwapValidation {
        self.swap_validation
    }

    /// Включить или отключить полную проверку хэшей при swap'е.
    pub fn set_swap_validation(&mut self, validation: SwapValidation) {
        self.swap_validation = validation;
    }

    /// Builder-вариант [`Self::set_swap_validation`].
    pub fn with_swap_validation(mut self, validation: SwapValidation) -> Self {
        self.swap_validation = validation;
        self
    }

    pub fn entry(&self, id: &str) -> Option<&Entry> {
        self.backing.entry(id)
    }

    pub fn byte_budget(&self) -> u64 {
        self.byte_budget
    }

    /// Изменить бюджет и сразу вытеснить лишние idle-payload'ы.
    pub fn set_byte_budget(&mut self, byte_budget: u64) {
        self.byte_budget = byte_budget;
        self.enforce_budget();
    }

    /// Сумма байтов payload'ов, лежащих в кэше.
    pub fn resident_bytes(&self) -> u64 {
        self.slots
            .values()
            .filter_map(|slot| slot.resident.as_ref())
            .map(|bytes| bytes.len() as u64)
            .sum()
    }

    pub fn stats(&self) -> AssetStoreStats {
        AssetStoreStats {
            entries: self.backing.entries().len(),
            resident_bytes: self.resident_bytes(),
            handles: self
                .slots
                .values()
                .map(|slot| u64::from(slot.refcount))
                .sum(),
            hits: self.counters.hits,
            misses: self.counters.misses,
            evictions: self.counters.evictions,
            reloads: self.counters.reloads,
            unloads: self.counters.unloads,
            swaps: self.counters.swaps,
            swap_failures: self.counters.swap_failures,
            invalidated_handles: self.counters.invalidated_handles,
        }
    }

    /// Удобная обёртка для id из строки.
    pub fn load_str(&mut self, id: &str) -> Result<AssetHandle, StoreError> {
        let id = AssetId::new(id).map_err(StoreError::InvalidId)?;
        self.load(&id)
    }

    /// Загрузить (или разделить уже загруженный) ассет и получить сильный
    /// handle. Первый `load` после нулевого refcount'а начинает новую
    /// generational-эпоху.
    pub fn load(&mut self, id: &AssetId) -> Result<AssetHandle, StoreError> {
        let entry = self
            .entry(id.as_str())
            .cloned()
            .ok_or_else(|| StoreError::UnknownAsset(id.to_string()))?;

        let cached = self.slots.get(id).and_then(|slot| slot.resident.clone());
        let bytes = match cached {
            Some(bytes) => {
                self.counters.hits += 1;
                bytes
            }
            None => {
                self.counters.misses += 1;
                self.backing.read_payload(&entry)?
            }
        };

        let now = self.next_tick();
        let generation = {
            let slot = self.slots.entry(id.clone()).or_insert_with(Slot::empty);
            if slot.refcount == 0 {
                slot.generation = next_generation(slot.generation);
            }
            slot.refcount = slot.refcount.saturating_add(1);
            slot.resident = Some(bytes);
            slot.last_used = now;
            slot.generation
        };
        self.enforce_budget();
        Ok(AssetHandle::new(id.clone(), generation))
    }

    /// Добавить ещё одного владельца к живому handle.
    pub fn acquire(&mut self, handle: AssetHandle) -> Result<AssetHandle, StoreError> {
        let now = self.next_tick();
        let slot = self
            .slots
            .get_mut(handle.id())
            .ok_or_else(|| stale_error(&handle, None))?;
        if slot.generation != handle.generation() || slot.refcount == 0 || slot.resident.is_none() {
            return Err(stale_error(&handle, Some(slot.generation)));
        }
        slot.refcount = slot.refcount.saturating_add(1);
        slot.last_used = now;
        Ok(handle)
    }

    /// Освободить одного владельца. На нуле handle'ы этой эпохи мертвы, а
    /// payload становится кандидатом на LRU-вытеснение.
    pub fn release(&mut self, handle: AssetHandle) -> Result<(), StoreError> {
        let slot = self
            .slots
            .get_mut(handle.id())
            .ok_or_else(|| stale_error(&handle, None))?;
        if slot.generation != handle.generation() || slot.refcount == 0 {
            return Err(stale_error(&handle, Some(slot.generation)));
        }
        slot.refcount -= 1;
        if slot.refcount == 0 {
            self.enforce_budget();
        }
        Ok(())
    }

    /// Проверить, что handle принадлежит текущей эпохе и удерживает refcount.
    pub fn is_alive(&self, handle: &AssetHandle) -> bool {
        self.slots.get(handle.id()).is_some_and(|slot| {
            slot.generation == handle.generation() && slot.refcount > 0 && slot.resident.is_some()
        })
    }

    /// Типизированное представление payload'а; handle должен быть живым.
    pub fn get(&self, handle: AssetHandle) -> Result<AssetView<'_>, StoreError> {
        let (id, slot) = self
            .slots
            .get_key_value(handle.id())
            .ok_or_else(|| stale_error(&handle, None))?;
        if slot.generation != handle.generation() || slot.refcount == 0 {
            return Err(stale_error(&handle, Some(slot.generation)));
        }
        let bytes = slot
            .resident
            .as_deref()
            .ok_or_else(|| stale_error(&handle, Some(slot.generation)))?;
        let kind = self
            .entry(id.as_str())
            .map(Entry::kind)
            .ok_or_else(|| StoreError::UnknownAsset(id.to_string()))?;
        Ok(AssetView {
            id,
            generation: slot.generation,
            kind,
            bytes,
        })
    }

    /// Только байты payload'а; удобно для upload-путей.
    pub fn get_bytes(&self, handle: AssetHandle) -> Result<&[u8], StoreError> {
        Ok(self.get(handle)?.bytes())
    }

    /// Есть ли у id закэшированный payload.
    pub fn is_resident(&self, id: &AssetId) -> bool {
        self.slots
            .get(id)
            .is_some_and(|slot| slot.resident.is_some())
    }

    /// Текущее поколение слота, если он существовал.
    pub fn generation(&self, id: &AssetId) -> Option<Generation> {
        self.slots.get(id).map(|slot| slot.generation)
    }

    /// Выгрузить idle-ассет. Пока refcount > 0, возвращается [`StoreError::InUse`].
    pub fn unload(&mut self, id: &AssetId) -> Result<(), StoreError> {
        if self.entry(id.as_str()).is_none() {
            return Err(StoreError::UnknownAsset(id.to_string()));
        }
        let Some(slot) = self.slots.get(id) else {
            return Ok(());
        };
        if slot.refcount != 0 {
            return Err(StoreError::InUse {
                id: id.to_string(),
                refcount: slot.refcount,
            });
        }
        let now = self.next_tick();
        let slot = self
            .slots
            .get_mut(id)
            .expect("slot existence checked above");
        let was_resident = slot.resident.take().is_some();
        slot.generation = next_generation(slot.generation);
        slot.last_used = now;
        if was_resident {
            self.counters.unloads += 1;
        }
        Ok(())
    }

    /// Перечитать payload, проверить SHA-256, увеличить поколение и
    /// инвалидировать все прежние handle'ы (refcount сбрасывается в 0).
    ///
    /// Если чтение или хэш не удались, состояние store не меняется.
    pub fn reload(&mut self, id: &AssetId) -> Result<Generation, StoreError> {
        let entry = self
            .entry(id.as_str())
            .cloned()
            .ok_or_else(|| StoreError::UnknownAsset(id.to_string()))?;
        let bytes = self.backing.read_payload(&entry)?;
        let now = self.next_tick();
        let generation = {
            let slot = self.slots.entry(id.clone()).or_insert_with(Slot::empty);
            slot.generation = next_generation(slot.generation);
            slot.refcount = 0;
            slot.resident = Some(bytes);
            slot.last_used = now;
            slot.generation
        };
        self.counters.reloads += 1;
        self.counters.misses += 1;
        self.enforce_budget();
        Ok(generation)
    }

    /// Атомарно заменить активный пак содержимым `path`.
    ///
    /// Новый файл сначала открывается отдельным handle'ом и полностью
    /// валидируется (см. [`SwapValidation`]); только после успеха источник
    /// подменяется. При ошибке старый пак, слоты и cached-байты остаются
    /// прежними, а счётчик `swap_failures` увеличивается.
    ///
    /// Записи с изменившимся descriptor'ом или payload'ом получают новое
    /// поколение и теряют resident-байты: все их прежние handle'ы становятся
    /// stale, а refcount сбрасывается. Неизменившиеся записи сохраняют
    /// поколение, refcount и LRU-запись. Добавленные id появляются в индексе,
    /// удалённые очищаются; их слот остаётся tombstone'ом с новым поколением,
    /// чтобы повторное добавление id не переиспользовало старую эпоху.
    pub fn swap_file(&mut self, path: &Path) -> Result<SwapReport, SwapError> {
        match self.try_swap_file(path) {
            Ok(report) => {
                self.counters.swaps += 1;
                Ok(report)
            }
            Err(error) => {
                self.counters.swap_failures += 1;
                Err(error)
            }
        }
    }

    /// То же, что [`Self::swap_file`]: явное имя для watcher'а.
    pub fn reload_from_file(&mut self, path: &Path) -> Result<SwapReport, SwapError> {
        self.swap_file(path)
    }

    /// Одноразовая замена с другим режимом валидации.
    pub fn swap_file_with_validation(
        &mut self,
        path: &Path,
        validation: SwapValidation,
    ) -> Result<SwapReport, SwapError> {
        let previous = self.swap_validation;
        self.swap_validation = validation;
        let result = self.swap_file(path);
        self.swap_validation = previous;
        result
    }

    fn try_swap_file(&mut self, path: &Path) -> Result<SwapReport, SwapError> {
        // Свежий handle: старый пак при этом не читается и не меняется.
        let pack = FileAssetPack::open(path)?;
        let hashes_verified = self.swap_validation == SwapValidation::Hashes;
        if hashes_verified {
            pack.verify_hashes()?;
        }

        let mut report = {
            let old = self.backing.entries();
            diff_entries(old, pack.entries())
        };
        report.hashes_verified = hashes_verified;

        self.invalidate_swapped(&mut report);
        self.backing = Backing::File(pack);
        self.enforce_budget();
        Ok(report)
    }

    /// Сбросить эпоху у затронутых записей, убрать их из LRU и посчитать
    /// инвалидированные handle'ы.
    fn invalidate_swapped(&mut self, report: &mut SwapReport) {
        let mut invalidated = 0u64;
        for id in &report.changed {
            if !self.slots.contains_key(id) {
                continue;
            }
            let now = self.next_tick();
            if let Some(slot) = self.slots.get_mut(id) {
                invalidated += u64::from(slot.refcount);
                slot.generation = next_generation(slot.generation);
                slot.refcount = 0;
                slot.resident = None;
                slot.last_used = now;
            }
        }
        for id in &report.removed {
            // Tombstone вместо удаления слота: поколение должно расти
            // монотонно, иначе повторно добавленный id мог бы совпасть с
            // древним handle'ом.
            if !self.slots.contains_key(id) {
                continue;
            }
            let now = self.next_tick();
            if let Some(slot) = self.slots.get_mut(id) {
                invalidated += u64::from(slot.refcount);
                slot.generation = next_generation(slot.generation);
                slot.refcount = 0;
                slot.resident = None;
                slot.last_used = now;
            }
        }
        for id in &report.added {
            // Обычно слота ещё нет. Если id уже был в более ранней эпохе,
            // tombstone двигает поколение дальше, как и для removed.
            if !self.slots.contains_key(id) {
                continue;
            }
            let now = self.next_tick();
            if let Some(slot) = self.slots.get_mut(id) {
                invalidated += u64::from(slot.refcount);
                slot.generation = next_generation(slot.generation);
                slot.refcount = 0;
                slot.resident = None;
                slot.last_used = now;
            }
        }
        report.invalidated_handles += invalidated;
        self.counters.invalidated_handles += invalidated;
    }

    fn next_tick(&mut self) -> u64 {
        self.resident_clock = self.resident_clock.wrapping_add(1);
        self.resident_clock
    }

    fn enforce_budget(&mut self) {
        while self.resident_bytes() > self.byte_budget {
            if !self.evict_oldest_idle() {
                break;
            }
        }
    }

    /// Вытеснить самый старый idle-payload. Возвращает `false`, если все
    /// resident-записи удерживаются handle'ами.
    fn evict_oldest_idle(&mut self) -> bool {
        let victim = {
            let mut best: Option<(&AssetId, u64)> = None;
            for (id, slot) in &self.slots {
                if slot.refcount != 0 || slot.resident.is_none() {
                    continue;
                }
                let better = match best {
                    None => true,
                    Some((best_id, best_used)) => {
                        slot.last_used < best_used || (slot.last_used == best_used && id < best_id)
                    }
                };
                if better {
                    best = Some((id, slot.last_used));
                }
            }
            best.map(|(id, _)| id.clone())
        };
        let Some(id) = victim else {
            return false;
        };
        let Some(slot) = self.slots.get_mut(&id) else {
            return false;
        };
        if slot.resident.take().is_none() {
            return false;
        }
        self.counters.evictions += 1;
        true
    }
}

fn diff_entries(old: &[Entry], new: &[Entry]) -> SwapReport {
    let mut report = SwapReport::default();
    let mut old_index = 0usize;
    let mut new_index = 0usize;

    while old_index < old.len() && new_index < new.len() {
        let old_entry = &old[old_index];
        let new_entry = &new[new_index];
        match old_entry.id().as_bytes().cmp(new_entry.id().as_bytes()) {
            Ordering::Less => {
                report.removed.push(old_entry.asset_id().clone());
                old_index += 1;
            }
            Ordering::Greater => {
                report.added.push(new_entry.asset_id().clone());
                new_index += 1;
            }
            Ordering::Equal => {
                if same_descriptor(old_entry, new_entry) {
                    report.unchanged += 1;
                } else {
                    report.changed.push(new_entry.asset_id().clone());
                }
                old_index += 1;
                new_index += 1;
            }
        }
    }

    report.removed.extend(
        old[old_index..]
            .iter()
            .map(|entry| entry.asset_id().clone()),
    );
    report.added.extend(
        new[new_index..]
            .iter()
            .map(|entry| entry.asset_id().clone()),
    );
    report
}

/// Одинаковы ли записи с точки зрения runtime-слоя: payload (хэш и длина),
/// kind, source path и metadata. `payload_offset` намеренно не сравнивается:
/// переупаковка могла сдвинуть блоб, не изменив байты.
fn same_descriptor(left: &Entry, right: &Entry) -> bool {
    left.kind() == right.kind()
        && left.byte_length() == right.byte_length()
        && left.sha256() == right.sha256()
        && left.source_path() == right.source_path()
        && left.metadata() == right.metadata()
}

fn next_generation(current: Generation) -> Generation {
    let next = current.wrapping_add(1);
    if next == 0 {
        1
    } else {
        next
    }
}

fn stale_error(handle: &AssetHandle, current: Option<Generation>) -> StoreError {
    StoreError::StaleHandle {
        id: handle.id().to_string(),
        generation: handle.generation(),
        current,
    }
}
