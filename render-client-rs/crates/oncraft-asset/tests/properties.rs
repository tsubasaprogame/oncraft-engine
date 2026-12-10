//! Property tests for the OCPK reader.
//!
//! The reader consumes untrusted files: packs can arrive from mods, user
//! installs or a network-adjacent tool. These tests assert the two properties
//! the format parser must never break:
//!
//! 1. any byte sequence is rejected with an error or parsed into a structurally
//!    valid pack, and never panics or indexes out of bounds;
//! 2. a canonical pack built by the writer logic round-trips through
//!    [`AssetPack`], including payload hashes and aligned offsets.
//!
//! They are ordinary `cargo test` tests (no GPU, no filesystem) and run in
//! under a second, so CI executes them with the rest of `oncraft-asset`.

use std::collections::BTreeMap;

use oncraft_asset::{
    sha256, AssetKind, AssetPack, PackError, ENTRY_PREFIX_SIZE, HEADER_SIZE, MAGIC,
    PAYLOAD_ALIGNMENT, VERSION,
};
use proptest::prelude::*;

fn proptest_config() -> ProptestConfig {
    ProptestConfig {
        cases: 256,
        ..ProptestConfig::default()
    }
}

proptest! {
    #![proptest_config(proptest_config())]

    /// Arbitrary bytes must never panic the parser. If they happen to form a
    /// valid pack, every entry must stay inside the file and be sorted, and
    /// payload access may only fail with a hash mismatch (the bytes were
    /// random, so the digest is not expected to match).
    #[test]
    fn arbitrary_bytes_never_panic(data in prop::collection::vec(any::<u8>(), 0..4096)) {
        let Ok(pack) = AssetPack::parse(&data) else {
            return Ok(());
        };

        prop_assert_eq!(pack.file_size(), data.len() as u64);
        prop_assert!(pack.payload_offset() <= pack.file_size());
        prop_assert_eq!(pack.payload_offset() % PAYLOAD_ALIGNMENT, 0);

        let mut previous: Option<&str> = None;
        for entry in pack.entries() {
            prop_assert!(!entry.id().is_empty());
            if let Some(previous) = previous {
                prop_assert!(previous.as_bytes() < entry.id().as_bytes());
            }
            previous = Some(entry.id());

            prop_assert_eq!(entry.payload_offset() % PAYLOAD_ALIGNMENT, 0);
            let end = entry
                .payload_offset()
                .checked_add(entry.byte_length())
                .ok_or_else(|| TestCaseError::fail("payload end overflowed"))?;
            prop_assert!(end <= pack.file_size());
            prop_assert!(entry.sha256_hex().len() == 64);

            match pack.payload(entry.id()) {
                Ok(bytes) => prop_assert_eq!(bytes.len() as u64, entry.byte_length()),
                Err(PackError::HashMismatch { .. }) => {}
                Err(other) => {
                    return Err(TestCaseError::fail(format!(
                        "unexpected payload error for '{}': {other}",
                        entry.id()
                    )));
                }
            }
        }
    }

    /// A canonical pack built from arbitrary unique ids, kinds and payloads
    /// must preserve every entry and return the exact payload bytes.
    #[test]
    fn valid_pack_round_trips(
        entries in prop::collection::btree_map(
            "[a-z][a-z0-9_]{0,15}",
            (prop::sample::select(vec![
                AssetKind::Texture,
                AssetKind::Model,
                AssetKind::Audio,
                AssetKind::Raw,
            ]), prop::collection::vec(any::<u8>(), 0..512)),
            0..16,
        ),
    ) {
        let bytes = build_pack(&entries);
        let pack = AssetPack::parse(&bytes).expect("generated pack must parse");

        prop_assert_eq!(pack.file_size(), bytes.len() as u64);
        prop_assert_eq!(pack.entries().len(), entries.len());
        prop_assert_eq!(pack.payload_offset() % PAYLOAD_ALIGNMENT, 0);

        for (entry, (id, (kind, payload))) in pack.entries().iter().zip(entries.iter()) {
            prop_assert_eq!(entry.id(), id.as_str());
            prop_assert_eq!(entry.kind(), *kind);
            prop_assert_eq!(entry.byte_length(), payload.len() as u64);
            prop_assert_eq!(entry.sha256_hex(), sha256::hex(&sha256::digest(payload)));
            prop_assert_eq!(entry.payload_offset() % PAYLOAD_ALIGNMENT, 0);
            prop_assert_eq!(pack.payload(id).expect("payload hash must match"), payload.as_slice());
        }

        pack.verify_hashes().expect("all generated hashes must verify");
    }

    /// Every prefix of a valid pack is either rejected or parsed safely.
    /// This covers truncation at arbitrary byte boundaries, not just whole
    /// header/index/payload sections.
    #[test]
    fn truncation_never_panics(
        entries in prop::collection::btree_map(
            "[a-z][a-z0-9_]{0,15}",
            (prop::sample::select(vec![
                AssetKind::Texture,
                AssetKind::Model,
                AssetKind::Audio,
                AssetKind::Raw,
            ]), prop::collection::vec(any::<u8>(), 0..64)),
            0..8,
        ),
        cut in any::<usize>(),
    ) {
        let bytes = build_pack(&entries);
        let cut = cut % (bytes.len() + 1);
        let prefix = &bytes[..cut];
        let _ = AssetPack::parse(prefix);
    }
}

/// Minimal canonical writer used only by the round-trip properties. It mirrors
/// the Kotlin asset cooker and the hand-built pack in `tests/ocpk.rs`.
fn build_pack(entries: &BTreeMap<String, (AssetKind, Vec<u8>)>) -> Vec<u8> {
    let index_size: usize = entries.keys().map(|id| ENTRY_PREFIX_SIZE + id.len()).sum();
    let payload_offset = align_up((HEADER_SIZE + index_size) as u64, PAYLOAD_ALIGNMENT) as usize;

    let mut offsets = Vec::with_capacity(entries.len());
    let mut cursor = payload_offset;
    for (_, payload) in entries.values() {
        offsets.push(cursor);
        cursor = align_up((cursor + payload.len()) as u64, PAYLOAD_ALIGNMENT) as usize;
    }
    let file_size = match (offsets.last(), entries.values().next_back()) {
        (Some(offset), Some((_, payload))) => offset + payload.len(),
        _ => payload_offset,
    };

    let mut bytes = vec![0u8; file_size];
    bytes[..4].copy_from_slice(MAGIC);
    put_u16(&mut bytes, 4, VERSION);
    put_u32(&mut bytes, 8, entries.len() as u32);
    put_u32(&mut bytes, 12, HEADER_SIZE as u32);
    put_u64(&mut bytes, 16, HEADER_SIZE as u64);
    put_u64(&mut bytes, 24, index_size as u64);
    put_u64(&mut bytes, 32, payload_offset as u64);
    put_u64(&mut bytes, 40, file_size as u64);

    let mut index_cursor = HEADER_SIZE;
    for ((id, (kind, payload)), offset) in entries.iter().zip(&offsets) {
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
