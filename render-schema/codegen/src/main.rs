//! Regenerates the committed Rust sources in `render-schema/generated/rust`.
//!
//! Run through `render-schema/generate.ps1` (or `generate.sh`) so `PROTOC`
//! points at the checksum-verified protoc. The runtime crate does not depend
//! on this tool; it includes the committed files directly.

use std::path::PathBuf;

fn main() {
    let manifest = PathBuf::from(env!("CARGO_MANIFEST_DIR"));
    let proto_root = manifest.join("../proto");
    let out_dir = manifest.join("../generated/rust");
    std::fs::create_dir_all(&out_dir).expect("create generated/rust");

    let proto = proto_root.join("oncraft/render/v2/render_contract.proto");
    let descriptor = out_dir.join("render_contract.descriptor.bin");

    let mut config = prost_build::Config::new();
    // BTreeMap keeps JSON object key order deterministic across runs.
    config.btree_map(["reputation"]);
    config.file_descriptor_set_path(&descriptor);
    config.out_dir(&out_dir);
    config
        .compile_protos(&[&proto], &[&proto_root])
        .expect("prost-build failed; is PROTOC set to a verified protoc?");

    pbjson_build::Builder::new()
        .register_descriptors(&std::fs::read(&descriptor).expect("read descriptor"))
        .expect("pbjson descriptors")
        // v1 Jackson uses FAIL_ON_UNKNOWN_PROPERTIES=false; keep the same
        // forward-compatibility on the Rust side.
        .ignore_unknown_fields()
        .btree_map([
            ".oncraft.render.v2.RenderPlayer.reputation",
            ".oncraft.render.v2.RenderReward.reputation",
        ])
        .out_dir(&out_dir)
        .build(&[".oncraft.render.v2"])
        .expect("pbjson-build failed");

    std::fs::remove_file(&descriptor).ok();
    println!("generated Rust sources in {}", out_dir.display());
}
