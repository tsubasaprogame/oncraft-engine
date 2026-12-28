//! Static imported-model scene runtime.
//!
//! The glTF/GLB importer (`oncraft-render-import`) produces an
//! [`ImportedScene`](https://docs.rs/oncraft-render-import) JSON document. This
//! module is the renderer half: it accepts a small, already-flattened CPU scene
//! (meshes, materials, textures and node world transforms) and uploads it to
//! wgpu once. Nothing is uploaded per frame; `prepare` only refreshes the frame
//! uniform.
//!
//! The dedicated pipeline covers the core glTF metallic-roughness material:
//!
//! * one directional light, base-colour / metallic-roughness / normal /
//!   occlusion / emissive textures, normal scale, occlusion strength,
//!   double-sided rendering and opaque / mask / blend alpha modes;
//! * camera and depth come from the main renderer (`view_proj` and the shared
//!   depth attachment), so imported meshes depth-test against ships and
//!   terrain;
//! * no skinning, animation, morph targets, Draco or meshopt-compressed glTF.
//!
//! The scene is static: node transforms are baked into [`ModelDraw::model`]
//! when the scene is built, so a future animation path can replace the draw
//! matrix without changing the GPU layout. Draws are encoded after the existing
//! PBR node, reusing its colour target and depth buffer.

use std::collections::{BTreeMap, BTreeSet};

use bytemuck::{Pod, Zeroable};
use glam::{Mat3, Mat4, Vec3};

use crate::culling::Frustum;
use crate::model_asset::{generate_mip_chain, TextureAsset};
use crate::pbr::DirectionalLight;
use crate::renderer::DEPTH_FORMAT;
use crate::scene::{Vertex, VERTEX_BYTES};
use crate::shadow::{CsmFrame, ShadowRenderer, CASCADE_COUNT};

/// Maximum number of vertices one imported mesh may contain.
pub const MAX_MODEL_VERTICES: usize = 4_000_000;
/// Maximum number of indices one imported mesh may contain.
pub const MAX_MODEL_INDICES: usize = 12_000_000;
/// Upper bound on the number of draw calls a single scene may contain.
pub const MAX_MODEL_DRAWS: usize = 65_536;
/// Upper bound on dynamic model instances accepted in one frame.
pub const MAX_MODEL_INSTANCES: usize = 65_536;

/// How texture coordinates wrap.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ModelWrap {
    Repeat,
    ClampToEdge,
    MirrorRepeat,
}

impl ModelWrap {
    fn address_mode(self) -> wgpu::AddressMode {
        match self {
            Self::Repeat => wgpu::AddressMode::Repeat,
            Self::ClampToEdge => wgpu::AddressMode::ClampToEdge,
            Self::MirrorRepeat => wgpu::AddressMode::MirrorRepeat,
        }
    }
}

/// Texture sampling filter from the source sampler.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ModelFilter {
    Nearest,
    Linear,
}

impl ModelFilter {
    fn filter_mode(self) -> wgpu::FilterMode {
        match self {
            Self::Nearest => wgpu::FilterMode::Nearest,
            Self::Linear => wgpu::FilterMode::Linear,
        }
    }

    fn mipmap_filter(self) -> wgpu::MipmapFilterMode {
        // Imported assets are minified; a linear mip filter keeps them readable
        // without a runtime sampler LOD bias.
        match self {
            Self::Nearest => wgpu::MipmapFilterMode::Nearest,
            Self::Linear => wgpu::MipmapFilterMode::Linear,
        }
    }
}

/// One RGBA8 texture uploaded for the scene.
#[derive(Debug, Clone, PartialEq)]
pub struct ModelTexture {
    pub width: u32,
    pub height: u32,
    /// Tightly packed row-major RGBA8 (`width * height * 4` bytes).
    pub rgba: Vec<u8>,
    pub wrap_s: ModelWrap,
    pub wrap_t: ModelWrap,
    pub mag_filter: ModelFilter,
    pub min_filter: ModelFilter,
    /// `true` uploads as `Rgba8UnormSrgb` and decodes on sample (base colour,
    /// emissive); `false` keeps raw linear values (normal, metallic-roughness,
    /// occlusion).
    pub srgb: bool,
}

/// How imported geometry treats the base-colour alpha channel.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ModelAlphaMode {
    /// Alpha is ignored and the surface is fully opaque.
    Opaque,
    /// Fragments below [`ModelMaterial::alpha_cutoff`] are discarded.
    Mask,
    /// Source-over blending; drawn after opaque geometry without depth writes.
    Blend,
}

impl ModelAlphaMode {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Opaque => "opaque",
            Self::Mask => "mask",
            Self::Blend => "blend",
        }
    }
}

/// One CPU material. `base_color` is linear RGBA, as glTF stores it.
#[derive(Debug, Clone, PartialEq)]
pub struct ModelMaterial {
    pub base_color: [f32; 4],
    pub metallic: f32,
    pub roughness: f32,
    pub emissive: [f32; 3],
    /// Index into [`ModelScene::textures`]; `None` uses the white fallback.
    pub base_color_texture: Option<usize>,
    /// glTF metallic-roughness texture: `G` roughness, `B` metallic.
    pub metallic_roughness_texture: Option<usize>,
    /// Tangent-space normal map; sampled with a derivative cotangent frame.
    pub normal_texture: Option<usize>,
    /// Multiplier for the normal map `X`/`Y` components (glTF default `1.0`).
    pub normal_scale: f32,
    /// Ambient-occlusion texture (`R` channel).
    pub occlusion_texture: Option<usize>,
    /// How strongly occlusion darkens ambient light (`0..=1`, default `1.0`).
    pub occlusion_strength: f32,
    /// Emissive texture, multiplied by `emissive`.
    pub emissive_texture: Option<usize>,
    /// Mask cutoff in `0..=1`. Only consulted when `alpha_mode` is
    /// [`ModelAlphaMode::Mask`].
    pub alpha_cutoff: f32,
    pub alpha_mode: ModelAlphaMode,
    /// Render back faces and flip their shading normal.
    pub double_sided: bool,
    /// Two-sided foliage shading: render both faces with the same geometric
    /// normal (no back-face flip) and wrapped diffuse (`abs(N*L)`), so both
    /// sides of a billboard respond identically to light.
    pub foliage: bool,
    /// Optional validated custom WGSL shader. When set, the renderer uses a
    /// dedicated pipeline (same vertex/instance ABI) instead of built-in PBR.
    /// Runtime pipeline hookup is a follow-up; the field is carried through
    /// scene loading/material overrides for deterministic selection.
    pub custom_shader: Option<std::sync::Arc<crate::shader_material::CustomShaderSpec>>,
}

impl Default for ModelMaterial {
    fn default() -> Self {
        Self {
            base_color: [0.8, 0.8, 0.8, 1.0],
            metallic: 0.0,
            roughness: 0.55,
            emissive: [0.0; 3],
            base_color_texture: None,
            metallic_roughness_texture: None,
            normal_texture: None,
            normal_scale: 1.0,
            occlusion_texture: None,
            occlusion_strength: 1.0,
            emissive_texture: None,
            alpha_cutoff: 0.0,
            alpha_mode: ModelAlphaMode::Opaque,
            double_sided: false,
            foliage: false,
            custom_shader: None,
        }
    }
}

/// One indexed triangle mesh, shared by every node that references it.
#[derive(Debug, Clone, PartialEq)]
pub struct ModelMesh {
    pub vertices: Vec<Vertex>,
    pub indices: Vec<u32>,
}

impl ModelMesh {
    pub fn triangle_count(&self) -> u32 {
        (self.indices.len() / 3) as u32
    }

    pub fn bounds(&self) -> ([f32; 3], [f32; 3]) {
        let mut min = [f32::INFINITY; 3];
        let mut max = [f32::NEG_INFINITY; 3];
        for vertex in &self.vertices {
            for axis in 0..3 {
                min[axis] = min[axis].min(vertex.position[axis]);
                max[axis] = max[axis].max(vertex.position[axis]);
            }
        }
        (min, max)
    }
}

/// One render-space draw: a mesh, a material and a baked node world transform.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ModelDraw {
    pub mesh: usize,
    pub material: usize,
    pub model: Mat4,
}

/// CPU scene handed to [`crate::WgpuRenderer::set_model_scene`].
#[derive(Debug, Clone, Default, PartialEq)]
pub struct ModelScene {
    pub meshes: Vec<ModelMesh>,
    pub materials: Vec<ModelMaterial>,
    pub textures: Vec<ModelTexture>,
    pub draws: Vec<ModelDraw>,
}

/// Aggregate counters reported after a scene was accepted.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct ModelSceneStats {
    pub meshes: u32,
    pub materials: u32,
    pub textures: u32,
    pub draws: u32,
    pub vertices: u64,
    pub triangles: u64,
    pub texture_bytes: u64,
}

/// One dynamic instance of a registered model, in render space.
///
/// `model` must already be in the same space as the frame view-projection:
/// callers that use a camera-relative `CameraFrame` should pre-translate it
/// with `CameraFrame::render_model`, exactly like a `PbrDraw`. Positions are
/// converted from `f64` world metres after the render origin is subtracted.
#[derive(Debug, Clone, PartialEq)]
pub struct ModelInstanceDraw {
    /// Stable instance id, used for diagnostics only.
    pub id: String,
    /// Registered model id (`--model <id>=<path>`).
    pub model_id: String,
    /// Instance transform relative to the registered model's own node graph.
    pub model: Mat4,
    /// Multiplicative sRGB tint; white is neutral.
    pub tint: [f32; 4],
    /// Linear RGB added to the material emissive.
    pub emissive: [f32; 3],
    /// Optional prevalidated custom shader override (resolved from a local registry).
    pub custom_shader: Option<std::sync::Arc<crate::shader_material::CustomShaderSpec>>,
}

impl ModelInstanceDraw {
    /// A neutral instance: white tint and no extra emissive.
    pub fn new(id: impl Into<String>, model_id: impl Into<String>, model: Mat4) -> Self {
        Self {
            id: id.into(),
            model_id: model_id.into(),
            model,
            tint: [1.0; 4],
            emissive: [0.0; 3],
            custom_shader: None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub(crate) struct ShaderGroupKey {
    pub name: String,
    pub abi: String,
    pub blend: String,
    pub cull: String,
    pub velocity: String,
    pub wgsl_len: usize,
    pub wgsl_hash: u64,
}

pub(crate) fn shader_group_key(spec: &crate::shader_material::CustomShaderSpec) -> ShaderGroupKey {
    use std::hash::{Hash, Hasher};
    let mut hasher = std::collections::hash_map::DefaultHasher::new();
    spec.wgsl.hash(&mut hasher);
    for row in spec.parameters {
        for value in row {
            value.to_bits().hash(&mut hasher);
        }
    }
    ShaderGroupKey {
        name: spec.name.clone(),
        abi: format!("{:?}", spec.abi),
        blend: format!("{:?}", spec.blend),
        cull: format!("{:?}", spec.cull),
        velocity: format!("{:?}", spec.velocity),
        wgsl_len: spec.wgsl.len(),
        wgsl_hash: hasher.finish(),
    }
}

pub(crate) fn effective_model_custom_shader(
    instance_shader: Option<&std::sync::Arc<crate::shader_material::CustomShaderSpec>>,
    material_shader: Option<&std::sync::Arc<crate::shader_material::CustomShaderSpec>>,
) -> Option<std::sync::Arc<crate::shader_material::CustomShaderSpec>> {
    if let Some(spec) = instance_shader {
        if spec.abi == crate::shader_material::ShaderMaterialAbi::ModelScene {
            return Some(spec.clone());
        }
        // Incompatible override: fall back to material shader.
    }
    material_shader.cloned()
}

/// Grouping key for explicit valid instance override only.
/// None means "no valid override" (material path), so override and non-override
/// instances never batch together.
pub(crate) fn instance_override_shader_group_key(
    instance_shader: Option<&std::sync::Arc<crate::shader_material::CustomShaderSpec>>,
) -> Option<ShaderGroupKey> {
    instance_shader
        .filter(|spec| spec.abi == crate::shader_material::ShaderMaterialAbi::ModelScene)
        .map(|spec| shader_group_key(spec))
}

pub(crate) fn effective_model_shader_group_key(
    instance_shader: Option<&std::sync::Arc<crate::shader_material::CustomShaderSpec>>,
    material_shader: Option<&std::sync::Arc<crate::shader_material::CustomShaderSpec>>,
) -> Option<ShaderGroupKey> {
    effective_model_custom_shader(instance_shader, material_shader)
        .as_ref()
        .map(|spec| shader_group_key(spec))
}

/// All dynamic model instances for one frame.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct ModelInstanceFrame {
    pub instances: Vec<ModelInstanceDraw>,
}

impl ModelInstanceFrame {
    pub fn with_instances(instances: Vec<ModelInstanceDraw>) -> Self {
        Self { instances }
    }

    pub fn is_empty(&self) -> bool {
        self.instances.is_empty()
    }
}

/// Counters reported after a dynamic instance frame was accepted.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct ModelInstanceStats {
    /// Models registered on the renderer at the time of the frame.
    pub registered_models: u32,
    /// Accepted instances (one per protocol instance, before draw expansion).
    pub instances: u32,
    /// Encoded draw calls (one per model draw that has at least one instance).
    pub draw_calls: u32,
    /// Draw × instance pairs actually submitted to the GPU.
    pub instance_draws: u32,
    /// Triangles submitted by the dynamic path.
    pub triangles: u64,
    /// Instances skipped because of a non-finite transform or the hard cap.
    pub skipped_instances: u32,
    /// Instances skipped because their `modelId` was not registered.
    pub skipped_unknown_models: u32,
}

impl ModelScene {
    pub fn stats(&self) -> ModelSceneStats {
        ModelSceneStats {
            meshes: self.meshes.len() as u32,
            materials: self.materials.len() as u32,
            textures: self.textures.len() as u32,
            draws: self.draws.len() as u32,
            vertices: self
                .meshes
                .iter()
                .map(|mesh| mesh.vertices.len() as u64)
                .sum(),
            triangles: self
                .meshes
                .iter()
                .map(|mesh| mesh.triangle_count() as u64)
                .sum(),
            texture_bytes: self
                .textures
                .iter()
                .map(|texture| texture.rgba.len() as u64)
                .sum(),
        }
    }

    /// Reject scenes the GPU path cannot represent. This is pure CPU work and
    /// runs before any GPU object is created, so a malformed scene returns a
    /// clear error instead of panicking inside wgpu.
    pub fn validate(&self) -> Result<(), ModelSceneError> {
        if self.meshes.is_empty() && !self.draws.is_empty() {
            return Err(ModelSceneError::EmptyScene(
                "draws reference a scene without meshes",
            ));
        }
        if self.draws.len() > MAX_MODEL_DRAWS {
            return Err(ModelSceneError::TooManyDraws {
                count: self.draws.len(),
                max: MAX_MODEL_DRAWS,
            });
        }
        for (index, mesh) in self.meshes.iter().enumerate() {
            if mesh.vertices.is_empty() {
                return Err(ModelSceneError::EmptyMesh(index));
            }
            if mesh.vertices.len() > MAX_MODEL_VERTICES {
                return Err(ModelSceneError::TooManyVertices {
                    mesh: index,
                    count: mesh.vertices.len(),
                    max: MAX_MODEL_VERTICES,
                });
            }
            if mesh.indices.is_empty() || !mesh.indices.len().is_multiple_of(3) {
                return Err(ModelSceneError::InvalidIndices {
                    mesh: index,
                    detail: format!(
                        "index count {} is not a non-zero multiple of 3",
                        mesh.indices.len()
                    ),
                });
            }
            if mesh.indices.len() > MAX_MODEL_INDICES {
                return Err(ModelSceneError::InvalidIndices {
                    mesh: index,
                    detail: format!(
                        "index count {} exceeds the limit {MAX_MODEL_INDICES}",
                        mesh.indices.len()
                    ),
                });
            }
            for (vertex_index, vertex) in mesh.vertices.iter().enumerate() {
                if !vertex.position.iter().all(|value| value.is_finite())
                    || !vertex.normal.iter().all(|value| value.is_finite())
                    || !vertex.uv.iter().all(|value| value.is_finite())
                {
                    return Err(ModelSceneError::NonFiniteVertex {
                        mesh: index,
                        vertex: vertex_index,
                    });
                }
            }
            for (offset, index_value) in mesh.indices.iter().enumerate() {
                if *index_value as usize >= mesh.vertices.len() {
                    return Err(ModelSceneError::IndexOutOfRange {
                        mesh: index,
                        offset,
                        index: *index_value,
                        vertices: mesh.vertices.len(),
                    });
                }
            }
        }
        for (index, texture) in self.textures.iter().enumerate() {
            if texture.width == 0 || texture.height == 0 {
                return Err(ModelSceneError::EmptyTexture(index));
            }
            let expected = u64::from(texture.width)
                .checked_mul(u64::from(texture.height))
                .and_then(|pixels| pixels.checked_mul(4))
                .ok_or(ModelSceneError::ArithmeticOverflow("texture size"))?;
            if texture.rgba.len() as u64 != expected {
                return Err(ModelSceneError::TextureSizeMismatch {
                    texture: index,
                    actual: texture.rgba.len() as u64,
                    expected,
                });
            }
        }
        for (index, material) in self.materials.iter().enumerate() {
            for slot in [
                material.base_color_texture,
                material.metallic_roughness_texture,
                material.normal_texture,
                material.occlusion_texture,
                material.emissive_texture,
            ]
            .into_iter()
            .flatten()
            {
                if slot >= self.textures.len() {
                    return Err(ModelSceneError::InvalidMaterialTexture {
                        material: index,
                        texture: slot,
                        textures: self.textures.len(),
                    });
                }
            }
            if !material.base_color.iter().all(|value| value.is_finite())
                || !material.emissive.iter().all(|value| value.is_finite())
                || !material.metallic.is_finite()
                || !material.roughness.is_finite()
                || !material.alpha_cutoff.is_finite()
                || !material.normal_scale.is_finite()
                || !material.occlusion_strength.is_finite()
            {
                return Err(ModelSceneError::NonFiniteMaterial(index));
            }
        }
        for (index, draw) in self.draws.iter().enumerate() {
            if draw.mesh >= self.meshes.len() {
                return Err(ModelSceneError::InvalidDrawMesh {
                    draw: index,
                    mesh: draw.mesh,
                    meshes: self.meshes.len(),
                });
            }
            if draw.material >= self.materials.len() {
                return Err(ModelSceneError::InvalidDrawMaterial {
                    draw: index,
                    material: draw.material,
                    materials: self.materials.len(),
                });
            }
            if !draw.model.is_finite() {
                return Err(ModelSceneError::NonFiniteDrawTransform(index));
            }
        }
        Ok(())
    }
}

/// Errors from scene validation or GPU upload.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ModelSceneError {
    EmptyScene(&'static str),
    DuplicateModelId(String),
    EmptyMesh(usize),
    EmptyTexture(usize),
    TooManyDraws {
        count: usize,
        max: usize,
    },
    TooManyVertices {
        mesh: usize,
        count: usize,
        max: usize,
    },
    InvalidIndices {
        mesh: usize,
        detail: String,
    },
    IndexOutOfRange {
        mesh: usize,
        offset: usize,
        index: u32,
        vertices: usize,
    },
    NonFiniteVertex {
        mesh: usize,
        vertex: usize,
    },
    NonFiniteMaterial(usize),
    NonFiniteDrawTransform(usize),
    DrawOutOfRange {
        draw: usize,
        draws: usize,
    },
    InvalidMaterialTexture {
        material: usize,
        texture: usize,
        textures: usize,
    },
    InvalidDrawMesh {
        draw: usize,
        mesh: usize,
        meshes: usize,
    },
    InvalidDrawMaterial {
        draw: usize,
        material: usize,
        materials: usize,
    },
    TextureSizeMismatch {
        texture: usize,
        actual: u64,
        expected: u64,
    },
    ArithmeticOverflow(&'static str),
    TextureTooLarge {
        texture: usize,
        width: u32,
        height: u32,
        max: u32,
    },
    BufferTooLarge {
        what: &'static str,
        size: u64,
        max: u64,
    },
}

impl std::fmt::Display for ModelSceneError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::EmptyScene(detail) => write!(formatter, "model scene is empty: {detail}"),
            Self::DuplicateModelId(id) => {
                write!(formatter, "model id '{id}' is already registered")
            }
            Self::EmptyMesh(mesh) => write!(formatter, "model mesh {mesh} has no vertices"),
            Self::EmptyTexture(texture) => {
                write!(formatter, "model texture {texture} has a zero dimension")
            }
            Self::TooManyDraws { count, max } => {
                write!(formatter, "model scene has {count} draws, max {max}")
            }
            Self::TooManyVertices { mesh, count, max } => {
                write!(
                    formatter,
                    "model mesh {mesh} has {count} vertices, max {max}"
                )
            }
            Self::InvalidIndices { mesh, detail } => {
                write!(formatter, "model mesh {mesh} has invalid indices: {detail}")
            }
            Self::IndexOutOfRange {
                mesh,
                offset,
                index,
                vertices,
            } => write!(
                formatter,
                "model mesh {mesh} index {offset} = {index} is outside {vertices} vertices"
            ),
            Self::NonFiniteVertex { mesh, vertex } => write!(
                formatter,
                "model mesh {mesh} vertex {vertex} contains a non-finite value"
            ),
            Self::NonFiniteMaterial(material) => {
                write!(
                    formatter,
                    "model material {material} contains a non-finite value"
                )
            }
            Self::NonFiniteDrawTransform(draw) => write!(
                formatter,
                "model draw {draw} has a non-finite world transform"
            ),
            Self::DrawOutOfRange { draw, draws } => write!(
                formatter,
                "model draw {draw} is outside the {draws} uploaded static draws"
            ),
            Self::InvalidMaterialTexture {
                material,
                texture,
                textures,
            } => write!(
                formatter,
                "model material {material} references texture {texture}, but the scene has {textures}"
            ),
            Self::InvalidDrawMesh { draw, mesh, meshes } => write!(
                formatter,
                "model draw {draw} references mesh {mesh}, but the scene has {meshes}"
            ),
            Self::InvalidDrawMaterial {
                draw,
                material,
                materials,
            } => write!(
                formatter,
                "model draw {draw} references material {material}, but the scene has {materials}"
            ),
            Self::TextureSizeMismatch {
                texture,
                actual,
                expected,
            } => write!(
                formatter,
                "model texture {texture} has {actual} RGBA bytes, expected {expected}"
            ),
            Self::ArithmeticOverflow(what) => write!(formatter, "{what} arithmetic overflowed"),
            Self::TextureTooLarge {
                texture,
                width,
                height,
                max,
            } => write!(
                formatter,
                "model texture {texture} is {width}x{height}, device limit is {max}"
            ),
            Self::BufferTooLarge { what, size, max } => {
                write!(
                    formatter,
                    "model {what} is {size} bytes, device limit is {max}"
                )
            }
        }
    }
}

impl std::error::Error for ModelSceneError {}

/// One instance block uploaded for a draw.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
struct ModelInstance {
    model: [[f32; 4]; 4],
    normal: [[f32; 4]; 3],
    base_color: [f32; 4],
    /// Linear RGB emissive, `w` is `1.0` when an emissive texture is sampled.
    emissive_flags: [f32; 4],
    /// `x` metallic, `y` roughness, `z` alpha cutoff, `w` `1.0` for blend.
    params: [f32; 4],
    /// Texture presence flags: `x` base, `y` normal, `z` metallic-roughness,
    /// `w` occlusion.
    texture_flags: [f32; 4],
    /// `x` normal scale, `y` occlusion strength, `z` double-sided flag,
    /// `w` foliage flag.
    material_params: [f32; 4],
}

pub(crate) const MODEL_INSTANCE_BYTES: usize = std::mem::size_of::<ModelInstance>();

/// Material lanes shared by the static model-scene instance block and the
/// skinned PBR material uniform. The five `vec4` lanes mirror the static
/// `ModelInstance` material attributes and must keep the same packing order.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub(crate) struct PackedModelMaterial {
    pub base_color: [f32; 4],
    /// Linear RGB emissive, `w` is `1.0` when an emissive texture is sampled.
    pub emissive_flags: [f32; 4],
    /// `x` metallic, `y` roughness, `z` alpha cutoff, `w` `1.0` for blend.
    pub params: [f32; 4],
    /// Texture presence flags: `x` base, `y` normal, `z` metallic-roughness,
    /// `w` occlusion.
    pub texture_flags: [f32; 4],
    /// `x` normal scale, `y` occlusion strength, `z` double-sided flag,
    /// `w` foliage flag.
    pub material_params: [f32; 4],
}

/// Normal matrix rows used by the instance vertex layout. A singular model
/// falls back to identity instead of producing NaNs.
pub(crate) fn normal_rows(model: Mat4) -> [[f32; 4]; 3] {
    let linear = Mat3::from_mat4(model);
    let normal = if linear.determinant().abs() > 1e-8 {
        linear.inverse().transpose()
    } else {
        Mat3::IDENTITY
    };
    let normal = normal.to_cols_array_2d();
    [
        [normal[0][0], normal[0][1], normal[0][2], 0.0],
        [normal[1][0], normal[1][1], normal[1][2], 0.0],
        [normal[2][0], normal[2][1], normal[2][2], 0.0],
    ]
}

impl ModelInstance {
    fn new(draw: &ModelDraw, material: &ModelMaterial) -> Self {
        Self::with_override(draw.model, material, [1.0; 4], [0.0; 3])
    }

    /// Rebuild only the transform-dependent lanes, keeping material data.
    fn with_model(&self, model: Mat4) -> Self {
        Self {
            model: model.to_cols_array_2d(),
            normal: normal_rows(model),
            ..*self
        }
    }

    /// Build one instance block, applying a per-instance transform, tint and
    /// additive emissive to the material's baked settings.
    fn with_override(
        model: Mat4,
        material: &ModelMaterial,
        tint: [f32; 4],
        emissive: [f32; 3],
    ) -> Self {
        let lanes = pack_model_material_lanes(material, tint, emissive);
        Self {
            model: model.to_cols_array_2d(),
            normal: normal_rows(model),
            base_color: lanes.base_color,
            emissive_flags: lanes.emissive_flags,
            params: lanes.params,
            texture_flags: lanes.texture_flags,
            material_params: lanes.material_params,
        }
    }
}

/// Pack a material into the shared lanes, applying content-scale tint and
/// additive emissive. Both the static model-scene path and the skinned PBR
/// uniform use this function so their material semantics stay identical.
pub(crate) fn pack_model_material_lanes(
    material: &ModelMaterial,
    tint: [f32; 4],
    emissive: [f32; 3],
) -> PackedModelMaterial {
    PackedModelMaterial {
        base_color: [
            material.base_color[0] * tint[0],
            material.base_color[1] * tint[1],
            material.base_color[2] * tint[2],
            material.base_color[3] * tint[3],
        ],
        emissive_flags: [
            material.emissive[0].max(0.0) + emissive[0].max(0.0),
            material.emissive[1].max(0.0) + emissive[1].max(0.0),
            material.emissive[2].max(0.0) + emissive[2].max(0.0),
            if material.emissive_texture.is_some() {
                1.0
            } else {
                0.0
            },
        ],
        params: [
            material.metallic.clamp(0.0, 1.0),
            material.roughness.clamp(0.04, 1.0),
            if material.alpha_mode == ModelAlphaMode::Mask {
                material.alpha_cutoff.clamp(0.0, 1.0)
            } else {
                0.0
            },
            // Opaque and masked surfaces must write alpha 1.0 so the colour
            // target never inherits a stray source alpha.
            if material.alpha_mode == ModelAlphaMode::Blend {
                1.0
            } else {
                0.0
            },
        ],
        texture_flags: [
            flag(material.base_color_texture.is_some()),
            flag(material.normal_texture.is_some()),
            flag(material.metallic_roughness_texture.is_some()),
            flag(material.occlusion_texture.is_some()),
        ],
        material_params: [
            material.normal_scale,
            material.occlusion_strength.clamp(0.0, 1.0),
            flag(material.double_sided || material.foliage),
            flag(material.foliage),
        ],
    }
}

/// Per-frame uniform: camera, one directional light and the shared CSM
/// cascades consumed by `model_scene.wgsl`.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
struct ModelFrameUniform {
    view_proj: [[f32; 4]; 4],
    camera_position: [f32; 4],
    light_direction: [f32; 4],
    light_color: [f32; 4],
    ambient: [f32; 4],
    /// World-space translation applied to every model-scene draw. The renderer
    /// sets `-eye` when the view uses a camera-relative `CameraFrame`; the
    /// imported scene itself stays authored in world space.
    scene_translation: [f32; 4],
    /// Light view-projection per cascade in the same render space as
    /// `view_proj` (camera-relative for custom frames).
    light_view_proj: [[[f32; 4]; 4]; CASCADE_COUNT],
    /// Far view-space distance of each cascade; unused slots repeat `far`.
    cascade_splits: [f32; CASCADE_COUNT],
    /// `x` one shadow texel in UV units, `y` receiver compare bias,
    /// `z` reserved, `w` active cascade count (`0` disables sampling).
    shadow_params: [f32; 4],
}

impl ModelFrameUniform {
    fn new(view_proj: Mat4, eye: Vec3, light: &DirectionalLight, scene_translation: Vec3) -> Self {
        Self::with_csm(view_proj, eye, light, scene_translation, None)
    }

    /// Pack the original frame plus the shared cascades. `None` keeps the
    /// unshadowed path: identity light matrices and `cascade_count == 0`, so
    /// the shader returns full visibility.
    fn with_csm(
        view_proj: Mat4,
        eye: Vec3,
        light: &DirectionalLight,
        scene_translation: Vec3,
        csm: Option<&CsmFrame>,
    ) -> Self {
        let direction = light.unit_direction();
        let intensity = light.intensity.max(0.0);
        let mut light_view_proj = [Mat4::IDENTITY.to_cols_array_2d(); CASCADE_COUNT];
        let mut cascade_splits = [0.0; CASCADE_COUNT];
        let mut shadow_params = [0.0; 4];
        if let Some(csm) = csm {
            for (target, matrix) in light_view_proj.iter_mut().zip(csm.light_view_proj.iter()) {
                *target = matrix.to_cols_array_2d();
            }
            cascade_splits = csm.splits;
            shadow_params = [csm.texel_uv, csm.depth_bias, 0.0, csm.cascade_count as f32];
        }
        Self {
            view_proj: view_proj.to_cols_array_2d(),
            camera_position: [eye.x, eye.y, eye.z, 1.0],
            light_direction: [direction.x, direction.y, direction.z, 0.0],
            light_color: [
                light.color[0].max(0.0) * intensity,
                light.color[1].max(0.0) * intensity,
                light.color[2].max(0.0) * intensity,
                0.0,
            ],
            ambient: [
                light.ambient[0].max(0.0),
                light.ambient[1].max(0.0),
                light.ambient[2].max(0.0),
                0.0,
            ],
            scene_translation: [
                scene_translation.x,
                scene_translation.y,
                scene_translation.z,
                0.0,
            ],
            light_view_proj,
            cascade_splits,
            shadow_params,
        }
    }
}

/// Per-cascade uniform for the depth-only model-scene shadow caster: the light
/// view-projection plus the same render-space translation the colour shader
/// applies to static scene geometry.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
struct ModelShadowUniform {
    view_proj: [[f32; 4]; 4],
    scene_translation: [f32; 4],
}

const MODEL_VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 3] = [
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
];

pub(crate) fn flag(value: bool) -> f32 {
    if value {
        1.0
    } else {
        0.0
    }
}

const MODEL_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 12] = [
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 0,
        shader_location: 4,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 16,
        shader_location: 5,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 32,
        shader_location: 6,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 48,
        shader_location: 7,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 64,
        shader_location: 8,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 80,
        shader_location: 9,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 96,
        shader_location: 10,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 112,
        shader_location: 11,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 128,
        shader_location: 12,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 144,
        shader_location: 13,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 160,
        shader_location: 14,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 176,
        shader_location: 15,
    },
];

pub(crate) fn model_vertex_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: VERTEX_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Vertex,
        attributes: &MODEL_VERTEX_ATTRIBUTES,
    }
}

pub(crate) fn model_instance_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: MODEL_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &MODEL_INSTANCE_ATTRIBUTES,
    }
}

pub(crate) struct GpuModelMesh {
    pub(crate) vertices: wgpu::Buffer,
    pub(crate) indices: wgpu::Buffer,
    pub(crate) index_count: u32,
}

pub(crate) struct GpuModelTexture {
    pub(crate) view: wgpu::TextureView,
    pub(crate) sampler: wgpu::Sampler,
    /// Kept alive while the view is referenced by a material bind group.
    pub(crate) _texture: wgpu::Texture,
}

/// Conservative axis-aligned bounds of one draw, in authored world space.
#[derive(Clone, Copy, Debug, PartialEq)]
struct MeshBounds {
    min: Vec3,
    max: Vec3,
}

impl MeshBounds {
    fn from_arrays(min: [f32; 3], max: [f32; 3]) -> Option<Self> {
        let a = Vec3::from_array(min);
        let b = Vec3::from_array(max);
        if !a.is_finite() || !b.is_finite() {
            return None;
        }
        Some(Self {
            min: a.min(b),
            max: a.max(b),
        })
    }

    /// Transform all eight corners and enclose them in a new AABB.
    fn transform(self, model: Mat4) -> Option<Self> {
        if !model.is_finite() || !self.min.is_finite() || !self.max.is_finite() {
            return None;
        }
        let mut min = Vec3::splat(f32::INFINITY);
        let mut max = Vec3::splat(f32::NEG_INFINITY);
        for x in [self.min.x, self.max.x] {
            for y in [self.min.y, self.max.y] {
                for z in [self.min.z, self.max.z] {
                    let point = model.transform_point3(Vec3::new(x, y, z));
                    if !point.is_finite() {
                        return None;
                    }
                    min = min.min(point);
                    max = max.max(point);
                }
            }
        }
        Some(Self { min, max })
    }

    fn translated(self, offset: Vec3) -> Option<Self> {
        if !offset.is_finite() {
            return None;
        }
        let min = self.min + offset;
        let max = self.max + offset;
        (min.is_finite() && max.is_finite()).then_some(Self { min, max })
    }

    fn union(self, other: Self) -> Self {
        Self {
            min: self.min.min(other.min),
            max: self.max.max(other.max),
        }
    }

    fn visible_in(self, offset: Vec3, frustum: &Frustum) -> bool {
        self.translated(offset)
            .is_none_or(|bounds| frustum.classify_aabb(bounds.min, bounds.max).is_visible())
    }
}

/// Culling rule: missing or invalid bounds never hide a draw.
fn bounds_visible(bounds: Option<MeshBounds>, offset: Vec3, frustum: &Frustum) -> bool {
    bounds.is_none_or(|bounds| bounds.visible_in(offset, frustum))
}

struct GpuModelDraw {
    mesh: u32,
    bind_group: u32,
    instance: u32,
    /// Mesh-local centre, transformed by the current draw matrix for sorting.
    local_center: Vec3,
    /// World-space centre used to sort transparent draws.
    center: Vec3,
    /// Mesh-local AABB used to refresh `world_bounds` after a draw move.
    local_bounds: Option<MeshBounds>,
    /// Authored-world-space AABB for frustum culling; `None` stays visible.
    world_bounds: Option<MeshBounds>,
    blend: bool,
    /// Index into `ModelSceneRenderer::custom_pipelines` when material uses a
    /// validated custom WGSL shader.
    custom_pipeline: Option<u32>,
}

pub(crate) struct FallbackTexture {
    pub(crate) _white_srgb: wgpu::Texture,
    pub(crate) white_srgb_view: wgpu::TextureView,
    pub(crate) _white_linear: wgpu::Texture,
    pub(crate) white_linear_view: wgpu::TextureView,
    pub(crate) _normal: wgpu::Texture,
    pub(crate) normal_view: wgpu::TextureView,
    pub(crate) sampler: wgpu::Sampler,
}

struct RegisteredModelDraw {
    mesh: u32,
    /// Index into the model's `material_bind_groups`.
    bind_group: u32,
    model: Mat4,
    material: ModelMaterial,
    triangles: u32,
    /// Local-space centre; instances transform it for transparent sorting.
    center: Vec3,
    /// Mesh-local AABB used to build per-group dynamic culling bounds.
    local_bounds: Option<MeshBounds>,
    custom_pipeline: Option<u32>,
}

/// One named model uploaded once and reused by every dynamic instance.
struct RegisteredModel {
    meshes: Vec<GpuModelMesh>,
    _textures: Vec<GpuModelTexture>,
    material_bind_groups: Vec<wgpu::BindGroup>,
    material_shadow_bind_groups: Vec<wgpu::BindGroup>,
    draws: Vec<RegisteredModelDraw>,
}

struct DynamicModelDraw {
    model_id: String,
    mesh: u32,
    bind_group: u32,
    instance_start: u32,
    instance_end: u32,
    /// Average world-space centre of this instance group.
    center: Vec3,
    /// Union of the transformed draw bounds for this instance group.
    bounds: Option<MeshBounds>,
    blend: bool,
    custom_pipeline: Option<u32>,
}

struct CustomPipelines {
    opaque: wgpu::RenderPipeline,
    hdr: wgpu::RenderPipeline,
    blend: wgpu::RenderPipeline,
    blend_hdr: wgpu::RenderPipeline,
    /// Depth-only shadow pipeline generated from custom shader vs_main.
    shadow: Option<wgpu::RenderPipeline>,
}

/// GPU state for one static imported scene plus a dynamic model registry.
pub(crate) struct ModelSceneRenderer {
    color_format: wgpu::TextureFormat,
    hdr_color_format: wgpu::TextureFormat,
    pipeline: wgpu::RenderPipeline,
    hdr_pipeline: wgpu::RenderPipeline,
    blend_pipeline: wgpu::RenderPipeline,
    hdr_blend_pipeline: wgpu::RenderPipeline,
    /// Depth-only alpha-tested caster for the shared CSM.
    shadow_pipeline: wgpu::RenderPipeline,
    frame_uniform: wgpu::Buffer,
    frame_bind_group: wgpu::BindGroup,
    /// Per-cascade light matrix + scene translation for `shadow_pipeline`.
    shadow_uniforms: [wgpu::Buffer; CASCADE_COUNT],
    shadow_cascade_bind_groups: [wgpu::BindGroup; CASCADE_COUNT],
    /// Full-frame-layout shadow uniforms for custom-shader depth pipelines.
    shadow_frame_uniforms: [wgpu::Buffer; CASCADE_COUNT],
    shadow_cascade_frame_b0_bind_groups: [wgpu::BindGroup; CASCADE_COUNT],
    texture_bgl: wgpu::BindGroupLayout,
    custom_material_bgl: wgpu::BindGroupLayout,
    custom_pipeline_layout: wgpu::PipelineLayout,
    custom_shadow_pipeline_layout: wgpu::PipelineLayout,
    custom_pipelines: Vec<CustomPipelines>,
    fallback: FallbackTexture,
    meshes: Vec<GpuModelMesh>,
    textures: Vec<GpuModelTexture>,
    material_bind_groups: Vec<wgpu::BindGroup>,
    /// Bind groups compatible with the shadow pipeline (texture_bgl layout).
    /// For non-custom materials this is a clone of the main bind group.
    material_shadow_bind_groups: Vec<wgpu::BindGroup>,
    draws: Vec<GpuModelDraw>,
    /// Static blend draws ordered far-to-near for the current camera.
    blend_order: Vec<u32>,
    instances: wgpu::Buffer,
    /// CPU copy of the static instance blocks so one draw can be moved without
    /// re-uploading meshes, textures and materials.
    instance_data: Vec<ModelInstance>,
    instance_count: u32,
    draw_count: u32,
    triangle_count: u64,
    stats: ModelSceneStats,
    /// A `--model-scene` asset is loaded (even if fully skinned and it has no
    /// static draws). Distinguishes the bridge-free scene path from snapshot
    /// `modelInstances`, which share the same draw renderer but keep their
    /// already camera-relative matrices.
    scene_active: bool,
    registered: BTreeMap<String, RegisteredModel>,
    dynamic_instances: wgpu::Buffer,
    dynamic_capacity: usize,
    dynamic_draws: Vec<DynamicModelDraw>,
    /// Dynamic blend groups ordered far-to-near for the current camera.
    dynamic_blend_order: Vec<u32>,
    dynamic_instance_count: u32,
    dynamic_stats: ModelInstanceStats,
    warned_unknown: BTreeSet<String>,
    /// Last prepared frame received an active CSM with casters to draw.
    shadow_active: bool,
    /// Visibility of each static/dynamic draw for the last prepared camera.
    static_visible: Vec<bool>,
    dynamic_visible: Vec<bool>,
    visible_static_draws: u32,
    visible_dynamic_draws: u32,
    /// Authored-world translation used for the last prepared frame.
    scene_translation: Vec3,
    /// Per-cascade light frustums used to cull shadow casters.
    cascade_frustums: [Option<Frustum>; CASCADE_COUNT],
    shadow_caster_counts: [u32; CASCADE_COUNT],
}

impl ModelSceneRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
        shadow: &ShadowRenderer,
    ) -> Self {
        let frame_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-model-frame-bgl"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(
                            std::mem::size_of::<ModelFrameUniform>() as u64,
                        ),
                    },
                    count: None,
                },
                // Shared CSM depth array and comparison sampler. The same
                // bindings PBR uses, so model-scene receivers read the map the
                // shadow node fills.
                wgpu::BindGroupLayoutEntry {
                    binding: 1,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Depth,
                        view_dimension: wgpu::TextureViewDimension::D2Array,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Comparison),
                    count: None,
                },
            ],
        });
        let frame_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-model-frame-uniform"),
            size: std::mem::size_of::<ModelFrameUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let frame_bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-model-frame-bg"),
            layout: &frame_bgl,
            entries: &[
                wgpu::BindGroupEntry {
                    binding: 0,
                    resource: frame_uniform.as_entire_binding(),
                },
                wgpu::BindGroupEntry {
                    binding: 1,
                    resource: wgpu::BindingResource::TextureView(shadow.view()),
                },
                wgpu::BindGroupEntry {
                    binding: 2,
                    resource: wgpu::BindingResource::Sampler(shadow.sampler()),
                },
            ],
        });
        let texture_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-model-texture-bgl"),
            entries: &model_texture_bgl_entries(),
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-model-layout"),
            bind_group_layouts: &[Some(&frame_bgl), Some(&texture_bgl)],
            immediate_size: 0,
        });
        let custom_material_bgl =
            device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: Some("oncraft-model-custom-material-bgl"),
                entries: &model_texture_bgl_entries_with_params(),
            });
        let custom_pipeline_layout =
            device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: Some("oncraft-model-custom-layout"),
                bind_group_layouts: &[Some(&frame_bgl), Some(&custom_material_bgl)],
                immediate_size: 0,
            });
        let custom_shadow_frame_bgl =
            device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: Some("oncraft-model-custom-shadow-frame-bgl"),
                entries: &[wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(
                            std::mem::size_of::<ModelFrameUniform>() as u64,
                        ),
                    },
                    count: None,
                }],
            });
        let custom_shadow_pipeline_layout =
            device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: Some("oncraft-model-custom-shadow-layout"),
                bind_group_layouts: &[Some(&custom_shadow_frame_bgl), Some(&custom_material_bgl)],
                immediate_size: 0,
            });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-model-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/model_scene.wgsl").into()),
        });
        let shadow_frame_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-model-shadow-frame-bgl"),
            entries: &[wgpu::BindGroupLayoutEntry {
                binding: 0,
                visibility: wgpu::ShaderStages::VERTEX,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: wgpu::BufferSize::new(
                        std::mem::size_of::<ModelShadowUniform>() as u64,
                    ),
                },
                count: None,
            }],
        });
        let shadow_uniforms: [wgpu::Buffer; CASCADE_COUNT] = std::array::from_fn(|_| {
            device.create_buffer(&wgpu::BufferDescriptor {
                label: Some("oncraft-model-shadow-uniform"),
                size: std::mem::size_of::<ModelShadowUniform>() as u64,
                usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
                mapped_at_creation: false,
            })
        });
        let shadow_cascade_bind_groups: [wgpu::BindGroup; CASCADE_COUNT] =
            std::array::from_fn(|cascade| {
                device.create_bind_group(&wgpu::BindGroupDescriptor {
                    label: Some("oncraft-model-shadow-cascade-bg"),
                    layout: &shadow_frame_bgl,
                    entries: &[wgpu::BindGroupEntry {
                        binding: 0,
                        resource: shadow_uniforms[cascade].as_entire_binding(),
                    }],
                })
            });
        let shadow_frame_uniforms: [wgpu::Buffer; CASCADE_COUNT] = std::array::from_fn(|_| {
            device.create_buffer(&wgpu::BufferDescriptor {
                label: Some("oncraft-model-custom-shadow-frame-uniform"),
                size: std::mem::size_of::<ModelFrameUniform>() as u64,
                usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
                mapped_at_creation: false,
            })
        });
        let shadow_cascade_frame_b0_bind_groups: [wgpu::BindGroup; CASCADE_COUNT] =
            std::array::from_fn(|cascade| {
                device.create_bind_group(&wgpu::BindGroupDescriptor {
                    label: Some("oncraft-model-custom-shadow-b0-bg"),
                    layout: &custom_shadow_frame_bgl,
                    entries: &[wgpu::BindGroupEntry {
                        binding: 0,
                        resource: shadow_frame_uniforms[cascade].as_entire_binding(),
                    }],
                })
            });
        // The caster reuses the full material bind group layout: it only reads
        // the base texture/sampler at bindings 0/1 and gets alpha cutoff,
        // sidedness and foliage from the instance lanes.
        let shadow_pipeline_layout =
            device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: Some("oncraft-model-shadow-layout"),
                bind_group_layouts: &[Some(&shadow_frame_bgl), Some(&texture_bgl)],
                immediate_size: 0,
            });
        let shadow_pipeline = create_model_shadow_pipeline(device, &shadow_pipeline_layout);
        let pipeline = create_model_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-model-pipeline",
            false,
        );
        let hdr_pipeline = create_model_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-model-hdr-pipeline",
            false,
        );
        let blend_pipeline = create_model_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-model-blend-pipeline",
            true,
        );
        let hdr_blend_pipeline = create_model_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-model-hdr-blend-pipeline",
            true,
        );
        let fallback = create_fallback_textures(device, queue);
        let instances = create_instance_buffer(device, 1);
        let dynamic_instances = create_instance_buffer(device, 1);
        Self {
            color_format,
            hdr_color_format,
            pipeline,
            hdr_pipeline,
            blend_pipeline,
            hdr_blend_pipeline,
            shadow_pipeline,
            frame_uniform,
            frame_bind_group,
            shadow_uniforms,
            shadow_cascade_bind_groups,
            shadow_frame_uniforms,
            shadow_cascade_frame_b0_bind_groups,
            texture_bgl,
            custom_material_bgl,
            custom_pipeline_layout,
            custom_shadow_pipeline_layout,
            custom_pipelines: Vec::new(),
            fallback,
            meshes: Vec::new(),
            textures: Vec::new(),
            material_bind_groups: Vec::new(),
            material_shadow_bind_groups: Vec::new(),
            draws: Vec::new(),
            blend_order: Vec::new(),
            instances,
            instance_data: Vec::new(),
            instance_count: 0,
            draw_count: 0,
            triangle_count: 0,
            stats: ModelSceneStats::default(),
            scene_active: false,
            registered: BTreeMap::new(),
            dynamic_instances,
            dynamic_capacity: 1,
            dynamic_draws: Vec::new(),
            dynamic_blend_order: Vec::new(),
            dynamic_instance_count: 0,
            dynamic_stats: ModelInstanceStats::default(),
            warned_unknown: BTreeSet::new(),
            shadow_active: false,
            static_visible: Vec::new(),
            dynamic_visible: Vec::new(),
            visible_static_draws: 0,
            visible_dynamic_draws: 0,
            scene_translation: Vec3::ZERO,
            cascade_frustums: [None; CASCADE_COUNT],
            shadow_caster_counts: [0; CASCADE_COUNT],
        }
    }

    pub(crate) fn stats(&self) -> ModelSceneStats {
        self.stats
    }

    pub(crate) fn registered_model_count(&self) -> u32 {
        self.registered.len() as u32
    }

    pub(crate) fn instance_stats(&self) -> ModelInstanceStats {
        self.dynamic_stats
    }

    pub(crate) fn draw_count(&self) -> u32 {
        self.draw_count + self.dynamic_stats.draw_calls
    }

    pub(crate) fn triangle_count(&self) -> u64 {
        self.triangle_count
    }

    pub(crate) fn visible_draw_count(&self) -> u32 {
        self.visible_static_draws
            .saturating_add(self.visible_dynamic_draws)
    }

    pub(crate) fn shadow_caster_count(&self, cascade: usize) -> u32 {
        self.shadow_caster_counts.get(cascade).copied().unwrap_or(0)
    }

    /// Static draws are authored in world space and shifted by the frame's
    /// `scene_translation`; dynamic instances arrive in camera-relative render
    /// space (`CameraFrame::render_model`), so they pass no extra offset.
    fn visible_in_cascade(&self, bounds: Option<MeshBounds>, offset: Vec3, cascade: usize) -> bool {
        match self
            .cascade_frustums
            .get(cascade)
            .and_then(|frustum| frustum.as_ref())
        {
            Some(frustum) => bounds_visible(bounds, offset, frustum),
            None => true,
        }
    }

    pub(crate) fn clear(&mut self) {
        self.meshes.clear();
        self.textures.clear();
        self.material_bind_groups.clear();
        self.material_shadow_bind_groups.clear();
        self.custom_pipelines.clear();
        self.draws.clear();
        self.blend_order.clear();
        self.instance_data.clear();
        self.instance_count = 0;
        self.draw_count = 0;
        self.triangle_count = 0;
        self.stats = ModelSceneStats::default();
        self.scene_active = false;
        self.dynamic_draws.clear();
        self.dynamic_blend_order.clear();
        self.dynamic_instance_count = 0;
        self.dynamic_stats = ModelInstanceStats::default();
        self.shadow_active = false;
        self.static_visible.clear();
        self.dynamic_visible.clear();
        self.visible_static_draws = 0;
        self.visible_dynamic_draws = 0;
        self.scene_translation = Vec3::ZERO;
        self.cascade_frustums = [None; CASCADE_COUNT];
        self.shadow_caster_counts = [0; CASCADE_COUNT];
    }

    /// Move one uploaded static draw without touching meshes, textures or
    /// material bind groups. The draw's transparent-sort centre is refreshed
    /// from the same matrix, so blend order stays correct after an edit.
    pub(crate) fn update_static_draw(
        &mut self,
        queue: &wgpu::Queue,
        index: usize,
        model: Mat4,
    ) -> Result<(), ModelSceneError> {
        if !model.is_finite() {
            return Err(ModelSceneError::NonFiniteDrawTransform(index));
        }
        let draws = self.draws.len();
        if index >= draws {
            return Err(ModelSceneError::DrawOutOfRange { draw: index, draws });
        }
        let Some(instance) = self.instance_data.get_mut(index) else {
            return Err(ModelSceneError::DrawOutOfRange { draw: index, draws });
        };
        let updated = instance.with_model(model);
        *instance = updated;
        queue.write_buffer(
            &self.instances,
            (index * MODEL_INSTANCE_BYTES) as u64,
            bytemuck::bytes_of(&updated),
        );
        if let Some(draw) = self.draws.get_mut(index) {
            draw.center = model.transform_point3(draw.local_center);
            draw.world_bounds = draw.local_bounds.and_then(|bounds| bounds.transform(model));
        }
        Ok(())
    }

    /// `true` once a `--model-scene` asset was accepted, including fully
    /// skinned scenes with no static draws.
    pub(crate) fn is_active(&self) -> bool {
        self.scene_active
    }

    /// `true` when at least one opaque or masked static/dynamic draw can cast
    /// into the shared CSM. Blend draws stay out.
    pub(crate) fn has_shadow_casters(&self) -> bool {
        self.draws.iter().any(|draw| !draw.blend)
            || self.dynamic_draws.iter().any(|draw| !draw.blend)
    }

    /// Drop every registered model and all dynamic instance state, leaving the
    /// static `--model-scene` path untouched.
    pub(crate) fn clear_registered_models(&mut self) {
        self.registered.clear();
        self.dynamic_draws.clear();
        self.dynamic_visible.clear();
        self.visible_dynamic_draws = 0;
        self.dynamic_blend_order.clear();
        self.dynamic_instance_count = 0;
        self.dynamic_stats = ModelInstanceStats::default();
        self.warned_unknown.clear();
    }

    /// Validate and upload one named model once. Every instance of the same
    /// `modelId` reuses these meshes, textures and material bind groups.
    pub(crate) fn register_model(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        id: &str,
        scene: &ModelScene,
    ) -> Result<ModelSceneStats, ModelSceneError> {
        if self.registered.contains_key(id) {
            return Err(ModelSceneError::DuplicateModelId(id.to_string()));
        }
        let (entry, stats) = self.build_registered_model(device, queue, scene)?;
        if let Some(entry) = entry {
            self.registered.insert(id.to_string(), entry);
            self.warned_unknown.remove(id);
        }
        Ok(stats)
    }

    /// Insert or replace a named model asset. Used by streams that cache mesh
    /// geometry on the GPU and re-upload only when vertices actually change.
    pub(crate) fn upsert_model(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        id: &str,
        scene: &ModelScene,
    ) -> Result<ModelSceneStats, ModelSceneError> {
        let (entry, stats) = self.build_registered_model(device, queue, scene)?;
        if let Some(entry) = entry {
            self.registered.insert(id.to_string(), entry);
        } else {
            self.registered.remove(id);
        }
        self.warned_unknown.remove(id);
        Ok(stats)
    }

    fn build_registered_model(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        scene: &ModelScene,
    ) -> Result<(Option<RegisteredModel>, ModelSceneStats), ModelSceneError> {
        scene.validate()?;
        let stats = scene.stats();
        if stats.draws == 0 {
            return Ok((None, stats));
        }
        let max_texture = device.limits().max_texture_dimension_2d;
        for (index, texture) in scene.textures.iter().enumerate() {
            if texture.width > max_texture || texture.height > max_texture {
                return Err(ModelSceneError::TextureTooLarge {
                    texture: index,
                    width: texture.width,
                    height: texture.height,
                    max: max_texture,
                });
            }
        }
        let max_buffer = device.limits().max_buffer_size;
        for mesh in &scene.meshes {
            check_buffer_size(
                "vertex buffer",
                (mesh.vertices.len() * VERTEX_BYTES) as u64,
                max_buffer,
            )?;
            check_buffer_size(
                "index buffer",
                (mesh.indices.len() * std::mem::size_of::<u32>()) as u64,
                max_buffer,
            )?;
        }

        let mut textures = Vec::with_capacity(scene.textures.len());
        for texture in &scene.textures {
            textures.push(self.upload_texture(device, queue, texture)?);
        }
        let mut material_bind_groups: Vec<wgpu::BindGroup> =
            Vec::with_capacity(scene.materials.len());
        let mut material_shadow_bind_groups: Vec<wgpu::BindGroup> =
            Vec::with_capacity(scene.materials.len());
        let mut material_custom_pipeline: Vec<Option<u32>> =
            Vec::with_capacity(scene.materials.len());
        for material in &scene.materials {
            if let Some(spec) = material.custom_shader.as_ref() {
                material_bind_groups.push(create_custom_material_bind_group(
                    device,
                    queue,
                    &self.custom_material_bgl,
                    material,
                    &textures,
                    &self.fallback,
                    &spec.parameters,
                ));
                material_shadow_bind_groups.push(create_material_bind_group(
                    device,
                    &self.texture_bgl,
                    material,
                    &textures,
                    &self.fallback,
                ));
                let idx = self.custom_pipelines.len() as u32;
                self.custom_pipelines.push(create_custom_model_pipelines(
                    device,
                    &self.custom_pipeline_layout,
                    &self.custom_shadow_pipeline_layout,
                    spec,
                    self.color_format,
                    self.hdr_color_format,
                ));
                material_custom_pipeline.push(Some(idx));
            } else {
                let bg = create_material_bind_group(
                    device,
                    &self.texture_bgl,
                    material,
                    &textures,
                    &self.fallback,
                );
                material_shadow_bind_groups.push(create_material_bind_group(
                    device,
                    &self.texture_bgl,
                    material,
                    &textures,
                    &self.fallback,
                ));
                material_bind_groups.push(bg);
                material_custom_pipeline.push(None);
            }
        }
        let mut meshes = Vec::with_capacity(scene.meshes.len());
        for mesh in &scene.meshes {
            meshes.push(upload_mesh(device, queue, mesh)?);
        }
        let mut draws = Vec::with_capacity(scene.draws.len());
        for draw in &scene.draws {
            let material = scene.materials[draw.material].clone();
            let (min, max) = scene.meshes[draw.mesh].bounds();
            let custom_pipeline = material_custom_pipeline
                .get(draw.material)
                .copied()
                .flatten();
            draws.push(RegisteredModelDraw {
                mesh: u32::try_from(draw.mesh)
                    .map_err(|_| ModelSceneError::ArithmeticOverflow("mesh index"))?,
                bind_group: u32::try_from(draw.material)
                    .map_err(|_| ModelSceneError::ArithmeticOverflow("material index"))?,
                model: draw.model,
                material,
                triangles: scene.meshes[draw.mesh].triangle_count(),
                center: Vec3::new(
                    (min[0] + max[0]) * 0.5,
                    (min[1] + max[1]) * 0.5,
                    (min[2] + max[2]) * 0.5,
                ),
                local_bounds: MeshBounds::from_arrays(min, max),
                custom_pipeline,
            });
        }
        Ok((
            Some(RegisteredModel {
                meshes,
                _textures: textures,
                material_bind_groups,
                material_shadow_bind_groups,
                draws,
            }),
            stats,
        ))
    }

    /// Rebuild the dynamic instance buffer for one frame. Draws are grouped by
    /// model id (`BTreeMap` order) and then by the model's own draw order, so
    /// the encoded order is stable across runs. Unknown model ids are skipped
    /// with one log per id; a malformed transform never poisons the frame.
    pub(crate) fn set_instances(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        frame: Option<&ModelInstanceFrame>,
    ) -> ModelInstanceStats {
        self.dynamic_draws.clear();
        self.dynamic_visible.clear();
        self.dynamic_instance_count = 0;
        self.visible_dynamic_draws = 0;
        let mut stats = ModelInstanceStats {
            registered_models: self.registered.len() as u32,
            ..ModelInstanceStats::default()
        };
        let max_buffer = device.limits().max_buffer_size;
        let Some(frame) = frame else {
            self.dynamic_stats = stats;
            return stats;
        };
        if frame.instances.is_empty() {
            self.dynamic_stats = stats;
            return stats;
        }

        let mut grouped: BTreeMap<(&str, Option<ShaderGroupKey>), Vec<&ModelInstanceDraw>> =
            BTreeMap::new();
        for instance in &frame.instances {
            if !instance.model.is_finite()
                || !instance.tint.iter().all(|value| value.is_finite())
                || !instance.emissive.iter().all(|value| value.is_finite())
            {
                stats.skipped_instances += 1;
                continue;
            }
            if !self.registered.contains_key(instance.model_id.as_str()) {
                stats.skipped_unknown_models += 1;
                if self.warned_unknown.insert(instance.model_id.clone()) {
                    eprintln!(
                        "model instance modelId '{}' is not registered; skipping its instances",
                        instance.model_id
                    );
                }
                continue;
            }
            // Batch by explicit valid override only. Invalid ABI falls back to material path.
            let shader_key = instance_override_shader_group_key(instance.custom_shader.as_ref());
            grouped
                .entry((instance.model_id.as_str(), shader_key))
                .or_default()
                .push(instance);
        }

        let mut gpu_instances: Vec<ModelInstance> = Vec::new();
        let mut draws: Vec<DynamicModelDraw> = Vec::new();
        for ((model_id, _shader_key), instances) in grouped {
            let asset = self
                .registered
                .get(model_id)
                .expect("grouping only keeps registered ids");
            stats.instances = stats.instances.saturating_add(instances.len() as u32);
            for draw in &asset.draws {
                let start = gpu_instances.len() as u32;
                let mut center_sum = Vec3::ZERO;
                let mut center_count = 0u32;
                let mut group_bounds: Option<MeshBounds> = None;
                let mut group_unbounded = false;
                for instance in &instances {
                    if gpu_instances.len() >= MAX_MODEL_INSTANCES {
                        stats.skipped_instances += 1;
                        continue;
                    }
                    let model = instance.model * draw.model;
                    center_sum += model.transform_point3(draw.center);
                    center_count += 1;
                    gpu_instances.push(ModelInstance::with_override(
                        model,
                        &draw.material,
                        instance.tint,
                        instance.emissive,
                    ));
                    stats.triangles = stats.triangles.saturating_add(u64::from(draw.triangles));
                    match draw.local_bounds.and_then(|bounds| bounds.transform(model)) {
                        Some(instance_bounds) => {
                            group_bounds = Some(match group_bounds {
                                Some(current) => current.union(instance_bounds),
                                None => instance_bounds,
                            });
                        }
                        None => group_unbounded = true,
                    }
                }
                let end = gpu_instances.len() as u32;
                if end == start {
                    continue;
                }
                stats.draw_calls += 1;
                stats.instance_draws = stats.instance_draws.saturating_add(end - start);
                let instance_shader = instances
                    .first()
                    .and_then(|instance| instance.custom_shader.as_ref())
                    .filter(|spec| {
                        spec.abi == crate::shader_material::ShaderMaterialAbi::ModelScene
                    });
                let effective_shader = instance_shader.or(draw.material.custom_shader.as_ref());
                let blend = if let Some(spec) = effective_shader {
                    spec.blend.is_transparent()
                } else {
                    draw.material.alpha_mode == ModelAlphaMode::Blend
                };
                draws.push(DynamicModelDraw {
                    model_id: model_id.to_string(),
                    mesh: draw.mesh,
                    bind_group: draw.bind_group,
                    instance_start: start,
                    instance_end: end,
                    center: center_sum / center_count.max(1) as f32,
                    bounds: if group_unbounded { None } else { group_bounds },
                    blend,
                    custom_pipeline: draw.custom_pipeline,
                });
            }
        }

        if gpu_instances.is_empty() {
            self.dynamic_stats = stats;
            return stats;
        }
        let bytes = (gpu_instances.len() * MODEL_INSTANCE_BYTES) as u64;
        if bytes > max_buffer {
            eprintln!("model instances skipped: {bytes} bytes exceeds the instance buffer limit");
            stats.skipped_instances = stats
                .skipped_instances
                .saturating_add(gpu_instances.len() as u32);
            self.dynamic_stats = stats;
            return stats;
        }
        if gpu_instances.len() > self.dynamic_capacity {
            self.dynamic_instances = create_instance_buffer(device, gpu_instances.len());
            self.dynamic_capacity = gpu_instances.len();
        }
        queue.write_buffer(
            &self.dynamic_instances,
            0,
            bytemuck::cast_slice(&gpu_instances),
        );
        self.dynamic_instance_count = gpu_instances.len() as u32;
        self.dynamic_draws = draws;
        self.dynamic_visible = vec![true; self.dynamic_draws.len()];
        self.visible_dynamic_draws = self.dynamic_draws.len() as u32;
        self.dynamic_stats = stats;
        stats
    }

    /// Validate and upload a scene once. Replacing a scene drops every previous
    /// GPU resource; an empty scene clears the path without touching the frame.
    pub(crate) fn set_scene(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        scene: Option<&ModelScene>,
    ) -> Result<ModelSceneStats, ModelSceneError> {
        self.clear();
        let Some(scene) = scene else {
            return Ok(ModelSceneStats::default());
        };
        scene.validate()?;
        self.scene_active = true;
        let stats = scene.stats();
        if stats.draws == 0 {
            return Ok(stats);
        }
        let max_texture = device.limits().max_texture_dimension_2d;
        for (index, texture) in scene.textures.iter().enumerate() {
            if texture.width > max_texture || texture.height > max_texture {
                return Err(ModelSceneError::TextureTooLarge {
                    texture: index,
                    width: texture.width,
                    height: texture.height,
                    max: max_texture,
                });
            }
        }
        let max_buffer = device.limits().max_buffer_size;
        for mesh in &scene.meshes {
            check_buffer_size(
                "vertex buffer",
                (mesh.vertices.len() * VERTEX_BYTES) as u64,
                max_buffer,
            )?;
            check_buffer_size(
                "index buffer",
                (mesh.indices.len() * std::mem::size_of::<u32>()) as u64,
                max_buffer,
            )?;
        }
        check_buffer_size(
            "instance buffer",
            (scene.draws.len() * MODEL_INSTANCE_BYTES) as u64,
            max_buffer,
        )?;

        // Textures first: material bind groups reference them.
        let mut textures = Vec::with_capacity(scene.textures.len());
        for texture in &scene.textures {
            textures.push(self.upload_texture(device, queue, texture)?);
        }
        let mut material_bind_groups: Vec<wgpu::BindGroup> =
            Vec::with_capacity(scene.materials.len());
        let mut material_shadow_bind_groups: Vec<wgpu::BindGroup> =
            Vec::with_capacity(scene.materials.len());
        let mut material_custom_pipeline: Vec<Option<u32>> =
            Vec::with_capacity(scene.materials.len());
        self.custom_pipelines.clear();
        for material in &scene.materials {
            if let Some(spec) = material.custom_shader.as_ref() {
                material_bind_groups.push(create_custom_material_bind_group(
                    device,
                    queue,
                    &self.custom_material_bgl,
                    material,
                    &textures,
                    &self.fallback,
                    &spec.parameters,
                ));
                // Shadow pass uses the built-in shadow pipeline (texture_bgl layout).
                material_shadow_bind_groups.push(create_material_bind_group(
                    device,
                    &self.texture_bgl,
                    material,
                    &textures,
                    &self.fallback,
                ));
                let idx = self.custom_pipelines.len() as u32;
                self.custom_pipelines.push(create_custom_model_pipelines(
                    device,
                    &self.custom_pipeline_layout,
                    &self.custom_shadow_pipeline_layout,
                    spec,
                    self.color_format,
                    self.hdr_color_format,
                ));
                material_custom_pipeline.push(Some(idx));
            } else {
                let bg = create_material_bind_group(
                    device,
                    &self.texture_bgl,
                    material,
                    &textures,
                    &self.fallback,
                );
                material_shadow_bind_groups.push(create_material_bind_group(
                    device,
                    &self.texture_bgl,
                    material,
                    &textures,
                    &self.fallback,
                ));
                material_bind_groups.push(bg);
                material_custom_pipeline.push(None);
            }
        }
        self.textures = textures;
        self.material_bind_groups = material_bind_groups;
        self.material_shadow_bind_groups = material_shadow_bind_groups;

        for mesh in &scene.meshes {
            self.meshes.push(upload_mesh(device, queue, mesh)?);
        }

        let instances: Vec<ModelInstance> = scene
            .draws
            .iter()
            .map(|draw| ModelInstance::new(draw, &scene.materials[draw.material]))
            .collect();
        let mut draws = Vec::with_capacity(scene.draws.len());
        for (index, draw) in scene.draws.iter().enumerate() {
            let material = &scene.materials[draw.material];
            let bind_group = u32::try_from(draw.material)
                .map_err(|_| ModelSceneError::ArithmeticOverflow("material index"))?;
            let (min, max) = scene.meshes[draw.mesh].bounds();
            let local_center = Vec3::new(
                (min[0] + max[0]) * 0.5,
                (min[1] + max[1]) * 0.5,
                (min[2] + max[2]) * 0.5,
            );
            let local_bounds = MeshBounds::from_arrays(min, max);
            let custom_pipeline = material_custom_pipeline
                .get(draw.material)
                .copied()
                .flatten();
            let blend = if let Some(spec) = material.custom_shader.as_ref() {
                spec.blend.is_transparent()
            } else {
                material.alpha_mode == ModelAlphaMode::Blend
            };
            draws.push(GpuModelDraw {
                mesh: u32::try_from(draw.mesh)
                    .map_err(|_| ModelSceneError::ArithmeticOverflow("mesh index"))?,
                bind_group,
                instance: index as u32,
                local_center,
                center: draw.model.transform_point3(local_center),
                local_bounds,
                world_bounds: local_bounds.and_then(|bounds| bounds.transform(draw.model)),
                blend,
                custom_pipeline,
            });
        }
        self.instances = create_instance_buffer(device, scene.draws.len());
        queue.write_buffer(&self.instances, 0, bytemuck::cast_slice(&instances));
        self.instance_count = instances.len() as u32;
        self.instance_data = instances;
        self.draws = draws;
        self.static_visible = vec![true; self.draws.len()];
        self.visible_static_draws = self.draws.len() as u32;
        self.draw_count = scene.draws.len() as u32;
        // Per-draw triangles: one mesh may be instanced by several nodes.
        self.triangle_count = scene
            .draws
            .iter()
            .map(|draw| scene.meshes[draw.mesh].triangle_count() as u64)
            .sum::<u64>();
        self.stats = ModelSceneStats {
            triangles: self.triangle_count,
            ..stats
        };
        Ok(self.stats)
    }

    fn upload_texture(
        &self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        texture: &ModelTexture,
    ) -> Result<GpuModelTexture, ModelSceneError> {
        upload_texture(device, queue, texture)
    }

    /// Refresh the camera/light uniform. Runs once per frame; geometry,
    /// textures and instance data stay cached from [`Self::set_scene`].
    /// Transparent draws are ordered far-to-near against the current eye.
    ///
    /// `csm` carries the shared cascades used by the colour shader and the
    /// per-cascade caster uniforms. `None` keeps the unshadowed path: the
    /// uniform advertises zero cascades and the caster is not encoded.
    pub(crate) fn prepare(
        &mut self,
        queue: &wgpu::Queue,
        view_proj: Mat4,
        eye: Vec3,
        light: &DirectionalLight,
        scene_translation: Vec3,
        csm: Option<&CsmFrame>,
    ) {
        if self.draws.is_empty() && self.dynamic_draws.is_empty() {
            self.shadow_active = false;
            self.blend_order.clear();
            self.dynamic_blend_order.clear();
            self.static_visible.clear();
            self.dynamic_visible.clear();
            self.visible_static_draws = 0;
            self.visible_dynamic_draws = 0;
            self.scene_translation = scene_translation;
            self.cascade_frustums = [None; CASCADE_COUNT];
            self.shadow_caster_counts = [0; CASCADE_COUNT];
            return;
        }
        let uniform = match csm {
            Some(csm) => {
                ModelFrameUniform::with_csm(view_proj, eye, light, scene_translation, Some(csm))
            }
            None => ModelFrameUniform::new(view_proj, eye, light, scene_translation),
        };
        queue.write_buffer(&self.frame_uniform, 0, bytemuck::bytes_of(&uniform));
        if let Some(csm) = csm {
            let translation = [
                scene_translation.x,
                scene_translation.y,
                scene_translation.z,
                0.0,
            ];
            for (index, matrix) in csm.light_view_proj.iter().enumerate() {
                let shadow_uniform = ModelShadowUniform {
                    view_proj: matrix.to_cols_array_2d(),
                    scene_translation: translation,
                };
                queue.write_buffer(
                    &self.shadow_uniforms[index],
                    0,
                    bytemuck::bytes_of(&shadow_uniform),
                );
                let full = ModelFrameUniform {
                    view_proj: matrix.to_cols_array_2d(),
                    camera_position: [0.0; 4],
                    light_direction: [0.0, 1.0, 0.0, 0.0],
                    light_color: [0.0; 4],
                    ambient: [0.0; 4],
                    scene_translation: translation,
                    light_view_proj: [Mat4::IDENTITY.to_cols_array_2d(); CASCADE_COUNT],
                    cascade_splits: [0.0; 4],
                    shadow_params: [0.0; 4],
                };
                queue.write_buffer(
                    &self.shadow_frame_uniforms[index],
                    0,
                    bytemuck::bytes_of(&full),
                );
            }
        }
        self.shadow_active = csm.is_some_and(|csm| csm.cascade_count > 0);
        self.scene_translation = scene_translation;
        self.cascade_frustums =
            std::array::from_fn(|cascade| csm.and_then(|csm| csm.cascade_frustum(cascade)));

        let frustum = Frustum::from_view_proj(view_proj);
        let static_visible: Vec<bool> = self
            .draws
            .iter()
            .map(|draw| bounds_visible(draw.world_bounds, scene_translation, &frustum))
            .collect();
        let dynamic_visible: Vec<bool> = self
            .dynamic_draws
            .iter()
            .map(|draw| bounds_visible(draw.bounds, Vec3::ZERO, &frustum))
            .collect();
        self.visible_static_draws =
            static_visible.iter().filter(|visible| **visible).count() as u32;
        self.visible_dynamic_draws =
            dynamic_visible.iter().filter(|visible| **visible).count() as u32;
        let blend_order = sorted_blend_order(
            self.draws.iter().enumerate().filter_map(|(index, draw)| {
                (draw.blend && static_visible.get(index).copied().unwrap_or(true))
                    .then_some((index, draw.center))
            }),
            eye,
        );
        let dynamic_blend_order = sorted_blend_order(
            self.dynamic_draws
                .iter()
                .enumerate()
                .filter_map(|(index, draw)| {
                    (draw.blend && dynamic_visible.get(index).copied().unwrap_or(true))
                        .then_some((index, draw.center))
                }),
            eye,
        );
        let shadow_caster_counts: [u32; CASCADE_COUNT] = std::array::from_fn(|cascade| {
            if !self.shadow_active {
                return 0;
            }
            let Some(frustum) = self.cascade_frustums[cascade].as_ref() else {
                return 0;
            };
            let static_casters = self
                .draws
                .iter()
                .filter(|draw| {
                    !draw.blend && bounds_visible(draw.world_bounds, scene_translation, frustum)
                })
                .count();
            let dynamic_casters = self
                .dynamic_draws
                .iter()
                .filter(|draw| !draw.blend && bounds_visible(draw.bounds, Vec3::ZERO, frustum))
                .count();
            (static_casters + dynamic_casters) as u32
        });
        self.static_visible = static_visible;
        self.dynamic_visible = dynamic_visible;
        self.blend_order = blend_order;
        self.dynamic_blend_order = dynamic_blend_order;
        self.shadow_caster_counts = shadow_caster_counts;
    }

    /// Draw every opaque/masked static and dynamic draw from `self` into an
    /// already-open shared cascade pass. The caller opens the pass and binds
    /// nothing else: this overrides group 0 with the model-scene per-cascade
    /// light matrix + translation and leaves the shared cascade map intact.
    pub(crate) fn encode_shadow_into(&self, pass: &mut wgpu::RenderPass<'_>, cascade: usize) {
        if !self.shadow_active || !self.has_shadow_casters() {
            return;
        }
        let Some(default_shadow_g0) = self.shadow_cascade_bind_groups.get(cascade) else {
            return;
        };
        let custom_shadow_g0 = &self.shadow_cascade_frame_b0_bind_groups[cascade];
        let mut current_shadow: Option<*const wgpu::RenderPipeline> = None;
        let mut current_shadow_group0: Option<*const wgpu::BindGroup> = None;
        let mut set_shadow =
            |pass: &mut wgpu::RenderPass<'_>, p: &wgpu::RenderPipeline, g0: &wgpu::BindGroup| {
                let pptr = p as *const wgpu::RenderPipeline;
                let gptr = g0 as *const wgpu::BindGroup;
                if current_shadow != Some(pptr) {
                    pass.set_pipeline(p);
                    current_shadow = Some(pptr);
                }
                if current_shadow_group0 != Some(gptr) {
                    pass.set_bind_group(0, g0, &[]);
                    current_shadow_group0 = Some(gptr);
                }
            };
        if !self.draws.is_empty() {
            pass.set_vertex_buffer(1, self.instances.slice(..));
            for draw in &self.draws {
                if !draw.blend
                    && self.visible_in_cascade(draw.world_bounds, self.scene_translation, cascade)
                {
                    let custom_shadow = draw
                        .custom_pipeline
                        .and_then(|i| self.custom_pipelines.get(i as usize))
                        .and_then(|p| p.shadow.as_ref());
                    let (pipeline, g0) = custom_shadow
                        .map(|sp| (sp, custom_shadow_g0))
                        .unwrap_or((&self.shadow_pipeline, default_shadow_g0));
                    set_shadow(pass, pipeline, g0);
                    let mesh = &self.meshes[draw.mesh as usize];
                    let Some(bind_group) = (if custom_shadow.is_some() {
                        self.material_bind_groups.get(draw.bind_group as usize)
                    } else {
                        self.material_shadow_bind_groups
                            .get(draw.bind_group as usize)
                            .or_else(|| self.material_bind_groups.get(draw.bind_group as usize))
                    }) else {
                        continue;
                    };
                    pass.set_bind_group(1, bind_group, &[]);
                    let instance_start = draw.instance;
                    let instance_end = instance_start + 1;
                    if instance_end > self.instance_count {
                        continue;
                    }
                    pass.set_vertex_buffer(0, mesh.vertices.slice(..));
                    pass.set_index_buffer(mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
                    pass.draw_indexed(0..mesh.index_count, 0, instance_start..instance_end);
                }
            }
        }
        if !self.dynamic_draws.is_empty() {
            pass.set_vertex_buffer(1, self.dynamic_instances.slice(..));
            for draw in &self.dynamic_draws {
                if !draw.blend && self.visible_in_cascade(draw.bounds, Vec3::ZERO, cascade) {
                    let custom_shadow = draw
                        .custom_pipeline
                        .and_then(|i| self.custom_pipelines.get(i as usize))
                        .and_then(|p| p.shadow.as_ref());
                    let (pipeline, g0) = custom_shadow
                        .map(|sp| (sp, custom_shadow_g0))
                        .unwrap_or((&self.shadow_pipeline, default_shadow_g0));
                    set_shadow(pass, pipeline, g0);
                    let Some(asset) = self.registered.get(&draw.model_id) else {
                        continue;
                    };
                    let Some(mesh) = asset.meshes.get(draw.mesh as usize) else {
                        continue;
                    };
                    let Some(bind_group) = (if custom_shadow.is_some() {
                        asset.material_bind_groups.get(draw.bind_group as usize)
                    } else {
                        asset
                            .material_shadow_bind_groups
                            .get(draw.bind_group as usize)
                            .or_else(|| asset.material_bind_groups.get(draw.bind_group as usize))
                    }) else {
                        continue;
                    };
                    if draw.instance_end > self.dynamic_instance_count {
                        continue;
                    }
                    pass.set_bind_group(1, bind_group, &[]);
                    pass.set_vertex_buffer(0, mesh.vertices.slice(..));
                    pass.set_index_buffer(mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
                    pass.draw_indexed(
                        0..mesh.index_count,
                        0,
                        draw.instance_start..draw.instance_end,
                    );
                }
            }
        }
    }

    /// Encode the static draws into the already-open PBR colour/depth targets.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        hdr: bool,
    ) {
        if self.draws.is_empty() && self.dynamic_draws.is_empty() {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-model-scene"),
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
        pass.set_bind_group(0, &self.frame_bind_group, &[]);

        let mut current_pipeline: Option<*const wgpu::RenderPipeline> = None;
        let mut set_pipeline = |pass: &mut wgpu::RenderPass<'_>, p: &wgpu::RenderPipeline| {
            let ptr = p as *const wgpu::RenderPipeline;
            if current_pipeline != Some(ptr) {
                pass.set_pipeline(p);
                current_pipeline = Some(ptr);
            }
        };
        let opaque_pipeline_for = |draw: &GpuModelDraw| -> &wgpu::RenderPipeline {
            if let Some(i) = draw
                .custom_pipeline
                .and_then(|i| self.custom_pipelines.get(i as usize))
            {
                if hdr {
                    &i.hdr
                } else {
                    &i.opaque
                }
            } else if hdr {
                &self.hdr_pipeline
            } else {
                &self.pipeline
            }
        };
        let blend_pipeline_for = |draw: &GpuModelDraw| -> &wgpu::RenderPipeline {
            if let Some(i) = draw
                .custom_pipeline
                .and_then(|i| self.custom_pipelines.get(i as usize))
            {
                if hdr {
                    &i.blend_hdr
                } else {
                    &i.blend
                }
            } else if hdr {
                &self.hdr_blend_pipeline
            } else {
                &self.blend_pipeline
            }
        };

        if !self.draws.is_empty() {
            pass.set_vertex_buffer(1, self.instances.slice(..));
            for (index, draw) in self.draws.iter().enumerate() {
                if !draw.blend && self.static_visible.get(index).copied().unwrap_or(true) {
                    set_pipeline(&mut pass, opaque_pipeline_for(draw));
                    self.encode_static_draw(&mut pass, draw);
                }
            }
        }
        if !self.dynamic_draws.is_empty() {
            pass.set_vertex_buffer(1, self.dynamic_instances.slice(..));
            for (index, draw) in self.dynamic_draws.iter().enumerate() {
                if !draw.blend && self.dynamic_visible.get(index).copied().unwrap_or(true) {
                    let pipeline = if let Some(i) = draw
                        .custom_pipeline
                        .and_then(|i| self.custom_pipelines.get(i as usize))
                    {
                        if hdr {
                            &i.hdr
                        } else {
                            &i.opaque
                        }
                    } else if hdr {
                        &self.hdr_pipeline
                    } else {
                        &self.pipeline
                    };
                    set_pipeline(&mut pass, pipeline);
                    self.encode_dynamic_draw(&mut pass, draw);
                }
            }
        }
        if !self.blend_order.is_empty() {
            pass.set_vertex_buffer(1, self.instances.slice(..));
            for index in &self.blend_order {
                if let Some(draw) = self.draws.get(*index as usize) {
                    set_pipeline(&mut pass, blend_pipeline_for(draw));
                    self.encode_static_draw(&mut pass, draw);
                }
            }
        }
        if !self.dynamic_blend_order.is_empty() {
            pass.set_vertex_buffer(1, self.dynamic_instances.slice(..));
            for index in &self.dynamic_blend_order {
                if let Some(draw) = self.dynamic_draws.get(*index as usize) {
                    let pipeline = if let Some(i) = draw
                        .custom_pipeline
                        .and_then(|i| self.custom_pipelines.get(i as usize))
                    {
                        if hdr {
                            &i.blend_hdr
                        } else {
                            &i.blend
                        }
                    } else if hdr {
                        &self.hdr_blend_pipeline
                    } else {
                        &self.blend_pipeline
                    };
                    set_pipeline(&mut pass, pipeline);
                    self.encode_dynamic_draw(&mut pass, draw);
                }
            }
        }
    }

    fn encode_static_draw(&self, pass: &mut wgpu::RenderPass<'_>, draw: &GpuModelDraw) {
        let mesh = &self.meshes[draw.mesh as usize];
        let Some(bind_group) = self.material_bind_groups.get(draw.bind_group as usize) else {
            return;
        };
        pass.set_bind_group(1, bind_group, &[]);
        let instance_start = draw.instance;
        let instance_end = instance_start + 1;
        if instance_end > self.instance_count {
            return;
        }
        pass.set_vertex_buffer(0, mesh.vertices.slice(..));
        pass.set_index_buffer(mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
        pass.draw_indexed(0..mesh.index_count, 0, instance_start..instance_end);
    }

    fn encode_dynamic_draw(&self, pass: &mut wgpu::RenderPass<'_>, draw: &DynamicModelDraw) {
        let Some(asset) = self.registered.get(&draw.model_id) else {
            return;
        };
        // An upsert may have replaced the model with fewer meshes while the
        // previous frame's draw list is still pending refresh; skip safely.
        let Some(mesh) = asset.meshes.get(draw.mesh as usize) else {
            return;
        };
        let Some(bind_group) = asset.material_bind_groups.get(draw.bind_group as usize) else {
            return;
        };
        if draw.instance_end > self.dynamic_instance_count {
            return;
        }
        pass.set_bind_group(1, bind_group, &[]);
        pass.set_vertex_buffer(0, mesh.vertices.slice(..));
        pass.set_index_buffer(mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
        pass.draw_indexed(
            0..mesh.index_count,
            0,
            draw.instance_start..draw.instance_end,
        );
    }
}

/// Far-to-near order for transparent draws, with the draw index as a stable
/// tie-breaker. Distances are squared world-space distances from the camera.
pub(crate) fn sorted_blend_order(
    draws: impl Iterator<Item = (usize, Vec3)>,
    eye: Vec3,
) -> Vec<u32> {
    let mut order: Vec<(f32, u32)> = draws
        .map(|(index, center)| ((center - eye).length_squared(), index as u32))
        .collect();
    order.sort_by(|a, b| b.0.total_cmp(&a.0).then(a.1.cmp(&b.1)));
    order.into_iter().map(|(_, index)| index).collect()
}

pub(crate) fn check_buffer_size(
    what: &'static str,
    size: u64,
    max: u64,
) -> Result<(), ModelSceneError> {
    if size > max {
        return Err(ModelSceneError::BufferTooLarge { what, size, max });
    }
    Ok(())
}
pub(crate) fn create_instance_buffer(device: &wgpu::Device, count: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-model-instances"),
        size: (count.max(1) * MODEL_INSTANCE_BYTES) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

pub(crate) fn upload_mesh(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    mesh: &ModelMesh,
) -> Result<GpuModelMesh, ModelSceneError> {
    let vertex_buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-model-vertices"),
        size: (mesh.vertices.len() * VERTEX_BYTES) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    queue.write_buffer(&vertex_buffer, 0, bytemuck::cast_slice(&mesh.vertices));
    let index_buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-model-indices"),
        size: (mesh.indices.len() * std::mem::size_of::<u32>()) as u64,
        usage: wgpu::BufferUsages::INDEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    queue.write_buffer(&index_buffer, 0, bytemuck::cast_slice(&mesh.indices));
    Ok(GpuModelMesh {
        vertices: vertex_buffer,
        indices: index_buffer,
        index_count: u32::try_from(mesh.indices.len())
            .map_err(|_| ModelSceneError::ArithmeticOverflow("index count"))?,
    })
}

/// Upload one RGBA8 texture with a generated mip chain and its sampler.
pub(crate) fn upload_texture(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    texture: &ModelTexture,
) -> Result<GpuModelTexture, ModelSceneError> {
    let asset = TextureAsset {
        width: texture.width,
        height: texture.height,
        rgba: texture.rgba.clone(),
    };
    let mips = generate_mip_chain(&asset);
    let mip_levels = u32::try_from(mips.len())
        .map_err(|_| ModelSceneError::ArithmeticOverflow("texture mips"))?;
    let gpu_texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-model-texture"),
        size: wgpu::Extent3d {
            width: texture.width,
            height: texture.height,
            depth_or_array_layers: 1,
        },
        mip_level_count: mip_levels,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: if texture.srgb {
            wgpu::TextureFormat::Rgba8UnormSrgb
        } else {
            wgpu::TextureFormat::Rgba8Unorm
        },
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    for (level, mip) in mips.iter().enumerate() {
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &gpu_texture,
                mip_level: level as u32,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            &mip.rgba,
            wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(mip.width * 4),
                rows_per_image: Some(mip.height),
            },
            wgpu::Extent3d {
                width: mip.width,
                height: mip.height,
                depth_or_array_layers: 1,
            },
        );
    }
    let view = gpu_texture.create_view(&wgpu::TextureViewDescriptor::default());
    let sampler = create_sampler(
        device,
        texture.wrap_s,
        texture.wrap_t,
        texture.mag_filter,
        texture.min_filter,
    );
    Ok(GpuModelTexture {
        view,
        sampler,
        _texture: gpu_texture,
    })
}

pub(crate) fn create_sampler(
    device: &wgpu::Device,
    wrap_s: ModelWrap,
    wrap_t: ModelWrap,
    mag_filter: ModelFilter,
    min_filter: ModelFilter,
) -> wgpu::Sampler {
    device.create_sampler(&wgpu::SamplerDescriptor {
        label: Some("oncraft-model-sampler"),
        address_mode_u: wrap_s.address_mode(),
        address_mode_v: wrap_t.address_mode(),
        address_mode_w: wgpu::AddressMode::ClampToEdge,
        mag_filter: mag_filter.filter_mode(),
        min_filter: min_filter.filter_mode(),
        mipmap_filter: min_filter.mipmap_filter(),
        ..Default::default()
    })
}

/// Layout for the five glTF material texture slots, each paired with its own
/// sampler: bindings `2n` = texture, `2n + 1` = sampler for base colour,
/// normal, metallic-roughness, occlusion and emissive respectively.
pub(crate) fn model_texture_bgl_entries() -> [wgpu::BindGroupLayoutEntry; 10] {
    let texture = |binding: u32| wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::FRAGMENT,
        ty: wgpu::BindingType::Texture {
            sample_type: wgpu::TextureSampleType::Float { filterable: true },
            view_dimension: wgpu::TextureViewDimension::D2,
            multisampled: false,
        },
        count: None,
    };
    let sampler = |binding: u32| wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::FRAGMENT,
        ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
        count: None,
    };
    [
        texture(0),
        sampler(1),
        texture(2),
        sampler(3),
        texture(4),
        sampler(5),
        texture(6),
        sampler(7),
        texture(8),
        sampler(9),
    ]
}

pub(crate) fn model_texture_bgl_entries_with_params() -> [wgpu::BindGroupLayoutEntry; 11] {
    let texture = |binding: u32| wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::FRAGMENT,
        ty: wgpu::BindingType::Texture {
            sample_type: wgpu::TextureSampleType::Float { filterable: true },
            view_dimension: wgpu::TextureViewDimension::D2,
            multisampled: false,
        },
        count: None,
    };
    let sampler = |binding: u32| wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::FRAGMENT,
        ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
        count: None,
    };
    [
        texture(0),
        sampler(1),
        texture(2),
        sampler(3),
        texture(4),
        sampler(5),
        texture(6),
        sampler(7),
        texture(8),
        sampler(9),
        wgpu::BindGroupLayoutEntry {
            binding: 10,
            visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
            ty: wgpu::BindingType::Buffer {
                ty: wgpu::BufferBindingType::Uniform,
                has_dynamic_offset: false,
                min_binding_size: wgpu::BufferSize::new(
                    (std::mem::size_of::<[f32; 4]>() * crate::shader_material::MAX_PARAMETERS)
                        as u64,
                ),
            },
            count: None,
        },
    ]
}

fn material_texture_entries<'a>(
    material: &ModelMaterial,
    textures: &'a [GpuModelTexture],
    fallback: &'a FallbackTexture,
) -> [wgpu::BindGroupEntry<'a>; 10] {
    let slot = |index: Option<usize>| index.and_then(|index| textures.get(index));
    let base = slot(material.base_color_texture);
    let normal = slot(material.normal_texture);
    let metallic_roughness = slot(material.metallic_roughness_texture);
    let occlusion = slot(material.occlusion_texture);
    let emissive = slot(material.emissive_texture);
    [
        wgpu::BindGroupEntry {
            binding: 0,
            resource: wgpu::BindingResource::TextureView(
                base.map_or(&fallback.white_srgb_view, |t| &t.view),
            ),
        },
        wgpu::BindGroupEntry {
            binding: 1,
            resource: wgpu::BindingResource::Sampler(
                base.map_or(&fallback.sampler, |t| &t.sampler),
            ),
        },
        wgpu::BindGroupEntry {
            binding: 2,
            resource: wgpu::BindingResource::TextureView(
                normal.map_or(&fallback.normal_view, |t| &t.view),
            ),
        },
        wgpu::BindGroupEntry {
            binding: 3,
            resource: wgpu::BindingResource::Sampler(
                normal.map_or(&fallback.sampler, |t| &t.sampler),
            ),
        },
        wgpu::BindGroupEntry {
            binding: 4,
            resource: wgpu::BindingResource::TextureView(
                metallic_roughness.map_or(&fallback.white_linear_view, |t| &t.view),
            ),
        },
        wgpu::BindGroupEntry {
            binding: 5,
            resource: wgpu::BindingResource::Sampler(
                metallic_roughness.map_or(&fallback.sampler, |t| &t.sampler),
            ),
        },
        wgpu::BindGroupEntry {
            binding: 6,
            resource: wgpu::BindingResource::TextureView(
                occlusion.map_or(&fallback.white_linear_view, |t| &t.view),
            ),
        },
        wgpu::BindGroupEntry {
            binding: 7,
            resource: wgpu::BindingResource::Sampler(
                occlusion.map_or(&fallback.sampler, |t| &t.sampler),
            ),
        },
        wgpu::BindGroupEntry {
            binding: 8,
            resource: wgpu::BindingResource::TextureView(
                emissive.map_or(&fallback.white_srgb_view, |t| &t.view),
            ),
        },
        wgpu::BindGroupEntry {
            binding: 9,
            resource: wgpu::BindingResource::Sampler(
                emissive.map_or(&fallback.sampler, |t| &t.sampler),
            ),
        },
    ]
}

pub(crate) fn create_material_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    material: &ModelMaterial,
    textures: &[GpuModelTexture],
    fallback: &FallbackTexture,
) -> wgpu::BindGroup {
    let entries = material_texture_entries(material, textures, fallback);
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-model-material-bg"),
        layout,
        entries: &entries,
    })
}

pub(crate) fn create_custom_material_bind_group(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    layout: &wgpu::BindGroupLayout,
    material: &ModelMaterial,
    textures: &[GpuModelTexture],
    fallback: &FallbackTexture,
    params: &[[f32; 4]; crate::shader_material::MAX_PARAMETERS],
) -> wgpu::BindGroup {
    let params_buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-model-custom-params"),
        size: (std::mem::size_of::<[f32; 4]>() * crate::shader_material::MAX_PARAMETERS) as u64,
        usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    queue.write_buffer(&params_buffer, 0, bytemuck::cast_slice(params));
    let texture_entries = material_texture_entries(material, textures, fallback);
    let mut entries: Vec<wgpu::BindGroupEntry<'_>> = texture_entries.to_vec();
    entries.push(wgpu::BindGroupEntry {
        binding: 10,
        resource: params_buffer.as_entire_binding(),
    });
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-model-custom-material-bg"),
        layout,
        entries: &entries,
    })
}

pub(crate) fn create_fallback_textures(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
) -> FallbackTexture {
    let (white_srgb, white_srgb_view) = create_solid_texture(
        device,
        queue,
        "oncraft-model-white-srgb",
        wgpu::TextureFormat::Rgba8UnormSrgb,
        [255, 255, 255, 255],
    );
    let (white_linear, white_linear_view) = create_solid_texture(
        device,
        queue,
        "oncraft-model-white-linear",
        wgpu::TextureFormat::Rgba8Unorm,
        [255, 255, 255, 255],
    );
    let (normal, normal_view) = create_solid_texture(
        device,
        queue,
        "oncraft-model-normal",
        wgpu::TextureFormat::Rgba8Unorm,
        [128, 128, 255, 255],
    );
    let sampler = create_sampler(
        device,
        ModelWrap::Repeat,
        ModelWrap::Repeat,
        ModelFilter::Linear,
        ModelFilter::Linear,
    );
    FallbackTexture {
        _white_srgb: white_srgb,
        white_srgb_view,
        _white_linear: white_linear,
        white_linear_view,
        _normal: normal,
        normal_view,
        sampler,
    }
}

pub(crate) fn create_solid_texture(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    label: &str,
    format: wgpu::TextureFormat,
    pixel: [u8; 4],
) -> (wgpu::Texture, wgpu::TextureView) {
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some(label),
        size: wgpu::Extent3d {
            width: 1,
            height: 1,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    queue.write_texture(
        wgpu::TexelCopyTextureInfo {
            texture: &texture,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        &pixel,
        wgpu::TexelCopyBufferLayout {
            offset: 0,
            bytes_per_row: Some(4),
            rows_per_image: Some(1),
        },
        wgpu::Extent3d {
            width: 1,
            height: 1,
            depth_or_array_layers: 1,
        },
    );
    let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
    (texture, view)
}

fn create_custom_model_pipelines(
    device: &wgpu::Device,
    layout: &wgpu::PipelineLayout,
    shadow_layout: &wgpu::PipelineLayout,
    spec: &crate::shader_material::CustomShaderSpec,
    color_format: wgpu::TextureFormat,
    hdr_color_format: wgpu::TextureFormat,
) -> CustomPipelines {
    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-model-custom-shader"),
        source: wgpu::ShaderSource::Wgsl(spec.wgsl.clone().into()),
    });
    let cull_mode = match spec.cull {
        crate::shader_material::CustomShaderCull::Back => Some(wgpu::Face::Back),
        crate::shader_material::CustomShaderCull::Front => Some(wgpu::Face::Front),
        crate::shader_material::CustomShaderCull::None => None,
    };
    let transparent = spec.blend.is_transparent();
    let blend_state = spec.blend.blend_state();
    let mk = |fmt: wgpu::TextureFormat,
              label: &str,
              blend: Option<wgpu::BlendState>|
     -> wgpu::RenderPipeline {
        device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some(label),
            layout: Some(layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                buffers: &[Some(model_vertex_layout()), Some(model_instance_layout())],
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
                depth_write_enabled: Some(blend.is_none()),
                depth_compare: Some(wgpu::CompareFunction::LessEqual),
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
                    blend,
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            multiview_mask: None,
            cache: None,
        })
    };
    // Host-generated depth-only shadow pipeline from the custom `vs_main`.
    // Only safe when the shader does not sample the CSM (writing shadow map
    // while binding it for sampling conflicts) and is not blended.
    let shadow = (!transparent && !spec.reflection.uses_shadow).then(|| {
        device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("oncraft-model-custom-shadow-pipeline"),
            layout: Some(shadow_layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                buffers: &[Some(model_vertex_layout()), Some(model_instance_layout())],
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
    CustomPipelines {
        opaque: mk(color_format, "oncraft-model-custom-pipeline", None),
        hdr: mk(hdr_color_format, "oncraft-model-custom-hdr-pipeline", None),
        blend: mk(
            color_format,
            "oncraft-model-custom-blend-pipeline",
            blend_state,
        ),
        blend_hdr: mk(
            hdr_color_format,
            "oncraft-model-custom-hdr-blend-pipeline",
            blend_state,
        ),
        shadow,
    }
}

fn create_model_pipeline(
    device: &wgpu::Device,
    shader: &wgpu::ShaderModule,
    layout: &wgpu::PipelineLayout,
    color_format: wgpu::TextureFormat,
    label: &str,
    alpha_blend: bool,
) -> wgpu::RenderPipeline {
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some(label),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[Some(model_vertex_layout()), Some(model_instance_layout())],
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
            depth_write_enabled: Some(!alpha_blend),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState::default(),
        }),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: shader,
            entry_point: Some("fs_main"),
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

/// Depth-only alpha-tested caster for imported static/dynamic draws. Both
/// faces are rasterised; the fragment shader discards back faces of
/// single-sided non-foliage materials so double-sided and foliage silhouettes
/// cast their true shape. Blend draws never reach this pipeline.
fn create_model_shadow_pipeline(
    device: &wgpu::Device,
    layout: &wgpu::PipelineLayout,
) -> wgpu::RenderPipeline {
    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-model-shadow-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/shadow_model_scene.wgsl").into()),
    });
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-model-shadow-pipeline"),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: &shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[Some(model_vertex_layout()), Some(model_instance_layout())],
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

#[cfg(test)]
mod tests {
    use super::*;

    fn triangle_scene() -> ModelScene {
        ModelScene {
            meshes: vec![ModelMesh {
                vertices: vec![
                    Vertex {
                        position: [0.0, 0.0, 0.0],
                        normal: [0.0, 1.0, 0.0],
                        uv: [0.0, 0.0],
                    },
                    Vertex {
                        position: [1.0, 0.0, 0.0],
                        normal: [0.0, 1.0, 0.0],
                        uv: [1.0, 0.0],
                    },
                    Vertex {
                        position: [0.0, 0.0, 1.0],
                        normal: [0.0, 1.0, 0.0],
                        uv: [0.0, 1.0],
                    },
                ],
                indices: vec![0, 1, 2],
            }],
            materials: vec![ModelMaterial::default()],
            textures: Vec::new(),
            draws: vec![ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::from_translation(Vec3::new(0.0, 1.0, 0.0)),
            }],
        }
    }

    #[test]
    fn instance_override_shader_group_key_separates_override_from_material_path() {
        let wgsl = r#"
struct Frame { view_proj: mat4x4<f32> };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
        let material = std::sync::Arc::new(
            crate::shader_material::CustomShaderSpec::new(
                "mat",
                wgsl,
                [[1.0, 0.0, 0.0, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
                crate::shader_material::CustomShaderBlend::Opaque,
                crate::shader_material::CustomShaderCull::Back,
            )
            .expect("material shader"),
        );
        let override_shader = std::sync::Arc::new(
            crate::shader_material::CustomShaderSpec::new(
                "override",
                wgsl,
                [[0.0, 1.0, 0.0, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
                crate::shader_material::CustomShaderBlend::Opaque,
                crate::shader_material::CustomShaderCull::Back,
            )
            .expect("override shader"),
        );

        let none_key = instance_override_shader_group_key(None);
        let override_key = instance_override_shader_group_key(Some(&override_shader));
        let same_as_material_override = instance_override_shader_group_key(Some(&material));

        // No valid override is always the material path.
        assert_eq!(None, none_key);
        // Explicit override is a distinct batch key, even if it equals a submesh material.
        assert_ne!(none_key, same_as_material_override);
        assert_ne!(override_key, same_as_material_override);
    }

    #[test]
    fn effective_model_shader_group_key_separates_override_and_falls_back() {
        let wgsl = r#"
struct Frame { view_proj: mat4x4<f32> };
@group(0) @binding(0) var<uniform> frame: Frame;
@group(1) @binding(10) var<uniform> material_params: array<vec4<f32>, 4>;
struct VsIn { @location(0) position: vec3<f32>, @location(1) normal: vec3<f32>, @location(2) uv: vec2<f32>, @location(4) model_0: vec4<f32>, @location(5) model_1: vec4<f32>, @location(6) model_2: vec4<f32>, @location(7) model_3: vec4<f32>, @location(8) normal_0: vec4<f32>, @location(9) normal_1: vec4<f32>, @location(10) normal_2: vec4<f32>, @location(11) base_color: vec4<f32>, @location(12) emissive_flags: vec4<f32>, @location(13) params: vec4<f32>, @location(14) texture_flags: vec4<f32>, @location(15) material_params_in: vec4<f32>, };
struct VsOut { @builtin(position) clip: vec4<f32>, @location(0) color: vec4<f32> };
@vertex fn vs_main(input: VsIn) -> VsOut { let model = mat4x4<f32>(input.model_0, input.model_1, input.model_2, input.model_3); var out: VsOut; out.clip = frame.view_proj * (model * vec4<f32>(input.position, 1.0)); out.color = material_params[0]; return out; }
@fragment fn fs_main(input: VsOut) -> @location(0) vec4<f32> { return input.color; }
"#;
        let material = std::sync::Arc::new(
            crate::shader_material::CustomShaderSpec::new(
                "mat",
                wgsl,
                [[1.0, 0.0, 0.0, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
                crate::shader_material::CustomShaderBlend::Opaque,
                crate::shader_material::CustomShaderCull::Back,
            )
            .expect("material shader"),
        );
        let override_same_model = std::sync::Arc::new(
            crate::shader_material::CustomShaderSpec::new(
                "override",
                wgsl,
                [[0.0, 1.0, 0.0, 1.0], [0.0; 4], [0.0; 4], [0.0; 4]],
                crate::shader_material::CustomShaderBlend::Opaque,
                crate::shader_material::CustomShaderCull::Back,
            )
            .expect("override shader"),
        );
        let material_key = effective_model_shader_group_key(None, Some(&material));
        let override_key =
            effective_model_shader_group_key(Some(&override_same_model), Some(&material));
        let same_as_material = effective_model_shader_group_key(Some(&material), Some(&material));
        let none_key = effective_model_shader_group_key(None, None);

        assert_ne!(material_key, override_key);
        assert_eq!(material_key, same_as_material);
        assert_eq!(None, none_key);
    }

    #[test]
    fn instance_override_applies_transform_tint_and_emissive() {
        let material = ModelMaterial {
            base_color: [0.8, 0.5, 0.25, 1.0],
            emissive: [0.02, 0.03, 0.04],
            ..ModelMaterial::default()
        };
        let model = Mat4::from_translation(Vec3::new(1.0, 2.0, 3.0));
        let instance =
            ModelInstance::with_override(model, &material, [0.5, 0.25, 1.0, 0.75], [0.1, 0.2, 0.3]);
        assert_eq!(model.to_cols_array_2d(), instance.model);
        assert_eq!([0.4, 0.125, 0.25, 0.75], instance.base_color);
        assert!((instance.emissive_flags[0] - 0.12).abs() < 1e-6);
        assert!((instance.emissive_flags[1] - 0.23).abs() < 1e-6);
        assert!((instance.emissive_flags[2] - 0.34).abs() < 1e-6);
        assert_eq!(0.0, instance.emissive_flags[3]);
    }

    #[test]
    fn model_instance_update_keeps_material_and_rebuilds_normals() {
        let material = ModelMaterial {
            base_color: [0.8, 0.5, 0.25, 1.0],
            emissive: [0.02, 0.03, 0.04],
            base_color_texture: Some(0),
            ..ModelMaterial::default()
        };
        let original = ModelInstance::new(
            &ModelDraw {
                mesh: 0,
                material: 0,
                model: Mat4::from_translation(Vec3::new(1.0, 2.0, 3.0)),
            },
            &material,
        );
        let scaled = Mat4::from_translation(Vec3::new(-2.0, 0.5, 4.0))
            * Mat4::from_scale(Vec3::new(2.0, 1.0, 0.5));
        let updated = original.with_model(scaled);
        assert_eq!(scaled.to_cols_array_2d(), updated.model);
        assert_eq!(original.base_color, updated.base_color);
        assert_eq!(original.emissive_flags, updated.emissive_flags);
        assert_eq!(original.params, updated.params);
        assert_eq!(original.texture_flags, updated.texture_flags);
        assert_eq!(original.material_params, updated.material_params);
        assert_eq!(normal_rows(scaled), updated.normal);
    }

    #[test]
    fn instance_packs_texture_flags_strengths_and_double_sided() {
        let material = ModelMaterial {
            base_color_texture: Some(0),
            metallic_roughness_texture: Some(1),
            normal_texture: Some(2),
            normal_scale: 0.5,
            occlusion_texture: Some(3),
            occlusion_strength: 1.5,
            emissive_texture: Some(4),
            double_sided: true,
            foliage: true,
            alpha_mode: ModelAlphaMode::Blend,
            ..ModelMaterial::default()
        };
        let instance = ModelInstance::with_override(Mat4::IDENTITY, &material, [1.0; 4], [0.0; 3]);
        assert_eq!([1.0, 1.0, 1.0, 1.0], instance.texture_flags);
        assert_eq!([0.5, 1.0, 1.0, 1.0], instance.material_params);
        let foliage_only = ModelMaterial {
            foliage: true,
            ..ModelMaterial::default()
        };
        let foliage =
            ModelInstance::with_override(Mat4::IDENTITY, &foliage_only, [1.0; 4], [0.0; 3]);
        assert_eq!([1.0, 1.0, 1.0, 1.0], foliage.material_params);
        assert_eq!(1.0, instance.emissive_flags[3]);
        assert_eq!(1.0, instance.params[3]);
        let opaque = ModelInstance::with_override(
            Mat4::IDENTITY,
            &ModelMaterial::default(),
            [1.0; 4],
            [0.0; 3],
        );
        assert_eq!([0.0; 4], opaque.texture_flags);
        assert_eq!([1.0, 1.0, 0.0, 0.0], opaque.material_params);
        assert_eq!(0.0, opaque.emissive_flags[3]);
        assert_eq!(0.0, opaque.params[3]);
        let last = MODEL_INSTANCE_ATTRIBUTES[MODEL_INSTANCE_ATTRIBUTES.len() - 1];
        assert_eq!(
            MODEL_INSTANCE_BYTES,
            last.offset as usize + std::mem::size_of::<[f32; 4]>()
        );
    }

    #[test]
    fn validate_rejects_bad_material_textures_and_non_finite_strengths() {
        let mut scene = triangle_scene();
        scene.materials[0].normal_texture = Some(0);
        assert!(matches!(
            scene.validate(),
            Err(ModelSceneError::InvalidMaterialTexture {
                material: 0,
                texture: 0,
                textures: 0
            })
        ));

        let mut scene = triangle_scene();
        scene.materials[0].normal_scale = f32::NAN;
        assert!(matches!(
            scene.validate(),
            Err(ModelSceneError::NonFiniteMaterial(0))
        ));

        let mut scene = triangle_scene();
        scene.materials[0].occlusion_strength = f32::INFINITY;
        assert!(matches!(
            scene.validate(),
            Err(ModelSceneError::NonFiniteMaterial(0))
        ));
    }

    #[test]
    fn validate_accepts_a_tiny_triangle() {
        let scene = triangle_scene();
        scene.validate().expect("triangle validates");
        assert_eq!(1, scene.stats().draws);
        assert_eq!(3, scene.stats().vertices);
        assert_eq!(1, scene.stats().triangles);
    }

    #[test]
    fn validate_rejects_out_of_range_indices() {
        let mut scene = triangle_scene();
        scene.meshes[0].indices[2] = 9;
        assert!(matches!(
            scene.validate(),
            Err(ModelSceneError::IndexOutOfRange { .. })
        ));
    }

    #[test]
    fn validate_rejects_non_finite_transforms() {
        let mut scene = triangle_scene();
        scene.draws[0].model.w_axis.x = f32::NAN;
        assert!(matches!(
            scene.validate(),
            Err(ModelSceneError::NonFiniteDrawTransform(0))
        ));
    }

    #[test]
    fn validate_rejects_a_texture_with_the_wrong_byte_count() {
        let mut scene = triangle_scene();
        scene.textures.push(ModelTexture {
            width: 2,
            height: 2,
            rgba: vec![0; 8],
            wrap_s: ModelWrap::Repeat,
            wrap_t: ModelWrap::Repeat,
            mag_filter: ModelFilter::Linear,
            min_filter: ModelFilter::Linear,
            srgb: true,
        });
        assert!(matches!(
            scene.validate(),
            Err(ModelSceneError::TextureSizeMismatch { .. })
        ));
    }

    #[test]
    fn mask_cutoff_is_ignored_outside_mask_mode() {
        let mask = ModelMaterial {
            alpha_cutoff: 0.4,
            alpha_mode: ModelAlphaMode::Mask,
            ..ModelMaterial::default()
        };
        assert_eq!(
            0.4,
            ModelInstance::with_override(Mat4::IDENTITY, &mask, [1.0; 4], [0.0; 3]).params[2]
        );
        for mode in [ModelAlphaMode::Opaque, ModelAlphaMode::Blend] {
            let material = ModelMaterial {
                alpha_cutoff: 0.4,
                alpha_mode: mode,
                ..ModelMaterial::default()
            };
            assert_eq!(
                0.0,
                ModelInstance::with_override(Mat4::IDENTITY, &material, [1.0; 4], [0.0; 3]).params
                    [2]
            );
        }
    }

    #[test]
    fn frame_uniform_carries_scene_translation() {
        let uniform = ModelFrameUniform::new(
            Mat4::IDENTITY,
            Vec3::ZERO,
            &DirectionalLight::default(),
            Vec3::new(-1.0, -2.0, -3.0),
        );
        assert_eq!([-1.0, -2.0, -3.0, 0.0], uniform.scene_translation);
        assert_eq!(432, std::mem::size_of::<ModelFrameUniform>());
        assert_eq!(16, std::mem::align_of::<ModelFrameUniform>());
        assert_eq!(
            128,
            std::mem::offset_of!(ModelFrameUniform, scene_translation)
        );
        assert_eq!(
            144,
            std::mem::offset_of!(ModelFrameUniform, light_view_proj)
        );
        assert_eq!(400, std::mem::offset_of!(ModelFrameUniform, cascade_splits));
        assert_eq!(416, std::mem::offset_of!(ModelFrameUniform, shadow_params));
        assert_eq!(
            [Mat4::IDENTITY.to_cols_array_2d(); CASCADE_COUNT],
            uniform.light_view_proj
        );
        assert_eq!([0.0; CASCADE_COUNT], uniform.cascade_splits);
        assert_eq!([0.0; 4], uniform.shadow_params);
    }

    #[test]
    fn frame_uniform_packs_active_csm_cascades() {
        let csm = CsmFrame {
            light_view_proj: [
                Mat4::from_translation(Vec3::new(1.0, 0.0, 0.0)),
                Mat4::from_translation(Vec3::new(2.0, 0.0, 0.0)),
                Mat4::from_translation(Vec3::new(3.0, 0.0, 0.0)),
                Mat4::IDENTITY,
            ],
            splits: [10.0, 20.0, 40.0, 80.0],
            texel_uv: 1.0 / 2048.0,
            depth_bias: 0.002,
            shadow_strength: 1.0,
            cascade_count: 4,
        };
        let uniform = ModelFrameUniform::with_csm(
            Mat4::IDENTITY,
            Vec3::ZERO,
            &DirectionalLight::default(),
            Vec3::new(-4.0, 0.0, 0.0),
            Some(&csm),
        );
        assert_eq!(
            csm.light_view_proj[0].to_cols_array_2d(),
            uniform.light_view_proj[0]
        );
        assert_eq!(
            csm.light_view_proj[2].to_cols_array_2d(),
            uniform.light_view_proj[2]
        );
        assert_eq!([10.0, 20.0, 40.0, 80.0], uniform.cascade_splits);
        assert_eq!([1.0 / 2048.0, 0.002, 0.0, 4.0], uniform.shadow_params);
        assert_eq!([-4.0, 0.0, 0.0, 0.0], uniform.scene_translation);
    }

    #[test]
    fn shadow_uniform_packs_light_matrix_and_translation() {
        assert_eq!(80, std::mem::size_of::<ModelShadowUniform>());
        assert_eq!(16, std::mem::align_of::<ModelShadowUniform>());
        assert_eq!(0, std::mem::offset_of!(ModelShadowUniform, view_proj));
        assert_eq!(
            64,
            std::mem::offset_of!(ModelShadowUniform, scene_translation)
        );
        let matrix = Mat4::from_translation(Vec3::new(5.0, 6.0, 7.0));
        let uniform = ModelShadowUniform {
            view_proj: matrix.to_cols_array_2d(),
            scene_translation: [-1.0, -2.0, -3.0, 0.0],
        };
        assert_eq!(matrix.to_cols_array_2d(), uniform.view_proj);
        assert_eq!([-1.0, -2.0, -3.0, 0.0], uniform.scene_translation);
    }

    #[test]
    fn blend_order_is_far_to_near_and_ties_by_index() {
        let eye = Vec3::ZERO;
        let order = sorted_blend_order(
            [
                (0, Vec3::new(0.0, 0.0, -2.0)),
                (1, Vec3::new(0.0, 0.0, -8.0)),
                (2, Vec3::new(3.0, 0.0, 0.0)),
                (3, Vec3::new(0.0, 0.0, 3.0)),
            ]
            .into_iter(),
            eye,
        );
        assert_eq!(vec![1, 2, 3, 0], order);
    }

    #[test]
    fn mesh_bounds_transform_translate_and_cull_conservatively() {
        let local = MeshBounds::from_arrays([-1.0, -1.0, -1.0], [1.0, 1.0, 1.0]).unwrap();
        let moved = local
            .transform(Mat4::from_translation(Vec3::new(0.0, 0.0, -10.0)))
            .unwrap();
        assert_eq!(Vec3::new(-1.0, -1.0, -11.0), moved.min);
        assert_eq!(Vec3::new(1.0, 1.0, -9.0), moved.max);

        use glam::camera::rh::proj::directx;
        let frustum = Frustum::from_view_proj(directx::perspective(1.0, 1.6, 0.1, 100.0));
        assert!(moved.visible_in(Vec3::ZERO, &frustum));
        let behind = local
            .transform(Mat4::from_translation(Vec3::new(0.0, 0.0, 10.0)))
            .unwrap();
        assert!(!behind.visible_in(Vec3::ZERO, &frustum));
        let far = local
            .transform(Mat4::from_translation(Vec3::new(200.0, 0.0, -10.0)))
            .unwrap();
        assert!(!far.visible_in(Vec3::ZERO, &frustum));
        // `scene_translation` carries authored-world bounds into render space.
        assert!(far.visible_in(Vec3::new(-200.0, 0.0, 0.0), &frustum));
        assert!(bounds_visible(None, Vec3::ZERO, &frustum));
        assert!(!bounds_visible(Some(behind), Vec3::ZERO, &frustum));

        // Rotation expands the AABB conservatively around all eight corners.
        let rotated = local
            .transform(Mat4::from_rotation_z(std::f32::consts::FRAC_PI_4))
            .unwrap();
        let extent = 2.0_f32.sqrt();
        assert!((rotated.max.x - extent).abs() < 1e-5);
        assert!((rotated.max.y - extent).abs() < 1e-5);

        // Invalid bounds disable culling instead of hiding geometry.
        assert!(MeshBounds::from_arrays([f32::NAN, 0.0, 0.0], [1.0, 1.0, 1.0]).is_none());
        assert!(local
            .transform(Mat4::from_translation(Vec3::new(f32::INFINITY, 0.0, 0.0)))
            .is_none());
    }
}
