use oncraft_protocol::{decode_server_line, RenderServerMessage};

fn snapshot_json(shader_material_id: Option<&str>) -> String {
    let field = match shader_material_id {
        Some(id) => format!(r#","shaderMaterialId":"{id}""#),
        None => String::new(),
    };
    format!(
        r#"{{"schemaVersion":1,"sequence":1,"tick":1,"systemId":"s","worldPhase":"PLANNING","ships":[],"bodies":[],"activities":[],"jumpPoints":[],"weapons":[],"shots":[],"modelInstances":[{{"id":"i1","modelId":"m1"{field}}}],"type":"SNAPSHOT"}}"#
    )
}

#[test]
fn json_absent_set_and_invalid_shader_material_id() {
    let absent = decode_server_line(&snapshot_json(None)).expect("absent decodes");
    let RenderServerMessage::Snapshot(s) = &absent else {
        panic!("snapshot")
    };
    assert_eq!(s.model_instances[0].shader_material_id, None);
    let encoded = serde_json::to_string(s).expect("encode");
    assert!(!encoded.contains("shaderMaterialId"));

    let set = decode_server_line(&snapshot_json(Some("mat_a-1"))).expect("set decodes");
    let RenderServerMessage::Snapshot(s) = &set else {
        panic!("snapshot")
    };
    assert_eq!(
        s.model_instances[0].shader_material_id.as_deref(),
        Some("mat_a-1")
    );
    let encoded = serde_json::to_string(s).expect("encode");
    assert!(encoded.contains("\"shaderMaterialId\":\"mat_a-1\""));

    let err = decode_server_line(&snapshot_json(Some("bad/id"))).expect_err("invalid rejected");
    assert!(err.to_string().contains("shaderMaterialId"));
}
