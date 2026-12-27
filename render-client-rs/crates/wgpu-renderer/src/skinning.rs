//! Self-contained GPU skeletal skinning foundation.
//!
//! This module is deliberately additive: it does not change `PbrFrame`,
//! `RenderEntity`, `RenderSnapshot` or the binary render contract. A later
//! contract extension can feed a [`SkinnedFrame`] into [`SkinningRenderer`]
//! without touching the existing space/PBR paths.
//!
//! ## Coordinate and skinning conventions
//!
//! * Right-handed, **Y-up** world; +Z is forward, matching
//!   `docs/ANIMATION.md`.
//! * Bone transforms are column-major [`Mat4`] values. The GPU palette entry
//!   for bone `b` is `world[b] * inverse_bind_pose[b]`.
//! * A vertex has up to [`MAX_SKIN_INFLUENCES`] influences. Weights must be
//!   finite, non-negative and sum to `1.0` within [`WEIGHT_SUM_EPSILON`].
//! * Up to [`MAX_SKIN_JOINTS`] joints are accepted per mesh. The frame-level
//!   storage buffer concatenates every draw's palette, so the limit is per
//!   draw, not per frame.
//!
//! ## GPU layout
//!
//! * Group 0, binding 0 — frame uniform (camera + one directional light).
//! * Group 0, binding 1 — read-only storage buffer with one `mat4x4<f32>` per
//!   palette joint.
//! * Vertex buffer 0 — [`SkinnedVertex`] (`position`, `normal`, `uv`,
//!   `joint_indices`, `weights`).
//! * Vertex buffer 1 — [`SkinnedInstance`] (`model`, normal matrix, material,
//!   palette offset). Each draw uploads one instance.
//!
//! The colour path implements the same core glTF metallic-roughness
//! material as the static model-scene path: base-colour, normal,
//! metallic-roughness, occlusion and emissive textures, normal scale,
//! occlusion strength, double-sided rendering and opaque/mask/blend alpha
//! modes. It is depth-tested and supports the sRGB and HDR colour targets.
//! A frame may opt into the shared PBR/terrain/vegetation CSM: its draws then
//! cast alpha-tested depth into the existing layers and sample the same map
//! for direct-sun visibility. With shadows disabled, or when the renderer has
//! no active shared CSM, the original unshadowed pipeline and colour
//! arithmetic are used unchanged.
//!
//! ## Temporal and prepass integration
//!
//! When [`crate::FrameOptions::depth_prepass`] is enabled, [`SkinningRenderer`]
//! also provides a depth-only alpha-tested pipeline (`fs_depth`). The renderer
//! encodes it into the same depth attachment immediately after the PBR prepass;
//! the colour pass then runs `Equal` without depth writes.
//!
//! When [`crate::FrameOptions::motion_vectors`] is enabled, skinned draws write
//! into the existing velocity target inside the same motion-vector pass as the
//! PBR instances. The previous frame is cached per [`SkinnedDraw::id`] in a
//! [`BTreeMap`], together with the previous model and bone palette. The
//! velocity shader recomputes both the current and the previous skinned vertex
//! position, so model-only, palette-only and combined motion all produce the
//! correct camera-relative vector. A draw that appears for the first time, has
//! no cached id, or reuses an id with a different mesh/palette length gets
//! `previous = current`, which yields a zero object velocity.

use std::collections::{BTreeMap, BTreeSet};
use std::sync::Arc;

use bytemuck::{Pod, Zeroable};
use glam::{Mat3, Mat4, Vec3};

use crate::model_scene::{
    create_fallback_textures, model_texture_bgl_entries, pack_model_material_lanes,
    sorted_blend_order, upload_texture, FallbackTexture, GpuModelTexture, ModelAlphaMode,
    ModelMaterial, ModelTexture, PackedModelMaterial,
};
use crate::pbr::{DirectionalLight, Material, MaterialUniform, PbrFrameUniform};
use crate::renderer::DEPTH_FORMAT;
use crate::shadow::{CsmFrame, ShadowRenderer, CASCADE_COUNT};

/// Maximum influences stored per vertex. The shader unrolls exactly four.
pub const MAX_SKIN_INFLUENCES: usize = 4;

/// Maximum joints in one mesh/draw palette.
pub const MAX_SKIN_JOINTS: usize = 128;

/// Accepted absolute error for the sum of a vertex's four weights.
pub const WEIGHT_SUM_EPSILON: f32 = 1.0e-3;

/// One skinned mesh vertex. The layout is 64 bytes and maps directly to the
/// vertex shader locations 0..=4.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct SkinnedVertex {
    pub position: [f32; 3],
    pub normal: [f32; 3],
    pub uv: [f32; 2],
    /// Indices into the draw's bone palette. All four indices must be
    /// `< SkinnedMesh::joint_count`, even when the corresponding weight is
    /// zero.
    pub joint_indices: [u32; 4],
    /// Linear blend weights. Must be finite, non-negative and sum to `1.0`.
    pub weights: [f32; 4],
}

pub const SKINNED_VERTEX_BYTES: usize = std::mem::size_of::<SkinnedVertex>();

impl SkinnedVertex {
    pub const fn new(
        position: [f32; 3],
        normal: [f32; 3],
        uv: [f32; 2],
        joint_indices: [u32; 4],
        weights: [f32; 4],
    ) -> Self {
        Self {
            position,
            normal,
            uv,
            joint_indices,
            weights,
        }
    }

    /// Convenience for rigid vertices that belong to exactly one joint.
    pub const fn single_joint(
        position: [f32; 3],
        normal: [f32; 3],
        uv: [f32; 2],
        joint: u32,
    ) -> Self {
        Self::new(position, normal, uv, [joint, 0, 0, 0], [1.0, 0.0, 0.0, 0.0])
    }

    /// Validate this vertex against a mesh joint count. `vertex` only labels
    /// the returned error; callers that validate a whole mesh pass its index.
    pub fn validate(&self, vertex: usize, joint_count: u32) -> Result<(), SkinningError> {
        if !self.position.iter().all(|value| value.is_finite()) {
            return Err(SkinningError::InvalidVertex {
                vertex,
                reason: "position must be finite",
            });
        }
        if !self.normal.iter().all(|value| value.is_finite()) {
            return Err(SkinningError::InvalidVertex {
                vertex,
                reason: "normal must be finite",
            });
        }
        if !self.uv.iter().all(|value| value.is_finite()) {
            return Err(SkinningError::InvalidVertex {
                vertex,
                reason: "uv must be finite",
            });
        }
        let mut sum = 0.0f32;
        for weight in &self.weights {
            if !weight.is_finite() || *weight < 0.0 {
                return Err(SkinningError::InvalidVertex {
                    vertex,
                    reason: "weights must be finite and non-negative",
                });
            }
            sum += *weight;
        }
        if (sum - 1.0).abs() > WEIGHT_SUM_EPSILON {
            return Err(SkinningError::InvalidVertex {
                vertex,
                reason: "weights must sum to 1.0",
            });
        }
        for joint in self.joint_indices {
            if joint >= joint_count {
                return Err(SkinningError::InvalidVertex {
                    vertex,
                    reason: "joint index out of range",
                });
            }
        }
        Ok(())
    }
}

/// Validated CPU skinned mesh with 32-bit indices.
#[derive(Clone, Debug, PartialEq)]
pub struct SkinnedMesh {
    pub vertices: Vec<SkinnedVertex>,
    pub indices: Vec<u32>,
    /// Number of bones addressable by `vertices[*].joint_indices`.
    pub joint_count: u32,
}

impl SkinnedMesh {
    /// Validate and construct a mesh. Empty geometry, non-triangle index
    /// counts, out-of-range indices and invalid skin weights are rejected.
    pub fn new(
        vertices: Vec<SkinnedVertex>,
        indices: Vec<u32>,
        joint_count: u32,
    ) -> Result<Self, SkinningError> {
        let mesh = Self {
            vertices,
            indices,
            joint_count,
        };
        mesh.validate()?;
        Ok(mesh)
    }

    pub fn validate(&self) -> Result<(), SkinningError> {
        if self.vertices.is_empty() || self.indices.is_empty() {
            return Err(SkinningError::EmptyMesh);
        }
        if self.joint_count == 0 || self.joint_count as usize > MAX_SKIN_JOINTS {
            return Err(SkinningError::InvalidJointCount {
                joint_count: self.joint_count,
            });
        }
        if !self.indices.len().is_multiple_of(3) {
            return Err(SkinningError::IndexCountNotTriangle {
                index_count: self.indices.len(),
            });
        }
        let vertex_count = self.vertices.len();
        for index in &self.indices {
            if *index as usize >= vertex_count {
                return Err(SkinningError::IndexOutOfRange {
                    index: *index,
                    vertex_count,
                });
            }
        }
        for (vertex, value) in self.vertices.iter().enumerate() {
            value.validate(vertex, self.joint_count)?;
        }
        Ok(())
    }

    pub fn triangle_count(&self) -> usize {
        self.indices.len() / 3
    }
}

/// Built-in two-bone `BAR` mesh.
///
/// A unit-height open-ended box along local `+Y`: eight shared corners, twelve
/// triangles, all base vertices rigidly bound to joint 0 and all top vertices
/// to joint 1. Every vertex has exactly one influence with weight `1.0`.
/// The geometry is a pure function of its constants, so clients built from the
/// same crate always upload identical bytes.
pub fn bar_mesh() -> SkinnedMesh {
    const HALF: f32 = 0.1;
    const HEIGHT: f32 = 1.0;
    // Base ring (joint 0), then top ring (joint 1). Winding is outward/CCW.
    let positions = [
        [-HALF, 0.0, -HALF],
        [HALF, 0.0, -HALF],
        [HALF, 0.0, HALF],
        [-HALF, 0.0, HALF],
        [-HALF, HEIGHT, -HALF],
        [HALF, HEIGHT, -HALF],
        [HALF, HEIGHT, HALF],
        [-HALF, HEIGHT, HALF],
    ];
    let joints = [0, 0, 0, 0, 1, 1, 1, 1];
    let vertices = positions
        .iter()
        .zip(joints)
        .map(|(position, joint)| {
            let normal = Vec3::new(
                position[0],
                if joint == 0 { -0.5 } else { 0.5 },
                position[2],
            )
            .normalize_or_zero()
            .to_array();
            SkinnedVertex::single_joint(*position, normal, [0.0, 0.0], joint)
        })
        .collect();
    // 2 bottom + 2 top triangles, then four side quads.
    let indices = vec![
        0, 1, 2, 0, 2, 3, // bottom (-Y)
        4, 6, 5, 4, 7, 6, // top (+Y)
        0, 4, 5, 0, 5, 1, // -Z
        3, 2, 6, 3, 6, 7, // +Z
        1, 5, 6, 1, 6, 2, // +X
        0, 3, 7, 0, 7, 4, // -X
    ];
    SkinnedMesh::new(vertices, indices, 2).expect("built-in BAR mesh must be valid")
}

/// Joint count of [`bar_mesh`].
pub const BAR_MESH_JOINTS: u32 = 2;

/// Built-in two-bone `CAPSULE` mesh.
///
/// A deterministic closed capsule along local `+Y`: a bottom pole, three
/// eight-vertex rings (bottom equator, middle blend band, top equator) and a
/// top pole. The bottom cap is rigidly bound to joint 0, the top cap to joint
/// 1, and the middle ring blends both joints with normalised weights. The
/// result is a pure function of these constants.
pub fn capsule_mesh() -> SkinnedMesh {
    const RADIUS: f32 = 0.1;
    const SEGMENTS: usize = 8;
    const BOTTOM_RING_Y: f32 = RADIUS;
    const MIDDLE_RING_Y: f32 = 0.5;
    const TOP_RING_Y: f32 = 1.0 - RADIUS;
    const BOTTOM_POLE: usize = 0;
    const BOTTOM_START: usize = 1;
    const MIDDLE_START: usize = BOTTOM_START + SEGMENTS;
    const TOP_START: usize = MIDDLE_START + SEGMENTS;
    const TOP_POLE: usize = TOP_START + SEGMENTS;

    let mut vertices = Vec::with_capacity(TOP_POLE + 1);
    vertices.push(SkinnedVertex::single_joint(
        [0.0, 0.0, 0.0],
        [0.0, -1.0, 0.0],
        [0.5, 0.0],
        0,
    ));
    for (ring_y, weights, joint_indices) in [
        (BOTTOM_RING_Y, [1.0, 0.0, 0.0, 0.0], [0, 0, 0, 0]),
        (MIDDLE_RING_Y, [0.5, 0.5, 0.0, 0.0], [0, 1, 0, 0]),
        (TOP_RING_Y, [1.0, 0.0, 0.0, 0.0], [1, 0, 0, 0]),
    ] {
        for segment in 0..SEGMENTS {
            let angle = std::f32::consts::TAU * segment as f32 / SEGMENTS as f32;
            let (sin, cos) = angle.sin_cos();
            vertices.push(SkinnedVertex::new(
                [RADIUS * cos, ring_y, RADIUS * sin],
                [cos, 0.0, sin],
                [segment as f32 / SEGMENTS as f32, ring_y],
                joint_indices,
                weights,
            ));
        }
    }
    vertices.push(SkinnedVertex::single_joint(
        [0.0, 1.0, 0.0],
        [0.0, 1.0, 0.0],
        [0.5, 1.0],
        1,
    ));

    let mut indices = Vec::with_capacity(SEGMENTS * 18);
    // Bottom cap: pole -> ring, facing -Y.
    for segment in 0..SEGMENTS {
        let ring = BOTTOM_START + segment;
        let next = BOTTOM_START + (segment + 1) % SEGMENTS;
        indices.extend_from_slice(&[BOTTOM_POLE as u32, ring as u32, next as u32]);
    }
    // Side bands: bottom -> middle -> top, facing outward.
    for (lower, upper) in [(BOTTOM_START, MIDDLE_START), (MIDDLE_START, TOP_START)] {
        for segment in 0..SEGMENTS {
            let next = (segment + 1) % SEGMENTS;
            let (b0, b1) = (lower + segment, lower + next);
            let (t0, t1) = (upper + segment, upper + next);
            indices.extend_from_slice(&[
                b0 as u32, t0 as u32, t1 as u32, b0 as u32, t1 as u32, b1 as u32,
            ]);
        }
    }
    // Top cap: ring -> pole, facing +Y.
    for segment in 0..SEGMENTS {
        let ring = TOP_START + segment;
        let next = TOP_START + (segment + 1) % SEGMENTS;
        indices.extend_from_slice(&[TOP_POLE as u32, next as u32, ring as u32]);
    }

    SkinnedMesh::new(vertices, indices, 2).expect("built-in CAPSULE mesh must be valid")
}

/// Joint count of [`capsule_mesh`].
pub const CAPSULE_MESH_JOINTS: u32 = 2;

/// Index into [`SkinnedFrame::meshes`].
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct SkinnedMeshHandle(u32);

impl SkinnedMeshHandle {
    pub const fn new(index: u32) -> Self {
        Self(index)
    }

    pub const fn index(self) -> u32 {
        self.0
    }
}

/// Optional full glTF PBR material extension for one skinned draw.
///
/// The base factors stay on [`SkinnedDraw::material`] so existing callers and
/// tests keep their source-compatible factor path. When this extension is
/// present the skinned shaders sample the five texture slots, apply normal and
/// occlusion strengths, honour `alpha_mode` (including transparent blend draws)
/// and render both faces of a `double_sided` material.
#[derive(Clone, Debug, PartialEq)]
pub struct SkinnedPbrMaterial {
    pub base_color_texture: Option<Arc<ModelTexture>>,
    pub metallic_roughness_texture: Option<Arc<ModelTexture>>,
    pub normal_texture: Option<Arc<ModelTexture>>,
    pub occlusion_texture: Option<Arc<ModelTexture>>,
    pub emissive_texture: Option<Arc<ModelTexture>>,
    pub normal_scale: f32,
    pub occlusion_strength: f32,
    pub alpha_mode: ModelAlphaMode,
    pub double_sided: bool,
    /// Two-sided foliage shading (same normal on both faces + wrapped diffuse).
    pub foliage: bool,
    /// Optional validated custom WGSL shader (skinned ABI) driving the
    /// forward, prepass, shadow-caster (when eligible) and parameters paths.
    pub custom_shader: Option<std::sync::Arc<crate::shader_material::CustomShaderSpec>>,
}

impl Default for SkinnedPbrMaterial {
    fn default() -> Self {
        Self {
            base_color_texture: None,
            metallic_roughness_texture: None,
            normal_texture: None,
            occlusion_texture: None,
            emissive_texture: None,
            normal_scale: 1.0,
            occlusion_strength: 1.0,
            alpha_mode: ModelAlphaMode::Opaque,
            double_sided: false,
            foliage: false,
            custom_shader: None,
        }
    }
}

/// One draw of a skinned mesh. The palette is the complete bone palette for
/// this draw, in joint-index order.
///
/// `id` is the stable temporal identity used by the previous-frame motion
/// cache. It is supplied by the caller (the native protocol converter uses
/// `RenderSkinnedEntity::id`). Ids only need to be unique within the frames the
/// renderer compares; duplicates are handled deterministically, see
/// [`SkinnedMotionHistory`].
#[derive(Clone, Debug, PartialEq)]
pub struct SkinnedDraw {
    pub id: String,
    pub mesh: SkinnedMeshHandle,
    pub model: Mat4,
    pub material: Material,
    pub bone_palette: Vec<Mat4>,
    /// Optional full-PBR material extension. `None` keeps the legacy factor
    /// path (no textures, alpha mask when `material.alpha_cutoff > 0`,
    /// single-sided).
    pub pbr: Option<SkinnedPbrMaterial>,
}

impl SkinnedDraw {
    pub fn new(
        id: impl Into<String>,
        mesh: SkinnedMeshHandle,
        model: Mat4,
        material: Material,
        bone_palette: Vec<Mat4>,
    ) -> Self {
        Self {
            id: id.into(),
            mesh,
            model,
            material,
            bone_palette,
            pbr: None,
        }
    }

    /// Attach (or clear) the full-PBR material extension.
    pub fn with_pbr(mut self, pbr: Option<SkinnedPbrMaterial>) -> Self {
        self.pbr = pbr;
        self
    }
}

fn srgb_to_linear_channel(value: f32) -> f32 {
    let value = value.clamp(0.0, 1.0);
    if value > 0.04045 {
        ((value + 0.055) / 1.055).powf(2.4)
    } else {
        value / 12.92
    }
}

fn srgb_to_linear_rgb(rgb: [f32; 3]) -> [f32; 3] {
    [
        srgb_to_linear_channel(rgb[0]),
        srgb_to_linear_channel(rgb[1]),
        srgb_to_linear_channel(rgb[2]),
    ]
}

/// Pack one skinned draw's legacy factors plus optional PBR extension into the
/// shared static/skinned material lanes.
fn packed_draw_material(draw: &SkinnedDraw) -> (PackedModelMaterial, ModelAlphaMode) {
    let pbr = draw.pbr.as_ref();
    let base_color = if draw.material.base_color_is_srgb {
        let linear = srgb_to_linear_rgb([
            draw.material.base_color[0],
            draw.material.base_color[1],
            draw.material.base_color[2],
        ]);
        [linear[0], linear[1], linear[2], draw.material.base_color[3]]
    } else {
        draw.material.base_color
    };
    let alpha_mode = match pbr {
        Some(pbr) => pbr.alpha_mode,
        None if draw.material.alpha_cutoff > 0.0 => ModelAlphaMode::Mask,
        None => ModelAlphaMode::Opaque,
    };
    let slot_flag = |slot: Option<&Arc<ModelTexture>>| slot.map(|_| 0);
    let material = ModelMaterial {
        base_color,
        metallic: draw.material.metallic,
        roughness: draw.material.roughness,
        emissive: draw.material.emissive,
        base_color_texture: pbr.and_then(|pbr| slot_flag(pbr.base_color_texture.as_ref())),
        metallic_roughness_texture: pbr
            .and_then(|pbr| slot_flag(pbr.metallic_roughness_texture.as_ref())),
        normal_texture: pbr.and_then(|pbr| slot_flag(pbr.normal_texture.as_ref())),
        normal_scale: pbr.map_or(1.0, |pbr| pbr.normal_scale),
        occlusion_texture: pbr.and_then(|pbr| slot_flag(pbr.occlusion_texture.as_ref())),
        occlusion_strength: pbr.map_or(1.0, |pbr| pbr.occlusion_strength),
        emissive_texture: pbr.and_then(|pbr| slot_flag(pbr.emissive_texture.as_ref())),
        alpha_cutoff: draw.material.alpha_cutoff,
        alpha_mode,
        double_sided: pbr.is_some_and(|pbr| pbr.double_sided),
        foliage: pbr.is_some_and(|pbr| pbr.foliage),
        custom_shader: None,
    };
    (
        pack_model_material_lanes(&material, [1.0; 4], [0.0; 3]),
        alpha_mode,
    )
}

fn validate_draw_material(draw_index: usize, draw: &SkinnedDraw) -> Result<(), SkinningError> {
    let material = &draw.material;
    if !material.base_color.iter().all(|value| value.is_finite())
        || !material.emissive.iter().all(|value| value.is_finite())
        || !material.metallic.is_finite()
        || !material.roughness.is_finite()
        || !material.alpha_cutoff.is_finite()
    {
        return Err(SkinningError::InvalidMaterial {
            draw: draw_index,
            reason: "material factors must be finite",
        });
    }
    let Some(pbr) = &draw.pbr else {
        return Ok(());
    };
    if !pbr.normal_scale.is_finite() {
        return Err(SkinningError::InvalidMaterial {
            draw: draw_index,
            reason: "normal scale must be finite",
        });
    }
    if !pbr.occlusion_strength.is_finite() {
        return Err(SkinningError::InvalidMaterial {
            draw: draw_index,
            reason: "occlusion strength must be finite",
        });
    }
    for texture in [
        &pbr.base_color_texture,
        &pbr.metallic_roughness_texture,
        &pbr.normal_texture,
        &pbr.occlusion_texture,
        &pbr.emissive_texture,
    ]
    .into_iter()
    .flatten()
    {
        if texture.width == 0 || texture.height == 0 {
            return Err(SkinningError::InvalidMaterial {
                draw: draw_index,
                reason: "texture dimensions must be non-zero",
            });
        }
        let expected = u64::from(texture.width)
            .checked_mul(u64::from(texture.height))
            .and_then(|pixels| pixels.checked_mul(4));
        if expected != Some(texture.rgba.len() as u64) {
            return Err(SkinningError::InvalidMaterial {
                draw: draw_index,
                reason: "texture RGBA length must equal width * height * 4",
            });
        }
    }
    Ok(())
}

/// One frame of skinned content. An empty frame is a no-op, exactly like an
/// empty [`crate::pbr::PbrFrame`].
#[derive(Clone, Debug, PartialEq)]
pub struct SkinnedFrame {
    pub light: DirectionalLight,
    pub meshes: Vec<SkinnedMesh>,
    pub draws: Vec<SkinnedDraw>,
    /// Cast into and sample the shared PBR/terrain/vegetation CSM. Disable it
    /// for A/B probes or debug views; the renderer falls back to the original
    /// unshadowed path whenever no shared CSM is active.
    pub shadows: bool,
}

impl Default for SkinnedFrame {
    fn default() -> Self {
        Self {
            light: DirectionalLight::default(),
            meshes: Vec::new(),
            draws: Vec::new(),
            shadows: true,
        }
    }
}

impl SkinnedFrame {
    pub fn new(light: DirectionalLight) -> Self {
        Self {
            light,
            meshes: Vec::new(),
            draws: Vec::new(),
            shadows: true,
        }
    }

    pub fn with_content(
        light: DirectionalLight,
        meshes: Vec<SkinnedMesh>,
        draws: Vec<SkinnedDraw>,
    ) -> Self {
        Self {
            light,
            meshes,
            draws,
            shadows: true,
        }
    }

    /// Turn shared-CSM casting and sampling on or off for this frame.
    pub fn with_shadows(mut self, enabled: bool) -> Self {
        self.shadows = enabled;
        self
    }

    /// Shorthand for [`Self::with_shadows`] with `false`.
    pub fn without_shadows(self) -> Self {
        self.with_shadows(false)
    }

    pub fn is_empty(&self) -> bool {
        self.draws.is_empty()
    }

    pub fn draw_count(&self) -> usize {
        self.draws.len()
    }

    pub fn push(&mut self, draw: SkinnedDraw) -> &mut Self {
        self.draws.push(draw);
        self
    }

    /// Validate meshes, handles, palette lengths, palette finiteness and model
    /// matrices before anything reaches the GPU.
    pub fn validate(&self) -> Result<(), SkinningError> {
        for mesh in &self.meshes {
            mesh.validate()?;
        }
        for (draw_index, draw) in self.draws.iter().enumerate() {
            if !matrix_is_finite(draw.model) {
                return Err(SkinningError::NonFiniteModel { draw: draw_index });
            }
            let mesh = self.meshes.get(draw.mesh.index() as usize).ok_or(
                SkinningError::MeshHandleOutOfRange {
                    handle: draw.mesh.index(),
                    mesh_count: self.meshes.len(),
                },
            )?;
            if draw.bone_palette.len() != mesh.joint_count as usize {
                return Err(SkinningError::PaletteLengthMismatch {
                    expected: mesh.joint_count as usize,
                    actual: draw.bone_palette.len(),
                });
            }
            if draw.bone_palette.len() > MAX_SKIN_JOINTS {
                return Err(SkinningError::PaletteTooLarge {
                    joints: draw.bone_palette.len(),
                });
            }
            for (joint, matrix) in draw.bone_palette.iter().enumerate() {
                if !matrix_is_finite(*matrix) {
                    return Err(SkinningError::NonFinitePalette {
                        draw: draw_index,
                        joint,
                    });
                }
            }
            validate_draw_material(draw_index, draw)?;
        }
        Ok(())
    }
}

/// Opt-in temporal/prepass work for one prepared skinned frame.
///
/// Both flags default to `false`, so the original forward-only path allocates
/// no velocity history GPU resources and leaves the colour pipeline writing
/// depth with `LessEqual`.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct SkinningFrameOptions {
    /// Build/use the depth-only skinned prepass. The renderer encodes it after
    /// the PBR prepass into the same depth attachment.
    pub depth_prepass: bool,
    /// Build the previous-frame cache and upload skinned velocity instances.
    pub motion_vectors: bool,
}

/// Previous model/palette for one draw, in the same camera-relative render
/// space as the current draw.
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct SkinnedVelocitySample {
    pub previous_model: Mat4,
    pub previous_palette: Vec<Mat4>,
}

#[derive(Clone, Debug)]
struct SkinnedHistoryEntry {
    mesh: SkinnedMeshHandle,
    model: Mat4,
    bone_palette: Vec<Mat4>,
}

/// Deterministic previous-frame cache keyed by [`SkinnedDraw::id`].
///
/// * The cache is rebuilt from the current frame's draws on every
///   [`SkinningRenderer::prepare`] call, so it always describes exactly the
///   previous frame and never grows for vanished ids.
/// * Draws are processed in input order. A first appearance, an id absent from
///   the previous frame, or an id whose mesh/palette length changed gets
///   `previous = current` (zero object velocity).
/// * A duplicate id within one frame is legal. Every occurrence in the current
///   frame samples the same previous entry; the last occurrence in input order
///   becomes next frame's previous entry. The cache itself is a [`BTreeMap`],
///   so iteration and diagnostics are deterministically sorted by id.
#[derive(Debug, Default)]
pub(crate) struct SkinnedMotionHistory {
    previous: BTreeMap<String, SkinnedHistoryEntry>,
}

impl SkinnedMotionHistory {
    /// Sample the previous state for every draw (input order) and then replace
    /// the cache with this frame's draws.
    pub(crate) fn sample(&mut self, draws: &[SkinnedDraw]) -> Vec<SkinnedVelocitySample> {
        let samples = draws
            .iter()
            .map(|draw| match self.previous.get(&draw.id) {
                Some(previous)
                    if previous.mesh == draw.mesh
                        && previous.bone_palette.len() == draw.bone_palette.len() =>
                {
                    SkinnedVelocitySample {
                        previous_model: previous.model,
                        previous_palette: previous.bone_palette.clone(),
                    }
                }
                _ => SkinnedVelocitySample {
                    previous_model: draw.model,
                    previous_palette: draw.bone_palette.clone(),
                },
            })
            .collect();
        self.previous.clear();
        for draw in draws {
            self.previous.insert(
                draw.id.clone(),
                SkinnedHistoryEntry {
                    mesh: draw.mesh,
                    model: draw.model,
                    bone_palette: draw.bone_palette.clone(),
                },
            );
        }
        samples
    }

    pub(crate) fn clear(&mut self) {
        self.previous.clear();
    }

    pub(crate) fn len(&self) -> usize {
        self.previous.len()
    }

    /// Cached ids in deterministic `BTreeMap` order. Diagnostics/tests only.
    #[cfg(test)]
    pub(crate) fn ids(&self) -> Vec<&str> {
        self.previous.keys().map(String::as_str).collect()
    }
}

/// Compose local bone transforms into world-space transforms.
///
/// `parent_indices[i]` is the parent of bone `i`, or `-1` for a root. Exactly
/// the same inputs always produce bit-identical output: bones are resolved
/// recursively and the returned vector keeps the input order. Multiple roots
/// are allowed.
pub fn compose_world_transforms(
    local: &[Mat4],
    parent_indices: &[i32],
) -> Result<Vec<Mat4>, SkinningError> {
    if local.is_empty() {
        return Err(SkinningError::EmptyPalette);
    }
    if local.len() > MAX_SKIN_JOINTS {
        return Err(SkinningError::PaletteTooLarge {
            joints: local.len(),
        });
    }
    if local.len() != parent_indices.len() {
        return Err(SkinningError::PaletteLengthMismatch {
            expected: local.len(),
            actual: parent_indices.len(),
        });
    }
    for (index, matrix) in local.iter().enumerate() {
        if !matrix_is_finite(*matrix) {
            return Err(SkinningError::NonFiniteTransform { index });
        }
    }

    let mut world = vec![Mat4::IDENTITY; local.len()];
    // 0 = unresolved, 1 = on the current parent chain, 2 = resolved.
    let mut state = vec![0u8; local.len()];
    for index in 0..local.len() {
        resolve_world_transform(index, local, parent_indices, &mut world, &mut state)?;
    }
    Ok(world)
}

fn resolve_world_transform(
    index: usize,
    local: &[Mat4],
    parent_indices: &[i32],
    world: &mut [Mat4],
    state: &mut [u8],
) -> Result<(), SkinningError> {
    match state[index] {
        2 => return Ok(()),
        1 => return Err(SkinningError::ParentCycle { bone: index }),
        _ => {}
    }
    state[index] = 1;
    let parent = parent_indices[index];
    let transform = if parent == -1 {
        local[index]
    } else {
        if parent < -1 || parent as usize >= local.len() {
            return Err(SkinningError::ParentOutOfRange {
                bone: index,
                parent,
                bone_count: local.len(),
            });
        }
        let parent = parent as usize;
        resolve_world_transform(parent, local, parent_indices, world, state)?;
        world[parent] * local[index]
    };
    world[index] = transform;
    state[index] = 2;
    Ok(())
}

/// Build the GPU palette: `palette[i] = world[i] * inverse_bind_pose[i]`.
pub fn compose_bone_palette(
    world: &[Mat4],
    inverse_bind_pose: &[Mat4],
) -> Result<Vec<Mat4>, SkinningError> {
    if world.is_empty() {
        return Err(SkinningError::EmptyPalette);
    }
    if world.len() > MAX_SKIN_JOINTS {
        return Err(SkinningError::PaletteTooLarge {
            joints: world.len(),
        });
    }
    if world.len() != inverse_bind_pose.len() {
        return Err(SkinningError::PaletteLengthMismatch {
            expected: world.len(),
            actual: inverse_bind_pose.len(),
        });
    }
    let mut palette = Vec::with_capacity(world.len());
    for (index, (world, inverse_bind)) in world.iter().zip(inverse_bind_pose).enumerate() {
        if !matrix_is_finite(*world) || !matrix_is_finite(*inverse_bind) {
            return Err(SkinningError::NonFiniteTransform { index });
        }
        palette.push(*world * *inverse_bind);
    }
    Ok(palette)
}

/// Convenience for the common path: local pose + parent indices + inverse bind
/// matrices -> GPU bone palette.
pub fn bone_palette_from_local(
    local: &[Mat4],
    parent_indices: &[i32],
    inverse_bind_pose: &[Mat4],
) -> Result<Vec<Mat4>, SkinningError> {
    let world = compose_world_transforms(local, parent_indices)?;
    compose_bone_palette(&world, inverse_bind_pose)
}

fn matrix_is_finite(matrix: Mat4) -> bool {
    matrix.to_cols_array().iter().all(|value| value.is_finite())
}

/// GPU-facing unshadowed frame block. The first five members match
/// [`PbrFrameUniform`] exactly. Shadowed frames upload the full
/// [`PbrFrameUniform`] block into the same buffer so `fs_main_shadow` can read
/// the shared cascades; the extra bytes are unused by the unshadowed entry
/// point.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct SkinningFrameUniform {
    pub view_proj: [[f32; 4]; 4],
    pub camera_position: [f32; 4],
    pub light_direction: [f32; 4],
    pub light_color: [f32; 4],
    pub ambient: [f32; 4],
}

pub const SKINNING_FRAME_UNIFORM_BYTES: usize = std::mem::size_of::<SkinningFrameUniform>();

/// Size of the shadow-aware frame block. It is exactly
/// [`PbrFrameUniform`]'s layout, so the skinned shadow shader shares the PBR
/// cascade packing and the buffer can hold either block.
pub const SKINNING_SHADOW_FRAME_UNIFORM_BYTES: usize = std::mem::size_of::<PbrFrameUniform>();

impl SkinningFrameUniform {
    pub fn new(view_proj: Mat4, eye: Vec3, light: &DirectionalLight) -> Self {
        // Reuse the PBR packing rules so light sanitisation cannot drift
        // between the skinned and non-skinned forward paths.
        let pbr = PbrFrameUniform::new(view_proj, eye, light);
        Self {
            view_proj: pbr.view_proj,
            camera_position: pbr.camera_position,
            light_direction: pbr.light_direction,
            light_color: pbr.light_color,
            ambient: pbr.ambient,
        }
    }
}

impl Default for SkinningFrameUniform {
    fn default() -> Self {
        Self::new(Mat4::IDENTITY, Vec3::ZERO, &DirectionalLight::default())
    }
}

/// Per-draw GPU block. The layout is 11 `vec4`s (176 bytes) and maps to
/// instance shader locations 5..=15.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct SkinnedInstance {
    pub model: [[f32; 4]; 4],
    /// Columns of the inverse-transpose upper-left 3x3, `w` unused.
    pub normal: [[f32; 4]; 3],
    pub material: MaterialUniform,
    /// `x` = first palette joint for this draw, `y` = joint count,
    /// `z`/`w` reserved.
    pub skin: [u32; 4],
}

pub const SKINNED_INSTANCE_BYTES: usize = std::mem::size_of::<SkinnedInstance>();

impl SkinnedInstance {
    pub fn from_draw(draw: &SkinnedDraw, palette_offset: u32) -> Self {
        let linear = Mat3::from_mat4(draw.model);
        let normal = if linear.determinant().abs() > 1e-8 {
            linear.inverse().transpose()
        } else {
            Mat3::IDENTITY
        };
        let columns = normal.to_cols_array_2d();
        Self {
            model: draw.model.to_cols_array_2d(),
            normal: [
                [columns[0][0], columns[0][1], columns[0][2], 0.0],
                [columns[1][0], columns[1][1], columns[1][2], 0.0],
                [columns[2][0], columns[2][1], columns[2][2], 0.0],
            ],
            material: draw.material.uniform(),
            skin: [palette_offset, draw.bone_palette.len() as u32, 0, 0],
        }
    }
}

/// Uniform for the skinned velocity pass: the current and previous jittered
/// camera-relative view-projections, exactly like the PBR velocity uniform.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
struct SkinningVelocityUniform {
    current_view_proj: [[f32; 4]; 4],
    previous_view_proj: [[f32; 4]; 4],
}

/// One compact instance for the skinned velocity pass. It packs the current
/// and previous models plus the two palette offsets into a single vertex
/// buffer, so the shader stays within the 16 vertex-attribute limit shared with
/// the skinned vertex layout.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct SkinnedVelocityInstance {
    pub current_model: [[f32; 4]; 4],
    pub previous_model: [[f32; 4]; 4],
    /// `x` = base-colour alpha, `y` = alpha cutoff, `z`/`w` unused.
    pub alpha: [f32; 4],
    /// `x` = current palette offset, `y` = previous palette offset,
    /// `z` = joint count, `w` unused.
    pub skin: [u32; 4],
}

pub const SKINNED_VELOCITY_INSTANCE_BYTES: usize = std::mem::size_of::<SkinnedVelocityInstance>();

impl SkinnedVelocityInstance {
    pub fn new(
        current_model: Mat4,
        previous_model: Mat4,
        base_alpha: f32,
        alpha_cutoff: f32,
        current_palette_offset: u32,
        previous_palette_offset: u32,
        joint_count: u32,
    ) -> Self {
        Self {
            current_model: current_model.to_cols_array_2d(),
            previous_model: previous_model.to_cols_array_2d(),
            alpha: [base_alpha, alpha_cutoff, 0.0, 0.0],
            skin: [
                current_palette_offset,
                previous_palette_offset,
                joint_count,
                0,
            ],
        }
    }
}

/// Pod mirror of a [`Mat4`] for the storage-buffer upload (`glam` does not
/// enable `bytemuck` in this workspace).
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
struct GpuBoneMatrix {
    columns: [[f32; 4]; 4],
}

impl From<Mat4> for GpuBoneMatrix {
    fn from(matrix: Mat4) -> Self {
        Self {
            columns: matrix.to_cols_array_2d(),
        }
    }
}

const SKINNED_VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 5] = [
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x3,
        offset: 0,
        shader_location: 0,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x3,
        offset: 12,
        shader_location: 1,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x2,
        offset: 24,
        shader_location: 2,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Uint32x4,
        offset: 32,
        shader_location: 3,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 48,
        shader_location: 4,
    },
];

const SKINNED_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 11] = [
    // model columns
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 0,
        shader_location: 5,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 16,
        shader_location: 6,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 32,
        shader_location: 7,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 48,
        shader_location: 8,
    },
    // normal-matrix columns
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 64,
        shader_location: 9,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 80,
        shader_location: 10,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 96,
        shader_location: 11,
    },
    // material
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 112,
        shader_location: 12,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 128,
        shader_location: 13,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 144,
        shader_location: 14,
    },
    // palette offset and joint count
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Uint32x4,
        offset: 160,
        shader_location: 15,
    },
];

fn skinned_vertex_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: SKINNED_VERTEX_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Vertex,
        attributes: &SKINNED_VERTEX_ATTRIBUTES,
    }
}

fn skinned_instance_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: SKINNED_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &SKINNED_INSTANCE_ATTRIBUTES,
    }
}

const SKINNED_VELOCITY_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 10] = [
    // current model columns
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 0,
        shader_location: 5,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 16,
        shader_location: 6,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 32,
        shader_location: 7,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 48,
        shader_location: 8,
    },
    // previous model columns
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 64,
        shader_location: 9,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 80,
        shader_location: 10,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 96,
        shader_location: 11,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 112,
        shader_location: 12,
    },
    // base alpha / cutoff
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 128,
        shader_location: 13,
    },
    // current/previous palette offsets
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Uint32x4,
        offset: 144,
        shader_location: 14,
    },
];

fn skinned_velocity_instance_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: SKINNED_VELOCITY_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &SKINNED_VELOCITY_INSTANCE_ATTRIBUTES,
    }
}

/// Depth behaviour for a skinned colour pipeline. Mirrors the PBR variants: a
/// prepass owns the depth write and the colour pass runs `Equal` without
/// writes.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum SkinningDepthMode {
    Write,
    EqualNoWrite,
}

#[allow(clippy::too_many_arguments)]
fn create_custom_skinning_pipelines(
    device: &wgpu::Device,
    layout: &wgpu::PipelineLayout,
    frame_material_layout: &wgpu::PipelineLayout,
    spec: &crate::shader_material::CustomShaderSpec,
    color_format: wgpu::TextureFormat,
    hdr_color_format: wgpu::TextureFormat,
    create_shadow_caster: bool,
) -> CustomSkinningPipelines {
    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-skinning-custom-shader"),
        source: wgpu::ShaderSource::Wgsl(spec.wgsl.clone().into()),
    });
    let cull_mode = match spec.cull {
        crate::shader_material::CustomShaderCull::Back => Some(wgpu::Face::Back),
        crate::shader_material::CustomShaderCull::Front => Some(wgpu::Face::Front),
        crate::shader_material::CustomShaderCull::None => None,
    };
    let alpha_blend = matches!(spec.blend, crate::shader_material::CustomShaderBlend::Alpha);
    let mk = |fmt: wgpu::TextureFormat,
              label: &str,
              blend: bool,
              equal_no_write: bool|
     -> wgpu::RenderPipeline {
        device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some(label),
            layout: Some(layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                buffers: &[
                    Some(skinned_vertex_layout()),
                    Some(skinned_instance_layout()),
                ],
            },
            primitive: wgpu::PrimitiveState {
                topology: wgpu::PrimitiveTopology::TriangleList,
                strip_index_format: None,
                front_face: wgpu::FrontFace::Ccw,
                cull_mode,
                ..Default::default()
            },
            depth_stencil: Some(wgpu::DepthStencilState {
                format: DEPTH_FORMAT,
                depth_write_enabled: Some(!blend && !equal_no_write),
                depth_compare: Some(if equal_no_write {
                    wgpu::CompareFunction::Equal
                } else {
                    wgpu::CompareFunction::LessEqual
                }),
                stencil: wgpu::StencilState::default(),
                bias: wgpu::DepthBiasState::default(),
            }),
            multisample: wgpu::MultisampleState::default(),
            fragment: Some(wgpu::FragmentState {
                module: &shader,
                entry_point: Some("fs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format: fmt,
                    blend: blend.then_some(wgpu::BlendState::ALPHA_BLENDING),
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            multiview_mask: None,
            cache: None,
        })
    };
    // Host-generated depth-only shadow caster from the custom `vs_main`.
    // Only safe when the shader does not sample the CSM (writing the shadow
    // map while binding it for sampling conflicts) and is not alpha-blended.
    let shadow_caster = (create_shadow_caster && !alpha_blend && !spec.reflection.uses_shadow)
        .then(|| {
            device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
                label: Some("oncraft-skinning-custom-shadow-caster-pipeline"),
                layout: Some(frame_material_layout),
                vertex: wgpu::VertexState {
                    module: &shader,
                    entry_point: Some("vs_main"),
                    compilation_options: wgpu::PipelineCompilationOptions::default(),
                    buffers: &[
                        Some(skinned_vertex_layout()),
                        Some(skinned_instance_layout()),
                    ],
                },
                primitive: wgpu::PrimitiveState {
                    topology: wgpu::PrimitiveTopology::TriangleList,
                    strip_index_format: None,
                    front_face: wgpu::FrontFace::Ccw,
                    cull_mode: None,
                    ..Default::default()
                },
                depth_stencil: Some(wgpu::DepthStencilState {
                    format: DEPTH_FORMAT,
                    depth_write_enabled: Some(true),
                    depth_compare: Some(wgpu::CompareFunction::LessEqual),
                    stencil: wgpu::StencilState::default(),
                    bias: wgpu::DepthBiasState {
                        constant: 2,
                        slope_scale: 2.0,
                        clamp: 0.0,
                    },
                }),
                multisample: wgpu::MultisampleState::default(),
                fragment: spec
                    .reflection
                    .has_depth_entry
                    .then(|| wgpu::FragmentState {
                        module: &shader,
                        entry_point: Some("fs_depth"),
                        compilation_options: wgpu::PipelineCompilationOptions::default(),
                        targets: &[],
                    }),
                multiview_mask: None,
                cache: None,
            })
        });
    // Host-generated depth-only prepass from the custom `vs_main`, matching
    // the main culler and vertex path. The color pass then uses the `Equal`
    // no-write variants so post-prepass depth stays authoritative.
    let depth_prepass = (!alpha_blend).then(|| {
        device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("oncraft-skinning-custom-depth-prepass-pipeline"),
            layout: Some(frame_material_layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                buffers: &[
                    Some(skinned_vertex_layout()),
                    Some(skinned_instance_layout()),
                ],
            },
            primitive: wgpu::PrimitiveState {
                topology: wgpu::PrimitiveTopology::TriangleList,
                strip_index_format: None,
                front_face: wgpu::FrontFace::Ccw,
                cull_mode,
                ..Default::default()
            },
            depth_stencil: Some(wgpu::DepthStencilState {
                format: DEPTH_FORMAT,
                depth_write_enabled: Some(true),
                depth_compare: Some(wgpu::CompareFunction::LessEqual),
                stencil: wgpu::StencilState::default(),
                bias: wgpu::DepthBiasState::default(),
            }),
            multisample: wgpu::MultisampleState::default(),
            fragment: spec
                .reflection
                .has_depth_entry
                .then(|| wgpu::FragmentState {
                    module: &shader,
                    entry_point: Some("fs_depth"),
                    compilation_options: wgpu::PipelineCompilationOptions::default(),
                    targets: &[],
                }),
            multiview_mask: None,
            cache: None,
        })
    });
    CustomSkinningPipelines {
        opaque: mk(
            color_format,
            "oncraft-skinning-custom-pipeline",
            false,
            false,
        ),
        hdr: mk(
            hdr_color_format,
            "oncraft-skinning-custom-hdr-pipeline",
            false,
            false,
        ),
        equal: mk(
            color_format,
            "oncraft-skinning-custom-equal-pipeline",
            false,
            true,
        ),
        equal_hdr: mk(
            hdr_color_format,
            "oncraft-skinning-custom-hdr-equal-pipeline",
            false,
            true,
        ),
        blend: mk(
            color_format,
            "oncraft-skinning-custom-blend-pipeline",
            alpha_blend,
            false,
        ),
        blend_hdr: mk(
            hdr_color_format,
            "oncraft-skinning-custom-hdr-blend-pipeline",
            alpha_blend,
            false,
        ),
        depth_prepass,
        shadow_caster,
    }
}

fn create_pipeline(
    device: &wgpu::Device,
    shader: &wgpu::ShaderModule,
    layout: &wgpu::PipelineLayout,
    color_format: wgpu::TextureFormat,
    label: &str,
    fragment_entry: &str,
    depth_mode: SkinningDepthMode,
    alpha_blend: bool,
) -> wgpu::RenderPipeline {
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some(label),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[
                Some(skinned_vertex_layout()),
                Some(skinned_instance_layout()),
            ],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            strip_index_format: None,
            // Culling stays disabled so double-sided materials render both
            // faces; the fragment shader discards back faces of single-sided
            // materials and flips the shading normal on double-sided backs.
            front_face: wgpu::FrontFace::Ccw,
            cull_mode: None,
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            // Transparent draws must not occlude each other or later geometry.
            depth_write_enabled: Some(!alpha_blend && depth_mode == SkinningDepthMode::Write),
            depth_compare: Some(match depth_mode {
                SkinningDepthMode::Write => wgpu::CompareFunction::LessEqual,
                SkinningDepthMode::EqualNoWrite => wgpu::CompareFunction::Equal,
            }),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState::default(),
        }),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: shader,
            entry_point: Some(fragment_entry),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            targets: &[Some(wgpu::ColorTargetState {
                format: color_format,
                blend: alpha_blend.then_some(wgpu::BlendState::ALPHA_BLENDING),
                write_mask: wgpu::ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    })
}

/// Depth-only skinned prepass pipeline. It shares the colour vertex shader (and
/// therefore the exact same skinned clip positions) and uses the `fs_depth`
/// alpha-test entry, so alpha-tested silhouettes cut identically.
fn create_depth_pipeline(
    device: &wgpu::Device,
    shader: &wgpu::ShaderModule,
    layout: &wgpu::PipelineLayout,
) -> wgpu::RenderPipeline {
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-skinning-depth-prepass-pipeline"),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[
                Some(skinned_vertex_layout()),
                Some(skinned_instance_layout()),
            ],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            strip_index_format: None,
            front_face: wgpu::FrontFace::Ccw,
            cull_mode: None,
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            depth_write_enabled: Some(true),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState::default(),
        }),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: shader,
            entry_point: Some("fs_depth"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            targets: &[],
        }),
        multiview_mask: None,
        cache: None,
    })
}

/// Depth-only alpha-tested skinned caster for the shared CSM.
///
/// The pipeline reuses the skinned vertex/instance layouts and is created only
/// when a non-empty skinned frame with shadows actually reaches the shared
/// map. Group 0 is the per-cascade light uniform provided by
/// [`crate::shadow::ShadowRenderer::encode_caster_passes`]; group 1 is the
/// existing skinning frame bind group, whose palette storage lives at binding
/// 1. Front-face culling matches the closed PBR caster convention.
fn create_shadow_caster_pipeline(
    device: &wgpu::Device,
    layout: &wgpu::PipelineLayout,
) -> wgpu::RenderPipeline {
    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-skinning-shadow-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/shadow_skinning.wgsl").into()),
    });
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-skinning-shadow-pipeline"),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: &shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[
                Some(skinned_vertex_layout()),
                Some(skinned_instance_layout()),
            ],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            strip_index_format: None,
            front_face: wgpu::FrontFace::Ccw,
            // Both faces are rasterised; the shader discards back faces of
            // single-sided materials so opaque double-sided materials cast
            // their true shape.
            cull_mode: None,
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            depth_write_enabled: Some(true),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState {
                constant: 2,
                slope_scale: 2.0,
                clamp: 0.0,
            },
        }),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: &shader,
            entry_point: Some("fs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            targets: &[],
        }),
        multiview_mask: None,
        cache: None,
    })
}

struct GpuSkinnedMesh {
    vertices: wgpu::Buffer,
    indices: wgpu::Buffer,
}

/// Uploaded texture cached across frames by `Arc` identity. The `Arc` stays in
/// the cache so its address cannot be reused while the entry exists.
struct CachedSkinnedTexture {
    _source: Arc<ModelTexture>,
    gpu: GpuModelTexture,
}

impl GpuSkinnedMesh {
    fn new(device: &wgpu::Device, queue: &wgpu::Queue, label: &str, mesh: &SkinnedMesh) -> Self {
        let vertex_buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some(label),
            size: (mesh.vertices.len() * SKINNED_VERTEX_BYTES) as u64,
            usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&vertex_buffer, 0, bytemuck::cast_slice(&mesh.vertices));
        let index_buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some(label),
            size: (mesh.indices.len() * std::mem::size_of::<u32>()) as u64,
            usage: wgpu::BufferUsages::INDEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&index_buffer, 0, bytemuck::cast_slice(&mesh.indices));
        Self {
            vertices: vertex_buffer,
            indices: index_buffer,
        }
    }
}

struct PreparedDraw {
    mesh_index: usize,
    instance_index: u32,
    index_count: u32,
    /// Per-draw material bind group (textures and fallback views).
    material_bind_group: wgpu::BindGroup,
    /// Custom-shader material group (group 1: textures + non-dynamic params
    /// uniform at binding 10). `None` for built-in PBR draws.
    custom_material_bind_group: Option<wgpu::BindGroup>,
    /// Dynamic offset of this draw's `PackedModelMaterial` in the uniform buffer.
    material_offset: u32,
    /// Index into the velocity instance buffer; `None` for skipped blend draws.
    velocity_instance: Option<u32>,
    /// Whether the draw uses the transparent blend pipeline.
    blend: bool,
    /// World-space sorting center used for far-to-near blend ordering.
    world_center: Vec3,
    custom_pipeline: Option<u32>,
}

struct CustomSkinningPipelines {
    opaque: wgpu::RenderPipeline,
    hdr: wgpu::RenderPipeline,
    /// `Equal`/no-write variants used after the depth prepass already wrote
    /// geometry depth from the same custom `vs_main`.
    equal: wgpu::RenderPipeline,
    equal_hdr: wgpu::RenderPipeline,
    blend: wgpu::RenderPipeline,
    blend_hdr: wgpu::RenderPipeline,
    /// Host-generated depth-only prepass pipeline from the custom `vs_main`.
    /// Present for opaque custom shaders.
    depth_prepass: Option<wgpu::RenderPipeline>,
    /// Host-generated depth-only shadow caster from the custom `vs_main`.
    /// Present only for opaque custom shaders that do not sample the CSM.
    shadow_caster: Option<wgpu::RenderPipeline>,
}

/// Standalone skinned forward renderer.
///
/// The renderer owns the frame uniform, palette storage, instance buffer and
/// the two colour pipelines. Create it once, call [`Self::prepare`] with the
/// frame's camera/light/view-projection, then call [`Self::encode`] after
/// clearing (or loading) the caller's colour and depth attachments.
pub struct SkinningRenderer {
    color_format: wgpu::TextureFormat,
    hdr_color_format: wgpu::TextureFormat,
    frame_bind_group_layout: wgpu::BindGroupLayout,
    /// Same uniform/palette entries as `frame_bind_group_layout` plus the
    /// shared CSM depth array and comparison sampler used by `fs_main_shadow`.
    shadow_frame_bind_group_layout: wgpu::BindGroupLayout,
    frame_uniform: wgpu::Buffer,
    palette_buffer: wgpu::Buffer,
    palette_capacity: usize,
    frame_bind_group: wgpu::BindGroup,
    /// Full-PBR material group: the five texture/sampler pairs plus the
    /// dynamic `PackedModelMaterial` uniform at binding 10.
    material_bind_group_layout: wgpu::BindGroupLayout,
    /// Custom-shader material group layout: textures plus the non-dynamic
    /// `array<vec4<f32>, 4>` parameters uniform at binding 10.
    custom_material_layout: wgpu::BindGroupLayout,
    /// Pipeline layout for custom shaders without active shadows.
    custom_pipeline_layout: wgpu::PipelineLayout,
    /// Pipeline layout for custom shaders whose frame group also exposes the
    /// shared CSM bindings (binding 2/3).
    custom_shadow_pipeline_layout: wgpu::PipelineLayout,
    /// Per-cascade light-projection frame uniforms for custom shadow casters.
    custom_shadow_frame_uniforms: [wgpu::Buffer; CASCADE_COUNT],
    /// Per-cascade frame bind groups pairing the light uniform with the
    /// palette storage for custom `vs_main` shadow casters.
    custom_shadow_frame_bind_groups: [wgpu::BindGroup; CASCADE_COUNT],
    /// White/normal fallback views used when a texture slot is absent.
    fallback: Option<FallbackTexture>,
    /// One aligned `PackedModelMaterial` slot per draw.
    material_uniform: wgpu::Buffer,
    material_uniform_capacity: usize,
    material_uniform_stride: u64,
    /// Uploaded skinned textures kept alive by their `Arc` address.
    skinned_textures: BTreeMap<usize, CachedSkinnedTexture>,
    /// Created lazily for the first non-empty shadowed frame. It binds the
    /// renderer's existing shared CSM view/sampler; without an attached map
    /// the frame falls back to `frame_bind_group`.
    shadow_frame_bind_group: Option<wgpu::BindGroup>,
    shadow_view: Option<wgpu::TextureView>,
    shadow_sampler: Option<wgpu::Sampler>,
    shadow_cascade_layout: Option<wgpu::BindGroupLayout>,
    pipeline: wgpu::RenderPipeline,
    hdr_pipeline: wgpu::RenderPipeline,
    /// Transparent `alphaMode=blend` colour pipelines: no depth writes,
    /// `LessEqual` depth test and source-over alpha blending.
    blend_pipeline: wgpu::RenderPipeline,
    hdr_blend_pipeline: wgpu::RenderPipeline,
    /// `Equal`/no-write colour variants used after the skinned depth prepass.
    /// Created on the first non-empty frame that opts into the prepass.
    equal_pipeline: Option<wgpu::RenderPipeline>,
    hdr_equal_pipeline: Option<wgpu::RenderPipeline>,
    /// Depth-only alpha-tested prepass pipeline, created with the variants
    /// above. Blend draws are skipped by the prepass.
    depth_pipeline: Option<wgpu::RenderPipeline>,
    shadow_pipeline: Option<wgpu::RenderPipeline>,
    shadow_hdr_pipeline: Option<wgpu::RenderPipeline>,
    shadow_blend_pipeline: Option<wgpu::RenderPipeline>,
    shadow_hdr_blend_pipeline: Option<wgpu::RenderPipeline>,
    /// `Equal`/no-write shadow-receiver variants used when a skinned prepass
    /// and an active shared CSM are combined. Created lazily with the prepass.
    shadow_equal_pipeline: Option<wgpu::RenderPipeline>,
    shadow_hdr_equal_pipeline: Option<wgpu::RenderPipeline>,
    shadow_caster_pipeline: Option<wgpu::RenderPipeline>,
    /// Far-to-near blend draw indices into `prepared`.
    blend_order: Vec<u32>,
    custom_pipelines: Vec<CustomSkinningPipelines>,
    instance_buffer: wgpu::Buffer,
    instance_capacity: usize,
    meshes: Vec<GpuSkinnedMesh>,
    prepared: Vec<PreparedDraw>,
    draw_count: u32,
    palette_joint_count: u32,
    /// Last prepared frame opted into an active shared CSM. Only then does the
    /// caster encode into the map and the colour pass use `shadow_pipeline`.
    shadow_active: bool,
    /// Deterministic previous-frame model/palette cache keyed by draw id.
    history: SkinnedMotionHistory,
    /// Lazily created only when a non-empty frame requests motion vectors.
    velocity_layout: Option<wgpu::BindGroupLayout>,
    velocity_pipeline: Option<wgpu::RenderPipeline>,
    velocity_bind_group: Option<wgpu::BindGroup>,
    velocity_uniform: Option<wgpu::Buffer>,
    velocity_instance_buffer: Option<wgpu::Buffer>,
    velocity_instance_capacity: usize,
    velocity_prepared: bool,
}

impl SkinningRenderer {
    /// Create the skinned pipelines for an sRGB target and an optional HDR
    /// target. No GPU content is uploaded until [`Self::prepare`].
    pub fn new(
        device: &wgpu::Device,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
    ) -> Self {
        let frame_bind_group_layout =
            device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: Some("oncraft-skinning-frame-bgl"),
                entries: &[
                    wgpu::BindGroupLayoutEntry {
                        binding: 0,
                        visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                        ty: wgpu::BindingType::Buffer {
                            ty: wgpu::BufferBindingType::Uniform,
                            has_dynamic_offset: false,
                            min_binding_size: None,
                        },
                        count: None,
                    },
                    wgpu::BindGroupLayoutEntry {
                        binding: 1,
                        visibility: wgpu::ShaderStages::VERTEX,
                        ty: wgpu::BindingType::Buffer {
                            ty: wgpu::BufferBindingType::Storage { read_only: true },
                            has_dynamic_offset: false,
                            min_binding_size: None,
                        },
                        count: None,
                    },
                ],
            });
        let shadow_frame_bind_group_layout =
            device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: Some("oncraft-skinning-shadow-frame-bgl"),
                entries: &[
                    wgpu::BindGroupLayoutEntry {
                        binding: 0,
                        visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                        ty: wgpu::BindingType::Buffer {
                            ty: wgpu::BufferBindingType::Uniform,
                            has_dynamic_offset: false,
                            min_binding_size: None,
                        },
                        count: None,
                    },
                    wgpu::BindGroupLayoutEntry {
                        binding: 1,
                        visibility: wgpu::ShaderStages::VERTEX,
                        ty: wgpu::BindingType::Buffer {
                            ty: wgpu::BufferBindingType::Storage { read_only: true },
                            has_dynamic_offset: false,
                            min_binding_size: None,
                        },
                        count: None,
                    },
                    wgpu::BindGroupLayoutEntry {
                        binding: 2,
                        visibility: wgpu::ShaderStages::FRAGMENT,
                        ty: wgpu::BindingType::Texture {
                            sample_type: wgpu::TextureSampleType::Depth,
                            view_dimension: wgpu::TextureViewDimension::D2Array,
                            multisampled: false,
                        },
                        count: None,
                    },
                    wgpu::BindGroupLayoutEntry {
                        binding: 3,
                        visibility: wgpu::ShaderStages::FRAGMENT,
                        ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Comparison),
                        count: None,
                    },
                ],
            });
        let frame_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-skinning-frame-uniform"),
            // Large enough for the shadow-aware PBR block; the unshadowed
            // path still writes only the original 128-byte prefix.
            size: SKINNING_SHADOW_FRAME_UNIFORM_BYTES as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let palette_capacity = MAX_SKIN_JOINTS;
        let palette_buffer = create_palette_buffer(device, palette_capacity);
        let frame_bind_group = create_frame_bind_group(
            device,
            &frame_bind_group_layout,
            &frame_uniform,
            &palette_buffer,
        );

        let mut material_entries: Vec<wgpu::BindGroupLayoutEntry> =
            model_texture_bgl_entries().into_iter().collect();
        material_entries.push(wgpu::BindGroupLayoutEntry {
            binding: 10,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty: wgpu::BindingType::Buffer {
                ty: wgpu::BufferBindingType::Uniform,
                has_dynamic_offset: true,
                min_binding_size: wgpu::BufferSize::new(
                    std::mem::size_of::<PackedModelMaterial>() as u64
                ),
            },
            count: None,
        });
        let material_bind_group_layout =
            device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: Some("oncraft-skinning-material-bgl"),
                entries: &material_entries,
            });
        let material_alignment = device.limits().min_uniform_buffer_offset_alignment.max(1) as u64;
        let material_uniform_stride = align_up(
            std::mem::size_of::<PackedModelMaterial>() as u64,
            material_alignment,
        );
        let material_uniform_capacity = 64;
        let material_uniform = create_material_uniform_buffer(
            device,
            material_uniform_capacity,
            material_uniform_stride,
        );

        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-skinning-layout"),
            bind_group_layouts: &[
                Some(&frame_bind_group_layout),
                Some(&material_bind_group_layout),
            ],
            immediate_size: 0,
        });
        let custom_material_layout =
            device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: Some("oncraft-skinning-custom-material-bgl"),
                entries: &crate::model_scene::model_texture_bgl_entries_with_params(),
            });
        let custom_pipeline_layout =
            device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: Some("oncraft-skinning-custom-layout"),
                bind_group_layouts: &[
                    Some(&frame_bind_group_layout),
                    Some(&custom_material_layout),
                ],
                immediate_size: 0,
            });
        let custom_shadow_pipeline_layout =
            device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: Some("oncraft-skinning-custom-shadow-layout"),
                bind_group_layouts: &[
                    Some(&shadow_frame_bind_group_layout),
                    Some(&custom_material_layout),
                ],
                immediate_size: 0,
            });
        let custom_shadow_frame_uniforms: [wgpu::Buffer; CASCADE_COUNT] =
            std::array::from_fn(|_| {
                device.create_buffer(&wgpu::BufferDescriptor {
                    label: Some("oncraft-skinning-custom-shadow-frame-uniform"),
                    size: SKINNING_SHADOW_FRAME_UNIFORM_BYTES as u64,
                    usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
                    mapped_at_creation: false,
                })
            });
        let custom_shadow_frame_bind_groups: [wgpu::BindGroup; CASCADE_COUNT] =
            std::array::from_fn(|cascade| {
                create_frame_bind_group(
                    device,
                    &frame_bind_group_layout,
                    &custom_shadow_frame_uniforms[cascade],
                    &palette_buffer,
                )
            });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-skinning-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/skinning.wgsl").into()),
        });
        let pipeline = create_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-skinning-pipeline",
            "fs_main",
            SkinningDepthMode::Write,
            false,
        );
        let hdr_pipeline = create_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-skinning-hdr-pipeline",
            "fs_main",
            SkinningDepthMode::Write,
            false,
        );
        let blend_pipeline = create_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-skinning-blend-pipeline",
            "fs_main",
            SkinningDepthMode::Write,
            true,
        );
        let hdr_blend_pipeline = create_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-skinning-hdr-blend-pipeline",
            "fs_main",
            SkinningDepthMode::Write,
            true,
        );

        let instance_capacity = 64;
        let instance_buffer = create_instance_buffer(device, instance_capacity);

        Self {
            color_format,
            hdr_color_format,
            frame_bind_group_layout,
            shadow_frame_bind_group_layout,
            frame_uniform,
            palette_buffer,
            palette_capacity,
            frame_bind_group,
            material_bind_group_layout,
            custom_material_layout,
            custom_pipeline_layout,
            custom_shadow_pipeline_layout,
            custom_shadow_frame_uniforms,
            custom_shadow_frame_bind_groups,
            fallback: None,
            material_uniform,
            material_uniform_capacity,
            material_uniform_stride,
            skinned_textures: BTreeMap::new(),
            shadow_frame_bind_group: None,
            shadow_view: None,
            shadow_sampler: None,
            shadow_cascade_layout: None,
            pipeline,
            hdr_pipeline,
            blend_pipeline,
            hdr_blend_pipeline,
            equal_pipeline: None,
            hdr_equal_pipeline: None,
            depth_pipeline: None,
            shadow_pipeline: None,
            shadow_hdr_pipeline: None,
            shadow_blend_pipeline: None,
            shadow_hdr_blend_pipeline: None,
            shadow_equal_pipeline: None,
            shadow_hdr_equal_pipeline: None,
            shadow_caster_pipeline: None,
            blend_order: Vec::new(),
            custom_pipelines: Vec::new(),
            instance_buffer,
            instance_capacity,
            meshes: Vec::new(),
            prepared: Vec::new(),
            draw_count: 0,
            palette_joint_count: 0,
            shadow_active: false,
            history: SkinnedMotionHistory::default(),
            velocity_layout: None,
            velocity_pipeline: None,
            velocity_bind_group: None,
            velocity_uniform: None,
            velocity_instance_buffer: None,
            velocity_instance_capacity: 0,
            velocity_prepared: false,
        }
    }

    /// Attach the renderer's single shared CSM to the skinned path.
    ///
    /// No bind group or shadow pipeline is created here: they are built on the
    /// first non-empty frame whose `SkinnedFrame::shadows` is enabled while the
    /// shared map is active. An unattached renderer keeps the unshadowed path.
    pub(crate) fn set_shadow_resources(&mut self, shadow: &ShadowRenderer) {
        if self.shadow_view.is_some() {
            return;
        }
        self.shadow_view = Some(shadow.view().clone());
        self.shadow_sampler = Some(shadow.sampler().clone());
        self.shadow_cascade_layout = Some(shadow.pass_bind_group_layout().clone());
    }

    /// Validate, upload and prepare one frame. An empty frame clears the
    /// prepared list and the previous-frame motion cache, and leaves the
    /// persistent GPU resources alone.
    pub fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        view_proj: Mat4,
        eye: Vec3,
        frame: &SkinnedFrame,
    ) -> Result<(), SkinningError> {
        self.prepare_with_shadow(device, queue, view_proj, eye, frame, None)
    }

    /// Prepare a frame that may receive the renderer's shared CSM.
    pub fn prepare_with_shadow(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        view_proj: Mat4,
        eye: Vec3,
        frame: &SkinnedFrame,
        csm: Option<&CsmFrame>,
    ) -> Result<(), SkinningError> {
        self.prepare_with_shadow_and_options(
            device,
            queue,
            view_proj,
            view_proj,
            eye,
            frame,
            csm,
            SkinningFrameOptions::default(),
        )
    }

    /// Prepare a frame that may receive the renderer's shared CSM and opt into
    /// the skinned depth prepass / motion-vector history.
    ///
    /// `view_proj` and `previous_view_proj` are the same current/previous
    /// jittered camera-relative matrices PBR and TAA use. `csm` is the same
    /// frame PBR/terrain/vegetation use. Casting and sampling only become active
    /// for a non-empty frame with `shadows` enabled and an enabled CSM; every
    /// other combination writes the original 128-byte uniform and keeps the
    /// unshadowed pipelines.
    ///
    /// The previous-frame cache is rebuilt on every call, even when
    /// `options.motion_vectors` is off, so enabling motion vectors later starts
    /// from the real previous pose rather than an older cached frame.
    #[allow(clippy::too_many_arguments)]
    pub fn prepare_with_shadow_and_options(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        view_proj: Mat4,
        previous_view_proj: Mat4,
        eye: Vec3,
        frame: &SkinnedFrame,
        csm: Option<&CsmFrame>,
        options: SkinningFrameOptions,
    ) -> Result<(), SkinningError> {
        frame.validate()?;
        self.meshes.clear();
        self.prepared.clear();
        self.custom_pipelines.clear();
        self.blend_order.clear();
        self.draw_count = 0;
        self.palette_joint_count = 0;
        self.shadow_active = false;
        self.velocity_prepared = false;
        if frame.is_empty() {
            // PBR drops its previous models on an empty frame, making the next
            // appearance start with zero object velocity. Match that rule.
            self.history.clear();
            return Ok(());
        }
        if options.depth_prepass {
            self.ensure_prepass_pipelines(device);
        }
        if self.fallback.is_none() {
            self.fallback = Some(create_fallback_textures(device, queue));
        }
        self.ensure_material_uniform_capacity(device, frame.draws.len());

        let use_shadows = frame.shadows
            && csm.is_some_and(CsmFrame::is_enabled)
            && self.ensure_shadow_resources(device);
        if use_shadows {
            let csm = csm.expect("enabled CSM was checked above");
            let uniform = PbrFrameUniform::with_csm(view_proj, eye, &frame.light, csm);
            queue.write_buffer(&self.frame_uniform, 0, bytemuck::bytes_of(&uniform));
        } else {
            let uniform = SkinningFrameUniform::new(view_proj, eye, &frame.light);
            queue.write_buffer(&self.frame_uniform, 0, bytemuck::bytes_of(&uniform));
        }
        self.shadow_active = use_shadows;
        if let Some(csm) = csm {
            for (index, matrix) in csm.light_view_proj.iter().enumerate().take(CASCADE_COUNT) {
                // Custom `vs_main` shadow casters read `frame.view_proj`; pack
                // the per-cascade light matrix in the shared frame layout.
                let mut shadow_frame = PbrFrameUniform::zeroed();
                shadow_frame.view_proj = matrix.to_cols_array_2d();
                queue.write_buffer(
                    &self.custom_shadow_frame_uniforms[index],
                    0,
                    bytemuck::bytes_of(&shadow_frame),
                );
            }
        }

        self.meshes.reserve(frame.meshes.len());
        for (index, mesh) in frame.meshes.iter().enumerate() {
            self.meshes.push(GpuSkinnedMesh::new(
                device,
                queue,
                &format!("oncraft-skinning-mesh-{index}"),
                mesh,
            ));
        }

        let samples = self.history.sample(&frame.draws);
        let mut palette =
            Vec::with_capacity(frame.draws.iter().map(|draw| draw.bone_palette.len()).sum());
        let mut instances = Vec::with_capacity(frame.draws.len());
        let mut prepared = Vec::with_capacity(frame.draws.len());
        let material_stride = self.material_uniform_stride as usize;
        let mut material_data = vec![0u8; frame.draws.len() * material_stride];
        let mut used_textures = BTreeSet::new();
        let mut texture_cache = std::mem::take(&mut self.skinned_textures);
        let fallback = self
            .fallback
            .as_ref()
            .expect("fallback textures were created above");
        let material_layout = &self.material_bind_group_layout;
        let material_uniform = &self.material_uniform;
        for (draw_index, draw) in frame.draws.iter().enumerate() {
            let mesh_index = draw.mesh.index() as usize;
            let mesh = &frame.meshes[mesh_index];
            let palette_offset = palette.len() as u32;
            palette.extend(draw.bone_palette.iter().copied().map(GpuBoneMatrix::from));
            let instance_index = instances.len() as u32;
            instances.push(SkinnedInstance::from_draw(draw, palette_offset));

            let (packed, alpha_mode) = packed_draw_material(draw);
            let start = draw_index * material_stride;
            material_data[start..start + std::mem::size_of::<PackedModelMaterial>()]
                .copy_from_slice(bytemuck::bytes_of(&packed));
            let pbr = draw.pbr.as_ref();
            let keys = [
                cache_skinned_texture(
                    device,
                    queue,
                    draw_index,
                    &mut texture_cache,
                    &mut used_textures,
                    pbr.and_then(|pbr| pbr.base_color_texture.as_ref()),
                )?,
                cache_skinned_texture(
                    device,
                    queue,
                    draw_index,
                    &mut texture_cache,
                    &mut used_textures,
                    pbr.and_then(|pbr| pbr.normal_texture.as_ref()),
                )?,
                cache_skinned_texture(
                    device,
                    queue,
                    draw_index,
                    &mut texture_cache,
                    &mut used_textures,
                    pbr.and_then(|pbr| pbr.metallic_roughness_texture.as_ref()),
                )?,
                cache_skinned_texture(
                    device,
                    queue,
                    draw_index,
                    &mut texture_cache,
                    &mut used_textures,
                    pbr.and_then(|pbr| pbr.occlusion_texture.as_ref()),
                )?,
                cache_skinned_texture(
                    device,
                    queue,
                    draw_index,
                    &mut texture_cache,
                    &mut used_textures,
                    pbr.and_then(|pbr| pbr.emissive_texture.as_ref()),
                )?,
            ];
            let textures = keys.map(|key| key.map(|key| &texture_cache[&key].gpu));
            let material_bind_group = create_skinned_material_bind_group(
                device,
                material_layout,
                textures,
                fallback,
                material_uniform,
            );
            let world_center = draw.model.transform_point3(skinned_mesh_center(mesh));
            let custom_spec = draw.pbr.as_ref().and_then(|p| p.custom_shader.as_ref());
            let custom_pipeline = if let Some(spec) = custom_spec {
                let skinned_abi =
                    matches!(spec.abi, crate::shader_material::ShaderMaterialAbi::Skinned);
                // A shader that references the shared CSM can only be built
                // when the shadow-aware frame group is active; otherwise keep
                // the built-in PBR path instead of failing pipeline creation.
                if skinned_abi && (!spec.reflection.uses_shadow || self.shadow_active) {
                    let layout = if self.shadow_active {
                        &self.custom_shadow_pipeline_layout
                    } else {
                        &self.custom_pipeline_layout
                    };
                    let pipeline = create_custom_skinning_pipelines(
                        device,
                        layout,
                        &self.custom_pipeline_layout,
                        spec,
                        self.color_format,
                        self.hdr_color_format,
                        self.shadow_active,
                    );
                    let idx = self.custom_pipelines.len() as u32;
                    self.custom_pipelines.push(pipeline);
                    Some(idx)
                } else {
                    None
                }
            } else {
                None
            };
            let custom_material_bind_group = if custom_pipeline.is_some() {
                custom_spec.map(|spec| {
                    create_skinned_custom_material_bind_group(
                        device,
                        queue,
                        &self.custom_material_layout,
                        textures,
                        fallback,
                        &spec.parameters,
                    )
                })
            } else {
                None
            };
            let blend = if custom_pipeline.is_some() {
                custom_spec.is_some_and(|spec| {
                    matches!(spec.blend, crate::shader_material::CustomShaderBlend::Alpha)
                })
            } else {
                alpha_mode == ModelAlphaMode::Blend
            };
            prepared.push(PreparedDraw {
                mesh_index,
                instance_index,
                index_count: mesh.indices.len() as u32,
                material_bind_group,
                custom_material_bind_group,
                material_offset: start as u32,
                velocity_instance: None,
                blend,
                world_center,
                custom_pipeline,
            });
        }
        texture_cache.retain(|key, _| used_textures.contains(key));
        self.skinned_textures = texture_cache;
        queue.write_buffer(material_uniform, 0, &material_data);
        let current_palette_joints = palette.len() as u32;

        let mut velocity_instances = Vec::new();
        if options.motion_vectors {
            velocity_instances.reserve(frame.draws.len());
            // Append the previous palettes after every current palette. The
            // absolute offsets are stable for this frame and let the velocity
            // shader bind the same storage buffer twice. Blend draws are
            // skipped consistently with prepass and shadow casting.
            for (index, (draw, sample)) in frame.draws.iter().zip(&samples).enumerate() {
                // Custom skinned shaders may displace vertices in their own
                // `vs_main`; the built-in velocity shader cannot reproduce
                // that, so skip them unless the shader explicitly opted into
                // the standard linear-blend-skinning vertex contract.
                let custom = prepared[index].custom_pipeline.is_some();
                let standard_velocity = draw
                    .pbr
                    .as_ref()
                    .and_then(|material| material.custom_shader.as_ref())
                    .is_some_and(|spec| {
                        matches!(
                            spec.velocity,
                            crate::shader_material::CustomShaderVelocity::StandardSkinned
                        )
                    });
                if prepared[index].blend || (custom && !standard_velocity) {
                    continue;
                }
                let previous_offset = palette.len() as u32;
                palette.extend(
                    sample
                        .previous_palette
                        .iter()
                        .copied()
                        .map(GpuBoneMatrix::from),
                );
                let current_offset = instances[index].skin[0];
                let material = draw.material.uniform();
                let velocity_index = velocity_instances.len() as u32;
                velocity_instances.push(SkinnedVelocityInstance::new(
                    draw.model,
                    sample.previous_model,
                    material.base_color[3],
                    material.params[3],
                    current_offset,
                    previous_offset,
                    draw.bone_palette.len() as u32,
                ));
                prepared[index].velocity_instance = Some(velocity_index);
            }
        }

        self.ensure_palette_capacity(device, palette.len());
        queue.write_buffer(&self.palette_buffer, 0, bytemuck::cast_slice(&palette));
        self.ensure_instance_capacity(device, instances.len());
        queue.write_buffer(&self.instance_buffer, 0, bytemuck::cast_slice(&instances));

        if options.motion_vectors && !velocity_instances.is_empty() {
            self.ensure_velocity_resources(device);
            if let Some(buffer) = &self.velocity_uniform {
                let velocity = SkinningVelocityUniform {
                    current_view_proj: view_proj.to_cols_array_2d(),
                    previous_view_proj: previous_view_proj.to_cols_array_2d(),
                };
                queue.write_buffer(buffer, 0, bytemuck::bytes_of(&velocity));
            }
            self.ensure_velocity_instance_capacity(device, velocity_instances.len());
            if let Some(buffer) = &self.velocity_instance_buffer {
                queue.write_buffer(buffer, 0, bytemuck::cast_slice(&velocity_instances));
            }
            self.velocity_prepared = true;
        }

        self.draw_count = instances.len() as u32;
        self.palette_joint_count = current_palette_joints;
        self.blend_order = sorted_blend_order(
            prepared
                .iter()
                .enumerate()
                .filter_map(|(index, draw)| draw.blend.then_some((index, draw.world_center))),
            eye,
        );
        self.prepared = prepared;
        Ok(())
    }

    /// Encode the prepared draws. The colour and depth attachments are loaded
    /// and stored; callers own clearing. `hdr` selects the `Rgba16Float`
    /// pipeline built in [`Self::new`]. With `depth_prepass` set, the colour
    /// pass uses the `Equal`/no-write variants because
    /// [`Self::encode_depth_prepass`] already wrote this geometry's depth.
    pub fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        hdr: bool,
        depth_prepass: bool,
    ) {
        if self.draw_count == 0 {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: color_view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Load,
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                view: depth_view,
                depth_ops: Some(wgpu::Operations {
                    load: wgpu::LoadOp::Load,
                    store: wgpu::StoreOp::Store,
                }),
                stencil_ops: None,
            }),
            ..Default::default()
        });
        let shadowed_group = self
            .shadow_active
            .then_some(self.shadow_frame_bind_group.as_ref())
            .flatten();
        let (opaque_pipeline, blend_pipeline, frame_group) =
            if let Some(shadow_group) = shadowed_group {
                let equal = if depth_prepass {
                    if hdr {
                        self.shadow_hdr_equal_pipeline.as_ref()
                    } else {
                        self.shadow_equal_pipeline.as_ref()
                    }
                } else {
                    None
                };
                let opaque = equal.unwrap_or_else(|| {
                    if hdr {
                        self.shadow_hdr_pipeline
                            .as_ref()
                            .expect("shadow pipeline prepared")
                    } else {
                        self.shadow_pipeline
                            .as_ref()
                            .expect("shadow pipeline prepared")
                    }
                });
                let blend = if hdr {
                    self.shadow_hdr_blend_pipeline.as_ref()
                } else {
                    self.shadow_blend_pipeline.as_ref()
                };
                (opaque, blend, shadow_group)
            } else {
                let equal = if depth_prepass {
                    if hdr {
                        self.hdr_equal_pipeline.as_ref()
                    } else {
                        self.equal_pipeline.as_ref()
                    }
                } else {
                    None
                };
                let opaque = equal.unwrap_or(if hdr {
                    &self.hdr_pipeline
                } else {
                    &self.pipeline
                });
                let blend = Some(if hdr {
                    &self.hdr_blend_pipeline
                } else {
                    &self.blend_pipeline
                });
                (opaque, blend, &self.frame_bind_group)
            };
        pass.set_bind_group(0, frame_group, &[]);
        let mut current_pipeline: Option<*const wgpu::RenderPipeline> = None;
        let mut set_pipeline = |pass: &mut wgpu::RenderPass<'_>, p: &wgpu::RenderPipeline| {
            let ptr = p as *const wgpu::RenderPipeline;
            if current_pipeline != Some(ptr) {
                pass.set_pipeline(p);
                current_pipeline = Some(ptr);
            }
        };
        for draw in self.prepared.iter().filter(|draw| !draw.blend) {
            let p = if let Some(i) = draw
                .custom_pipeline
                .and_then(|i| self.custom_pipelines.get(i as usize))
            {
                if depth_prepass {
                    if hdr {
                        &i.equal_hdr
                    } else {
                        &i.equal
                    }
                } else if hdr {
                    &i.hdr
                } else {
                    &i.opaque
                }
            } else {
                opaque_pipeline
            };
            set_pipeline(&mut pass, p);
            self.encode_draw(&mut pass, draw, draw.custom_pipeline.is_some());
        }
        if !self.blend_order.is_empty() {
            for index in &self.blend_order {
                if let Some(draw) = self.prepared.get(*index as usize) {
                    let p = if let Some(i) = draw
                        .custom_pipeline
                        .and_then(|i| self.custom_pipelines.get(i as usize))
                    {
                        if hdr {
                            &i.blend_hdr
                        } else {
                            &i.blend
                        }
                    } else if let Some(blend_pipeline) = blend_pipeline {
                        blend_pipeline
                    } else {
                        opaque_pipeline
                    };
                    set_pipeline(&mut pass, p);
                    self.encode_draw(&mut pass, draw, draw.custom_pipeline.is_some());
                }
            }
        }
    }

    /// Draw the prepared skinned meshes into an already-open shared cascade
    /// pass. The caller binds group 0 to the cascade light matrix and invokes
    /// this after the PBR, terrain and vegetation casters.
    ///
    /// It is a no-op unless the last prepared frame was non-empty, had shadows
    /// enabled and received an active shared CSM.
    ///
    /// Every active cascade draws every prepared skinned draw. The palette
    /// deformation is not bounded conservatively by this module, so skinned
    /// casters stay out of the per-cascade culling and report
    /// `input == visible, culled == 0` in the shared-CSM counters.
    pub(crate) fn encode_shadow_into(&self, pass: &mut wgpu::RenderPass<'_>, cascade: usize) {
        if !self.shadow_active || self.draw_count == 0 {
            return;
        }
        if let Some(pipeline) = self.shadow_caster_pipeline.as_ref() {
            pass.set_pipeline(pipeline);
            pass.set_bind_group(1, &self.frame_bind_group, &[]);
            for draw in self.prepared.iter().filter(|draw| !draw.blend) {
                let custom_caster = draw
                    .custom_pipeline
                    .and_then(|i| self.custom_pipelines.get(i as usize))
                    .is_some_and(|p| p.shadow_caster.is_some());
                if custom_caster {
                    continue;
                }
                let mesh = &self.meshes[draw.mesh_index];
                let start = draw.instance_index as u64 * SKINNED_INSTANCE_BYTES as u64;
                pass.set_bind_group(2, &draw.material_bind_group, &[draw.material_offset]);
                pass.set_vertex_buffer(0, mesh.vertices.slice(..));
                pass.set_vertex_buffer(
                    1,
                    self.instance_buffer
                        .slice(start..start + SKINNED_INSTANCE_BYTES as u64),
                );
                pass.set_index_buffer(mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
                pass.draw_indexed(0..draw.index_count, 0, 0..1);
            }
        }
        let Some(shadow_frame_group) = self.custom_shadow_frame_bind_groups.get(cascade) else {
            return;
        };
        let mut current_custom: Option<*const wgpu::RenderPipeline> = None;
        for draw in self.prepared.iter().filter(|draw| !draw.blend) {
            let Some(pipeline) = draw
                .custom_pipeline
                .and_then(|i| self.custom_pipelines.get(i as usize))
                .and_then(|p| p.shadow_caster.as_ref())
            else {
                continue;
            };
            let Some(material) = draw.custom_material_bind_group.as_ref() else {
                continue;
            };
            let ptr = pipeline as *const wgpu::RenderPipeline;
            if current_custom != Some(ptr) {
                pass.set_pipeline(pipeline);
                pass.set_bind_group(0, shadow_frame_group, &[]);
                current_custom = Some(ptr);
            }
            pass.set_bind_group(1, material, &[]);
            let mesh = &self.meshes[draw.mesh_index];
            let start = draw.instance_index as u64 * SKINNED_INSTANCE_BYTES as u64;
            pass.set_vertex_buffer(0, mesh.vertices.slice(..));
            pass.set_vertex_buffer(
                1,
                self.instance_buffer
                    .slice(start..start + SKINNED_INSTANCE_BYTES as u64),
            );
            pass.set_index_buffer(mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.draw_indexed(0..draw.index_count, 0, 0..1);
        }
    }

    /// Encode the opt-in depth-only skinned prepass into the existing depth
    /// attachment. The renderer calls this immediately after the PBR prepass,
    /// so both families share one depth buffer. It is a no-op when the last
    /// frame was empty or did not opt into the prepass.
    pub fn encode_depth_prepass(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        depth_view: &wgpu::TextureView,
    ) {
        let Some(pipeline) = self.depth_pipeline.as_ref() else {
            return;
        };
        if self.draw_count == 0 {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-skinning-depth-prepass"),
            color_attachments: &[],
            depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                view: depth_view,
                depth_ops: Some(wgpu::Operations {
                    load: wgpu::LoadOp::Load,
                    store: wgpu::StoreOp::Store,
                }),
                stencil_ops: None,
            }),
            ..Default::default()
        });
        pass.set_bind_group(0, &self.frame_bind_group, &[]);
        let mut current_pipeline: Option<*const wgpu::RenderPipeline> = None;
        for draw in self.prepared.iter().filter(|draw| !draw.blend) {
            let custom = draw
                .custom_pipeline
                .and_then(|i| self.custom_pipelines.get(i as usize))
                .and_then(|p| p.depth_prepass.as_ref());
            let (draw_pipeline, is_custom) = match custom {
                Some(custom_pipeline) => (custom_pipeline, true),
                None => (pipeline, false),
            };
            let ptr = draw_pipeline as *const wgpu::RenderPipeline;
            if current_pipeline != Some(ptr) {
                pass.set_pipeline(draw_pipeline);
                current_pipeline = Some(ptr);
            }
            self.encode_draw(&mut pass, draw, is_custom);
        }
    }

    /// Draw the prepared skinned motion vectors into an already-open velocity
    /// pass. The caller binds the target and clears it once, then calls the PBR
    /// velocity encoder and this method in the same pass. The pipeline uses
    /// `depth_compare = Equal` without depth writes, matching PBR.
    pub fn encode_velocity_into(&self, pass: &mut wgpu::RenderPass<'_>) {
        if !self.velocity_prepared || self.draw_count == 0 {
            return;
        }
        let (Some(pipeline), Some(bind_group), Some(instances)) = (
            self.velocity_pipeline.as_ref(),
            self.velocity_bind_group.as_ref(),
            self.velocity_instance_buffer.as_ref(),
        ) else {
            return;
        };
        pass.set_pipeline(pipeline);
        pass.set_bind_group(0, bind_group, &[]);
        for draw in &self.prepared {
            let Some(velocity_index) = draw.velocity_instance else {
                continue;
            };
            let mesh = &self.meshes[draw.mesh_index];
            let start = velocity_index as u64 * SKINNED_VELOCITY_INSTANCE_BYTES as u64;
            pass.set_bind_group(1, &draw.material_bind_group, &[draw.material_offset]);
            pass.set_vertex_buffer(0, mesh.vertices.slice(..));
            pass.set_vertex_buffer(
                1,
                instances.slice(start..start + SKINNED_VELOCITY_INSTANCE_BYTES as u64),
            );
            pass.set_index_buffer(mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.draw_indexed(0..draw.index_count, 0, 0..1);
        }
    }

    fn encode_draw(&self, pass: &mut wgpu::RenderPass<'_>, draw: &PreparedDraw, custom: bool) {
        let mesh = &self.meshes[draw.mesh_index];
        let start = draw.instance_index as u64 * SKINNED_INSTANCE_BYTES as u64;
        if custom {
            if let Some(bind_group) = draw.custom_material_bind_group.as_ref() {
                pass.set_bind_group(1, bind_group, &[]);
            }
        } else {
            pass.set_bind_group(1, &draw.material_bind_group, &[draw.material_offset]);
        }
        pass.set_vertex_buffer(0, mesh.vertices.slice(..));
        pass.set_vertex_buffer(
            1,
            self.instance_buffer
                .slice(start..start + SKINNED_INSTANCE_BYTES as u64),
        );
        pass.set_index_buffer(mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
        pass.draw_indexed(0..draw.index_count, 0, 0..1);
    }

    /// Draws prepared by the last [`Self::prepare`] call.
    pub fn draw_count(&self) -> u32 {
        self.draw_count
    }

    /// Whether the last prepared skinned frame has a depth prepass pipeline and
    /// will encode depth in [`Self::encode_depth_prepass`].
    pub fn depth_prepass_active(&self) -> bool {
        self.depth_pipeline.is_some() && self.opaque_draw_count() > 0
    }

    /// Whether the last prepared skinned frame uploaded motion-vector history
    /// and will encode into the shared velocity pass.
    pub fn velocity_prepared(&self) -> bool {
        self.velocity_prepared
    }

    /// Skinned draws encoded into the shared velocity pass. Zero when motion
    /// vectors are off or the frame is empty.
    pub fn velocity_draw_count(&self) -> u32 {
        if self.velocity_prepared {
            self.opaque_draw_count()
        } else {
            0
        }
    }

    /// Entries in the deterministic previous-frame motion cache.
    pub fn motion_history_len(&self) -> usize {
        self.history.len()
    }

    /// Skinned casters the last prepared frame contributed to the shared CSM.
    /// Zero whenever the frame was empty, shadows were disabled or no shared
    /// CSM was attached.
    pub fn shadow_caster_count(&self) -> u32 {
        if self.shadow_active {
            self.opaque_draw_count()
        } else {
            0
        }
    }

    fn opaque_draw_count(&self) -> u32 {
        self.prepared.iter().filter(|draw| !draw.blend).count() as u32
    }

    /// Whether the last prepared frame casts into and samples the shared CSM.
    pub fn shadow_active(&self) -> bool {
        self.shadow_active
    }

    /// Palette entries uploaded by the last [`Self::prepare`] call, summed
    /// over every draw.
    pub fn palette_joint_count(&self) -> u32 {
        self.palette_joint_count
    }

    /// GPU meshes uploaded by the last [`Self::prepare`] call.
    pub fn mesh_count(&self) -> usize {
        self.meshes.len()
    }

    pub fn is_empty(&self) -> bool {
        self.draw_count == 0
    }

    /// Build the shadow bind group and pipelines on first use. Returns `false`
    /// when no shared map was attached, so the caller keeps the unshadowed
    /// path instead of binding a dummy texture.
    fn ensure_shadow_resources(&mut self, device: &wgpu::Device) -> bool {
        let (Some(view), Some(sampler)) = (self.shadow_view.clone(), self.shadow_sampler.clone())
        else {
            return false;
        };
        if self.shadow_frame_bind_group.is_none() {
            self.shadow_frame_bind_group = Some(create_shadow_frame_bind_group(
                device,
                &self.shadow_frame_bind_group_layout,
                &self.frame_uniform,
                &self.palette_buffer,
                &view,
                &sampler,
            ));
        }
        let needs_prepass_shadow = self.depth_pipeline.is_some()
            && (self.shadow_equal_pipeline.is_none() || self.shadow_hdr_equal_pipeline.is_none());
        if self.shadow_pipeline.is_none()
            || self.shadow_hdr_pipeline.is_none()
            || self.shadow_blend_pipeline.is_none()
            || self.shadow_hdr_blend_pipeline.is_none()
            || needs_prepass_shadow
        {
            let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: Some("oncraft-skinning-shadow-layout"),
                bind_group_layouts: &[
                    Some(&self.shadow_frame_bind_group_layout),
                    Some(&self.material_bind_group_layout),
                ],
                immediate_size: 0,
            });
            let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
                label: Some("oncraft-skinning-shadow-receiver-shader"),
                source: wgpu::ShaderSource::Wgsl(include_str!("shaders/skinning.wgsl").into()),
            });
            if self.shadow_pipeline.is_none() {
                self.shadow_pipeline = Some(create_pipeline(
                    device,
                    &shader,
                    &layout,
                    self.color_format,
                    "oncraft-skinning-shadow-pipeline",
                    "fs_main_shadow",
                    SkinningDepthMode::Write,
                    false,
                ));
            }
            if self.shadow_hdr_pipeline.is_none() {
                self.shadow_hdr_pipeline = Some(create_pipeline(
                    device,
                    &shader,
                    &layout,
                    self.hdr_color_format,
                    "oncraft-skinning-shadow-hdr-pipeline",
                    "fs_main_shadow",
                    SkinningDepthMode::Write,
                    false,
                ));
            }
            if self.shadow_blend_pipeline.is_none() {
                self.shadow_blend_pipeline = Some(create_pipeline(
                    device,
                    &shader,
                    &layout,
                    self.color_format,
                    "oncraft-skinning-shadow-blend-pipeline",
                    "fs_main_shadow",
                    SkinningDepthMode::Write,
                    true,
                ));
            }
            if self.shadow_hdr_blend_pipeline.is_none() {
                self.shadow_hdr_blend_pipeline = Some(create_pipeline(
                    device,
                    &shader,
                    &layout,
                    self.hdr_color_format,
                    "oncraft-skinning-shadow-hdr-blend-pipeline",
                    "fs_main_shadow",
                    SkinningDepthMode::Write,
                    true,
                ));
            }
            if self.depth_pipeline.is_some() {
                if self.shadow_equal_pipeline.is_none() {
                    self.shadow_equal_pipeline = Some(create_pipeline(
                        device,
                        &shader,
                        &layout,
                        self.color_format,
                        "oncraft-skinning-shadow-prepass-pipeline",
                        "fs_main_shadow",
                        SkinningDepthMode::EqualNoWrite,
                        false,
                    ));
                }
                if self.shadow_hdr_equal_pipeline.is_none() {
                    self.shadow_hdr_equal_pipeline = Some(create_pipeline(
                        device,
                        &shader,
                        &layout,
                        self.hdr_color_format,
                        "oncraft-skinning-shadow-hdr-prepass-pipeline",
                        "fs_main_shadow",
                        SkinningDepthMode::EqualNoWrite,
                        false,
                    ));
                }
            }
        }
        if self.shadow_caster_pipeline.is_none() {
            if let Some(cascade_layout) = self.shadow_cascade_layout.clone() {
                let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                    label: Some("oncraft-skinning-shadow-caster-layout"),
                    bind_group_layouts: &[
                        Some(&cascade_layout),
                        Some(&self.frame_bind_group_layout),
                        Some(&self.material_bind_group_layout),
                    ],
                    immediate_size: 0,
                });
                self.shadow_caster_pipeline = Some(create_shadow_caster_pipeline(device, &layout));
            }
        }
        true
    }

    /// Build the depth-only prepass and `Equal`/no-write colour pipelines on
    /// the first non-empty frame that opts into the prepass. The original
    /// write-depth pipelines stay untouched and remain the default.
    fn ensure_prepass_pipelines(&mut self, device: &wgpu::Device) {
        if self.depth_pipeline.is_some()
            && self.equal_pipeline.is_some()
            && self.hdr_equal_pipeline.is_some()
        {
            return;
        }
        let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-skinning-prepass-layout"),
            bind_group_layouts: &[
                Some(&self.frame_bind_group_layout),
                Some(&self.material_bind_group_layout),
            ],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-skinning-prepass-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/skinning.wgsl").into()),
        });
        if self.equal_pipeline.is_none() {
            self.equal_pipeline = Some(create_pipeline(
                device,
                &shader,
                &layout,
                self.color_format,
                "oncraft-skinning-prepass-pipeline",
                "fs_main",
                SkinningDepthMode::EqualNoWrite,
                false,
            ));
        }
        if self.hdr_equal_pipeline.is_none() {
            self.hdr_equal_pipeline = Some(create_pipeline(
                device,
                &shader,
                &layout,
                self.hdr_color_format,
                "oncraft-skinning-hdr-prepass-pipeline",
                "fs_main",
                SkinningDepthMode::EqualNoWrite,
                false,
            ));
        }
        if self.depth_pipeline.is_none() {
            self.depth_pipeline = Some(create_depth_pipeline(device, &shader, &layout));
        }
    }

    /// Build the skinned velocity pipeline, bind group and instance buffer on
    /// the first non-empty frame that requests motion vectors. The bind group
    /// refers to the same palette storage buffer twice: current palettes are
    /// appended before previous palettes, and each draw carries absolute
    /// offsets for both ranges.
    fn ensure_velocity_resources(&mut self, device: &wgpu::Device) {
        if self.velocity_layout.is_none() {
            self.velocity_layout = Some(create_velocity_bind_group_layout(device));
        }
        if self.velocity_pipeline.is_none() {
            let layout = self
                .velocity_layout
                .as_ref()
                .expect("velocity layout was created above");
            let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: Some("oncraft-skinning-velocity-layout"),
                bind_group_layouts: &[Some(layout), Some(&self.material_bind_group_layout)],
                immediate_size: 0,
            });
            let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
                label: Some("oncraft-skinning-velocity-shader"),
                source: wgpu::ShaderSource::Wgsl(
                    include_str!("shaders/skinning_velocity.wgsl").into(),
                ),
            });
            self.velocity_pipeline = Some(device.create_render_pipeline(
                &wgpu::RenderPipelineDescriptor {
                    label: Some("oncraft-skinning-velocity-pipeline"),
                    layout: Some(&pipeline_layout),
                    vertex: wgpu::VertexState {
                        module: &shader,
                        entry_point: Some("vs_main"),
                        compilation_options: wgpu::PipelineCompilationOptions::default(),
                        buffers: &[
                            Some(skinned_vertex_layout()),
                            Some(skinned_velocity_instance_layout()),
                        ],
                    },
                    primitive: wgpu::PrimitiveState {
                        topology: wgpu::PrimitiveTopology::TriangleList,
                        strip_index_format: None,
                        front_face: wgpu::FrontFace::Ccw,
                        cull_mode: None,
                        ..Default::default()
                    },
                    depth_stencil: Some(wgpu::DepthStencilState {
                        format: DEPTH_FORMAT,
                        depth_write_enabled: Some(false),
                        depth_compare: Some(wgpu::CompareFunction::Equal),
                        stencil: wgpu::StencilState::default(),
                        bias: wgpu::DepthBiasState::default(),
                    }),
                    multisample: wgpu::MultisampleState::default(),
                    fragment: Some(wgpu::FragmentState {
                        module: &shader,
                        entry_point: Some("fs_main"),
                        compilation_options: wgpu::PipelineCompilationOptions::default(),
                        targets: &[Some(wgpu::ColorTargetState {
                            format: wgpu::TextureFormat::Rgba16Float,
                            blend: None,
                            write_mask: wgpu::ColorWrites::ALL,
                        })],
                    }),
                    multiview_mask: None,
                    cache: None,
                },
            ));
        }
        if self.velocity_bind_group.is_none() {
            if self.velocity_uniform.is_none() {
                self.velocity_uniform = Some(device.create_buffer(&wgpu::BufferDescriptor {
                    label: Some("oncraft-skinning-velocity-uniform"),
                    size: std::mem::size_of::<SkinningVelocityUniform>() as u64,
                    usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
                    mapped_at_creation: false,
                }));
            }
            if let (Some(layout), Some(uniform)) = (
                self.velocity_layout.as_ref(),
                self.velocity_uniform.as_ref(),
            ) {
                self.velocity_bind_group = Some(create_velocity_bind_group(
                    device,
                    layout,
                    uniform,
                    &self.palette_buffer,
                ));
            }
        }
        if self.velocity_instance_buffer.is_none() {
            self.velocity_instance_capacity = 64;
            self.velocity_instance_buffer = Some(create_velocity_instance_buffer(
                device,
                self.velocity_instance_capacity,
            ));
        }
    }

    fn ensure_velocity_instance_capacity(&mut self, device: &wgpu::Device, needed: usize) {
        if needed <= self.velocity_instance_capacity && self.velocity_instance_buffer.is_some() {
            return;
        }
        self.velocity_instance_capacity = needed.next_power_of_two().max(64);
        self.velocity_instance_buffer = Some(create_velocity_instance_buffer(
            device,
            self.velocity_instance_capacity,
        ));
    }

    fn ensure_palette_capacity(&mut self, device: &wgpu::Device, needed: usize) {
        if needed <= self.palette_capacity {
            return;
        }
        self.palette_capacity = needed.next_power_of_two().max(MAX_SKIN_JOINTS);
        self.palette_buffer = create_palette_buffer(device, self.palette_capacity);
        self.frame_bind_group = create_frame_bind_group(
            device,
            &self.frame_bind_group_layout,
            &self.frame_uniform,
            &self.palette_buffer,
        );
        if let (Some(layout), Some(uniform), Some(_)) = (
            &self.velocity_layout,
            &self.velocity_uniform,
            &self.velocity_bind_group,
        ) {
            self.velocity_bind_group = Some(create_velocity_bind_group(
                device,
                layout,
                uniform,
                &self.palette_buffer,
            ));
        }
        if let (Some(view), Some(sampler)) = (&self.shadow_view, &self.shadow_sampler) {
            self.shadow_frame_bind_group = Some(create_shadow_frame_bind_group(
                device,
                &self.shadow_frame_bind_group_layout,
                &self.frame_uniform,
                &self.palette_buffer,
                view,
                sampler,
            ));
        }
    }

    fn ensure_material_uniform_capacity(&mut self, device: &wgpu::Device, needed: usize) {
        if needed <= self.material_uniform_capacity {
            return;
        }
        self.material_uniform_capacity = needed.next_power_of_two().max(64);
        self.material_uniform = create_material_uniform_buffer(
            device,
            self.material_uniform_capacity,
            self.material_uniform_stride,
        );
    }

    fn ensure_instance_capacity(&mut self, device: &wgpu::Device, needed: usize) {
        if needed <= self.instance_capacity {
            return;
        }
        self.instance_capacity = needed.next_power_of_two().max(64);
        self.instance_buffer = create_instance_buffer(device, self.instance_capacity);
    }
}

fn align_up(value: u64, alignment: u64) -> u64 {
    let alignment = alignment.max(1);
    value.div_ceil(alignment) * alignment
}

fn create_material_uniform_buffer(
    device: &wgpu::Device,
    slots: usize,
    stride: u64,
) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-skinning-material-uniform"),
        size: (slots.max(1) as u64) * stride.max(1),
        usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn skinned_mesh_center(mesh: &SkinnedMesh) -> Vec3 {
    let mut center = Vec3::ZERO;
    for vertex in &mesh.vertices {
        center += Vec3::from_array(vertex.position);
    }
    center / mesh.vertices.len().max(1) as f32
}

fn cache_skinned_texture(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    draw_index: usize,
    cache: &mut BTreeMap<usize, CachedSkinnedTexture>,
    used: &mut BTreeSet<usize>,
    texture: Option<&Arc<ModelTexture>>,
) -> Result<Option<usize>, SkinningError> {
    let Some(texture) = texture else {
        return Ok(None);
    };
    let key = Arc::as_ptr(texture) as usize;
    used.insert(key);
    if let std::collections::btree_map::Entry::Vacant(entry) = cache.entry(key) {
        let gpu =
            upload_texture(device, queue, texture).map_err(|_| SkinningError::InvalidMaterial {
                draw: draw_index,
                reason: "texture upload failed",
            })?;
        entry.insert(CachedSkinnedTexture {
            _source: Arc::clone(texture),
            gpu,
        });
    }
    Ok(Some(key))
}

fn skinned_texture_entry<'a>(
    binding: u32,
    slot: Option<&'a GpuModelTexture>,
    fallback_view: &'a wgpu::TextureView,
) -> wgpu::BindGroupEntry<'a> {
    wgpu::BindGroupEntry {
        binding,
        resource: wgpu::BindingResource::TextureView(
            slot.map_or(fallback_view, |texture| &texture.view),
        ),
    }
}

fn skinned_sampler_entry<'a>(
    binding: u32,
    slot: Option<&'a GpuModelTexture>,
    fallback_sampler: &'a wgpu::Sampler,
) -> wgpu::BindGroupEntry<'a> {
    wgpu::BindGroupEntry {
        binding,
        resource: wgpu::BindingResource::Sampler(
            slot.map_or(fallback_sampler, |texture| &texture.sampler),
        ),
    }
}

fn create_skinned_material_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    textures: [Option<&GpuModelTexture>; 5],
    fallback: &FallbackTexture,
    uniform: &wgpu::Buffer,
) -> wgpu::BindGroup {
    let [base, normal, metallic_roughness, occlusion, emissive] = textures;
    let entries = [
        skinned_texture_entry(0, base, &fallback.white_srgb_view),
        skinned_sampler_entry(1, base, &fallback.sampler),
        skinned_texture_entry(2, normal, &fallback.normal_view),
        skinned_sampler_entry(3, normal, &fallback.sampler),
        skinned_texture_entry(4, metallic_roughness, &fallback.white_linear_view),
        skinned_sampler_entry(5, metallic_roughness, &fallback.sampler),
        skinned_texture_entry(6, occlusion, &fallback.white_linear_view),
        skinned_sampler_entry(7, occlusion, &fallback.sampler),
        skinned_texture_entry(8, emissive, &fallback.white_srgb_view),
        skinned_sampler_entry(9, emissive, &fallback.sampler),
        wgpu::BindGroupEntry {
            binding: 10,
            resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                buffer: uniform,
                offset: 0,
                size: wgpu::BufferSize::new(std::mem::size_of::<PackedModelMaterial>() as u64),
            }),
        },
    ];
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-skinning-material-bg"),
        layout,
        entries: &entries,
    })
}

fn create_skinned_custom_material_bind_group(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    layout: &wgpu::BindGroupLayout,
    textures: [Option<&GpuModelTexture>; 5],
    fallback: &FallbackTexture,
    params: &[[f32; 4]; crate::shader_material::MAX_PARAMETERS],
) -> wgpu::BindGroup {
    let params_buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-skinning-custom-params"),
        size: (std::mem::size_of::<[f32; 4]>() * crate::shader_material::MAX_PARAMETERS) as u64,
        usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    queue.write_buffer(&params_buffer, 0, bytemuck::cast_slice(params));
    let [base, normal, metallic_roughness, occlusion, emissive] = textures;
    let mut entries: Vec<wgpu::BindGroupEntry<'_>> = vec![
        skinned_texture_entry(0, base, &fallback.white_srgb_view),
        skinned_sampler_entry(1, base, &fallback.sampler),
        skinned_texture_entry(2, normal, &fallback.normal_view),
        skinned_sampler_entry(3, normal, &fallback.sampler),
        skinned_texture_entry(4, metallic_roughness, &fallback.white_linear_view),
        skinned_sampler_entry(5, metallic_roughness, &fallback.sampler),
        skinned_texture_entry(6, occlusion, &fallback.white_linear_view),
        skinned_sampler_entry(7, occlusion, &fallback.sampler),
        skinned_texture_entry(8, emissive, &fallback.white_srgb_view),
        skinned_sampler_entry(9, emissive, &fallback.sampler),
    ];
    entries.push(wgpu::BindGroupEntry {
        binding: 10,
        resource: params_buffer.as_entire_binding(),
    });
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-skinning-custom-material-bg"),
        layout,
        entries: &entries,
    })
}

fn create_palette_buffer(device: &wgpu::Device, joints: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-skinning-palette"),
        size: (joints.max(1) * std::mem::size_of::<GpuBoneMatrix>()) as u64,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn create_instance_buffer(device: &wgpu::Device, instances: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-skinning-instances"),
        size: (instances.max(1) * SKINNED_INSTANCE_BYTES) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn create_velocity_instance_buffer(device: &wgpu::Device, instances: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-skinning-velocity-instances"),
        size: (instances.max(1) * SKINNED_VELOCITY_INSTANCE_BYTES) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

/// Group 0 for the skinned velocity shader: one frame uniform plus the palette
/// storage bound twice (current and previous ranges of the same buffer).
fn create_velocity_bind_group_layout(device: &wgpu::Device) -> wgpu::BindGroupLayout {
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("oncraft-skinning-velocity-bgl"),
        entries: &[
            wgpu::BindGroupLayoutEntry {
                binding: 0,
                visibility: wgpu::ShaderStages::VERTEX,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: None,
                },
                count: None,
            },
            wgpu::BindGroupLayoutEntry {
                binding: 1,
                visibility: wgpu::ShaderStages::VERTEX,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Storage { read_only: true },
                    has_dynamic_offset: false,
                    min_binding_size: None,
                },
                count: None,
            },
            wgpu::BindGroupLayoutEntry {
                binding: 2,
                visibility: wgpu::ShaderStages::VERTEX,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Storage { read_only: true },
                    has_dynamic_offset: false,
                    min_binding_size: None,
                },
                count: None,
            },
        ],
    })
}

fn create_velocity_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    uniform: &wgpu::Buffer,
    palette_buffer: &wgpu::Buffer,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-skinning-velocity-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: uniform.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: palette_buffer.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: palette_buffer.as_entire_binding(),
            },
        ],
    })
}

fn create_frame_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    frame_uniform: &wgpu::Buffer,
    palette_buffer: &wgpu::Buffer,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-skinning-frame-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: frame_uniform.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: palette_buffer.as_entire_binding(),
            },
        ],
    })
}

fn create_shadow_frame_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    frame_uniform: &wgpu::Buffer,
    palette_buffer: &wgpu::Buffer,
    shadow_view: &wgpu::TextureView,
    shadow_sampler: &wgpu::Sampler,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-skinning-shadow-frame-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: frame_uniform.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: palette_buffer.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::TextureView(shadow_view),
            },
            wgpu::BindGroupEntry {
                binding: 3,
                resource: wgpu::BindingResource::Sampler(shadow_sampler),
            },
        ],
    })
}

/// Errors produced by CPU validation and palette composition.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum SkinningError {
    /// A mesh has no vertices or no indices.
    EmptyMesh,
    /// `joint_count` is zero or above [`MAX_SKIN_JOINTS`].
    InvalidJointCount { joint_count: u32 },
    /// The index list cannot be split into whole triangles.
    IndexCountNotTriangle { index_count: usize },
    /// An index points past the mesh vertex list.
    IndexOutOfRange { index: u32, vertex_count: usize },
    /// Per-vertex position/normal/uv/weight/joint validation failed.
    InvalidVertex { vertex: usize, reason: &'static str },
    /// An empty bone palette was supplied.
    EmptyPalette,
    /// The palette has more than [`MAX_SKIN_JOINTS`] entries.
    PaletteTooLarge { joints: usize },
    /// Transform and inverse-bind lists (or mesh and draw) disagree.
    PaletteLengthMismatch { expected: usize, actual: usize },
    /// A local, world or inverse-bind matrix contains NaN or infinity.
    NonFiniteTransform { index: usize },
    /// A parent index is neither `-1` nor a valid bone index.
    ParentOutOfRange {
        bone: usize,
        parent: i32,
        bone_count: usize,
    },
    /// The parent graph contains a cycle.
    ParentCycle { bone: usize },
    /// A draw references a mesh that is not in the frame.
    MeshHandleOutOfRange { handle: u32, mesh_count: usize },
    /// A draw model matrix contains NaN or infinity.
    NonFiniteModel { draw: usize },
    /// A draw palette matrix contains NaN or infinity.
    NonFinitePalette { draw: usize, joint: usize },
    /// A draw's material factors or optional PBR material extension is invalid.
    InvalidMaterial { draw: usize, reason: &'static str },
}

impl std::fmt::Display for SkinningError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::EmptyMesh => write!(formatter, "skinned mesh has no geometry"),
            Self::InvalidJointCount { joint_count } => write!(
                formatter,
                "joint count {joint_count} is outside 1..={MAX_SKIN_JOINTS}"
            ),
            Self::IndexCountNotTriangle { index_count } => {
                write!(
                    formatter,
                    "index count {index_count} is not a whole triangle list"
                )
            }
            Self::IndexOutOfRange {
                index,
                vertex_count,
            } => write!(
                formatter,
                "index {index} is out of range for {vertex_count} vertices"
            ),
            Self::InvalidVertex { vertex, reason } => {
                write!(formatter, "vertex {vertex}: {reason}")
            }
            Self::EmptyPalette => write!(formatter, "bone palette is empty"),
            Self::PaletteTooLarge { joints } => {
                write!(
                    formatter,
                    "bone palette has {joints} joints, max {MAX_SKIN_JOINTS}"
                )
            }
            Self::PaletteLengthMismatch { expected, actual } => {
                write!(
                    formatter,
                    "expected {expected} palette entries, got {actual}"
                )
            }
            Self::NonFiniteTransform { index } => {
                write!(formatter, "transform {index} is not finite")
            }
            Self::ParentOutOfRange {
                bone,
                parent,
                bone_count,
            } => write!(
                formatter,
                "bone {bone} has parent {parent}, outside -1..{bone_count}"
            ),
            Self::ParentCycle { bone } => write!(formatter, "parent cycle at bone {bone}"),
            Self::MeshHandleOutOfRange { handle, mesh_count } => write!(
                formatter,
                "mesh handle {handle} is out of range for {mesh_count} meshes"
            ),
            Self::NonFiniteModel { draw } => write!(formatter, "draw {draw} model is not finite"),
            Self::NonFinitePalette { draw, joint } => {
                write!(formatter, "draw {draw} palette joint {joint} is not finite")
            }
            Self::InvalidMaterial { draw, reason } => {
                write!(formatter, "draw {draw} material: {reason}")
            }
        }
    }
}

impl std::error::Error for SkinningError {}

#[cfg(test)]
mod tests {
    use super::*;

    fn draw(id: &str, mesh: u32, model: Mat4, palette: Vec<Mat4>) -> SkinnedDraw {
        SkinnedDraw::new(
            id,
            SkinnedMeshHandle::new(mesh),
            model,
            Material::default(),
            palette,
        )
    }

    #[test]
    fn first_frame_and_missing_ids_start_with_zero_object_velocity() {
        let mut history = SkinnedMotionHistory::default();
        let model = Mat4::from_translation(Vec3::new(1.0, 2.0, 3.0));
        let palette = vec![Mat4::IDENTITY, Mat4::from_rotation_z(0.3)];
        let first = history.sample(&[draw("a", 0, model, palette.clone())]);
        assert_eq!(model, first[0].previous_model);
        assert_eq!(palette, first[0].previous_palette);
        assert_eq!(vec!["a"], history.ids());

        // The next frame only knows "b": it is a first appearance again.
        let other_model = Mat4::from_translation(Vec3::new(-4.0, 0.0, 0.0));
        let other_palette = vec![Mat4::IDENTITY, Mat4::IDENTITY];
        let second = history.sample(&[draw("b", 0, other_model, other_palette.clone())]);
        assert_eq!(other_model, second[0].previous_model);
        assert_eq!(other_palette, second[0].previous_palette);
        assert_eq!(vec!["b"], history.ids(), "vanished ids must be dropped");
    }

    #[test]
    fn model_only_movement_reuses_the_previous_model_and_palette() {
        let mut history = SkinnedMotionHistory::default();
        let palette = vec![Mat4::IDENTITY, Mat4::from_rotation_x(0.2)];
        let first_model = Mat4::from_translation(Vec3::new(0.0, 0.0, 0.0));
        history.sample(&[draw("a", 0, first_model, palette.clone())]);

        let current_model = Mat4::from_translation(Vec3::new(0.5, 0.0, 0.0));
        let sample = history.sample(&[draw("a", 0, current_model, palette.clone())]);
        assert_eq!(first_model, sample[0].previous_model);
        assert_eq!(palette, sample[0].previous_palette);
    }

    #[test]
    fn palette_only_movement_reuses_the_previous_palette() {
        let mut history = SkinnedMotionHistory::default();
        let model = Mat4::from_translation(Vec3::new(2.0, 0.0, 0.0));
        let first_palette = vec![Mat4::IDENTITY, Mat4::IDENTITY];
        history.sample(&[draw("a", 0, model, first_palette.clone())]);

        let current_palette = vec![Mat4::IDENTITY, Mat4::from_rotation_z(0.7)];
        let sample = history.sample(&[draw("a", 0, model, current_palette.clone())]);
        assert_eq!(model, sample[0].previous_model, "model did not move");
        assert_eq!(first_palette, sample[0].previous_palette);
    }

    #[test]
    fn duplicate_ids_use_one_history_entry_and_last_input_wins() {
        let mut history = SkinnedMotionHistory::default();
        let first = draw(
            "dup",
            0,
            Mat4::from_translation(Vec3::X),
            vec![Mat4::IDENTITY],
        );
        let second = draw(
            "dup",
            0,
            Mat4::from_translation(Vec3::Y),
            vec![Mat4::IDENTITY],
        );
        let samples = history.sample(&[first.clone(), second.clone()]);
        // First frame: every duplicate starts at its own current pose.
        assert_eq!(first.model, samples[0].previous_model);
        assert_eq!(second.model, samples[1].previous_model);
        assert_eq!(1, history.len(), "duplicates share one id entry");

        // Next frame: both occurrences sample the last input of the previous
        // frame, not whichever duplicate happened to be processed first.
        let current = draw(
            "dup",
            0,
            Mat4::from_translation(Vec3::Z),
            vec![Mat4::IDENTITY],
        );
        let samples = history.sample(&[current.clone(), current]);
        assert_eq!(second.model, samples[0].previous_model);
        assert_eq!(second.model, samples[1].previous_model);
        assert_eq!(vec!["dup"], history.ids());
    }

    #[test]
    fn changed_mesh_or_palette_length_falls_back_to_current() {
        let mut history = SkinnedMotionHistory::default();
        let model = Mat4::from_translation(Vec3::X);
        history.sample(&[
            draw("a", 0, model, vec![Mat4::IDENTITY, Mat4::IDENTITY]),
            draw("b", 0, model, vec![Mat4::IDENTITY, Mat4::IDENTITY]),
        ]);

        let palette = vec![Mat4::IDENTITY, Mat4::IDENTITY, Mat4::IDENTITY];
        let samples = history.sample(&[
            // Same id, different mesh: cannot reuse the previous palette.
            draw("a", 1, model, palette.clone()),
            // Same id/mesh, different joint count: also falls back.
            draw("b", 0, model, palette.clone()),
        ]);
        assert_eq!(model, samples[0].previous_model);
        assert_eq!(palette, samples[0].previous_palette);
        assert_eq!(model, samples[1].previous_model);
        assert_eq!(palette, samples[1].previous_palette);
    }

    #[test]
    fn cache_ids_are_sorted_and_cleared_deterministically() {
        let mut history = SkinnedMotionHistory::default();
        history.sample(&[
            draw("zeta", 0, Mat4::IDENTITY, vec![Mat4::IDENTITY]),
            draw("alpha", 0, Mat4::IDENTITY, vec![Mat4::IDENTITY]),
            draw("mike", 0, Mat4::IDENTITY, vec![Mat4::IDENTITY]),
        ]);
        assert_eq!(vec!["alpha", "mike", "zeta"], history.ids());

        history.clear();
        assert_eq!(0, history.len());
        assert!(history.ids().is_empty());
    }

    #[test]
    fn blend_draws_are_not_counted_as_shadow_casters() {
        use crate::shadow::CsmSettings;
        use wgpu::{
            DeviceDescriptor, ExperimentalFeatures, Features, Limits, MemoryHints,
            RequestAdapterOptions, Trace,
        };

        let instance = crate::device::create_instance(crate::device::NativeBackend::Noop);
        let adapter = pollster::block_on(instance.request_adapter(&RequestAdapterOptions {
            power_preference: wgpu::PowerPreference::LowPower,
            compatible_surface: None,
            force_fallback_adapter: false,
            apply_limit_buckets: false,
        }))
        .expect("NOOP adapter");
        let (device, queue) = pollster::block_on(adapter.request_device(&DeviceDescriptor {
            label: Some("oncraft-skinning-shadow-count-test"),
            required_features: Features::empty(),
            required_limits: Limits::default(),
            experimental_features: ExperimentalFeatures::disabled(),
            memory_hints: MemoryHints::Performance,
            trace: Trace::Off,
        }))
        .expect("NOOP device");

        let shadow = ShadowRenderer::new(
            &device,
            CsmSettings {
                resolution: 64,
                ..CsmSettings::default()
            },
        );
        let mut renderer = SkinningRenderer::new(
            &device,
            wgpu::TextureFormat::Rgba8UnormSrgb,
            wgpu::TextureFormat::Rgba16Float,
        );
        renderer.set_shadow_resources(&shadow);

        let mesh = crate::skinning::bar_mesh();
        let mut mask = draw("mask", 0, Mat4::IDENTITY, vec![Mat4::IDENTITY; 2]);
        mask.material.alpha_cutoff = 0.5;
        let blend = draw("blend", 0, Mat4::IDENTITY, vec![Mat4::IDENTITY; 2]).with_pbr(Some(
            crate::skinning::SkinnedPbrMaterial {
                alpha_mode: crate::model_scene::ModelAlphaMode::Blend,
                ..crate::skinning::SkinnedPbrMaterial::default()
            },
        ));
        let frame = SkinnedFrame::with_content(
            DirectionalLight::default(),
            vec![mesh],
            vec![
                draw("opaque", 0, Mat4::IDENTITY, vec![Mat4::IDENTITY; 2]),
                mask,
                blend,
            ],
        );
        let csm = CsmFrame {
            cascade_count: 1,
            ..CsmFrame::default()
        };
        renderer
            .prepare_with_shadow(
                &device,
                &queue,
                Mat4::IDENTITY,
                Vec3::new(0.0, 0.0, 4.0),
                &frame,
                Some(&csm),
            )
            .expect("prepare with shared CSM");
        assert!(renderer.shadow_active());
        assert_eq!(3, renderer.draw_count());
        assert_eq!(
            2,
            renderer.shadow_caster_count(),
            "only opaque and masked draws cast shadows"
        );

        let blend_only = SkinnedFrame::with_content(
            DirectionalLight::default(),
            vec![crate::skinning::bar_mesh()],
            vec![
                draw("blend", 0, Mat4::IDENTITY, vec![Mat4::IDENTITY; 2]).with_pbr(Some(
                    crate::skinning::SkinnedPbrMaterial {
                        alpha_mode: crate::model_scene::ModelAlphaMode::Blend,
                        ..crate::skinning::SkinnedPbrMaterial::default()
                    },
                )),
            ],
        );
        renderer
            .prepare_with_shadow(
                &device,
                &queue,
                Mat4::IDENTITY,
                Vec3::new(0.0, 0.0, 4.0),
                &blend_only,
                Some(&csm),
            )
            .expect("prepare blend-only CSM frame");
        assert!(renderer.shadow_active());
        assert_eq!(0, renderer.shadow_caster_count());
    }
}
