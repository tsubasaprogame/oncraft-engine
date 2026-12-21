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

/// Какой набор entry point-ов ожидается от шейдера.
#[derive(Clone, Copy, PartialEq)]
enum Kind {
    /// `vs_main` + `fs_main`.
    Fullscreen,
    /// Только `vs_main`: depth-only проход без фрагментного шейдера.
    VertexOnly,
    /// `vs_main` + `fs_main`, но фрагмент не пишет цвет (alpha-tested depth).
    DepthFragment,
    /// `bake` (compute).
    Compute,
    /// Three ordered vegetation-culling compute entry points.
    VegetationCulling,
    /// Three ordered PBR-culling compute entry points.
    PbrCulling,
    /// One compute entry point building a single Hi-Z level.
    HiZBuild,
}

/// Имя файла, исходник и ожидаемые entry point-ы.
const SHADERS: &[(&str, &str, Kind)] = &[
    (
        "scene",
        include_str!("../src/shaders/scene.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "body",
        include_str!("../src/shaders/body.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "jump",
        include_str!("../src/shaders/jump.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "ring",
        include_str!("../src/shaders/ring.wgsl"),
        Kind::Fullscreen,
    ),
    (
        // У звезды два пассива: `vs_main`/`fs_main` и ореол `vs_glow`/`fs_glow`.
        "star",
        include_str!("../src/shaders/star.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "orbit",
        include_str!("../src/shaders/orbit.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "earth",
        include_str!("../src/shaders/earth.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "sky",
        include_str!("../src/shaders/sky.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "atmosphere",
        include_str!("../src/shaders/atmosphere.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "overlay",
        include_str!("../src/shaders/overlay.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "overlay_solid",
        include_str!("../src/shaders/overlay_solid.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "overlay_image",
        include_str!("../src/shaders/overlay_image.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "pbr",
        include_str!("../src/shaders/pbr.wgsl"),
        Kind::Fullscreen,
    ),
    (
        // Static imported-model scene: one directional light and an optional
        // base-colour texture.
        "model_scene",
        include_str!("../src/shaders/model_scene.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "velocity",
        include_str!("../src/shaders/velocity.wgsl"),
        Kind::Fullscreen,
    ),
    (
        // Skinned PBR forward path: VS performs LBS, FS is the PBR surface.
        "skinning",
        include_str!("../src/shaders/skinning.wgsl"),
        Kind::Fullscreen,
    ),
    (
        // Skinned per-object motion vectors into the shared velocity target.
        "skinning_velocity",
        include_str!("../src/shaders/skinning_velocity.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "particles",
        include_str!("../src/shaders/particles.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "terrain",
        include_str!("../src/shaders/terrain.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "vegetation",
        include_str!("../src/shaders/vegetation.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "water",
        include_str!("../src/shaders/water.wgsl"),
        Kind::Fullscreen,
    ),
    (
        // Depth-only CSM pass: no fragment stage.
        "shadow",
        include_str!("../src/shaders/shadow.wgsl"),
        Kind::VertexOnly,
    ),
    (
        // Depth-only terrain self-shadow pass: terrain vertex/instance layouts.
        "shadow_terrain",
        include_str!("../src/shaders/shadow_terrain.wgsl"),
        Kind::VertexOnly,
    ),
    (
        // Depth-only alpha-tested skinned caster for the shared CSM.
        "shadow_skinning",
        include_str!("../src/shaders/shadow_skinning.wgsl"),
        Kind::DepthFragment,
    ),
    (
        // Alpha-tested vegetation caster into the same terrain CSM layers: a
        // fragment stage discards transparent card texels but writes no colour.
        "shadow_vegetation",
        include_str!("../src/shaders/shadow_vegetation.wgsl"),
        Kind::DepthFragment,
    ),
    (
        // Depth-only alpha-tested caster for imported model-scene draws.
        "shadow_model_scene",
        include_str!("../src/shaders/shadow_model_scene.wgsl"),
        Kind::DepthFragment,
    ),
    (
        "tonemap",
        include_str!("../src/shaders/tonemap.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "fxaa",
        include_str!("../src/shaders/fxaa.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "taa",
        include_str!("../src/shaders/taa.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "ssao",
        include_str!("../src/shaders/ssao.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "ssao_blur",
        include_str!("../src/shaders/ssao_blur.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "bloom",
        include_str!("../src/shaders/bloom.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "city",
        include_str!("../src/shaders/city.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "cloud",
        include_str!("../src/shaders/cloud.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "cloud2d",
        include_str!("../src/shaders/cloud2d.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "cloud_composite",
        include_str!("../src/shaders/cloud_composite.wgsl"),
        Kind::Fullscreen,
    ),
    (
        "cloud_noise",
        include_str!("../src/shaders/cloud_noise.wgsl"),
        Kind::Compute,
    ),
    (
        "cloud_weather",
        include_str!("../src/shaders/cloud_weather.wgsl"),
        Kind::Compute,
    ),
    (
        // Opt-in GPU culling: count, ordered scan, deterministic compact.
        "vegetation_culling",
        include_str!("../src/shaders/vegetation_culling.wgsl"),
        Kind::VegetationCulling,
    ),
    (
        // Opt-in PBR GPU culling: same three-stage compact for cube/sphere.
        "pbr_culling",
        include_str!("../src/shaders/pbr_culling.wgsl"),
        Kind::PbrCulling,
    ),
    (
        // Conservative 2x2 max-depth reduction for the opt-in Hi-Z pyramids.
        "hiz_build",
        include_str!("../src/shaders/hiz_build.wgsl"),
        Kind::HiZBuild,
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
        .map(|(name, _, _)| format!("{name}.wgsl"))
        .collect();
    covered.sort();
    assert_eq!(
        on_disk, covered,
        "each WGSL file must be added to the validation list"
    );
}

#[test]
fn every_shader_parses_and_validates() {
    for (name, source, _) in SHADERS {
        let module = naga::front::wgsl::parse_str(source)
            .unwrap_or_else(|error| panic!("{name}.wgsl failed to parse: {error}"));
        let mut validator = Validator::new(ValidationFlags::all(), Capabilities::all());
        validator
            .validate(&module)
            .unwrap_or_else(|error| panic!("{name}.wgsl failed validation: {error}"));
    }
}

#[test]
fn skinning_shader_exposes_the_shared_csm_fragment_entry_point() {
    let source = include_str!("../src/shaders/skinning.wgsl");
    let module = naga::front::wgsl::parse_str(source).expect("skinning.wgsl must parse");
    let mut validator = Validator::new(ValidationFlags::all(), Capabilities::all());
    validator
        .validate(&module)
        .expect("skinning.wgsl must validate");
    assert!(
        module.entry_points.iter().any(|entry| {
            entry.name == "fs_main_shadow" && entry.stage == naga::ShaderStage::Fragment
        }),
        "skinning.wgsl must expose the shared-CSM fragment entry point"
    );
    assert!(
        source.contains("shadow_visibility"),
        "skinning.wgsl must sample the shared CSM for direct visibility"
    );
    assert!(
        module.entry_points.iter().any(|entry| {
            entry.name == "fs_depth" && entry.stage == naga::ShaderStage::Fragment
        }),
        "skinning.wgsl must expose the depth-only prepass entry point"
    );
}

#[test]
fn skinning_shader_samples_full_pbr_before_discard() {
    let source = include_str!("../src/shaders/skinning.wgsl");
    let module = naga::front::wgsl::parse_str(source).expect("skinning.wgsl must parse");
    for entry in ["vs_main", "fs_main", "fs_main_shadow", "fs_depth"] {
        assert!(
            module.entry_points.iter().any(|point| point.name == entry),
            "skinning.wgsl must expose {entry}"
        );
    }
    for token in [
        "base_texture",
        "normal_texture",
        "metallic_roughness_texture",
        "occlusion_texture",
        "emissive_texture",
        "dpdx(input.world)",
        "dpdy(input.world)",
        "dpdx(input.uv)",
        "dpdy(input.uv)",
        "@builtin(front_facing) front_facing: bool",
        "material.material_params.z > 0.5",
        "material.params.z",
    ] {
        assert!(
            source.contains(token),
            "skinning.wgsl must contain `{token}`"
        );
    }
    let sampling = source
        .find("fn sample_surface(")
        .expect("uniform surface sampling helper");
    let sample_call = source
        .find("let samples = sample_surface(input);")
        .expect("fs_main samples through the uniform helper");
    assert!(
        sampling < sample_call,
        "sampling helper must be defined before use"
    );
    let surface_decode = source
        .find("fn decode_surface(")
        .expect("material decode helper");
    assert!(
        sampling < surface_decode,
        "decode_surface consumes already-sampled data and takes no derivative"
    );
    // Every discard in the fragment entry points comes after the sample call
    // for that entry point (or after decode_surface when visibility is derived).
    for entry in ["fn fs_main(", "fn fs_main_shadow(", "fn fs_depth("] {
        let start = source
            .find(entry)
            .unwrap_or_else(|| panic!("missing {entry}"));
        let body = &source[start..];
        let sample_at = body
            .find("sample_surface(input)")
            .unwrap_or_else(|| panic!("{entry} must call sample_surface"));
        let discard_at = body
            .find("discard;")
            .unwrap_or_else(|| panic!("{entry} discards"));
        assert!(
            sample_at < discard_at,
            "{entry} must sample textures/derivatives before discarding"
        );
    }
}

#[test]
fn skinned_shadow_and_velocity_sample_base_texture_before_discard() {
    for (name, source, material_group) in [
        (
            "shadow_skinning",
            include_str!("../src/shaders/shadow_skinning.wgsl"),
            2,
        ),
        (
            "skinning_velocity",
            include_str!("../src/shaders/skinning_velocity.wgsl"),
            1,
        ),
    ] {
        let module = naga::front::wgsl::parse_str(source).unwrap_or_else(|e| panic!("{name}: {e}"));
        for entry in ["vs_main", "fs_main"] {
            assert!(
                module.entry_points.iter().any(|point| point.name == entry),
                "{name}.wgsl must expose {entry}"
            );
        }
        for token in [
            &format!("@group({material_group}) @binding(0)"),
            &format!("@group({material_group}) @binding(1)"),
            &format!("@group({material_group}) @binding(10)"),
        ] {
            assert!(source.contains(token), "{name}.wgsl must contain `{token}`");
        }
        for token in [
            "textureSample(base_texture, base_sampler, input.uv)",
            "material.texture_flags.x > 0.5",
            "material.params.z",
            "if (alpha_cutoff > 0.0 && base.a < alpha_cutoff)",
        ] {
            assert!(source.contains(token), "{name}.wgsl must contain `{token}`");
        }
        let body = &source[source.find("fn fs_main(").expect("fs_main present")..];
        let sample_at = body
            .find("textureSample(base_texture, base_sampler, input.uv)")
            .expect("base sample present");
        let discard_at = body.find("discard;").expect("alpha discard present");
        assert!(
            sample_at < discard_at,
            "{name}.wgsl must sample the base texture before discarding"
        );
    }
    let shadow = include_str!("../src/shaders/shadow_skinning.wgsl");
    assert!(
        shadow.contains("@builtin(front_facing) front_facing: bool"),
        "shadow caster must discard the back faces of single-sided materials"
    );
    assert!(
        shadow.contains("if (!double_sided && !front_facing)"),
        "shadow caster must honour double_sided"
    );
    assert!(
        shadow.contains("material.material_params.z > 0.5"),
        "shadow caster must read double_sided from packed material lanes"
    );
}

#[test]
fn foliage_materials_shade_both_faces_without_flipping() {
    for (name, source) in [
        (
            "model_scene",
            include_str!("../src/shaders/model_scene.wgsl"),
        ),
        ("skinning", include_str!("../src/shaders/skinning.wgsl")),
    ] {
        assert!(
            source.contains("material_params.w > 0.5"),
            "{name}.wgsl must read the foliage flag from packed material lanes"
        );
        assert!(
            source.contains("if (!front_facing && !foliage)"),
            "{name}.wgsl must keep the same normal on foliage back faces"
        );
        assert!(
            source.contains("abs(raw_ndotl)") || source.contains("abs(raw_ndot_l)"),
            "{name}.wgsl must use wrapped diffuse for foliage"
        );
    }
    let shadow = include_str!("../src/shaders/shadow_skinning.wgsl");
    assert!(
        shadow.contains("material.material_params.z > 0.5 || material.material_params.w > 0.5"),
        "shadow caster must render foliage back faces too"
    );
}

#[test]
fn model_scene_samples_the_shared_csm_and_casts_both_sided_silhouettes() {
    let source = include_str!("../src/shaders/model_scene.wgsl");
    for token in [
        "shadow_map: texture_depth_2d_array",
        "shadow_sampler: sampler_comparison",
        "fn shadow_visibility",
        "textureSampleCompare(",
        "let visibility = shadow_visibility(input.world, ndotl);",
        "let direct = frame.light_color.rgb * ndotl * visibility;",
    ] {
        assert!(
            source.contains(token),
            "model_scene.wgsl must contain `{token}`"
        );
    }
    let shadow = include_str!("../src/shaders/shadow_model_scene.wgsl");
    for token in [
        "scene_translation.xyz",
        "shadow.view_proj * translated",
        "textureSample(base_texture, base_sampler, input.uv)",
        "let double_sided = input.material_params.z > 0.5 || input.material_params.w > 0.5;",
        "if (!double_sided && !front_facing)",
        "let alpha_cutoff = input.params.z;",
        "if (alpha_cutoff > 0.0 && base.a < alpha_cutoff)",
    ] {
        assert!(
            shadow.contains(token),
            "shadow_model_scene.wgsl must contain `{token}`"
        );
    }
    let body = &shadow[shadow.find("fn fs_main(").expect("fs_main present")..];
    let sample_at = body
        .find("textureSample(base_texture, base_sampler, input.uv)")
        .expect("base sample present");
    let discard_at = body.find("discard;").expect("alpha discard present");
    assert!(
        sample_at < discard_at,
        "shadow_model_scene.wgsl must sample the base texture before discarding"
    );
}

#[test]
fn every_shader_has_the_expected_entry_points() {
    for (name, source, kind) in SHADERS {
        let module = naga::front::wgsl::parse_str(source)
            .unwrap_or_else(|error| panic!("{name}.wgsl failed to parse: {error}"));
        match kind {
            Kind::Fullscreen => {
                let vertex = module.entry_points.iter().any(|entry| {
                    entry.name == "vs_main" && entry.stage == naga::ShaderStage::Vertex
                });
                let fragment = module.entry_points.iter().any(|entry| {
                    entry.name == "fs_main" && entry.stage == naga::ShaderStage::Fragment
                });
                assert!(vertex, "{name}.wgsl lacks vs_main vertex entry point");
                assert!(fragment, "{name}.wgsl lacks fs_main fragment entry point");
            }
            Kind::VertexOnly => {
                let vertex = module.entry_points.iter().any(|entry| {
                    entry.name == "vs_main" && entry.stage == naga::ShaderStage::Vertex
                });
                assert!(vertex, "{name}.wgsl lacks vs_main vertex entry point");
                assert!(
                    module
                        .entry_points
                        .iter()
                        .all(|entry| entry.stage == naga::ShaderStage::Vertex),
                    "{name}.wgsl is depth-only and must not add a fragment stage"
                );
            }
            Kind::DepthFragment => {
                let vertex = module.entry_points.iter().any(|entry| {
                    entry.name == "vs_main" && entry.stage == naga::ShaderStage::Vertex
                });
                let fragment = module.entry_points.iter().find(|entry| {
                    entry.name == "fs_main" && entry.stage == naga::ShaderStage::Fragment
                });
                assert!(vertex, "{name}.wgsl lacks vs_main vertex entry point");
                let fragment = fragment.unwrap_or_else(|| {
                    panic!("{name}.wgsl lacks the alpha-cutoff fs_main fragment entry point")
                });
                let function = &fragment.function;
                assert!(
                    function.result.is_none(),
                    "{name}.wgsl is depth-only and fs_main must not return a colour target"
                );
                assert!(
                    source.contains("discard"),
                    "{name}.wgsl must alpha-test and discard transparent fragments"
                );
            }
            Kind::Compute => {
                let compute = module
                    .entry_points
                    .iter()
                    .any(|entry| entry.name == "bake" && entry.stage == naga::ShaderStage::Compute);
                assert!(compute, "{name}.wgsl lacks bake compute entry point");
                assert!(
                    module
                        .entry_points
                        .iter()
                        .all(|entry| entry.stage == naga::ShaderStage::Compute),
                    "{name}.wgsl must contain only compute entry points"
                );
            }
            Kind::VegetationCulling => {
                for expected in ["prepare_candidates", "scan_chunks", "compact_instances"] {
                    assert!(
                        module.entry_points.iter().any(|entry| {
                            entry.name == expected && entry.stage == naga::ShaderStage::Compute
                        }),
                        "{name}.wgsl lacks the {expected} compute entry point"
                    );
                }
                assert!(
                    module
                        .entry_points
                        .iter()
                        .all(|entry| entry.stage == naga::ShaderStage::Compute),
                    "{name}.wgsl must contain only compute entry points"
                );
            }
            Kind::PbrCulling => {
                for expected in ["prepare_candidates", "scan_chunks", "compact_instances"] {
                    assert!(
                        module.entry_points.iter().any(|entry| {
                            entry.name == expected && entry.stage == naga::ShaderStage::Compute
                        }),
                        "{name}.wgsl lacks the {expected} compute entry point"
                    );
                }
                assert!(
                    module
                        .entry_points
                        .iter()
                        .all(|entry| entry.stage == naga::ShaderStage::Compute),
                    "{name}.wgsl must contain only compute entry points"
                );
            }
            Kind::HiZBuild => {
                assert!(
                    module.entry_points.iter().any(|entry| {
                        entry.name == "build_level" && entry.stage == naga::ShaderStage::Compute
                    }),
                    "{name}.wgsl lacks the build_level compute entry point"
                );
                assert!(
                    module
                        .entry_points
                        .iter()
                        .all(|entry| entry.stage == naga::ShaderStage::Compute),
                    "{name}.wgsl must contain only compute entry points"
                );
            }
        }
    }
}
