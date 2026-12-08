use std::path::PathBuf;

use oncraft_asset::sha256;
use oncraft_asset::{
    AssetKind, AssetPack, PackError, ENTRY_PREFIX_SIZE, HEADER_SIZE, MAGIC, PAYLOAD_ALIGNMENT,
    VERSION,
};
use serde::Deserialize;

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct FixtureManifest {
    format: String,
    version: u16,
    file_size: u64,
    file_sha256: String,
    entries: Vec<FixtureEntry>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct FixtureEntry {
    id: String,
    kind: String,
    byte_length: u64,
    sha256: String,
    source_path: Option<String>,
    metadata: Option<String>,
    payload_offset: u64,
}

fn fixture_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures")
}

fn cooked_fixture_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../../asset-pipeline/src/test/fixtures/asset-pack/cooked")
}

#[test]
fn cross_language_fixture_matches_the_kotlin_description() {
    let bytes = oncraft_asset::read_file(&fixture_dir().join("asset-pack-v1.ocpk")).unwrap();
    let pack = AssetPack::parse(&bytes).unwrap();
    let description: FixtureManifest = serde_json::from_str(
        &std::fs::read_to_string(fixture_dir().join("asset-pack-v1.json")).unwrap(),
    )
    .unwrap();

    assert_eq!("OCPK", description.format);
    assert_eq!(VERSION, description.version);
    assert_eq!(description.file_size, pack.file_size());
    assert_eq!(bytes.len() as u64, pack.file_size());
    assert_eq!(
        description.file_sha256,
        sha256::hex(&sha256::digest(&bytes))
    );
    assert_eq!(description.entries.len(), pack.entries().len());

    for (entry, expected) in pack.entries().iter().zip(&description.entries) {
        assert_eq!(expected.id, entry.id());
        assert_eq!(expected.kind, entry.kind().as_str());
        assert_eq!(expected.byte_length, entry.byte_length());
        assert_eq!(expected.sha256, entry.sha256_hex());
        assert_eq!(expected.source_path.as_deref(), entry.source_path());
        assert_eq!(expected.metadata.as_deref(), entry.metadata());
        assert_eq!(expected.payload_offset, entry.payload_offset());
        assert_eq!(0, entry.payload_offset() % PAYLOAD_ALIGNMENT);
    }

    // The fixture is produced by the Kotlin writer; the Rust reader must return
    // exactly the cooked bytes that went in.
    let artifacts = [
        ("audio/tone", "audio/tone.wav"),
        ("data/notes", "data/notes.txt"),
        ("models/probe", "models/probe.bin"),
        ("textures/checker", "textures/checker.png"),
    ];
    for (id, relative) in artifacts {
        let expected = std::fs::read(cooked_fixture_dir().join(relative)).unwrap();
        assert_eq!(expected, pack.payload(id).unwrap(), "{id}");
    }

    let texture = pack.entry("textures/checker").unwrap();
    let metadata: serde_json::Value =
        serde_json::from_str(texture.metadata().expect("png metadata")).unwrap();
    assert_eq!("png", metadata["importerId"]);
    assert_eq!(
        texture.sha256_hex(),
        metadata["sourceHash"].as_str().unwrap()
    );
    assert_eq!(AssetKind::Texture, texture.kind());

    pack.verify_hashes().unwrap();
}

#[test]
fn large_cross_language_fixture_matches_the_kotlin_description() {
    let bytes = oncraft_asset::read_file(&fixture_dir().join("asset-pack-large-v1.ocpk")).unwrap();
    let pack = AssetPack::parse(&bytes).unwrap();
    let description: FixtureManifest = serde_json::from_str(
        &std::fs::read_to_string(fixture_dir().join("asset-pack-large-v1.json")).unwrap(),
    )
    .unwrap();

    assert_eq!("OCPK", description.format);
    assert_eq!(VERSION, description.version);
    assert_eq!(description.file_size, pack.file_size());
    assert_eq!(
        description.file_sha256,
        sha256::hex(&sha256::digest(&bytes))
    );
    assert_eq!(description.entries.len(), pack.entries().len());
    assert_eq!(5, pack.entries().len());

    for (entry, expected) in pack.entries().iter().zip(&description.entries) {
        assert_eq!(expected.id, entry.id());
        assert_eq!(expected.kind, entry.kind().as_str());
        assert_eq!(expected.byte_length, entry.byte_length());
        assert_eq!(expected.sha256, entry.sha256_hex());
        assert_eq!(expected.payload_offset, entry.payload_offset());
    }

    let noise = std::fs::read(cooked_fixture_dir().join("data/noise.bin")).unwrap();
    assert_eq!(12_288, noise.len());
    assert_eq!(noise, pack.payload("data/noise").unwrap());
    assert_eq!(AssetKind::Raw, pack.entry("data/noise").unwrap().kind());
    pack.verify_hashes().unwrap();
}

#[test]
fn payloads_are_borrowed_from_the_input_and_aligned() {
    let bytes = std::fs::read(fixture_dir().join("asset-pack-v1.ocpk")).unwrap();
    let pack = AssetPack::parse(&bytes).unwrap();
    let buffer_start = bytes.as_ptr() as usize;
    let buffer_end = buffer_start + bytes.len();

    for entry in pack.entries() {
        let payload = pack.payload(entry.id()).unwrap();
        let start = payload.as_ptr() as usize;
        assert!(
            start >= buffer_start && start + payload.len() <= buffer_end,
            "{} payload must borrow the input buffer",
            entry.id()
        );
        assert_eq!(entry.byte_length() as usize, payload.len());
        assert_eq!(0, entry.payload_offset() % PAYLOAD_ALIGNMENT);
    }
}

#[test]
fn hand_built_pack_round_trips() {
    let bytes = build_pack(&[
        ("z/raw", AssetKind::Raw, b"raw-bytes"),
        ("a/texture", AssetKind::Texture, b"\x00\x01\x02"),
        ("m/model", AssetKind::Model, b"OCM1"),
    ]);
    let pack = AssetPack::parse(&bytes).unwrap();

    assert_eq!(
        vec!["a/texture", "m/model", "z/raw"],
        pack.entries()
            .iter()
            .map(|entry| entry.id())
            .collect::<Vec<_>>()
    );
    assert_eq!(b"\x00\x01\x02", pack.payload("a/texture").unwrap());
    assert_eq!(b"OCM1", pack.payload("m/model").unwrap());
    assert_eq!(b"raw-bytes", pack.payload("z/raw").unwrap());
    assert_eq!(AssetKind::Model, pack.entry("m/model").unwrap().kind());
    assert!(pack.entry("missing").is_none());
    assert!(matches!(
        pack.payload("missing"),
        Err(PackError::NotFound(_))
    ));
}

#[test]
fn empty_pack_parses() {
    let bytes = build_pack(&[]);
    assert_eq!(HEADER_SIZE, bytes.len());
    let pack = AssetPack::parse(&bytes).unwrap();
    assert!(pack.entries().is_empty());
    assert_eq!(HEADER_SIZE as u64, pack.file_size());
    assert_eq!(HEADER_SIZE as u64, pack.payload_offset());
}

#[test]
fn rejects_bad_header_fields() {
    let good = build_pack(&[("a", AssetKind::Raw, b"one")]);

    let mut bad_magic = good.clone();
    bad_magic[0] = b'X';
    assert!(matches!(
        AssetPack::parse(&bad_magic),
        Err(PackError::BadMagic)
    ));

    let mut bad_version = good.clone();
    put_u16(&mut bad_version, 4, VERSION + 1);
    assert!(matches!(
        AssetPack::parse(&bad_version),
        Err(PackError::UnsupportedVersion(_))
    ));

    let mut bad_flags = good.clone();
    put_u16(&mut bad_flags, 6, 1);
    assert!(matches!(
        AssetPack::parse(&bad_flags),
        Err(PackError::UnsupportedFlags(1))
    ));

    let mut bad_header_size = good.clone();
    put_u32(&mut bad_header_size, 12, 32);
    assert!(matches!(
        AssetPack::parse(&bad_header_size),
        Err(PackError::BadHeaderSize(32))
    ));

    let mut bad_index_offset = good.clone();
    put_u64(&mut bad_index_offset, 16, 65);
    assert!(matches!(
        AssetPack::parse(&bad_index_offset),
        Err(PackError::BadIndexOffset(65))
    ));

    let mut bad_file_size = good.clone();
    put_u64(&mut bad_file_size, 40, good.len() as u64 + 1);
    assert!(matches!(
        AssetPack::parse(&bad_file_size),
        Err(PackError::FileSizeMismatch { .. })
    ));

    let mut reserved = good.clone();
    reserved[48] = 1;
    assert!(AssetPack::parse(&reserved).is_err());

    let mut huge_index = good.clone();
    put_u64(&mut huge_index, 24, u64::MAX);
    assert!(matches!(
        AssetPack::parse(&huge_index),
        Err(PackError::IndexTooLarge(_))
    ));

    let mut misaligned = good.clone();
    put_u64(
        &mut misaligned,
        32,
        (HEADER_SIZE + ENTRY_PREFIX_SIZE + 2) as u64,
    );
    assert!(matches!(
        AssetPack::parse(&misaligned),
        Err(PackError::PayloadMisaligned { .. })
    ));

    let mut non_canonical = good.clone();
    put_u64(&mut non_canonical, 32, HEADER_SIZE as u64 + 64);
    assert!(matches!(
        AssetPack::parse(&non_canonical),
        Err(PackError::NonCanonicalPayloadOffset { .. })
    ));
}

#[test]
fn rejects_truncated_header_index_and_payload() {
    let good = build_pack(&[("a", AssetKind::Raw, b"payload")]);

    assert!(matches!(
        AssetPack::parse(&good[..10]),
        Err(PackError::Truncated {
            what: "asset pack header",
            ..
        })
    ));
    assert!(AssetPack::parse(&good[..HEADER_SIZE + 8]).is_err());
    assert!(matches!(
        AssetPack::parse(&good[..good.len() - 1]),
        Err(PackError::FileSizeMismatch { .. })
    ));

    let mut truncated_index = good.clone();
    put_u64(&mut truncated_index, 24, 16);
    put_u64(
        &mut truncated_index,
        32,
        align_up((HEADER_SIZE + 16) as u64, PAYLOAD_ALIGNMENT),
    );
    assert!(AssetPack::parse(&truncated_index).is_err());
}

#[test]
fn rejects_duplicate_and_unsorted_ids() {
    let duplicate = build_pack(&[
        ("same", AssetKind::Raw, b"one"),
        ("same", AssetKind::Texture, b"two"),
    ]);
    assert!(matches!(
        AssetPack::parse(&duplicate),
        Err(PackError::DuplicateId(id)) if id == "same"
    ));

    let mut unsorted = build_pack(&[("a", AssetKind::Raw, b"one"), ("b", AssetKind::Raw, b"two")]);
    let second = entry_offsets(&unsorted)[1] + ENTRY_PREFIX_SIZE;
    unsorted[second] = b'0';
    assert!(matches!(
        AssetPack::parse(&unsorted),
        Err(PackError::UnsortedIndex(id)) if id == "0"
    ));
}

#[test]
fn rejects_unknown_kinds_and_entry_flags() {
    let mut unknown_kind = build_pack(&[("a", AssetKind::Raw, b"one")]);
    unknown_kind[HEADER_SIZE + 56] = 9;
    assert!(matches!(
        AssetPack::parse(&unknown_kind),
        Err(PackError::UnknownKind { code: 9, .. })
    ));

    let mut flags = build_pack(&[("a", AssetKind::Raw, b"one")]);
    flags[HEADER_SIZE + 57] = 1;
    assert!(matches!(
        AssetPack::parse(&flags),
        Err(PackError::BadEntryFlags { flags: 1, .. })
    ));

    let mut reserved = build_pack(&[("a", AssetKind::Raw, b"one")]);
    reserved[HEADER_SIZE + 58] = 1;
    assert!(matches!(
        AssetPack::parse(&reserved),
        Err(PackError::BadEntryFlags { .. })
    ));
}

#[test]
fn rejects_payload_offset_and_length_out_of_range() {
    let mut bad_length = build_pack(&[("a", AssetKind::Raw, b"one")]);
    put_u64(&mut bad_length, HEADER_SIZE + 8, u64::MAX);
    assert!(matches!(
        AssetPack::parse(&bad_length),
        Err(PackError::PayloadOutOfRange { .. })
    ));

    let mut bad_offset = build_pack(&[("a", AssetKind::Raw, b"one")]);
    put_u64(&mut bad_offset, HEADER_SIZE, (HEADER_SIZE + 64) as u64);
    assert!(matches!(
        AssetPack::parse(&bad_offset),
        Err(PackError::NonCanonicalPayloadOffset { .. })
    ));
}

#[test]
fn hash_mismatch_is_lazy_and_reported_on_access() {
    let mut bytes = build_pack(&[("a", AssetKind::Texture, b"0123456789")]);
    let last = bytes.len() - 1;
    bytes[last] ^= 0x7F;

    let pack = AssetPack::parse(&bytes).expect("index stays valid");
    assert!(matches!(
        pack.payload("a"),
        Err(PackError::HashMismatch { id }) if id == "a"
    ));
    assert!(matches!(
        pack.verify_hashes(),
        Err(PackError::HashMismatch { .. })
    ));
}

#[test]
fn rejects_invalid_utf8_id_and_empty_id() {
    let mut invalid = build_pack(&[("a", AssetKind::Raw, b"one")]);
    invalid[HEADER_SIZE + ENTRY_PREFIX_SIZE] = 0xFF;
    assert!(matches!(
        AssetPack::parse(&invalid),
        Err(PackError::InvalidUtf8 { field: "id" })
    ));

    let mut empty = build_pack(&[("a", AssetKind::Raw, b"one")]);
    put_u16(&mut empty, HEADER_SIZE + 52, 0);
    assert!(matches!(
        AssetPack::parse(&empty),
        Err(PackError::EmptyId { .. })
    ));
}

#[test]
fn rejects_trailing_bytes_after_an_empty_index() {
    let mut bytes = build_pack(&[]);
    bytes.push(0);
    let file_size = bytes.len() as u64;
    put_u64(&mut bytes, 40, file_size);
    assert!(matches!(
        AssetPack::parse(&bytes),
        Err(PackError::EmptyPackTrailingData { .. })
    ));
}

#[test]
fn read_file_helper_reads_the_pack() {
    let bytes = oncraft_asset::read_file(&fixture_dir().join("asset-pack-v1.ocpk")).unwrap();
    assert_eq!(b"OCPK", &bytes[..4]);
    assert!(matches!(
        oncraft_asset::read_file(&fixture_dir().join("missing.ocpk")),
        Err(PackError::Io(_))
    ));
}

fn build_pack(entries: &[(&str, AssetKind, &[u8])]) -> Vec<u8> {
    let mut sorted = entries.to_vec();
    sorted.sort_by(|left, right| left.0.as_bytes().cmp(right.0.as_bytes()));

    let index_size: usize = sorted
        .iter()
        .map(|(id, _, _)| ENTRY_PREFIX_SIZE + id.len())
        .sum();
    let payload_offset = align_up((HEADER_SIZE + index_size) as u64, PAYLOAD_ALIGNMENT) as usize;

    let mut offsets = Vec::with_capacity(sorted.len());
    let mut cursor = payload_offset;
    for (_, _, payload) in &sorted {
        offsets.push(cursor);
        cursor = align_up((cursor + payload.len()) as u64, PAYLOAD_ALIGNMENT) as usize;
    }
    let file_size = match (offsets.last(), sorted.last()) {
        (Some(offset), Some((_, _, payload))) => offset + payload.len(),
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
    for ((id, kind, payload), offset) in sorted.iter().zip(&offsets) {
        put_u64(&mut bytes, index_cursor, *offset as u64);
        put_u64(&mut bytes, index_cursor + 8, payload.len() as u64);
        bytes[index_cursor + 16..index_cursor + 48].copy_from_slice(&sha256::digest(payload));
        put_u16(&mut bytes, index_cursor + 52, id.len() as u16);
        bytes[index_cursor + 56] = kind.code();
        bytes[index_cursor + ENTRY_PREFIX_SIZE..index_cursor + ENTRY_PREFIX_SIZE + id.len()]
            .copy_from_slice(id.as_bytes());
        bytes[*offset..*offset + payload.len()].copy_from_slice(payload);
        index_cursor += ENTRY_PREFIX_SIZE + id.len();
    }
    bytes
}

fn entry_offsets(bytes: &[u8]) -> Vec<usize> {
    let count = u32::from_le_bytes([bytes[8], bytes[9], bytes[10], bytes[11]]) as usize;
    let mut offsets = Vec::with_capacity(count);
    let mut cursor = HEADER_SIZE;
    for _ in 0..count {
        offsets.push(cursor);
        let id_length = u16::from_le_bytes([bytes[cursor + 52], bytes[cursor + 53]]) as usize;
        let source_length = u16::from_le_bytes([bytes[cursor + 54], bytes[cursor + 55]]) as usize;
        let metadata_length = u32::from_le_bytes([
            bytes[cursor + 48],
            bytes[cursor + 49],
            bytes[cursor + 50],
            bytes[cursor + 51],
        ]) as usize;
        cursor += ENTRY_PREFIX_SIZE + id_length + source_length + metadata_length;
    }
    offsets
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
