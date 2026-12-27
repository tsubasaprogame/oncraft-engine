//! Imported glTF skinning and animation runtime.
//!
//! The cook-time importer already writes skeletons, inverse bind matrices and
//! animation samplers into the versioned `ImportedScene` JSON. This module is
//! the missing runtime half for the native client: it converts those tables
//! into validated [`SkinnedMesh`] values, evaluates clips deterministically on
//! the CPU and produces one [`SkinnedFrame`] for the existing GPU skinning
//! renderer.
//!
//! ## Scope
//!
//! * Linear, step and cubic-spline translation/rotation/scale channels.
//! * Linear blend skinning with up to four influences and 128 joints per skin,
//!   matching the renderer's limits.
//! * Bind-pose rendering when a scene has a skin but no clips.
//! * Full glTF PBR materials: base-colour, metallic-roughness, normal,
//!   occlusion and emissive textures, normal/occlusion strengths,
//!   `alphaMode=blend` and `doubleSided`, matching the static model path.
//!
//! Everything here is clock-free: callers pass the clip time. The same clip,
//! time and scene produce bit-identical palettes on every run.

use std::collections::{BTreeMap, VecDeque};
use std::sync::{Arc, Mutex};

use glam::{Mat4, Quat, Vec3};
use oncraft_client_core::animation::{AnimationPlayer, AnimationSample, ClipInfo};
use oncraft_render_import::schema::{
    AlphaMode, AnimationOutput, AnimationPath, ImportedAnimationSampler, ImportedMaterial,
    ImportedScene, Interpolation,
};
use oncraft_wgpu_renderer::{
    DirectionalLight, Material, ModelAlphaMode, ModelMaterial, ModelScene, ModelTexture,
    SkinnedDraw, SkinnedFrame, SkinnedMesh, SkinnedMeshHandle, SkinnedPbrMaterial, SkinnedVertex,
    MAX_SKIN_JOINTS,
};

/// Runtime animation data extracted from an imported scene.
#[derive(Debug, Clone, PartialEq)]
pub struct ModelAnimation {
    nodes: Vec<AnimationNode>,
    skins: Vec<AnimationSkin>,
    meshes: Vec<SkinnedMesh>,
    draws: Vec<AnimationDraw>,
    clips: Vec<AnimationClip>,
    /// Parent-before-child evaluation order, independent of source indices.
    order: Vec<usize>,
    /// Shared scene textures referenced by draw materials. Rebuilt only when
    /// the scene's texture list changes so repeated material syncs reuse the
    /// same `Arc` pointers and the renderer's GPU texture cache.
    texture_cache: Vec<Arc<ModelTexture>>,
    /// Bounded, deterministic bone-palette cache keyed by the quantized clip
    /// sample. Shared by every instance of this model.
    palette_cache: PaletteCache,
}

/// Capacity of the per-model bone-palette cache (different quantized samples).
pub const BONE_PALETTE_CACHE_CAPACITY: usize = 64;

/// Deterministic quantization of clip times in the palette cache key: one
/// millisecond ticks. The cached pose is evaluated at this quantized time so
/// the result never depends on which raw sample populated the cache first.
const PALETTE_TIME_TICKS_PER_SECOND: f64 = 1000.0;

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
struct PaletteKey {
    clip: Option<usize>,
    time_ticks: i64,
    next_clip: Option<usize>,
    next_time_ticks: i64,
    next_weight_ticks: i64,
    looping: bool,
}

#[derive(Debug, Clone)]
struct CachedPalettes {
    palettes: Vec<Vec<Mat4>>,
}

#[derive(Debug, Default)]
struct PaletteCacheState {
    entries: BTreeMap<PaletteKey, CachedPalettes>,
    /// Insertion order used for deterministic bounded eviction.
    order: VecDeque<PaletteKey>,
}

/// Interior-mutable cache wrapper. Clones start empty and equality ignores the
/// cache contents, so `ModelAnimation` keeps value semantics for scene diffs.
#[derive(Debug, Default)]
struct PaletteCache {
    state: Mutex<PaletteCacheState>,
}

impl Clone for PaletteCache {
    fn clone(&self) -> Self {
        Self::default()
    }
}

impl PartialEq for PaletteCache {
    fn eq(&self, _other: &Self) -> bool {
        true
    }
}

/// One public clip description for CLI/HUD diagnostics.
#[derive(Debug, Clone, PartialEq)]
pub struct AnimationClip {
    pub name: String,
    pub duration: f32,
    samplers: Vec<ImportedAnimationSampler>,
    channels: Vec<AnimationChannel>,
}

/// Crossfade duration used when a key or UI action switches the clip.
pub const CLIP_FADE_SECONDS: f32 = 0.18;

/// Playback state owned by the native window.
///
/// The clip clock and the crossfade live in [`oncraft_client_core::animation`];
/// this type adds the native-specific pause/speed/looping switches and turns the
/// resulting sample into a [`SkinnedFrame`].
#[derive(Debug, Clone, PartialEq)]
pub struct AnimationPlayback {
    pub paused: bool,
    pub speed: f32,
    pub looping: bool,
    player: AnimationPlayer,
}

impl AnimationPlayback {
    /// Select a startup clip. `None` chooses the first clip; `none` or
    /// `bind-pose` starts on the bind pose. A selector may be a clip name or a
    /// 0-based index.
    pub fn new(animation: &ModelAnimation, clip_name: Option<&str>) -> Result<Self, String> {
        let clips: Vec<ClipInfo> = animation
            .clips()
            .iter()
            .map(|clip| ClipInfo::new(clip.name.clone(), clip.duration))
            .collect();
        let player = match clip_name {
            Some("none") | Some("bind-pose") => AnimationPlayer::bind_pose(clips),
            Some(name) => {
                let index = animation
                    .resolve_clip(name)
                    .ok_or_else(|| format!("animation clip '{name}' is not present"))?;
                let mut player = AnimationPlayer::bind_pose(clips);
                player
                    .play_index(index)
                    .map_err(|error| format!("animation clip '{name}': {error}"))?;
                player
            }
            None if animation.clips.is_empty() => AnimationPlayer::bind_pose(clips),
            None => AnimationPlayer::new(clips),
        };
        Ok(Self {
            paused: false,
            speed: 1.0,
            looping: true,
            player,
        })
    }

    /// Active clip index; `None` renders the bind pose.
    pub fn clip(&self) -> Option<usize> {
        self.player.current_index()
    }

    pub fn time(&self) -> f32 {
        self.player.time()
    }

    pub fn is_fading(&self) -> bool {
        self.player.is_fading()
    }

    /// Clip times and crossfade weights for the current instant.
    pub fn sample(&self) -> AnimationSample {
        self.player.sample()
    }

    /// Advance by `dt` seconds. A non-looping clip clamps at its end.
    pub fn advance(&mut self, dt: f32) {
        if self.paused
            || !dt.is_finite()
            || dt <= 0.0
            || !self.speed.is_finite()
            || self.speed <= 0.0
        {
            return;
        }
        self.player.advance(dt * self.speed);
    }

    /// Cycle to the next clip with a short crossfade.
    pub fn next_clip(&mut self) {
        let _ = self.player.cycle(CLIP_FADE_SECONDS);
    }

    /// Cycle to the previous clip with a short crossfade.
    pub fn previous_clip(&mut self) {
        let _ = self.player.cycle_back(CLIP_FADE_SECONDS);
    }

    /// Restart the current clip at time zero and resume playback.
    pub fn restart(&mut self) {
        self.player.restart();
        self.paused = false;
    }

    pub fn toggle_pause(&mut self) {
        self.paused = !self.paused;
    }

    /// Toggle looping for every clip of the model.
    pub fn toggle_loop(&mut self) {
        self.looping = !self.looping;
        self.player.set_looping(self.looping);
    }

    /// Cycle the playback speed through 0.5×, 1× and 2×.
    pub fn cycle_speed(&mut self) {
        self.speed = if self.speed < 1.0 {
            1.0
        } else if self.speed < 2.0 {
            2.0
        } else {
            0.5
        };
    }

    /// Skinning frame for one instance, with crossfade applied.
    pub fn frame_with_model(&self, animation: &ModelAnimation, model: Mat4) -> SkinnedFrame {
        self.frame_for_instances(animation, &[AnimationInstance::new(model)])
    }

    /// Skinning frame for an explicit shared sample (for example a
    /// state-machine output). `shared_looping` applies to instances that use
    /// the shared sample; per-instance clip fields keep the playback's looping
    /// flag.
    pub fn frame_with_sample(
        &self,
        animation: &ModelAnimation,
        sample: AnimationSample,
        shared_looping: bool,
        model: Mat4,
    ) -> SkinnedFrame {
        self.frame_for_instances_with_sample(
            animation,
            sample,
            shared_looping,
            &[AnimationInstance::new(model)],
        )
    }

    /// Skinning frame for many instances using an explicit shared sample.
    /// Per-instance clip fields override the shared sample.
    pub fn frame_for_instances_with_sample(
        &self,
        animation: &ModelAnimation,
        sample: AnimationSample,
        shared_looping: bool,
        instances: &[AnimationInstance],
    ) -> SkinnedFrame {
        animation.frame_for_instances_blended_with_shared_looping(
            sample,
            shared_looping,
            self.looping,
            instances,
        )
    }

    /// Skinning frame for every instance of the model, with crossfade applied.
    pub fn frame_for_instances(
        &self,
        animation: &ModelAnimation,
        instances: &[AnimationInstance],
    ) -> SkinnedFrame {
        animation.frame_for_instances_blended(self.sample(), self.looping, instances)
    }

    /// Blended node world matrices for the current instant (attachments).
    pub fn world_matrices(&self, animation: &ModelAnimation) -> Vec<Mat4> {
        animation.world_pose_blended(&self.sample(), self.looping)
    }
}

/// One animated instance of a skinned model in a frame.
///
/// Snapshot `modelInstances` give every instance its own world transform and
/// tint. Per-instance animation fields are additive: when `clip` is present the
/// instance samples its own clip/phase/crossfade independently of the shared
/// playback clock; otherwise it uses the shared sample. `model` is already in
/// the frame's render space.
#[derive(Debug, Clone, PartialEq)]
pub struct AnimationInstance {
    pub model: Mat4,
    /// Linear RGBA multiplier applied to every draw's base colour.
    pub tint: [f32; 4],
    /// Linear RGB added to every draw's emissive.
    pub emissive: [f32; 3],
    /// Stable instance identity. When present, draw ids are derived from this
    /// id (`<id>:<draw-id>`) and stay stable across frame reordering. `None`
    /// keeps the legacy `<draw-id>#<instance-index>` scheme.
    pub id: Option<String>,
    /// Active clip selector (name, 0-based index, or `none`/`bind-pose`).
    /// `None` keeps the shared playback sample.
    pub clip: Option<String>,
    /// Active clip time in seconds; defaults to `0` when `clip` is set.
    pub clip_time: Option<f32>,
    /// Optional incoming crossfade clip selector.
    pub next_clip: Option<String>,
    /// Incoming crossfade clip time in seconds; defaults to `0`.
    pub next_clip_time: Option<f32>,
    /// Incoming crossfade weight in `0..1`; defaults to `0`.
    pub blend_weight: Option<f32>,
}

impl AnimationInstance {
    pub fn new(model: Mat4) -> Self {
        Self {
            model,
            tint: [1.0; 4],
            emissive: [0.0; 3],
            id: None,
            clip: None,
            clip_time: None,
            next_clip: None,
            next_clip_time: None,
            blend_weight: None,
        }
    }

    pub fn with_id(mut self, id: impl Into<String>) -> Self {
        self.id = Some(id.into());
        self
    }

    /// Set the per-instance animation fields from optional snapshot values.
    #[allow(clippy::too_many_arguments)]
    pub fn with_animation(
        mut self,
        clip: Option<String>,
        clip_time: Option<f32>,
        next_clip: Option<String>,
        next_clip_time: Option<f32>,
        blend_weight: Option<f32>,
    ) -> Self {
        self.clip = clip;
        self.clip_time = clip_time;
        self.next_clip = next_clip;
        self.next_clip_time = next_clip_time;
        self.blend_weight = blend_weight;
        self
    }
}

/// Error while converting imported skin/animation data.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AnimationLoadError {
    Invalid(String),
    Unsupported(String),
}

impl std::fmt::Display for AnimationLoadError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Invalid(detail) => write!(formatter, "{detail}"),
            Self::Unsupported(detail) => write!(formatter, "{detail}"),
        }
    }
}

impl std::error::Error for AnimationLoadError {}

#[derive(Debug, Clone, PartialEq)]
struct AnimationNode {
    name: Option<String>,
    parent: Option<usize>,
    translation: Vec3,
    rotation: Quat,
    scale: Vec3,
}

#[derive(Debug, Clone, PartialEq)]
struct AnimationSkin {
    joints: Vec<usize>,
    inverse_bind: Vec<Mat4>,
}

#[derive(Debug, Clone, PartialEq)]
struct AnimationDraw {
    mesh: usize,
    skin: usize,
    material: Material,
    pbr: SkinnedPbrMaterial,
    id: String,
}

#[derive(Debug, Clone, PartialEq)]
struct AnimationChannel {
    target: usize,
    path: AnimationPath,
    sampler: usize,
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum Sampled {
    Translation(Vec3),
    Rotation(Quat),
    Scale(Vec3),
}

impl ModelAnimation {
    /// Convert every skinned node and clip from an imported scene.
    ///
    /// Returns `None` when the scene has no node with a skin. A malformed
    /// skin, missing JOINTS_0/WEIGHTS_0 or an unsupported sampler is reported
    /// instead of silently drawing a broken mesh.
    pub fn from_imported(scene: &ImportedScene) -> Result<Option<Self>, AnimationLoadError> {
        let nodes_by_index: BTreeMap<u32, usize> = scene
            .nodes
            .iter()
            .enumerate()
            .map(|(slot, node)| (node.index, slot))
            .collect();
        if nodes_by_index.len() != scene.nodes.len() {
            return Err(AnimationLoadError::Invalid(
                "duplicate node index in imported scene".to_string(),
            ));
        }
        let skins_by_index: BTreeMap<u32, usize> = scene
            .skins
            .iter()
            .enumerate()
            .map(|(slot, skin)| (skin.index, slot))
            .collect();
        if skins_by_index.len() != scene.skins.len() {
            return Err(AnimationLoadError::Invalid(
                "duplicate skin index in imported scene".to_string(),
            ));
        }

        if !scene
            .nodes
            .iter()
            .any(|node| node.skin.is_some() && node.mesh.is_some())
        {
            return Ok(None);
        }

        let mut nodes = Vec::with_capacity(scene.nodes.len());
        for node in &scene.nodes {
            let tx = Vec3::from_array(node.translation);
            let rotation = Quat::from_array(node.rotation);
            let scale = Vec3::from_array(node.scale);
            if !tx.is_finite() || !rotation.is_finite() || !scale.is_finite() {
                return Err(AnimationLoadError::Invalid(format!(
                    "node {} has a non-finite bind transform",
                    node.index
                )));
            }
            let parent = match node.parent {
                Some(parent) => Some(*nodes_by_index.get(&parent).ok_or_else(|| {
                    AnimationLoadError::Invalid(format!(
                        "node {} references missing parent {parent}",
                        node.index
                    ))
                })?),
                None => None,
            };
            let rotation = if rotation.length_squared() > 1e-12 {
                rotation.normalize()
            } else {
                Quat::IDENTITY
            };
            nodes.push(AnimationNode {
                name: node.name.clone(),
                parent,
                translation: tx,
                rotation,
                scale,
            });
        }
        let order = evaluation_order(&nodes)?;

        let mut skins = Vec::with_capacity(scene.skins.len());
        for skin in &scene.skins {
            let joints: Vec<usize> = skin
                .joints
                .iter()
                .map(|joint| {
                    nodes_by_index.get(joint).copied().ok_or_else(|| {
                        AnimationLoadError::Invalid(format!(
                            "skin {} references missing joint node {joint}",
                            skin.index
                        ))
                    })
                })
                .collect::<Result<_, _>>()?;
            if joints.is_empty() {
                return Err(AnimationLoadError::Invalid(format!(
                    "skin {} has no joints",
                    skin.index
                )));
            }
            if joints.len() > MAX_SKIN_JOINTS {
                return Err(AnimationLoadError::Unsupported(format!(
                    "skin {} has {} joints, max {MAX_SKIN_JOINTS}",
                    skin.index,
                    joints.len()
                )));
            }
            let inverse_bind = match &skin.inverse_bind_matrices {
                Some(matrices) => {
                    if matrices.len() != joints.len() {
                        return Err(AnimationLoadError::Invalid(format!(
                            "skin {} has {} inverse bind matrices for {} joints",
                            skin.index,
                            matrices.len(),
                            joints.len()
                        )));
                    }
                    matrices
                        .iter()
                        .map(|matrix| {
                            if !matrix.iter().all(|value| value.is_finite()) {
                                return Err(AnimationLoadError::Invalid(format!(
                                    "skin {} has a non-finite inverse bind matrix",
                                    skin.index
                                )));
                            }
                            Ok(Mat4::from_cols_array(matrix))
                        })
                        .collect::<Result<Vec<_>, _>>()?
                }
                None => vec![Mat4::IDENTITY; joints.len()],
            };
            skins.push(AnimationSkin {
                joints,
                inverse_bind,
            });
        }

        let mut meshes = Vec::new();
        let mut draws = Vec::new();
        let mut mesh_slots: BTreeMap<(u32, u32, usize), usize> = BTreeMap::new();
        for node in &scene.nodes {
            let (Some(mesh_index), Some(skin_index)) = (node.mesh, node.skin) else {
                continue;
            };
            let skin_slot = *skins_by_index.get(&skin_index).ok_or_else(|| {
                AnimationLoadError::Invalid(format!(
                    "node {} references missing skin {skin_index}",
                    node.index
                ))
            })?;
            let mesh = scene
                .meshes
                .iter()
                .find(|mesh| mesh.index == mesh_index)
                .ok_or_else(|| {
                    AnimationLoadError::Invalid(format!(
                        "node {} references missing mesh {mesh_index}",
                        node.index
                    ))
                })?;
            for primitive in &mesh.primitives {
                let key = (mesh_index, primitive.index, skin_slot);
                let mesh_slot = match mesh_slots.get(&key) {
                    Some(slot) => *slot,
                    None => {
                        let converted = convert_skinned_primitive(
                            primitive,
                            skin_slot,
                            skins[skin_slot].joints.len() as u32,
                        )?;
                        let slot = meshes.len();
                        meshes.push(converted);
                        mesh_slots.insert(key, slot);
                        slot
                    }
                };
                let (material, pbr) = match primitive.material {
                    Some(index) => {
                        let imported = scene
                            .materials
                            .iter()
                            .find(|material| material.index == index)
                            .ok_or_else(|| {
                                AnimationLoadError::Invalid(format!(
                                    "mesh {mesh_index} primitive {} references missing material {index}",
                                    primitive.index
                                ))
                            })?;
                        (
                            material_from_imported(imported),
                            pbr_from_imported(imported),
                        )
                    }
                    None => (Material::default(), SkinnedPbrMaterial::default()),
                };
                let node_name = node
                    .name
                    .clone()
                    .unwrap_or_else(|| format!("node-{}", node.index));
                draws.push(AnimationDraw {
                    mesh: mesh_slot,
                    skin: skin_slot,
                    material,
                    pbr,
                    id: format!("{node_name}-{}", primitive.index),
                });
            }
        }
        if draws.is_empty() {
            return Ok(None);
        }

        let mut clips = Vec::with_capacity(scene.animations.len());
        for animation in &scene.animations {
            let mut duration = 0.0f32;
            for sampler in &animation.samplers {
                if sampler.input.is_empty() {
                    return Err(AnimationLoadError::Invalid(format!(
                        "animation {} sampler {} has no input times",
                        animation.index, sampler.index
                    )));
                }
                if !sampler.input.iter().all(|value| value.is_finite()) {
                    return Err(AnimationLoadError::Invalid(format!(
                        "animation {} sampler {} has a non-finite time",
                        animation.index, sampler.index
                    )));
                }
                if !sampler.input.windows(2).all(|pair| pair[0] < pair[1]) {
                    return Err(AnimationLoadError::Invalid(format!(
                        "animation {} sampler {} input times are not strictly increasing",
                        animation.index, sampler.index
                    )));
                }
                duration = duration.max(*sampler.input.last().expect("input is non-empty"));
            }
            let mut channels = Vec::with_capacity(animation.channels.len());
            for channel in &animation.channels {
                let sampler = animation
                    .samplers
                    .get(channel.sampler as usize)
                    .ok_or_else(|| {
                        AnimationLoadError::Invalid(format!(
                            "animation {} channel {} references missing sampler {}",
                            animation.index, channel.index, channel.sampler
                        ))
                    })?;
                let target = *nodes_by_index.get(&channel.target_node).ok_or_else(|| {
                    AnimationLoadError::Invalid(format!(
                        "animation {} channel {} targets missing node {}",
                        animation.index, channel.index, channel.target_node
                    ))
                })?;
                if channel.path == AnimationPath::Weights {
                    // Morph targets are not part of the runtime yet; the clip
                    // and its duration are still retained for the other
                    // channels.
                    continue;
                }
                validate_channel(&channel.path, sampler, animation.index, channel.index)?;
                channels.push(AnimationChannel {
                    target,
                    path: channel.path,
                    sampler: channel.sampler as usize,
                });
            }
            let name = animation
                .name
                .clone()
                .unwrap_or_else(|| format!("clip-{}", animation.index));
            clips.push(AnimationClip {
                name,
                duration,
                samplers: animation.samplers.clone(),
                channels,
            });
        }

        Ok(Some(Self {
            nodes,
            skins,
            meshes,
            draws,
            clips,
            order,
            texture_cache: Vec::new(),
            palette_cache: PaletteCache::default(),
        }))
    }

    /// Refresh every skinned draw's material from the runtime scene.
    ///
    /// `skinned_draws[i]` is the index of the `scene.draws` entry owned by
    /// `self.draws[i]`; the loader keeps them 1:1 in node/primitive order.
    /// Called once after scene conversion and again after material overrides
    /// change material entries or remap a draw. Scene texture `Arc`s are
    /// cached here so repeated syncs reuse the same pointers.
    pub(crate) fn sync_materials(
        &mut self,
        scene: &ModelScene,
        skinned_draws: &[usize],
    ) -> Result<(), AnimationLoadError> {
        if skinned_draws.len() != self.draws.len() {
            return Err(AnimationLoadError::Invalid(format!(
                "scene has {} skinned draws but the animation owns {}",
                skinned_draws.len(),
                self.draws.len()
            )));
        }
        let textures_changed = self.texture_cache.len() != scene.textures.len()
            || self
                .texture_cache
                .iter()
                .zip(&scene.textures)
                .any(|(cached, texture)| cached.as_ref() != texture);
        if textures_changed {
            self.texture_cache = scene.textures.iter().cloned().map(Arc::new).collect();
        }
        for (draw, draw_index) in self.draws.iter_mut().zip(skinned_draws) {
            let scene_draw = scene.draws.get(*draw_index).ok_or_else(|| {
                AnimationLoadError::Invalid(format!(
                    "skinned draw index {draw_index} is outside {} scene draws",
                    scene.draws.len()
                ))
            })?;
            let material = scene.materials.get(scene_draw.material).ok_or_else(|| {
                AnimationLoadError::Invalid(format!(
                    "draw {draw_index} references missing material {}",
                    scene_draw.material
                ))
            })?;
            draw.material = material_from_scene(material);
            draw.pbr = pbr_from_scene(material, &self.texture_cache);
        }
        Ok(())
    }

    pub fn clips(&self) -> &[AnimationClip] {
        &self.clips
    }

    pub fn clip_index(&self, name: &str) -> Option<usize> {
        self.clips.iter().position(|clip| clip.name == name)
    }

    /// Resolve a CLI clip selector: an exact name wins, otherwise an all-digit
    /// value is a 0-based index. `none`/`bind-pose` are handled by
    /// [`AnimationPlayback::new`].
    pub fn resolve_clip(&self, selector: &str) -> Option<usize> {
        if let Some(index) = self.clip_index(selector) {
            return Some(index);
        }
        selector
            .parse::<usize>()
            .ok()
            .filter(|index| *index < self.clips.len())
    }

    pub fn has_skins(&self) -> bool {
        !self.draws.is_empty()
    }

    pub fn draw_count(&self) -> usize {
        self.draws.len()
    }

    pub fn mesh_count(&self) -> usize {
        self.meshes.len()
    }

    pub fn vertex_count(&self) -> u64 {
        self.meshes
            .iter()
            .map(|mesh| mesh.vertices.len() as u64)
            .sum()
    }

    pub fn triangle_count(&self) -> u64 {
        self.meshes
            .iter()
            .map(|mesh| mesh.triangle_count() as u64)
            .sum()
    }

    /// Build one GPU skinning frame for the requested clip and time.
    ///
    /// `clip == None` renders the bind pose. An out-of-range clip index is
    /// treated as the bind pose, so a stale selection cannot panic a frame.
    /// The model matrix is identity because imported scene geometry already
    /// lives in scene/world space.
    pub fn frame(&self, clip: Option<usize>, time: f32, looping: bool) -> SkinnedFrame {
        self.frame_with_model(clip, time, looping, Mat4::IDENTITY)
    }

    /// Build a skinning frame with an explicit scene-to-camera model matrix.
    ///
    /// Callers using a camera-relative view pass
    /// `CameraFrame::render_model(self, ...)` here; world-space callers keep
    /// [`Self::frame`].
    pub fn frame_with_model(
        &self,
        clip: Option<usize>,
        time: f32,
        looping: bool,
        model: Mat4,
    ) -> SkinnedFrame {
        self.frame_for_instances(clip, time, looping, &[AnimationInstance::new(model)])
    }

    /// Build one skinning frame for many instances of this model.
    ///
    /// Meshes are cloned once and shared by every instance; each instance gets
    /// its own draw per source draw with a composed model matrix and tinted
    /// material. Ids stay unique per instance for the motion-vector history.
    pub fn frame_for_instances(
        &self,
        clip: Option<usize>,
        time: f32,
        looping: bool,
        instances: &[AnimationInstance],
    ) -> SkinnedFrame {
        let shared = AnimationSample {
            clip,
            time,
            next_clip: None,
            next_time: time,
            weight: 1.0,
            next_weight: 0.0,
        };
        self.frame_for_instances_blended(shared, looping, instances)
    }

    /// Skinning frame for one clip sample, blending two clips during a
    /// crossfade. Instances with per-instance `clip` fields sample their own
    /// clip/phase/crossfade; the others reuse the shared `sample`.
    pub fn frame_for_instances_blended(
        &self,
        sample: AnimationSample,
        looping: bool,
        instances: &[AnimationInstance],
    ) -> SkinnedFrame {
        self.frame_for_instances_blended_with_shared_looping(sample, looping, looping, instances)
    }

    /// Like [`Self::frame_for_instances_blended`], but the shared sample and
    /// per-instance clip fields can use different looping flags. State-machine
    /// samples are already resolved (wrapped/clamped) and must be sampled with
    /// `shared_looping = false`; explicit per-instance clip fields keep the
    /// playback's `instance_looping` flag.
    pub fn frame_for_instances_blended_with_shared_looping(
        &self,
        sample: AnimationSample,
        shared_looping: bool,
        instance_looping: bool,
        instances: &[AnimationInstance],
    ) -> SkinnedFrame {
        let mut draws = Vec::with_capacity(self.draws.len().saturating_mul(instances.len()));
        for (instance_index, instance) in instances.iter().enumerate() {
            let looping = if instance.clip.is_some() {
                instance_looping
            } else {
                shared_looping
            };
            let resolved = match self.resolve_instance_sample(instance, sample, looping) {
                Ok(resolved) => resolved,
                Err(error) => {
                    eprintln!(
                        "model instance '{}' skipped: {error}",
                        instance.id.as_deref().unwrap_or("<anonymous>")
                    );
                    continue;
                }
            };
            let palettes = self.palettes_for_sample(&resolved, looping);
            for draw in &self.draws {
                let mut material = draw.material;
                material.base_color = [
                    draw.material.base_color[0] * instance.tint[0],
                    draw.material.base_color[1] * instance.tint[1],
                    draw.material.base_color[2] * instance.tint[2],
                    draw.material.base_color[3] * instance.tint[3],
                ];
                material.emissive = [
                    draw.material.emissive[0].max(0.0) + instance.emissive[0].max(0.0),
                    draw.material.emissive[1].max(0.0) + instance.emissive[1].max(0.0),
                    draw.material.emissive[2].max(0.0) + instance.emissive[2].max(0.0),
                ];
                let id = match instance.id.as_deref() {
                    Some(instance_id) if !instance_id.is_empty() => {
                        format!("{instance_id}:{}", draw.id)
                    }
                    _ => format!("{}#{instance_index}", draw.id),
                };
                draws.push(
                    SkinnedDraw::new(
                        id,
                        SkinnedMeshHandle::new(draw.mesh as u32),
                        instance.model,
                        material,
                        palettes[draw.skin].clone(),
                    )
                    .with_pbr(Some(draw.pbr.clone())),
                );
            }
        }
        SkinnedFrame::with_content(DirectionalLight::default(), self.meshes.clone(), draws)
    }

    /// Resolve the animation sample for one instance.
    ///
    /// When `instance.clip` is absent the shared sample is used unchanged.
    /// Otherwise `clip`/`clip_time`/`next_clip`/`next_clip_time`/`blend_weight`
    /// are parsed strictly; unknown clips and non-finite times return an error
    /// so the caller can log and skip the instance.
    pub fn resolve_instance_sample(
        &self,
        instance: &AnimationInstance,
        shared: AnimationSample,
        _looping: bool,
    ) -> Result<AnimationSample, String> {
        let Some(selector) = instance.clip.as_deref() else {
            return Ok(shared);
        };
        let clip = self.resolve_instance_clip(selector)?;
        let time = instance_finite_time(instance.clip_time, 0.0, "clipTime")?;
        let (next_clip, next_time, next_weight) = match instance.next_clip.as_deref() {
            None => (None, 0.0, 0.0),
            Some(selector) => {
                let next = self.resolve_instance_clip(selector)?;
                let next_time = instance_finite_time(instance.next_clip_time, 0.0, "nextClipTime")?;
                let weight = match instance.blend_weight {
                    None => 0.0,
                    Some(value) if value.is_finite() => value.clamp(0.0, 1.0),
                    Some(value) => {
                        return Err(format!("blendWeight must be finite, got {value}"));
                    }
                };
                (next, next_time, weight)
            }
        };
        Ok(AnimationSample {
            clip,
            time,
            next_clip,
            next_time,
            weight: (1.0 - next_weight).clamp(0.0, 1.0),
            next_weight,
        })
    }

    fn resolve_instance_clip(&self, selector: &str) -> Result<Option<usize>, String> {
        match selector {
            "none" | "bind-pose" => Ok(None),
            name => self
                .resolve_clip(name)
                .map(Some)
                .ok_or_else(|| format!("animation clip '{name}' is not present")),
        }
    }

    fn palettes_from_world(&self, world: &[Mat4]) -> Vec<Vec<Mat4>> {
        self.skins
            .iter()
            .map(|skin| {
                skin.joints
                    .iter()
                    .zip(&skin.inverse_bind)
                    .map(|(joint, inverse_bind)| world[*joint] * *inverse_bind)
                    .collect()
            })
            .collect()
    }

    /// Bone palettes for a sample through the bounded cache. The key uses
    /// millisecond-quantized clip times; the cached pose is evaluated at that
    /// quantized sample so results do not depend on insertion order.
    fn palettes_for_sample(&self, sample: &AnimationSample, looping: bool) -> Vec<Vec<Mat4>> {
        let canonical = canonical_sample(sample);
        let key = palette_key(&canonical, looping);
        if let Ok(state) = self.palette_cache.state.lock() {
            if let Some(cached) = state.entries.get(&key) {
                return cached.palettes.clone();
            }
        }
        let world = self.world_pose_blended(&canonical, looping);
        let palettes = self.palettes_from_world(&world);
        if let Ok(mut state) = self.palette_cache.state.lock() {
            if !state.entries.contains_key(&key) {
                while state.entries.len() >= BONE_PALETTE_CACHE_CAPACITY {
                    let Some(oldest) = state.order.pop_front() else {
                        break;
                    };
                    state.entries.remove(&oldest);
                }
                state.entries.insert(
                    key,
                    CachedPalettes {
                        palettes: palettes.clone(),
                    },
                );
                state.order.push_back(key);
            }
        }
        palettes
    }

    /// Number of entries currently held in the bounded palette cache.
    pub fn palette_cache_len(&self) -> usize {
        self.palette_cache
            .state
            .lock()
            .map(|state| state.entries.len())
            .unwrap_or(0)
    }

    /// World matrix of a named node at a clip time. This is the attachment point
    /// for equipment/effects; the name comes from the source glTF node.
    pub fn node_world(
        &self,
        clip: Option<usize>,
        time: f32,
        looping: bool,
        name: &str,
    ) -> Option<Mat4> {
        let slot = self.node_index(name)?;
        Some(self.world_pose(clip, time, looping)[slot])
    }

    /// Internal node slot for a source node name. Slots index the arrays
    /// returned by [`Self::world_matrices`].
    pub fn node_index(&self, name: &str) -> Option<usize> {
        self.nodes
            .iter()
            .position(|node| node.name.as_deref() == Some(name))
    }

    /// Source names for every node slot, in slot order. Unnamed nodes appear
    /// as `None`.
    pub fn node_names(&self) -> impl Iterator<Item = Option<&str>> {
        self.nodes.iter().map(|node| node.name.as_deref())
    }

    /// Parent-before-child world matrices for the requested clip. Index with
    /// [`Self::node_index`]. Callers that place several attachments in one
    /// frame should evaluate this once and reuse it.
    pub fn world_matrices(&self, clip: Option<usize>, time: f32, looping: bool) -> Vec<Mat4> {
        self.world_pose(clip, time, looping)
    }

    /// Conservative world-space bounds of the bind pose.
    pub fn bind_pose_bounds(&self) -> Option<([f32; 3], [f32; 3])> {
        let frame = self.frame(None, 0.0, false);
        let mut min = [f32::INFINITY; 3];
        let mut max = [f32::NEG_INFINITY; 3];
        for draw in &frame.draws {
            let mesh = &frame.meshes[draw.mesh.index() as usize];
            for vertex in &mesh.vertices {
                let position = Vec3::from_array(vertex.position);
                let mut skinned = Vec3::ZERO;
                for (index, weight) in vertex.joint_indices.iter().zip(vertex.weights) {
                    if weight > 0.0 {
                        let point = draw.bone_palette[*index as usize].transform_point3(position);
                        skinned += point * weight;
                    }
                }
                for axis in 0..3 {
                    min[axis] = min[axis].min(skinned[axis]);
                    max[axis] = max[axis].max(skinned[axis]);
                }
            }
        }
        if min.iter().all(|value| value.is_finite()) {
            Some((min, max))
        } else {
            None
        }
    }

    fn world_pose(&self, clip: Option<usize>, time: f32, looping: bool) -> Vec<Mat4> {
        self.compose_world(&self.local_pose(clip, time, looping))
    }

    /// World pose for a sample using the same quantized canonical sample as
    /// the bone-palette cache. Attachments use this so they align with the
    /// rendered skin.
    pub fn world_pose_for_sample(&self, sample: &AnimationSample, looping: bool) -> Vec<Mat4> {
        self.world_pose_blended(&canonical_sample(sample), looping)
    }

    /// World pose for a playback sample, blending two clips when a crossfade is
    /// active. Channels are blended in local space (lerp translation/scale,
    /// slerp rotation) before the hierarchy is composed, so joint matrices are
    /// never interpolated linearly.
    pub fn world_pose_blended(&self, sample: &AnimationSample, looping: bool) -> Vec<Mat4> {
        let mut local = self.local_pose(sample.clip, sample.time, looping);
        let weight = sample.next_weight.clamp(0.0, 1.0);
        if let Some(next) = sample.next_clip {
            if weight > 0.0 {
                let target = self.local_pose(Some(next), sample.next_time, looping);
                for (slot, node) in local.iter_mut().enumerate() {
                    let (translation, rotation, scale) = target[slot];
                    node.0 = node.0.lerp(translation, weight);
                    node.1 = node.1.slerp(rotation, weight);
                    node.2 = node.2.lerp(scale, weight);
                }
            }
        }
        self.compose_world(&local)
    }

    /// Local node pose with clip channels applied; the hierarchy is not
    /// composed yet.
    fn local_pose(&self, clip: Option<usize>, time: f32, looping: bool) -> Vec<(Vec3, Quat, Vec3)> {
        // Keep translation/rotation/scale separate while channels are applied.
        // Decomposing a matrix after every rotation channel would lose scale
        // signs and make the result dependent on channel order.
        let mut local: Vec<(Vec3, Quat, Vec3)> = self
            .nodes
            .iter()
            .map(|node| (node.translation, node.rotation, node.scale))
            .collect();
        if let Some(clip) = clip.and_then(|index| self.clips.get(index)) {
            let sample_time = clip.sample_time(time, looping);
            for channel in &clip.channels {
                let Some(sampled) = sample_sampler(&clip.samplers[channel.sampler], sample_time)
                else {
                    continue;
                };
                match (channel.path, sampled) {
                    (AnimationPath::Translation, Sampled::Translation(value)) => {
                        local[channel.target].0 = value;
                    }
                    (AnimationPath::Rotation, Sampled::Rotation(value)) => {
                        local[channel.target].1 = value;
                    }
                    (AnimationPath::Scale, Sampled::Scale(value)) => {
                        local[channel.target].2 = value;
                    }
                    _ => {}
                }
            }
        }
        local
    }

    /// Compose parent-before-child world matrices from a local pose.
    fn compose_world(&self, local: &[(Vec3, Quat, Vec3)]) -> Vec<Mat4> {
        let mut world = vec![Mat4::IDENTITY; self.nodes.len()];
        for slot in &self.order {
            let (translation, rotation, scale) = local[*slot];
            let local = Mat4::from_scale_rotation_translation(scale, rotation, translation);
            world[*slot] = match self.nodes[*slot].parent {
                Some(parent) => world[parent] * local,
                None => local,
            };
        }
        world
    }
}

fn instance_finite_time(value: Option<f32>, default: f32, field: &str) -> Result<f32, String> {
    match value {
        None => Ok(default),
        Some(value) if value.is_finite() => Ok(value),
        Some(value) => Err(format!("{field} must be finite, got {value}")),
    }
}

fn quantize_ticks(seconds: f32) -> i64 {
    if !seconds.is_finite() {
        return 0;
    }
    (f64::from(seconds) * PALETTE_TIME_TICKS_PER_SECOND)
        .round()
        .clamp(-9.0e15, 9.0e15) as i64
}

fn ticks_to_seconds(ticks: i64) -> f32 {
    (ticks as f64 / PALETTE_TIME_TICKS_PER_SECOND) as f32
}

fn quantize_weight(weight: f32) -> f32 {
    if !weight.is_finite() {
        return 0.0;
    }
    let ticks = (f64::from(weight.clamp(0.0, 1.0)) * 1000.0).round() as i64;
    (ticks as f64 / 1000.0) as f32
}

/// Canonical sample used by the palette cache: quantized times/weights, and
/// crossfade/outgoing fields dropped when they cannot affect the pose.
pub(crate) fn canonical_sample(sample: &AnimationSample) -> AnimationSample {
    let clip = sample.clip;
    let time = if clip.is_some() {
        ticks_to_seconds(quantize_ticks(sample.time))
    } else {
        0.0
    };
    let next_weight = if sample.next_clip.is_some() {
        quantize_weight(sample.next_weight)
    } else {
        0.0
    };
    let (next_clip, next_time) = if next_weight > 0.0 {
        (
            sample.next_clip,
            ticks_to_seconds(quantize_ticks(sample.next_time)),
        )
    } else {
        (None, 0.0)
    };
    AnimationSample {
        clip,
        time,
        next_clip,
        next_time,
        weight: (1.0 - next_weight).clamp(0.0, 1.0),
        next_weight,
    }
}

fn palette_key(sample: &AnimationSample, looping: bool) -> PaletteKey {
    PaletteKey {
        clip: sample.clip,
        time_ticks: quantize_ticks(sample.time),
        next_clip: sample.next_clip,
        next_time_ticks: quantize_ticks(sample.next_time),
        next_weight_ticks: (f64::from(sample.next_weight) * 1000.0).round() as i64,
        looping,
    }
}

impl AnimationClip {
    fn sample_time(&self, time: f32, looping: bool) -> f32 {
        if !time.is_finite() {
            return 0.0;
        }
        if self.duration <= 0.0 {
            return 0.0;
        }
        if looping {
            time.rem_euclid(self.duration)
        } else {
            time.clamp(0.0, self.duration)
        }
    }
}

fn evaluation_order(nodes: &[AnimationNode]) -> Result<Vec<usize>, AnimationLoadError> {
    fn visit(
        slot: usize,
        nodes: &[AnimationNode],
        state: &mut [u8],
        order: &mut Vec<usize>,
    ) -> Result<(), AnimationLoadError> {
        match state[slot] {
            2 => return Ok(()),
            1 => {
                return Err(AnimationLoadError::Invalid(
                    "node parent graph contains a cycle".to_string(),
                ));
            }
            _ => {}
        }
        state[slot] = 1;
        if let Some(parent) = nodes[slot].parent {
            visit(parent, nodes, state, order)?;
        }
        state[slot] = 2;
        order.push(slot);
        Ok(())
    }

    let mut state = vec![0u8; nodes.len()];
    let mut order = Vec::with_capacity(nodes.len());
    for slot in 0..nodes.len() {
        visit(slot, nodes, &mut state, &mut order)?;
    }
    Ok(order)
}

fn pbr_from_imported(material: &ImportedMaterial) -> SkinnedPbrMaterial {
    SkinnedPbrMaterial {
        normal_scale: material.normal_scale.unwrap_or(1.0),
        occlusion_strength: material.occlusion_strength.unwrap_or(1.0).clamp(0.0, 1.0),
        alpha_mode: alpha_mode_from_imported(material.alpha_mode),
        double_sided: material.double_sided,
        foliage: material.foliage,
        ..SkinnedPbrMaterial::default()
    }
}

fn alpha_mode_from_imported(mode: AlphaMode) -> ModelAlphaMode {
    match mode {
        AlphaMode::Opaque => ModelAlphaMode::Opaque,
        AlphaMode::Mask => ModelAlphaMode::Mask,
        AlphaMode::Blend => ModelAlphaMode::Blend,
    }
}

fn material_from_scene(material: &ModelMaterial) -> Material {
    let mut result = Material::new(
        material.base_color,
        material.metallic,
        material.roughness,
        material.emissive,
    );
    result.alpha_cutoff = material.alpha_cutoff;
    result
}

fn pbr_from_scene(material: &ModelMaterial, textures: &[Arc<ModelTexture>]) -> SkinnedPbrMaterial {
    let texture = |slot: Option<usize>| slot.and_then(|index| textures.get(index)).cloned();
    SkinnedPbrMaterial {
        base_color_texture: texture(material.base_color_texture),
        metallic_roughness_texture: texture(material.metallic_roughness_texture),
        normal_texture: texture(material.normal_texture),
        occlusion_texture: texture(material.occlusion_texture),
        emissive_texture: texture(material.emissive_texture),
        normal_scale: material.normal_scale,
        occlusion_strength: material.occlusion_strength,
        alpha_mode: material.alpha_mode,
        double_sided: material.double_sided,
        foliage: material.foliage,
        custom_shader: material.custom_shader.clone(),
    }
}

fn material_from_imported(material: &ImportedMaterial) -> Material {
    let emissive_strength = material.emissive_strength.unwrap_or(1.0);
    let mut result = Material::new(
        material.base_color_factor,
        material.metallic_factor.clamp(0.0, 1.0),
        material.roughness_factor.clamp(0.04, 1.0),
        [
            material.emissive_factor[0].max(0.0) * emissive_strength,
            material.emissive_factor[1].max(0.0) * emissive_strength,
            material.emissive_factor[2].max(0.0) * emissive_strength,
        ],
    );
    if material.alpha_mode == AlphaMode::Mask {
        result.alpha_cutoff = material.alpha_cutoff.unwrap_or(0.5).clamp(0.0, 1.0);
    }
    result
}

fn convert_skinned_primitive(
    primitive: &oncraft_render_import::schema::ImportedPrimitive,
    skin: usize,
    joint_count: u32,
) -> Result<SkinnedMesh, AnimationLoadError> {
    let geometry = &primitive.geometry;
    if geometry.positions.is_empty() {
        return Err(AnimationLoadError::Invalid(format!(
            "primitive {} has no positions",
            primitive.index
        )));
    }
    if geometry.indices.is_empty() || !geometry.indices.len().is_multiple_of(3) {
        return Err(AnimationLoadError::Invalid(format!(
            "primitive {} has {} indices (must be a non-zero multiple of 3)",
            primitive.index,
            geometry.indices.len()
        )));
    }
    for (offset, index) in geometry.indices.iter().enumerate() {
        if *index as usize >= geometry.positions.len() {
            return Err(AnimationLoadError::Invalid(format!(
                "primitive {} index {offset} = {index} is outside {} vertices",
                primitive.index,
                geometry.positions.len()
            )));
        }
    }
    let (Some(joints), Some(weights)) = (&geometry.joints, &geometry.weights) else {
        return Err(AnimationLoadError::Invalid(format!(
            "skinned primitive {} has no JOINTS_0/WEIGHTS_0",
            primitive.index
        )));
    };
    if joints.len() != geometry.positions.len() || weights.len() != geometry.positions.len() {
        return Err(AnimationLoadError::Invalid(format!(
            "skinned primitive {} has {} positions, {} joints and {} weights",
            primitive.index,
            geometry.positions.len(),
            joints.len(),
            weights.len()
        )));
    }
    let uv = geometry.uv_sets.first();
    if let Some(uv) = uv {
        if uv.len() != geometry.positions.len() {
            return Err(AnimationLoadError::Invalid(format!(
                "primitive {} has {} positions but {} UVs",
                primitive.index,
                geometry.positions.len(),
                uv.len()
            )));
        }
    }
    let mut normals: Vec<[f32; 3]> = match &geometry.normals {
        Some(normals) => {
            if normals.len() != geometry.positions.len() {
                return Err(AnimationLoadError::Invalid(format!(
                    "primitive {} has {} positions but {} normals",
                    primitive.index,
                    geometry.positions.len(),
                    normals.len()
                )));
            }
            normals.clone()
        }
        None => accumulate_normals(&geometry.positions, &geometry.indices),
    };
    for normal in &mut normals {
        if !normal.iter().all(|value| value.is_finite()) {
            *normal = [0.0, 1.0, 0.0];
        }
    }

    let mut vertices = Vec::with_capacity(geometry.positions.len());
    for (index, position) in geometry.positions.iter().enumerate() {
        let mut indices = [0u32; 4];
        for (target, joint) in indices.iter_mut().zip(joints[index]) {
            if u32::from(joint) >= joint_count {
                return Err(AnimationLoadError::Invalid(format!(
                    "primitive {} vertex {index} joint {joint} is outside {joint_count} skin joints",
                    primitive.index
                )));
            }
            *target = u32::from(joint);
        }
        let mut values = weights[index];
        let sum: f32 = values.iter().sum();
        if !sum.is_finite() || sum <= 1.0e-6 {
            values = [1.0, 0.0, 0.0, 0.0];
        } else if (sum - 1.0).abs() > 1.0e-6 {
            for value in &mut values {
                *value /= sum;
            }
        }
        vertices.push(SkinnedVertex::new(
            *position,
            normals[index],
            uv.map_or([0.0, 0.0], |uv| uv[index]),
            indices,
            values,
        ));
    }
    SkinnedMesh::new(vertices, geometry.indices.clone(), joint_count).map_err(|error| {
        AnimationLoadError::Invalid(format!(
            "skinned primitive {} (skin {skin}): {error}",
            primitive.index
        ))
    })
}

fn accumulate_normals(positions: &[[f32; 3]], indices: &[u32]) -> Vec<[f32; 3]> {
    let mut sums = vec![Vec3::ZERO; positions.len()];
    for triangle in indices.as_chunks::<3>().0 {
        let a = Vec3::from_array(positions[triangle[0] as usize]);
        let b = Vec3::from_array(positions[triangle[1] as usize]);
        let c = Vec3::from_array(positions[triangle[2] as usize]);
        let normal = (b - a).cross(c - a);
        for index in triangle {
            sums[*index as usize] += normal;
        }
    }
    sums.into_iter()
        .map(|sum| {
            let normal = sum.normalize_or_zero();
            if normal == Vec3::ZERO {
                [0.0, 1.0, 0.0]
            } else {
                normal.to_array()
            }
        })
        .collect()
}

fn validate_channel(
    path: &AnimationPath,
    sampler: &ImportedAnimationSampler,
    animation: u32,
    channel: u32,
) -> Result<(), AnimationLoadError> {
    let key_count = sampler.input.len();
    let values = match (path, &sampler.output) {
        (AnimationPath::Translation, AnimationOutput::Translations(values))
        | (AnimationPath::Scale, AnimationOutput::Scales(values)) => values.len(),
        (AnimationPath::Rotation, AnimationOutput::Rotations(values)) => values.len(),
        (path, _) => {
            return Err(AnimationLoadError::Unsupported(format!(
                "animation {animation} channel {channel} path {path:?} does not match its sampler output"
            )));
        }
    };
    let expected = if sampler.interpolation == Interpolation::CubicSpline {
        key_count * 3
    } else {
        key_count
    };
    if values != expected {
        return Err(AnimationLoadError::Invalid(format!(
            "animation {animation} channel {channel} has {key_count} keys and {values} values, expected {expected}"
        )));
    }
    Ok(())
}

fn sample_sampler(sampler: &ImportedAnimationSampler, time: f32) -> Option<Sampled> {
    match &sampler.output {
        AnimationOutput::Translations(values) => {
            sample_vec3(&sampler.input, values, sampler.interpolation, time)
                .map(Sampled::Translation)
        }
        AnimationOutput::Scales(values) => {
            sample_vec3(&sampler.input, values, sampler.interpolation, time).map(Sampled::Scale)
        }
        AnimationOutput::Rotations(values) => {
            sample_quat(&sampler.input, values, sampler.interpolation, time).map(Sampled::Rotation)
        }
        AnimationOutput::MorphTargetWeights(_) => None,
    }
}

fn key_segment(input: &[f32], time: f32) -> (usize, f32) {
    if input.len() == 1 || time <= input[0] {
        return (0, 0.0);
    }
    let last = input.len() - 1;
    if time >= input[last] {
        return (last, 0.0);
    }
    let next = input.partition_point(|value| *value <= time).min(last);
    let index = next.saturating_sub(1);
    let span = input[index + 1] - input[index];
    let alpha = if span > 0.0 {
        (time - input[index]) / span
    } else {
        0.0
    };
    (index, alpha)
}

fn sample_vec3(
    input: &[f32],
    values: &[[f32; 3]],
    interpolation: Interpolation,
    time: f32,
) -> Option<Vec3> {
    let cubic = interpolation == Interpolation::CubicSpline;
    let key_count = if cubic {
        values.len() / 3
    } else {
        values.len()
    };
    if key_count == 0 || input.len() != key_count {
        return None;
    }
    let value = |index: usize| {
        Vec3::from_array(if cubic {
            values[index * 3 + 1]
        } else {
            values[index]
        })
    };
    let (index, alpha) = key_segment(input, time);
    if index + 1 >= key_count || interpolation == Interpolation::Step {
        return Some(value(index));
    }
    if !cubic {
        return Some(value(index).lerp(value(index + 1), alpha));
    }
    let span = input[index + 1] - input[index];
    let out_tangent = Vec3::from_array(values[index * 3 + 2]);
    let in_tangent = Vec3::from_array(values[(index + 1) * 3]);
    Some(cubic_hermite(
        value(index),
        out_tangent,
        value(index + 1),
        in_tangent,
        span,
        alpha,
    ))
}

fn sample_quat(
    input: &[f32],
    values: &[[f32; 4]],
    interpolation: Interpolation,
    time: f32,
) -> Option<Quat> {
    let cubic = interpolation == Interpolation::CubicSpline;
    let key_count = if cubic {
        values.len() / 3
    } else {
        values.len()
    };
    if key_count == 0 || input.len() != key_count {
        return None;
    }
    let value = |index: usize| {
        let array = if cubic {
            values[index * 3 + 1]
        } else {
            values[index]
        };
        let quat = Quat::from_array(array);
        if quat.length_squared() > 1e-12 {
            quat.normalize()
        } else {
            Quat::IDENTITY
        }
    };
    let (index, alpha) = key_segment(input, time);
    if index + 1 >= key_count || interpolation == Interpolation::Step {
        return Some(value(index));
    }
    if !cubic {
        return Some(value(index).slerp(value(index + 1), alpha));
    }
    let span = input[index + 1] - input[index];
    let out_tangent = Quat::from_array(values[index * 3 + 2]);
    let in_tangent = Quat::from_array(values[(index + 1) * 3]);
    let mut result = [0.0f32; 4];
    let a = value(index);
    let b = value(index + 1);
    for (axis, target) in result.iter_mut().enumerate() {
        *target = hermite_scalar(
            quat_axis(a, axis),
            quat_axis(out_tangent, axis),
            quat_axis(b, axis),
            quat_axis(in_tangent, axis),
            span,
            alpha,
        );
    }
    let quat = Quat::from_xyzw(result[0], result[1], result[2], result[3]);
    if quat.length_squared() > 1e-12 {
        Some(quat.normalize())
    } else {
        Some(a)
    }
}

fn quat_axis(quat: Quat, axis: usize) -> f32 {
    match axis {
        0 => quat.x,
        1 => quat.y,
        2 => quat.z,
        _ => quat.w,
    }
}

fn cubic_hermite(
    value0: Vec3,
    tangent0: Vec3,
    value1: Vec3,
    tangent1: Vec3,
    span: f32,
    alpha: f32,
) -> Vec3 {
    Vec3::new(
        hermite_scalar(value0.x, tangent0.x, value1.x, tangent1.x, span, alpha),
        hermite_scalar(value0.y, tangent0.y, value1.y, tangent1.y, span, alpha),
        hermite_scalar(value0.z, tangent0.z, value1.z, tangent1.z, span, alpha),
    )
}

fn hermite_scalar(
    value0: f32,
    tangent0: f32,
    value1: f32,
    tangent1: f32,
    span: f32,
    alpha: f32,
) -> f32 {
    let alpha2 = alpha * alpha;
    let alpha3 = alpha2 * alpha;
    let h00 = 2.0 * alpha3 - 3.0 * alpha2 + 1.0;
    let h10 = alpha3 - 2.0 * alpha2 + alpha;
    let h01 = -2.0 * alpha3 + 3.0 * alpha2;
    let h11 = alpha3 - alpha2;
    h00 * value0 + h10 * span * tangent0 + h01 * value1 + h11 * span * tangent1
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_render_import::schema::{
        AnimationOutput, ImportStats, ImportedAnimation, ImportedAnimationChannel,
        ImportedAnimationSampler, ImportedBounds, ImportedGeometry, ImportedMesh, ImportedNode,
        ImportedPrimitive, ImportedSkin, ImportedSource, Interpolation, PrimitiveMode,
        SourceContainer,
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

    fn scene_with_animation() -> ImportedScene {
        let geometry = ImportedGeometry {
            positions: vec![[0.0, 0.0, 0.0], [1.0, 0.0, 0.0], [0.0, 1.0, 0.0]],
            normals: Some(vec![[0.0, 0.0, 1.0]; 3]),
            tangents: None,
            uv_sets: vec![vec![[0.0, 0.0], [1.0, 0.0], [0.0, 1.0]]],
            color_sets: Vec::new(),
            joints: Some(vec![[0, 0, 0, 0]; 3]),
            weights: Some(vec![[1.0, 0.0, 0.0, 0.0]; 3]),
            indices: vec![0, 1, 2],
            bounds: ImportedBounds {
                min: [0.0, 0.0, 0.0],
                max: [1.0, 1.0, 0.0],
            },
            vertex_count: 3,
            triangle_count: 1,
        };
        let node = |index, name: &str, parent, mesh, skin| ImportedNode {
            index,
            name: Some(name.to_string()),
            parent,
            translation: [0.0; 3],
            rotation: [0.0, 0.0, 0.0, 1.0],
            scale: [1.0; 3],
            mesh,
            skin,
            camera: None,
            light: None,
        };
        ImportedScene {
            format: oncraft_render_import::schema::SCENE_FORMAT.to_string(),
            version: oncraft_render_import::schema::SCENE_VERSION,
            source: source(),
            nodes: vec![
                node(0, "root", None, None, None),
                node(1, "joint", Some(0), None, None),
                node(2, "body", Some(0), Some(0), Some(0)),
            ],
            meshes: vec![ImportedMesh {
                index: 0,
                name: Some("triangle".to_string()),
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
            textures: Vec::new(),
            skins: vec![ImportedSkin {
                index: 0,
                name: Some("rig".to_string()),
                joints: vec![1],
                skeleton: None,
                inverse_bind_matrices: Some(vec![Mat4::IDENTITY.to_cols_array()]),
            }],
            animations: vec![ImportedAnimation {
                index: 0,
                name: Some("wave".to_string()),
                samplers: vec![ImportedAnimationSampler {
                    index: 0,
                    interpolation: Interpolation::Linear,
                    input: vec![0.0, 1.0],
                    output: AnimationOutput::Translations(vec![[0.0, 0.0, 0.0], [1.0, 0.0, 0.0]]),
                }],
                channels: vec![ImportedAnimationChannel {
                    index: 0,
                    sampler: 0,
                    target_node: 1,
                    path: AnimationPath::Translation,
                }],
            }],
            cameras: Vec::new(),
            lights: Vec::new(),
            stats: ImportStats::default(),
        }
    }

    #[test]
    fn converts_skins_and_samples_translation() {
        let animation =
            ModelAnimation::from_imported(&scene_with_animation()).expect("scene converts");
        let animation = animation.expect("scene has a skin");
        assert_eq!(1, animation.draw_count());
        assert_eq!(1, animation.mesh_count());
        assert_eq!(1, animation.clips().len());
        assert_eq!("wave", animation.clips()[0].name);
        assert!((animation.clips()[0].duration - 1.0).abs() < 1e-6);

        let start = animation.frame(Some(0), 0.0, true);
        let middle = animation.frame(Some(0), 0.5, true);
        // At exactly the duration a looping clip wraps to the first key, so
        // the non-looping clamp is what exposes the final sample.
        let end = animation.frame(Some(0), 1.0, false);
        let x = |frame: &SkinnedFrame| frame.draws[0].bone_palette[0].w_axis.x;
        assert!((x(&start) - 0.0).abs() < 1e-6);
        assert!((x(&middle) - 0.5).abs() < 1e-6);
        assert!((x(&end) - 1.0).abs() < 1e-6);
    }

    #[test]
    fn looping_wraps_and_node_world_exposes_attachment() {
        let animation = ModelAnimation::from_imported(&scene_with_animation())
            .expect("scene converts")
            .expect("scene has a skin");
        let wrapped = animation.frame(Some(0), 2.25, true);
        assert!((wrapped.draws[0].bone_palette[0].w_axis.x - 0.25).abs() < 1e-6);
        let attachment = animation
            .node_world(Some(0), 0.5, true, "joint")
            .expect("joint is named");
        assert!((attachment.w_axis.x - 0.5).abs() < 1e-6);
        assert!(animation.node_world(None, 0.0, false, "missing").is_none());
    }

    #[test]
    fn bind_pose_bounds_cover_the_skinned_mesh() {
        let animation = ModelAnimation::from_imported(&scene_with_animation())
            .expect("scene converts")
            .expect("scene has a skin");
        let (min, max) = animation.bind_pose_bounds().expect("bounds");
        assert_eq!([0.0, 0.0, 0.0], min);
        assert_eq!([1.0, 1.0, 0.0], max);
    }

    #[test]
    fn playback_cycles_clips_and_clamps_without_looping() {
        let animation = ModelAnimation::from_imported(&scene_with_animation())
            .expect("scene converts")
            .expect("scene has a skin");
        let mut playback = AnimationPlayback::new(&animation, Some("wave")).expect("clip exists");
        playback.advance(1.5);
        assert!((playback.time() - 0.5).abs() < 1e-6);
        playback.toggle_loop();
        playback.advance(2.0);
        assert!((playback.time() - 1.0).abs() < 1e-6);
        playback.next_clip();
        assert_eq!(Some(0), playback.clip());
        playback.toggle_pause();
        playback.advance(1.0);
        assert!(
            (playback.time() - 1.0).abs() < 1e-6,
            "paused playback keeps time"
        );
    }

    #[test]
    fn playback_toggles_loop_and_cycles_speed() {
        let animation = ModelAnimation::from_imported(&scene_with_animation())
            .expect("scene converts")
            .expect("scene has a skin");
        let mut playback = AnimationPlayback::new(&animation, Some("wave")).expect("clip exists");
        assert!(playback.looping, "looping defaults on");
        playback.toggle_loop();
        assert!(!playback.looping);
        playback.advance(1.5);
        assert!(
            (playback.time() - 1.0).abs() < 1e-6,
            "clamps without looping"
        );
        playback.toggle_loop();
        assert!(playback.looping);
        playback.advance(1.5);
        assert!((playback.time() - 0.5).abs() < 1e-6, "wraps with looping");

        assert_eq!(1.0, playback.speed);
        playback.cycle_speed();
        assert_eq!(2.0, playback.speed);
        playback.cycle_speed();
        assert_eq!(0.5, playback.speed);
        playback.cycle_speed();
        assert_eq!(1.0, playback.speed, "speed cycle wraps");
    }

    #[test]
    fn frame_for_instances_reuses_meshes_and_applies_tint() {
        let animation = ModelAnimation::from_imported(&scene_with_animation())
            .expect("scene converts")
            .expect("scene has a skin");
        let mut second = AnimationInstance::new(Mat4::from_translation(Vec3::new(2.0, 0.0, 0.0)));
        second.tint = [1.0, 0.5, 1.0, 1.0];
        second.emissive = [0.25, 0.0, 0.0];
        let frame = animation.frame_for_instances(
            Some(0),
            0.5,
            false,
            &[AnimationInstance::new(Mat4::IDENTITY), second],
        );
        assert_eq!(2, frame.draws.len(), "one draw per instance");
        assert_eq!(1, frame.meshes.len(), "meshes are cloned once");
        assert!(frame.draws[0].id.ends_with("#0"), "{}", frame.draws[0].id);
        assert!(frame.draws[1].id.ends_with("#1"), "{}", frame.draws[1].id);
        let base = frame.draws[0].material.base_color;
        assert!((frame.draws[1].material.base_color[1] - base[1] * 0.5).abs() < 1e-6);
        assert_eq!(base[0], frame.draws[1].material.base_color[0]);
        assert_eq!(0.25, frame.draws[1].material.emissive[0]);
        assert_eq!(0.0, frame.draws[0].material.emissive[0]);
        assert!((frame.draws[1].model.w_axis.x - 2.0).abs() < 1e-6);
        // Both instances share the same posed palette.
        assert_eq!(
            frame.draws[0].bone_palette[0].w_axis.x,
            frame.draws[1].bone_palette[0].w_axis.x
        );
    }

    #[test]
    fn world_matrices_and_node_names_are_indexed_by_slot() {
        let animation = ModelAnimation::from_imported(&scene_with_animation())
            .expect("scene converts")
            .expect("scene has a skin");
        let names: Vec<Option<&str>> = animation.node_names().collect();
        assert_eq!(vec![Some("root"), Some("joint"), Some("body")], names);
        assert_eq!(Some(1), animation.node_index("joint"));
        assert_eq!(None, animation.node_index("missing"));
        let worlds = animation.world_matrices(Some(0), 0.5, false);
        assert!((worlds[1].w_axis.x - 0.5).abs() < 1e-6);
    }

    #[test]
    fn a_cycle_in_the_parent_graph_is_rejected() {
        let mut scene = scene_with_animation();
        scene.nodes[0].parent = Some(2);
        let error = ModelAnimation::from_imported(&scene).expect_err("cycle must fail");
        assert!(error.to_string().contains("cycle"), "{error}");
    }

    #[test]
    fn crossfade_blends_node_pose_between_two_times() {
        let animation = ModelAnimation::from_imported(&scene_with_animation())
            .expect("scene converts")
            .expect("scene has a skin");
        let joint = animation.node_index("joint").expect("joint node");
        let sample = AnimationSample {
            clip: Some(0),
            time: 0.0,
            next_clip: Some(0),
            next_time: 1.0,
            weight: 0.5,
            next_weight: 0.5,
        };
        let start = animation.world_pose_blended(
            &AnimationSample {
                next_clip: None,
                ..sample
            },
            false,
        );
        let end = animation.world_pose_blended(
            &AnimationSample {
                next_clip: None,
                time: 1.0,
                ..sample
            },
            false,
        );
        let middle = animation.world_pose_blended(&sample, false);
        assert!((start[joint].w_axis.x - 0.0).abs() < 1e-6);
        assert!((end[joint].w_axis.x - 1.0).abs() < 1e-6);
        assert!(
            (middle[joint].w_axis.x - 0.5).abs() < 1e-6,
            "blended joint x = {}",
            middle[joint].w_axis.x
        );

        // Zero next weight reproduces the single-clip pose exactly; full
        // weight reproduces the incoming clip.
        let only_current = animation.world_pose_blended(
            &AnimationSample {
                next_weight: 0.0,
                ..sample
            },
            false,
        );
        assert_eq!(start, only_current);
        let only_next = animation.world_pose_blended(
            &AnimationSample {
                weight: 0.0,
                next_weight: 1.0,
                ..sample
            },
            false,
        );
        assert!((only_next[joint].w_axis.x - 1.0).abs() < 1e-6);
    }

    #[test]
    fn blended_instance_frame_keeps_instances_and_uses_blended_palette() {
        let animation = ModelAnimation::from_imported(&scene_with_animation())
            .expect("scene converts")
            .expect("scene has a skin");
        let sample = AnimationSample {
            clip: Some(0),
            time: 0.0,
            next_clip: Some(0),
            next_time: 1.0,
            weight: 0.5,
            next_weight: 0.5,
        };
        let frame = animation.frame_for_instances_blended(
            sample,
            false,
            &[
                AnimationInstance::new(Mat4::IDENTITY),
                AnimationInstance::new(Mat4::from_translation(Vec3::new(4.0, 0.0, 0.0))),
            ],
        );
        assert_eq!(2, frame.draws.len());
        assert_eq!(1, frame.meshes.len(), "meshes are cloned once");
        let x = frame.draws[0].bone_palette[0].w_axis.x;
        assert!((x - 0.5).abs() < 1e-6, "blended palette x = {x}");
        assert!((frame.draws[1].bone_palette[0].w_axis.x - 0.5).abs() < 1e-6);
    }
}
