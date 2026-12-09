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
//! Спецификация контейнера — `docs/ASSET-PACK.md`; слой residency описан в
//! разделе 7 как следующий шаг над `AssetStore`.

#![forbid(unsafe_code)]

pub mod gpu;
pub mod manager;

pub use gpu::{
    decode_rgba8_png, DecodedTexture, GpuAsset, GpuAssetCache, GpuBuffer, GpuResidencyError,
    GpuTexture, COLOR_TEXTURE_FORMAT,
};
pub use manager::{
    ResidencyError, ResidencyKind, ResidencyManager, ResidencyStats, Resident, Retirement,
    DEFAULT_RESIDENCY_BUDGET,
};
