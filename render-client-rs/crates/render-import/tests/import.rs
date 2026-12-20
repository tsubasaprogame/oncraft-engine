mod support;

use std::path::Path;

use oncraft_render_import::error::ImportError;
use oncraft_render_import::import_bytes;
use oncraft_render_import::schema::{
    AlphaMode, CameraProjection, ImportedScene, LightKind, TextureFormat, TextureRef,
};
use oncraft_render_import::ImportOptions;

fn import(bytes: &[u8], options: &ImportOptions) -> ImportedScene {
    import_bytes(bytes, None, options).expect("import").scene
}

fn options() -> ImportOptions {
    ImportOptions::default()
}

fn pretty(scene: &ImportedScene) -> Vec<u8> {
    serde_json::to_vec_pretty(scene).expect("serialize scene")
}

#[test]
fn transmission_material_becomes_alpha_blend() {
    let scene = import(&support::transmission_glb(), &options());
    assert_eq!(
        vec!["KHR_materials_transmission".to_string()],
        scene.source.extensions_used
    );
    let material = &scene.materials[0];
    assert_eq!(material.name.as_deref(), Some("glass"));
    assert_eq!(AlphaMode::Blend, material.alpha_mode);
    assert!((material.base_color_factor[3] - 0.4).abs() < 1e-6);
}

#[test]
fn foliage_extension_enables_two_sided_same_normal_material() {
    let scene = import(&support::foliage_glb(), &options());
    assert_eq!(
        vec!["ONCRAFT_materials_foliage".to_string()],
        scene.source.extensions_used
    );
    let material = &scene.materials[0];
    assert!(material.foliage);
    assert!(material.double_sided);
    let value: serde_json::Value =
        serde_json::from_slice(&pretty(&scene)).expect("cooked scene JSON");
    assert_eq!(value["materials"][0]["foliage"], true);

    let standard = import(&support::full_glb(), &options());
    assert!(!standard.materials[0].foliage);
    let value: serde_json::Value =
        serde_json::from_slice(&pretty(&standard)).expect("cooked scene JSON");
    assert!(value["materials"][0].get("foliage").is_none());
}

#[test]
fn imports_minimal_triangle_glb() {
    let scene = import(&support::minimal_glb(), &options());
    assert_eq!(scene.format, "oncraft.gltf");
    assert_eq!(scene.version, 1);
    assert_eq!(scene.nodes.len(), 1);
    assert_eq!(scene.nodes[0].name.as_deref(), Some("node"));
    assert_eq!(scene.nodes[0].mesh, Some(0));
    assert_eq!(scene.meshes.len(), 1);
    assert_eq!(scene.meshes[0].name.as_deref(), Some("triangle"));
    let primitive = &scene.meshes[0].primitives[0];
    assert_eq!(primitive.geometry.positions.len(), 3);
    assert_eq!(primitive.geometry.indices, vec![0, 1, 2]);
    assert_eq!(primitive.geometry.bounds.min, [0.0, 0.0, 0.0]);
    assert_eq!(primitive.geometry.bounds.max, [1.0, 1.0, 0.0]);
    assert_eq!(primitive.source_triangle_count, 1);
    assert!(primitive.lods.is_empty());
    assert_eq!(scene.stats.source_triangle_count, 1);
    assert_eq!(scene.stats.optimized_triangle_count, 1);
}

#[test]
fn material_texture_strengths_round_trip_and_defaults_are_omitted() {
    let scene = import(
        &support::full_glb_with_material(serde_json::json!({
            "normalTexture": { "index": 0, "scale": 0.5 },
            "occlusionTexture": { "index": 0, "strength": 0.25 }
        })),
        &options(),
    );
    let material = &scene.materials[0];
    assert_eq!(
        material.normal_texture,
        Some(TextureRef {
            texture: 0,
            tex_coord: 0
        })
    );
    assert_eq!(material.normal_scale, Some(0.5));
    assert_eq!(
        material.occlusion_texture,
        Some(TextureRef {
            texture: 0,
            tex_coord: 0
        })
    );
    assert_eq!(material.occlusion_strength, Some(0.25));
    let value: serde_json::Value =
        serde_json::from_slice(&pretty(&scene)).expect("cooked scene JSON");
    assert_eq!(value["materials"][0]["normal_scale"], 0.5);
    assert_eq!(value["materials"][0]["occlusion_strength"], 0.25);

    // glTF defaults of 1.0 are omitted so older cooked JSON stays byte-compatible.
    let default_scene = import(
        &support::full_glb_with_material(serde_json::json!({
            "normalTexture": { "index": 0 },
            "occlusionTexture": { "index": 0 }
        })),
        &options(),
    );
    let material = &default_scene.materials[0];
    assert_eq!(material.normal_scale, None);
    assert_eq!(material.occlusion_strength, None);
    let value: serde_json::Value =
        serde_json::from_slice(&pretty(&default_scene)).expect("cooked scene JSON");
    assert!(value["materials"][0].get("normal_scale").is_none());
    assert!(value["materials"][0].get("occlusion_strength").is_none());
}

#[test]
fn imports_material_texture_skin_animation_camera_and_light() {
    let scene = import(&support::full_glb(), &options());
    assert_eq!(scene.stats.node_count, 3);
    assert_eq!(scene.nodes[0].translation, [1.0, 2.0, 3.0]);
    assert_eq!(scene.nodes[0].rotation, [0.0, 0.0, 0.0, 1.0]);
    assert_eq!(scene.nodes[0].scale, [1.0, 1.0, 1.0]);
    assert_eq!(scene.nodes[1].parent, Some(0));
    assert_eq!(scene.nodes[2].parent, Some(1));
    assert_eq!(scene.nodes[1].camera, Some(0));
    assert_eq!(scene.nodes[2].light, Some(0));

    let material = &scene.materials[0];
    assert_eq!(material.name.as_deref(), Some("mat"));
    assert_eq!(material.base_color_factor, [0.8, 0.7, 0.6, 1.0]);
    assert_eq!(material.metallic_factor, 0.25);
    assert_eq!(material.roughness_factor, 0.75);
    assert_eq!(material.emissive_factor, [0.1, 0.2, 0.3]);
    assert_eq!(material.emissive_strength, Some(2.0));
    assert_eq!(material.alpha_mode, AlphaMode::Mask);
    assert_eq!(material.alpha_cutoff, Some(0.4));
    assert!(material.double_sided);
    assert_eq!(
        material.base_color_texture,
        Some(TextureRef {
            texture: 0,
            tex_coord: 0
        })
    );

    let texture = &scene.textures[0];
    assert_eq!(texture.name.as_deref(), Some("checker-texture"));
    assert_eq!(texture.source_image, 0);
    assert_eq!(texture.source_mime, "image/png");
    assert_eq!(texture.format, TextureFormat::Rgba8);
    assert_eq!((texture.width, texture.height), (2, 2));
    assert_eq!(texture.bytes().len(), 16);
    assert_eq!(texture.byte_length, 16);
    assert!(texture.blob.starts_with("textures/"));
    assert!(texture.blob.ends_with(".rgba8"));
    assert_eq!(texture.sha256.len(), 64);
    assert!(texture.encoding.is_none());
    assert_eq!(texture.sampler.wrap_s, "clamp_to_edge");
    assert_eq!(texture.sampler.wrap_t, "mirrored_repeat");

    let skin = &scene.skins[0];
    assert_eq!(skin.joints, vec![1, 2]);
    assert_eq!(skin.skeleton, Some(1));
    assert_eq!(skin.inverse_bind_matrices.as_ref().expect("ibm").len(), 2);

    let animation = &scene.animations[0];
    assert_eq!(animation.name.as_deref(), Some("bob"));
    assert_eq!(animation.channels[0].target_node, 0);
    assert_eq!(animation.channels[0].sampler, 0);
    assert_eq!(animation.samplers[0].input, vec![0.0, 1.0]);
    match &animation.samplers[0].output {
        oncraft_render_import::schema::AnimationOutput::Translations(values) => {
            assert_eq!(values, &vec![[0.0, 0.0, 0.0], [0.0, 1.0, 0.0]]);
        }
        other => panic!("unexpected animation output {other:?}"),
    }

    assert!(matches!(
        scene.cameras[0].projection,
        CameraProjection::Perspective { yfov: 0.8, .. }
    ));
    assert_eq!(scene.lights[0].kind, LightKind::Point);
    assert_eq!(scene.lights[0].color, [1.0, 0.5, 0.25]);
    assert_eq!(scene.lights[0].intensity, 2.0);
    assert_eq!(scene.lights[0].range, Some(10.0));
}

#[test]
fn ktx2_payload_is_passed_through() {
    let scene = import(&support::ktx2_glb(), &options());
    assert_eq!(scene.textures.len(), 1);
    let texture = &scene.textures[0];
    assert_eq!(texture.format, TextureFormat::Ktx2);
    assert_eq!(texture.source_mime, "image/ktx2");
    assert_eq!((texture.width, texture.height), (4, 2));
    assert_eq!(texture.bytes().len(), 48);
    assert_eq!(&texture.bytes()[..12], &support::KTX2_IDENTIFIER);
    assert!(texture.blob.ends_with(".ktx2"));
    assert_eq!(
        scene.materials[0].base_color_texture,
        Some(TextureRef {
            texture: 0,
            tex_coord: 0
        })
    );
}

#[test]
fn import_is_deterministic_and_json_key_order_independent() {
    let bytes = support::full_glb();
    let first = import(&bytes, &options());
    let second = import(&bytes, &options());
    assert_eq!(first, second);
    assert_eq!(pretty(&first), pretty(&second));

    let forward = import(&support::minimal_glb(), &options());
    let reversed = import(&support::minimal_glb_reversed(), &options());
    assert_eq!(forward, reversed);
    assert_eq!(pretty(&forward), pretty(&reversed));
}

#[test]
fn external_buffers_and_images_resolve_from_the_model_directory() {
    let (json, bin, png) = support::external_gltf_files();
    let dir = support::temp_dir("external");
    let model = dir.write("model.gltf", json.as_bytes());
    dir.write("data.bin", &bin);
    dir.write("textures/tex.png", &png);
    let scene = oncraft_render_import::import_path(&model, &options())
        .expect("external import")
        .scene;
    assert_eq!(scene.textures.len(), 1);
    assert_eq!(scene.textures[0].format, TextureFormat::Rgba8);
    assert_eq!((scene.textures[0].width, scene.textures[0].height), (2, 2));
    assert_eq!(scene.meshes[0].primitives[0].geometry.positions.len(), 3);
}

#[test]
fn decodes_png_jpeg_and_webp_textures() {
    let (json, bin, _png) = support::external_gltf_files();
    for (extension, bytes, mime) in [
        ("png", support::png_2x2(), "image/png"),
        ("jpg", support::jpeg_2x2(), "image/jpeg"),
        ("webp", support::webp_2x2(), "image/webp"),
    ] {
        let dir = support::temp_dir(&format!("decode-{extension}"));
        let model_json = json.replace("textures/tex.png", &format!("textures/tex.{extension}"));
        let model = dir.write("model.gltf", model_json.as_bytes());
        dir.write("data.bin", &bin);
        dir.write(&format!("textures/tex.{extension}"), &bytes);
        let scene = oncraft_render_import::import_path(&model, &options())
            .expect("texture import")
            .scene;
        let texture = &scene.textures[0];
        assert_eq!(texture.format, TextureFormat::Rgba8, "{extension}");
        assert_eq!(texture.source_mime, mime, "{extension}");
        assert_eq!((texture.width, texture.height), (2, 2), "{extension}");
        assert_eq!(texture.bytes().len(), 16, "{extension}");
    }
}

#[test]
fn rejects_missing_external_buffer_as_io() {
    let (json, _bin, _png) = support::external_gltf_files();
    let json = json.replace("data.bin", "missing.bin");
    let dir = support::temp_dir("missing-buffer");
    let model = dir.write("model.gltf", json.as_bytes());
    let error = oncraft_render_import::import_path(&model, &options()).expect_err("missing buffer");
    assert!(error.is_io(), "expected I/O error, got {error:?}");
}

#[test]
fn rejects_missing_external_image() {
    let (json, bin, _png) = support::external_gltf_files();
    let dir = support::temp_dir("missing-image");
    let model = dir.write("model.gltf", json.as_bytes());
    dir.write("data.bin", &bin);
    let error = oncraft_render_import::import_path(&model, &options()).expect_err("missing image");
    assert!(error.is_io(), "expected I/O error, got {error:?}");
}

#[test]
fn rejects_unsupported_extensions() {
    for extension in ["KHR_draco_mesh_compression", "EXT_meshopt_compression"] {
        let json = support::minimal_json(false).replacen(
            "{\"asset\"",
            &format!(
                "{{\"extensionsUsed\":[\"{extension}\"],\"extensionsRequired\":[\"{extension}\"],\"asset\""
            ),
            1,
        );
        let bytes = support::glb(&json, &support::minimal_bin());
        let error = import_bytes(&bytes, None, &options()).expect_err("unsupported extension");
        match error {
            ImportError::UnsupportedExtension(name) => assert_eq!(name, extension),
            other => panic!("unexpected error {other:?}"),
        }
    }
}

#[test]
fn rejects_non_finite_positions() {
    let mut bin = support::minimal_bin();
    bin[0..4].copy_from_slice(&f32::NAN.to_le_bytes());
    let bytes = support::glb(&support::minimal_json(false), &bin);
    let error = import_bytes(&bytes, None, &options()).expect_err("NaN position");
    assert!(matches!(error, ImportError::NonFinite { .. }), "{error:?}");
    let message = error.to_string();
    assert!(message.contains("vertex position"), "{message}");
    assert!(message.contains("mesh 0"), "{message}");
    assert!(message.contains("triangle"), "{message}");
    assert!(message.contains("vertex 0 component 0"), "{message}");
}

#[test]
fn rejects_out_of_range_indices() {
    let mut bin = support::minimal_bin();
    bin[36..38].copy_from_slice(&9u16.to_le_bytes());
    let bytes = support::glb(&support::minimal_json(false), &bin);
    let error = import_bytes(&bytes, None, &options()).expect_err("bad index");
    assert!(
        matches!(error, ImportError::IndexOutOfRange { index: 9, .. }),
        "{error:?}"
    );
}

#[test]
fn rejects_lines_and_points() {
    for mode in [0u32, 1] {
        let json = support::minimal_json(false).replace("\"mode\":4", &format!("\"mode\":{mode}"));
        let bytes = support::glb(&json, &support::minimal_bin());
        let error = import_bytes(&bytes, None, &options()).expect_err("line primitive");
        assert!(
            matches!(error, ImportError::UnsupportedPrimitiveMode { .. }),
            "{error:?}"
        );
    }
}

#[test]
fn enforces_vertex_and_index_limits() {
    let bytes = support::minimal_glb();
    let mut options = options();
    options.limits.max_vertices_per_primitive = 2;
    let error = import_bytes(&bytes, None, &options).expect_err("vertex limit");
    assert!(
        matches!(error, ImportError::LimitExceeded { .. }),
        "{error:?}"
    );

    let mut options = ImportOptions::default();
    options.limits.max_indices_per_primitive = 2;
    let error = import_bytes(&bytes, None, &options).expect_err("index limit");
    assert!(
        matches!(error, ImportError::LimitExceeded { .. }),
        "{error:?}"
    );
}

#[test]
fn enforces_texture_dimension_and_byte_limits() {
    let bytes = support::full_glb();
    let mut options = options();
    options.limits.max_texture_dimension = 1;
    let error = import_bytes(&bytes, None, &options).expect_err("dimension limit");
    assert!(
        matches!(error, ImportError::ValueOutOfRange { .. }),
        "{error:?}"
    );

    let mut options = ImportOptions::default();
    options.limits.max_texture_bytes = 1;
    let error = import_bytes(&bytes, None, &options).expect_err("texture byte limit");
    assert!(
        matches!(error, ImportError::LimitExceeded { .. }),
        "{error:?}"
    );
}

#[test]
fn meshopt_lods_preserve_attributes_and_bounds() {
    let mut options = options();
    options.lods = 3;
    options.lod_ratio = 0.5;
    let scene = import(&support::grid_glb(), &options);
    let primitive = &scene.meshes[0].primitives[0];
    assert_eq!(primitive.source_triangle_count, 32);
    assert_eq!(primitive.geometry.triangle_count, 32);
    assert_eq!(primitive.lods.len(), 2);
    assert!(
        primitive.lods[0].geometry.triangle_count < primitive.geometry.triangle_count,
        "LOD1 {:?} should be smaller than base {:?}",
        primitive.lods[0].geometry.triangle_count,
        primitive.geometry.triangle_count
    );
    assert!(primitive.lods[1].geometry.triangle_count < primitive.lods[0].geometry.triangle_count);

    for lod in &primitive.lods {
        let geometry = &lod.geometry;
        assert_eq!(geometry.positions.len(), geometry.vertex_count as usize);
        assert_eq!(
            geometry.normals.as_ref().expect("normals").len(),
            geometry.positions.len()
        );
        assert_eq!(
            geometry.tangents.as_ref().expect("tangents").len(),
            geometry.positions.len()
        );
        assert_eq!(geometry.uv_sets.len(), 1);
        assert_eq!(geometry.uv_sets[0].len(), geometry.positions.len());
        assert_eq!(geometry.indices.len(), geometry.triangle_count as usize * 3);
        for index in &geometry.indices {
            assert!(*index < geometry.vertex_count);
        }
        assert!(lod.target_error_relative.is_finite());
        for axis in 0..3 {
            assert!(geometry.bounds.min[axis] >= primitive.geometry.bounds.min[axis] - 1.0e-6);
            assert!(geometry.bounds.max[axis] <= primitive.geometry.bounds.max[axis] + 1.0e-6);
        }
    }
}

#[test]
fn no_optimize_keeps_source_topology() {
    let mut options = options();
    options.optimize = false;
    options.lods = 1;
    let scene = import(&support::grid_glb(), &options);
    let primitive = &scene.meshes[0].primitives[0];
    assert_eq!(primitive.geometry.vertex_count, 25);
    assert_eq!(primitive.geometry.triangle_count, 32);
    assert!(primitive.lods.is_empty());
    assert_eq!(scene.stats.source_triangle_count, 32);
    assert_eq!(scene.stats.optimized_triangle_count, 32);
}

#[test]
fn missing_texture_source_is_rejected() {
    let json = support::minimal_json(false);
    // Add a texture with no source/image; the importer must name the failure.
    let json = json.replacen("{\"asset\"", "{\"textures\":[{}],\"asset\"", 1);
    let bytes = support::glb(&json, &support::minimal_bin());
    let error = import_bytes(&bytes, None, &options()).expect_err("missing texture source");
    assert!(
        matches!(error, ImportError::MissingTextureSource { .. }),
        "{error:?}"
    );
}

#[test]
fn external_reference_without_a_base_is_rejected() {
    let (json, _bin, _png) = support::external_gltf_files();
    let error = import_bytes(json.as_bytes(), None, &options()).expect_err("no base");
    assert!(matches!(error, ImportError::Gltf(_)), "{error:?}");
}

#[test]
fn output_is_stable_across_path_and_bytes_imports() {
    let dir = support::temp_dir("stable");
    let glb = support::minimal_glb();
    let path = dir.write("model.glb", &glb);
    let by_path = oncraft_render_import::import_path(Path::new(&path), &options())
        .expect("path import")
        .scene;
    let by_bytes = import(&glb, &options());
    assert_eq!(by_path, by_bytes);
    assert_eq!(pretty(&by_path), pretty(&by_bytes));
}
