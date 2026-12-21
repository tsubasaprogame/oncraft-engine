//! Versioned, deterministic JSON schema for an imported glTF scene.
//!
//! Every collection is a `Vec` sorted by source index (then name where two
//! entries can share an index during merging). Output field order is the struct
//! declaration order; no `HashMap` reaches serialization.

use serde::{Deserialize, Serialize};

/// Stable format marker for [`ImportedScene`].
pub const SCENE_FORMAT: &str = "oncraft.gltf";
/// Current schema version.
pub const SCENE_VERSION: u32 = 1;

/// Root document written by the importer.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedScene {
    pub format: String,
    pub version: u32,
    pub source: ImportedSource,
    pub nodes: Vec<ImportedNode>,
    pub meshes: Vec<ImportedMesh>,
    pub materials: Vec<ImportedMaterial>,
    pub textures: Vec<ImportedTexture>,
    pub skins: Vec<ImportedSkin>,
    pub animations: Vec<ImportedAnimation>,
    pub cameras: Vec<ImportedCamera>,
    pub lights: Vec<ImportedLight>,
    pub stats: ImportStats,
}

/// Source container and glTF metadata that does not affect geometry.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedSource {
    pub container: SourceContainer,
    pub generator: Option<String>,
    pub copyright: Option<String>,
    /// Sorted for determinism because the list is a set in glTF practice.
    pub extensions_used: Vec<String>,
    pub extensions_required: Vec<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SourceContainer {
    Glb,
    Gltf,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedNode {
    pub index: u32,
    pub name: Option<String>,
    pub parent: Option<u32>,
    pub translation: [f32; 3],
    pub rotation: [f32; 4],
    pub scale: [f32; 3],
    pub mesh: Option<u32>,
    pub skin: Option<u32>,
    pub camera: Option<u32>,
    pub light: Option<u32>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedMesh {
    pub index: u32,
    pub name: Option<String>,
    pub primitives: Vec<ImportedPrimitive>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedPrimitive {
    pub index: u32,
    /// Source glTF topology. Geometry below is always a de-indexed triangle
    /// list; strips and fans are converted deterministically.
    pub source_mode: PrimitiveMode,
    pub material: Option<u32>,
    pub source_triangle_count: u32,
    pub geometry: ImportedGeometry,
    /// Additional LODs, level 1..N. Level 0 is `geometry`.
    pub lods: Vec<ImportedLod>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedLod {
    pub level: u32,
    pub ratio: f32,
    /// Relative error reported by the simplifier; `0.0` when unmodified.
    pub target_error_relative: f32,
    pub geometry: ImportedGeometry,
}

/// Geometry shared by the base primitive and every generated LOD.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedGeometry {
    pub positions: Vec<[f32; 3]>,
    pub normals: Option<Vec<[f32; 3]>>,
    pub tangents: Option<Vec<[f32; 4]>>,
    /// UV set 0..N, each indexed by vertex.
    pub uv_sets: Vec<Vec<[f32; 2]>>,
    /// Vertex color set 0..N, each indexed by vertex.
    pub color_sets: Vec<Vec<[f32; 4]>>,
    /// Raw glTF JOINTS_0. Values index the skin chosen by the referencing
    /// node's `skin` field.
    pub joints: Option<Vec<[u16; 4]>>,
    /// Raw glTF WEIGHTS_0.
    pub weights: Option<Vec<[f32; 4]>>,
    pub indices: Vec<u32>,
    pub bounds: ImportedBounds,
    pub vertex_count: u32,
    pub triangle_count: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct ImportedBounds {
    pub min: [f32; 3],
    pub max: [f32; 3],
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PrimitiveMode {
    Triangles,
    TriangleStrip,
    TriangleFan,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedMaterial {
    pub index: u32,
    pub name: Option<String>,
    pub base_color_factor: [f32; 4],
    pub metallic_factor: f32,
    pub roughness_factor: f32,
    pub emissive_factor: [f32; 3],
    pub emissive_strength: Option<f32>,
    pub alpha_mode: AlphaMode,
    pub alpha_cutoff: Option<f32>,
    pub double_sided: bool,
    /// `ONCRAFT_materials_foliage`: render both faces with the same geometric
    /// normal and two-sided (wrapped) diffuse lighting. Omitted when false so
    /// existing cooked JSON stays byte-compatible.
    #[serde(default, skip_serializing_if = "is_false")]
    pub foliage: bool,
    pub base_color_texture: Option<TextureRef>,
    pub metallic_roughness_texture: Option<TextureRef>,
    pub normal_texture: Option<TextureRef>,
    /// glTF `normalTexture.scale`; omitted when absent or `1.0` so default
    /// cooked JSON stays byte-compatible.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub normal_scale: Option<f32>,
    pub occlusion_texture: Option<TextureRef>,
    /// glTF `occlusionTexture.strength`; omitted when absent or `1.0`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub occlusion_strength: Option<f32>,
    pub emissive_texture: Option<TextureRef>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AlphaMode {
    Opaque,
    Mask,
    Blend,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct TextureRef {
    pub texture: u32,
    pub tex_coord: u32,
}

/// A glTF texture plus the decoded/pass-through payload of its source image.
///
/// `raw` is deliberately not serialized: the CLI writes it to `blob`, while a
/// deserialized scene keeps only the metadata and hash.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedTexture {
    pub index: u32,
    pub name: Option<String>,
    pub source_image: u32,
    /// MIME type declared by the source (or inferred from magic bytes).
    pub source_mime: String,
    pub format: TextureFormat,
    pub width: u32,
    pub height: u32,
    pub byte_length: u64,
    pub sha256: String,
    /// Relative blob path, always using `/` separators.
    pub blob: String,
    /// Cook-time encoder metadata. Omitted for pass-through/non-encoded
    /// textures so the default JSON stays byte-compatible.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub encoding: Option<TextureEncoding>,
    pub sampler: ImportedSampler,
    #[serde(skip)]
    pub(crate) raw: Vec<u8>,
}

impl ImportedTexture {
    /// Payload bytes for a freshly imported texture; empty after a JSON
    /// round-trip because payloads live in the blob files.
    pub fn bytes(&self) -> &[u8] {
        &self.raw
    }

    pub(crate) fn new(raw: Vec<u8>, mut texture: ImportedTexture) -> Self {
        texture.byte_length = raw.len() as u64;
        texture.raw = raw;
        texture
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TextureFormat {
    /// Decoded, tightly packed RGBA8 (4 bytes per pixel, row-major).
    Rgba8,
    /// Original KTX2 container passed through without transcoding.
    Ktx2,
}

/// Stable, clock-free description of how a texture was cooked.
///
/// Written next to the texture blob in the scene JSON and as compact JSON in
/// the OCPK entry metadata. It records both the encoder and the final GPU
/// container format; readers still treat the KTX2 header as the source of
/// truth.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TextureEncoding {
    /// Encoder implementation, for example `"basis-universal"`.
    pub encoder: String,
    /// Encoder crate version.
    pub encoder_version: String,
    /// Encoder input layout, always `"rgba8"` for this path.
    pub source_format: String,
    /// Intermediate basis format, for example `"uastc4x4"`.
    pub basis_format: String,
    /// Final block-compressed KTX2 format, for example `"bc7"` or
    /// `"bc7_srgb"`.
    pub output_format: String,
    /// Vulkan format value stored in the KTX2 header.
    pub vk_format: u32,
    /// Number of mip levels stored in the container.
    pub mip_levels: u32,
    /// Whether the encoder used sRGB metrics and an sRGB VkFormat.
    pub srgb: bool,
    /// Whether normal-map tuning (linear, no selector RDO) was applied.
    pub normal_map: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ImportedSampler {
    pub mag_filter: String,
    pub min_filter: String,
    pub wrap_s: String,
    pub wrap_t: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedSkin {
    pub index: u32,
    pub name: Option<String>,
    pub joints: Vec<u32>,
    pub skeleton: Option<u32>,
    /// Column-major 4x4 inverse bind matrices, one per joint. Absent when the
    /// source omits the accessor (glTF then implies identity matrices).
    pub inverse_bind_matrices: Option<Vec<[f32; 16]>>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedAnimation {
    pub index: u32,
    pub name: Option<String>,
    pub samplers: Vec<ImportedAnimationSampler>,
    pub channels: Vec<ImportedAnimationChannel>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedAnimationSampler {
    pub index: u32,
    pub interpolation: Interpolation,
    pub input: Vec<f32>,
    pub output: AnimationOutput,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", content = "values", rename_all = "snake_case")]
pub enum AnimationOutput {
    Translations(Vec<[f32; 3]>),
    Rotations(Vec<[f32; 4]>),
    Scales(Vec<[f32; 3]>),
    MorphTargetWeights(Vec<f32>),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Interpolation {
    Linear,
    Step,
    CubicSpline,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedAnimationChannel {
    pub index: u32,
    pub sampler: u32,
    pub target_node: u32,
    pub path: AnimationPath,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AnimationPath {
    Translation,
    Rotation,
    Scale,
    Weights,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedCamera {
    pub index: u32,
    pub name: Option<String>,
    pub projection: CameraProjection,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum CameraProjection {
    Perspective {
        yfov: f32,
        znear: f32,
        zfar: Option<f32>,
        aspect_ratio: Option<f32>,
    },
    Orthographic {
        xmag: f32,
        ymag: f32,
        znear: f32,
        zfar: f32,
    },
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ImportedLight {
    pub index: u32,
    pub name: Option<String>,
    pub kind: LightKind,
    pub color: [f32; 3],
    pub intensity: f32,
    pub range: Option<f32>,
    pub spot: Option<SpotLight>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum LightKind {
    Directional,
    Point,
    Spot,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct SpotLight {
    pub inner_cone_angle: f32,
    pub outer_cone_angle: f32,
}

/// Aggregate counters for CLI reporting and cook diagnostics.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ImportStats {
    pub node_count: u32,
    pub mesh_count: u32,
    pub primitive_count: u32,
    pub material_count: u32,
    pub texture_count: u32,
    pub skin_count: u32,
    pub animation_count: u32,
    pub camera_count: u32,
    pub light_count: u32,
    pub source_vertex_count: u64,
    pub source_index_count: u64,
    pub source_triangle_count: u64,
    pub optimized_vertex_count: u64,
    pub optimized_index_count: u64,
    pub optimized_triangle_count: u64,
    pub lod_triangle_count: u64,
    pub texture_bytes: u64,
}

impl ImportedScene {
    pub(crate) fn new(source: ImportedSource) -> Self {
        Self {
            format: SCENE_FORMAT.to_owned(),
            version: SCENE_VERSION,
            source,
            nodes: Vec::new(),
            meshes: Vec::new(),
            materials: Vec::new(),
            textures: Vec::new(),
            skins: Vec::new(),
            animations: Vec::new(),
            cameras: Vec::new(),
            lights: Vec::new(),
            stats: ImportStats::default(),
        }
    }
}

fn is_false(value: &bool) -> bool {
    !*value
}
