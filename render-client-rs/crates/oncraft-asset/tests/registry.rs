use std::path::PathBuf;

use oncraft_asset::{
    AssetId, AssetKind, AssetStore, AssetStoreStats, StoreError, DEFAULT_BYTE_BUDGET,
};

fn fixture_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures")
}

fn fixture_path(name: &str) -> PathBuf {
    fixture_dir().join(name)
}

fn store_from_fixture(byte_budget: u64) -> AssetStore {
    let bytes = std::fs::read(fixture_path("asset-pack-v1.ocpk")).unwrap();
    AssetStore::from_bytes_with_budget(bytes, byte_budget).unwrap()
}

fn id(text: &str) -> AssetId {
    AssetId::new(text).unwrap()
}

#[test]
fn load_acquire_release_and_unload_follow_refcounts() {
    let mut store = store_from_fixture(DEFAULT_BYTE_BUDGET);
    let texture = id("textures/checker");

    let handle = store.load(&texture).unwrap();
    assert_eq!(1, handle.generation());
    assert!(store.is_alive(&handle));
    assert_eq!(
        AssetKind::Texture,
        store.get(handle.clone()).unwrap().kind()
    );
    assert_eq!(147, store.get_bytes(handle.clone()).unwrap().len());
    assert_eq!(1, store.stats().handles);

    let second = store.acquire(handle.clone()).unwrap();
    assert_eq!(handle, second);
    assert_eq!(2, store.stats().handles);

    store.release(handle.clone()).unwrap();
    assert!(store.is_alive(&handle));
    store.release(second).unwrap();

    assert!(!store.is_alive(&handle));
    assert!(matches!(
        store.get(handle.clone()),
        Err(StoreError::StaleHandle { .. })
    ));
    assert!(matches!(
        store.acquire(handle.clone()),
        Err(StoreError::StaleHandle { .. })
    ));
    assert!(matches!(
        store.release(handle),
        Err(StoreError::StaleHandle { .. })
    ));

    // A fresh ownership epoch reuses the resident bytes but changes generation.
    let third = store.load(&texture).unwrap();
    assert_eq!(2, third.generation());
    assert_eq!(1, store.stats().hits);

    assert!(matches!(
        store.unload(&texture),
        Err(StoreError::InUse { refcount: 1, .. })
    ));
    store.release(third).unwrap();
    store.unload(&texture).unwrap();

    assert!(!store.is_resident(&texture));
    assert_eq!(0, store.resident_bytes());
    assert_eq!(0, store.stats().handles);
    assert_eq!(1, store.stats().unloads);
}

#[test]
fn unload_and_reload_invalidate_old_handles() {
    let mut store = store_from_fixture(DEFAULT_BYTE_BUDGET);
    let texture = id("textures/checker");

    let first = store.load(&texture).unwrap();
    store.release(first.clone()).unwrap();
    store.unload(&texture).unwrap();

    let second = store.load(&texture).unwrap();
    assert!(second.generation() > first.generation());
    assert!(matches!(
        store.acquire(first.clone()),
        Err(StoreError::StaleHandle { .. })
    ));

    // reload is allowed while handles are live and invalidates all of them.
    let reloaded_generation = store.reload(&texture).unwrap();
    assert!(reloaded_generation > second.generation());
    assert!(!store.is_alive(&second));
    assert!(matches!(
        store.release(second),
        Err(StoreError::StaleHandle { .. })
    ));
    assert_eq!(0, store.stats().handles);

    let third = store.load(&texture).unwrap();
    assert!(third.generation() > reloaded_generation);
    assert_eq!(147, store.get_bytes(third.clone()).unwrap().len());
    store.release(third).unwrap();

    let stats = store.stats();
    assert_eq!(1, stats.reloads);
    assert_eq!(0, stats.handles);
}

#[test]
fn contract_errors_are_explicit() {
    let mut store = store_from_fixture(DEFAULT_BYTE_BUDGET);

    assert!(matches!(
        store.load_str("missing/asset"),
        Err(StoreError::UnknownAsset(id)) if id == "missing/asset"
    ));
    assert!(matches!(store.load_str(""), Err(StoreError::InvalidId(_))));
    assert!(matches!(
        store.load(&id("missing/asset")),
        Err(StoreError::UnknownAsset(_))
    ));
}

#[test]
fn lru_evicts_idle_payloads_and_never_pinned_ones() {
    let mut store = store_from_fixture(200);
    let audio = id("audio/tone");
    let notes = id("data/notes");
    let model = id("models/probe");
    let texture = id("textures/checker");

    let audio_handle = store.load(&audio).unwrap();
    store.release(audio_handle).unwrap();
    let notes_handle = store.load(&notes).unwrap();
    store.release(notes_handle).unwrap();
    assert_eq!(87, store.resident_bytes());

    // 87 + 124 > 200: the oldest idle payload (audio) is evicted.
    let model_handle = store.load(&model).unwrap();
    assert_eq!(151, store.resident_bytes());
    assert!(!store.is_resident(&audio));
    assert!(store.is_resident(&notes));
    assert_eq!(1, store.stats().evictions);

    // 151 + 147 > 200: notes goes, model and texture stay pinned.
    let texture_handle = store.load(&texture).unwrap();
    assert_eq!(271, store.resident_bytes());
    assert!(!store.is_resident(&notes));
    assert!(store.is_resident(&model));
    assert!(store.is_resident(&texture));
    assert_eq!(2, store.stats().evictions);

    // Releasing model makes it the only idle candidate, so it is evicted.
    store.release(model_handle).unwrap();
    assert_eq!(147, store.resident_bytes());
    assert!(!store.is_resident(&model));
    assert_eq!(3, store.stats().evictions);

    // Texture fits the budget after release and stays cached.
    store.release(texture_handle).unwrap();
    assert_eq!(147, store.resident_bytes());
    assert!(store.is_resident(&texture));
    assert_eq!(3, store.stats().evictions);

    let stats = store.stats();
    assert_eq!(4, stats.entries);
    assert_eq!(0, stats.handles);
    assert_eq!(4, stats.misses);
    assert_eq!(0, stats.hits);
}

#[test]
fn zero_budget_keeps_only_pinned_payloads() {
    let mut store = store_from_fixture(0);
    let noise = id("data/noise");
    let bytes = std::fs::read(fixture_path("asset-pack-large-v1.ocpk")).unwrap();
    let mut exact = AssetStore::from_bytes_with_budget(bytes, 0).unwrap();

    let handle = exact.load(&noise).unwrap();
    assert_eq!(12_288, exact.get_bytes(handle.clone()).unwrap().len());
    assert_eq!(12_288, exact.resident_bytes());
    exact.release(handle).unwrap();
    assert_eq!(0, exact.resident_bytes());
    assert!(!exact.is_resident(&noise));
    assert_eq!(1, exact.stats().evictions);

    let small = store.load(&id("textures/checker")).unwrap();
    store.release(small).unwrap();
    assert_eq!(0, store.resident_bytes());
    assert_eq!(1, store.stats().evictions);
}

#[test]
fn repeated_load_is_a_cache_hit_until_the_epoch_changes() {
    let mut store = store_from_fixture(DEFAULT_BYTE_BUDGET);
    let texture = id("textures/checker");

    let first = store.load(&texture).unwrap();
    let shared = store.load(&texture).unwrap();
    assert_eq!(first, shared);
    assert_eq!(2, store.stats().handles);

    store.release(first.clone()).unwrap();
    store.release(shared).unwrap();
    assert_eq!(1, store.stats().hits);
    assert_eq!(1, store.stats().misses);

    let next = store.load(&texture).unwrap();
    assert!(next.generation() > first.generation());
    assert_eq!(2, store.stats().hits);
    assert_eq!(1, store.stats().handles);
}

#[test]
fn memory_and_file_stores_return_identical_payloads() {
    let path = fixture_path("asset-pack-v1.ocpk");
    let bytes = std::fs::read(&path).unwrap();
    let mut memory = AssetStore::from_bytes_with_budget(bytes, DEFAULT_BYTE_BUDGET).unwrap();
    let mut file = AssetStore::open_file_with_budget(&path, DEFAULT_BYTE_BUDGET).unwrap();

    let ids: Vec<AssetId> = memory
        .entries()
        .iter()
        .map(|entry| entry.asset_id().clone())
        .collect();
    assert_eq!(4, ids.len());

    for id in ids {
        let memory_handle = memory.load(&id).unwrap();
        let file_handle = file.load(&id).unwrap();
        assert_eq!(
            memory.get(memory_handle.clone()).unwrap().kind(),
            file.get(file_handle.clone()).unwrap().kind()
        );
        assert_eq!(
            memory.get_bytes(memory_handle.clone()).unwrap(),
            file.get_bytes(file_handle.clone()).unwrap(),
            "{id}"
        );
        memory.release(memory_handle).unwrap();
        file.release(file_handle).unwrap();
    }
}

#[test]
fn stats_are_deterministic_for_the_same_sequence() {
    fn run() -> AssetStoreStats {
        let mut store = store_from_fixture(200);
        for name in [
            "audio/tone",
            "data/notes",
            "models/probe",
            "textures/checker",
        ] {
            let handle = store.load_str(name).unwrap();
            store.release(handle).unwrap();
        }
        store.set_byte_budget(100);
        store.stats()
    }

    let first = run();
    let second = run();
    assert_eq!(first, second);
    assert_eq!(4, first.entries);
    assert_eq!(4, first.misses);
    assert_eq!(0, first.hits);
    assert_eq!(0, first.handles);
    assert!(first.evictions >= 1);
}
