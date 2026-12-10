//! Детерминированный GPU-residency слой для cooked OCPK-ассетов.
//!
//! Крейт закрывает разрыв между [`oncraft_asset::AssetStore`] и wgpu:
//! store отдаёт поколение и payload, а [`GpuAssetCache`] держит GPU-ресурсы,
//! считает lease'ы и байты, детерминированно вытесняет idle-ресурсы по бюджету
//! и удаляет их по [`oncraft_asset::SwapReport`].
//!
//! ```no_run
//! # fn main() -> Result<(), Box<dyn std::error::Error>> {
//! # let bytes = std::fs::read("assets.ocpk")?;
//! # let instance = wgpu::Instance::default();
//! # let adapter = pollster::block_on(instance.request_adapter(&Default::default()))?;
//! # let (device, queue) = pollster::block_on(adapter.request_device(&Default::default()))?;
//! let mut store = oncraft_asset::AssetStore::from_bytes(bytes)?;
//! let id = oncraft_asset::AssetId::new("textures/checker")?;
//! let handle = store.load(&id)?;
//!
//! let mut cache = oncraft_render_assets::GpuAssetCache::new(&device, &queue, 8 * 1024 * 1024);
//! let resident = cache.acquire(&store, &handle)?;
//! assert!(resident.resource().as_texture().is_some());
//! cache.release(resident)?;
//! # Ok(())
//! # }
//! ```
//!
//! [`ResidencyWatcher`] связывает caller-driven
//! [`oncraft_asset::PackWatcher`] с [`GpuAssetCache`]: один `poll` применяет
//! swap и удаляет только затронутые GPU-ресурсы. Инструмент
//! `oncraft-asset-gpu` печатает индекс пака и умеет загружать выбранные id и
//! выполнять ручные poll'ы.
//!
//! `TEXTURE` payload'ы определяются по магии: PNG идёт в RGBA8-декодер, KTX2
//! разбирается [`ktx2::parse_ktx2`] и загружается как есть (RGBA8/BC7/BC5/BC3/
//! BC4/BC6H). Сжатые форматы требуют `wgpu::Features::TEXTURE_COMPRESSION_BC`;
//! runtime-энкодера и transcode'а нет. Ограничения и CLI описаны в
//! `docs/KTX2.md`.
//!
//! Спецификация контейнера — `docs/ASSET-PACK.md`; слой residency описан в
//! разделах 5.5–5.6.

#![forbid(unsafe_code)]

pub mod gpu;
pub mod ktx2;
pub mod manager;
pub mod residency_watcher;

pub use gpu::{
    decode_rgba8_png, decode_texture_payload, ktx2_texture_to_decoded, DecodedTexture, GpuAsset,
    GpuAssetCache, GpuBuffer, GpuResidencyError, GpuTexture, TextureMip, COLOR_TEXTURE_FORMAT,
};
pub use ktx2::{
    is_ktx2, parse_ktx2, Ktx2Error, Ktx2Format, Ktx2Level, Ktx2Texture, KTX2_HEADER_SIZE,
    KTX2_IDENTIFIER, KTX2_LEVEL_INDEX_ENTRY_SIZE, KTX2_MAX_LEVELS,
};
pub use manager::{
    ResidencyError, ResidencyKind, ResidencyManager, ResidencyStats, Resident, Retirement,
    DEFAULT_RESIDENCY_BUDGET,
};
pub use residency_watcher::{
    ResidencyPollOutcome, ResidencyPollResult, ResidencySwap, ResidencyWatchStats,
    ResidencyWatcher, RetirementSink,
};
