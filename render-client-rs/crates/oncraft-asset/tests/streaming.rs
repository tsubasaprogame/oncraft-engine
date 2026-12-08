use std::path::PathBuf;

use oncraft_asset::{AssetId, AssetPack, AssetStore, FileAssetPack, PackError, StoreError};

fn fixture_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures")
}

fn cooked_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../../asset-pipeline/src/test/fixtures/asset-pack/cooked")
}

fn temp_path(name: &str) -> PathBuf {
    let dir = PathBuf::from(env!("CARGO_TARGET_TMPDIR"));
    std::fs::create_dir_all(&dir).unwrap();
    dir.join(name)
}

#[test]
fn read_at_matches_the_full_payload_for_every_entry() {
    for fixture in ["asset-pack-v1.ocpk", "asset-pack-large-v1.ocpk"] {
        let path = fixture_dir().join(fixture);
        let bytes = std::fs::read(&path).unwrap();
        let memory = AssetPack::parse(&bytes).unwrap();
        let file = FileAssetPack::open(&path).unwrap();

        assert_eq!(memory.file_size(), file.file_size(), "{fixture}");
        assert_eq!(memory.entries().len(), file.entries().len(), "{fixture}");

        for expected in memory.entries() {
            let entry = file.entry(expected.id()).expect("same index");
            assert_eq!(expected.byte_length(), entry.byte_length(), "{fixture}");
            assert_eq!(0, entry.payload_offset() % oncraft_asset::PAYLOAD_ALIGNMENT);

            let full = memory.payload(expected.id()).unwrap();
            let streamed = file
                .read_at(entry.payload_offset(), entry.byte_length())
                .unwrap();
            assert_eq!(full, streamed, "{} from {fixture}", entry.id());
            assert_eq!(
                full,
                file.payload(expected.id()).unwrap(),
                "{} from {fixture}",
                entry.id()
            );

            // Arbitrary chunk sizes are legal: read_at is positional.
            let mut assembled = Vec::new();
            let mut offset = entry.payload_offset();
            let mut remaining = entry.byte_length();
            while remaining > 0 {
                let chunk = remaining.min(257);
                assembled.extend_from_slice(&file.read_at(offset, chunk).unwrap());
                offset += chunk;
                remaining -= chunk;
            }
            assert_eq!(full, assembled, "chunked {}", entry.id());
        }

        file.verify_hashes().unwrap();
    }

    let noise = std::fs::read(cooked_dir().join("data/noise.bin")).unwrap();
    let large = std::fs::read(fixture_dir().join("asset-pack-large-v1.ocpk")).unwrap();
    let pack = AssetPack::parse(&large).unwrap();
    assert_eq!(12_288, noise.len());
    assert_eq!(noise, pack.payload("data/noise").unwrap());
}

#[test]
fn out_of_range_and_truncated_reads_are_rejected() {
    let path = fixture_dir().join("asset-pack-v1.ocpk");
    let pack = FileAssetPack::open(&path).unwrap();
    let size = pack.file_size();

    assert!(matches!(
        pack.read_at(size - 1, 2),
        Err(PackError::ReadOutOfRange { .. })
    ));
    assert!(matches!(
        pack.read_at(0, size + 1),
        Err(PackError::ReadOutOfRange { .. })
    ));
    assert!(matches!(
        pack.read_at(u64::MAX, 2),
        Err(PackError::ReadOutOfRange { .. })
    ));
    assert_eq!(0, pack.read_at(size, 0).unwrap().len());

    let truncated = temp_path("asset-pack-truncated.ocpk");
    let bytes = std::fs::read(&path).unwrap();
    std::fs::write(&truncated, &bytes[..bytes.len() - 1]).unwrap();
    assert!(matches!(
        FileAssetPack::open(&truncated),
        Err(PackError::FileSizeMismatch { .. })
    ));
}

#[test]
fn hashes_are_verified_on_payload_access_and_on_load() {
    let source = fixture_dir().join("asset-pack-v1.ocpk");
    let mut bytes = std::fs::read(&source).unwrap();
    let last = bytes.len() - 1;
    bytes[last] ^= 0x7F;
    let corrupt = temp_path("asset-pack-corrupt.ocpk");
    std::fs::write(&corrupt, &bytes).unwrap();

    // Opening touches only the header/index: a corrupt payload must not stop it.
    let pack = FileAssetPack::open(&corrupt).unwrap();
    assert_eq!(4, pack.entries().len());
    assert_eq!(
        std::fs::read(cooked_dir().join("audio/tone.wav")).unwrap(),
        pack.payload("audio/tone").unwrap(),
        "untouched payload still loads"
    );
    assert!(matches!(
        pack.payload("textures/checker"),
        Err(PackError::HashMismatch { id }) if id == "textures/checker"
    ));
    assert!(matches!(
        pack.verify_hashes(),
        Err(PackError::HashMismatch { .. })
    ));

    let mut store = AssetStore::open_file(&corrupt).unwrap();
    assert!(matches!(
        store.load(&AssetId::new("textures/checker").unwrap()),
        Err(StoreError::Pack(PackError::HashMismatch { .. }))
    ));
    assert_eq!(
        0,
        store.stats().handles,
        "failed load must not create an owner"
    );
    let audio = AssetId::new("audio/tone").unwrap();
    let audio_handle = store.load(&audio).unwrap();
    assert_eq!(
        std::fs::read(cooked_dir().join("audio/tone.wav")).unwrap(),
        store.get_bytes(audio_handle).unwrap()
    );
}

#[test]
fn large_file_payload_streams_without_reading_the_whole_pack() {
    let path = fixture_dir().join("asset-pack-large-v1.ocpk");
    let pack = FileAssetPack::open(&path).unwrap();
    let entry = pack.entry("data/noise").unwrap();
    assert_eq!(12_288, entry.byte_length());

    let expected = std::fs::read(cooked_dir().join("data/noise.bin")).unwrap();
    let mut assembled = Vec::new();
    let mut offset = entry.payload_offset();
    let mut remaining = entry.byte_length();
    while remaining > 0 {
        let chunk = remaining.min(1024);
        assembled.extend_from_slice(&pack.read_at(offset, chunk).unwrap());
        offset += chunk;
        remaining -= chunk;
    }
    assert_eq!(expected, assembled);

    let mut store = AssetStore::open_file_with_budget(&path, 4 * 1024).unwrap();
    let noise = AssetId::new("data/noise").unwrap();
    let handle = store.load(&noise).unwrap();
    assert_eq!(expected, store.get_bytes(handle.clone()).unwrap());
    store.release(handle).unwrap();
    // 12 KiB does not fit a 4 KiB budget, so the idle payload is evicted.
    assert!(!store.is_resident(&noise));
    assert_eq!(0, store.resident_bytes());
    assert_eq!(1, store.stats().evictions);
}
