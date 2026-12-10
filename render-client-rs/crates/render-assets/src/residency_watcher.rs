//! Caller-driven связка [`PackWatcher`] и [`GpuAssetCache`].
//!
//! Слой не запускает поток и ничего не спит: `ResidencyWatcher::poll`
//! вызывается из игрового цикла или инструмента. Один poll делает не более
//! одной замены пака и сразу применяет её к GPU-residency:
//!
//! - [`WatchOutcome::Unchanged`] — ни upload'а, ни retirement'а, статистика
//!   residency не меняется;
//! - [`WatchOutcome::Swapped`] — [`GpuAssetCache::retire`] удаляет
//!   `added`/`changed`/`removed` ресурсы, `unchanged` остаются жить; результат
//!   содержит исходный [`SwapReport`] и [`Retirement`];
//! - [`WatchOutcome::Failed`] — активный пак и все GPU-ресурсы сохраняются,
//!   возвращается ошибка watcher'а;
//! - `Err(PackError)` — файл нельзя прочитать; это тоже считается неудачным
//!   poll'ом, residency не трогается.
//!
//! [`ResidencyWatchStats`] накапливает счётчики детерминированно: poll'ы,
//! swap'ы, неудачи, удалённые ресурсы/байты/lease'ы, инвалидированные handle'ы
//! и последний отчёт. Wall clock, RNG и фоновых потоков здесь нет.

use oncraft_asset::{
    AssetStore, PackError, PackFingerprint, PackWatcher, SwapError, SwapReport, WatchOutcome,
};

use crate::gpu::GpuAssetCache;
use crate::manager::{ResidencyStats, Retirement};

/// Успешная замена пака и удалённые ею GPU-ресурсы.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ResidencySwap {
    /// Diff, который вернул [`oncraft_asset::AssetStore::swap_file`].
    pub report: SwapReport,
    /// Что именно удалил [`GpuAssetCache::retire`].
    pub retirement: Retirement,
}

/// Итог одного caller-driven poll'а без снимка кэша.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ResidencyPollOutcome {
    /// Fingerprint не изменился; GPU-ресурсы не трогались.
    Unchanged,
    /// Пак заменён, затронутые ресурсы удалены.
    Swapped(ResidencySwap),
    /// Новый файл не прошёл валидацию; старые ресурсы сохранены.
    Failed(SwapError),
}

impl ResidencyPollOutcome {
    pub fn is_unchanged(&self) -> bool {
        matches!(self, Self::Unchanged)
    }

    pub fn swap(&self) -> Option<&ResidencySwap> {
        match self {
            Self::Swapped(swap) => Some(swap),
            Self::Unchanged | Self::Failed(_) => None,
        }
    }

    pub fn error(&self) -> Option<&SwapError> {
        match self {
            Self::Failed(error) => Some(error),
            Self::Unchanged | Self::Swapped(_) => None,
        }
    }
}

/// Результат одного poll'а: итог и снимок residency после его применения.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ResidencyPollResult {
    pub outcome: ResidencyPollOutcome,
    /// `GpuAssetCache::stats()` после обработки outcome.
    pub cache: ResidencyStats,
}

/// Минимальная операция, которую watcher-слой делает с residency.
///
/// Реализация по умолчанию — [`GpuAssetCache`]. Отдельный trait позволяет
/// тестировать интеграцию на синтетических [`SwapReport`] без wgpu-устройства.
pub trait RetirementSink {
    /// Удалить ресурсы, затронутые заменой пака.
    fn retire(&mut self, report: &SwapReport) -> Retirement;

    /// Текущая статистика residency.
    fn residency_stats(&self) -> ResidencyStats;
}

impl RetirementSink for GpuAssetCache {
    fn retire(&mut self, report: &SwapReport) -> Retirement {
        GpuAssetCache::retire(self, report)
    }

    fn residency_stats(&self) -> ResidencyStats {
        GpuAssetCache::stats(self)
    }
}

/// Детерминированная накопительная статистика watcher-интеграции.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct ResidencyWatchStats {
    /// Сколько раз вызывался poll (включая неудачные).
    pub polls: u64,
    /// Сколько poll'ов вернули успешный [`WatchOutcome::Swapped`].
    pub swaps: u64,
    /// Сколько poll'ов не нашли изменений.
    pub unchanged_polls: u64,
    /// Сколько poll'ов завершились `Failed` или `Err(PackError)`.
    pub failed_polls: u64,
    /// Сколько GPU-ресурсов удалено через retirement (накопительно).
    pub retired_resources: u64,
    /// Сколько байтов освободил retirement (накопительно).
    pub retired_bytes: u64,
    /// Сколько живых lease'ов отозвал retirement (накопительно).
    pub retired_leases: u64,
    /// Сколько handle'ов инвалидировали swap'ы (накопительно).
    pub invalidated_handles: u64,
    /// Последний успешный [`SwapReport`].
    pub last_report: Option<SwapReport>,
    /// Последний [`Retirement`].
    pub last_retirement: Option<Retirement>,
    /// Снимок residency после последнего poll'а.
    pub last_cache_stats: Option<ResidencyStats>,
}

/// Caller-driven watcher пака вместе с накопленной статистикой.
///
/// Создаётся из готового [`PackWatcher`]; [`Self::poll`] принимает
/// [`GpuAssetCache`] и [`AssetStore`]. Альтернатива без накопления статистики —
/// [`GpuAssetCache::poll_watcher`].
#[derive(Debug)]
pub struct ResidencyWatcher {
    watcher: PackWatcher,
    stats: ResidencyWatchStats,
}

impl ResidencyWatcher {
    pub fn new(watcher: PackWatcher) -> Self {
        Self {
            watcher,
            stats: ResidencyWatchStats::default(),
        }
    }

    /// Удобный конструктор из пути и подсказки интервала.
    pub fn from_path(path: impl Into<std::path::PathBuf>, interval: std::time::Duration) -> Self {
        Self::new(PackWatcher::new(path, interval))
    }

    /// Нижележащий watcher (путь, fingerprint, счётчики store-уровня).
    pub fn watcher(&self) -> &PackWatcher {
        &self.watcher
    }

    /// Мутабельный доступ к watcher'у, например для `with_content_hash`.
    pub fn watcher_mut(&mut self) -> &mut PackWatcher {
        &mut self.watcher
    }

    /// Накопленная статистика.
    pub fn stats(&self) -> ResidencyWatchStats {
        self.stats.clone()
    }

    /// Запомнить текущий fingerprint без swap'а.
    pub fn prime(&mut self) -> Result<PackFingerprint, PackError> {
        self.watcher.prime()
    }

    /// Один caller-driven poll: не более одной замены пака.
    ///
    /// `Err(PackError)` означает, что файл нельзя прочитать (например, он
    /// удалён). Такой poll увеличивает `polls`/`failed_polls`, но не трогает
    /// residency и активный пак.
    pub fn poll<S: RetirementSink>(
        &mut self,
        sink: &mut S,
        store: &mut AssetStore,
    ) -> Result<ResidencyPollResult, PackError> {
        match self.watcher.poll(store) {
            Ok(outcome) => Ok(self.process_outcome(sink, outcome)),
            Err(error) => {
                self.stats.polls = self.stats.polls.saturating_add(1);
                self.stats.failed_polls = self.stats.failed_polls.saturating_add(1);
                self.stats.last_cache_stats = Some(sink.residency_stats());
                Err(error)
            }
        }
    }

    /// Применить уже полученный [`WatchOutcome`] и посчитать его как один poll.
    ///
    /// Нужен инструментам и тестам с fake poll source: фиктивный источник сам
    /// решает, какой outcome выдать, а счётчики и retirement остаются
    /// настоящими.
    pub fn process_outcome<S: RetirementSink>(
        &mut self,
        sink: &mut S,
        outcome: WatchOutcome,
    ) -> ResidencyPollResult {
        let result = apply_outcome(sink, outcome);
        self.stats.polls = self.stats.polls.saturating_add(1);
        match &result.outcome {
            ResidencyPollOutcome::Unchanged => {
                self.stats.unchanged_polls = self.stats.unchanged_polls.saturating_add(1);
            }
            ResidencyPollOutcome::Swapped(swap) => {
                self.stats.swaps = self.stats.swaps.saturating_add(1);
                self.stats.retired_resources = self
                    .stats
                    .retired_resources
                    .saturating_add(swap.retirement.dropped_resources as u64);
                self.stats.retired_bytes = self
                    .stats
                    .retired_bytes
                    .saturating_add(swap.retirement.dropped_bytes);
                self.stats.retired_leases = self
                    .stats
                    .retired_leases
                    .saturating_add(swap.retirement.dropped_leases);
                self.stats.invalidated_handles = self
                    .stats
                    .invalidated_handles
                    .saturating_add(swap.retirement.invalidated_handles);
                self.stats.last_report = Some(swap.report.clone());
                self.stats.last_retirement = Some(swap.retirement.clone());
            }
            ResidencyPollOutcome::Failed(_) => {
                self.stats.failed_polls = self.stats.failed_polls.saturating_add(1);
            }
        }
        self.stats.last_cache_stats = Some(result.cache);
        result
    }
}

/// Применить outcome к residency без накопления watcher-статистики.
pub(crate) fn apply_outcome<S: RetirementSink>(
    sink: &mut S,
    outcome: WatchOutcome,
) -> ResidencyPollResult {
    let outcome = match outcome {
        WatchOutcome::Unchanged => ResidencyPollOutcome::Unchanged,
        WatchOutcome::Swapped(report) => {
            let retirement = sink.retire(&report);
            ResidencyPollOutcome::Swapped(ResidencySwap { report, retirement })
        }
        WatchOutcome::Failed(error) => ResidencyPollOutcome::Failed(error),
    };
    ResidencyPollResult {
        outcome,
        cache: sink.residency_stats(),
    }
}

#[cfg(test)]
mod tests {
    use oncraft_asset::{AssetId, PackError};

    use super::*;

    #[derive(Default)]
    struct FakeSink {
        retirement: Retirement,
        stats: ResidencyStats,
        retirements: Vec<SwapReport>,
    }

    impl FakeSink {
        fn with_retirement(retirement: Retirement) -> Self {
            Self {
                retirement,
                ..Self::default()
            }
        }
    }

    impl RetirementSink for FakeSink {
        fn retire(&mut self, report: &SwapReport) -> Retirement {
            self.retirements.push(report.clone());
            self.retirement.clone()
        }

        fn residency_stats(&self) -> ResidencyStats {
            self.stats
        }
    }

    fn id(text: &str) -> AssetId {
        AssetId::new(text).expect("valid id")
    }

    fn report(changed: &[&str], removed: &[&str], added: &[&str]) -> SwapReport {
        SwapReport {
            added: added.iter().map(|text| id(text)).collect(),
            changed: changed.iter().map(|text| id(text)).collect(),
            removed: removed.iter().map(|text| id(text)).collect(),
            unchanged: 2,
            invalidated_handles: changed.len() as u64 + removed.len() as u64,
            hashes_verified: true,
        }
    }

    fn retirement(bytes: u64, leases: u64, resources: usize) -> Retirement {
        Retirement {
            retired: vec![id("assets/changed")],
            dropped_resources: resources,
            dropped_bytes: bytes,
            dropped_leases: leases,
            invalidated_handles: 3,
        }
    }

    #[test]
    fn unchanged_poll_does_not_touch_residency() {
        let mut watcher = ResidencyWatcher::from_path("unused.ocpk", std::time::Duration::ZERO);
        let mut sink = FakeSink::with_retirement(retirement(64, 1, 1));

        let result = watcher.process_outcome(&mut sink, WatchOutcome::Unchanged);
        assert_eq!(ResidencyPollOutcome::Unchanged, result.outcome);
        assert!(sink.retirements.is_empty());
        let stats = watcher.stats();
        assert_eq!(1, stats.polls);
        assert_eq!(1, stats.unchanged_polls);
        assert_eq!(0, stats.swaps);
        assert_eq!(0, stats.failed_polls);
        assert_eq!(0, stats.retired_resources);
        assert_eq!(None, stats.last_report);
        assert_eq!(None, stats.last_retirement);
    }

    #[test]
    fn swapped_poll_retires_and_accumulates_every_counter() {
        let mut watcher = ResidencyWatcher::from_path("unused.ocpk", std::time::Duration::ZERO);
        let mut sink = FakeSink::with_retirement(retirement(192, 4, 2));

        let result = watcher.process_outcome(
            &mut sink,
            WatchOutcome::Swapped(report(&["assets/changed"], &["assets/removed"], &[])),
        );
        let swap = result.outcome.swap().expect("swap outcome");
        assert_eq!(vec![id("assets/changed")], swap.report.changed);
        assert_eq!(192, swap.retirement.dropped_bytes);
        assert_eq!(1, sink.retirements.len());

        let stats = watcher.stats();
        assert_eq!(1, stats.polls);
        assert_eq!(1, stats.swaps);
        assert_eq!(2, stats.retired_resources);
        assert_eq!(192, stats.retired_bytes);
        assert_eq!(4, stats.retired_leases);
        assert_eq!(3, stats.invalidated_handles);
        assert_eq!(Some(swap.report.clone()), stats.last_report);
        assert_eq!(Some(swap.retirement.clone()), stats.last_retirement);
        assert_eq!(Some(sink.stats), stats.last_cache_stats);
    }

    #[test]
    fn failed_poll_preserves_residency_and_returns_the_watcher_error() {
        let mut watcher = ResidencyWatcher::from_path("unused.ocpk", std::time::Duration::ZERO);
        let mut sink = FakeSink::with_retirement(retirement(64, 1, 1));
        let error = SwapError::Pack(PackError::BadMagic);

        let result = watcher.process_outcome(&mut sink, WatchOutcome::Failed(error.clone()));
        assert_eq!(ResidencyPollOutcome::Failed(error), result.outcome);
        assert!(sink.retirements.is_empty());
        let stats = watcher.stats();
        assert_eq!(1, stats.polls);
        assert_eq!(0, stats.swaps);
        assert_eq!(1, stats.failed_polls);
        assert_eq!(0, stats.retired_resources);
        assert_eq!(None, stats.last_report);
    }

    #[test]
    fn polls_accumulate_deterministically_and_last_report_wins() {
        let mut watcher = ResidencyWatcher::from_path("unused.ocpk", std::time::Duration::ZERO);
        let mut sink = FakeSink::with_retirement(retirement(64, 1, 1));

        watcher.process_outcome(&mut sink, WatchOutcome::Unchanged);
        watcher.process_outcome(
            &mut sink,
            WatchOutcome::Swapped(report(&["assets/a"], &[], &["assets/b"])),
        );
        watcher.process_outcome(
            &mut sink,
            WatchOutcome::Failed(SwapError::Pack(PackError::BadMagic)),
        );
        watcher.process_outcome(&mut sink, WatchOutcome::Unchanged);

        let stats = watcher.stats();
        assert_eq!(4, stats.polls);
        assert_eq!(1, stats.swaps);
        assert_eq!(2, stats.unchanged_polls);
        assert_eq!(1, stats.failed_polls);
        assert_eq!(1, stats.retired_resources);
        assert_eq!(64, stats.retired_bytes);
        assert_eq!(1, stats.retired_leases);
        let last = stats.last_report.expect("last report");
        assert_eq!(vec![id("assets/b")], last.added);
        assert_eq!(vec![id("assets/a")], last.changed);
    }

    #[test]
    fn added_changed_and_removed_ids_are_all_reported_to_the_sink() {
        let mut watcher = ResidencyWatcher::from_path("unused.ocpk", std::time::Duration::ZERO);
        let mut sink = FakeSink::default();

        watcher.process_outcome(
            &mut sink,
            WatchOutcome::Swapped(report(
                &["assets/changed"],
                &["assets/removed"],
                &["assets/added"],
            )),
        );
        assert_eq!(1, sink.retirements.len());
        let report = &sink.retirements[0];
        assert_eq!(vec![id("assets/added")], report.added);
        assert_eq!(vec![id("assets/changed")], report.changed);
        assert_eq!(vec![id("assets/removed")], report.removed);
    }
}
