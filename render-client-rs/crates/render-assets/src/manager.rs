//! Детерминированный residency-слой GPU: leases, бюджет и retirement.
//!
//! Менеджер стоит между [`oncraft_asset::AssetStore`](https://docs.rs/oncraft-asset)
//! и конкретным GPU-ресурсом. Он не знает, текстура это или буфер: вызывающий
//! код передаёт [`ResidencyKind`] и уже созданный ресурс, а менеджер ведёт
//! учёт владений и байтов.
//!
//! # Модель
//!
//! - Ключ ресурса — пара `(AssetId, Generation)`, поэтому handle старой эпохи
//!   не может случайно получить GPU-ресурс новой.
//! - Первый `insert` создаёт ресурс с одним lease; повторный `try_acquire`
//!   того же ключа делит [`Arc`] и увеличивает счётчик lease.
//! - `release` уменьшает lease; на нуле ресурс становится idle-кандидатом на
//!   вытеснение. Занятые (`leases > 0`) ресурсы не вытесняются никогда.
//! - Бюджет ограничивает `resident_bytes`. При превышении вытесняются только
//!   idle-ресурсы, самый старый по `last_used`; при равенстве — меньший ключ.
//!   Порядок обхода — `BTreeMap`, поэтому решение не зависит от hash-порядка.
//! - `retire(&SwapReport)` удаляет из residency только `added`/`changed`/
//!   `removed` id, оставляя `unchanged` записи и их байты нетронутыми.
//!
//! Счётчики (`stats`) детерминированы и накапливаются за время жизни
//! менеджера. Все арифметические операции над байтами проверяются; переполнение
//! возвращается как [`ResidencyError::ByteOverflow`].

use std::collections::{BTreeMap, BTreeSet};
use std::fmt;
use std::sync::Arc;

use oncraft_asset::{AssetHandle, AssetId, Generation, SwapReport};

/// Бюджет GPU-residency по умолчанию: 256 MiB.
pub const DEFAULT_RESIDENCY_BUDGET: u64 = 256 * 1024 * 1024;

/// Тип GPU-ресурса, которым владеет residency-слой.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ResidencyKind {
    /// Текстура (`wgpu::Texture` + view).
    Texture,
    /// Вершинный или storage-буфер.
    Buffer,
}

/// Ошибка residency-слоя.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ResidencyError {
    /// Handle из эпохи, которая уже была вытеснена или заменена более новой.
    StaleGeneration {
        id: AssetId,
        generation: Generation,
        current: Generation,
    },
    /// Ресурса с таким ключом нет в residency.
    NotResident { id: AssetId, generation: Generation },
    /// Для этого ключа ресурс уже загружен; повторный upload не нужен.
    AlreadyResident { id: AssetId, generation: Generation },
    /// Сумма resident-байтов не помещается в `u64`.
    ByteOverflow,
    /// Счётчик lease'ов не помещается в `u32`.
    LeaseOverflow,
}

impl fmt::Display for ResidencyError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::StaleGeneration {
                id,
                generation,
                current,
            } => write!(
                formatter,
                "stale GPU residency for {id}#{generation}, current generation is {current}"
            ),
            Self::NotResident { id, generation } => {
                write!(formatter, "GPU resource {id}#{generation} is not resident")
            }
            Self::AlreadyResident { id, generation } => {
                write!(
                    formatter,
                    "GPU resource {id}#{generation} is already resident"
                )
            }
            Self::ByteOverflow => write!(formatter, "GPU residency byte accounting overflowed"),
            Self::LeaseOverflow => write!(formatter, "GPU residency lease counter overflowed"),
        }
    }
}

impl std::error::Error for ResidencyError {}

/// Один lease на GPU-ресурс.
///
/// Держит `Arc` на ресурс, поэтому вызывающий код может читать/использовать
/// `resource()` пока lease жив. Второй `acquire` того же поколения возвращает
/// новый lease, но не создаёт второй GPU-ресурс.
pub struct Resident<R> {
    handle: AssetHandle,
    kind: ResidencyKind,
    bytes: u64,
    resource: Arc<R>,
}

impl<R> Resident<R> {
    /// Handle, с которым был получен ресурс; поколение входит в идентичность.
    pub fn handle(&self) -> &AssetHandle {
        &self.handle
    }

    /// Стабильный id ассета.
    pub fn id(&self) -> &AssetId {
        self.handle.id()
    }

    /// Поколение, к которому относится ресурс.
    pub fn generation(&self) -> Generation {
        self.handle.generation()
    }

    /// Тип GPU-ресурса.
    pub fn kind(&self) -> ResidencyKind {
        self.kind
    }

    /// Сколько байтов GPU-памяти учитывает этот ресурс.
    pub fn bytes(&self) -> u64 {
        self.bytes
    }

    /// Сам GPU-ресурс.
    pub fn resource(&self) -> &R {
        &self.resource
    }
}

impl<R> fmt::Debug for Resident<R> {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter
            .debug_struct("Resident")
            .field("handle", &self.handle)
            .field("kind", &self.kind)
            .field("bytes", &self.bytes)
            .finish_non_exhaustive()
    }
}

/// Детерминированный снимок residency-слоя.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct ResidencyStats {
    /// Число GPU-ресурсов, лежащих в residency (включая idle).
    pub entries: usize,
    /// Учитываемые байты GPU-памяти.
    pub resident_bytes: u64,
    /// Текущий бюджет в байтах.
    pub budget: u64,
    /// Сколько раз был создан новый GPU-ресурс.
    pub uploads: u64,
    /// Сколько acquire'ов переиспользовали уже загруженный ресурс.
    pub cache_hits: u64,
    /// Сколько idle-ресурсов вытеснил бюджет.
    pub evictions: u64,
    /// Сколько ресурсов удалил `retire(&SwapReport)` (накопительно).
    pub retirements: u64,
    /// Сумма живых lease'ов по всем ресурсам.
    pub leases: u64,
}

/// Что удалил `retire(&SwapReport)`.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Retirement {
    /// id, чьи GPU-ресурсы действительно были удалены (отсортированы и
    /// дедуплицированы).
    pub retired: Vec<AssetId>,
    /// Число удалённых GPU-ресурсов (поколений).
    pub dropped_resources: usize,
    /// Освобождённые байты.
    pub dropped_bytes: u64,
    /// Сколько живых lease'ов было отозвано.
    pub dropped_leases: u64,
    /// Значение из [`SwapReport::invalidated_handles`] без изменений.
    pub invalidated_handles: u64,
}

impl Retirement {
    /// Ничего не удалено.
    pub fn is_empty(&self) -> bool {
        self.retired.is_empty()
    }
}

struct Entry<R> {
    kind: ResidencyKind,
    bytes: u64,
    leases: u32,
    last_used: u64,
    resource: Arc<R>,
}

#[derive(Debug, Clone, Copy, Default)]
struct Counters {
    uploads: u64,
    cache_hits: u64,
    evictions: u64,
    retirements: u64,
}

type ResidentKey = (AssetId, Generation);

/// Детерминированный менеджер GPU-residency.
///
/// Один поток владеет `&mut ResidencyManager`; синхронизация — забота
/// вызывающего кода, как и у [`oncraft_asset::AssetStore`].
pub struct ResidencyManager<R> {
    budget: u64,
    resident_bytes: u64,
    entries: BTreeMap<ResidentKey, Entry<R>>,
    /// Наибольшее поколение, для которого когда-либо создавался ресурс.
    seen: BTreeMap<AssetId, Generation>,
    /// Наибольшее поколение, явно удалённое через `retire`.
    retired: BTreeMap<AssetId, Generation>,
    clock: u64,
    counters: Counters,
}

impl<R> ResidencyManager<R> {
    /// Менеджер с заданным бюджетом.
    pub fn new(budget: u64) -> Self {
        Self {
            budget,
            resident_bytes: 0,
            entries: BTreeMap::new(),
            seen: BTreeMap::new(),
            retired: BTreeMap::new(),
            clock: 0,
            counters: Counters::default(),
        }
    }

    /// Текущий бюджет в байтах.
    pub fn budget(&self) -> u64 {
        self.budget
    }

    /// Сумма учитываемых байтов.
    pub fn resident_bytes(&self) -> u64 {
        self.resident_bytes
    }

    /// Число resident-ресурсов.
    pub fn entries(&self) -> usize {
        self.entries.len()
    }

    /// Есть ли ресурс ровно этого поколения.
    pub fn is_resident(&self, handle: &AssetHandle) -> bool {
        self.entries
            .contains_key(&(handle.id().clone(), handle.generation()))
    }

    /// Детерминированная статистика.
    pub fn stats(&self) -> ResidencyStats {
        ResidencyStats {
            entries: self.entries.len(),
            resident_bytes: self.resident_bytes,
            budget: self.budget,
            uploads: self.counters.uploads,
            cache_hits: self.counters.cache_hits,
            evictions: self.counters.evictions,
            retirements: self.counters.retirements,
            leases: self
                .entries
                .values()
                .map(|entry| u64::from(entry.leases))
                .sum(),
        }
    }

    /// Попробовать разделить уже загруженный ресурс.
    ///
    /// `Ok(Some(resident))` — cache hit, lease увеличен. `Ok(None)` — ресурса
    /// этого поколения нет, вызывающий код должен загрузить его и вызвать
    /// [`Self::insert`]. `Err(StaleGeneration)` — handle относится к уже
    /// заменённой или удалённой эпохе, загружать его нельзя.
    pub fn try_acquire(
        &mut self,
        handle: &AssetHandle,
    ) -> Result<Option<Resident<R>>, ResidencyError> {
        if let Some(current) = self.stale_generation(handle) {
            return Err(ResidencyError::StaleGeneration {
                id: handle.id().clone(),
                generation: handle.generation(),
                current,
            });
        }
        let key = (handle.id().clone(), handle.generation());
        let tick = self.next_tick();
        let Some(entry) = self.entries.get_mut(&key) else {
            return Ok(None);
        };
        entry.leases = entry
            .leases
            .checked_add(1)
            .ok_or(ResidencyError::LeaseOverflow)?;
        entry.last_used = tick;
        self.counters.cache_hits += 1;
        Ok(Some(Resident {
            handle: handle.clone(),
            kind: entry.kind,
            bytes: entry.bytes,
            resource: Arc::clone(&entry.resource),
        }))
    }

    /// Зарегистрировать новый GPU-ресурс с одним lease.
    ///
    /// Байты добавляются к `resident_bytes` с проверкой переполнения. После
    /// вставки бюджет применяется сразу; новый ресурс занят, поэтому он сам не
    /// вытесняется, но может вытеснить более старые idle-ресурсы.
    pub fn insert(
        &mut self,
        handle: AssetHandle,
        kind: ResidencyKind,
        bytes: u64,
        resource: R,
    ) -> Result<Resident<R>, ResidencyError> {
        if let Some(current) = self.stale_generation(&handle) {
            return Err(ResidencyError::StaleGeneration {
                id: handle.id().clone(),
                generation: handle.generation(),
                current,
            });
        }
        let key = (handle.id().clone(), handle.generation());
        if self.entries.contains_key(&key) {
            return Err(ResidencyError::AlreadyResident {
                id: handle.id().clone(),
                generation: handle.generation(),
            });
        }
        let resident_bytes = self
            .resident_bytes
            .checked_add(bytes)
            .ok_or(ResidencyError::ByteOverflow)?;
        let tick = self.next_tick();
        let resource = Arc::new(resource);
        self.entries.insert(
            key,
            Entry {
                kind,
                bytes,
                leases: 1,
                last_used: tick,
                resource: Arc::clone(&resource),
            },
        );
        self.resident_bytes = resident_bytes;
        self.seen
            .entry(handle.id().clone())
            .and_modify(|generation| {
                if handle.generation() > *generation {
                    *generation = handle.generation();
                }
            })
            .or_insert(handle.generation());
        self.counters.uploads += 1;
        self.enforce_budget();
        Ok(Resident {
            handle,
            kind,
            bytes,
            resource,
        })
    }

    /// Освободить один lease. Последний release делает ресурс idle и сразу
    /// применяет бюджет.
    pub fn release(&mut self, resident: Resident<R>) -> Result<(), ResidencyError> {
        let key = (resident.handle.id().clone(), resident.handle.generation());
        let tick = self.next_tick();
        let Some(entry) = self.entries.get_mut(&key) else {
            return Err(ResidencyError::NotResident {
                id: resident.handle.id().clone(),
                generation: resident.handle.generation(),
            });
        };
        if entry.leases == 0 {
            return Err(ResidencyError::NotResident {
                id: resident.handle.id().clone(),
                generation: resident.handle.generation(),
            });
        }
        entry.leases -= 1;
        entry.last_used = tick;
        let idle = entry.leases == 0;
        if idle {
            self.enforce_budget();
        }
        // `resident` (и его `Arc`) дропается здесь; запись менеджера
        // продолжает владеть ресурсом, пока тот не вытеснен или не retired.
        drop(resident);
        Ok(())
    }

    /// Изменить бюджет и сразу вытеснить лишние idle-ресурсы.
    pub fn set_budget(&mut self, budget: u64) {
        self.budget = budget;
        self.enforce_budget();
    }

    /// Применить бюджет. Возвращает число вытесненных ресурсов.
    pub fn sweep(&mut self) -> usize {
        let mut evicted = 0usize;
        while self.resident_bytes > self.budget {
            if !self.evict_oldest_idle() {
                break;
            }
            evicted += 1;
        }
        evicted
    }

    /// Удалить GPU-ресурсы, которых коснулся swap пака.
    ///
    /// Удаляются все resident-поколения для `report.added`, `report.changed` и
    /// `report.removed`; `unchanged` записи не трогаются. Удалённые поколения
    /// запоминаются, поэтому повторный acquire старого handle отклоняется как
    /// [`ResidencyError::StaleGeneration`]. Если ресурс был занят, его lease
    /// отзывается, но физический drop `Arc` произойдёт только после того, как
    /// вызывающий код отпустит свой [`Resident`]: менеджер не уничтожает
    /// GPU-объект, пока на него может ссылаться кадр.
    pub fn retire(&mut self, report: &SwapReport) -> Retirement {
        let mut affected: BTreeSet<AssetId> = BTreeSet::new();
        affected.extend(report.added.iter().cloned());
        affected.extend(report.changed.iter().cloned());
        affected.extend(report.removed.iter().cloned());

        let keys: Vec<ResidentKey> = self
            .entries
            .keys()
            .filter(|(id, _)| affected.contains(id))
            .cloned()
            .collect();

        let mut retirement = Retirement {
            invalidated_handles: report.invalidated_handles,
            ..Retirement::default()
        };
        for key in keys {
            let Some(removed) = self.entries.remove(&key) else {
                continue;
            };
            retirement.dropped_resources += 1;
            retirement.dropped_bytes = retirement.dropped_bytes.saturating_add(removed.bytes);
            retirement.dropped_leases = retirement
                .dropped_leases
                .saturating_add(u64::from(removed.leases));
            self.resident_bytes = self.resident_bytes.saturating_sub(removed.bytes);
            self.counters.retirements += 1;
            retirement.retired.push(key.0.clone());
            self.retired
                .entry(key.0)
                .and_modify(|generation| {
                    if key.1 > *generation {
                        *generation = key.1;
                    }
                })
                .or_insert(key.1);
        }
        retirement.retired.sort();
        retirement.retired.dedup();
        retirement
    }

    fn stale_generation(&self, handle: &AssetHandle) -> Option<Generation> {
        let id = handle.id();
        let generation = handle.generation();
        if let Some(retired) = self.retired.get(id) {
            if *retired >= generation {
                return Some(*retired);
            }
        }
        if let Some(seen) = self.seen.get(id) {
            if *seen > generation {
                return Some(*seen);
            }
        }
        None
    }

    fn next_tick(&mut self) -> u64 {
        self.clock = self.clock.wrapping_add(1);
        self.clock
    }

    fn enforce_budget(&mut self) {
        let _ = self.sweep();
    }

    /// Вытеснить самый старый idle-ресурс. При равном `last_used` побеждает
    /// меньший `(AssetId, Generation)`. Возвращает `false`, если idle-ресурсов
    /// нет.
    fn evict_oldest_idle(&mut self) -> bool {
        let mut victim: Option<(u64, ResidentKey)> = None;
        for (key, entry) in &self.entries {
            if entry.leases != 0 {
                continue;
            }
            let better = match &victim {
                None => true,
                Some((last_used, victim_key)) => {
                    entry.last_used < *last_used
                        || (entry.last_used == *last_used && key < victim_key)
                }
            };
            if better {
                victim = Some((entry.last_used, key.clone()));
            }
        }
        let Some((_, key)) = victim else {
            return false;
        };
        let Some(removed) = self.entries.remove(&key) else {
            return false;
        };
        self.resident_bytes = self.resident_bytes.saturating_sub(removed.bytes);
        self.counters.evictions += 1;
        true
    }
}

#[cfg(test)]
mod tests {
    use std::cell::Cell;
    use std::path::PathBuf;
    use std::rc::Rc;

    use oncraft_asset::{AssetId, AssetStore};

    use super::*;

    struct DropProbe {
        drops: Rc<Cell<u32>>,
    }

    impl Drop for DropProbe {
        fn drop(&mut self) {
            self.drops.set(self.drops.get() + 1);
        }
    }

    fn fixture_path() -> PathBuf {
        PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../oncraft-asset/tests/fixtures/asset-pack-v1.ocpk")
    }

    fn fixture_store() -> AssetStore {
        let bytes = std::fs::read(fixture_path()).expect("read OCPK fixture");
        AssetStore::from_bytes(bytes).expect("parse OCPK fixture")
    }

    fn id(text: &str) -> AssetId {
        AssetId::new(text).expect("valid asset id")
    }

    fn load(store: &mut AssetStore, text: &str) -> AssetHandle {
        store.load(&id(text)).expect("load fixture asset")
    }

    fn probe(drops: &Rc<Cell<u32>>) -> DropProbe {
        DropProbe {
            drops: Rc::clone(drops),
        }
    }

    fn retire_report(changed: &[&str], removed: &[&str], added: &[&str]) -> SwapReport {
        SwapReport {
            added: added.iter().map(|text| id(text)).collect(),
            changed: changed.iter().map(|text| id(text)).collect(),
            removed: removed.iter().map(|text| id(text)).collect(),
            invalidated_handles: changed.len() as u64 + removed.len() as u64,
            ..SwapReport::default()
        }
    }

    #[test]
    fn repeated_acquire_shares_one_resource_and_counts_leases() {
        let mut store = fixture_store();
        let handle = load(&mut store, "textures/checker");
        let drops = Rc::new(Cell::new(0));
        let mut manager = ResidencyManager::new(DEFAULT_RESIDENCY_BUDGET);

        let first = manager
            .insert(handle.clone(), ResidencyKind::Texture, 64, probe(&drops))
            .expect("insert");
        let second = manager
            .try_acquire(&handle)
            .expect("live generation")
            .expect("cache hit");
        assert_eq!(handle, second.handle().clone());
        assert_eq!(ResidencyKind::Texture, second.kind());
        assert_eq!(64, second.bytes());
        assert_eq!(1, manager.entries());
        assert_eq!(2, manager.stats().leases);
        assert_eq!(1, manager.stats().uploads);
        assert_eq!(1, manager.stats().cache_hits);

        manager.release(first).expect("release first");
        assert!(manager.is_resident(&handle));
        assert_eq!(1, manager.stats().leases);
        manager.release(second).expect("release second");
        assert_eq!(0, manager.stats().leases);
        assert!(manager.is_resident(&handle));
        assert_eq!(0, drops.get(), "idle resource is kept until eviction");
    }

    #[test]
    fn budget_evicts_only_idle_oldest_and_never_in_use() {
        let mut store = fixture_store();
        let audio = load(&mut store, "audio/tone");
        let notes = load(&mut store, "data/notes");
        let drops = Rc::new(Cell::new(0));
        let mut manager = ResidencyManager::new(200);

        let audio_resident = manager
            .insert(audio.clone(), ResidencyKind::Buffer, 60, probe(&drops))
            .expect("insert audio");
        manager.release(audio_resident).expect("release audio");
        let notes_resident = manager
            .insert(notes.clone(), ResidencyKind::Buffer, 80, probe(&drops))
            .expect("insert notes");
        manager.release(notes_resident).expect("release notes");
        let pinned = manager
            .insert(
                load(&mut store, "models/probe"),
                ResidencyKind::Buffer,
                80,
                probe(&drops),
            )
            .expect("insert pinned");
        assert_eq!(2, manager.entries());
        assert!(!manager.is_resident(&audio));
        assert!(manager.is_resident(&notes));
        assert_eq!(1, manager.stats().evictions);

        // The pinned resource remains even though the budget cannot cover it.
        manager.set_budget(1);
        assert!(manager.is_resident(pinned.handle()));
        assert_eq!(1, manager.entries());
        assert_eq!(80, manager.resident_bytes());
        assert!(manager.stats().evictions >= 2);
    }

    #[test]
    fn lru_uses_last_access_and_ties_break_by_asset_id() {
        let mut store = fixture_store();
        let audio = load(&mut store, "audio/tone");
        let notes = load(&mut store, "data/notes");
        let drops = Rc::new(Cell::new(0));
        let mut manager = ResidencyManager::new(100);

        let audio_resident = manager
            .insert(audio.clone(), ResidencyKind::Buffer, 50, probe(&drops))
            .expect("insert audio");
        manager.release(audio_resident).expect("release audio");
        let notes_resident = manager
            .insert(notes.clone(), ResidencyKind::Buffer, 50, probe(&drops))
            .expect("insert notes");
        manager.release(notes_resident).expect("release notes");

        // Touch audio so notes becomes the least recently used entry.
        manager
            .try_acquire(&audio)
            .expect("live")
            .expect("resident");
        manager.set_budget(99);
        assert!(manager.is_resident(&audio));
        assert!(!manager.is_resident(&notes));

        // Recreate both entries and force a last_used tie. The lexicographically
        // smaller id (audio/tone) must be evicted deterministically.
        let mut manager = ResidencyManager::new(100);
        let audio_resident = manager
            .insert(audio.clone(), ResidencyKind::Buffer, 50, probe(&drops))
            .expect("insert audio");
        manager.release(audio_resident).expect("release audio");
        let notes_resident = manager
            .insert(notes.clone(), ResidencyKind::Buffer, 50, probe(&drops))
            .expect("insert notes");
        manager.release(notes_resident).expect("release notes");
        for handle in [&audio, &notes] {
            let key = (handle.id().clone(), handle.generation());
            if let Some(entry) = manager.entries.get_mut(&key) {
                entry.last_used = 0;
            }
        }
        manager.set_budget(99);
        assert!(!manager.is_resident(&audio));
        assert!(manager.is_resident(&notes));
    }

    #[test]
    fn retire_drops_only_affected_entries_and_keeps_unchanged() {
        let mut store = fixture_store();
        let checker = load(&mut store, "textures/checker");
        let probe_handle = load(&mut store, "models/probe");
        let notes = load(&mut store, "data/notes");
        let drops = Rc::new(Cell::new(0));
        let mut manager = ResidencyManager::new(DEFAULT_RESIDENCY_BUDGET);

        let checker_resident = manager
            .insert(checker.clone(), ResidencyKind::Texture, 64, probe(&drops))
            .expect("insert checker");
        manager.release(checker_resident).expect("release checker");
        let probe_resident = manager
            .insert(
                probe_handle.clone(),
                ResidencyKind::Buffer,
                128,
                probe(&drops),
            )
            .expect("insert probe");
        manager.release(probe_resident).expect("release probe");
        let notes_resident = manager
            .insert(notes.clone(), ResidencyKind::Buffer, 32, probe(&drops))
            .expect("insert notes");
        manager.release(notes_resident).expect("release notes");

        let report = retire_report(&["textures/checker"], &["models/probe"], &[]);
        let retirement = manager.retire(&report);
        assert_eq!(
            vec![id("models/probe"), id("textures/checker")],
            retirement.retired
        );
        assert_eq!(2, retirement.dropped_resources);
        assert_eq!(192, retirement.dropped_bytes);
        assert_eq!(2, retirement.invalidated_handles);
        assert!(!manager.is_resident(&checker));
        assert!(!manager.is_resident(&probe_handle));
        assert!(manager.is_resident(&notes));
        assert_eq!(1, manager.entries());
        assert_eq!(32, manager.resident_bytes());
        assert_eq!(2, manager.stats().retirements);
        assert_eq!(2, drops.get());
    }

    #[test]
    fn retired_generation_is_rejected_as_stale() {
        let mut store = fixture_store();
        let first = load(&mut store, "textures/checker");
        let drops = Rc::new(Cell::new(0));
        let mut manager = ResidencyManager::new(DEFAULT_RESIDENCY_BUDGET);

        let resident = manager
            .insert(first.clone(), ResidencyKind::Texture, 64, probe(&drops))
            .expect("insert");
        manager.release(resident).expect("release");
        let retirement = manager.retire(&retire_report(&["textures/checker"], &[], &[]));
        assert_eq!(1, retirement.dropped_resources);

        assert!(matches!(
            manager.try_acquire(&first),
            Err(ResidencyError::StaleGeneration { .. })
        ));
        assert!(matches!(
            manager.insert(first.clone(), ResidencyKind::Texture, 64, probe(&drops)),
            Err(ResidencyError::StaleGeneration { .. })
        ));

        // The store moves to the next epoch; the new handle is accepted.
        store.reload(&id("textures/checker")).expect("reload");
        let fresh = load(&mut store, "textures/checker");
        assert!(fresh.generation() > first.generation());
        let resident = manager
            .insert(fresh.clone(), ResidencyKind::Texture, 64, probe(&drops))
            .expect("insert fresh generation");
        let cached = manager
            .try_acquire(&fresh)
            .expect("live")
            .expect("cache hit");
        assert_eq!(fresh, cached.handle().clone());
        manager.release(cached).expect("release cached");
        manager.release(resident).expect("release fresh");
    }

    #[test]
    fn byte_accounting_overflow_is_an_error() {
        let mut store = fixture_store();
        let first = load(&mut store, "textures/checker");
        let second = load(&mut store, "data/notes");
        let drops = Rc::new(Cell::new(0));
        let mut manager = ResidencyManager::new(u64::MAX);

        manager
            .insert(first, ResidencyKind::Texture, u64::MAX, probe(&drops))
            .expect("insert max bytes");
        assert!(matches!(
            manager.insert(second, ResidencyKind::Buffer, 1, probe(&drops)),
            Err(ResidencyError::ByteOverflow)
        ));
        assert_eq!(1, manager.entries());
        assert_eq!(u64::MAX, manager.resident_bytes());
    }

    #[test]
    fn releasing_a_retired_entry_is_reported() {
        let mut store = fixture_store();
        let handle = load(&mut store, "textures/checker");
        let drops = Rc::new(Cell::new(0));
        let mut manager = ResidencyManager::new(DEFAULT_RESIDENCY_BUDGET);

        let resident = manager
            .insert(handle.clone(), ResidencyKind::Texture, 64, probe(&drops))
            .expect("insert");
        // Retire while the resource is still leased: the lease is dropped and a
        // later release reports that the entry is gone.
        manager.retire(&retire_report(&["textures/checker"], &[], &[]));
        assert!(matches!(
            manager.release(resident),
            Err(ResidencyError::NotResident { .. })
        ));
        assert_eq!(0, manager.entries());
    }
}
