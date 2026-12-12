//! Standalone bake for play-in-editor scene edits.
//!
//! A scene edit stores per-draw world matrices over a base asset. Baking
//! resolves those matrices into a new self-contained cooked scene (JSON with
//! texture blobs, or OCPK) that no longer references the base document.
//!
//! Edits are baked into geometry rather than into node TRS: the editor can
//! produce shear from world-space scale, which a glTF TRS node cannot express.
//! Every edited mesh node is flattened to pivot-relative vertices under a new
//! node whose translation is the edited pivot; unedited nodes, skins and
//! animation channels are copied unchanged. A static edit on a skinned,
//! animated or skin-joint node is rejected because freezing it would silently
//! change the animation.

use std::collections::{BTreeMap, BTreeSet};
use std::path::{Component, Path, PathBuf};

use glam::{Mat4, Quat, Vec3};
use oncraft_asset::AssetKind;
use oncraft_render_import::schema::{ImportedGeometry, ImportedMesh, ImportedNode, ImportedScene};

use crate::model_scene::{
    draw_targets, load_raw_model_scene, ModelSceneLoadError, SceneLoadOptions, SCENE_ENTRY_ID,
};
use crate::scene_edit::same_path;

/// Output container for a bake.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BakeFormat {
    /// Cooked `oncraft.gltf` JSON plus a `textures/` directory.
    Json,
    /// Self-contained OCPK v1 pack.
    Ocpk,
}

impl BakeFormat {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Json => "json",
            Self::Ocpk => "ocpk",
        }
    }

    fn from_path(path: &Path) -> Result<Self, BakeError> {
        match path
            .extension()
            .and_then(|extension| extension.to_str())
            .map(str::to_ascii_lowercase)
            .as_deref()
        {
            Some("json") => Ok(Self::Json),
            Some("ocpk") => Ok(Self::Ocpk),
            _ => Err(BakeError::Invalid(format!(
                "bake target {} must end in .json or .ocpk",
                path.display()
            ))),
        }
    }
}

/// Result of a successful bake, printed by the CLI.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BakeStats {
    pub format: BakeFormat,
    pub bytes: u64,
    pub sha256: Option<String>,
    pub draws: usize,
    pub edited_draws: usize,
    pub textures: usize,
    pub nodes: u32,
    pub meshes: u32,
    pub warnings: Vec<String>,
}

/// Bake failure. Every message is suitable for the CLI.
#[derive(Debug)]
pub enum BakeError {
    Load(String),
    Invalid(String),
    Io(String),
    Pack(String),
}

impl std::fmt::Display for BakeError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Load(detail) => write!(formatter, "bake load: {detail}"),
            Self::Invalid(detail) => write!(formatter, "bake: {detail}"),
            Self::Io(detail) => write!(formatter, "bake I/O: {detail}"),
            Self::Pack(detail) => write!(formatter, "bake pack: {detail}"),
        }
    }
}

impl std::error::Error for BakeError {}

impl From<ModelSceneLoadError> for BakeError {
    fn from(error: ModelSceneLoadError) -> Self {
        Self::Load(error.to_string())
    }
}

/// Load `source`, resolve its edit chain and write a standalone scene to
/// `target`.
pub fn bake_scene(
    source: &Path,
    target: &Path,
    options: SceneLoadOptions,
) -> Result<BakeStats, BakeError> {
    let format = BakeFormat::from_path(target)?;
    let raw = load_raw_model_scene(source, options)?;
    if same_path(target, &raw.path) || same_path(target, &raw.base_path) {
        return Err(BakeError::Invalid(format!(
            "refusing to overwrite the source scene {}",
            raw.base_path.display()
        )));
    }

    let (scene, edited_draws) = bake_imported(&raw.scene, &raw.overrides)?;
    let draws = draw_targets(&scene).len();
    let nodes = scene.nodes.len() as u32;
    let meshes = scene.meshes.len() as u32;

    let (bytes, sha256) = match format {
        BakeFormat::Json => {
            let bytes = write_json_bundle(target, &scene, &raw.textures)?;
            (bytes, None)
        }
        BakeFormat::Ocpk => {
            let stats = write_ocpk(target, &scene, &raw.textures)?;
            (stats.size, Some(stats.sha256_hex()))
        }
    };

    Ok(BakeStats {
        format,
        bytes,
        sha256,
        draws,
        edited_draws,
        textures: scene.textures.len(),
        nodes,
        meshes,
        warnings: raw.warnings,
    })
}

/// Apply per-draw world matrices to a copy of the imported scene and report how
/// many draws actually changed.
///
/// Nodes that own an edited draw are removed from the draw path and replaced
/// by flat nodes whose geometry has been transformed into pivot-relative space.
/// All other nodes, skins, animations, materials and textures are preserved.
fn bake_imported(
    scene: &ImportedScene,
    overrides: &BTreeMap<usize, Mat4>,
) -> Result<(ImportedScene, usize), BakeError> {
    let targets = draw_targets(scene);
    let by_index: BTreeMap<u32, usize> = scene
        .nodes
        .iter()
        .enumerate()
        .map(|(slot, node)| (node.index, slot))
        .collect();
    if by_index.len() != scene.nodes.len() {
        return Err(BakeError::Invalid(
            "scene has duplicate node indices".to_string(),
        ));
    }

    // draw index -> (node slot, primitive slot, matrix)
    let mut by_node: BTreeMap<usize, BTreeMap<usize, Mat4>> = BTreeMap::new();
    let mut changed_draws = 0usize;
    let mut cache = BTreeMap::new();
    for (draw, matrix) in overrides {
        if !matrix.is_finite() {
            return Err(BakeError::Invalid(format!(
                "draw {draw} has a non-finite matrix"
            )));
        }
        let Some(target) = targets.get(*draw) else {
            return Err(BakeError::Invalid(format!(
                "draw {draw} is outside the {} draws of the base scene",
                targets.len()
            )));
        };
        // Scene-edit documents store every draw, including untouched ones.
        // Only draws whose world matrix actually changed are baked.
        let mut visiting = BTreeSet::new();
        let base_world = node_world(
            target.node_slot,
            scene,
            &by_index,
            &mut cache,
            &mut visiting,
        )?;
        if *matrix == base_world {
            continue;
        }
        let node = &scene.nodes[target.node_slot];
        if node.skin.is_some() {
            return Err(BakeError::Invalid(format!(
                "draw {draw} is skinned; bake cannot freeze skinned geometry"
            )));
        }
        by_node
            .entry(target.node_slot)
            .or_default()
            .insert(target.primitive_slot, *matrix);
        changed_draws += 1;
    }
    if by_node.is_empty() {
        return Ok((scene.clone(), 0));
    }

    let animated: BTreeSet<u32> = scene
        .animations
        .iter()
        .flat_map(|animation| animation.channels.iter())
        .map(|channel| channel.target_node)
        .collect();
    // A node below a joint (or a joint itself) moves with the skin even when
    // it has no animation channel of its own; flattening it would silently
    // detach the baked mesh from the skeleton.
    let joints: BTreeSet<u32> = scene
        .skins
        .iter()
        .flat_map(|skin| skin.joints.iter().copied())
        .collect();
    for slot in by_node.keys() {
        if let Some((kind, name)) = moving_chain(*slot, scene, &by_index, &animated, &joints)? {
            return Err(BakeError::Invalid(format!(
                "draw on node '{name}' is {kind}; bake cannot freeze a moving transform"
            )));
        }
    }

    let mut edited_world = BTreeMap::new();
    for slot in by_node.keys() {
        let mut visiting = BTreeSet::new();
        let world = node_world(*slot, scene, &by_index, &mut cache, &mut visiting)?;
        edited_world.insert(*slot, world);
    }

    let next_mesh = scene
        .meshes
        .iter()
        .map(|mesh| mesh.index)
        .max()
        .map_or(0, |index| index.saturating_add(1));
    let next_node = scene
        .nodes
        .iter()
        .map(|node| node.index)
        .max()
        .map_or(0, |index| index.saturating_add(1));

    let mut meshes = scene.meshes.clone();
    let mut nodes = Vec::with_capacity(scene.nodes.len() + by_node.len());
    let mut new_mesh = next_mesh;
    let mut new_node = next_node;

    for (slot, node) in scene.nodes.iter().enumerate() {
        let Some(edits) = by_node.get(&slot) else {
            nodes.push(node.clone());
            continue;
        };
        let source_mesh_index = node.mesh.ok_or_else(|| {
            BakeError::Invalid(format!(
                "edited node {} has no mesh",
                node.name.as_deref().unwrap_or("<unnamed>")
            ))
        })?;
        let source_mesh = scene
            .meshes
            .iter()
            .find(|mesh| mesh.index == source_mesh_index)
            .ok_or_else(|| {
                BakeError::Invalid(format!(
                    "edited node references missing mesh {source_mesh_index}"
                ))
            })?;
        let node_world = edited_world[&slot];

        // Keep the original node for its hierarchy/camera/light children, but
        // stop it from drawing the un-baked mesh.
        let mut original = node.clone();
        original.mesh = None;
        nodes.push(original);

        for (primitive_slot, primitive) in source_mesh.primitives.iter().enumerate() {
            let matrix = edits.get(&primitive_slot).copied().unwrap_or(node_world);
            // Keep the draw origin at the edited pivot, so a baked scene can be
            // re-opened in the editor with usable gizmos. The rest of the affine
            // transform (including shear or mirroring) is baked into vertices.
            let pivot = matrix.w_axis.truncate();
            let mut baked = primitive.clone();
            transform_geometry(&mut baked.geometry, matrix, pivot).map_err(|detail| {
                BakeError::Invalid(format!(
                    "node '{}' primitive {}: {detail}",
                    node.name.as_deref().unwrap_or("<unnamed>"),
                    primitive_slot
                ))
            })?;
            for lod in &mut baked.lods {
                transform_geometry(&mut lod.geometry, matrix, pivot).map_err(|detail| {
                    BakeError::Invalid(format!(
                        "node '{}' primitive {} LOD {}: {detail}",
                        node.name.as_deref().unwrap_or("<unnamed>"),
                        primitive_slot,
                        lod.level
                    ))
                })?;
            }
            let mesh_index = new_mesh;
            new_mesh = new_mesh.saturating_add(1);
            meshes.push(ImportedMesh {
                index: mesh_index,
                name: Some(format!(
                    "{}-baked-{primitive_slot}",
                    node.name.as_deref().unwrap_or("node")
                )),
                primitives: vec![baked],
            });
            let node_index = new_node;
            new_node = new_node.saturating_add(1);
            nodes.push(flat_node(node_index, node.name.clone(), mesh_index, pivot));
        }
    }

    let mut baked = scene.clone();
    baked.nodes = nodes;
    baked.meshes = meshes;
    baked.stats.node_count = baked.nodes.len() as u32;
    baked.stats.mesh_count = baked.meshes.len() as u32;
    baked.stats.primitive_count = baked
        .meshes
        .iter()
        .map(|mesh| mesh.primitives.len() as u32)
        .sum();
    baked.stats.optimized_vertex_count = baked
        .meshes
        .iter()
        .flat_map(|mesh| mesh.primitives.iter())
        .map(|primitive| primitive.geometry.positions.len() as u64)
        .sum();
    baked.stats.optimized_index_count = baked
        .meshes
        .iter()
        .flat_map(|mesh| mesh.primitives.iter())
        .map(|primitive| primitive.geometry.indices.len() as u64)
        .sum();
    baked.stats.optimized_triangle_count = baked.stats.optimized_index_count / 3;
    baked.stats.lod_triangle_count = baked
        .meshes
        .iter()
        .flat_map(|mesh| mesh.primitives.iter())
        .flat_map(|primitive| primitive.lods.iter())
        .map(|lod| lod.geometry.indices.len() as u64 / 3)
        .sum();
    Ok((baked, changed_draws))
}

fn flat_node(index: u32, name: Option<String>, mesh: u32, pivot: Vec3) -> ImportedNode {
    ImportedNode {
        index,
        name: name.map(|name| format!("{name}-baked")),
        parent: None,
        translation: pivot.to_array(),
        rotation: [0.0, 0.0, 0.0, 1.0],
        scale: [1.0; 3],
        mesh: Some(mesh),
        skin: None,
        camera: None,
        light: None,
    }
}

/// Transform every geometry channel into pivot-relative space. Edits are
/// allowed to shear or mirror, so this cannot be deferred to a TRS node.
fn transform_geometry(
    geometry: &mut ImportedGeometry,
    matrix: Mat4,
    pivot: Vec3,
) -> Result<(), String> {
    let determinant = matrix.determinant();
    if !determinant.is_finite() || determinant.abs() < 1.0e-8 {
        return Err("transform is not invertible".to_string());
    }
    let normal_matrix = matrix.inverse().transpose();
    let mirrored = determinant < 0.0;

    for position in &mut geometry.positions {
        *position = (matrix.transform_point3(Vec3::from_array(*position)) - pivot).to_array();
    }
    if let Some(normals) = &mut geometry.normals {
        for normal in normals {
            let transformed = normal_matrix.transform_vector3(Vec3::from_array(*normal));
            let normalized = transformed.normalize_or_zero();
            *normal = if normalized == Vec3::ZERO {
                [0.0, 1.0, 0.0]
            } else {
                normalized.to_array()
            };
        }
    }
    if let Some(tangents) = &mut geometry.tangents {
        for tangent in tangents {
            let transformed =
                matrix.transform_vector3(Vec3::new(tangent[0], tangent[1], tangent[2]));
            let normalized = transformed.normalize_or_zero();
            if normalized != Vec3::ZERO {
                tangent[0] = normalized.x;
                tangent[1] = normalized.y;
                tangent[2] = normalized.z;
            }
            if mirrored {
                tangent[3] = -tangent[3];
            }
        }
    }

    if let Some(first) = geometry.positions.first().copied() {
        let mut min = first;
        let mut max = first;
        for position in &geometry.positions[1..] {
            for axis in 0..3 {
                min[axis] = min[axis].min(position[axis]);
                max[axis] = max[axis].max(position[axis]);
            }
        }
        geometry.bounds.min = min;
        geometry.bounds.max = max;
    }
    if mirrored {
        for triangle in geometry.indices.as_chunks_mut::<3>().0 {
            triangle.swap(1, 2);
        }
    }
    Ok(())
}

fn moving_chain(
    slot: usize,
    scene: &ImportedScene,
    by_index: &BTreeMap<u32, usize>,
    animated: &BTreeSet<u32>,
    joints: &BTreeSet<u32>,
) -> Result<Option<(&'static str, String)>, BakeError> {
    let mut cursor = Some(slot);
    let mut guard = 0usize;
    while let Some(current) = cursor {
        guard += 1;
        if guard > scene.nodes.len() + 1 {
            return Err(BakeError::Invalid(
                "node parent cycle while checking animation".to_string(),
            ));
        }
        let node = &scene.nodes[current];
        let kind = if animated.contains(&node.index) {
            Some("animated")
        } else if joints.contains(&node.index) {
            Some("a skin joint")
        } else {
            None
        };
        if let Some(kind) = kind {
            return Ok(Some((
                kind,
                node.name
                    .clone()
                    .unwrap_or_else(|| format!("node {}", node.index)),
            )));
        }
        cursor = node
            .parent
            .and_then(|parent| by_index.get(&parent).copied());
    }
    Ok(None)
}

fn node_world(
    slot: usize,
    scene: &ImportedScene,
    by_index: &BTreeMap<u32, usize>,
    cache: &mut BTreeMap<usize, Mat4>,
    visiting: &mut BTreeSet<usize>,
) -> Result<Mat4, BakeError> {
    if let Some(world) = cache.get(&slot) {
        return Ok(*world);
    }
    if !visiting.insert(slot) {
        return Err(BakeError::Invalid(
            "node parent cycle while computing world transforms".to_string(),
        ));
    }
    let node = &scene.nodes[slot];
    let local = local_transform(node)?;
    let world = match node.parent {
        None => local,
        Some(parent) => {
            let parent_slot = *by_index.get(&parent).ok_or_else(|| {
                BakeError::Invalid(format!(
                    "node {} references missing parent {parent}",
                    node.index
                ))
            })?;
            node_world(parent_slot, scene, by_index, cache, visiting)? * local
        }
    };
    visiting.remove(&slot);
    cache.insert(slot, world);
    Ok(world)
}

fn local_transform(node: &ImportedNode) -> Result<Mat4, BakeError> {
    let [tx, ty, tz] = node.translation;
    let [sx, sy, sz] = node.scale;
    if ![tx, ty, tz, sx, sy, sz]
        .iter()
        .all(|value| value.is_finite())
    {
        return Err(BakeError::Invalid(format!(
            "node {} has a non-finite TRS value",
            node.index
        )));
    }
    let quaternion = Quat::from_array(node.rotation);
    if !quaternion.is_finite() {
        return Err(BakeError::Invalid(format!(
            "node {} has a non-finite rotation",
            node.index
        )));
    }
    let rotation = if quaternion.length_squared() > 1.0e-12 {
        quaternion.normalize()
    } else {
        Quat::IDENTITY
    };
    Ok(Mat4::from_scale_rotation_translation(
        Vec3::new(sx, sy, sz),
        rotation,
        Vec3::new(tx, ty, tz),
    ))
}

fn write_json_bundle(
    target: &Path,
    scene: &ImportedScene,
    textures: &BTreeMap<u32, Vec<u8>>,
) -> Result<u64, BakeError> {
    let directory = target.parent().unwrap_or_else(|| Path::new("."));
    for texture in &scene.textures {
        let payload = textures.get(&texture.index).ok_or_else(|| {
            BakeError::Invalid(format!(
                "texture {} has no payload for the standalone bake",
                texture.index
            ))
        })?;
        let relative = safe_blob_path(&texture.blob)?;
        let path = directory.join(relative);
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)
                .map_err(|error| BakeError::Io(format!("{}: {error}", parent.display())))?;
        }
        std::fs::write(&path, payload)
            .map_err(|error| BakeError::Io(format!("{}: {error}", path.display())))?;
    }

    let mut json = serde_json::to_vec_pretty(scene).map_err(|error| {
        BakeError::Invalid(format!("could not serialize the baked scene: {error}"))
    })?;
    json.push(b'\n');
    write_atomic(target, &json)?;
    Ok(json.len() as u64)
}

fn write_ocpk(
    target: &Path,
    scene: &ImportedScene,
    textures: &BTreeMap<u32, Vec<u8>>,
) -> Result<oncraft_render_pack::PackStats, BakeError> {
    let mut json = serde_json::to_vec_pretty(scene).map_err(|error| {
        BakeError::Invalid(format!("could not serialize the baked scene: {error}"))
    })?;
    json.push(b'\n');

    let mut entries = Vec::with_capacity(scene.textures.len() + 1);
    entries.push(
        oncraft_render_pack::PackEntry::new(SCENE_ENTRY_ID, AssetKind::Model, json)
            .with_metadata(oncraft_render_import::cli::SCENE_ENTRY_METADATA),
    );
    for texture in &scene.textures {
        let payload = textures.get(&texture.index).ok_or_else(|| {
            BakeError::Invalid(format!(
                "texture {} has no payload for the standalone bake",
                texture.index
            ))
        })?;
        let mut entry =
            oncraft_render_pack::PackEntry::new(&texture.blob, AssetKind::Texture, payload.clone());
        if let Some(encoding) = &texture.encoding {
            let metadata = serde_json::to_string(encoding).map_err(|error| {
                BakeError::Invalid(format!(
                    "texture {} encoding metadata: {error}",
                    texture.index
                ))
            })?;
            entry = entry.with_metadata(metadata);
        }
        entries.push(entry);
    }
    oncraft_render_pack::write(target, entries).map_err(|error| {
        if error.is_io() {
            BakeError::Io(error.to_string())
        } else {
            BakeError::Pack(error.to_string())
        }
    })
}

/// Reject absolute and parent-traversal blob paths so a hand-written scene
/// cannot make the baker write outside the target directory.
fn safe_blob_path(blob: &str) -> Result<PathBuf, BakeError> {
    let path = Path::new(blob);
    if path.as_os_str().is_empty()
        || path.is_absolute()
        || path
            .components()
            .any(|component| !matches!(component, Component::Normal(_)))
    {
        return Err(BakeError::Invalid(format!(
            "texture blob '{blob}' is not a safe relative path"
        )));
    }
    Ok(path.to_path_buf())
}

fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), BakeError> {
    if let Some(parent) = path
        .parent()
        .filter(|parent| !parent.as_os_str().is_empty())
    {
        std::fs::create_dir_all(parent)
            .map_err(|error| BakeError::Io(format!("{}: {error}", parent.display())))?;
    }
    let mut temporary = path.as_os_str().to_os_string();
    temporary.push(".tmp");
    let temporary = PathBuf::from(temporary);
    std::fs::write(&temporary, bytes)
        .map_err(|error| BakeError::Io(format!("{}: {error}", temporary.display())))?;
    match std::fs::rename(&temporary, path) {
        Ok(()) => Ok(()),
        Err(_) => {
            if path.exists() {
                let _ = std::fs::remove_file(path);
            }
            std::fs::rename(&temporary, path).map_err(|error| {
                let _ = std::fs::remove_file(&temporary);
                BakeError::Io(format!("{}: {error}", path.display()))
            })
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model_scene::load_model_scene;
    use glam::Vec3;
    use oncraft_asset::sha256;

    fn fixture() -> PathBuf {
        Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/model-scene/scene.json")
    }

    fn skinned_fixture() -> PathBuf {
        Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/model-scene/skinned-hero.json")
    }

    fn temp_dir(name: &str) -> PathBuf {
        let directory =
            std::env::temp_dir().join(format!("oncraft-bake-{}-{name}", std::process::id()));
        let _ = std::fs::remove_dir_all(&directory);
        std::fs::create_dir_all(&directory).expect("temp directory");
        directory
    }

    fn write_edit(directory: &Path, base: &Path, draws: &[(u32, Mat4)]) -> PathBuf {
        let base_text = base.to_string_lossy().replace('\\', "/");
        let base_bytes = std::fs::read(base).expect("base bytes");
        let draws: Vec<serde_json::Value> = draws
            .iter()
            .map(|(draw, matrix)| {
                serde_json::json!({ "draw": draw, "model": matrix.to_cols_array() })
            })
            .collect();
        let document = serde_json::json!({
            "format": crate::scene_edit::FORMAT,
            "version": crate::scene_edit::VERSION,
            "baseSha256": sha256::hex(&sha256::digest(&base_bytes)),
            "base": base_text,
            "draws": draws,
        });
        let path = directory.join("edit.scene-edit.json");
        std::fs::write(
            &path,
            serde_json::to_vec_pretty(&document).expect("edit JSON"),
        )
        .expect("write edit");
        path
    }

    #[test]
    fn json_bake_applies_the_edit_and_keeps_the_texture() {
        let directory = temp_dir("json");
        let base = fixture();
        let matrix = Mat4::from_translation(Vec3::new(3.0, 4.0, 5.0));
        let edit = write_edit(&directory, &base, &[(1, matrix)]);
        let target = directory.join("baked.json");

        let stats = bake_scene(&edit, &target, SceneLoadOptions::default()).expect("bake");
        assert_eq!(BakeFormat::Json, stats.format);
        assert_eq!(1, stats.edited_draws);
        assert_eq!(2, stats.draws);
        assert_eq!(1, stats.textures);
        assert!(stats.sha256.is_none());

        let loaded = load_model_scene(&target).expect("baked scene loads");
        assert_eq!(2, loaded.scene.draws.len());
        let root = loaded.scene.draws[0].model.w_axis.truncate();
        assert!(root.length() < 1.0e-4, "unedited root moved: {root:?}");
        let origin = loaded.scene.draws[1].model.w_axis.truncate();
        assert!((origin - Vec3::new(3.0, 4.0, 5.0)).length() < 1.0e-4);
        assert_eq!(1, loaded.scene.textures.len());
        assert_eq!(16, loaded.summary.texture_bytes);
        assert!(
            loaded.bounds.max[0] >= 4.0,
            "bounds follow the baked draw: {:?}",
            loaded.bounds
        );
        assert!(directory.join("textures").is_dir());

        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn ocpk_bake_round_trips_through_the_runtime() {
        let directory = temp_dir("ocpk");
        let base = fixture();
        let matrix = Mat4::from_rotation_y(0.5) * Mat4::from_scale(Vec3::splat(2.0));
        let edit = write_edit(&directory, &base, &[(0, matrix)]);
        let target = directory.join("baked.ocpk");

        let stats = bake_scene(&edit, &target, SceneLoadOptions::default()).expect("bake");
        assert_eq!(BakeFormat::Ocpk, stats.format);
        assert!(stats.sha256.is_some());
        assert!(target.exists());

        let loaded = load_model_scene(&target).expect("baked OCPK loads");
        assert_eq!(crate::model_scene::SceneSource::Ocpk, loaded.source);
        assert_eq!(2, loaded.scene.draws.len());
        assert_eq!(1, loaded.scene.textures.len());
        let loaded_json = load_model_scene(&fixture()).expect("fixture");
        assert_eq!(2, loaded_json.scene.draws.len());

        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn a_saved_edit_only_bakes_changed_draws() {
        let directory = temp_dir("saved-edit");
        let base = fixture();
        let mut loaded = load_model_scene(&base).expect("fixture");
        loaded.scene.draws[1].model = Mat4::from_translation(Vec3::new(4.0, 0.0, 0.0));
        loaded.recompute_bounds();
        let edit = directory.join("scene.scene-edit.json");
        crate::scene_edit::write(&loaded, &edit).expect("write edit");

        let target = directory.join("baked.json");
        let stats = bake_scene(&edit, &target, SceneLoadOptions::default()).expect("bake");
        assert_eq!(1, stats.edited_draws, "only the moved draw is edited");

        let raw = load_raw_model_scene(&target, SceneLoadOptions::default()).expect("raw bake");
        assert_eq!(3, raw.scene.nodes.len(), "two source nodes plus one baked");
        let root = raw
            .scene
            .nodes
            .iter()
            .find(|node| node.index == 0)
            .expect("root");
        assert_eq!(Some(0), root.mesh, "the untouched root keeps its mesh");
        assert_eq!(2, raw.scene.meshes.len(), "root mesh plus one baked copy");
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn shear_and_non_uniform_scale_are_baked_into_vertices() {
        let directory = temp_dir("shear");
        let base = fixture();
        let original = load_model_scene(&base).expect("fixture");
        let matrix = Mat4::from_translation(Vec3::new(1.0, 2.0, 3.0))
            * Mat4::from_rotation_y(0.4)
            * Mat4::from_scale(Vec3::new(2.0, 1.0, 0.5));
        let edit = write_edit(&directory, &base, &[(1, matrix)]);
        let target = directory.join("sheared.json");
        bake_scene(&edit, &target, SceneLoadOptions::default()).expect("bake");

        let baked = load_model_scene(&target).expect("baked scene");
        let draw = &baked.scene.draws[1];
        let local = original.scene.meshes[0].vertices[0].position;
        let baked_vertex = baked.scene.meshes[draw.mesh].vertices[0].position;
        let world = draw.model.transform_point3(Vec3::from_array(baked_vertex));
        let expected = matrix.transform_point3(Vec3::from_array(local));
        assert!(
            (world - expected).length() < 1.0e-4,
            "{world:?} vs {expected:?}"
        );
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn baking_an_unedited_scene_keeps_every_draw() {
        let directory = temp_dir("plain");
        let target = directory.join("plain.json");
        let stats =
            bake_scene(&fixture(), &target, SceneLoadOptions::default()).expect("plain bake");
        assert_eq!(0, stats.edited_draws);
        assert_eq!(2, stats.draws);

        let original = load_model_scene(&fixture()).expect("fixture");
        let baked = load_model_scene(&target).expect("plain bake loads");
        assert_eq!(original.scene.draws, baked.scene.draws);
        assert_eq!(original.scene.materials, baked.scene.materials);
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn baking_a_raw_skinned_glb_preserves_skins_and_clips() {
        let directory = temp_dir("skinned-glb");
        let source = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/model-scene/skinned-hero.glb");
        let target = directory.join("hero.json");
        let stats = bake_scene(&source, &target, SceneLoadOptions::default()).expect("bake glb");
        assert_eq!(0, stats.edited_draws);
        assert_eq!(1, stats.draws);

        let baked = load_raw_model_scene(&target, SceneLoadOptions::default()).expect("raw bake");
        let original = load_raw_model_scene(&source, SceneLoadOptions::default()).expect("glb");
        assert_eq!(original.scene.skins, baked.scene.skins);
        assert_eq!(original.scene.animations, baked.scene.animations);
        assert_eq!(original.scene.meshes, baked.scene.meshes);

        let runtime = load_model_scene(&target).expect("baked skinned scene loads");
        assert!(runtime.animation.is_some());
        assert_eq!(1, runtime.scene.draws.len());
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn bake_refuses_to_overwrite_the_source() {
        let directory = temp_dir("overwrite");
        let base = fixture();
        let edit = write_edit(&directory, &base, &[]);
        let error = bake_scene(&edit, &edit, SceneLoadOptions::default()).expect_err("overwrite");
        assert!(error.to_string().contains("refusing"), "{error}");
        let _ = std::fs::remove_dir_all(directory);
    }

    #[test]
    fn skinned_edits_are_rejected() {
        let directory = temp_dir("skinned");
        let base = skinned_fixture();
        let edit = write_edit(&directory, &base, &[(0, Mat4::from_translation(Vec3::X))]);
        let target = directory.join("baked.json");
        let error = bake_scene(&edit, &target, SceneLoadOptions::default()).expect_err("skinned");
        assert!(error.to_string().contains("skinned"), "{error}");
        let _ = std::fs::remove_dir_all(directory);
    }

    fn minimal_scene() -> ImportedScene {
        use oncraft_render_import::schema::{
            ImportedBounds, ImportedPrimitive, ImportedSource, ImportedTexture, PrimitiveMode,
            SourceContainer,
        };

        let geometry = ImportedGeometry {
            positions: vec![[0.0, 0.0, 0.0], [1.0, 0.0, 0.0], [0.0, 1.0, 0.0]],
            normals: Some(vec![[0.0, 0.0, 1.0]; 3]),
            tangents: None,
            uv_sets: Vec::new(),
            color_sets: Vec::new(),
            joints: None,
            weights: None,
            indices: vec![0, 1, 2],
            bounds: ImportedBounds {
                min: [0.0, 0.0, 0.0],
                max: [1.0, 1.0, 0.0],
            },
            vertex_count: 3,
            triangle_count: 1,
        };
        ImportedScene {
            format: oncraft_render_import::schema::SCENE_FORMAT.to_string(),
            version: oncraft_render_import::schema::SCENE_VERSION,
            source: ImportedSource {
                container: SourceContainer::Gltf,
                generator: None,
                copyright: None,
                extensions_used: Vec::new(),
                extensions_required: Vec::new(),
            },
            nodes: vec![
                ImportedNode {
                    index: 0,
                    name: Some("joint".to_string()),
                    parent: None,
                    translation: [0.0; 3],
                    rotation: [0.0, 0.0, 0.0, 1.0],
                    scale: [1.0; 3],
                    mesh: None,
                    skin: None,
                    camera: None,
                    light: None,
                },
                ImportedNode {
                    index: 1,
                    name: Some("child".to_string()),
                    parent: Some(0),
                    translation: [1.0, 0.0, 0.0],
                    rotation: [0.0, 0.0, 0.0, 1.0],
                    scale: [1.0; 3],
                    mesh: Some(0),
                    skin: None,
                    camera: None,
                    light: None,
                },
            ],
            meshes: vec![ImportedMesh {
                index: 0,
                name: Some("mesh".to_string()),
                primitives: vec![ImportedPrimitive {
                    index: 0,
                    source_mode: PrimitiveMode::Triangles,
                    material: None,
                    source_triangle_count: 1,
                    geometry,
                    lods: Vec::new(),
                }],
            }],
            materials: Vec::new(),
            textures: Vec::<ImportedTexture>::new(),
            skins: vec![oncraft_render_import::schema::ImportedSkin {
                index: 0,
                name: None,
                joints: vec![0],
                skeleton: None,
                inverse_bind_matrices: None,
            }],
            animations: Vec::new(),
            cameras: Vec::new(),
            lights: Vec::new(),
            stats: Default::default(),
        }
    }

    #[test]
    fn edits_below_a_skin_joint_are_rejected() {
        let scene = minimal_scene();
        let mut overrides = BTreeMap::new();
        overrides.insert(0, Mat4::from_translation(Vec3::Y));
        let error = bake_imported(&scene, &overrides).expect_err("joint hierarchy");
        assert!(error.to_string().contains("skin joint"), "{error}");

        // The same scene without the skin bakes the child into world space.
        let mut static_scene = scene;
        static_scene.skins.clear();
        let baked = bake_imported(&static_scene, &overrides)
            .expect("static bake")
            .0;
        let baked_node = baked
            .nodes
            .iter()
            .find(|node| node.name.as_deref() == Some("child-baked"))
            .expect("baked child");
        assert_eq!([0.0, 1.0, 0.0], baked_node.translation);
    }

    fn mixed_static_skinned_scene() -> ImportedScene {
        use oncraft_render_import::schema::ImportedSkin;

        let mut scene = minimal_scene();
        scene.skins = vec![ImportedSkin {
            index: 0,
            name: None,
            joints: Vec::new(),
            skeleton: None,
            inverse_bind_matrices: None,
        }];
        let root = |index, name: &str, translation: [f32; 3], skin| ImportedNode {
            index,
            name: Some(name.to_string()),
            parent: None,
            translation,
            rotation: [0.0, 0.0, 0.0, 1.0],
            scale: [1.0; 3],
            mesh: Some(0),
            skin,
            camera: None,
            light: None,
        };
        scene.nodes = vec![
            root(0, "prop", [0.0, 0.0, 0.0], None),
            root(1, "character", [2.0, 0.0, 0.0], Some(0)),
        ];
        scene
    }

    #[test]
    fn unchanged_skinned_draws_do_not_block_a_static_bake() {
        let scene = mixed_static_skinned_scene();
        let mut overrides = BTreeMap::new();
        overrides.insert(0, Mat4::from_translation(Vec3::new(5.0, 0.0, 0.0)));
        // A scene-edit document always stores every draw; this skinned draw was
        // not moved and must be ignored instead of failing the bake.
        overrides.insert(1, Mat4::from_translation(Vec3::new(2.0, 0.0, 0.0)));

        let (baked, changed) = bake_imported(&scene, &overrides).expect("mixed bake");
        assert_eq!(1, changed);
        let prop = baked
            .nodes
            .iter()
            .find(|node| node.name.as_deref() == Some("prop-baked"))
            .expect("baked prop");
        assert_eq!([5.0, 0.0, 0.0], prop.translation);
        let character = baked
            .nodes
            .iter()
            .find(|node| node.index == 1)
            .expect("character stays");
        assert_eq!(Some(0), character.skin);
        assert_eq!(Some(0), character.mesh);
        assert_eq!(2, baked.meshes.len(), "original mesh plus one baked copy");

        let mut moved = BTreeMap::new();
        moved.insert(1, Mat4::from_translation(Vec3::new(3.0, 0.0, 0.0)));
        let error = bake_imported(&scene, &moved).expect_err("moved skin");
        assert!(error.to_string().contains("skinned"), "{error}");
    }

    #[test]
    fn mirrored_edits_reverse_triangle_winding() {
        let mut scene = minimal_scene();
        scene.skins.clear();
        scene.meshes[0].primitives[0].geometry.tangents = Some(vec![[1.0, 0.0, 0.0, 1.0]; 3]);
        let mut overrides = BTreeMap::new();
        overrides.insert(0, Mat4::from_scale(Vec3::new(-1.0, 1.0, 1.0)));
        let (baked, changed) = bake_imported(&scene, &overrides).expect("mirror bake");
        assert_eq!(1, changed);

        let geometry = &baked
            .meshes
            .iter()
            .find(|mesh| mesh.index == 1)
            .expect("baked mesh")
            .primitives[0]
            .geometry;
        assert_eq!(vec![0, 2, 1], geometry.indices);
        let tangent = geometry.tangents.as_ref().expect("tangents")[0];
        assert_eq!(-1.0, tangent[3], "mirrored tangent handedness flips");
        assert!(geometry.bounds.min[0] <= -1.0 && geometry.bounds.max[0] >= 0.0);
    }

    #[test]
    fn unsafe_texture_paths_are_rejected() {
        assert!(safe_blob_path("textures/checker.rgba8").is_ok());
        for blob in [
            "../escape.rgba8",
            "/absolute.rgba8",
            "textures/../../escape",
        ] {
            assert!(safe_blob_path(blob).is_err(), "{blob}");
        }
    }
}
