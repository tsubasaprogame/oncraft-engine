#![cfg(not(feature = "texture-encode"))]

mod support;

use oncraft_render_import::{import_path, ImportOptions, TextureEncodeConfig};

#[test]
fn ktx2_request_fails_clearly_without_the_encoder_feature() {
    let dir = support::temp_dir("encode-disabled");
    let input = dir.write("model.glb", &support::full_glb());
    let options = ImportOptions {
        texture_encode: Some(TextureEncodeConfig::default()),
        ..ImportOptions::default()
    };
    let error = import_path(&input, &options).expect_err("encoder feature is disabled");
    let message = error.to_string();
    assert!(message.contains("texture-encode"), "{message}");
    assert!(message.contains("default features"), "{message}");
}
