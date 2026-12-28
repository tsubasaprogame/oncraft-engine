use oncraft_protocol::{decode_server_line, RenderServerMessage};
use std::path::PathBuf;

fn fixture(name: &str) -> String {
    std::fs::read_to_string(
        PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures")
            .join(name),
    )
    .unwrap()
    .trim_end_matches(['\r', '\n'])
    .to_string()
}

#[test]
fn json_fixture_absent_set_changed_cleared_and_invalid() {
    let cases = [
        ("shader-material-id-absent.json", None),
        ("shader-material-id-set-a.json", Some("mat_a")),
        ("shader-material-id-set-b.json", Some("mat_b")),
        ("shader-material-id-absent.json", None),
    ];
    for (name, expected) in cases {
        let msg = decode_server_line(&fixture(name)).expect("fixture decodes");
        let RenderServerMessage::Snapshot(snapshot) = msg else {
            panic!("snapshot")
        };
        assert_eq!(
            snapshot.model_instances[0].shader_material_id.as_deref(),
            expected
        );
        let encoded = serde_json::to_string(&snapshot).expect("encode");
        if let Some(id) = expected {
            assert!(encoded.contains(&format!("\"shaderMaterialId\":\"{id}\"")));
        } else {
            assert!(!encoded.contains("shaderMaterialId"));
        }
    }

    let err = decode_server_line(&fixture("shader-material-id-invalid.json"))
        .expect_err("invalid shaderMaterialId rejected");
    assert!(err.to_string().contains("shaderMaterialId"));
}
