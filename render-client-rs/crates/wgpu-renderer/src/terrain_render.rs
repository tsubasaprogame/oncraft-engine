//! GPU terrain path: CPU terrain meshes uploaded as chunk-local meters.
//!
//! This is the first terrain slice. It consumes [`oncraft_client_core::terrain`]
//! chunks and draws them with one directional light, an ambient term and four
//! splat base colours. An optional [`TerrainTextures`] material adds four
//! tiling albedo layers sampled through one `texture_2d_array`; without it the
//! original colour-only path is used unchanged. There are no normal maps,
//! CSM/IBL/SSAO sampling and no vegetation/water yet; those are later slices.
//!
//! ## Camera-relative meters
//!
//! Terrain core works in metres and returns world-space positions (`f32`).
//! At a 16 km world edge a world-space `f32` already has ~2 mm resolution and
//! can visibly jitter. Vertices are therefore stored **chunk-local** and each
//! chunk draw carries a camera-relative translation computed in `f64`:
//!
//! ```text
//! local_f32      = (vertex_world_f32 as f64 - chunk_origin_f64) as f32
//! translation    = (chunk_origin_f64 - camera_origin_f64) as f32
//! render_position = local_f32 + translation
//! ```
//!
//! The subtraction happens before any `f32` rounding, so a vertex 100 m from
//! the camera keeps centimetre precision even when the absolute world position
//! is 16 km. Mesh buffers depend only on `(chunk, lod)`, not on the camera, so
//! moving the camera updates one small instance translation per draw instead
//! of rebuilding every terrain mesh.
//!
//! [`TerrainFrame::view_proj`] must be the camera-relative view-projection
//! (the view matrix has its eye at the origin), not the space-scene matrix.
//! [`TerrainFrame::camera_origin`] is used for the per-draw translation and for
//! the shader's height hint.
//!
//! This slice does **not** migrate the live space scene from `MAP_TO_WORLD`
//! arbitrary units to metres. That is a separate step described in
//! `docs/WORLD-UNITS.md`: the space snapshot needs an additive `renderOrigin`
//! and a fixed `spaceUnit` metres-per-unit factor before terrain and space can
//! share one camera-relative frame.
//!
//! ## LOD and cache
//!
//! For every frame terrain chunks are culled against an optional
//! [`TerrainFrustum`], assigned a LOD through [`Terrain::select_lod`] with the
//! renderer's per-chunk hysteresis state, sorted nearest-first and truncated to
//! [`TerrainFrame::max_chunks`]. That is the visibility budget; there is no GPU
//! culling yet.
//!
//! GPU meshes are cached by [`TerrainCacheKey`] = `(chunk_x, chunk_z, lod)`.
//! A cached mesh is reused while the selected LOD is unchanged; a LOD change
//! produces a new key and therefore a rebuild. Camera movement does not
//! invalidate the cache: the per-draw translation is refreshed every frame.
//! The cache is an LRU bounded by [`DEFAULT_TERRAIN_CACHE_MESHES`]. Entries
//! used by the current frame are never evicted; if a single frame exceeds the
//! budget the cache is allowed to grow for that frame and is trimmed on the
//! next prepare. The cache assumes one stable [`Terrain`]; changing the
//! heightmap requires [`crate::WgpuRenderer::clear_terrain_cache`].
//!
//! ## Lighting
//!
//! [`TerrainFrame::light`] is the same [`DirectionalLight`] type used by the PBR
//! frame. There is no second global light source: a scene with PBR and terrain
//! should pass the same light to both frames. The defaults match
//! [`DirectionalLight::default`], so a caller that does not care sees the same
//! sun in both passes.

use std::collections::BTreeMap;
use std::fmt;

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3};
use oncraft_client_core::{
    ChunkBounds, LodCamera, SplatWeights, Terrain, TerrainChunk, TerrainError, TerrainMesh,
};

use crate::pbr::DirectionalLight;
use crate::renderer::DEPTH_FORMAT;
use crate::terrain_texture::{TerrainTextures, TERRAIN_TEXTURE_LAYERS};

/// Bytes per packed terrain vertex. The struct is 16-byte aligned so one
/// vertex spans exactly three `vec4` rows.
pub const TERRAIN_VERTEX_BYTES: usize = 48;

/// Bytes per per-draw terrain instance (one translation vector).
pub const TERRAIN_INSTANCE_BYTES: usize = 16;

/// Default number of terrain chunk draws per frame.
pub const DEFAULT_MAX_TERRAIN_CHUNKS: usize = 128;

/// Default number of GPU meshes kept in the terrain cache.
pub const DEFAULT_TERRAIN_CACHE_MESHES: usize = 256;

/// One packed terrain vertex. Positions are chunk-local metres; the per-draw
/// instance translation maps them into camera-relative space.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct TerrainVertex {
    /// Chunk-local position in metres.
    pub position: [f32; 3],
    /// Unit surface normal in world space.
    pub normal: [f32; 3],
    /// Chunk-local UV in `0..1` (scaled in the shader by the material).
    pub uv: [f32; 2],
    /// Splat weights: sand, grass, rock, snow. Sums to one.
    pub splat: [f32; 4],
}

/// Per-draw translation from chunk-local metres to camera-relative metres.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, Default, PartialEq, Pod, Zeroable)]
pub struct TerrainInstance {
    /// `xyz` = chunk origin minus camera origin in metres, `w` unused.
    pub translation: [f32; 4],
}

const TERRAIN_VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 4] = [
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
        format: wgpu::VertexFormat::Float32x4,
        offset: 32,
        shader_location: 3,
    },
];

const TERRAIN_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 1] = [wgpu::VertexAttribute {
    format: wgpu::VertexFormat::Float32x4,
    offset: 0,
    shader_location: 4,
}];

fn terrain_vertex_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: TERRAIN_VERTEX_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Vertex,
        attributes: &TERRAIN_VERTEX_ATTRIBUTES,
    }
}

fn terrain_instance_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: TERRAIN_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &TERRAIN_INSTANCE_ATTRIBUTES,
    }
}

/// Linear base colours for the four terrain splat layers.
///
/// The values are linear RGBA on the CPU; the shader writes linear radiance and
/// the target performs the final sRGB encode. No texture loading exists yet.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct TerrainMaterial {
    /// Linear RGB sand colour.
    pub sand: [f32; 3],
    /// Linear RGB grass colour.
    pub grass: [f32; 3],
    /// Linear RGB rock colour.
    pub rock: [f32; 3],
    /// Linear RGB snow colour.
    pub snow: [f32; 3],
    /// Perceptual roughness in `0.04..=1`; used for the subtle specular lobe.
    pub roughness: f32,
    /// Multiplier applied to the shared directional light's ambient colour.
    pub ambient: f32,
    /// UV multiplier for the tiling splat albedo layers. The shader scales the
    /// interpolated chunk UV by this value before sampling the texture array.
    pub uv_scale: f32,
}

impl TerrainMaterial {
    /// Build a material from four linear colours with the default roughness,
    /// ambient multiplier and UV scale.
    pub fn new(sand: [f32; 3], grass: [f32; 3], rock: [f32; 3], snow: [f32; 3]) -> Self {
        Self {
            sand,
            grass,
            rock,
            snow,
            ..Self::default()
        }
    }
}

impl Default for TerrainMaterial {
    fn default() -> Self {
        Self {
            sand: [0.76, 0.68, 0.46],
            grass: [0.20, 0.34, 0.13],
            rock: [0.34, 0.33, 0.31],
            snow: [0.90, 0.93, 0.97],
            roughness: 0.85,
            ambient: 1.0,
            uv_scale: 16.0,
        }
    }
}

fn finite_color(color: [f32; 3], fallback: [f32; 3]) -> [f32; 4] {
    let channel = |value: f32, fallback: f32| {
        if value.is_finite() {
            value.max(0.0)
        } else {
            fallback
        }
    };
    [
        channel(color[0], fallback[0]),
        channel(color[1], fallback[1]),
        channel(color[2], fallback[2]),
        1.0,
    ]
}

/// GPU frame uniform. Every member is a `vec4` so the Rust and WGSL layouts
/// stay 16-byte aligned.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct TerrainFrameUniform {
    /// Camera-relative view-projection.
    pub view_proj: [[f32; 4]; 4],
    /// Camera world origin, `w` unused. Used only for height tinting.
    pub camera_origin: [f32; 4],
    /// Unit direction toward the light, `w` unused.
    pub light_direction: [f32; 4],
    /// Linear RGB light colour premultiplied by intensity, `w` unused.
    pub light_color: [f32; 4],
    /// Linear RGB ambient irradiance, `w` unused.
    pub ambient: [f32; 4],
    pub sand: [f32; 4],
    pub grass: [f32; 4],
    pub rock: [f32; 4],
    pub snow: [f32; 4],
    /// `x` roughness, `y` UV scale, `z` height scale in metres, `w` texture
    /// flag: `0` colour-only, `1` sample the splat texture array.
    pub params: [f32; 4],
}

impl TerrainFrameUniform {
    fn new(frame: &TerrainFrame<'_>) -> Self {
        let direction = frame.light.unit_direction();
        let intensity = if frame.light.intensity.is_finite() {
            frame.light.intensity.max(0.0)
        } else {
            0.0
        };
        let light_color = finite_color(frame.light.color, [1.0, 1.0, 1.0]);
        let ambient = finite_color(frame.light.ambient, [0.0, 0.0, 0.0]);
        let ambient_scale = if frame.material.ambient.is_finite() {
            frame.material.ambient.max(0.0)
        } else {
            0.0
        };
        let roughness = if frame.material.roughness.is_finite() {
            frame.material.roughness.clamp(0.04, 1.0)
        } else {
            TerrainMaterial::default().roughness
        };
        let uv_scale = if frame.material.uv_scale.is_finite() && frame.material.uv_scale > 0.0 {
            frame.material.uv_scale
        } else {
            TerrainMaterial::default().uv_scale
        };
        let height_scale = frame.terrain.config().height_scale;
        let height_scale = if height_scale.is_finite() && height_scale > 0.0 {
            height_scale
        } else {
            1.0
        };
        Self {
            view_proj: frame.view_proj.to_cols_array_2d(),
            camera_origin: [
                frame.camera_origin[0] as f32,
                frame.camera_origin[1] as f32,
                frame.camera_origin[2] as f32,
                0.0,
            ],
            light_direction: [direction.x, direction.y, direction.z, 0.0],
            light_color: [
                light_color[0] * intensity,
                light_color[1] * intensity,
                light_color[2] * intensity,
                0.0,
            ],
            ambient: [
                ambient[0] * ambient_scale,
                ambient[1] * ambient_scale,
                ambient[2] * ambient_scale,
                0.0,
            ],
            sand: finite_color(frame.material.sand, TerrainMaterial::default().sand),
            grass: finite_color(frame.material.grass, TerrainMaterial::default().grass),
            rock: finite_color(frame.material.rock, TerrainMaterial::default().rock),
            snow: finite_color(frame.material.snow, TerrainMaterial::default().snow),
            params: [
                roughness,
                uv_scale,
                height_scale,
                if frame.textures.is_some() { 1.0 } else { 0.0 },
            ],
        }
    }
}

impl Default for TerrainFrameUniform {
    fn default() -> Self {
        let material = TerrainMaterial::default();
        let light = DirectionalLight::default();
        let direction = light.unit_direction();
        let intensity = light.intensity.max(0.0);
        Self {
            view_proj: Mat4::IDENTITY.to_cols_array_2d(),
            camera_origin: [0.0; 4],
            light_direction: [direction.x, direction.y, direction.z, 0.0],
            light_color: [
                light.color[0] * intensity,
                light.color[1] * intensity,
                light.color[2] * intensity,
                0.0,
            ],
            ambient: [light.ambient[0], light.ambient[1], light.ambient[2], 0.0],
            sand: finite_color(material.sand, material.sand),
            grass: finite_color(material.grass, material.grass),
            rock: finite_color(material.rock, material.rock),
            snow: finite_color(material.snow, material.snow),
            params: [
                material.roughness,
                material.uv_scale,
                oncraft_client_core::DEFAULT_HEIGHT_SCALE_METERS,
                0.0,
            ],
        }
    }
}

/// Validation error for a terrain frame.
#[derive(Clone, Debug, PartialEq)]
pub enum TerrainFrameError {
    /// Camera origin contains `NaN`, infinity or a value outside the f32 range.
    NonFiniteCameraOrigin([f64; 3]),
    /// The camera-relative view-projection has a non-finite element.
    NonFiniteViewProjection,
    /// The LOD camera position is not finite.
    NonFiniteLodCamera,
    /// `max_lod` exceeds the terrain config's maximum LOD.
    MaxLodOutOfRange { requested: u32, max: u32 },
}

impl fmt::Display for TerrainFrameError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::NonFiniteCameraOrigin(origin) => {
                write!(f, "terrain camera origin is not finite: {origin:?}")
            }
            Self::NonFiniteViewProjection => {
                write!(f, "terrain view-projection contains a non-finite element")
            }
            Self::NonFiniteLodCamera => write!(f, "terrain LOD camera position is not finite"),
            Self::MaxLodOutOfRange { requested, max } => {
                write!(f, "terrain max_lod {requested} is outside 0..={max}")
            }
        }
    }
}

impl std::error::Error for TerrainFrameError {}

/// Error from preparing or drawing a terrain frame.
#[derive(Clone, Debug, PartialEq)]
pub enum TerrainRenderError {
    /// The frame itself is invalid.
    Frame(TerrainFrameError),
    /// Terrain core rejected one chunk mesh.
    Mesh {
        chunk_x: u32,
        chunk_z: u32,
        lod: u32,
        source: TerrainError,
    },
}

impl fmt::Display for TerrainRenderError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Frame(error) => error.fmt(f),
            Self::Mesh {
                chunk_x,
                chunk_z,
                lod,
                source,
            } => write!(
                f,
                "terrain chunk ({chunk_x}, {chunk_z}) LOD {lod} mesh failed: {source}"
            ),
        }
    }
}

impl std::error::Error for TerrainRenderError {}

impl From<TerrainFrameError> for TerrainRenderError {
    fn from(error: TerrainFrameError) -> Self {
        Self::Frame(error)
    }
}

/// Camera-relative view frustum built from six clip-space planes.
///
/// The planes use wgpu's `0..1` depth convention: clip `z >= 0` is the near
/// plane and `z <= w` is the far plane. Chunk AABBs are tested after the same
/// [`camera_relative_position`] subtraction as the vertices, so a large
/// `camera_origin` does not cost precision in the culling test.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct TerrainFrustum {
    planes: [[f32; 4]; 6],
}

impl TerrainFrustum {
    /// Extract the six planes from a camera-relative view-projection.
    ///
    /// Degenerate planes (zero normal) are ignored by [`Self::contains_aabb`],
    /// so an identity or partially broken matrix culls nothing instead of
    /// rejecting the whole world.
    pub fn from_view_proj(view_proj: Mat4) -> Self {
        let columns = view_proj.to_cols_array_2d();
        let row = |index: usize| {
            [
                columns[0][index],
                columns[1][index],
                columns[2][index],
                columns[3][index],
            ]
        };
        let r0 = row(0);
        let r1 = row(1);
        let r2 = row(2);
        let r3 = row(3);
        let add = |left: [f32; 4], right: [f32; 4]| {
            [
                left[0] + right[0],
                left[1] + right[1],
                left[2] + right[2],
                left[3] + right[3],
            ]
        };
        let sub = |left: [f32; 4], right: [f32; 4]| {
            [
                left[0] - right[0],
                left[1] - right[1],
                left[2] - right[2],
                left[3] - right[3],
            ]
        };
        Self {
            planes: [
                add(r3, r0),
                sub(r3, r0),
                add(r3, r1),
                sub(r3, r1),
                r2,
                sub(r3, r2),
            ],
        }
    }

    /// Does the camera-relative AABB intersect all six half-spaces?
    pub fn contains_aabb(&self, min: [f32; 3], max: [f32; 3]) -> bool {
        for plane in self.planes {
            let normal_squared = plane[0] * plane[0] + plane[1] * plane[1] + plane[2] * plane[2];
            if !normal_squared.is_finite() || normal_squared < 1e-12 {
                continue;
            }
            let point = [
                if plane[0] >= 0.0 { max[0] } else { min[0] },
                if plane[1] >= 0.0 { max[1] } else { min[1] },
                if plane[2] >= 0.0 { max[2] } else { min[2] },
            ];
            let distance =
                plane[0] * point[0] + plane[1] * point[1] + plane[2] * point[2] + plane[3];
            if distance < 0.0 {
                return false;
            }
        }
        true
    }
}

/// One terrain frame. Construct with [`Self::new`], then optionally adjust the
/// material, light, budgets or frustum with the builder methods.
///
/// `view_proj` is camera-relative; `camera_origin` is the corresponding world
/// position in metres. See the module docs for the exact convention.
#[derive(Clone, Debug, PartialEq)]
pub struct TerrainFrame<'a> {
    pub terrain: &'a Terrain,
    pub camera_origin: [f64; 3],
    pub view_proj: Mat4,
    pub lod_camera: LodCamera,
    /// Shared directional light. Use the same light as the PBR frame in a
    /// mixed scene; this is not a second global light.
    pub light: DirectionalLight,
    pub material: TerrainMaterial,
    /// Optional tiling albedo layers. `None` keeps the colour-only path and
    /// samples the built-in white fallback array with the texture flag off.
    pub textures: Option<&'a TerrainTextures>,
    /// Highest LOD index this frame may use, clamped by the terrain config.
    pub max_lod: u32,
    /// Maximum number of chunk meshes drawn this frame. `0` is a safe empty
    /// frame and opens no render pass.
    pub max_chunks: usize,
    /// Optional visibility test. [`Self::new`] derives it from `view_proj`;
    /// use [`Self::without_frustum`] to disable culling.
    pub frustum: Option<TerrainFrustum>,
}

impl<'a> TerrainFrame<'a> {
    /// Build a frame with safe defaults: config `max_lod`, 128 chunks, the
    /// default material/light and a frustum derived from `view_proj`.
    pub fn new(
        terrain: &'a Terrain,
        camera_origin: [f64; 3],
        view_proj: Mat4,
        lod_camera: LodCamera,
    ) -> Self {
        Self {
            terrain,
            camera_origin,
            view_proj,
            lod_camera,
            light: DirectionalLight::default(),
            material: TerrainMaterial::default(),
            textures: None,
            max_lod: terrain.config().max_lod(),
            max_chunks: DEFAULT_MAX_TERRAIN_CHUNKS,
            frustum: Some(TerrainFrustum::from_view_proj(view_proj)),
        }
    }

    /// A frame that validates but draws no terrain. The graph still selects the
    /// terrain variant; the dispatch adds no pass and pixels stay identical.
    pub fn empty(mut self) -> Self {
        self.max_chunks = 0;
        self
    }

    pub fn with_material(mut self, material: TerrainMaterial) -> Self {
        self.material = material;
        self
    }

    /// Use four tiling albedo layers instead of colour-only splat shading.
    ///
    /// The material's four tint colours still apply: each sampled layer is
    /// multiplied by its matching tint before the weights are blended.
    pub fn with_textures(mut self, textures: &'a TerrainTextures) -> Self {
        self.textures = Some(textures);
        self
    }

    /// Explicitly use the colour-only path with the white fallback array.
    pub fn without_textures(mut self) -> Self {
        self.textures = None;
        self
    }

    /// Use the same light as the PBR frame in a mixed scene.
    pub fn with_light(mut self, light: DirectionalLight) -> Self {
        self.light = light;
        self
    }

    pub fn with_max_lod(mut self, max_lod: u32) -> Self {
        self.max_lod = max_lod;
        self
    }

    pub fn with_max_chunks(mut self, max_chunks: usize) -> Self {
        self.max_chunks = max_chunks;
        self
    }

    pub fn with_frustum(mut self, frustum: TerrainFrustum) -> Self {
        self.frustum = Some(frustum);
        self
    }

    /// Disable CPU frustum culling. The chunk budget still applies.
    pub fn without_frustum(mut self) -> Self {
        self.frustum = None;
        self
    }

    /// `true` when this frame must not open a terrain pass.
    pub fn is_empty(&self) -> bool {
        self.max_chunks == 0
    }

    /// Validate all inputs before any GPU resource is touched.
    pub fn validate(&self) -> Result<(), TerrainFrameError> {
        if self
            .camera_origin
            .iter()
            .any(|value| !value.is_finite() || value.abs() > f64::from(f32::MAX))
        {
            return Err(TerrainFrameError::NonFiniteCameraOrigin(self.camera_origin));
        }
        if self
            .view_proj
            .to_cols_array()
            .iter()
            .any(|value| !value.is_finite())
        {
            return Err(TerrainFrameError::NonFiniteViewProjection);
        }
        let position = self.lod_camera.position;
        if !position.x.is_finite() || !position.y.is_finite() || !position.z.is_finite() {
            return Err(TerrainFrameError::NonFiniteLodCamera);
        }
        let max = self.terrain.config().max_lod();
        if self.max_lod > max {
            return Err(TerrainFrameError::MaxLodOutOfRange {
                requested: self.max_lod,
                max,
            });
        }
        Ok(())
    }
}

/// Cache key for one GPU terrain mesh.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct TerrainCacheKey {
    pub chunk_x: u32,
    pub chunk_z: u32,
    pub lod: u32,
}

impl TerrainCacheKey {
    pub const fn new(chunk: TerrainChunk, lod: u32) -> Self {
        Self {
            chunk_x: chunk.x,
            chunk_z: chunk.z,
            lod,
        }
    }
}

/// One chunk draw selected for this frame.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct TerrainDrawPlan {
    pub chunk: TerrainChunk,
    pub lod: u32,
    /// World-space chunk bounds. The renderer subtracts the chunk origin for
    /// vertex packing and computes the per-draw camera-relative translation
    /// from the same origin.
    pub bounds: ChunkBounds,
}

impl TerrainDrawPlan {
    pub const fn cache_key(self) -> TerrainCacheKey {
        TerrainCacheKey::new(self.chunk, self.lod)
    }
}

/// Deterministic per-chunk LOD hysteresis state and frame planner.
///
/// Kept separate from the GPU cache so budget, frustum and LOD behaviour can
/// be tested without a device.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct TerrainLodState {
    previous: BTreeMap<(u32, u32), u32>,
}

impl TerrainLodState {
    pub fn new() -> Self {
        Self::default()
    }

    /// Drop all remembered LODs. The next frame selects fresh LODs.
    pub fn clear(&mut self) {
        self.previous.clear();
    }

    /// Previous LOD for one chunk, if it was drawn before.
    pub fn previous_lod(&self, chunk: TerrainChunk) -> Option<u32> {
        self.previous.get(&(chunk.x, chunk.z)).copied()
    }

    /// Number of chunks with remembered LOD state.
    pub fn len(&self) -> usize {
        self.previous.len()
    }

    pub fn is_empty(&self) -> bool {
        self.previous.is_empty()
    }

    /// Select visible chunks, apply hysteresis and enforce `max_chunks`.
    ///
    /// Candidates are sorted by AABB distance (nearest first), then by chunk
    /// `z`/`x`. The sort is stable and independent of map iteration, so the
    /// same inputs always produce the same draw list. Only selected chunks
    /// update the hysteresis map.
    pub fn plan(&mut self, frame: &TerrainFrame<'_>) -> Vec<TerrainDrawPlan> {
        if frame.max_chunks == 0 {
            return Vec::new();
        }
        let config = frame.terrain.config();
        let max_lod = frame.max_lod.min(config.max_lod());
        let mut candidates: Vec<(f32, TerrainChunk, u32, ChunkBounds)> = Vec::new();

        for chunk in frame.terrain.chunks() {
            let Some(bounds) = chunk.bounds(config) else {
                continue;
            };
            if let Some(frustum) = frame.frustum {
                let (min, max) = relative_chunk_bounds(bounds, frame.camera_origin);
                if !frustum.contains_aabb(min, max) {
                    continue;
                }
            }
            let previous = self.previous.get(&(chunk.x, chunk.z)).copied();
            let Some(lod) = frame.terrain.select_lod(chunk, &frame.lod_camera, previous) else {
                continue;
            };
            let lod = lod.min(max_lod);
            let distance = chunk
                .distance_to(config, frame.lod_camera.position)
                .unwrap_or(f32::INFINITY);
            candidates.push((distance, chunk, lod, bounds));
        }

        candidates.sort_by(|left, right| {
            left.0
                .total_cmp(&right.0)
                .then(left.1.z.cmp(&right.1.z))
                .then(left.1.x.cmp(&right.1.x))
        });
        candidates.truncate(frame.max_chunks);

        let mut plans = Vec::with_capacity(candidates.len());
        for (_, chunk, lod, bounds) in candidates {
            self.previous.insert((chunk.x, chunk.z), lod);
            plans.push(TerrainDrawPlan { chunk, lod, bounds });
        }
        plans
    }
}

fn relative_chunk_bounds(bounds: ChunkBounds, origin: [f64; 3]) -> ([f32; 3], [f32; 3]) {
    (
        [
            (f64::from(bounds.min_x) - origin[0]) as f32,
            (f64::from(bounds.min_y) - origin[1]) as f32,
            (f64::from(bounds.min_z) - origin[2]) as f32,
        ],
        [
            (f64::from(bounds.max_x) - origin[0]) as f32,
            (f64::from(bounds.max_y) - origin[1]) as f32,
            (f64::from(bounds.max_z) - origin[2]) as f32,
        ],
    )
}

/// Convert one terrain world position to camera-relative `f32` metres.
///
/// The subtraction is done in `f64`; only the small relative result is rounded
/// to `f32`. At a 15.9 km camera and a 16 km vertex the difference is exactly
/// 100 m within f32 resolution.
pub fn camera_relative_position(world: Vec3, camera_origin: [f64; 3]) -> [f32; 3] {
    [
        (f64::from(world.x) - camera_origin[0]) as f32,
        (f64::from(world.y) - camera_origin[1]) as f32,
        (f64::from(world.z) - camera_origin[2]) as f32,
    ]
}

/// Convert one terrain world position to chunk-local `f32` metres.
///
/// The subtraction is done in `f64`; the result stays small (one chunk) and is
/// independent of the camera, so the GPU mesh can be cached across camera
/// movement.
pub fn chunk_local_position(world: Vec3, chunk_origin: [f64; 3]) -> [f32; 3] {
    [
        (f64::from(world.x) - chunk_origin[0]) as f32,
        (f64::from(world.y) - chunk_origin[1]) as f32,
        (f64::from(world.z) - chunk_origin[2]) as f32,
    ]
}

/// Per-draw translation from chunk-local metres to camera-relative metres.
///
/// Both origins are world-space metres; the subtraction is `f64` and only the
/// small camera-relative result is rounded to `f32`.
pub fn chunk_instance_translation(chunk_origin: [f64; 3], camera_origin: [f64; 3]) -> [f32; 4] {
    [
        (chunk_origin[0] - camera_origin[0]) as f32,
        (chunk_origin[1] - camera_origin[1]) as f32,
        (chunk_origin[2] - camera_origin[2]) as f32,
        0.0,
    ]
}

/// Pack a CPU terrain mesh into chunk-local GPU vertices.
///
/// Splat weights are derived from the same height/slope rule as
/// [`Terrain::splat_at`], using the already-generated sample and normal so the
/// packing does not sample the heightmap a second time. Positions are
/// converted with [`chunk_local_position`]; the per-draw translation is added
/// in the vertex shader each frame.
pub fn pack_terrain_vertices(
    mesh: &TerrainMesh,
    terrain: &Terrain,
    chunk_origin: [f64; 3],
) -> Vec<TerrainVertex> {
    let height_scale = terrain.config().height_scale.max(f32::MIN_POSITIVE);
    mesh.positions
        .iter()
        .enumerate()
        .map(|(index, position)| {
            let normal = mesh.normals.get(index).copied().unwrap_or(Vec3::Y);
            let uv = mesh.uvs.get(index).copied().unwrap_or_default();
            let height01 = (position.y / height_scale).clamp(0.0, 1.0);
            let slope01 = (1.0 - normal.y.clamp(-1.0, 1.0)).clamp(0.0, 1.0);
            let splat = SplatWeights::from_height_slope(height01, slope01).weights();
            TerrainVertex {
                position: chunk_local_position(*position, chunk_origin),
                normal: normal.to_array(),
                uv: uv.to_array(),
                splat,
            }
        })
        .collect()
}

fn create_instance_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    let size = (capacity.max(1) * TERRAIN_INSTANCE_BYTES) as u64;
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-terrain-instances"),
        size,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn ensure_instance_capacity(
    device: &wgpu::Device,
    buffer: &mut wgpu::Buffer,
    capacity: &mut usize,
    needed: usize,
) {
    if needed <= *capacity {
        return;
    }
    let new_capacity = needed.next_power_of_two().max(DEFAULT_MAX_TERRAIN_CHUNKS);
    *buffer = create_instance_buffer(device, new_capacity);
    *capacity = new_capacity;
}

fn create_terrain_pipeline(
    device: &wgpu::Device,
    shader: &wgpu::ShaderModule,
    layout: &wgpu::PipelineLayout,
    color_format: wgpu::TextureFormat,
    label: &str,
) -> wgpu::RenderPipeline {
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some(label),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[
                Some(terrain_vertex_layout()),
                Some(terrain_instance_layout()),
            ],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            strip_index_format: None,
            front_face: wgpu::FrontFace::Ccw,
            cull_mode: Some(wgpu::Face::Back),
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
            entry_point: Some("fs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            targets: &[Some(wgpu::ColorTargetState {
                format: color_format,
                blend: None,
                write_mask: wgpu::ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    })
}

fn create_terrain_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    uniform: &wgpu::Buffer,
    texture_view: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-terrain-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: uniform.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(texture_view),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::Sampler(sampler),
            },
        ],
    })
}

/// White `1x1x4` array used whenever a frame has no [`TerrainTextures`].
///
/// Sampling it and multiplying by the material tints reproduces the tinted
/// albedo exactly, so group 0 is always complete and the untextured shader
/// branch keeps its old arithmetic.
fn create_white_terrain_texture(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
) -> (wgpu::Texture, wgpu::TextureView) {
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-terrain-white"),
        size: wgpu::Extent3d {
            width: 1,
            height: 1,
            depth_or_array_layers: TERRAIN_TEXTURE_LAYERS as u32,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8UnormSrgb,
        usage: wgpu::TextureUsages::TEXTURE_BINDING
            | wgpu::TextureUsages::COPY_DST
            | wgpu::TextureUsages::RENDER_ATTACHMENT,
        view_formats: &[],
    });
    let white = [255u8; TERRAIN_TEXTURE_LAYERS * 4];
    queue.write_texture(
        wgpu::TexelCopyTextureInfo {
            texture: &texture,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        &white,
        wgpu::TexelCopyBufferLayout {
            offset: 0,
            bytes_per_row: Some(4),
            rows_per_image: Some(1),
        },
        wgpu::Extent3d {
            width: 1,
            height: 1,
            depth_or_array_layers: TERRAIN_TEXTURE_LAYERS as u32,
        },
    );
    let view = texture.create_view(&wgpu::TextureViewDescriptor {
        label: Some("oncraft-terrain-white-view"),
        dimension: Some(wgpu::TextureViewDimension::D2Array),
        ..Default::default()
    });
    (texture, view)
}

struct GpuTerrainTextures {
    id: u64,
    _texture: wgpu::Texture,
    _view: wgpu::TextureView,
    bind_group: wgpu::BindGroup,
}

fn upload_terrain_textures(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    layout: &wgpu::BindGroupLayout,
    uniform: &wgpu::Buffer,
    sampler: &wgpu::Sampler,
    textures: &TerrainTextures,
) -> GpuTerrainTextures {
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-terrain-albedo"),
        size: wgpu::Extent3d {
            width: textures.width(),
            height: textures.height(),
            depth_or_array_layers: TERRAIN_TEXTURE_LAYERS as u32,
        },
        mip_level_count: textures.mip_level_count().max(1),
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8UnormSrgb,
        usage: wgpu::TextureUsages::TEXTURE_BINDING
            | wgpu::TextureUsages::COPY_DST
            | wgpu::TextureUsages::RENDER_ATTACHMENT,
        view_formats: &[],
    });
    for (level, mip) in textures.mips().iter().enumerate() {
        for (layer, bytes) in mip.layers().iter().enumerate() {
            queue.write_texture(
                wgpu::TexelCopyTextureInfo {
                    texture: &texture,
                    mip_level: level as u32,
                    origin: wgpu::Origin3d {
                        x: 0,
                        y: 0,
                        z: layer as u32,
                    },
                    aspect: wgpu::TextureAspect::All,
                },
                bytes,
                wgpu::TexelCopyBufferLayout {
                    offset: 0,
                    bytes_per_row: Some(mip.width() * 4),
                    rows_per_image: Some(mip.height()),
                },
                wgpu::Extent3d {
                    width: mip.width(),
                    height: mip.height(),
                    depth_or_array_layers: 1,
                },
            );
        }
    }
    let view = texture.create_view(&wgpu::TextureViewDescriptor {
        label: Some("oncraft-terrain-albedo-view"),
        dimension: Some(wgpu::TextureViewDimension::D2Array),
        ..Default::default()
    });
    let bind_group = create_terrain_bind_group(device, layout, uniform, &view, sampler);
    GpuTerrainTextures {
        id: textures.id(),
        _texture: texture,
        _view: view,
        bind_group,
    }
}

struct GpuTerrainMesh {
    vertices: wgpu::Buffer,
    indices: wgpu::Buffer,
    index_count: u32,
    last_used: u64,
}

struct TerrainDraw {
    key: TerrainCacheKey,
    index_count: u32,
    /// Chunk origin minus camera origin, refreshed every frame.
    translation: [f32; 4],
}

/// GPU part of terrain: pipelines, frame uniform, bounded mesh cache and the
/// selected draw list. The renderer only calls [`Self::prepare`] and
/// [`Self::encode`].
pub(crate) struct TerrainRenderer {
    frame_uniform: wgpu::Buffer,
    texture_bind_group_layout: wgpu::BindGroupLayout,
    texture_sampler: wgpu::Sampler,
    fallback_bind_group: wgpu::BindGroup,
    _fallback_texture: wgpu::Texture,
    _fallback_view: wgpu::TextureView,
    /// One cached textured material set. Rebuilt only when the id changes.
    active_textures: Option<GpuTerrainTextures>,
    /// `true` when the last prepared frame selects the textured shader branch.
    textures_bound: bool,
    texture_uploads: u64,
    pipeline: wgpu::RenderPipeline,
    hdr_pipeline: wgpu::RenderPipeline,
    cache: BTreeMap<TerrainCacheKey, GpuTerrainMesh>,
    cache_limit: usize,
    lod_state: TerrainLodState,
    draws: Vec<TerrainDraw>,
    /// Per-draw translations, one `vec4` per selected chunk.
    instance_buffer: wgpu::Buffer,
    instance_capacity: usize,
    generation: u64,
    build_count: u64,
}

impl TerrainRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
    ) -> Self {
        let frame_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-terrain-frame-uniform"),
            size: std::mem::size_of::<TerrainFrameUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let texture_bind_group_layout =
            device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: Some("oncraft-terrain-frame-bgl"),
                entries: &[
                    // Binding 0 stays the frame uniform: the old layout is a
                    // prefix of the textured layout.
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
                        visibility: wgpu::ShaderStages::FRAGMENT,
                        ty: wgpu::BindingType::Texture {
                            sample_type: wgpu::TextureSampleType::Float { filterable: true },
                            view_dimension: wgpu::TextureViewDimension::D2Array,
                            multisampled: false,
                        },
                        count: None,
                    },
                    wgpu::BindGroupLayoutEntry {
                        binding: 2,
                        visibility: wgpu::ShaderStages::FRAGMENT,
                        ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                        count: None,
                    },
                ],
            });
        let texture_sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-terrain-sampler"),
            address_mode_u: wgpu::AddressMode::Repeat,
            address_mode_v: wgpu::AddressMode::Repeat,
            address_mode_w: wgpu::AddressMode::Repeat,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Linear,
            ..Default::default()
        });
        let (fallback_texture, fallback_view) = create_white_terrain_texture(device, queue);
        let fallback_bind_group = create_terrain_bind_group(
            device,
            &texture_bind_group_layout,
            &frame_uniform,
            &fallback_view,
            &texture_sampler,
        );
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-terrain-layout"),
            bind_group_layouts: &[Some(&texture_bind_group_layout)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-terrain-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/terrain.wgsl").into()),
        });
        let pipeline = create_terrain_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-terrain-pipeline",
        );
        let hdr_pipeline = create_terrain_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-terrain-hdr-pipeline",
        );

        // The uniform is written before the first draw; initialize it so a
        // validator that inspects the bind at creation sees defined bytes.
        queue.write_buffer(
            &frame_uniform,
            0,
            bytemuck::bytes_of(&TerrainFrameUniform::default()),
        );
        let instance_capacity = DEFAULT_MAX_TERRAIN_CHUNKS;
        let instance_buffer = create_instance_buffer(device, instance_capacity);

        Self {
            frame_uniform,
            texture_bind_group_layout,
            texture_sampler,
            fallback_bind_group,
            _fallback_texture: fallback_texture,
            _fallback_view: fallback_view,
            active_textures: None,
            textures_bound: false,
            texture_uploads: 0,
            pipeline,
            hdr_pipeline,
            cache: BTreeMap::new(),
            cache_limit: DEFAULT_TERRAIN_CACHE_MESHES,
            lod_state: TerrainLodState::new(),
            draws: Vec::new(),
            instance_buffer,
            instance_capacity,
            generation: 0,
            build_count: 0,
        }
    }

    /// Forget selected draws but keep the GPU mesh cache and LOD history for
    /// reuse next frame.
    pub(crate) fn clear(&mut self) {
        self.draws.clear();
    }

    /// Forget selected draws, cached meshes and remembered LODs.
    pub(crate) fn clear_cache(&mut self) {
        self.draws.clear();
        self.cache.clear();
        self.lod_state.clear();
    }

    pub(crate) fn cache_len(&self) -> usize {
        self.cache.len()
    }

    pub(crate) fn build_count(&self) -> u64 {
        self.build_count
    }

    pub(crate) fn draw_count(&self) -> usize {
        self.draws.len()
    }

    /// Number of GPU terrain texture arrays uploaded since renderer creation.
    pub(crate) fn texture_uploads(&self) -> u64 {
        self.texture_uploads
    }

    /// Cached texture id, even while the current frame is untextured.
    pub(crate) fn active_texture_id(&self) -> Option<u64> {
        self.active_textures.as_ref().map(|textures| textures.id)
    }

    /// Whether the last prepared frame sampled terrain textures.
    pub(crate) fn textures_bound(&self) -> bool {
        self.textures_bound
    }

    /// Select chunks, upload new meshes and write the frame uniform. Existing
    /// meshes are reused by `(chunk, lod)` key. Called before encoding.
    pub(crate) fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        frame: &TerrainFrame<'_>,
    ) -> Result<(), TerrainRenderError> {
        frame.validate()?;
        if frame.is_empty() {
            self.draws.clear();
            return Ok(());
        }

        let plans = self.lod_state.plan(frame);
        if plans.is_empty() {
            self.draws.clear();
            return Ok(());
        }

        // The texture cache is keyed by the caller-provided id; the same id
        // reuses the bind group even across untextured frames.
        if let Some(textures) = frame.textures {
            self.ensure_textures(device, queue, textures);
            self.textures_bound = true;
        } else {
            self.textures_bound = false;
        }

        queue.write_buffer(
            &self.frame_uniform,
            0,
            bytemuck::bytes_of(&TerrainFrameUniform::new(frame)),
        );
        self.generation = self.generation.wrapping_add(1);
        let generation = self.generation;
        self.draws.clear();
        self.draws.reserve(plans.len());

        for plan in plans {
            let key = plan.cache_key();
            let chunk_origin = [
                f64::from(plan.bounds.min_x),
                f64::from(plan.bounds.min_y),
                f64::from(plan.bounds.min_z),
            ];
            let index_count = if let Some(mesh) = self.cache.get_mut(&key) {
                mesh.last_used = generation;
                mesh.index_count
            } else {
                let mesh = frame.terrain.mesh(plan.chunk, plan.lod).map_err(|source| {
                    TerrainRenderError::Mesh {
                        chunk_x: plan.chunk.x,
                        chunk_z: plan.chunk.z,
                        lod: plan.lod,
                        source,
                    }
                })?;
                let vertices = pack_terrain_vertices(&mesh, frame.terrain, chunk_origin);
                let index_count = mesh.indices.len() as u32;
                let label = format!(
                    "oncraft-terrain-{}-{}-lod{}",
                    plan.chunk.x, plan.chunk.z, plan.lod
                );
                let vertex_buffer = device.create_buffer(&wgpu::BufferDescriptor {
                    label: Some(&label),
                    size: (std::mem::size_of_val(vertices.as_slice())).max(4) as u64,
                    usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
                    mapped_at_creation: false,
                });
                if !vertices.is_empty() {
                    queue.write_buffer(&vertex_buffer, 0, bytemuck::cast_slice(&vertices));
                }
                let index_buffer = device.create_buffer(&wgpu::BufferDescriptor {
                    label: Some(&label),
                    size: (std::mem::size_of_val(mesh.indices.as_slice())).max(4) as u64,
                    usage: wgpu::BufferUsages::INDEX | wgpu::BufferUsages::COPY_DST,
                    mapped_at_creation: false,
                });
                if !mesh.indices.is_empty() {
                    queue.write_buffer(&index_buffer, 0, bytemuck::cast_slice(&mesh.indices));
                }
                self.cache.insert(
                    key,
                    GpuTerrainMesh {
                        vertices: vertex_buffer,
                        indices: index_buffer,
                        index_count,
                        last_used: generation,
                    },
                );
                self.build_count = self.build_count.saturating_add(1);
                index_count
            };
            let translation = chunk_instance_translation(chunk_origin, frame.camera_origin);
            self.draws.push(TerrainDraw {
                key,
                index_count,
                translation,
            });
        }

        ensure_instance_capacity(
            device,
            &mut self.instance_buffer,
            &mut self.instance_capacity,
            self.draws.len(),
        );
        let instances: Vec<TerrainInstance> = self
            .draws
            .iter()
            .map(|draw| TerrainInstance {
                translation: draw.translation,
            })
            .collect();
        if !instances.is_empty() {
            queue.write_buffer(&self.instance_buffer, 0, bytemuck::cast_slice(&instances));
        }

        self.evict();
        Ok(())
    }

    fn ensure_textures(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        textures: &TerrainTextures,
    ) {
        if self
            .active_textures
            .as_ref()
            .is_some_and(|active| active.id == textures.id())
        {
            return;
        }
        let uploaded = upload_terrain_textures(
            device,
            queue,
            &self.texture_bind_group_layout,
            &self.frame_uniform,
            &self.texture_sampler,
            textures,
        );
        self.active_textures = Some(uploaded);
        self.texture_uploads = self.texture_uploads.saturating_add(1);
    }

    /// LRU trim. Meshes referenced by the current frame stay resident even if
    /// one frame selects more than the cache limit; they are trimmed on a
    /// later prepare.
    fn evict(&mut self) {
        while self.cache.len() > self.cache_limit {
            let victim = self
                .cache
                .iter()
                .filter(|(_, mesh)| mesh.last_used != self.generation)
                .min_by(|(left_key, left), (right_key, right)| {
                    left.last_used
                        .cmp(&right.last_used)
                        .then_with(|| left_key.cmp(right_key))
                })
                .map(|(key, _)| *key);
            match victim {
                Some(key) => {
                    self.cache.remove(&key);
                }
                None => break,
            }
        }
    }

    /// Draw the selected chunk meshes. No pass is opened when the frame is
    /// empty, so the default image is untouched.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        hdr: bool,
    ) {
        if self.draws.is_empty() {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-terrain"),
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
        pass.set_pipeline(if hdr {
            &self.hdr_pipeline
        } else {
            &self.pipeline
        });
        let bind_group = if self.textures_bound {
            self.active_textures
                .as_ref()
                .map(|textures| &textures.bind_group)
                .unwrap_or(&self.fallback_bind_group)
        } else {
            &self.fallback_bind_group
        };
        pass.set_bind_group(0, bind_group, &[]);
        pass.set_vertex_buffer(1, self.instance_buffer.slice(..));
        for (index, draw) in self.draws.iter().enumerate() {
            let Some(mesh) = self.cache.get(&draw.key) else {
                continue;
            };
            pass.set_vertex_buffer(0, mesh.vertices.slice(..));
            pass.set_index_buffer(mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
            let instance = index as u32;
            pass.draw_indexed(0..draw.index_count, 0, instance..instance + 1);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use glam::camera::rh::{proj::directx, view::look_at_mat4};
    use oncraft_client_core::{Heightmap, TerrainConfig};

    fn test_terrain() -> Terrain {
        let mut config = TerrainConfig::new(1024.0, 4, 4, 100.0, 3).unwrap();
        config.base_segments = 4;
        let heightmap = Heightmap::flat(9, 9, 0.5).unwrap();
        Terrain::new(config, heightmap).unwrap()
    }

    fn test_frame(terrain: &Terrain) -> TerrainFrame<'_> {
        TerrainFrame::new(
            terrain,
            [0.0, 0.0, 0.0],
            Mat4::IDENTITY,
            LodCamera::new(Vec3::ZERO),
        )
        .without_frustum()
    }

    #[test]
    fn terrain_vertex_layout_is_packed_and_16_byte_aligned() {
        assert_eq!(48, std::mem::size_of::<TerrainVertex>());
        assert_eq!(TERRAIN_VERTEX_BYTES, std::mem::size_of::<TerrainVertex>());
        assert_eq!(16, std::mem::align_of::<TerrainVertex>());
        assert_eq!(0, std::mem::offset_of!(TerrainVertex, position));
        assert_eq!(12, std::mem::offset_of!(TerrainVertex, normal));
        assert_eq!(24, std::mem::offset_of!(TerrainVertex, uv));
        assert_eq!(32, std::mem::offset_of!(TerrainVertex, splat));

        let layout = terrain_vertex_layout();
        assert_eq!(TERRAIN_VERTEX_BYTES as u64, layout.array_stride);
        assert_eq!(wgpu::VertexStepMode::Vertex, layout.step_mode);
        let offsets: Vec<u64> = TERRAIN_VERTEX_ATTRIBUTES
            .iter()
            .map(|attribute| attribute.offset)
            .collect();
        assert_eq!(vec![0, 12, 24, 32], offsets);
        let locations: Vec<u32> = TERRAIN_VERTEX_ATTRIBUTES
            .iter()
            .map(|attribute| attribute.shader_location)
            .collect();
        assert_eq!(vec![0, 1, 2, 3], locations);

        assert_eq!(16, std::mem::size_of::<TerrainInstance>());
        assert_eq!(16, std::mem::align_of::<TerrainInstance>());
        assert_eq!(0, std::mem::offset_of!(TerrainInstance, translation));
        let instance_layout = terrain_instance_layout();
        assert_eq!(TERRAIN_INSTANCE_BYTES as u64, instance_layout.array_stride);
        assert_eq!(wgpu::VertexStepMode::Instance, instance_layout.step_mode);
        assert_eq!(1, instance_layout.attributes.len());
        assert_eq!(4, instance_layout.attributes[0].shader_location);
        assert_eq!(0, instance_layout.attributes[0].offset);
    }

    #[test]
    fn frame_uniform_matches_the_wgsl_layout() {
        assert_eq!(208, std::mem::size_of::<TerrainFrameUniform>());
        assert_eq!(16, std::mem::align_of::<TerrainFrameUniform>());
        assert_eq!(0, std::mem::offset_of!(TerrainFrameUniform, view_proj));
        assert_eq!(64, std::mem::offset_of!(TerrainFrameUniform, camera_origin));
        assert_eq!(
            80,
            std::mem::offset_of!(TerrainFrameUniform, light_direction)
        );
        assert_eq!(96, std::mem::offset_of!(TerrainFrameUniform, light_color));
        assert_eq!(112, std::mem::offset_of!(TerrainFrameUniform, ambient));
        assert_eq!(128, std::mem::offset_of!(TerrainFrameUniform, sand));
        assert_eq!(144, std::mem::offset_of!(TerrainFrameUniform, grass));
        assert_eq!(160, std::mem::offset_of!(TerrainFrameUniform, rock));
        assert_eq!(176, std::mem::offset_of!(TerrainFrameUniform, snow));
        assert_eq!(192, std::mem::offset_of!(TerrainFrameUniform, params));
    }

    #[test]
    fn textures_select_the_shader_branch_and_are_optional() {
        let terrain = test_terrain();
        let textures = TerrainTextures::default();
        let plain = test_frame(&terrain);
        assert!(plain.textures.is_none());
        assert_eq!(0.0, TerrainFrameUniform::new(&plain).params[3]);

        let textured = test_frame(&terrain).with_textures(&textures);
        assert_eq!(Some(&textures), textured.textures);
        assert_eq!(1.0, TerrainFrameUniform::new(&textured).params[3]);

        let removed = textured.without_textures();
        assert!(removed.textures.is_none());
        assert_eq!(0.0, TerrainFrameUniform::new(&removed).params[3]);
    }

    #[test]
    fn default_material_and_light_pack_without_nans() {
        let terrain = test_terrain();
        let frame = test_frame(&terrain);
        let uniform = TerrainFrameUniform::new(&frame);
        assert!(uniform.params[0] > 0.0);
        assert!(uniform.params[1] > 0.0);
        assert_eq!(frame.terrain.config().height_scale, uniform.params[2]);
        assert_eq!(TerrainMaterial::default().sand[0], uniform.sand[0]);
        assert!(uniform
            .light_color
            .iter()
            .all(|value| value.is_finite() && *value >= 0.0));
    }

    #[test]
    fn mesh_counts_are_preserved_when_packing() {
        let terrain = test_terrain();
        let chunk = terrain.chunk(1, 2).unwrap();
        let bounds = chunk.bounds(terrain.config()).unwrap();
        let mesh = terrain.mesh(chunk, 0).unwrap();
        let origin = [
            f64::from(bounds.min_x),
            f64::from(bounds.min_y),
            f64::from(bounds.min_z),
        ];
        let vertices = pack_terrain_vertices(&mesh, &terrain, origin);

        assert_eq!(mesh.vertex_count(), vertices.len());
        assert_eq!(41, vertices.len());
        assert_eq!(192, mesh.indices.len());
        assert_eq!(mesh.top_vertex_count, 25);
        assert_eq!(mesh.skirt_vertex_count(), 16);
        assert!(vertices.iter().all(|vertex| {
            vertex.splat.iter().all(|weight| weight.is_finite())
                && (vertex.splat.iter().sum::<f32>() - 1.0).abs() < 1e-4
        }));
        // Chunk-local positions stay inside one chunk and never depend on the
        // camera, so the cache can be reused while the camera moves.
        let chunk_size = terrain.config().chunk_size_meters();
        assert!(vertices.iter().all(|vertex| {
            vertex.position[0].abs() <= chunk_size + 1.0
                && vertex.position[2].abs() <= chunk_size + 1.0
        }));
    }

    #[test]
    fn chunk_local_and_instance_translation_keep_centimetre_precision_at_16_km() {
        let local = chunk_local_position(
            Vec3::new(16_000.01, 250.0, 16_000.0),
            [16_000.0, 240.0, 16_000.0],
        );
        assert!((local[0] - 0.01).abs() < 1e-3);
        assert_eq!([10.0, 0.0], [local[1], local[2]]);

        let translation =
            chunk_instance_translation([16_000.0, 240.0, 16_000.0], [15_900.0, 240.0, 15_900.0]);
        assert_eq!([100.0, 0.0, 100.0, 0.0], translation);

        // The same chunk and camera produce a stable translation; moving the
        // camera by one metre changes only the translation, not the mesh.
        let moved =
            chunk_instance_translation([16_000.0, 240.0, 16_000.0], [15_901.0, 240.0, 15_900.0]);
        assert_eq!([99.0, 0.0, 100.0, 0.0], moved);
    }

    #[test]
    fn camera_relative_conversion_keeps_centimetre_precision_at_16_km() {
        let relative = camera_relative_position(
            Vec3::new(16_000.0, 250.0, 16_000.0),
            [15_900.0, 240.0, 15_900.0],
        );
        assert_eq!([100.0, 10.0, 100.0], relative);

        // One centimetre offset must survive the f64 subtraction.
        let offset = camera_relative_position(
            Vec3::new(16_000.01, 250.0, 16_000.0),
            [15_900.0, 240.0, 15_900.0],
        );
        assert!(
            (offset[0] - 100.01).abs() < 1e-3,
            "expected 100.01 m, got {}",
            offset[0]
        );
    }

    #[test]
    fn lod_plan_is_deterministic_and_cache_keys_follow_chunk_and_lod() {
        let terrain = test_terrain();
        let frame = test_frame(&terrain);
        let mut left = TerrainLodState::new();
        let mut right = TerrainLodState::new();
        let left_plan = left.plan(&frame);
        let right_plan = right.plan(&frame);
        assert_eq!(left_plan, right_plan);
        assert_eq!(16, left_plan.len());
        for entry in &left_plan {
            assert_eq!(
                TerrainCacheKey {
                    chunk_x: entry.chunk.x,
                    chunk_z: entry.chunk.z,
                    lod: entry.lod
                },
                entry.cache_key()
            );
            assert_eq!(Some(entry.lod), left.previous_lod(entry.chunk));
        }

        // A farther camera changes at least one LOD and therefore its key.
        let mut config = terrain.config().clone();
        config.lod_distances_meters = vec![10.0, 20.0];
        let shifted = Terrain::new(config, terrain.heightmap().clone()).unwrap();
        let far = test_frame(&shifted)
            .without_frustum()
            .with_max_chunks(16)
            .with_max_lod(2);
        let far_frame = TerrainFrame {
            lod_camera: LodCamera::new(Vec3::new(10_000.0, 0.0, 0.0)),
            ..far
        };
        let mut state = TerrainLodState::new();
        let coarse = state.plan(&far_frame);
        assert!(coarse.iter().any(|entry| entry.lod == 2));
        assert_ne!(left_plan[0].cache_key(), coarse[0].cache_key());
    }

    #[test]
    fn max_chunks_budget_keeps_the_nearest_deterministic_subset() {
        let terrain = test_terrain();
        let frame = test_frame(&terrain).with_max_chunks(3);
        let mut state = TerrainLodState::new();
        let plan = state.plan(&frame);
        assert_eq!(3, plan.len());
        assert_eq!(
            plan,
            state.plan(&frame),
            "same frame must produce the same budgeted subset"
        );
        // The nearest chunk to the origin is one of the four central chunks.
        assert!(
            plan.iter()
                .all(|entry| { entry.chunk.x == 1 || entry.chunk.x == 2 })
                || plan
                    .iter()
                    .all(|entry| entry.chunk.z == 1 || entry.chunk.z == 2)
        );
    }

    #[test]
    fn out_of_frustum_chunks_are_skipped() {
        let terrain = test_terrain();
        let projection =
            directx::perspective(std::f32::consts::FRAC_PI_3, 4.0 / 3.0, 0.1, 10_000.0);
        // Look from the world origin toward +X; chunks behind the camera are
        // outside the view volume.
        let view = look_at_mat4(Vec3::ZERO, Vec3::X, Vec3::Y);
        let frustum = TerrainFrustum::from_view_proj(projection * view);
        let frame = TerrainFrame::new(
            &terrain,
            [0.0, 0.0, 0.0],
            projection * view,
            LodCamera::new(Vec3::ZERO),
        )
        .with_frustum(frustum)
        .with_max_chunks(16);
        let mut state = TerrainLodState::new();
        let plan = state.plan(&frame);
        assert!(!plan.is_empty());
        assert!(plan.len() < 16, "the frustum must reject some chunks");
        assert!(plan.iter().all(|entry| {
            let bounds = entry.chunk.bounds(terrain.config()).unwrap();
            bounds.max_x > 0.0
        }));

        assert!(!frustum.contains_aabb([-1000.0, -100.0, -1000.0], [-900.0, 100.0, -900.0]));
    }

    #[test]
    fn empty_frame_draws_nothing_and_validation_rejects_bad_lod() {
        let terrain = test_terrain();
        let mut state = TerrainLodState::new();
        let empty = test_frame(&terrain).empty();
        assert!(empty.is_empty());
        assert!(state.plan(&empty).is_empty());

        let bad = test_frame(&terrain).with_max_lod(99);
        assert_eq!(
            Err(TerrainFrameError::MaxLodOutOfRange {
                requested: 99,
                max: 2
            }),
            bad.validate()
        );

        let bad_origin = TerrainFrame {
            camera_origin: [f64::NAN, 0.0, 0.0],
            ..test_frame(&terrain)
        };
        assert!(matches!(
            bad_origin.validate(),
            Err(TerrainFrameError::NonFiniteCameraOrigin(_))
        ));
    }
}
