//! Loading a cooked `ImportedScene` for the static model-scene runtime.
//!
//! Two source containers are accepted:
//!
//! * a plain JSON file written by `oncraft-gltf-import --out`; texture blobs
//!   resolve relative to the JSON directory;
//! * an OCPK v1 pack written with `--ocpk`; the scene entry is
//!   `scene/imported.json` and texture entries are `textures/<sha256>.<ext>`.
//!
//! The loader consumes base geometry (LOD 0), the node TRS hierarchy and the
//! full glTF PBR material (five texture slots, normal/occlusion strengths,
//! `alphaMode` and `doubleSided`). Skinned nodes are converted through
//! [`crate::model_animation::ModelAnimation`] and drawn by the GPU skinning
//! path with the same material semantics; [`LoadedModelScene::playback_scene`]
//! removes their static bind-pose copies so geometry is not drawn twice. LOD
//! data is still parsed by the importer but intentionally ignored here.

use std::collections::{BTreeMap, BTreeSet};
use std::path::{Path, PathBuf};

use glam::{Mat4, Quat, Vec3};
use oncraft_asset::AssetPack;
use oncraft_render_import::schema::{
    AlphaMode, ImportedMaterial, ImportedNode, ImportedScene, ImportedTexture, TextureFormat,
    SCENE_FORMAT, SCENE_VERSION,
};
use oncraft_wgpu_renderer::{
    ModelAlphaMode, ModelDraw, ModelFilter, ModelInstanceDraw, ModelInstanceFrame, ModelMaterial,
    ModelMesh, ModelScene, ModelTexture, ModelWrap, SkinnedFrame, SkinnedMeshHandle, Vertex,
};

use crate::model_animation::{AnimationInstance, AnimationPlayback, ModelAnimation};
use crate::render_loop::{SnapshotModelInstance, SnapshotModelInstanceFrame};
use crate::state_machine::StateMachine;

/// Entry id of the cooked scene inside an OCPK pack.
pub const SCENE_ENTRY_ID: &str = "scene/imported.json";

/// Where the scene came from, for diagnostics.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SceneSource {
    Json,
    Ocpk,
    /// Raw glTF/GLB imported in memory at load time. Convenient for previews;
    /// cooked JSON/OCPK stays the fast path.
    Glb,
    /// A versioned scene-edit document layered over a base asset.
    Edit,
}

impl SceneSource {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Json => "json",
            Self::Ocpk => "ocpk",
            Self::Glb => "glb",
            Self::Edit => "edit",
        }
    }
}

/// Error while reading or converting a scene.
#[derive(Debug)]
pub enum ModelSceneLoadError {
    Io(String),
    Pack(String),
    Json(String),
    Import(String),
    Unsupported(String),
    Invalid { what: &'static str, detail: String },
    Empty(String),
}

impl std::fmt::Display for ModelSceneLoadError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Io(detail) => write!(formatter, "model scene I/O: {detail}"),
            Self::Pack(detail) => write!(formatter, "model scene pack: {detail}"),
            Self::Json(detail) => write!(formatter, "model scene JSON: {detail}"),
            Self::Import(detail) => write!(formatter, "model scene glTF import: {detail}"),
            Self::Unsupported(detail) => write!(formatter, "unsupported model scene: {detail}"),
            Self::Invalid { what, detail } => {
                write!(formatter, "invalid model scene {what}: {detail}")
            }
            Self::Empty(detail) => {
                write!(formatter, "model scene has no drawable geometry: {detail}")
            }
        }
    }
}

impl std::error::Error for ModelSceneLoadError {}

/// Load-time switches shared by the converted and raw scene paths.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SceneLoadOptions {
    /// Reject a scene-edit document when its stored base hash does not match
    /// the base file. `false` loads it with a warning instead.
    pub verify_base_hash: bool,
}

impl Default for SceneLoadOptions {
    fn default() -> Self {
        Self {
            verify_base_hash: true,
        }
    }
}

/// Counters printed by the CLI and the native window.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct ModelSceneSummary {
    pub source_nodes: u32,
    pub mesh_nodes: u32,
    pub source_meshes: u32,
    pub primitives: u32,
    pub materials: u32,
    pub textures: u32,
    pub skins: u32,
    pub animations: u32,
    pub cameras: u32,
    pub lights: u32,
    /// Flattened draw calls (`node × primitive`).
    pub draws: u32,
    pub vertices: u64,
    pub triangles: u64,
    pub texture_bytes: u64,
    /// Nodes that carry a skin.
    pub skinned_nodes: u32,
    /// Converted skinned draws owned by the animation runtime.
    pub animated_draws: u32,
    /// Vertices and triangles uploaded through the skinning path.
    pub animated_vertices: u64,
    pub animated_triangles: u64,
    /// Source animation clips available to the runtime.
    pub animation_clips: u32,
}

/// World-space conservative bounds of the flattened scene.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ModelSceneBounds {
    pub min: [f32; 3],
    pub max: [f32; 3],
}

impl ModelSceneBounds {
    pub fn center(self) -> [f32; 3] {
        [
            (self.min[0] + self.max[0]) * 0.5,
            (self.min[1] + self.max[1]) * 0.5,
            (self.min[2] + self.max[2]) * 0.5,
        ]
    }

    pub fn radius(self) -> f32 {
        let center = self.center();
        let extent = [
            (self.max[0] - center[0]).abs(),
            (self.max[1] - center[1]).abs(),
            (self.max[2] - center[2]).abs(),
        ];
        (extent[0] * extent[0] + extent[1] * extent[1] + extent[2] * extent[2]).sqrt()
    }
}

/// Everything the window and CLI need after a successful load.
#[derive(Debug, Clone, PartialEq)]
pub struct LoadedModelScene {
    /// Full scene, including bind-pose copies of skinned nodes. This is what
    /// `--model` registrations use for static instances.
    pub scene: ModelScene,
    /// Source names aligned with `scene.materials`. The final entry is the
    /// shared default material and has no source name.
    pub material_names: Vec<Option<String>>,
    /// Source node names aligned with `scene.draws`; primitives of one node
    /// share its name.
    pub draw_names: Vec<Option<String>>,
    /// Skinned runtime, present when at least one node references a skin.
    pub animation: Option<ModelAnimation>,
    /// Indices into `scene.draws` that are owned by `animation`.
    pub skinned_draws: Vec<usize>,
    pub summary: ModelSceneSummary,
    pub bounds: ModelSceneBounds,
    pub source: SceneSource,
    /// The file that was opened: a source asset or a scene-edit document.
    pub path: PathBuf,
    /// The actual geometry asset. Equal to `path` except when `path` is a
    /// scene-edit document that references a base scene.
    pub base_path: PathBuf,
    /// Non-fatal load issues (for example an unverified base hash).
    pub warnings: Vec<String>,
}

impl LoadedModelScene {
    /// Scene for `--model-scene` playback: static draws plus skinned draws.
    ///
    /// Skinned nodes are removed from the static list because the animation
    /// runtime draws them (bind pose when the source has no clips). The
    /// returned scene keeps every mesh/material/texture so the static draw
    /// indices remain valid.
    pub fn playback_scene(&self) -> ModelScene {
        let mut scene = self.scene.clone();
        if self.animation.is_some() {
            remove_draws(&mut scene, &self.skinned_draws);
        }
        scene
    }

    /// Recompute the framing bounds from the current draw transforms. Static
    /// bind-pose copies of skinned draws are excluded; the skinned bind pose
    /// contributes its own conservative box. Scene-edit documents call this
    /// after applying saved transforms.
    pub(crate) fn recompute_bounds(&mut self) {
        let mut bounds = if self.skinned_draws.len() == self.scene.draws.len() {
            ModelSceneBounds {
                min: [f32::INFINITY; 3],
                max: [f32::NEG_INFINITY; 3],
            }
        } else {
            scene_bounds_without(&self.scene, &self.skinned_draws)
        };
        if let Some((min, max)) = self
            .animation
            .as_ref()
            .and_then(ModelAnimation::bind_pose_bounds)
        {
            union_bounds(&mut bounds, min, max);
        }
        if !bounds.min.iter().all(|value| value.is_finite()) {
            bounds = ModelSceneBounds {
                min: [0.0; 3],
                max: [0.0; 3],
            };
        }
        self.bounds = bounds;
    }
}

fn remove_draws(scene: &mut ModelScene, remove: &[usize]) {
    if remove.is_empty() {
        return;
    }
    let remove: BTreeSet<usize> = remove.iter().copied().collect();
    let mut index = 0usize;
    scene.draws.retain(|_| {
        let keep = !remove.contains(&index);
        index += 1;
        keep
    });
}

/// Maximum length of a registered model id (`--model <id>=<path>`).
pub const MAX_MODEL_ID_LEN: usize = 64;

/// One `--model <id>=<path>` registration.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NamedModelSpec {
    pub id: String,
    pub path: PathBuf,
}

impl NamedModelSpec {
    /// Parse and validate a `--model` value. The id is stable and restricted
    /// to portable characters because it is the snapshot wire name.
    pub fn parse(value: &str) -> Result<Self, ModelSceneLoadError> {
        let (id, path) = value
            .split_once('=')
            .ok_or_else(|| ModelSceneLoadError::Invalid {
                what: "model spec",
                detail: format!("expected <id>=<path>, got '{value}'"),
            })?;
        let id = id.trim();
        let path = path.trim();
        if id.is_empty() {
            return Err(ModelSceneLoadError::Invalid {
                what: "model spec",
                detail: "model id is empty".to_string(),
            });
        }
        if id.len() > MAX_MODEL_ID_LEN {
            return Err(ModelSceneLoadError::Invalid {
                what: "model spec",
                detail: format!("model id is longer than {MAX_MODEL_ID_LEN} bytes"),
            });
        }
        if !id
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'_' | b'-' | b'.' | b':'))
        {
            return Err(ModelSceneLoadError::Invalid {
                what: "model spec",
                detail: format!(
                    "model id '{id}' may only contain ASCII letters, digits, '_', '-', '.' and ':'"
                ),
            });
        }
        if path.is_empty() {
            return Err(ModelSceneLoadError::Invalid {
                what: "model spec",
                detail: format!("model '{id}' has an empty path"),
            });
        }
        Ok(Self {
            id: id.to_string(),
            path: PathBuf::from(path),
        })
    }
}

/// Drop instances that are drawn by the skinning path. Without this a skinned
/// named model would appear twice: bind pose as a static instance and posed as
/// a skinned frame.
pub fn without_skinned_instances(
    frame: Option<ModelInstanceFrame>,
    models: &[LoadedNamedModel],
) -> Option<ModelInstanceFrame> {
    let animated: BTreeSet<&str> = models
        .iter()
        .filter(|model| model.loaded.animation.is_some())
        .map(|model| model.id.as_str())
        .collect();
    if animated.is_empty() {
        return frame;
    }
    let mut frame = frame?;
    frame
        .instances
        .retain(|draw| !animated.contains(draw.model_id.as_str()));
    (!frame.instances.is_empty()).then_some(frame)
}

/// A named model loaded from JSON or OCPK, ready for GPU registration.
#[derive(Debug, Clone, PartialEq)]
pub struct LoadedNamedModel {
    pub id: String,
    pub loaded: LoadedModelScene,
}

/// Load every `--model` registration in argument order and reject duplicate
/// ids before any GPU work happens.
pub fn load_named_models(
    specs: &[NamedModelSpec],
) -> Result<Vec<LoadedNamedModel>, ModelSceneLoadError> {
    let mut seen = BTreeSet::new();
    let mut loaded = Vec::with_capacity(specs.len());
    for spec in specs {
        if !seen.insert(spec.id.clone()) {
            return Err(ModelSceneLoadError::Invalid {
                what: "model spec",
                detail: format!("duplicate model id '{}'", spec.id),
            });
        }
        loaded.push(LoadedNamedModel {
            id: spec.id.clone(),
            loaded: load_model_scene(&spec.path)?,
        });
    }
    Ok(loaded)
}

/// `--attach <BONE>=<FILE>`: attach an imported model to a named skeleton
/// node of the `--model-scene` asset.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BoneAttachmentSpec {
    pub bone: String,
    pub path: PathBuf,
}

impl BoneAttachmentSpec {
    pub fn parse(value: &str) -> Result<Self, ModelSceneLoadError> {
        let (bone, path) = value
            .split_once('=')
            .ok_or_else(|| ModelSceneLoadError::Invalid {
                what: "attachment spec",
                detail: format!("expected <bone>=<path>, got '{value}'"),
            })?;
        let bone = bone.trim();
        let path = path.trim();
        if bone.is_empty() {
            return Err(ModelSceneLoadError::Invalid {
                what: "attachment spec",
                detail: "bone name is empty".to_string(),
            });
        }
        if path.is_empty() {
            return Err(ModelSceneLoadError::Invalid {
                what: "attachment spec",
                detail: format!("bone '{bone}' has an empty path"),
            });
        }
        Ok(Self {
            bone: bone.to_string(),
            path: PathBuf::from(path),
        })
    }
}

/// A loaded `--attach` entry with its skeleton slot resolved.
#[derive(Debug, Clone, PartialEq)]
pub struct LoadedBoneAttachment {
    /// Source node name from the scene skeleton.
    pub bone: String,
    /// Node slot in [`ModelAnimation::world_matrices`].
    pub node: usize,
    /// The attached model, registered under a generated `attach:N` id.
    pub model: LoadedNamedModel,
}

/// Load and validate every `--attach` entry against the scene skeleton.
///
/// Unknown bones and duplicate targets fail before GPU registration, with the
/// available node names in the message. Attachments need a scene with skins
/// (or at least named nodes), because otherwise there is no skeleton to attach
/// to.
pub fn load_bone_attachments(
    specs: &[BoneAttachmentSpec],
    animation: Option<&ModelAnimation>,
) -> Result<Vec<LoadedBoneAttachment>, ModelSceneLoadError> {
    if specs.is_empty() {
        return Ok(Vec::new());
    }
    let animation = animation.ok_or_else(|| ModelSceneLoadError::Invalid {
        what: "attachment",
        detail: "--attach needs a --model-scene with skins or named nodes".to_string(),
    })?;
    let available: Vec<&str> = animation.node_names().flatten().collect();
    let mut seen = BTreeSet::new();
    let mut loaded = Vec::with_capacity(specs.len());
    for (index, spec) in specs.iter().enumerate() {
        if !seen.insert(spec.bone.clone()) {
            return Err(ModelSceneLoadError::Invalid {
                what: "attachment",
                detail: format!("duplicate attachment for bone '{}'", spec.bone),
            });
        }
        let node =
            animation
                .node_index(&spec.bone)
                .ok_or_else(|| ModelSceneLoadError::Invalid {
                    what: "attachment",
                    detail: format!(
                        "bone '{}' is not present; available nodes: {}",
                        spec.bone,
                        if available.is_empty() {
                            "(none)".to_string()
                        } else {
                            available.join(", ")
                        }
                    ),
                })?;
        let id = format!("attach:{index}");
        loaded.push(LoadedBoneAttachment {
            bone: spec.bone.clone(),
            node,
            model: LoadedNamedModel {
                id,
                loaded: load_model_scene(&spec.path)?,
            },
        });
    }
    Ok(loaded)
}

/// Per-frame attachment instances in the model-scene window.
///
/// The returned matrices are world-space bone transforms. The model-scene
/// renderer applies the active camera's scene translation itself, so the same
/// instances work with both a world-space orbit view and a camera-relative
/// custom frame.
pub fn attachment_frame(
    animation: &ModelAnimation,
    playback: &AnimationPlayback,
    attachments: &[LoadedBoneAttachment],
) -> Option<ModelInstanceFrame> {
    if attachments.is_empty() {
        return None;
    }
    let worlds = playback.world_matrices(animation);
    attachment_frame_from_worlds(&worlds, attachments)
}

/// Attachment instances placed from an explicit shared sample (for example a
/// state-machine output). `looping` matches how the sample is skinned.
pub fn attachment_frame_with_sample(
    animation: &ModelAnimation,
    sample: oncraft_client_core::animation::AnimationSample,
    looping: bool,
    attachments: &[LoadedBoneAttachment],
) -> Option<ModelInstanceFrame> {
    if attachments.is_empty() {
        return None;
    }
    let worlds = animation.world_pose_for_sample(&sample, looping);
    attachment_frame_from_worlds(&worlds, attachments)
}

fn attachment_frame_from_worlds(
    worlds: &[Mat4],
    attachments: &[LoadedBoneAttachment],
) -> Option<ModelInstanceFrame> {
    let mut instances = Vec::with_capacity(attachments.len());
    for attachment in attachments {
        let Some(world) = worlds.get(attachment.node) else {
            continue;
        };
        instances.push(ModelInstanceDraw::new(
            format!("{}:{}", attachment.model.id, attachment.bone),
            attachment.model.id.clone(),
            *world,
        ));
    }
    (!instances.is_empty()).then(|| ModelInstanceFrame::with_instances(instances))
}

/// Combine any number of skinning frames into one, rebasing mesh handles.
///
/// Mesh handles are frame-local, so every subsequent frame's handles shift by
/// the number of meshes already in the accumulator. Input order is preserved,
/// which keeps draw ids and the motion-vector history deterministic.
pub fn merge_skinned_frames(
    frames: impl IntoIterator<Item = Option<SkinnedFrame>>,
) -> Option<SkinnedFrame> {
    let mut merged: Option<SkinnedFrame> = None;
    for mut frame in frames.into_iter().flatten() {
        match &mut merged {
            None => merged = Some(frame),
            Some(base) => {
                let offset = base.meshes.len() as u32;
                for draw in &mut frame.draws {
                    draw.mesh = SkinnedMeshHandle::new(draw.mesh.index() + offset);
                }
                base.meshes.append(&mut frame.meshes);
                base.draws.append(&mut frame.draws);
                base.shadows &= frame.shadows;
            }
        }
    }
    merged.filter(|frame| !frame.draws.is_empty())
}

/// Skinning frame for every snapshot instance of a registered model with
/// clips.
///
/// Every instance shares the model's clip clock but keeps its own transform
/// and tint. Models without skins stay on the static `modelInstances` path and
/// produce no frame. Instances of models not in `models` are ignored.
pub fn animated_instances_frame(
    models: &[LoadedNamedModel],
    playbacks: &BTreeMap<String, AnimationPlayback>,
    instances: Option<&ModelInstanceFrame>,
) -> Option<SkinnedFrame> {
    let instances = instances?;
    let mut frames = Vec::new();
    for model in models {
        let Some(animation) = model.loaded.animation.as_ref() else {
            continue;
        };
        let Some(playback) = playbacks.get(&model.id) else {
            continue;
        };
        let draws: Vec<AnimationInstance> = instances
            .instances
            .iter()
            .filter(|draw| draw.model_id == model.id)
            .map(|draw| AnimationInstance {
                model: draw.model,
                tint: draw.tint,
                emissive: draw.emissive,
                ..AnimationInstance::new(draw.model)
            })
            .collect();
        if draws.is_empty() {
            continue;
        }
        frames.push(Some(playback.frame_for_instances(animation, &draws)));
    }
    merge_skinned_frames(frames)
}

/// Skinning frame for snapshot instances of named skinned models, honoring
/// additive per-instance clip/phase/crossfade fields and animated bone
/// attachments.
///
/// Each instance independently resolves its sample (falling back to the
/// model's shared playback when `clip` is absent). Attachments are placed at
/// `parent_instance_world * bone_world * local_offset`, sample the child
/// model's own clip fields (or its shared playback), and receive stable draw
/// ids derived from the parent instance id, bone name, attachment index and
/// child draw id. Unknown models/bones and non-finite clip fields are logged
/// and skipped without failing the frame.
pub fn animated_snapshot_instances_frame(
    models: &[LoadedNamedModel],
    playbacks: &BTreeMap<String, AnimationPlayback>,
    instances: Option<&SnapshotModelInstanceFrame>,
) -> Option<SkinnedFrame> {
    animated_snapshot_instances_frame_with_state_machines(
        models,
        playbacks,
        &BTreeMap::new(),
        instances,
    )
}

/// Like [`animated_snapshot_instances_frame`], but named models with a loaded
/// state machine use its current sample for instances that do not carry their
/// own per-instance clip fields. State-machine times are already resolved, so
/// their shared sample is skinned with `looping = false`; explicit
/// per-instance clips keep the playback's looping flag.
pub fn animated_snapshot_instances_frame_with_state_machines(
    models: &[LoadedNamedModel],
    playbacks: &BTreeMap<String, AnimationPlayback>,
    state_machines: &BTreeMap<String, StateMachine>,
    instances: Option<&SnapshotModelInstanceFrame>,
) -> Option<SkinnedFrame> {
    let instances = instances?;
    let mut frames = Vec::new();
    let mut attachment_instances: Vec<(String, Vec<AnimationInstance>)> = Vec::new();
    for model in models {
        let Some(animation) = model.loaded.animation.as_ref() else {
            continue;
        };
        let Some(playback) = playbacks.get(&model.id) else {
            continue;
        };
        let matching: Vec<&SnapshotModelInstance> = instances
            .instances
            .iter()
            .filter(|instance| instance.draw.model_id == model.id)
            .collect();
        if matching.is_empty() {
            continue;
        }
        let state_machine = state_machines.get(&model.id);
        let shared = match state_machine {
            Some(machine) => machine.sample(),
            None => playback.sample(),
        };
        let shared_looping = state_machine.is_none() && playback.looping;
        let mut valid_instances = Vec::with_capacity(matching.len());
        let mut valid_parents = Vec::with_capacity(matching.len());
        for snapshot in matching {
            let mut instance = AnimationInstance::new(snapshot.draw.model);
            instance.tint = snapshot.draw.tint;
            instance.emissive = snapshot.draw.emissive;
            instance.id = Some(snapshot.draw.id.clone());
            instance.clip = snapshot.clip.clone();
            instance.clip_time = snapshot.clip_time;
            instance.next_clip = snapshot.next_clip.clone();
            instance.next_clip_time = snapshot.next_clip_time;
            instance.blend_weight = snapshot.blend_weight;
            let sample =
                match animation.resolve_instance_sample(&instance, shared, playback.looping) {
                    Ok(sample) => sample,
                    Err(error) => {
                        eprintln!("model instance '{}' skipped: {error}", snapshot.draw.id);
                        continue;
                    }
                };
            let instance_looping = if instance.clip.is_some() {
                playback.looping
            } else {
                shared_looping
            };
            valid_instances.push(instance);
            valid_parents.push((snapshot, sample, instance_looping));
        }
        if valid_instances.is_empty() {
            continue;
        }
        frames.push(Some(playback.frame_for_instances_with_sample(
            animation,
            shared,
            shared_looping,
            &valid_instances,
        )));
        for (snapshot, sample, parent_looping) in valid_parents {
            if snapshot.attachments.is_empty() {
                continue;
            }
            let parent_world = animation.world_pose_for_sample(&sample, parent_looping);
            for (attachment_index, attachment) in snapshot.attachments.iter().enumerate() {
                let Some(child_model) = models.iter().find(|model| model.id == attachment.model_id)
                else {
                    eprintln!(
                        "bone attachment '{}' on instance '{}' skipped: unknown model '{}'",
                        attachment.bone, snapshot.draw.id, attachment.model_id
                    );
                    continue;
                };
                if child_model.loaded.animation.is_none() {
                    eprintln!(
                        "bone attachment '{}' on instance '{}' skipped: model '{}' has no skinned animation",
                        attachment.bone, snapshot.draw.id, attachment.model_id
                    );
                    continue;
                }
                if !playbacks.contains_key(&child_model.id) {
                    eprintln!(
                        "bone attachment '{}' on instance '{}' skipped: model '{}' has no playback",
                        attachment.bone, snapshot.draw.id, attachment.model_id
                    );
                    continue;
                }
                let Some(bone_node) = animation.node_index(&attachment.bone) else {
                    eprintln!(
                        "bone attachment '{}' on instance '{}' skipped: bone is not present in model '{}'",
                        attachment.bone, snapshot.draw.id, model.id
                    );
                    continue;
                };
                let Some(bone_world) = parent_world.get(bone_node).copied() else {
                    continue;
                };
                let child_world = snapshot.draw.model * bone_world * attachment.local_offset();
                let child_instance_id = format!(
                    "{}:{}:{}",
                    snapshot.draw.id, attachment.bone, attachment_index
                );
                let mut child = AnimationInstance::new(child_world);
                child.id = Some(child_instance_id);
                child.clip = attachment.clip.clone();
                child.clip_time = attachment.clip_time;
                child.next_clip = attachment.next_clip.clone();
                child.next_clip_time = attachment.next_clip_time;
                child.blend_weight = attachment.blend_weight;
                let list = match attachment_instances
                    .iter_mut()
                    .find(|(model_id, _)| model_id == &child_model.id)
                {
                    Some((_, list)) => list,
                    None => {
                        attachment_instances.push((child_model.id.clone(), Vec::new()));
                        &mut attachment_instances
                            .last_mut()
                            .expect("just pushed attachment model")
                            .1
                    }
                };
                list.push(child);
            }
        }
    }
    for (model_id, child_instances) in attachment_instances {
        let Some(model) = models.iter().find(|model| model.id == model_id) else {
            continue;
        };
        let Some(animation) = model.loaded.animation.as_ref() else {
            continue;
        };
        let Some(playback) = playbacks.get(&model_id) else {
            continue;
        };
        let state_machine = state_machines.get(&model_id);
        let shared = match state_machine {
            Some(machine) => machine.sample(),
            None => playback.sample(),
        };
        let shared_looping = state_machine.is_none() && playback.looping;
        frames.push(Some(playback.frame_for_instances_with_sample(
            animation,
            shared,
            shared_looping,
            &child_instances,
        )));
    }
    merge_skinned_frames(frames)
}

/// Maximum number of nested `oncraft.scene-edit` documents.
const MAX_SCENE_EDIT_DEPTH: u32 = 8;

/// The source `ImportedScene` plus its texture payloads, before runtime
/// conversion. The bake path uses it to preserve skins, animations and
/// material data that [`LoadedModelScene`] intentionally does not retain.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct RawModelScene {
    pub scene: ImportedScene,
    pub textures: BTreeMap<u32, Vec<u8>>,
    /// Draw-index world matrices layered over the base asset by edits.
    pub overrides: BTreeMap<usize, Mat4>,
    pub source: SceneSource,
    pub path: PathBuf,
    pub base_path: PathBuf,
    pub warnings: Vec<String>,
}

/// One flattened mesh node in `ImportedScene` draw order.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct DrawTarget {
    pub node_slot: usize,
    pub primitive_slot: usize,
}

/// Flatten mesh nodes into the same draw order [`build_scene`] uses: source
/// node order, then primitive order. Skinned and static draws share the list;
/// callers decide which ones they may edit.
pub(crate) fn draw_targets(scene: &ImportedScene) -> Vec<DrawTarget> {
    let mut targets = Vec::new();
    for (node_slot, node) in scene.nodes.iter().enumerate() {
        let Some(mesh_index) = node.mesh else {
            continue;
        };
        let Some(mesh) = scene.meshes.iter().find(|mesh| mesh.index == mesh_index) else {
            continue;
        };
        for primitive_slot in 0..mesh.primitives.len() {
            targets.push(DrawTarget {
                node_slot,
                primitive_slot,
            });
        }
    }
    targets
}

/// Load the raw imported scene behind `path`, including any nested edits.
pub(crate) fn load_raw_model_scene(
    path: &Path,
    options: SceneLoadOptions,
) -> Result<RawModelScene, ModelSceneLoadError> {
    load_raw_model_scene_depth(path, 0, options)
}

fn load_raw_model_scene_depth(
    path: &Path,
    depth: u32,
    options: SceneLoadOptions,
) -> Result<RawModelScene, ModelSceneLoadError> {
    if depth > MAX_SCENE_EDIT_DEPTH {
        return Err(ModelSceneLoadError::Unsupported(format!(
            "scene-edit chain is deeper than {MAX_SCENE_EDIT_DEPTH} documents at {}",
            path.display()
        )));
    }
    let bytes = std::fs::read(path)
        .map_err(|error| ModelSceneLoadError::Io(format!("{}: {error}", path.display())))?;
    let is_gltf_extension = path
        .extension()
        .and_then(|extension| extension.to_str())
        .is_some_and(|extension| extension.eq_ignore_ascii_case("gltf"));
    if bytes.starts_with(b"glTF") || is_gltf_extension {
        let base = path.parent().unwrap_or_else(|| Path::new("."));
        let result = oncraft_render_import::import_bytes(
            &bytes,
            Some(base),
            &oncraft_render_import::ImportOptions::default(),
        )
        .map_err(|error| ModelSceneLoadError::Import(format!("{}: {error}", path.display())))?;
        let textures = result
            .scene
            .textures
            .iter()
            .map(|texture| (texture.index, texture.bytes().to_vec()))
            .collect();
        Ok(RawModelScene {
            scene: result.scene,
            textures,
            overrides: BTreeMap::new(),
            source: SceneSource::Glb,
            path: path.to_path_buf(),
            base_path: path.to_path_buf(),
            warnings: Vec::new(),
        })
    } else if bytes.starts_with(b"OCPK") {
        let pack = AssetPack::parse(&bytes)
            .map_err(|error| ModelSceneLoadError::Pack(format!("{}: {error}", path.display())))?;
        let scene_bytes = pack
            .payload(SCENE_ENTRY_ID)
            .map_err(|error| ModelSceneLoadError::Pack(format!("{SCENE_ENTRY_ID}: {error}")))?;
        let scene: ImportedScene = serde_json::from_slice(scene_bytes)
            .map_err(|error| ModelSceneLoadError::Json(format!("{SCENE_ENTRY_ID}: {error}")))?;
        validate_scene_header(&scene)?;
        let mut textures = BTreeMap::new();
        for texture in &scene.textures {
            let payload = pack.payload(&texture.blob).map_err(|error| {
                ModelSceneLoadError::Pack(format!(
                    "texture '{}' ({}): {error}",
                    texture.blob, texture.index
                ))
            })?;
            textures.insert(texture.index, payload.to_vec());
        }
        Ok(RawModelScene {
            scene,
            textures,
            overrides: BTreeMap::new(),
            source: SceneSource::Ocpk,
            path: path.to_path_buf(),
            base_path: path.to_path_buf(),
            warnings: Vec::new(),
        })
    } else if crate::scene_edit::looks_like_edit(&bytes) {
        let edit = crate::scene_edit::parse(path, &bytes, options)
            .map_err(crate::scene_edit::SceneEditError::into_load_error)?;
        let mut base = load_raw_model_scene_depth(&edit.base_path, depth + 1, options)?;
        let targets = draw_targets(&base.scene);
        for (index, model) in edit.draws {
            if index >= targets.len() {
                return Err(ModelSceneLoadError::Invalid {
                    what: "scene edit",
                    detail: format!(
                        "draw {index} is outside the {} draws of {}",
                        targets.len(),
                        edit.base_path.display()
                    ),
                });
            }
            base.overrides.insert(index, model);
        }
        base.path = path.to_path_buf();
        base.base_path = edit.base_path;
        base.source = SceneSource::Edit;
        base.warnings.extend(edit.warnings);
        Ok(base)
    } else {
        let scene: ImportedScene = serde_json::from_slice(&bytes)
            .map_err(|error| ModelSceneLoadError::Json(format!("{}: {error}", path.display())))?;
        validate_scene_header(&scene)?;
        let directory = path.parent().unwrap_or_else(|| Path::new("."));
        let mut textures = BTreeMap::new();
        for texture in &scene.textures {
            let blob_path = directory.join(&texture.blob);
            let payload = std::fs::read(&blob_path).map_err(|error| {
                ModelSceneLoadError::Io(format!("{}: {error}", blob_path.display()))
            })?;
            textures.insert(texture.index, payload);
        }
        Ok(RawModelScene {
            scene,
            textures,
            overrides: BTreeMap::new(),
            source: SceneSource::Json,
            path: path.to_path_buf(),
            base_path: path.to_path_buf(),
            warnings: Vec::new(),
        })
    }
}

/// Load a scene from cooked JSON, an OCPK pack, or a raw `.gltf`/`.glb`.
///
/// Raw glTF is imported in memory with the same deterministic importer the cook
/// CLI uses. It is the quick path for previewing a friend's asset; cooking to
/// OCPK is still recommended for shipping.
pub fn load_model_scene(path: &Path) -> Result<LoadedModelScene, ModelSceneLoadError> {
    load_model_scene_with_options(path, SceneLoadOptions::default())
}

/// Load a scene with explicit hash-verification behaviour.
pub fn load_model_scene_with_options(
    path: &Path,
    options: SceneLoadOptions,
) -> Result<LoadedModelScene, ModelSceneLoadError> {
    load_model_scene_depth(path, 0, options)
}

pub(crate) fn load_model_scene_depth(
    path: &Path,
    depth: u32,
    options: SceneLoadOptions,
) -> Result<LoadedModelScene, ModelSceneLoadError> {
    if depth > MAX_SCENE_EDIT_DEPTH {
        return Err(ModelSceneLoadError::Unsupported(format!(
            "scene-edit chain is deeper than {MAX_SCENE_EDIT_DEPTH} documents at {}",
            path.display()
        )));
    }
    let bytes = std::fs::read(path)
        .map_err(|error| ModelSceneLoadError::Io(format!("{}: {error}", path.display())))?;
    let is_gltf_extension = path
        .extension()
        .and_then(|extension| extension.to_str())
        .is_some_and(|extension| extension.eq_ignore_ascii_case("gltf"));
    if bytes.starts_with(b"glTF") || is_gltf_extension {
        load_gltf(path, &bytes)
    } else if bytes.starts_with(b"OCPK") {
        load_ocpk(path, &bytes)
    } else if crate::scene_edit::looks_like_edit(&bytes) {
        crate::scene_edit::load_with_depth(path, &bytes, depth, options)
            .map_err(crate::scene_edit::SceneEditError::into_load_error)
    } else {
        load_json(path, &bytes)
    }
}

fn load_gltf(path: &Path, bytes: &[u8]) -> Result<LoadedModelScene, ModelSceneLoadError> {
    let base = path.parent().unwrap_or_else(|| Path::new("."));
    // No texture compression: the runtime uploads RGBA8 and rejects KTX2 with a
    // clear message, so requesting the optional encoder here would only add a
    // dependency and a failure mode.
    let options = oncraft_render_import::ImportOptions::default();
    let result = oncraft_render_import::import_bytes(bytes, Some(base), &options)
        .map_err(|error| ModelSceneLoadError::Import(format!("{}: {error}", path.display())))?;
    let imported = result.scene;
    let used = used_texture_indices(&imported)?;
    let mut textures = BTreeMap::new();
    for index in used {
        let texture = imported
            .textures
            .iter()
            .find(|texture| texture.index == index)
            .ok_or_else(|| ModelSceneLoadError::Invalid {
                what: "material",
                detail: format!("texture {index} is not present in the scene"),
            })?;
        let payload = texture.bytes();
        if payload.is_empty() {
            return Err(ModelSceneLoadError::Invalid {
                what: "texture",
                detail: format!("texture {index} has no payload after import"),
            });
        }
        textures.insert(index, payload.to_vec());
    }
    build_scene(path, imported, SceneSource::Glb, &textures)
}

fn load_ocpk(path: &Path, bytes: &[u8]) -> Result<LoadedModelScene, ModelSceneLoadError> {
    let pack = AssetPack::parse(bytes)
        .map_err(|error| ModelSceneLoadError::Pack(format!("{}: {error}", path.display())))?;
    let scene_bytes = pack
        .payload(SCENE_ENTRY_ID)
        .map_err(|error| ModelSceneLoadError::Pack(format!("{SCENE_ENTRY_ID}: {error}")))?;
    let imported: ImportedScene = serde_json::from_slice(scene_bytes)
        .map_err(|error| ModelSceneLoadError::Json(format!("{SCENE_ENTRY_ID}: {error}")))?;
    let used = used_texture_indices(&imported)?;
    let mut textures = BTreeMap::new();
    for index in used {
        let texture = imported
            .textures
            .iter()
            .find(|texture| texture.index == index)
            .ok_or_else(|| ModelSceneLoadError::Invalid {
                what: "material",
                detail: format!("texture {index} is not present in the scene"),
            })?;
        let payload = pack.payload(&texture.blob).map_err(|error| {
            ModelSceneLoadError::Pack(format!("texture '{}': {error}", texture.blob))
        })?;
        textures.insert(index, payload.to_vec());
    }
    build_scene(path, imported, SceneSource::Ocpk, &textures)
}

fn load_json(path: &Path, bytes: &[u8]) -> Result<LoadedModelScene, ModelSceneLoadError> {
    let imported: ImportedScene = serde_json::from_slice(bytes)
        .map_err(|error| ModelSceneLoadError::Json(format!("{}: {error}", path.display())))?;
    let directory = path.parent().unwrap_or_else(|| Path::new("."));
    let used = used_texture_indices(&imported)?;
    let mut textures = BTreeMap::new();
    for index in used {
        let texture = imported
            .textures
            .iter()
            .find(|texture| texture.index == index)
            .ok_or_else(|| ModelSceneLoadError::Invalid {
                what: "material",
                detail: format!("texture {index} is not present in the scene"),
            })?;
        let blob_path = directory.join(&texture.blob);
        let payload = std::fs::read(&blob_path).map_err(|error| {
            ModelSceneLoadError::Io(format!("{}: {error}", blob_path.display()))
        })?;
        textures.insert(index, payload);
    }
    build_scene(path, imported, SceneSource::Json, &textures)
}

/// Texture indices referenced by any material slot, sorted and unique.
fn used_texture_indices(scene: &ImportedScene) -> Result<Vec<u32>, ModelSceneLoadError> {
    let mut used: Vec<u32> = scene
        .materials
        .iter()
        .flat_map(material_texture_refs)
        .map(|reference| reference.texture)
        .collect();
    used.sort_unstable();
    used.dedup();
    for index in &used {
        let texture = scene
            .textures
            .iter()
            .find(|texture| texture.index == *index)
            .ok_or_else(|| ModelSceneLoadError::Invalid {
                what: "material",
                detail: format!("texture {index} is missing from the texture list"),
            })?;
        if texture.format != TextureFormat::Rgba8 {
            return Err(ModelSceneLoadError::Unsupported(format!(
                "texture {index} is {}, but the model-scene runtime samples RGBA8 only; \
                 re-cook with --texture-format rgba8",
                match texture.format {
                    TextureFormat::Rgba8 => "rgba8",
                    TextureFormat::Ktx2 => "ktx2",
                }
            )));
        }
    }
    Ok(used)
}

/// Every non-empty texture slot of a material in source order.
fn material_texture_refs(
    material: &ImportedMaterial,
) -> impl Iterator<Item = oncraft_render_import::schema::TextureRef> + '_ {
    [
        material.base_color_texture,
        material.metallic_roughness_texture,
        material.normal_texture,
        material.occlusion_texture,
        material.emissive_texture,
    ]
    .into_iter()
    .flatten()
}

/// Whether a referenced texture is sampled as sRGB. Base-colour and emissive
/// maps are sRGB; normal, metallic-roughness and occlusion maps are linear.
/// A texture used by both kinds follows the importer rule: normal wins.
fn texture_srgb_flags(scene: &ImportedScene) -> BTreeMap<u32, bool> {
    let mut flags: BTreeMap<u32, bool> = BTreeMap::new();
    for material in &scene.materials {
        for (reference, srgb) in [
            (material.base_color_texture, true),
            (material.emissive_texture, true),
            (material.metallic_roughness_texture, false),
            (material.normal_texture, false),
            (material.occlusion_texture, false),
        ] {
            if let Some(reference) = reference {
                flags
                    .entry(reference.texture)
                    .and_modify(|value| *value &= srgb)
                    .or_insert(srgb);
            }
        }
    }
    flags
}

fn ensure_unique(
    indices: impl IntoIterator<Item = u32>,
    what: &'static str,
) -> Result<(), ModelSceneLoadError> {
    let mut seen = BTreeSet::new();
    for index in indices {
        if !seen.insert(index) {
            return Err(ModelSceneLoadError::Invalid {
                what,
                detail: format!("duplicate {what} index {index}"),
            });
        }
    }
    Ok(())
}

fn validate_scene_header(scene: &ImportedScene) -> Result<(), ModelSceneLoadError> {
    if scene.format != SCENE_FORMAT {
        return Err(ModelSceneLoadError::Unsupported(format!(
            "format '{}', expected '{SCENE_FORMAT}'",
            scene.format
        )));
    }
    if scene.version != SCENE_VERSION {
        return Err(ModelSceneLoadError::Unsupported(format!(
            "schema version {}, expected {SCENE_VERSION}",
            scene.version
        )));
    }
    Ok(())
}

fn build_scene(
    path: &Path,
    scene: ImportedScene,
    source: SceneSource,
    texture_payloads: &BTreeMap<u32, Vec<u8>>,
) -> Result<LoadedModelScene, ModelSceneLoadError> {
    validate_scene_header(&scene)?;

    ensure_unique(scene.nodes.iter().map(|node| node.index), "node")?;
    ensure_unique(scene.meshes.iter().map(|mesh| mesh.index), "mesh")?;
    ensure_unique(
        scene.materials.iter().map(|material| material.index),
        "material",
    )?;
    ensure_unique(
        scene.textures.iter().map(|texture| texture.index),
        "texture",
    )?;
    ensure_unique(scene.skins.iter().map(|skin| skin.index), "skin")?;
    ensure_unique(
        scene.animations.iter().map(|animation| animation.index),
        "animation",
    )?;
    let mut animation =
        ModelAnimation::from_imported(&scene).map_err(|error| ModelSceneLoadError::Invalid {
            what: "animation",
            detail: error.to_string(),
        })?;
    let nodes_by_index: BTreeMap<u32, &ImportedNode> =
        scene.nodes.iter().map(|node| (node.index, node)).collect();
    let meshes_by_index: BTreeMap<u32, &oncraft_render_import::schema::ImportedMesh> =
        scene.meshes.iter().map(|mesh| (mesh.index, mesh)).collect();

    // Textures first, in source-index order so the result is deterministic.
    let srgb_flags = texture_srgb_flags(&scene);
    let mut textures = Vec::new();
    let mut texture_map: BTreeMap<u32, usize> = BTreeMap::new();
    for (index, payload) in texture_payloads {
        let imported = scene
            .textures
            .iter()
            .find(|texture| texture.index == *index)
            .ok_or_else(|| ModelSceneLoadError::Invalid {
                what: "texture",
                detail: format!("texture {index} disappeared during conversion"),
            })?;
        let srgb = srgb_flags.get(index).copied().unwrap_or(true);
        let texture = convert_texture(imported, payload, srgb)?;
        texture_map.insert(*index, textures.len());
        textures.push(texture);
    }

    // Materials, in source order, plus one shared default for primitives that
    // do not name a material.
    let default_material = ModelMaterial::default();
    let mut materials = Vec::new();
    let mut material_names = Vec::new();
    let mut material_map: BTreeMap<u32, usize> = BTreeMap::new();
    for material in &scene.materials {
        let converted = convert_material(material, &texture_map)?;
        material_map.insert(material.index, materials.len());
        materials.push(converted);
        material_names.push(material.name.clone());
    }
    let default_material_index = materials.len();
    materials.push(default_material);
    material_names.push(None);

    let mut meshes = Vec::new();
    let mut mesh_map: BTreeMap<(u32, u32), usize> = BTreeMap::new();
    let mut draws = Vec::new();
    let mut draw_names = Vec::new();
    let mut skinned_draws = Vec::new();
    let mut node_cache: BTreeMap<u32, Mat4> = BTreeMap::new();
    let mut summary = ModelSceneSummary {
        source_nodes: scene.nodes.len() as u32,
        source_meshes: scene.meshes.len() as u32,
        materials: scene.materials.len() as u32,
        textures: textures.len() as u32,
        skins: scene.skins.len() as u32,
        animations: scene.animations.len() as u32,
        cameras: scene.cameras.len() as u32,
        lights: scene.lights.len() as u32,
        animated_draws: animation.as_ref().map_or(0, ModelAnimation::draw_count) as u32,
        animated_vertices: animation.as_ref().map_or(0, ModelAnimation::vertex_count),
        animated_triangles: animation.as_ref().map_or(0, ModelAnimation::triangle_count),
        animation_clips: animation
            .as_ref()
            .map_or(0, |animation| animation.clips().len() as u32),
        ..ModelSceneSummary::default()
    };

    for node in &scene.nodes {
        let Some(mesh_index) = node.mesh else {
            continue;
        };
        let mesh =
            meshes_by_index
                .get(&mesh_index)
                .ok_or_else(|| ModelSceneLoadError::Invalid {
                    what: "node",
                    detail: format!("node {} references missing mesh {mesh_index}", node.index),
                })?;
        summary.mesh_nodes += 1;
        if node.skin.is_some() {
            summary.skinned_nodes += 1;
        }
        let world = node_world_transform(node.index, &nodes_by_index, &mut node_cache)?;
        for primitive in &mesh.primitives {
            let key = (mesh_index, primitive.index);
            let mesh_slot = match mesh_map.get(&key) {
                Some(slot) => *slot,
                None => {
                    let converted = convert_primitive(primitive)?;
                    let slot = meshes.len();
                    meshes.push(converted);
                    mesh_map.insert(key, slot);
                    slot
                }
            };
            let material = match primitive.material {
                Some(index) => {
                    *material_map
                        .get(&index)
                        .ok_or_else(|| ModelSceneLoadError::Invalid {
                            what: "primitive",
                            detail: format!(
                            "mesh {mesh_index} primitive {} references missing material {index}",
                            primitive.index
                        ),
                        })?
                }
                None => default_material_index,
            };
            if node.skin.is_some() {
                skinned_draws.push(draws.len());
            }
            draws.push(ModelDraw {
                mesh: mesh_slot,
                material,
                model: world,
            });
            draw_names.push(node.name.clone());
        }
    }

    if draws.is_empty() {
        return Err(ModelSceneLoadError::Empty(
            "the scene has no node with a mesh primitive".to_string(),
        ));
    }

    let model_scene = ModelScene {
        meshes,
        materials,
        textures,
        draws,
    };
    model_scene
        .validate()
        .map_err(|error| ModelSceneLoadError::Invalid {
            what: "geometry",
            detail: error.to_string(),
        })?;
    if let Some(animation) = animation.as_mut() {
        animation
            .sync_materials(&model_scene, &skinned_draws)
            .map_err(|error| ModelSceneLoadError::Invalid {
                what: "animation",
                detail: error.to_string(),
            })?;
    }

    summary.draws = model_scene.draws.len() as u32;
    summary.vertices = model_scene
        .meshes
        .iter()
        .map(|mesh| mesh.vertices.len() as u64)
        .sum();
    summary.triangles = model_scene
        .draws
        .iter()
        .map(|draw| model_scene.meshes[draw.mesh].triangle_count() as u64)
        .sum();
    summary.texture_bytes = model_scene
        .textures
        .iter()
        .map(|texture| texture.rgba.len() as u64)
        .sum();
    summary.primitives = model_scene.meshes.len() as u32;

    let mut loaded = LoadedModelScene {
        scene: model_scene,
        material_names,
        draw_names,
        animation,
        skinned_draws,
        summary,
        bounds: ModelSceneBounds {
            min: [0.0; 3],
            max: [0.0; 3],
        },
        source,
        path: path.to_path_buf(),
        base_path: path.to_path_buf(),
        warnings: Vec::new(),
    };
    // Frame the camera on what the playback path actually draws. Static
    // bind-pose copies of skinned nodes are excluded, and the skinned bind
    // pose contributes its own conservative bounds.
    loaded.recompute_bounds();
    Ok(loaded)
}

fn union_bounds(bounds: &mut ModelSceneBounds, min: [f32; 3], max: [f32; 3]) {
    if !min.iter().chain(max.iter()).all(|value| value.is_finite()) {
        return;
    }
    for axis in 0..3 {
        bounds.min[axis] = bounds.min[axis].min(min[axis]);
        bounds.max[axis] = bounds.max[axis].max(max[axis]);
    }
}

fn convert_texture(
    texture: &ImportedTexture,
    payload: &[u8],
    srgb: bool,
) -> Result<ModelTexture, ModelSceneLoadError> {
    if texture.format != TextureFormat::Rgba8 {
        return Err(ModelSceneLoadError::Unsupported(format!(
            "texture {} is not RGBA8",
            texture.index
        )));
    }
    let expected = u64::from(texture.width)
        .checked_mul(u64::from(texture.height))
        .and_then(|pixels| pixels.checked_mul(4))
        .ok_or_else(|| ModelSceneLoadError::Invalid {
            what: "texture",
            detail: format!("texture {} size overflows", texture.index),
        })?;
    if payload.len() as u64 != expected {
        return Err(ModelSceneLoadError::Invalid {
            what: "texture",
            detail: format!(
                "texture {} blob has {} bytes, expected {expected} for {}x{} RGBA8",
                texture.index,
                payload.len(),
                texture.width,
                texture.height
            ),
        });
    }
    Ok(ModelTexture {
        width: texture.width,
        height: texture.height,
        rgba: payload.to_vec(),
        wrap_s: wrap_mode(&texture.sampler.wrap_s, texture.index)?,
        wrap_t: wrap_mode(&texture.sampler.wrap_t, texture.index)?,
        mag_filter: filter_mode(&texture.sampler.mag_filter, texture.index)?,
        min_filter: filter_mode(&texture.sampler.min_filter, texture.index)?,
        srgb,
    })
}

fn wrap_mode(value: &str, texture: u32) -> Result<ModelWrap, ModelSceneLoadError> {
    match value.trim().to_ascii_lowercase().as_str() {
        "repeat" => Ok(ModelWrap::Repeat),
        "clamp_to_edge" | "clamp" => Ok(ModelWrap::ClampToEdge),
        "mirrored_repeat" | "mirror_repeat" => Ok(ModelWrap::MirrorRepeat),
        other => Err(ModelSceneLoadError::Unsupported(format!(
            "texture {texture} wrap mode '{other}'"
        ))),
    }
}

fn filter_mode(value: &str, texture: u32) -> Result<ModelFilter, ModelSceneLoadError> {
    let value = value.trim().to_ascii_lowercase();
    if value.contains("nearest") {
        Ok(ModelFilter::Nearest)
    } else if value.contains("linear") {
        Ok(ModelFilter::Linear)
    } else {
        Err(ModelSceneLoadError::Unsupported(format!(
            "texture {texture} filter '{value}'"
        )))
    }
}

fn convert_material(
    material: &ImportedMaterial,
    texture_map: &BTreeMap<u32, usize>,
) -> Result<ModelMaterial, ModelSceneLoadError> {
    let texture_slot = |reference: Option<oncraft_render_import::schema::TextureRef>,
                        what: &str|
     -> Result<Option<usize>, ModelSceneLoadError> {
        match reference {
            Some(reference) => texture_map
                .get(&reference.texture)
                .copied()
                .map(Some)
                .ok_or_else(|| ModelSceneLoadError::Invalid {
                    what: "material",
                    detail: format!(
                        "material {} references {what} texture {} without a loaded blob",
                        material.index, reference.texture
                    ),
                }),
            None => Ok(None),
        }
    };
    let base_color_texture = texture_slot(material.base_color_texture, "base-colour")?;
    let metallic_roughness_texture =
        texture_slot(material.metallic_roughness_texture, "metallic-roughness")?;
    let normal_texture = texture_slot(material.normal_texture, "normal")?;
    let occlusion_texture = texture_slot(material.occlusion_texture, "occlusion")?;
    let emissive_texture = texture_slot(material.emissive_texture, "emissive")?;
    let emissive_strength = material.emissive_strength.unwrap_or(1.0);
    if !emissive_strength.is_finite() {
        return Err(ModelSceneLoadError::Invalid {
            what: "material",
            detail: format!(
                "material {} has a non-finite emissive strength",
                material.index
            ),
        });
    }
    let normal_scale = material.normal_scale.unwrap_or(1.0);
    if !normal_scale.is_finite() {
        return Err(ModelSceneLoadError::Invalid {
            what: "material",
            detail: format!("material {} has a non-finite normal scale", material.index),
        });
    }
    let occlusion_strength = material.occlusion_strength.unwrap_or(1.0);
    if !occlusion_strength.is_finite() {
        return Err(ModelSceneLoadError::Invalid {
            what: "material",
            detail: format!(
                "material {} has a non-finite occlusion strength",
                material.index
            ),
        });
    }
    let alpha_cutoff = if material.alpha_mode == AlphaMode::Mask {
        material.alpha_cutoff.unwrap_or(0.5).clamp(0.0, 1.0)
    } else {
        0.0
    };
    let alpha_mode = match material.alpha_mode {
        AlphaMode::Opaque => ModelAlphaMode::Opaque,
        AlphaMode::Mask => ModelAlphaMode::Mask,
        AlphaMode::Blend => ModelAlphaMode::Blend,
    };
    Ok(ModelMaterial {
        base_color: material.base_color_factor,
        metallic: material.metallic_factor.clamp(0.0, 1.0),
        roughness: material.roughness_factor.clamp(0.04, 1.0),
        emissive: [
            material.emissive_factor[0].max(0.0) * emissive_strength,
            material.emissive_factor[1].max(0.0) * emissive_strength,
            material.emissive_factor[2].max(0.0) * emissive_strength,
        ],
        base_color_texture,
        metallic_roughness_texture,
        normal_texture,
        normal_scale,
        occlusion_texture,
        occlusion_strength: occlusion_strength.clamp(0.0, 1.0),
        emissive_texture,
        alpha_cutoff,
        alpha_mode,
        double_sided: material.double_sided,
        foliage: material.foliage,
        custom_shader: None,
    })
}

fn convert_primitive(
    primitive: &oncraft_render_import::schema::ImportedPrimitive,
) -> Result<ModelMesh, ModelSceneLoadError> {
    let geometry = &primitive.geometry;
    if geometry.positions.is_empty() {
        return Err(ModelSceneLoadError::Invalid {
            what: "primitive",
            detail: format!("primitive {} has no positions", primitive.index),
        });
    }
    if geometry.indices.is_empty() || !geometry.indices.len().is_multiple_of(3) {
        return Err(ModelSceneLoadError::Invalid {
            what: "primitive",
            detail: format!(
                "primitive {} has {} indices (must be a non-zero multiple of 3)",
                primitive.index,
                geometry.indices.len()
            ),
        });
    }
    let uv = geometry.uv_sets.first();
    if let Some(uv) = uv {
        if uv.len() != geometry.positions.len() {
            return Err(ModelSceneLoadError::Invalid {
                what: "primitive",
                detail: format!(
                    "primitive {} has {} positions but {} UVs",
                    primitive.index,
                    geometry.positions.len(),
                    uv.len()
                ),
            });
        }
    }
    if let Some(normals) = &geometry.normals {
        if normals.len() != geometry.positions.len() {
            return Err(ModelSceneLoadError::Invalid {
                what: "primitive",
                detail: format!(
                    "primitive {} has {} positions but {} normals",
                    primitive.index,
                    geometry.positions.len(),
                    normals.len()
                ),
            });
        }
    }
    for (offset, index) in geometry.indices.iter().enumerate() {
        if *index as usize >= geometry.positions.len() {
            return Err(ModelSceneLoadError::Invalid {
                what: "primitive",
                detail: format!(
                    "primitive {} index {offset} = {index} is outside {} vertices",
                    primitive.index,
                    geometry.positions.len()
                ),
            });
        }
    }

    let mut vertices: Vec<Vertex> = geometry
        .positions
        .iter()
        .enumerate()
        .map(|(index, position)| Vertex {
            position: *position,
            normal: geometry
                .normals
                .as_ref()
                .map_or([0.0, 1.0, 0.0], |normals| normals[index]),
            uv: uv.map_or([0.0, 0.0], |uv| uv[index]),
        })
        .collect();
    if geometry.normals.is_none() {
        accumulate_normals(&mut vertices, &geometry.indices);
    }
    Ok(ModelMesh {
        vertices,
        indices: geometry.indices.clone(),
    })
}

/// Flat/smoothed fallback normals when the source omits `NORMAL`.
fn accumulate_normals(vertices: &mut [Vertex], indices: &[u32]) {
    let mut sums = vec![Vec3::ZERO; vertices.len()];
    for triangle in indices.as_chunks::<3>().0 {
        let a = Vec3::from(vertices[triangle[0] as usize].position);
        let b = Vec3::from(vertices[triangle[1] as usize].position);
        let c = Vec3::from(vertices[triangle[2] as usize].position);
        let normal = (b - a).cross(c - a);
        for index in triangle {
            sums[*index as usize] += normal;
        }
    }
    for (vertex, normal) in vertices.iter_mut().zip(sums) {
        vertex.normal = normal.normalize_or_zero().to_array();
        if vertex.normal == [0.0, 0.0, 0.0] {
            vertex.normal = [0.0, 1.0, 0.0];
        }
    }
}

/// Resolve a node's world matrix through its parent chain, caching results.
fn node_world_transform(
    index: u32,
    nodes: &BTreeMap<u32, &ImportedNode>,
    cache: &mut BTreeMap<u32, Mat4>,
) -> Result<Mat4, ModelSceneLoadError> {
    if let Some(world) = cache.get(&index) {
        return Ok(*world);
    }
    let node = nodes
        .get(&index)
        .ok_or_else(|| ModelSceneLoadError::Invalid {
            what: "node",
            detail: format!("node {index} is missing"),
        })?;
    let local = local_transform(node)?;
    let world = match node.parent {
        None => local,
        Some(parent) => {
            let mut chain = vec![index];
            let mut cursor = parent;
            let mut guard = 0usize;
            while !cache.contains_key(&cursor) {
                chain.push(cursor);
                let parent_node =
                    nodes
                        .get(&cursor)
                        .ok_or_else(|| ModelSceneLoadError::Invalid {
                            what: "node",
                            detail: format!(
                                "node {} references missing parent {cursor}",
                                chain.last().copied().unwrap_or(index)
                            ),
                        })?;
                match parent_node.parent {
                    Some(next) => {
                        cursor = next;
                        guard += 1;
                        if guard > nodes.len() {
                            return Err(ModelSceneLoadError::Invalid {
                                what: "node",
                                detail: format!("parent cycle around node {index}"),
                            });
                        }
                    }
                    None => break,
                }
            }
            // `chain` runs child → ancestor; unwinding from the cached or root
            // ancestor keeps `parent_world * child_local` order.
            let mut accumulated = cache.get(&cursor).copied();
            for node_index in chain.iter().rev() {
                let node = nodes
                    .get(node_index)
                    .ok_or_else(|| ModelSceneLoadError::Invalid {
                        what: "node",
                        detail: format!("node {node_index} is missing"),
                    })?;
                let local = local_transform(node)?;
                accumulated = Some(match accumulated {
                    Some(parent) => parent * local,
                    None => local,
                });
                cache.insert(*node_index, accumulated.expect("assigned above"));
            }
            accumulated.expect("the chain always contains the requested node")
        }
    };
    cache.insert(index, world);
    Ok(world)
}

fn local_transform(node: &ImportedNode) -> Result<Mat4, ModelSceneLoadError> {
    let [tx, ty, tz] = node.translation;
    let [sx, sy, sz] = node.scale;
    if ![tx, ty, tz, sx, sy, sz]
        .iter()
        .all(|value| value.is_finite())
    {
        return Err(ModelSceneLoadError::Invalid {
            what: "node",
            detail: format!("node {} has a non-finite TRS value", node.index),
        });
    }
    let [qx, qy, qz, qw] = node.rotation;
    if ![qx, qy, qz, qw].iter().all(|value| value.is_finite()) {
        return Err(ModelSceneLoadError::Invalid {
            what: "node",
            detail: format!("node {} has a non-finite rotation", node.index),
        });
    }
    let quaternion = Quat::from_array([qx, qy, qz, qw]);
    let rotation = if quaternion.length_squared() > 1e-12 {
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

fn scene_bounds_without(scene: &ModelScene, skip: &[usize]) -> ModelSceneBounds {
    let mut min = [f32::INFINITY; 3];
    let mut max = [f32::NEG_INFINITY; 3];
    for (index, draw) in scene.draws.iter().enumerate() {
        if skip.contains(&index) {
            continue;
        }
        let (mesh_min, mesh_max) = scene.meshes[draw.mesh].bounds();
        for corner in 0..8 {
            let point = Vec3::new(
                if corner & 1 == 0 {
                    mesh_min[0]
                } else {
                    mesh_max[0]
                },
                if corner & 2 == 0 {
                    mesh_min[1]
                } else {
                    mesh_max[1]
                },
                if corner & 4 == 0 {
                    mesh_min[2]
                } else {
                    mesh_max[2]
                },
            );
            let world = draw.model.transform_point3(point);
            for axis in 0..3 {
                min[axis] = min[axis].min(world[axis]);
                max[axis] = max[axis].max(world[axis]);
            }
        }
    }
    if !min.iter().all(|value| value.is_finite()) {
        min = [0.0; 3];
        max = [0.0; 3];
    }
    ModelSceneBounds { min, max }
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_render_import::schema::{
        AnimationOutput, AnimationPath, CameraProjection, ImportStats, ImportedAnimation,
        ImportedAnimationChannel, ImportedAnimationSampler, ImportedBounds, ImportedCamera,
        ImportedGeometry, ImportedLight, ImportedMesh, ImportedPrimitive, ImportedSkin,
        ImportedSource, ImportedTexture, Interpolation, PrimitiveMode, SourceContainer,
        TextureFormat, TextureRef,
    };

    fn source() -> ImportedSource {
        ImportedSource {
            container: SourceContainer::Glb,
            generator: None,
            copyright: None,
            extensions_used: Vec::new(),
            extensions_required: Vec::new(),
        }
    }

    fn tiny_scene() -> ImportedScene {
        let positions = vec![[0.0, 0.0, 0.0], [1.0, 0.0, 0.0], [0.0, 1.0, 0.0]];
        let geometry = ImportedGeometry {
            positions: positions.clone(),
            normals: Some(vec![[0.0, 0.0, 1.0]; 3]),
            tangents: None,
            uv_sets: vec![vec![[0.0, 0.0], [1.0, 0.0], [0.0, 1.0]]],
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
        let mesh = ImportedMesh {
            index: 0,
            name: Some("tri".to_string()),
            primitives: vec![ImportedPrimitive {
                index: 0,
                source_mode: PrimitiveMode::Triangles,
                material: Some(0),
                source_triangle_count: 1,
                geometry,
                lods: Vec::new(),
            }],
        };
        let material = ImportedMaterial {
            index: 0,
            name: Some("red".to_string()),
            base_color_factor: [0.8, 0.2, 0.1, 1.0],
            metallic_factor: 0.0,
            roughness_factor: 0.5,
            emissive_factor: [0.1, 0.2, 0.3],
            emissive_strength: Some(2.0),
            alpha_mode: AlphaMode::Opaque,
            alpha_cutoff: None,
            double_sided: true,
            foliage: false,
            base_color_texture: Some(oncraft_render_import::schema::TextureRef {
                texture: 0,
                tex_coord: 0,
            }),
            metallic_roughness_texture: None,
            normal_texture: None,
            normal_scale: None,
            occlusion_texture: None,
            occlusion_strength: None,
            emissive_texture: None,
        };
        // `ImportedTexture::raw` is crate-private, so the fixture constructs
        // the texture through the same public JSON schema the CLI emits.
        let texture: ImportedTexture = serde_json::from_value(serde_json::json!({
            "index": 0,
            "name": null,
            "source_image": 0,
            "source_mime": "image/png",
            "format": "rgba8",
            "width": 2,
            "height": 2,
            "byte_length": 16,
            "sha256": "",
            "blob": "textures/checker.rgba8",
            "sampler": {
                "mag_filter": "linear",
                "min_filter": "linear_mipmap_linear",
                "wrap_s": "repeat",
                "wrap_t": "clamp_to_edge"
            }
        }))
        .expect("texture fixture JSON");
        let camera = ImportedCamera {
            index: 0,
            name: None,
            projection: CameraProjection::Perspective {
                yfov: 1.0,
                znear: 0.1,
                zfar: Some(100.0),
                aspect_ratio: None,
            },
        };
        let light = ImportedLight {
            index: 0,
            name: None,
            kind: oncraft_render_import::schema::LightKind::Directional,
            color: [1.0, 1.0, 1.0],
            intensity: 1.0,
            range: None,
            spot: None,
        };
        ImportedScene {
            format: SCENE_FORMAT.to_string(),
            version: SCENE_VERSION,
            source: source(),
            nodes: vec![
                ImportedNode {
                    index: 0,
                    name: Some("root".to_string()),
                    parent: None,
                    translation: [1.0, 2.0, 3.0],
                    rotation: [0.0, 0.0, 0.0, 1.0],
                    scale: [1.0, 1.0, 1.0],
                    mesh: None,
                    skin: None,
                    camera: None,
                    light: None,
                },
                ImportedNode {
                    index: 1,
                    name: Some("child".to_string()),
                    parent: Some(0),
                    translation: [0.0, 5.0, 0.0],
                    rotation: [0.0, 0.0, 0.0, 1.0],
                    scale: [2.0, 2.0, 2.0],
                    mesh: Some(0),
                    skin: None,
                    camera: None,
                    light: None,
                },
            ],
            meshes: vec![mesh],
            materials: vec![material],
            textures: vec![texture],
            skins: Vec::new(),
            animations: Vec::new(),
            cameras: vec![camera],
            lights: vec![light],
            stats: ImportStats::default(),
        }
    }

    fn texture_payload() -> Vec<u8> {
        vec![0u8; 16]
    }

    #[test]
    fn builds_world_transforms_from_the_parent_chain() {
        let scene = tiny_scene();
        let mut payloads = BTreeMap::new();
        payloads.insert(0u32, texture_payload());
        let loaded = build_scene(Path::new("tiny.json"), scene, SceneSource::Json, &payloads)
            .expect("tiny scene builds");
        assert_eq!(1, loaded.scene.draws.len());
        assert_eq!(1, loaded.scene.meshes.len());
        // Source material + the shared default used by unassigned primitives.
        assert_eq!(2, loaded.scene.materials.len());
        assert_eq!(1, loaded.scene.textures.len());
        // world = parent_world * child_local; the child's local scale does not
        // scale its own translation.
        let model = loaded.scene.draws[0].model;
        assert!((model.w_axis.x - 1.0).abs() < 1e-6);
        assert!((model.w_axis.y - 7.0).abs() < 1e-6);
        assert!((model.w_axis.z - 3.0).abs() < 1e-6);
        assert_eq!(1, loaded.summary.draws);
        assert_eq!(1, loaded.summary.triangles);
        assert_eq!(2, loaded.summary.source_nodes);
    }

    #[test]
    fn skinned_nodes_move_to_the_animation_runtime() {
        let mut scene = tiny_scene();
        scene.materials[0].foliage = true;
        let geometry = &mut scene.meshes[0].primitives[0].geometry;
        geometry.joints = Some(vec![[0, 0, 0, 0]; 3]);
        geometry.weights = Some(vec![[1.0, 0.0, 0.0, 0.0]; 3]);
        scene.nodes.push(ImportedNode {
            index: 2,
            name: Some("joint".to_string()),
            parent: None,
            translation: [0.0, 0.0, 0.0],
            rotation: [0.0, 0.0, 0.0, 1.0],
            scale: [1.0, 1.0, 1.0],
            mesh: None,
            skin: None,
            camera: None,
            light: None,
        });
        scene.nodes[1].skin = Some(0);
        scene.skins.push(ImportedSkin {
            index: 0,
            name: Some("rig".to_string()),
            joints: vec![2],
            skeleton: None,
            inverse_bind_matrices: Some(vec![Mat4::IDENTITY.to_cols_array()]),
        });
        scene.animations.push(ImportedAnimation {
            index: 0,
            name: Some("slide".to_string()),
            samplers: vec![ImportedAnimationSampler {
                index: 0,
                interpolation: Interpolation::Linear,
                input: vec![0.0, 1.0],
                output: AnimationOutput::Translations(vec![[0.0, 0.0, 0.0], [1.0, 0.0, 0.0]]),
            }],
            channels: vec![ImportedAnimationChannel {
                index: 0,
                sampler: 0,
                target_node: 2,
                path: AnimationPath::Translation,
            }],
        });

        let mut payloads = BTreeMap::new();
        payloads.insert(0u32, texture_payload());
        let loaded = build_scene(
            Path::new("animated.json"),
            scene,
            SceneSource::Json,
            &payloads,
        )
        .expect("animated scene builds");
        let animation = loaded.animation.as_ref().expect("skinned runtime");
        assert_eq!(vec![0], loaded.skinned_draws);
        assert!(loaded.playback_scene().draws.is_empty());
        assert_eq!(1, loaded.summary.animated_draws);
        assert_eq!(3, loaded.summary.animated_vertices);
        assert_eq!(1, loaded.summary.animated_triangles);
        assert_eq!(1, loaded.summary.animation_clips);
        assert_eq!(1, animation.clips().len());
        assert_eq!("slide", animation.clips()[0].name);
        assert!(loaded.warnings.is_empty(), "{:?}", loaded.warnings);

        let frame = animation.frame(Some(0), 0.5, true);
        assert_eq!(1, frame.draws.len());
        assert!((frame.draws[0].bone_palette[0].w_axis.x - 0.5).abs() < 1e-6);
        let pbr = frame.draws[0]
            .pbr
            .as_ref()
            .expect("skinned draw carries the full PBR material");
        assert_eq!(Some(2), pbr.base_color_texture.as_ref().map(|t| t.width));
        assert!(pbr.metallic_roughness_texture.is_none());
        assert!(pbr.normal_texture.is_none());
        assert!(pbr.occlusion_texture.is_none());
        assert!(pbr.emissive_texture.is_none());
        assert!(pbr.double_sided);
        assert!(pbr.foliage);
        assert_eq!(ModelAlphaMode::Opaque, pbr.alpha_mode);
        assert_eq!(frame.draws[0].material.base_color, [0.8, 0.2, 0.1, 1.0]);
        assert_eq!(frame.draws[0].material.emissive, [0.2, 0.4, 0.6]);
        // Camera framing covers the bind pose even though the static scene no
        // longer owns the skinned draw.
        assert!((loaded.bounds.min[0] - 0.0).abs() < 1e-6);
        assert!((loaded.bounds.max[0] - 1.0).abs() < 1e-6);
    }

    #[test]
    fn skinned_primitive_without_weights_is_rejected() {
        let mut scene = tiny_scene();
        scene.nodes[1].skin = Some(0);
        scene.skins.push(ImportedSkin {
            index: 0,
            name: None,
            joints: vec![0],
            skeleton: None,
            inverse_bind_matrices: Some(vec![Mat4::IDENTITY.to_cols_array()]),
        });
        let mut payloads = BTreeMap::new();
        payloads.insert(0u32, texture_payload());
        let error = build_scene(
            Path::new("bad-skin.json"),
            scene,
            SceneSource::Json,
            &payloads,
        )
        .expect_err("skinned primitive without JOINTS_0/WEIGHTS_0 must fail");
        assert!(error.to_string().contains("JOINTS_0"), "{error}");
    }

    #[test]
    fn texture_payload_size_is_checked() {
        let scene = tiny_scene();
        let mut payloads = BTreeMap::new();
        payloads.insert(0u32, vec![0u8; 8]);
        let error = build_scene(Path::new("tiny.json"), scene, SceneSource::Json, &payloads)
            .expect_err("short texture must fail");
        assert!(error.to_string().contains("expected 16"), "{error}");
    }

    #[test]
    fn ktx2_textures_are_reported_before_conversion() {
        let mut scene = tiny_scene();
        scene.textures[0].format = TextureFormat::Ktx2;
        let error = used_texture_indices(&scene).expect_err("ktx2 must be rejected");
        assert!(error.to_string().contains("rgba8"), "{error}");
    }

    fn texture_with_index(index: u32) -> ImportedTexture {
        serde_json::from_value(serde_json::json!({
            "index": index,
            "name": null,
            "source_image": index,
            "source_mime": "image/png",
            "format": "rgba8",
            "width": 2,
            "height": 2,
            "byte_length": 16,
            "sha256": "",
            "blob": format!("textures/{index}.rgba8"),
            "sampler": {
                "mag_filter": "linear",
                "min_filter": "linear_mipmap_linear",
                "wrap_s": "repeat",
                "wrap_t": "clamp_to_edge"
            }
        }))
        .expect("texture fixture JSON")
    }

    #[test]
    fn converts_all_material_texture_slots_and_strengths() {
        let mut scene = tiny_scene();
        scene.textures = (0u32..5).map(texture_with_index).collect();
        let material = &mut scene.materials[0];
        material.base_color_texture = Some(oncraft_render_import::schema::TextureRef {
            texture: 0,
            tex_coord: 0,
        });
        material.normal_texture = Some(oncraft_render_import::schema::TextureRef {
            texture: 1,
            tex_coord: 0,
        });
        material.metallic_roughness_texture = Some(oncraft_render_import::schema::TextureRef {
            texture: 2,
            tex_coord: 0,
        });
        material.occlusion_texture = Some(oncraft_render_import::schema::TextureRef {
            texture: 3,
            tex_coord: 0,
        });
        material.emissive_texture = Some(oncraft_render_import::schema::TextureRef {
            texture: 4,
            tex_coord: 0,
        });
        material.normal_scale = Some(0.5);
        material.occlusion_strength = Some(0.25);
        material.double_sided = true;
        material.emissive_strength = Some(2.0);
        let payloads: BTreeMap<u32, Vec<u8>> =
            (0u32..5).map(|index| (index, texture_payload())).collect();
        let loaded = build_scene(
            Path::new("materials.json"),
            scene,
            SceneSource::Json,
            &payloads,
        )
        .expect("material scene builds");
        assert_eq!(5, loaded.scene.textures.len());
        let srgb: Vec<bool> = loaded
            .scene
            .textures
            .iter()
            .map(|texture| texture.srgb)
            .collect();
        // Base colour and emissive are sRGB; normal, metallic-roughness and
        // occlusion are linear.
        assert_eq!(vec![true, false, false, false, true], srgb);
        let material = &loaded.scene.materials[0];
        assert_eq!(Some(0), material.base_color_texture);
        assert_eq!(Some(2), material.metallic_roughness_texture);
        assert_eq!(Some(1), material.normal_texture);
        assert_eq!(Some(3), material.occlusion_texture);
        assert_eq!(Some(4), material.emissive_texture);
        assert_eq!(0.5, material.normal_scale);
        assert_eq!(0.25, material.occlusion_strength);
        assert!(material.double_sided);
        assert!((material.emissive[0] - 0.2).abs() < 1e-6);
        assert!((material.emissive[1] - 0.4).abs() < 1e-6);
        assert!((material.emissive[2] - 0.6).abs() < 1e-6);
    }

    #[test]
    fn texture_shared_between_srgb_and_linear_slots_is_uploaded_linear() {
        let mut scene = tiny_scene();
        scene.materials[0].normal_texture = Some(TextureRef {
            texture: 0,
            tex_coord: 0,
        });
        let mut payloads = BTreeMap::new();
        payloads.insert(0u32, texture_payload());
        let loaded = build_scene(
            Path::new("shared-texture.json"),
            scene,
            SceneSource::Json,
            &payloads,
        )
        .expect("shared texture scene builds");
        assert!(!loaded.scene.textures[0].srgb);
    }

    #[test]
    fn material_texture_without_blob_and_non_finite_strengths_are_rejected() {
        let mut scene = tiny_scene();
        scene.textures.push(texture_with_index(1));
        scene.materials[0].normal_texture = Some(TextureRef {
            texture: 1,
            tex_coord: 0,
        });
        let mut payloads = BTreeMap::new();
        payloads.insert(0u32, texture_payload());
        let error = build_scene(
            Path::new("missing-blob.json"),
            scene,
            SceneSource::Json,
            &payloads,
        )
        .expect_err("texture without a blob must fail");
        assert!(
            error.to_string().contains("without a loaded blob"),
            "{error}"
        );

        let mut scene = tiny_scene();
        scene.materials[0].base_color_texture = None;
        scene.materials[0].normal_scale = Some(f32::NAN);
        let error = convert_material(&scene.materials[0], &BTreeMap::new())
            .expect_err("non-finite normal scale must fail");
        assert!(
            error.to_string().contains("non-finite normal scale"),
            "{error}"
        );
        scene.materials[0].normal_scale = None;
        scene.materials[0].occlusion_strength = Some(f32::INFINITY);
        let error = convert_material(&scene.materials[0], &BTreeMap::new())
            .expect_err("non-finite occlusion strength must fail");
        assert!(
            error.to_string().contains("non-finite occlusion strength"),
            "{error}"
        );
    }

    #[test]
    fn foliage_flag_survives_static_material_conversion() {
        let mut scene = tiny_scene();
        scene.materials[0].base_color_texture = None;
        scene.materials[0].foliage = true;
        scene.materials[0].double_sided = true;
        let material = convert_material(&scene.materials[0], &BTreeMap::new())
            .expect("foliage material converts");
        assert!(material.foliage);
        assert!(material.double_sided);

        let mut foliage_only = scene.materials[0].clone();
        foliage_only.double_sided = false;
        let material = convert_material(&foliage_only, &BTreeMap::new())
            .expect("foliage-only material converts");
        assert!(material.foliage);
    }

    #[test]
    fn a_parent_cycle_is_rejected() {
        let mut scene = tiny_scene();
        scene.nodes[0].parent = Some(1);
        scene.nodes[0].mesh = Some(0);
        let mut payloads = BTreeMap::new();
        payloads.insert(0u32, texture_payload());
        let error = build_scene(Path::new("tiny.json"), scene, SceneSource::Json, &payloads)
            .expect_err("cycle must fail");
        assert!(error.to_string().contains("cycle"), "{error}");
    }

    #[test]
    fn duplicate_node_indices_are_rejected() {
        let mut scene = tiny_scene();
        let mut duplicate = scene.nodes[1].clone();
        duplicate.index = scene.nodes[0].index;
        scene.nodes.push(duplicate);
        let mut payloads = BTreeMap::new();
        payloads.insert(0u32, texture_payload());
        let error = build_scene(Path::new("tiny.json"), scene, SceneSource::Json, &payloads)
            .expect_err("duplicate node must fail");
        assert!(error.to_string().contains("duplicate node"), "{error}");
    }

    #[test]
    fn missing_mesh_is_rejected() {
        let mut scene = tiny_scene();
        scene.nodes[1].mesh = Some(9);
        let mut payloads = BTreeMap::new();
        payloads.insert(0u32, texture_payload());
        let error = build_scene(Path::new("tiny.json"), scene, SceneSource::Json, &payloads)
            .expect_err("missing mesh must fail");
        assert!(error.to_string().contains("missing mesh"), "{error}");
    }

    #[test]
    fn named_model_spec_parses_and_validates_the_id() {
        let spec = NamedModelSpec::parse("ship-01=fixtures/ship.json").expect("spec parses");
        assert_eq!("ship-01", spec.id);
        assert_eq!(PathBuf::from("fixtures/ship.json"), spec.path);

        for bad in ["ship", "=a.json", "ships/a=a.json", "ship=", ""] {
            assert!(
                NamedModelSpec::parse(bad).is_err(),
                "{bad:?} must be rejected"
            );
        }
        let long = format!("{}=a.json", "a".repeat(MAX_MODEL_ID_LEN + 1));
        assert!(NamedModelSpec::parse(&long).is_err());
        // Paths may contain '=' after the first separator.
        let equals = NamedModelSpec::parse("ship=a=b.json").expect("first '=' splits");
        assert_eq!(PathBuf::from("a=b.json"), equals.path);
    }

    #[test]
    fn named_models_reject_duplicate_ids_and_missing_paths() {
        let fixture =
            PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/model-scene/scene.json");
        let duplicate = load_named_models(&[
            NamedModelSpec {
                id: "ship".to_string(),
                path: fixture.clone(),
            },
            NamedModelSpec {
                id: "ship".to_string(),
                path: fixture.clone(),
            },
        ])
        .expect_err("duplicate id must fail");
        assert!(
            duplicate.to_string().contains("duplicate model id"),
            "{duplicate}"
        );

        let missing = load_named_models(&[NamedModelSpec {
            id: "ship".to_string(),
            path: PathBuf::from("does/not/exist.json"),
        }])
        .expect_err("missing path must fail");
        assert!(missing.to_string().contains("I/O"), "{missing}");
    }
}
