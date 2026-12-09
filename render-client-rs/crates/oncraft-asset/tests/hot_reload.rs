use std::path::PathBuf;
use std::time::Duration;

use oncraft_asset::{
    sha256, AssetId, AssetKind, AssetStore, PackError, PackWatcher, StoreError, SwapError,
    SwapValidation, WatchOutcome, ENTRY_PREFIX_SIZE, HEADER_SIZE, MAGIC, PAYLOAD_ALIGNMENT,
    VERSION,
};

#[derive(Clone, Copy)]
struct PackEntry<'a> {
    id: &'a str,
    kind: AssetKind,
    payload: &'a [u8],
    source: Option<&'a str>,
    metadata: Option<&'a str>,
}

fn entry<'a>(id: &'a str, kind: AssetKind, payload: &'a [u8]) -> PackEntry<'a> {
    PackEntry {
        id,
        kind,
        payload,
        source: None,
        metadata: None,
    }
}

fn fixture_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures")
}

fn cooked_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../../asset-pipeline/src/test/fixtures/asset-pack/cooked")
}

fn temp_dir() -> PathBuf {
    let dir = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("hot-reload");
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

fn write_bytes(name: &str, bytes: &[u8]) -> PathBuf {
    let path = temp_dir().join(name);
    std::fs::write(&path, bytes).unwrap();
    path
}

fn write_pack(name: &str, entries: &[PackEntry<'_>]) -> PathBuf {
    write_bytes(name, &build_pack(entries))
}

fn id(text: &str) -> AssetId {
    AssetId::new(text).unwrap()
}

#[test]
fn swap_changes_removes_and_adds_entries_and_retires_old_handles() {
    let path = write_pack(
        "swap-a.ocpk",
        &[
            entry("a/texture", AssetKind::Texture, b"texture-v1"),
            entry("b/model", AssetKind::Model, b"model-v1"),
            entry("c/audio", AssetKind::Audio, b"audio-v1"),
        ],
    );
    let mut store = AssetStore::open_file(&path).unwrap();

    let a_id = id("a/texture");
    let b_id = id("b/model");
    let c_id = id("c/audio");
    let a_handle = store.load(&a_id).unwrap();
    let b_handle = store.load(&b_id).unwrap();
    let c_handle = store.load(&c_id).unwrap();
    let a_generation = a_handle.generation();

    // Replace the file in place while all three handles are alive.
    std::fs::write(
        &path,
        build_pack(&[
            entry("a/texture", AssetKind::Texture, b"texture-v2"),
            entry("b/model", AssetKind::Model, b"model-v1"),
            entry("d/raw", AssetKind::Raw, b"raw-v1"),
        ]),
    )
    .unwrap();

    let report = store.swap_file(&path).unwrap();
    assert_eq!(vec![a_id.clone()], report.changed);
    assert_eq!(vec![id("d/raw")], report.added);
    assert_eq!(vec![c_id.clone()], report.removed);
    assert_eq!(1, report.unchanged);
    assert_eq!(2, report.invalidated_handles, "a and c were in use");
    assert!(report.hashes_verified);
    assert_eq!(3, report.affected_entries());

    assert!(!store.is_alive(&a_handle));
    assert!(store.is_alive(&b_handle));
    assert!(!store.is_alive(&c_handle));
    assert!(matches!(
        store.get(a_handle.clone()),
        Err(StoreError::StaleHandle { .. })
    ));
    assert!(matches!(
        store.release(a_handle),
        Err(StoreError::StaleHandle { .. })
    ));
    assert!(matches!(
        store.release(c_handle),
        Err(StoreError::StaleHandle { .. })
    ));

    // The unchanged entry keeps its generation, refcount and payload.
    assert_eq!(Some(b_handle.generation()), store.generation(&b_id));
    assert_eq!(b"model-v1", store.get_bytes(b_handle.clone()).unwrap());

    let new_a = store.load(&a_id).unwrap();
    assert!(new_a.generation() > a_generation);
    assert_eq!(b"texture-v2", store.get_bytes(new_a.clone()).unwrap());
    let new_d = store.load_str("d/raw").unwrap();
    assert_eq!(b"raw-v1", store.get_bytes(new_d.clone()).unwrap());
    assert!(matches!(
        store.load(&c_id),
        Err(StoreError::UnknownAsset(id)) if id == "c/audio"
    ));

    let stats = store.stats();
    assert_eq!(3, stats.entries);
    assert_eq!(1, stats.swaps);
    assert_eq!(0, stats.swap_failures);
    assert_eq!(2, stats.invalidated_handles);
    // b, new a and d are held; a and c were retired.
    assert_eq!(3, stats.handles);
}

#[test]
fn kind_metadata_source_and_payload_changes_are_all_invalidated() {
    let path = write_pack(
        "swap-descriptor.ocpk",
        &[entry("x/asset", AssetKind::Raw, b"same-bytes")],
    );
    let mut store = AssetStore::open_file(&path).unwrap();
    let handle = store.load_str("x/asset").unwrap();

    std::fs::write(
        &path,
        build_pack(&[PackEntry {
            id: "x/asset",
            kind: AssetKind::Texture,
            payload: b"same-bytes",
            source: Some("x/asset.png"),
            metadata: Some(r#"{"importerVersion":2}"#),
        }]),
    )
    .unwrap();

    let report = store.swap_file(&path).unwrap();
    assert_eq!(vec![id("x/asset")], report.changed);
    assert_eq!(1, report.invalidated_handles);
    assert!(!store.is_alive(&handle));

    let fresh = store.load_str("x/asset").unwrap();
    let view = store.get(fresh.clone()).unwrap();
    assert_eq!(AssetKind::Texture, view.kind());
    assert_eq!(b"same-bytes", view.bytes());
    let entry = store.entry("x/asset").unwrap();
    assert_eq!(Some("x/asset.png"), entry.source_path());
    assert_eq!(Some(r#"{"importerVersion":2}"#), entry.metadata());
}

#[test]
fn invalid_truncated_and_hash_mismatched_replacements_keep_the_old_pack() {
    let good_path = write_pack(
        "failure-good.ocpk",
        &[entry("x/asset", AssetKind::Raw, b"old-payload")],
    );
    let good_bytes = std::fs::read(&good_path).unwrap();
    let mut store = AssetStore::open_file(&good_path).unwrap();
    let handle = store.load_str("x/asset").unwrap();
    let resident = store.resident_bytes();

    let truncated = write_bytes(
        "failure-truncated.ocpk",
        &good_bytes[..good_bytes.len() - 1],
    );
    assert!(matches!(
        store.swap_file(&truncated),
        Err(SwapError::Pack(PackError::FileSizeMismatch { .. }))
    ));
    assert_eq!(1, store.stats().swap_failures);
    assert_eq!(0, store.stats().swaps);
    assert!(store.is_alive(&handle));
    assert_eq!(resident, store.resident_bytes());
    assert_eq!(b"old-payload", store.get_bytes(handle.clone()).unwrap());

    let mut corrupt = good_bytes.clone();
    *corrupt.last_mut().unwrap() ^= 0x7f;
    let corrupt = write_bytes("failure-hash.ocpk", &corrupt);
    assert!(matches!(
        store.swap_file(&corrupt),
        Err(SwapError::Pack(PackError::HashMismatch { .. }))
    ));
    assert_eq!(2, store.stats().swap_failures);
    assert!(store.is_alive(&handle));
    assert_eq!(b"old-payload", store.get_bytes(handle.clone()).unwrap());

    let mut bad_magic = good_bytes.clone();
    bad_magic[0] = b'X';
    let bad_magic = write_bytes("failure-magic.ocpk", &bad_magic);
    assert!(matches!(
        store.swap_file(&bad_magic),
        Err(SwapError::Pack(PackError::BadMagic))
    ));
    assert_eq!(3, store.stats().swap_failures);
    assert_eq!(1, store.entries().len());
    assert_eq!("x/asset", store.entries()[0].id());

    let missing = temp_dir().join("failure-missing.ocpk");
    assert!(matches!(
        store.swap_file(&missing),
        Err(SwapError::Pack(PackError::Io(_)))
    ));
    assert_eq!(4, store.stats().swap_failures);
    assert_eq!(0, store.stats().swaps);
    assert_eq!(1, store.stats().handles);
}

#[test]
fn index_only_validation_defers_hash_errors_to_load() {
    let path = write_pack(
        "index-validation.ocpk",
        &[entry("x/asset", AssetKind::Raw, b"payload")],
    );
    let mut store = AssetStore::open_file(&path).unwrap();

    let mut corrupt = std::fs::read(&path).unwrap();
    *corrupt.last_mut().unwrap() ^= 0x7f;
    std::fs::write(&path, &corrupt).unwrap();

    let report = store
        .swap_file_with_validation(&path, SwapValidation::Index)
        .unwrap();
    assert!(!report.hashes_verified);
    assert!(matches!(
        store.load_str("x/asset"),
        Err(StoreError::Pack(PackError::HashMismatch { .. }))
    ));
    assert_eq!(0, store.stats().handles);
    assert_eq!(1, store.stats().swaps);
    assert_eq!(0, store.stats().swap_failures);
}

#[test]
fn identical_content_swap_preserves_generations_and_refcounts() {
    let entries = [
        entry("a", AssetKind::Raw, b"alpha"),
        entry("b", AssetKind::Raw, b"beta"),
    ];
    let first = write_pack("same-a.ocpk", &entries);
    let second = write_pack("same-b.ocpk", &entries);
    assert_eq!(
        std::fs::read(&first).unwrap(),
        std::fs::read(&second).unwrap()
    );

    let mut store = AssetStore::open_file(&first).unwrap();
    let handle = store.load_str("a").unwrap();
    let generation = handle.generation();
    let resident = store.resident_bytes();

    let report = store.swap_file(&second).unwrap();
    assert!(report.is_unchanged());
    assert_eq!(2, report.unchanged);
    assert_eq!(0, report.invalidated_handles);
    assert_eq!(0, report.affected_entries());
    assert!(store.is_alive(&handle));
    assert_eq!(Some(generation), store.generation(&id("a")));
    assert_eq!(resident, store.resident_bytes());
    assert_eq!(Some(second.as_path()), store.source_path());
    assert_eq!(1, store.stats().swaps);
    assert_eq!(0, store.stats().invalidated_handles);
}

#[test]
fn rapid_swaps_keep_advancing_generations() {
    let path = write_pack("rapid.ocpk", &[entry("x", AssetKind::Raw, b"v1")]);
    let mut store = AssetStore::open_file(&path).unwrap();
    let mut handle = store.load_str("x").unwrap();
    let mut generation = handle.generation();

    for payload in [b"v2".as_slice(), b"v3", b"v4"] {
        std::fs::write(&path, build_pack(&[entry("x", AssetKind::Raw, payload)])).unwrap();
        let report = store.swap_file(&path).unwrap();
        assert_eq!(vec![id("x")], report.changed);
        assert_eq!(1, report.invalidated_handles);
        assert!(!store.is_alive(&handle));

        handle = store.load_str("x").unwrap();
        assert!(handle.generation() > generation);
        generation = handle.generation();
        assert_eq!(payload, store.get_bytes(handle.clone()).unwrap());
    }

    let stats = store.stats();
    assert_eq!(3, stats.swaps);
    assert_eq!(3, stats.invalidated_handles);
    assert_eq!(1, stats.handles);
}

#[test]
fn removed_then_readded_id_gets_a_fresh_generation() {
    let path = write_pack("readd.ocpk", &[entry("x", AssetKind::Raw, b"v1")]);
    let mut store = AssetStore::open_file(&path).unwrap();
    let first = store.load_str("x").unwrap();
    let first_generation = first.generation();

    std::fs::write(&path, build_pack(&[])).unwrap();
    let report = store.swap_file(&path).unwrap();
    assert_eq!(vec![id("x")], report.removed);
    assert!(!store.is_alive(&first));
    assert_eq!(0, store.entries().len());
    assert!(matches!(
        store.load_str("x"),
        Err(StoreError::UnknownAsset(_))
    ));

    std::fs::write(&path, build_pack(&[entry("x", AssetKind::Raw, b"v2")])).unwrap();
    let report = store.swap_file(&path).unwrap();
    assert_eq!(vec![id("x")], report.added);
    let second = store.load_str("x").unwrap();
    assert!(
        second.generation() > first_generation,
        "a readded id must not reuse an old generation"
    );
    assert_eq!(b"v2", store.get_bytes(second).unwrap());
}

#[test]
fn swap_clears_superseded_lru_entries_and_keeps_refcounts_consistent() {
    let path = write_pack(
        "lru.ocpk",
        &[
            entry("a", AssetKind::Raw, b"aaaaaaaaaa"),
            entry("b", AssetKind::Raw, b"bbbbbbbbbb"),
        ],
    );
    let mut store = AssetStore::open_file_with_budget(&path, 25).unwrap();
    let a_handle = store.load_str("a").unwrap();
    let b_handle = store.load_str("b").unwrap();
    store.release(b_handle.clone()).unwrap();
    assert_eq!(20, store.resident_bytes());
    assert!(store.is_resident(&id("b")));

    std::fs::write(
        &path,
        build_pack(&[
            entry("a", AssetKind::Raw, b"aaaaaaaaaa"),
            entry("b", AssetKind::Raw, b"BBBBBBBBBB"),
            entry("c", AssetKind::Raw, b"cccccccccc"),
        ]),
    )
    .unwrap();
    let report = store.swap_file(&path).unwrap();
    assert_eq!(vec![id("b")], report.changed);
    assert_eq!(vec![id("c")], report.added);
    assert_eq!(0, report.invalidated_handles, "b was idle");

    // b's superseded payload is gone; the unchanged pinned a stays cached.
    assert!(!store.is_resident(&id("b")));
    assert!(store.is_resident(&id("a")));
    assert_eq!(10, store.resident_bytes());
    assert_eq!(1, store.stats().handles);
    assert!(!store.is_alive(&b_handle));

    let new_b = store.load_str("b").unwrap();
    assert_eq!(b"BBBBBBBBBB", store.get_bytes(new_b.clone()).unwrap());
    assert_eq!(20, store.resident_bytes());

    store.release(a_handle).unwrap();
    assert_eq!(20, store.resident_bytes());

    // a is idle and older than the pinned b; loading c over budget evicts a.
    let c_handle = store.load_str("c").unwrap();
    assert_eq!(20, store.resident_bytes());
    assert!(!store.is_resident(&id("a")));
    assert!(store.is_resident(&id("b")));
    assert!(store.is_resident(&id("c")));
    assert_eq!(1, store.stats().evictions);
    store.release(new_b).unwrap();
    store.release(c_handle).unwrap();
    assert_eq!(20, store.resident_bytes());
    assert_eq!(0, store.stats().handles);
    assert_eq!(1, store.stats().swaps);
}

#[test]
fn watcher_polls_one_swap_and_ignores_unchanged_files() {
    let path = write_pack("watch.ocpk", &[entry("x", AssetKind::Raw, b"one")]);
    let mut store = AssetStore::open_file(&path).unwrap();
    let mut watcher = PackWatcher::new(&path, Duration::from_millis(25));
    watcher.prime().unwrap();

    assert!(watcher.poll(&mut store).unwrap().is_unchanged());
    assert_eq!(0, store.stats().swaps);
    assert_eq!(0, watcher.swaps());

    // Re-writing identical bytes changes metadata but not the content hash.
    std::fs::write(&path, build_pack(&[entry("x", AssetKind::Raw, b"one")])).unwrap();
    assert!(watcher.poll(&mut store).unwrap().is_unchanged());
    assert_eq!(0, store.stats().swaps);

    let handle = store.load_str("x").unwrap();
    std::fs::write(&path, build_pack(&[entry("x", AssetKind::Raw, b"two")])).unwrap();
    match watcher.poll(&mut store).unwrap() {
        WatchOutcome::Swapped(report) => {
            assert_eq!(vec![id("x")], report.changed);
            assert_eq!(1, report.invalidated_handles);
        }
        other => panic!("expected a swap, got {other:?}"),
    }
    assert!(!store.is_alive(&handle));
    assert_eq!(1, store.stats().swaps);
    assert_eq!(1, watcher.swaps());
    assert_eq!(3, watcher.polls());

    // The same fingerprint is not swapped twice.
    assert!(watcher.poll(&mut store).unwrap().is_unchanged());
    assert_eq!(1, store.stats().swaps);
    let fresh = store.load_str("x").unwrap();
    assert_eq!(b"two", store.get_bytes(fresh).unwrap());
}

#[test]
fn metadata_only_watcher_detects_replacements_without_hashing() {
    let path = write_pack("watch-meta.ocpk", &[entry("x", AssetKind::Raw, b"one")]);
    let mut store = AssetStore::open_file(&path).unwrap();
    let mut watcher = PackWatcher::new(&path, Duration::from_millis(25)).with_content_hash(false);
    let fingerprint = watcher.prime().unwrap();
    assert_eq!(None, fingerprint.sha256);
    assert!(!watcher.content_hash());

    std::fs::write(
        &path,
        build_pack(&[entry("x", AssetKind::Raw, b"two-longer")]),
    )
    .unwrap();
    assert!(matches!(
        watcher.poll(&mut store).unwrap(),
        WatchOutcome::Swapped(_)
    ));
    assert_eq!(1, watcher.swaps());
}

#[test]
fn watcher_reports_a_broken_candidate_once_then_recovers() {
    let path = write_pack("watch-fail.ocpk", &[entry("x", AssetKind::Raw, b"v1")]);
    let mut store = AssetStore::open_file(&path).unwrap();
    let mut watcher = PackWatcher::new(&path, Duration::from_millis(25));
    watcher.prime().unwrap();

    let good = std::fs::read(&path).unwrap();
    std::fs::write(&path, &good[..good.len() - 1]).unwrap();
    match watcher.poll(&mut store).unwrap() {
        WatchOutcome::Failed(SwapError::Pack(PackError::FileSizeMismatch { .. })) => {}
        other => panic!("expected a validation failure, got {other:?}"),
    }
    assert_eq!(0, store.stats().swaps);
    assert_eq!(1, store.stats().swap_failures);
    assert_eq!(1, watcher.failures());

    // The broken fingerprint is remembered: no retry storm.
    assert!(watcher.poll(&mut store).unwrap().is_unchanged());
    assert_eq!(1, watcher.failures());
    assert_eq!(1, store.stats().swap_failures);

    std::fs::write(&path, build_pack(&[entry("x", AssetKind::Raw, b"v2")])).unwrap();
    match watcher.poll(&mut store).unwrap() {
        WatchOutcome::Swapped(report) => assert_eq!(vec![id("x")], report.changed),
        other => panic!("expected recovery swap, got {other:?}"),
    }
    assert_eq!(1, store.stats().swaps);
    let recovered = store.load_str("x").unwrap();
    assert_eq!(b"v2", store.get_bytes(recovered).unwrap());
}

#[test]
fn watcher_missing_file_is_an_error_and_leaves_the_store_alone() {
    let source = write_pack(
        "watch-missing-source.ocpk",
        &[entry("x", AssetKind::Raw, b"v1")],
    );
    let mut store = AssetStore::open_file(&source).unwrap();
    let mut watcher = PackWatcher::new(
        temp_dir().join("watch-missing.ocpk"),
        Duration::from_secs(1),
    );

    assert!(matches!(watcher.poll(&mut store), Err(PackError::Io(_))));
    assert_eq!(0, store.stats().swaps);
    assert_eq!(0, store.stats().swap_failures);
    assert_eq!(1, store.entries().len());
    assert_eq!(1, watcher.polls());
    assert_eq!(0, watcher.swaps());
}

#[test]
fn cross_language_fixture_can_be_swapped_into_a_live_store() {
    let small = fixture_dir().join("asset-pack-v1.ocpk");
    let large = fixture_dir().join("asset-pack-large-v1.ocpk");
    let mut store = AssetStore::open_file(&small).unwrap();
    let checker = store.load_str("textures/checker").unwrap();
    let checker_generation = checker.generation();

    let report = store.swap_file(&large).unwrap();
    assert_eq!(4, report.unchanged);
    assert_eq!(vec![id("data/noise")], report.added);
    assert!(report.changed.is_empty());
    assert!(report.removed.is_empty());
    assert!(report.hashes_verified);

    // Kotlin wrote both packs; unchanged entries keep their runtime identity
    // while the new entry streams from the replaced file.
    assert!(store.is_alive(&checker));
    assert_eq!(
        Some(checker_generation),
        store.generation(&id("textures/checker"))
    );
    let noise = store.load_str("data/noise").unwrap();
    let expected = std::fs::read(cooked_dir().join("data/noise.bin")).unwrap();
    assert_eq!(expected, store.get_bytes(noise).unwrap());
    assert_eq!(5, store.stats().entries);
    assert_eq!(1, store.stats().swaps);
}

fn build_pack(entries: &[PackEntry<'_>]) -> Vec<u8> {
    let mut sorted = entries.to_vec();
    sorted.sort_by(|left, right| left.id.as_bytes().cmp(right.id.as_bytes()));

    let index_size: usize = sorted
        .iter()
        .map(|entry| {
            ENTRY_PREFIX_SIZE
                + entry.id.len()
                + entry.source.map_or(0, str::len)
                + entry.metadata.map_or(0, str::len)
        })
        .sum();
    let payload_offset = align_up((HEADER_SIZE + index_size) as u64, PAYLOAD_ALIGNMENT) as usize;

    let mut offsets = Vec::with_capacity(sorted.len());
    let mut cursor = payload_offset;
    for entry in &sorted {
        offsets.push(cursor);
        cursor = align_up((cursor + entry.payload.len()) as u64, PAYLOAD_ALIGNMENT) as usize;
    }
    let file_size = match (offsets.last(), sorted.last()) {
        (Some(offset), Some(entry)) => offset + entry.payload.len(),
        _ => payload_offset,
    };

    let mut bytes = vec![0u8; file_size];
    bytes[..4].copy_from_slice(MAGIC);
    put_u16(&mut bytes, 4, VERSION);
    put_u32(&mut bytes, 8, sorted.len() as u32);
    put_u32(&mut bytes, 12, HEADER_SIZE as u32);
    put_u64(&mut bytes, 16, HEADER_SIZE as u64);
    put_u64(&mut bytes, 24, index_size as u64);
    put_u64(&mut bytes, 32, payload_offset as u64);
    put_u64(&mut bytes, 40, file_size as u64);

    let mut index_cursor = HEADER_SIZE;
    for (entry, offset) in sorted.iter().zip(&offsets) {
        let source_length = entry.source.map_or(0, str::len);
        let metadata_length = entry.metadata.map_or(0, str::len);
        put_u64(&mut bytes, index_cursor, *offset as u64);
        put_u64(&mut bytes, index_cursor + 8, entry.payload.len() as u64);
        bytes[index_cursor + 16..index_cursor + 48].copy_from_slice(&sha256::digest(entry.payload));
        put_u32(&mut bytes, index_cursor + 48, metadata_length as u32);
        put_u16(&mut bytes, index_cursor + 52, entry.id.len() as u16);
        put_u16(&mut bytes, index_cursor + 54, source_length as u16);
        bytes[index_cursor + 56] = entry.kind.code();

        let mut strings = index_cursor + ENTRY_PREFIX_SIZE;
        bytes[strings..strings + entry.id.len()].copy_from_slice(entry.id.as_bytes());
        strings += entry.id.len();
        if let Some(source) = entry.source {
            bytes[strings..strings + source.len()].copy_from_slice(source.as_bytes());
            strings += source.len();
        }
        if let Some(metadata) = entry.metadata {
            bytes[strings..strings + metadata.len()].copy_from_slice(metadata.as_bytes());
        }

        bytes[*offset..*offset + entry.payload.len()].copy_from_slice(entry.payload);
        index_cursor += ENTRY_PREFIX_SIZE + entry.id.len() + source_length + metadata_length;
    }

    bytes
}

fn align_up(value: u64, alignment: u64) -> u64 {
    (value + alignment - 1) & !(alignment - 1)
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
