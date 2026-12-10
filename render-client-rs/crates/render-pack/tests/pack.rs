mod support;

use oncraft_asset::sha256;
use oncraft_asset::{
    AssetKind, AssetPack, PackError, ENTRY_PREFIX_SIZE, HEADER_SIZE, MAGIC, PAYLOAD_ALIGNMENT,
    VERSION,
};
use oncraft_render_pack::{
    build, build_with_limits, write, PackEntry, PackError as WriteError, PackLimits, MAX_PACK_BYTES,
};

fn entry(id: &str, kind: AssetKind, bytes: &[u8]) -> PackEntry {
    PackEntry::new(id, kind, bytes.to_vec())
}

fn header_u64(bytes: &[u8], offset: usize) -> u64 {
    u64::from_le_bytes(bytes[offset..offset + 8].try_into().unwrap())
}

fn header_u16(bytes: &[u8], offset: usize) -> u16 {
    u16::from_le_bytes(bytes[offset..offset + 2].try_into().unwrap())
}

fn header_u32(bytes: &[u8], offset: usize) -> u32 {
    u32::from_le_bytes(bytes[offset..offset + 4].try_into().unwrap())
}

fn align_up(value: u64) -> u64 {
    (value + PAYLOAD_ALIGNMENT - 1) & !(PAYLOAD_ALIGNMENT - 1)
}

#[test]
fn header_index_alignment_and_hashes_are_canonical() {
    let entries = [
        entry("z/raw", AssetKind::Raw, b"raw-bytes"),
        entry("a/texture", AssetKind::Texture, b"\x89PNG\r\n\x1a\n"),
        entry("m/model", AssetKind::Model, b"OCM1"),
    ];
    let bytes = build(entries).unwrap();

    assert_eq!(MAGIC, &bytes[..4]);
    assert_eq!(VERSION, u16::from_le_bytes([bytes[4], bytes[5]]));
    assert_eq!(0, header_u16(&bytes, 6)); // flags
    assert_eq!(3, header_u32(&bytes, 8));
    assert_eq!(HEADER_SIZE as u32, header_u32(&bytes, 12));
    assert_eq!(HEADER_SIZE as u64, header_u64(&bytes, 16));
    assert_eq!(bytes.len() as u64, header_u64(&bytes, 40));
    assert!(bytes[48..HEADER_SIZE].iter().all(|byte| *byte == 0));

    let index_size = header_u64(&bytes, 24);
    let payload_offset = header_u64(&bytes, 32);
    assert_eq!(align_up(HEADER_SIZE as u64 + index_size), payload_offset);

    let pack = AssetPack::parse(&bytes).unwrap();
    assert_eq!(
        vec!["a/texture", "m/model", "z/raw"],
        pack.entries()
            .iter()
            .map(|entry| entry.id())
            .collect::<Vec<_>>()
    );

    for entry in pack.entries() {
        assert_eq!(0, entry.payload_offset() % PAYLOAD_ALIGNMENT);
        let payload = pack.payload(entry.id()).unwrap();
        assert_eq!(entry.byte_length() as usize, payload.len());
        assert_eq!(sha256::hex(&sha256::digest(payload)), entry.sha256_hex());
    }
    assert_eq!(AssetKind::Texture, pack.entry("a/texture").unwrap().kind());
    assert_eq!(AssetKind::Model, pack.entry("m/model").unwrap().kind());
    assert_eq!(AssetKind::Raw, pack.entry("z/raw").unwrap().kind());
    pack.verify_hashes().unwrap();
}

#[test]
fn reader_round_trips_scene_and_textures_with_source_and_metadata() {
    let scene = br#"{"format":"oncraft.gltf","version":1}"#.to_vec();
    let texture = vec![0x11u8; 130];
    let entries = [
        PackEntry::new("scene/imported.json", AssetKind::Model, scene.clone())
            .with_source_path("cooked/imported.json")
            .with_metadata(r#"{"importerId":"gltf","importerVersion":1}"#),
        PackEntry::new("textures/aaaa.rgba8", AssetKind::Texture, texture.clone()),
    ];
    let bytes = build(entries).unwrap();
    let pack = AssetPack::parse(&bytes).unwrap();

    assert_eq!(2, pack.entries().len());
    assert_eq!(scene, pack.payload("scene/imported.json").unwrap());
    assert_eq!(texture, pack.payload("textures/aaaa.rgba8").unwrap());

    let scene_entry = pack.entry("scene/imported.json").unwrap();
    assert_eq!(Some("cooked/imported.json"), scene_entry.source_path());
    assert_eq!(
        Some(r#"{"importerId":"gltf","importerVersion":1}"#),
        scene_entry.metadata()
    );
    assert_eq!(AssetKind::Model, scene_entry.kind());

    let texture_entry = pack.entry("textures/aaaa.rgba8").unwrap();
    assert_eq!(None, texture_entry.source_path());
    assert_eq!(None, texture_entry.metadata());
    assert_eq!(AssetKind::Texture, texture_entry.kind());
    assert_eq!(texture.len() as u64, texture_entry.byte_length());
    pack.verify_hashes().unwrap();
}

#[test]
fn empty_pack_is_a_valid_64_byte_header() {
    let bytes = build([]).unwrap();
    assert_eq!(HEADER_SIZE, bytes.len());
    let pack = AssetPack::parse(&bytes).unwrap();
    assert!(pack.entries().is_empty());
    assert_eq!(HEADER_SIZE as u64, pack.file_size());
    assert_eq!(HEADER_SIZE as u64, pack.payload_offset());
}

#[test]
fn output_is_independent_of_input_order_and_repetition() {
    let first = build([
        entry("b/second", AssetKind::Raw, b"bbb"),
        entry("a/first", AssetKind::Raw, b"aaa"),
        entry("c/third", AssetKind::Raw, b"ccc"),
    ])
    .unwrap();
    let second = build([
        entry("c/third", AssetKind::Raw, b"ccc"),
        entry("a/first", AssetKind::Raw, b"aaa"),
        entry("b/second", AssetKind::Raw, b"bbb"),
    ])
    .unwrap();
    let third = build([
        entry("a/first", AssetKind::Raw, b"aaa"),
        entry("b/second", AssetKind::Raw, b"bbb"),
        entry("c/third", AssetKind::Raw, b"ccc"),
    ])
    .unwrap();

    assert_eq!(first, second);
    assert_eq!(first, third);
}

#[test]
fn duplicate_and_empty_ids_are_rejected_before_writing() {
    assert_eq!(
        Err(WriteError::EmptyId),
        build([entry("", AssetKind::Raw, b"x")])
    );
    assert!(matches!(
        build([
            entry("same", AssetKind::Raw, b"one"),
            entry("same", AssetKind::Texture, b"two"),
        ]),
        Err(WriteError::DuplicateId(id)) if id == "same"
    ));
}

#[test]
fn writer_limits_reject_oversized_packs_without_allocating_them() {
    let limits = PackLimits {
        max_entry_count: 10,
        max_pack_bytes: HEADER_SIZE as u64,
    };
    assert!(matches!(
        build_with_limits([entry("a", AssetKind::Raw, b"payload")], limits),
        Err(WriteError::PackTooLarge { .. })
    ));
    assert_eq!(2 * 1024 * 1024 * 1024, MAX_PACK_BYTES);
}

#[test]
fn write_is_atomic_and_replaces_an_existing_file() {
    let dir = support::temp_dir("atomic");
    let target = dir.join("nested/assets.ocpk");

    let first = write(&target, [entry("a", AssetKind::Raw, b"first")]).unwrap();
    let first_bytes = std::fs::read(&target).unwrap();
    assert_eq!(first.size, first_bytes.len() as u64);
    assert_eq!(1, first.entry_count);
    assert_eq!(first.sha256, sha256::digest(&first_bytes));
    assert_eq!(
        first.sha256_hex(),
        sha256::hex(&sha256::digest(&first_bytes))
    );

    let second = write(&target, [entry("a", AssetKind::Raw, b"second")]).unwrap();
    let second_bytes = std::fs::read(&target).unwrap();
    assert_eq!(second.sha256, sha256::digest(&second_bytes));
    assert_ne!(first_bytes, second_bytes);

    // No tmp artifact survives a successful write.
    let leftovers: Vec<_> = std::fs::read_dir(target.parent().unwrap())
        .unwrap()
        .filter_map(Result::ok)
        .filter(|entry| entry.file_name().to_string_lossy().ends_with(".tmp"))
        .collect();
    assert!(leftovers.is_empty(), "tmp files were left behind");
}

#[test]
fn reader_rejects_a_truncated_writer_output() {
    let bytes = build([entry("a", AssetKind::Raw, b"payload")]).unwrap();
    assert!(matches!(
        AssetPack::parse(&bytes[..bytes.len() - 1]),
        Err(PackError::FileSizeMismatch { .. })
    ));

    let mut bad_magic = bytes.clone();
    bad_magic[0] = b'X';
    assert!(matches!(
        AssetPack::parse(&bad_magic),
        Err(PackError::BadMagic)
    ));
}

#[test]
fn index_record_size_matches_ids_and_optional_strings() {
    let bytes = build([
        PackEntry::new("a", AssetKind::Raw, b"x".to_vec())
            .with_source_path("src/a")
            .with_metadata("{}"),
        PackEntry::new("b", AssetKind::Raw, b"y".to_vec()),
    ])
    .unwrap();
    let index_size = header_u64(&bytes, 24);
    let expected = (ENTRY_PREFIX_SIZE + 1 + "src/a".len() + 2) + (ENTRY_PREFIX_SIZE + 1);
    assert_eq!(expected as u64, index_size);
}
