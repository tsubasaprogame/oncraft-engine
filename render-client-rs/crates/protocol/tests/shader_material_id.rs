use oncraft_protocol::is_valid_shader_material_id;

#[test]
fn shader_material_id_grammar_matches_contract() {
    assert!(is_valid_shader_material_id("mat_a-1"));
    assert!(is_valid_shader_material_id("A"));
    assert!(is_valid_shader_material_id(&"a".repeat(64)));
    assert!(!is_valid_shader_material_id(""));
    assert!(!is_valid_shader_material_id(&"a".repeat(65)));
    assert!(!is_valid_shader_material_id("bad/id"));
    assert!(!is_valid_shader_material_id("bad\\id"));
    assert!(!is_valid_shader_material_id("bad.id"));
    assert!(!is_valid_shader_material_id("bad id"));
    assert!(!is_valid_shader_material_id("../evil"));
}
