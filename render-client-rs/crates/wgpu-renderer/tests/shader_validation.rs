//! Статическая проверка WGSL до создания GPU-устройства.
//!
//! NOOP-тесты уже прогоняют пайплайны через валидатор wgpu, но это
//! происходит только при сборке конкретного пайплайна и требует NOOP-фичи.
//! Здесь каждый файл шейдеров разбирается naga напрямую: ошибка в новом
//! шейдере ловится на хосте, не дожидаясь DX12/WARP в песочнице.
//!
//! naga закреплён ровно на версии из `Cargo.lock`, которую использует
//! wgpu 30: другой парсер мог бы принять или отвергнуть не тот диалект.

use std::path::Path;

use naga::valid::{Capabilities, ValidationFlags, Validator};

/// Имя файла и его исходник.
const SHADERS: &[(&str, &str)] = &[
    ("scene", include_str!("../src/shaders/scene.wgsl")),
    ("body", include_str!("../src/shaders/body.wgsl")),
    ("jump", include_str!("../src/shaders/jump.wgsl")),
    ("earth", include_str!("../src/shaders/earth.wgsl")),
    ("sky", include_str!("../src/shaders/sky.wgsl")),
    ("overlay", include_str!("../src/shaders/overlay.wgsl")),
    (
        "overlay_solid",
        include_str!("../src/shaders/overlay_solid.wgsl"),
    ),
];

#[test]
fn every_wgsl_file_is_covered() {
    let directory = Path::new(env!("CARGO_MANIFEST_DIR")).join("src/shaders");
    let mut on_disk: Vec<String> = std::fs::read_dir(&directory)
        .expect("shaders directory is readable")
        .filter_map(|entry| entry.ok())
        .map(|entry| entry.file_name().to_string_lossy().into_owned())
        .filter(|name| name.ends_with(".wgsl"))
        .collect();
    on_disk.sort();
    let mut covered: Vec<String> = SHADERS
        .iter()
        .map(|(name, _)| format!("{name}.wgsl"))
        .collect();
    covered.sort();
    assert_eq!(
        on_disk, covered,
        "each WGSL file must be added to the validation list"
    );
}

#[test]
fn every_shader_parses_and_validates() {
    for (name, source) in SHADERS {
        let module = naga::front::wgsl::parse_str(source)
            .unwrap_or_else(|error| panic!("{name}.wgsl failed to parse: {error}"));
        let mut validator = Validator::new(ValidationFlags::all(), Capabilities::all());
        validator
            .validate(&module)
            .unwrap_or_else(|error| panic!("{name}.wgsl failed validation: {error}"));
    }
}

#[test]
fn every_shader_has_the_expected_entry_points() {
    for (name, source) in SHADERS {
        let module = naga::front::wgsl::parse_str(source)
            .unwrap_or_else(|error| panic!("{name}.wgsl failed to parse: {error}"));
        let vertex = module
            .entry_points
            .iter()
            .any(|entry| entry.name == "vs_main" && entry.stage == naga::ShaderStage::Vertex);
        let fragment = module
            .entry_points
            .iter()
            .any(|entry| entry.name == "fs_main" && entry.stage == naga::ShaderStage::Fragment);
        assert!(vertex, "{name}.wgsl lacks vs_main vertex entry point");
        assert!(fragment, "{name}.wgsl lacks fs_main fragment entry point");
    }
}
