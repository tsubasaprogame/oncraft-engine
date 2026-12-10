//! GPU terrain path: CPU terrain meshes uploaded as chunk-local meters.
//!
//! This is the first terrain slice. It consumes [`oncraft_client_core::terrain`]
//! chunks and draws them with one directional light, an ambient term and four
//! splat base colours. An optional [`TerrainTextures`] material adds four
//! tiling albedo layers sampled through one `texture_2d_array`; without it the
//! original colour-only path is used unchanged. Optional
//! [`TerrainNormalMaps`] add four tangent-space detail layers whose tangent
//! frame is derived per fragment from screen-space derivatives, so the vertex
//! layout stays 48 bytes. Opt-in [`TerrainFrame::with_pbr_lighting`]
//! switches the fragment shader to the same Cook-Torrance direct-light model as
//! `pbr.wgsl` and consumes an optional [`Ibl`] in group 3 (SH9 diffuse plus a
//! prefiltered cubemap). The default simplified path stays byte-identical.
//! Opt-in deterministic instanced grass ([`TerrainFrame::with_vegetation`])
//! reuses the selected chunk/LOD list and adds one instanced draw in a second
//! pass inside the `terrain` graph node. There is no SSAO sampling, grass
//! shadows or water yet; those are later slices. Terrain
//! self-shadows are opt-in through [`TerrainFrame::with_shadows`].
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
//! the shader's height hint. Prefer [`TerrainFrame::from_camera_frame`] (or
//! [`TerrainFrame::with_camera_frame`]) so the view-projection, origin, LOD
//! camera and shadow camera all come from one shared
//! [`oncraft_client_core::CameraFrame`] instead of two hand-built matrices.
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
//!
//! [`TerrainFrame::pbr_lighting`] is `false` by default and keeps the original
//! simplified fragment arithmetic. When enabled, direct light uses Cook-Torrance
//! GGX with Schlick Fresnel and Smith geometry, ambient uses SH9 irradiance and
//! specular adds the prefiltered cubemap with the Karis analytic BRDF whenever
//! [`TerrainFrame::ibl`] is an enabled bake. Group 3 carries the same
//! [`crate::ibl::IblUniform`] block, cubemap and filtering sampler as PBR's
//! group 1, with a zero `1x1x6` fallback; the bake is cached by sanitized
//! settings and uploaded only when they change. Direct light is still multiplied
//! by terrain shadow visibility; ambient/IBL stays unshadowed, matching PBR.
//!
//! ## Opt-in self-shadows
//!
//! [`TerrainFrame::shadows`] is `None` by default. A frame that never calls
//! [`TerrainFrame::with_shadows`] allocates no full shadow map and keeps the
//! original colour arithmetic (only the tiny group-1 fallback exists). When enabled, the renderer lazily builds a four-layer
//! `Depth32Float` array (2048² by default), renders the selected chunk draws
//! into each active cascade with [`CsmFrame::compute`] at eye `Vec3::ZERO`, and
//! binds group 1 to the main terrain pipeline. Group 1 contains the four light
//! view-projections, cascade splits, camera forward, texel size, receiver bias
//! and active cascade count plus the comparison sampler and depth array. The
//! unshadowed path binds a `1x1x1` fallback depth array with cascade count `0`,
//! so the pipeline layout never changes and the shader returns visibility `1`
//! without touching the shadow map.
//!
//! Light matrices are camera-relative just like the vertices: the eye is the
//! origin, the chunk-local position plus the per-draw instance translation is
//! the only input. Shadow maps therefore inherit the same 16 km camera-relative
//! precision as the colour pass.
//!
//! The depth pass uses `cull_mode: None` because a heightfield is a single-sided
//! sheet; front-face culling (used for closed PBR meshes) would discard half of a
//! slope depending on its winding. Acne is handled by a constant plus
//! slope-scaled pipeline depth bias and the same receiver-space compare bias as
//! PBR, not by back-face storage.
//!
//! ## Shared PBR/terrain/vegetation CSM
//!
//! When the renderer sees a `ViewDescription.custom_frame` with a matching
//! non-empty [`TerrainFrame`], it prepares one [`CsmFrame`] from that camera and
//! calls [`TerrainRenderer::prepare_shared_shadow`]. Terrain and vegetation then
//! bind the **PBR** shadow map (one texture, one comparison sampler) and draw
//! their casters into the same layers after the PBR meshes. `TerrainFrame::
//! shadows` is not used to allocate a second map in this mode; the terrain
//! camera lens is the shared `CameraFrame` lens. Without a custom frame or
//! without terrain the original separate terrain self-shadow path is unchanged.

use std::collections::BTreeMap;
use std::fmt;

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3};
use oncraft_client_core::{
    CameraFrame, ChunkBounds, LodCamera, SplatWeights, Terrain, TerrainChunk, TerrainError,
    TerrainMesh, CAMERA_FAR, CAMERA_NEAR,
};

use crate::atmosphere::{
    bind_group_layout as atmosphere_bind_group_layout, create_bind_group as create_atmosphere_bg,
    AtmosphereFrame, AtmosphereSettings, AtmosphereUniform,
};
use crate::ibl::{
    create_ibl_bind_group_layout, create_ibl_sampler, sync_ibl_gpu, Ibl, IblGpu, IblGpuUpdate,
    IblSettings,
};
use crate::pbr::DirectionalLight;
use crate::renderer::DEPTH_FORMAT;
use crate::shadow::{
    CsmFrame, CsmSettings, CASCADE_COUNT, DEFAULT_DEPTH_BIAS, DEFAULT_SHADOW_RESOLUTION,
};
use crate::terrain_texture::{
    TerrainNormalMaps, TerrainTextures, TERRAIN_NORMAL_LAYERS, TERRAIN_TEXTURE_LAYERS,
};
use crate::vegetation::{
    create_vegetation_shadow_pipeline, VegetationGpuCullingStats, VegetationGpuSupport,
    VegetationInstance, VegetationRenderer, VegetationSettings,
};
use crate::water::{WaterFrame, WaterFrameInputs, WaterRenderer, WaterSceneColor, WaterSettings};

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
    /// Perceptual roughness in `0.04..=1`. Drives the simplified specular
    /// lobe, the PBR GGX lobe and the prefiltered IBL mip selection.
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
    /// Unit direction toward the light, `w` = PBR lighting flag (`0` legacy,
    /// `1` Cook-Torrance). Reuses the unused lane so the group-0 uniform layout
    /// is unchanged.
    pub light_direction: [f32; 4],
    /// Linear RGB light colour premultiplied by intensity, `w` unused.
    pub light_color: [f32; 4],
    /// Linear RGB ambient irradiance, `w` = normal-map flag (`0` use the
    /// geometric normal, `1` sample and perturb with the detail normal array).
    /// Reuses the unused lane so the group-0 uniform layout is unchanged.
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
    #[cfg(test)]
    fn new(frame: &TerrainFrame<'_>) -> Self {
        Self::with_view_proj(frame, None)
    }

    /// Build the uniform and optionally replace the camera-relative matrix.
    /// TAA uses this to inject its sub-pixel jitter without changing the
    /// caller's [`TerrainFrame`] or the LOD/frustum/shadow camera.
    fn with_view_proj(frame: &TerrainFrame<'_>, view_proj_override: Option<Mat4>) -> Self {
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
            view_proj: view_proj_override
                .unwrap_or(frame.view_proj)
                .to_cols_array_2d(),
            camera_origin: [
                frame.camera_origin[0] as f32,
                frame.camera_origin[1] as f32,
                frame.camera_origin[2] as f32,
                0.0,
            ],
            light_direction: [
                direction.x,
                direction.y,
                direction.z,
                if frame.pbr_lighting { 1.0 } else { 0.0 },
            ],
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
                if frame.normal_maps.is_some() {
                    1.0
                } else {
                    0.0
                },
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

/// Group-1 uniform shared by the terrain colour shader.
///
/// Four `vec4` rows per matrix (256 bytes), the split vector at 256, the camera
/// forward axis at 272 and `(texel_uv, depth_bias, shadow_strength,
/// cascade_count)` at 288. The total is 304 bytes and 16-byte aligned.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct TerrainShadowUniform {
    /// Camera-relative light view-projection for each cascade. Unused slots
    /// stay identity.
    pub light_view_proj: [[[f32; 4]; 4]; CASCADE_COUNT],
    /// Far view-space distance of each cascade, `w` unused.
    pub cascade_splits: [f32; 4],
    /// Unit camera forward in camera-relative space, `w` unused.
    pub forward: [f32; 4],
    /// `x` texel UV, `y` compare bias, `z` shadow strength, `w` active cascade
    /// count.
    pub params: [f32; 4],
}

impl TerrainShadowUniform {
    fn new(camera: &TerrainShadowCamera, csm: &CsmFrame) -> Self {
        Self::from_forward(camera.unit_forward(), csm)
    }

    /// Pack the group-1 uniform from a shared [`CsmFrame`] and the camera
    /// forward axis. Used by the shared PBR/terrain/vegetation map, where the
    /// cascade set is computed once by the renderer.
    fn from_forward(forward: Vec3, csm: &CsmFrame) -> Self {
        Self {
            light_view_proj: csm.light_view_proj.map(|matrix| matrix.to_cols_array_2d()),
            cascade_splits: csm.splits,
            forward: [forward.x, forward.y, forward.z, 0.0],
            params: [
                csm.texel_uv,
                csm.depth_bias,
                csm.shadow_strength,
                csm.cascade_count as f32,
            ],
        }
    }
}

impl Default for TerrainShadowUniform {
    fn default() -> Self {
        Self {
            light_view_proj: [Mat4::IDENTITY.to_cols_array_2d(); CASCADE_COUNT],
            cascade_splits: [0.0; 4],
            forward: [0.0, 0.0, -1.0, 0.0],
            params: [
                1.0 / DEFAULT_SHADOW_RESOLUTION as f32,
                DEFAULT_DEPTH_BIAS,
                1.0,
                0.0,
            ],
        }
    }
}

/// One uniform per cascade for the depth-only terrain shadow pass.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, Pod, Zeroable)]
struct TerrainShadowPassUniform {
    view_proj: [[f32; 4]; 4],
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

    /// The six plane rows in left/right/bottom/top/near/far order.
    ///
    /// The rows are unnormalised; [`crate::culling::Frustum::from_planes`]
    /// normalises them for sphere tests while [`Self::contains_aabb`] works
    /// with the raw rows.
    pub fn planes(&self) -> &[[f32; 4]; 6] {
        &self.planes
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

/// Camera inputs required by [`CsmFrame::compute`] for terrain self-shadows.
///
/// Terrain positions are camera-relative, so the shadow eye is always
/// [`Vec3::ZERO`]; this struct carries only the direction and projection
/// distances that shape the cascade splits. [`TerrainFrame::new`] derives it
/// from the camera-relative view-projection and the client-core near/far
/// constants. Invalid values make [`TerrainFrame::shadow_csm_frame`] return
/// `None` instead of producing NaN light matrices.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct TerrainShadowCamera {
    /// Unit camera look direction in camera-relative space.
    pub forward: Vec3,
    /// Viewport aspect ratio (width / height).
    pub aspect: f32,
    /// Positive near distance used for the first cascade split.
    pub near: f32,
    /// Positive far distance used for the last cascade split.
    pub far: f32,
}

impl Default for TerrainShadowCamera {
    fn default() -> Self {
        Self {
            forward: Vec3::NEG_Z,
            aspect: 16.0 / 9.0,
            near: CAMERA_NEAR,
            far: CAMERA_FAR,
        }
    }
}

impl TerrainShadowCamera {
    /// Derive forward and aspect from a camera-relative view-projection.
    ///
    /// Forward comes from unprojecting the NDC centre at both depth ends;
    /// aspect is the ratio of the horizontal and vertical near-plane extents.
    /// Degenerate matrices fall back to [`Self::default`]'s forward and aspect,
    /// while near/far always use [`CAMERA_NEAR`] / [`CAMERA_FAR`].
    pub fn from_view_proj(view_proj: Mat4) -> Self {
        let default = Self::default();
        let inverse = view_proj.inverse();
        if !inverse.is_finite() {
            return default;
        }
        let unproject = |x: f32, y: f32, z: f32| {
            let point = inverse * glam::Vec4::new(x, y, z, 1.0);
            if !point.is_finite() || point.w.abs() <= 1e-9 {
                None
            } else {
                Some(point.truncate() / point.w)
            }
        };
        let Some(near_center) = unproject(0.0, 0.0, 0.0) else {
            return default;
        };
        let Some(far_center) = unproject(0.0, 0.0, 1.0) else {
            return default;
        };
        let direction = far_center - near_center;
        let forward = if direction.is_finite() && direction.length_squared() > 1e-12 {
            direction.normalize()
        } else {
            default.forward
        };

        let aspect = match (unproject(1.0, 0.0, 0.0), unproject(0.0, 1.0, 0.0)) {
            (Some(right_point), Some(up_point)) => {
                let right = (right_point - near_center).reject_from(forward).length();
                let up = (up_point - near_center).reject_from(forward).length();
                let aspect = right / up;
                if aspect.is_finite() && (0.1..=32.0).contains(&aspect) {
                    aspect
                } else {
                    default.aspect
                }
            }
            _ => default.aspect,
        };

        Self {
            forward,
            aspect,
            near: CAMERA_NEAR,
            far: CAMERA_FAR,
        }
    }

    /// Normalized forward used by the shader's view-depth projection.
    pub(crate) fn unit_forward(self) -> Vec3 {
        if self.forward.is_finite() && self.forward.length_squared() > 1e-12 {
            self.forward.normalize()
        } else {
            Vec3::NEG_Z
        }
    }
}

/// One terrain frame. Construct with [`Self::new`], then optionally adjust the
/// material, light, budgets, frustum or opt-in self-shadows with the builder
/// methods.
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
    /// Optional tiling tangent-space normal layers. `None` (the default) uses
    /// the geometric vertex normal exactly and binds the flat fallback array.
    /// Independent of [`Self::textures`]: detail normals also work with the
    /// colour-only splat path.
    pub normal_maps: Option<&'a TerrainNormalMaps>,
    /// Highest LOD index this frame may use, clamped by the terrain config.
    pub max_lod: u32,
    /// Maximum number of chunk meshes drawn this frame. `0` is a safe empty
    /// frame and opens no render pass.
    pub max_chunks: usize,
    /// Optional visibility test. [`Self::new`] derives it from `view_proj`;
    /// use [`Self::without_frustum`] to disable culling.
    pub frustum: Option<TerrainFrustum>,
    /// Opt-in cascaded terrain self-shadows. `None` is the default and allocates
    /// no shadow map.
    pub shadows: Option<CsmSettings>,
    /// Camera inputs for [`CsmFrame::compute`]. [`Self::new`] derives forward
    /// and aspect from `view_proj`; eye is always [`Vec3::ZERO`].
    pub shadow_camera: TerrainShadowCamera,
    /// Opt-in outdoor atmosphere. `None` keeps the space sky and the original
    /// terrain fragment arithmetic. The same settings drive the sky shader and
    /// the terrain distance fog; the terrain camera is reused.
    pub atmosphere: Option<AtmosphereSettings>,
    /// Opt-in image-based lighting. Reuses the same prebuilt [`Ibl`] as the PBR
    /// frame; it is sampled only when [`Self::pbr_lighting`] is `true`.
    pub ibl: Option<Ibl>,
    /// Select the Cook-Torrance PBR lighting branch instead of the original
    /// simplified terrain arithmetic. `false` (the default) keeps the current
    /// pixels byte-for-byte, even if an [`Ibl`] is attached.
    pub pbr_lighting: bool,
    /// Opt-in deterministic instanced grass. `None` (the default) opens no
    /// vegetation pass and keeps terrain pixels identical. Instances are built
    /// from the same selected chunk/LOD list as the terrain draws.
    pub vegetation: Option<VegetationSettings>,
    /// Opt-in camera-centred water plane. `None` (the default) opens no water
    /// pass and keeps terrain pixels identical. Visible water is drawn after
    /// terrain and vegetation inside the same `terrain` graph node, tested
    /// against their shared depth buffer but writing no depth.
    pub water: Option<WaterSettings>,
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
            normal_maps: None,
            max_lod: terrain.config().max_lod(),
            max_chunks: DEFAULT_MAX_TERRAIN_CHUNKS,
            frustum: Some(TerrainFrustum::from_view_proj(view_proj)),
            shadows: None,
            shadow_camera: TerrainShadowCamera::from_view_proj(view_proj),
            atmosphere: None,
            ibl: None,
            pbr_lighting: false,
            vegetation: None,
            water: None,
        }
    }

    /// Build a terrain frame from a shared [`CameraFrame`].
    ///
    /// The camera-relative view-projection, world eye, LOD camera and shadow
    /// camera all come from the same frame, so callers never hand-build two
    /// matrices. Pair this with `ViewDescription::with_camera_frame`; the
    /// renderer then feeds PBR, sky and post the same camera and rejects a
    /// terrain frame whose view-projection or origin does not match.
    pub fn from_camera_frame(terrain: &'a Terrain, frame: &CameraFrame) -> Self {
        let mut terrain_frame = Self::new(
            terrain,
            [
                f64::from(frame.eye.x),
                f64::from(frame.eye.y),
                f64::from(frame.eye.z),
            ],
            frame.view_proj,
            frame.lod_camera(),
        );
        terrain_frame.apply_camera_frame(frame);
        terrain_frame
    }

    /// Replace this frame's camera fields from a shared [`CameraFrame`].
    ///
    /// Preserves terrain, material, light and opt-in passes; only the
    /// camera-relative view-projection, world origin, LOD position, frustum and
    /// shadow-camera lens are replaced.
    pub fn with_camera_frame(mut self, frame: &CameraFrame) -> Self {
        self.apply_camera_frame(frame);
        self
    }

    fn apply_camera_frame(&mut self, frame: &CameraFrame) {
        self.camera_origin = [
            f64::from(frame.eye.x),
            f64::from(frame.eye.y),
            f64::from(frame.eye.z),
        ];
        self.view_proj = frame.view_proj;
        self.lod_camera.position = frame.eye;
        self.frustum = Some(TerrainFrustum::from_view_proj(frame.view_proj));
        self.shadow_camera = TerrainShadowCamera {
            forward: frame.forward,
            aspect: frame.aspect,
            near: frame.near,
            far: frame.far,
        };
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

    /// Attach optional tiling tangent-space normal maps.
    ///
    /// Normal maps are independent of [`Self::textures`] and perturb the
    /// geometric normal in both the simplified and PBR lighting branches. They
    /// never change the vertex layout: the tangent frame is built per fragment
    /// from screen-space derivatives of the camera-relative position and UV.
    /// Without this call the shader uses the geometric normal exactly.
    pub fn with_normal_maps(mut self, normal_maps: &'a TerrainNormalMaps) -> Self {
        self.normal_maps = Some(normal_maps);
        self
    }

    /// Remove detail normals and bind the flat fallback array.
    pub fn without_normal_maps(mut self) -> Self {
        self.normal_maps = None;
        self
    }

    /// Use the same light as the PBR frame in a mixed scene.
    pub fn with_light(mut self, light: DirectionalLight) -> Self {
        self.light = light;
        self
    }

    /// Enable cascaded terrain self-shadows with the given CSM settings.
    ///
    /// Settings are sanitized here: a zero cascade count disables shadows
    /// instead of allocating an unusable map, resolution/lambda/bias are
    /// clamped, and non-finite values fall back to the documented defaults.
    /// The first shadowed non-empty frame lazily builds the GPU resources.
    pub fn with_shadows(mut self, settings: CsmSettings) -> Self {
        self.shadows = if settings.cascade_count == 0 {
            None
        } else {
            Some(settings.sanitized())
        };
        self
    }

    /// Disable terrain self-shadows. Uses the fallback group-1 bind and keeps
    /// the previous pixel arithmetic; an already allocated map is retained for
    /// a later shadowed frame.
    pub fn without_shadows(mut self) -> Self {
        self.shadows = None;
        self
    }

    /// Override the camera inputs used by the cascade math. The eye stays at
    /// [`Vec3::ZERO`] because terrain positions are camera-relative.
    pub fn with_shadow_camera(mut self, camera: TerrainShadowCamera) -> Self {
        self.shadow_camera = camera;
        self
    }

    /// Enable the outdoor atmosphere sky and terrain distance fog.
    ///
    /// The settings are sanitized here; the sky reconstructs its ray from this
    /// frame's camera-relative `view_proj` and the fog uses the same
    /// `camera_origin`, so no second camera is introduced. Without this call
    /// the space sky and the original terrain colour arithmetic are untouched.
    pub fn with_atmosphere(mut self, settings: AtmosphereSettings) -> Self {
        self.atmosphere = Some(settings.sanitized());
        self
    }

    /// Return to the space sky and terrain shading without fog.
    pub fn without_atmosphere(mut self) -> Self {
        self.atmosphere = None;
        self
    }

    /// Attach a prebuilt IBL bake for the opt-in PBR lighting path.
    ///
    /// Generate it once with [`Ibl::generate`] and reuse it across frames; the
    /// renderer uploads the cubemap only when the settings change. An attached
    /// bake is ignored (and group 3 keeps the zero fallback) until
    /// [`Self::with_pbr_lighting`] selects the PBR branch, so default terrain
    /// pixels stay identical.
    pub fn with_ibl(mut self, ibl: Ibl) -> Self {
        self.ibl = Some(ibl);
        self
    }

    /// Bake and attach IBL from settings. This is CPU work, so prefer
    /// [`Self::with_ibl`] when the settings are stable across frames.
    pub fn with_ibl_settings(self, settings: IblSettings) -> Self {
        self.with_ibl(Ibl::generate(settings))
    }

    /// Remove IBL and restore the zero group-3 fallback.
    pub fn without_ibl(mut self) -> Self {
        self.ibl = None;
        self
    }

    /// Select the PBR Cook-Torrance lighting branch.
    ///
    /// With `false` (the default) the shader keeps the original simplified
    /// terrain arithmetic exactly, whether or not an [`Ibl`] is attached. With
    /// `true` direct light uses the same GGX/Schlick/Smith model as `pbr.wgsl`,
    /// ambient uses SH9 irradiance when IBL is enabled, and specular adds the
    /// prefiltered cubemap with the Karis analytic BRDF. Terrain self-shadow
    /// visibility still attenuates direct light only; ambient/IBL stay
    /// unshadowed, matching PBR.
    pub fn with_pbr_lighting(mut self, enabled: bool) -> Self {
        self.pbr_lighting = enabled;
        self
    }

    /// Enable deterministic instanced vegetation. Settings are sanitized here;
    /// `enabled = false` retains the value but opens no pass. Instances are
    /// generated from the same selected chunk/LOD list as the terrain draws and
    /// drawn after the terrain colour pass inside the `terrain` graph node.
    pub fn with_vegetation(mut self, settings: VegetationSettings) -> Self {
        self.vegetation = Some(settings.sanitized());
        self
    }

    /// Remove vegetation from the frame. An already uploaded instance buffer is
    /// retained for a later frame, but no pass is opened.
    pub fn without_vegetation(mut self) -> Self {
        self.vegetation = None;
        self
    }

    /// Enable the opt-in camera-centred water plane. Settings are sanitized
    /// here; `enabled = false`, a zero radius or zero opacity retains the value
    /// but opens no pass. The plane reuses this frame's camera, directional
    /// light and atmosphere colours; there is no second camera or light. Water
    /// is drawn after terrain and vegetation inside the `terrain` graph node and
    /// is occluded by their shared depth buffer.
    pub fn with_water(mut self, settings: WaterSettings) -> Self {
        self.water = Some(settings.sanitized());
        self
    }

    /// Remove water from the frame. GPU grid buffers are retained for a later
    /// frame, but no pass is opened and pixels stay identical.
    pub fn without_water(mut self) -> Self {
        self.water = None;
        self
    }

    /// Water payload for this frame, built from the existing terrain camera,
    /// light and atmosphere. `None` when water is disabled or ineffective.
    pub fn water_frame(&self) -> Option<WaterFrame> {
        WaterFrame::from_terrain(self)
    }

    /// Atmosphere payload for this frame, built from the existing terrain
    /// camera. `None` when atmosphere is disabled.
    pub fn atmosphere_frame(&self) -> Option<AtmosphereFrame> {
        self.atmosphere
            .map(|settings| AtmosphereFrame::new(self.view_proj, self.camera_origin, settings))
    }

    /// Compute the cascades for this frame, or `None` when shadows are off or
    /// the camera inputs cannot produce finite light matrices.
    ///
    /// This is the single place terrain calls [`CsmFrame::compute`]; it reuses
    /// the exact split and texel-snap math of the PBR CSM instead of
    /// duplicating it.
    pub fn shadow_csm_frame(&self) -> Option<CsmFrame> {
        let settings = self.shadows?.sanitized();
        if settings.cascade_count == 0 {
            return None;
        }
        let frame = CsmFrame::compute(
            Vec3::ZERO,
            self.shadow_camera.forward,
            self.light.unit_direction(),
            self.shadow_camera.aspect,
            self.shadow_camera.near,
            self.shadow_camera.far,
            settings,
        );
        frame.is_enabled().then_some(frame)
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

/// Group 0: frame uniform, albedo array/sampler, normal array/sampler.
///
/// Bindings 0..2 keep their original meaning and order. Bindings 3 and 4 add
/// the optional tangent-space normal array and its sampling sampler, so the
/// group is complete even when no normal maps are attached (flat fallback).
fn terrain_frame_bind_group_layout_entries() -> [wgpu::BindGroupLayoutEntry; 5] {
    [
        // Binding 0 stays the frame uniform: the old layout is a prefix of the
        // textured layout.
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
        wgpu::BindGroupLayoutEntry {
            binding: 3,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty: wgpu::BindingType::Texture {
                sample_type: wgpu::TextureSampleType::Float { filterable: true },
                view_dimension: wgpu::TextureViewDimension::D2Array,
                multisampled: false,
            },
            count: None,
        },
        wgpu::BindGroupLayoutEntry {
            binding: 4,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
            count: None,
        },
    ]
}

fn create_terrain_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    uniform: &wgpu::Buffer,
    albedo_view: &wgpu::TextureView,
    albedo_sampler: &wgpu::Sampler,
    normal_view: &wgpu::TextureView,
    normal_sampler: &wgpu::Sampler,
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
                resource: wgpu::BindingResource::TextureView(albedo_view),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::Sampler(albedo_sampler),
            },
            wgpu::BindGroupEntry {
                binding: 3,
                resource: wgpu::BindingResource::TextureView(normal_view),
            },
            wgpu::BindGroupEntry {
                binding: 4,
                resource: wgpu::BindingResource::Sampler(normal_sampler),
            },
        ],
    })
}

fn terrain_shadow_bind_group_layout_entries() -> [wgpu::BindGroupLayoutEntry; 3] {
    [
        wgpu::BindGroupLayoutEntry {
            binding: 0,
            visibility: wgpu::ShaderStages::FRAGMENT,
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
    ]
}

fn create_terrain_shadow_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    uniform: &wgpu::Buffer,
    depth_view: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-terrain-shadow-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: uniform.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(depth_view),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::Sampler(sampler),
            },
        ],
    })
}

/// `1x1x1` depth array bound whenever a frame has no active shadows.
///
/// Cascade count in the fallback uniform is `0`, so the shader returns
/// visibility `1` before any sample. The tiny texture only exists to keep the
/// group-1 layout and the pipeline layout independent of the shadow toggle.
fn create_fallback_terrain_shadow(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    layout: &wgpu::BindGroupLayout,
    sampler: &wgpu::Sampler,
) -> (
    wgpu::Texture,
    wgpu::TextureView,
    wgpu::Buffer,
    wgpu::BindGroup,
) {
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-terrain-shadow-fallback"),
        size: wgpu::Extent3d {
            width: 1,
            height: 1,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: DEPTH_FORMAT,
        usage: wgpu::TextureUsages::TEXTURE_BINDING,
        view_formats: &[],
    });
    let view = texture.create_view(&wgpu::TextureViewDescriptor {
        label: Some("oncraft-terrain-shadow-fallback-view"),
        dimension: Some(wgpu::TextureViewDimension::D2Array),
        ..Default::default()
    });
    let uniform = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-terrain-shadow-fallback-uniform"),
        size: std::mem::size_of::<TerrainShadowUniform>() as u64,
        usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    queue.write_buffer(
        &uniform,
        0,
        bytemuck::bytes_of(&TerrainShadowUniform::default()),
    );
    let bind_group = create_terrain_shadow_bind_group(device, layout, &uniform, &view, sampler);
    (texture, view, uniform, bind_group)
}

// Depth bias for the terrain shadow map. Heightfield triangles are single-sided
// and often seen at a grazing angle, so only the constant part of the bias is
// enough for flat ground; `slope_scale` covers the long depth slope of hills.
// The receiver adds `CsmFrame::depth_bias` in normalized light depth on top of
// this pipeline bias, matching PBR's two-stage approach.
pub(crate) const TERRAIN_SHADOW_BIAS_CONSTANT: i32 = 2;
pub(crate) const TERRAIN_SHADOW_BIAS_SLOPE: f32 = 2.0;

fn create_terrain_shadow_pipeline(
    device: &wgpu::Device,
    layout: &wgpu::PipelineLayout,
) -> wgpu::RenderPipeline {
    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-terrain-shadow-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/shadow_terrain.wgsl").into()),
    });
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-terrain-shadow-pipeline"),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: &shader,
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
            // A heightfield is a single-sided sheet; front-face culling would
            // drop casters depending on slope winding. Biases below handle
            // self-shadow acne instead of back-face storage.
            cull_mode: None,
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            depth_write_enabled: Some(true),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState {
                constant: TERRAIN_SHADOW_BIAS_CONSTANT,
                slope_scale: TERRAIN_SHADOW_BIAS_SLOPE,
                clamp: 0.0,
            },
        }),
        multisample: wgpu::MultisampleState::default(),
        // Depth-only: no fragment stage and no color targets.
        fragment: None,
        multiview_mask: None,
        cache: None,
    })
}

/// Lazily created GPU resources for terrain self-shadows.
pub(crate) struct TerrainShadowGpu {
    settings: CsmSettings,
    _texture: wgpu::Texture,
    _view: wgpu::TextureView,
    layer_views: Vec<wgpu::TextureView>,
    /// Group-1 uniform sampled by the colour shader.
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    /// One uniform/bind group per cascade for the depth-only pass.
    pass_uniforms: Vec<wgpu::Buffer>,
    pass_bind_groups: Vec<wgpu::BindGroup>,
    pipeline: wgpu::RenderPipeline,
    /// Alpha-tested vegetation caster into the same layers. Created only with
    /// the shadow map, so disabled shadows allocate nothing vegetation-specific.
    vegetation_pipeline: wgpu::RenderPipeline,
}

impl TerrainShadowGpu {
    fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        frame_layout: &wgpu::BindGroupLayout,
        sampler: &wgpu::Sampler,
        vegetation_layout: &wgpu::BindGroupLayout,
        settings: CsmSettings,
    ) -> Self {
        let settings = settings.sanitized();
        debug_assert!(settings.cascade_count >= 1);
        // The texture always has all four layers: the shader declares a
        // four-entry matrix array and group-1 layout is static. Only
        // `cascade_count` layers are rendered and sampled.
        let texture = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("oncraft-terrain-shadow-map"),
            size: wgpu::Extent3d {
                width: settings.resolution,
                height: settings.resolution,
                depth_or_array_layers: CASCADE_COUNT as u32,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: DEPTH_FORMAT,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
            view_formats: &[],
        });
        let view = texture.create_view(&wgpu::TextureViewDescriptor {
            label: Some("oncraft-terrain-shadow-map-view"),
            dimension: Some(wgpu::TextureViewDimension::D2Array),
            ..Default::default()
        });
        let layer_views = (0..CASCADE_COUNT)
            .map(|layer| {
                texture.create_view(&wgpu::TextureViewDescriptor {
                    label: Some("oncraft-terrain-shadow-layer"),
                    dimension: Some(wgpu::TextureViewDimension::D2),
                    base_array_layer: layer as u32,
                    array_layer_count: Some(1),
                    ..Default::default()
                })
            })
            .collect();

        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-terrain-shadow-uniform"),
            size: std::mem::size_of::<TerrainShadowUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        // Define the buffer before the bind group is sampled; the next
        // prepare overwrites it with the frame's cascades.
        queue.write_buffer(
            &uniform,
            0,
            bytemuck::bytes_of(&TerrainShadowUniform::default()),
        );
        let bind_group =
            create_terrain_shadow_bind_group(device, frame_layout, &uniform, &view, sampler);

        let pass_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-terrain-shadow-pass-bgl"),
            entries: &[wgpu::BindGroupLayoutEntry {
                binding: 0,
                visibility: wgpu::ShaderStages::VERTEX,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: None,
                },
                count: None,
            }],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-terrain-shadow-layout"),
            bind_group_layouts: &[Some(&pass_layout)],
            immediate_size: 0,
        });
        let pipeline = create_terrain_shadow_pipeline(device, &pipeline_layout);

        // Vegetation reuses the same per-cascade pass uniforms (group 1) and
        // its colour-pass group 0 for the uniform/card/sampler. The pipeline is
        // built here, so it exists exactly while the terrain CSM exists.
        let vegetation_shadow_layout =
            device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: Some("oncraft-vegetation-shadow-layout"),
                bind_group_layouts: &[Some(vegetation_layout), Some(&pass_layout)],
                immediate_size: 0,
            });
        let vegetation_pipeline =
            create_vegetation_shadow_pipeline(device, &vegetation_shadow_layout);

        let mut pass_uniforms = Vec::with_capacity(CASCADE_COUNT);
        let mut pass_bind_groups = Vec::with_capacity(CASCADE_COUNT);
        for _ in 0..CASCADE_COUNT {
            let buffer = device.create_buffer(&wgpu::BufferDescriptor {
                label: Some("oncraft-terrain-shadow-pass-uniform"),
                size: std::mem::size_of::<TerrainShadowPassUniform>() as u64,
                usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
                mapped_at_creation: false,
            });
            queue.write_buffer(
                &buffer,
                0,
                bytemuck::bytes_of(&TerrainShadowPassUniform {
                    view_proj: Mat4::IDENTITY.to_cols_array_2d(),
                }),
            );
            let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
                label: Some("oncraft-terrain-shadow-pass-bg"),
                layout: &pass_layout,
                entries: &[wgpu::BindGroupEntry {
                    binding: 0,
                    resource: buffer.as_entire_binding(),
                }],
            });
            pass_uniforms.push(buffer);
            pass_bind_groups.push(bind_group);
        }

        Self {
            settings,
            _texture: texture,
            _view: view,
            layer_views,
            uniform,
            bind_group,
            pass_uniforms,
            pass_bind_groups,
            pipeline,
            vegetation_pipeline,
        }
    }

    fn write(&self, queue: &wgpu::Queue, camera: &TerrainShadowCamera, csm: &CsmFrame) {
        queue.write_buffer(
            &self.uniform,
            0,
            bytemuck::bytes_of(&TerrainShadowUniform::new(camera, csm)),
        );
        for (cascade, buffer) in self.pass_uniforms.iter().enumerate() {
            let uniform = TerrainShadowPassUniform {
                view_proj: csm.light_view_proj[cascade].to_cols_array_2d(),
            };
            queue.write_buffer(buffer, 0, bytemuck::bytes_of(&uniform));
        }
    }

    fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        cascade_count: u32,
        draws: &[TerrainDraw],
        cache: &BTreeMap<TerrainCacheKey, GpuTerrainMesh>,
        instance_buffer: &wgpu::Buffer,
        vegetation: &VegetationRenderer,
    ) {
        let cascades = (cascade_count as usize).min(CASCADE_COUNT);
        for cascade in 0..cascades {
            let (Some(layer_view), Some(bind_group)) = (
                self.layer_views.get(cascade),
                self.pass_bind_groups.get(cascade),
            ) else {
                continue;
            };
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("oncraft-terrain-shadow"),
                color_attachments: &[],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: layer_view,
                    depth_ops: Some(wgpu::Operations {
                        load: wgpu::LoadOp::Clear(1.0),
                        store: wgpu::StoreOp::Store,
                    }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
            pass.set_pipeline(&self.pipeline);
            pass.set_bind_group(0, bind_group, &[]);
            pass.set_vertex_buffer(1, instance_buffer.slice(..));
            for (index, draw) in draws.iter().enumerate() {
                let Some(mesh) = cache.get(&draw.key) else {
                    continue;
                };
                pass.set_vertex_buffer(0, mesh.vertices.slice(..));
                pass.set_index_buffer(mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
                let instance = index as u32;
                pass.draw_indexed(0..draw.index_count, 0, instance..instance + 1);
            }
            // Vegetation casters after the terrain into the same cleared layer.
            // The alpha-tested fragment stage discards transparent texels; the
            // instance buffer is the colour-pass buffer (same layout, same wind
            // and LOD packing), so nothing is uploaded twice.
            if vegetation.active() && vegetation.caster_count() > 0 {
                pass.set_pipeline(&self.vegetation_pipeline);
                pass.set_bind_group(0, vegetation.bind_group(), &[]);
                pass.set_bind_group(1, bind_group, &[]);
                pass.set_vertex_buffer(0, vegetation.vertex_buffer().slice(..));
                pass.set_vertex_buffer(1, vegetation.instance_buffer().slice(..));
                pass.set_index_buffer(
                    vegetation.index_buffer().slice(..),
                    wgpu::IndexFormat::Uint16,
                );
                pass.draw_indexed(
                    0..crate::vegetation::VEGETATION_INDEX_COUNT as u32,
                    0,
                    0..vegetation.caster_count() as u32,
                );
            }
        }
    }
}

/// Depth-only pipelines that draw terrain chunks and alpha-tested vegetation
/// cards into the shared PBR shadow map.
///
/// The pipelines reuse the existing terrain/vegetation vertex layouts and
/// shaders but take the shared map's per-cascade bind group layout, so a bind
/// group created by [`crate::shadow::ShadowRenderer`] is valid for them without
/// a second map, sampler or light. They are built on the first shared frame
/// and never allocate a depth texture.
struct TerrainSharedCasters {
    pipeline: wgpu::RenderPipeline,
    vegetation_pipeline: wgpu::RenderPipeline,
}

/// Group-1 binding for the terrain/vegetation colour shaders in shared mode.
///
/// The uniform carries the same [`CsmFrame`] matrices the PBR path uses; the
/// texture view and comparison sampler point at the PBR shadow map. Only the
/// 304-byte uniform is terrain-specific, so there is no second cascade set or
/// map allocation.
struct TerrainSharedShadow {
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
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

/// Flat `1x1x4` tangent-space normal array used whenever a frame has no
/// [`TerrainNormalMaps`]. `(128, 128, 255, 255)` decodes to an approximately
/// `+Z` normal, so a sample never introduces a visible perturbation. The array
/// exists only to keep group 0 valid and the pipeline layout independent of the
/// normal-map toggle.
fn create_flat_terrain_normals(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
) -> (wgpu::Texture, wgpu::TextureView) {
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-terrain-normal-flat"),
        size: wgpu::Extent3d {
            width: 1,
            height: 1,
            depth_or_array_layers: TERRAIN_NORMAL_LAYERS as u32,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        // Linear data, not sRGB: the shader decodes `0.5 + 0.5 * n` itself.
        format: wgpu::TextureFormat::Rgba8Unorm,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    let flat = [128u8, 128, 255, 255].repeat(TERRAIN_NORMAL_LAYERS);
    queue.write_texture(
        wgpu::TexelCopyTextureInfo {
            texture: &texture,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        &flat,
        wgpu::TexelCopyBufferLayout {
            offset: 0,
            bytes_per_row: Some(4),
            rows_per_image: Some(1),
        },
        wgpu::Extent3d {
            width: 1,
            height: 1,
            depth_or_array_layers: TERRAIN_NORMAL_LAYERS as u32,
        },
    );
    let view = texture.create_view(&wgpu::TextureViewDescriptor {
        label: Some("oncraft-terrain-normal-flat-view"),
        dimension: Some(wgpu::TextureViewDimension::D2Array),
        ..Default::default()
    });
    (texture, view)
}

/// Cached group-0 material. Albedo and normal maps have independent ids; the
/// bind group is rebuilt when either changes, while the upload counters track
/// the two arrays separately.
struct GpuTerrainTextures {
    albedo_id: Option<u64>,
    normal_id: Option<u64>,
    _albedo_texture: Option<wgpu::Texture>,
    _albedo_view: Option<wgpu::TextureView>,
    _normal_texture: Option<wgpu::Texture>,
    _normal_view: Option<wgpu::TextureView>,
    bind_group: wgpu::BindGroup,
}

fn upload_terrain_textures(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    textures: &TerrainTextures,
) -> (wgpu::Texture, wgpu::TextureView) {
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
    (texture, view)
}

fn upload_terrain_normals(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    normals: &TerrainNormalMaps,
) -> (wgpu::Texture, wgpu::TextureView) {
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-terrain-normals"),
        size: wgpu::Extent3d {
            width: normals.width(),
            height: normals.height(),
            depth_or_array_layers: TERRAIN_NORMAL_LAYERS as u32,
        },
        mip_level_count: normals.mip_level_count().max(1),
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        // Tangent-space data is linear; do not apply the sRGB transfer function.
        format: wgpu::TextureFormat::Rgba8Unorm,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    for (level, mip) in normals.mips().iter().enumerate() {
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
        label: Some("oncraft-terrain-normals-view"),
        dimension: Some(wgpu::TextureViewDimension::D2Array),
        ..Default::default()
    });
    (texture, view)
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
    /// Flat normal array bound whenever a frame has no [`TerrainNormalMaps`].
    _fallback_normal_texture: wgpu::Texture,
    _fallback_normal_view: wgpu::TextureView,
    /// One cached group-0 material set. Rebuilt when the albedo or normal id
    /// changes.
    active_textures: Option<GpuTerrainTextures>,
    /// `true` when the last prepared frame selects the textured shader branch.
    textures_bound: bool,
    texture_uploads: u64,
    /// `true` when the last prepared frame samples detail normals.
    normals_bound: bool,
    normal_map_uploads: u64,
    /// Group-1 layout: shadow uniform, depth array, comparison sampler.
    terrain_shadow_bgl: wgpu::BindGroupLayout,
    terrain_shadow_sampler: wgpu::Sampler,
    /// Group-1 bind used whenever no shadow map is active.
    fallback_shadow_bind_group: wgpu::BindGroup,
    _fallback_shadow_uniform: wgpu::Buffer,
    _fallback_shadow_texture: wgpu::Texture,
    _fallback_shadow_view: wgpu::TextureView,
    /// Group-2 atmosphere uniform. Always bound; `params.w = 0` selects the
    /// original fragment arithmetic.
    atmosphere_uniform: wgpu::Buffer,
    atmosphere_bind_group: wgpu::BindGroup,
    /// Group-3 IBL: layout, sampler and the currently bound bake. The fallback
    /// is a zero SH uniform plus a 1x1x6 zero cubemap, so the group is always
    /// complete even when no frame opts in.
    terrain_ibl_bgl: wgpu::BindGroupLayout,
    terrain_ibl_sampler: wgpu::Sampler,
    ibl: IblGpu,
    ibl_uploads: u64,
    /// Lazily allocated by the first shadowed non-empty frame.
    shadow: Option<TerrainShadowGpu>,
    /// Cascades prepared for the current frame; disabled when shadows are off.
    shadow_csm: CsmFrame,
    shadow_map_allocations: u64,
    /// Shared PBR/terrain/vegetation CSM pipelines and group-1 binding. Built
    /// only when the renderer supplies a shared custom-frame map; the default
    /// path and terrain-only scenes keep `shadow`/its own map.
    shared_casters: Option<TerrainSharedCasters>,
    shared_shadow: Option<TerrainSharedShadow>,
    shared_shadow_active: bool,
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
    /// Instanced grass. Always constructed, but prepares/draws nothing unless
    /// the terrain frame opts in with a non-empty instance list.
    vegetation: VegetationRenderer,
    /// Opt-in water plane. Always constructed (pipeline validated), but
    /// prepares/draws nothing unless the terrain frame opts in.
    water: WaterRenderer,
}

impl TerrainRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
        vegetation_gpu_support: VegetationGpuSupport,
        hiz_layout: Option<&wgpu::BindGroupLayout>,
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
                entries: &terrain_frame_bind_group_layout_entries(),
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
        let (fallback_normal_texture, fallback_normal_view) =
            create_flat_terrain_normals(device, queue);
        let fallback_bind_group = create_terrain_bind_group(
            device,
            &texture_bind_group_layout,
            &frame_uniform,
            &fallback_view,
            &texture_sampler,
            &fallback_normal_view,
            &texture_sampler,
        );
        // Group 1 is always present in the layout. Without a shadowed frame it
        // binds a 1x1x1 depth array with cascade count 0, so shader visibility
        // is 1 and the old arithmetic is unchanged.
        let terrain_shadow_bgl =
            device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: Some("oncraft-terrain-shadow-bgl"),
                entries: &terrain_shadow_bind_group_layout_entries(),
            });
        let terrain_shadow_sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-terrain-shadow-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Nearest,
            min_filter: wgpu::FilterMode::Nearest,
            mipmap_filter: wgpu::MipmapFilterMode::Nearest,
            compare: Some(wgpu::CompareFunction::LessEqual),
            ..Default::default()
        });
        let (
            fallback_shadow_texture,
            fallback_shadow_view,
            fallback_shadow_uniform,
            fallback_shadow_bind_group,
        ) = create_fallback_terrain_shadow(
            device,
            queue,
            &terrain_shadow_bgl,
            &terrain_shadow_sampler,
        );
        // Group 2 is the opt-in atmosphere uniform. Binding it unconditionally
        // keeps the pipeline layout independent of the toggle; the disabled
        // uniform makes the fog branch return the old colour.
        let atmosphere_bgl = atmosphere_bind_group_layout(device);
        let atmosphere_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-terrain-atmosphere-uniform"),
            size: std::mem::size_of::<AtmosphereUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(
            &atmosphere_uniform,
            0,
            bytemuck::bytes_of(&AtmosphereUniform::disabled()),
        );
        let atmosphere_bind_group =
            create_atmosphere_bg(device, &atmosphere_bgl, &atmosphere_uniform);
        // Group 3 is the same IBL block PBR uses. A zero fallback keeps the
        // pipeline layout independent of the opt-in flag.
        let terrain_ibl_bgl = create_ibl_bind_group_layout(device, "oncraft-terrain-ibl-bgl");
        let terrain_ibl_sampler = create_ibl_sampler(device, "oncraft-terrain-ibl-sampler");
        let ibl = IblGpu::fallback(device, queue, &terrain_ibl_bgl, &terrain_ibl_sampler);
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-terrain-layout"),
            bind_group_layouts: &[
                Some(&texture_bind_group_layout),
                Some(&terrain_shadow_bgl),
                Some(&atmosphere_bgl),
                Some(&terrain_ibl_bgl),
            ],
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
        let vegetation = VegetationRenderer::new(
            device,
            queue,
            color_format,
            hdr_color_format,
            &terrain_shadow_bgl,
            vegetation_gpu_support,
            hiz_layout,
        );
        let water = WaterRenderer::new(device, queue, color_format, hdr_color_format);

        Self {
            frame_uniform,
            texture_bind_group_layout,
            texture_sampler,
            fallback_bind_group,
            _fallback_texture: fallback_texture,
            _fallback_view: fallback_view,
            _fallback_normal_texture: fallback_normal_texture,
            _fallback_normal_view: fallback_normal_view,
            active_textures: None,
            textures_bound: false,
            texture_uploads: 0,
            normals_bound: false,
            normal_map_uploads: 0,
            terrain_shadow_bgl,
            terrain_shadow_sampler,
            fallback_shadow_bind_group,
            _fallback_shadow_uniform: fallback_shadow_uniform,
            _fallback_shadow_texture: fallback_shadow_texture,
            _fallback_shadow_view: fallback_shadow_view,
            atmosphere_uniform,
            atmosphere_bind_group,
            terrain_ibl_bgl,
            terrain_ibl_sampler,
            ibl,
            ibl_uploads: 0,
            shadow: None,
            shadow_csm: CsmFrame::default(),
            shadow_map_allocations: 0,
            shared_casters: None,
            shared_shadow: None,
            shared_shadow_active: false,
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
            vegetation,
            water,
        }
    }

    /// Forget selected draws but keep the GPU mesh cache and LOD history for
    /// reuse next frame.
    pub(crate) fn clear(&mut self) {
        self.draws.clear();
        self.shadow_csm = CsmFrame::default();
        self.shared_shadow_active = false;
        self.vegetation.clear();
        self.water.clear();
    }

    /// Forget selected draws, cached meshes and remembered LODs.
    pub(crate) fn clear_cache(&mut self) {
        self.draws.clear();
        self.cache.clear();
        self.lod_state.clear();
        self.shadow_csm = CsmFrame::default();
        self.shared_shadow_active = false;
        self.vegetation.clear();
        self.vegetation.clear_placement_cache();
        self.water.clear();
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

    /// Instances uploaded for the last prepared frame; `0` means no vegetation
    /// pass was encoded.
    pub(crate) fn vegetation_instances(&self) -> usize {
        self.vegetation.instance_count()
    }

    /// Whether the last prepared frame will encode a vegetation pass.
    pub(crate) fn vegetation_active(&self) -> bool {
        self.vegetation.active()
    }

    /// Nearest-first vegetation instances that cast into the shared terrain CSM.
    pub(crate) fn vegetation_casters(&self) -> usize {
        self.vegetation.caster_count()
    }

    /// Per-cascade vegetation caster counters for the shared CSM.
    pub(crate) fn vegetation_shadow_cascade_stats(
        &self,
    ) -> [crate::shadow::ShadowCasterCounts; crate::shadow::CASCADE_COUNT] {
        self.vegetation.shadow_cascade_stats()
    }

    /// Number of resident near-field grid rebuilds since renderer creation.
    pub(crate) fn vegetation_cache_rebuilds(&self) -> u64 {
        self.vegetation.near_cache_rebuilds()
    }

    /// Number of rows currently resident in the near-field cell cache.
    pub(crate) fn vegetation_cache_cells(&self) -> usize {
        self.vegetation.near_cache_cells()
    }

    /// Frustum-culling and LOD counters for the last prepared vegetation list.
    pub(crate) fn vegetation_culling_stats(&self) -> crate::culling::CullingStats {
        self.vegetation.culling_stats()
    }

    /// Diagnostics for the opt-in GPU vegetation cull.
    pub(crate) fn vegetation_gpu_culling_stats(&self) -> VegetationGpuCullingStats {
        self.vegetation.gpu_culling_stats()
    }

    /// Debug/acceptance readback of the GPU-written indirect arguments and the
    /// compact visible prefix. Never used by the render path.
    pub(crate) fn read_vegetation_gpu_visible(
        &self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
    ) -> Option<(Vec<VegetationInstance>, [u32; 5])> {
        self.vegetation.read_gpu_visible(device, queue)
    }

    /// Whether the last prepared frame will encode a water pass.
    pub(crate) fn water_active(&self) -> bool {
        self.water.active()
    }

    /// Vertices uploaded for the last prepared water grid; `0` means no water
    /// pass.
    pub(crate) fn water_vertices(&self) -> usize {
        self.water.vertex_count()
    }

    /// Triangle indices for the last prepared water grid.
    pub(crate) fn water_indices(&self) -> u32 {
        self.water.index_count()
    }

    /// Quads per side of the last prepared water grid; `0` when inactive.
    pub(crate) fn water_grid_quads(&self) -> u32 {
        self.water.grid_quads()
    }

    /// Whether the last prepared water frame resolved scene colour for SSR.
    pub(crate) fn water_scene_resolve_active(&self) -> bool {
        self.water.resolve_active()
    }

    /// Size of the resolved scene-colour target in pixels; `[0, 0]` before the
    /// first SSR-capable water frame.
    pub(crate) fn water_scene_resolve_size(&self) -> [u32; 2] {
        self.water.resolve_size()
    }

    /// Forget the water group-1 depth binding after the renderer replaced its
    /// depth texture. The next prepared frame rebinds the new view.
    pub(crate) fn invalidate_water_depth_binding(&mut self) {
        self.water.invalidate_depth_binding();
    }

    /// Number of GPU terrain texture arrays uploaded since renderer creation.
    pub(crate) fn texture_uploads(&self) -> u64 {
        self.texture_uploads
    }

    /// Cached texture id, even while the current frame is untextured.
    pub(crate) fn active_texture_id(&self) -> Option<u64> {
        self.active_textures
            .as_ref()
            .and_then(|textures| textures.albedo_id)
    }

    /// Whether the last prepared frame sampled terrain textures.
    pub(crate) fn textures_bound(&self) -> bool {
        self.textures_bound
    }

    /// Number of GPU terrain normal-map arrays uploaded since creation.
    pub(crate) fn normal_map_uploads(&self) -> u64 {
        self.normal_map_uploads
    }

    /// Cached normal-map id, even while the current frame has no detail
    /// normals.
    pub(crate) fn active_normal_map_id(&self) -> Option<u64> {
        self.active_textures
            .as_ref()
            .and_then(|textures| textures.normal_id)
    }

    /// Whether the last prepared frame sampled detail normal maps.
    pub(crate) fn normal_maps_bound(&self) -> bool {
        self.normals_bound
    }

    /// Active terrain shadow cascades for the last prepared frame; `0` means
    /// the colour pass binds the fallback group and no shadow pass runs.
    pub(crate) fn shadow_cascades(&self) -> u32 {
        self.shadow_csm.cascade_count
    }

    /// Whether a full terrain shadow map has been allocated. A renderer that
    /// never enables shadows keeps this `false`; the tiny group-1 fallback is
    /// not counted.
    pub(crate) fn shadow_map_allocated(&self) -> bool {
        self.shadow.is_some()
    }

    /// Number of full shadow-map allocations since creation. Settings changes
    /// can increase it; a stable settings value allocates once.
    pub(crate) fn shadow_map_allocations(&self) -> u64 {
        self.shadow_map_allocations
    }

    /// Number of IBL bakes uploaded for the terrain PBR path since creation.
    /// A stable [`IblSettings`] value uploads once; toggling IBL off restores
    /// the zero fallback without counting an upload.
    pub(crate) fn ibl_uploads(&self) -> u64 {
        self.ibl_uploads
    }

    /// Whether group 3 currently binds an enabled IBL bake (not the fallback).
    pub(crate) fn ibl_active(&self) -> bool {
        self.ibl.is_active()
    }

    /// Select chunks, upload new meshes and write the frame uniform. Existing
    /// meshes are reused by `(chunk, lod)` key. Called before encoding.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        frame: &TerrainFrame<'_>,
        elapsed_seconds: f32,
        depth_view: &wgpu::TextureView,
        scene_color: Option<WaterSceneColor<'_>>,
        shared_shadows: bool,
        view_proj_override: Option<Mat4>,
        hiz_bind_group: Option<&wgpu::BindGroup>,
    ) -> Result<(), TerrainRenderError> {
        frame.validate()?;
        // Group 2 is always bound. A frame without atmosphere writes the
        // disabled uniform, so the shader keeps the original arithmetic.
        let atmosphere_uniform = frame
            .atmosphere_frame()
            .map(|mut atmosphere| {
                if let Some(view_proj) = view_proj_override {
                    atmosphere.view_proj = view_proj;
                }
                AtmosphereUniform::new(&atmosphere)
            })
            .unwrap_or_else(AtmosphereUniform::disabled);
        queue.write_buffer(
            &self.atmosphere_uniform,
            0,
            bytemuck::bytes_of(&atmosphere_uniform),
        );
        // Any early return leaves the shadow path disabled for this frame, so
        // no shadow pass is encoded for empty frames or frames without draws.
        self.shadow_csm = CsmFrame::default();
        self.shared_shadow_active = false;
        if frame.is_empty() {
            self.draws.clear();
            self.vegetation.clear();
            self.water.clear();
            return Ok(());
        }

        let plans = self.lod_state.plan(frame);
        if plans.is_empty() {
            self.draws.clear();
            self.vegetation.clear();
            self.water.clear();
            return Ok(());
        }

        // Vegetation uses exactly the selected chunk/LOD list above. It is
        // prepared before the terrain mesh loop so both paths share one plan,
        // and it never opens a pass when no settings/instances exist.
        self.vegetation.prepare(
            device,
            queue,
            frame,
            &plans,
            elapsed_seconds,
            view_proj_override,
            hiz_bind_group,
        );

        // Water reuses the same camera/light/atmosphere and the selected
        // non-empty frame. It is independent of the chunk draw list; the
        // non-empty gate above keeps empty terrain frames pixel-identical.
        self.water.prepare(
            device,
            queue,
            frame,
            elapsed_seconds,
            WaterFrameInputs {
                depth_view,
                scene_color,
                view_proj_override,
            },
        );

        // Group 3 is always bound. IBL is consumed only by the PBR lighting
        // branch; attaching a bake without the flag restores the zero fallback.
        let ibl = if frame.pbr_lighting {
            frame.ibl.as_ref()
        } else {
            None
        };
        if matches!(
            sync_ibl_gpu(
                &mut self.ibl,
                device,
                queue,
                &self.terrain_ibl_bgl,
                &self.terrain_ibl_sampler,
                ibl,
            ),
            IblGpuUpdate::Uploaded
        ) {
            self.ibl_uploads = self.ibl_uploads.saturating_add(1);
        }

        // The group-0 material cache is keyed by the caller-provided albedo
        // and normal ids; the same ids reuse the bind group even across frames
        // where one of the two is absent. Untextured and normal-map-free frames
        // bind the white/flat fallbacks and keep the original arithmetic.
        self.textures_bound = frame.textures.is_some();
        self.normals_bound = frame.normal_maps.is_some();
        if frame.textures.is_some() || frame.normal_maps.is_some() {
            self.ensure_textures(device, queue, frame.textures, frame.normal_maps);
        }

        queue.write_buffer(
            &self.frame_uniform,
            0,
            bytemuck::bytes_of(&TerrainFrameUniform::with_view_proj(
                frame,
                view_proj_override,
            )),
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

        // Cascades are recomputed from the camera-relative frame only when the
        // caller opted in. `shadow_csm_frame` returns None for invalid camera
        // inputs, so an enabled-but-unusable frame allocates nothing and keeps
        // the fallback group bound. A shared custom-frame scene already owns
        // the single PBR map, so it never allocates a terrain map here.
        if !shared_shadows {
            if let Some(settings) = frame.shadows {
                let settings = settings.sanitized();
                if let Some(csm) = frame.shadow_csm_frame() {
                    self.ensure_shadow_resources(device, queue, settings);
                    if let Some(shadow) = &self.shadow {
                        shadow.write(queue, &frame.shadow_camera, &csm);
                        self.shadow_csm = csm;
                    }
                }
            }
        }

        self.evict();
        Ok(())
    }

    /// Allocate (or rebuild after a settings change) the full terrain shadow
    /// map. Called only for a non-empty frame with at least one valid cascade.
    fn ensure_shadow_resources(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        settings: CsmSettings,
    ) {
        if self
            .shadow
            .as_ref()
            .is_some_and(|shadow| shadow.settings == settings)
        {
            return;
        }
        self.shadow = Some(TerrainShadowGpu::new(
            device,
            queue,
            &self.terrain_shadow_bgl,
            &self.terrain_shadow_sampler,
            self.vegetation.bind_group_layout(),
            settings,
        ));
        self.shadow_map_allocations = self.shadow_map_allocations.saturating_add(1);
    }

    /// Bind terrain and vegetation to the single shared PBR shadow map.
    ///
    /// The renderer computes one [`CsmFrame`] from the shared `CameraFrame` and
    /// passes it here. This method only writes the terrain-specific group-1
    /// uniform (the same matrices) and creates the two depth pipelines that let
    /// terrain chunks and alpha-tested cards draw into the PBR map's layers.
    /// It never creates a depth texture and never increments the terrain
    /// shadow-map allocation counter.
    pub(crate) fn prepare_shared_shadow(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        shadow: &crate::shadow::ShadowRenderer,
        csm: &CsmFrame,
        forward: Vec3,
    ) {
        if self.shared_casters.is_none() {
            let caster_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: Some("oncraft-terrain-shared-shadow-caster-layout"),
                bind_group_layouts: &[Some(shadow.pass_bind_group_layout())],
                immediate_size: 0,
            });
            let pipeline = create_terrain_shadow_pipeline(device, &caster_layout);
            let vegetation_layout =
                device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                    label: Some("oncraft-vegetation-shared-shadow-caster-layout"),
                    bind_group_layouts: &[
                        Some(self.vegetation.bind_group_layout()),
                        Some(shadow.pass_bind_group_layout()),
                    ],
                    immediate_size: 0,
                });
            let vegetation_pipeline = create_vegetation_shadow_pipeline(device, &vegetation_layout);
            self.shared_casters = Some(TerrainSharedCasters {
                pipeline,
                vegetation_pipeline,
            });
        }

        if self.shared_shadow.is_none() {
            let uniform = device.create_buffer(&wgpu::BufferDescriptor {
                label: Some("oncraft-terrain-shared-shadow-uniform"),
                size: std::mem::size_of::<TerrainShadowUniform>() as u64,
                usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
                mapped_at_creation: false,
            });
            queue.write_buffer(
                &uniform,
                0,
                bytemuck::bytes_of(&TerrainShadowUniform::default()),
            );
            let bind_group = create_terrain_shadow_bind_group(
                device,
                &self.terrain_shadow_bgl,
                &uniform,
                shadow.view(),
                shadow.sampler(),
            );
            self.shared_shadow = Some(TerrainSharedShadow {
                uniform,
                bind_group,
            });
        }

        if let Some(shared) = &self.shared_shadow {
            queue.write_buffer(
                &shared.uniform,
                0,
                bytemuck::bytes_of(&TerrainShadowUniform::from_forward(forward, csm)),
            );
        }
        // Per-cascade vegetation caster selection. Terrain chunks stay on the
        // selected LOD list and are intentionally not re-culled.
        self.vegetation.prepare_shared_casters(device, queue, csm);
        self.shadow_csm = *csm;
        self.shared_shadow_active = true;
    }

    /// Group-1 bind group for the terrain and vegetation colour passes.
    /// Shared mode takes precedence; otherwise the own terrain map or the
    /// `1x1x1` fallback is used, so the layout is always complete.
    fn shadow_bind_group(&self) -> &wgpu::BindGroup {
        if self.shared_shadow_active {
            if let Some(shared) = &self.shared_shadow {
                return &shared.bind_group;
            }
        }
        if self.shadow_csm.is_enabled() {
            if let Some(shadow) = &self.shadow {
                return &shadow.bind_group;
            }
        }
        &self.fallback_shadow_bind_group
    }

    /// Draw terrain chunks, then the nearest-first alpha-tested vegetation
    /// cards, into an already-open shared cascade pass.
    ///
    /// The renderer calls this after the PBR cube/sphere batches, which keeps
    /// the documented `pbr → terrain → vegetation` order in every layer. The
    /// pass already has group 0 bound to the cascade light matrix; vegetation
    /// rebinds group 0/1 for its own pipeline layout and is the last caster.
    pub(crate) fn encode_shared_casters_into(
        &self,
        pass: &mut wgpu::RenderPass<'_>,
        cascade: usize,
        shadow: &crate::shadow::ShadowRenderer,
    ) {
        let Some(casters) = &self.shared_casters else {
            return;
        };
        if !self.draws.is_empty() {
            pass.set_pipeline(&casters.pipeline);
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
        if self.vegetation.active() && self.vegetation.caster_count() > 0 {
            if let (Some(bind_group), Some((instances, count))) = (
                shadow.cascade_bind_group(cascade),
                self.vegetation.shadow_caster_instance_buffer(cascade),
            ) {
                if count > 0 {
                    pass.set_pipeline(&casters.vegetation_pipeline);
                    pass.set_bind_group(0, self.vegetation.bind_group(), &[]);
                    pass.set_bind_group(1, bind_group, &[]);
                    pass.set_vertex_buffer(0, self.vegetation.vertex_buffer().slice(..));
                    pass.set_vertex_buffer(1, instances.slice(..));
                    pass.set_index_buffer(
                        self.vegetation.index_buffer().slice(..),
                        wgpu::IndexFormat::Uint16,
                    );
                    pass.draw_indexed(
                        0..crate::vegetation::VEGETATION_INDEX_COUNT as u32,
                        0,
                        0..count as u32,
                    );
                }
            }
        }
    }

    /// Rebuild the group-0 material when a requested albedo or normal id is
    /// new. Arrays absent from the current frame stay cached and bound (the
    /// shader flags keep them unused), matching the albedo cache behaviour
    /// from before detail normals existed.
    fn ensure_textures(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        albedo: Option<&TerrainTextures>,
        normals: Option<&TerrainNormalMaps>,
    ) {
        let mut previous = self.active_textures.take();
        let cached_albedo_id = previous.as_ref().and_then(|active| active.albedo_id);
        let cached_normal_id = previous.as_ref().and_then(|active| active.normal_id);
        let requested_albedo_id = albedo.map(TerrainTextures::id);
        let requested_normal_id = normals.map(TerrainNormalMaps::id);
        let albedo_changed = requested_albedo_id.is_some_and(|id| Some(id) != cached_albedo_id);
        let normal_changed = requested_normal_id.is_some_and(|id| Some(id) != cached_normal_id);
        if !albedo_changed && !normal_changed {
            self.active_textures = previous;
            return;
        }

        let (albedo_texture, albedo_view) = if albedo_changed {
            albedo
                .map(|textures| upload_terrain_textures(device, queue, textures))
                .map(|(texture, view)| {
                    self.texture_uploads = self.texture_uploads.saturating_add(1);
                    (Some(texture), Some(view))
                })
                .unwrap_or((None, None))
        } else {
            previous
                .as_mut()
                .map(|active| (active._albedo_texture.take(), active._albedo_view.take()))
                .unwrap_or((None, None))
        };
        let (normal_texture, normal_view) = if normal_changed {
            normals
                .map(|normals| upload_terrain_normals(device, queue, normals))
                .map(|(texture, view)| {
                    self.normal_map_uploads = self.normal_map_uploads.saturating_add(1);
                    (Some(texture), Some(view))
                })
                .unwrap_or((None, None))
        } else {
            previous
                .as_mut()
                .map(|active| (active._normal_texture.take(), active._normal_view.take()))
                .unwrap_or((None, None))
        };
        drop(previous);

        let albedo_id = requested_albedo_id.or(cached_albedo_id);
        let normal_id = requested_normal_id.or(cached_normal_id);
        let bind_group = create_terrain_bind_group(
            device,
            &self.texture_bind_group_layout,
            &self.frame_uniform,
            albedo_view.as_ref().unwrap_or(&self._fallback_view),
            &self.texture_sampler,
            normal_view.as_ref().unwrap_or(&self._fallback_normal_view),
            &self.texture_sampler,
        );
        self.active_textures = Some(GpuTerrainTextures {
            albedo_id,
            normal_id,
            _albedo_texture: albedo_texture,
            _albedo_view: albedo_view,
            _normal_texture: normal_texture,
            _normal_view: normal_view,
            bind_group,
        });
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
        scene_color: Option<WaterSceneColor<'_>>,
    ) {
        if self.draws.is_empty() {
            return;
        }
        // Self-shadow depth first: each active cascade layer is cleared and
        // filled with the selected chunk draws before the colour pass samples
        // the array. In shared mode the renderer already encoded PBR, terrain
        // and vegetation casters into the one map, so this path is skipped.
        if self.shadow_csm.is_enabled() && !self.shared_shadow_active {
            if let Some(shadow) = &self.shadow {
                shadow.encode(
                    encoder,
                    self.shadow_csm.cascade_count,
                    &self.draws,
                    &self.cache,
                    &self.instance_buffer,
                    &self.vegetation,
                );
            }
        }
        {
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
            let bind_group = if self.textures_bound || self.normals_bound {
                self.active_textures
                    .as_ref()
                    .map(|textures| &textures.bind_group)
                    .unwrap_or(&self.fallback_bind_group)
            } else {
                &self.fallback_bind_group
            };
            pass.set_bind_group(0, bind_group, &[]);
            // The shadow pipeline layout is static: a disabled frame binds the
            // 1x1x1 fallback so group 1 is always complete. A shared frame
            // binds the single PBR/terrain/vegetation map here.
            pass.set_bind_group(1, self.shadow_bind_group(), &[]);
            pass.set_bind_group(2, &self.atmosphere_bind_group, &[]);
            pass.set_bind_group(3, self.ibl.bind_group(), &[]);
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

        // Second pass inside the same `terrain` graph node. Color and depth are
        // loaded, not cleared, so vegetation is occluded by and composited over
        // the terrain. An empty list opens no pass at all. Group 1 is the same
        // CSM group the terrain colour pass sampled (or its fallback), so grass
        // receives both terrain and vegetation casters from one light/map.
        self.vegetation.encode(
            encoder,
            color_view,
            depth_view,
            hdr,
            self.shadow_bind_group(),
        );

        // Third pass inside the same `terrain` graph node: water after terrain
        // and vegetation. Colour and depth are loaded; alpha blending and
        // LessEqual testing composite the plane only where the shared depth
        // buffer has not already been covered by terrain or vegetation. No
        // depth is written, so water never occludes later opaque geometry.
        self.water
            .encode(encoder, color_view, depth_view, hdr, scene_color);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use glam::camera::rh::{proj::directx, view::look_at_mat4};
    use oncraft_client_core::{Heightmap, TerrainConfig, CAMERA_FOV_Y};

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
    fn terrain_shadow_uniform_matches_the_group_one_wgsl_layout() {
        assert_eq!(304, std::mem::size_of::<TerrainShadowUniform>());
        assert_eq!(16, std::mem::align_of::<TerrainShadowUniform>());
        assert_eq!(
            0,
            std::mem::offset_of!(TerrainShadowUniform, light_view_proj)
        );
        assert_eq!(
            256,
            std::mem::offset_of!(TerrainShadowUniform, cascade_splits)
        );
        assert_eq!(272, std::mem::offset_of!(TerrainShadowUniform, forward));
        assert_eq!(288, std::mem::offset_of!(TerrainShadowUniform, params));

        let terrain = test_terrain();
        let frame = test_frame(&terrain).with_shadows(CsmSettings::default());
        let csm = frame.shadow_csm_frame().expect("valid cascades");
        let uniform = TerrainShadowUniform::new(&frame.shadow_camera, &csm);
        assert_eq!(4.0, uniform.params[3]);
        assert_eq!(crate::shadow::DEFAULT_SHADOW_STRENGTH, uniform.params[2]);
        for (packed, matrix) in uniform.light_view_proj.iter().zip(csm.light_view_proj) {
            assert_eq!(matrix.to_cols_array_2d(), *packed);
        }
        assert_eq!(csm.splits, uniform.cascade_splits);
        let forward = Vec3::from_slice(&uniform.forward[..3]);
        assert!((forward.length() - 1.0).abs() < 1e-5);
        assert!(uniform
            .forward
            .iter()
            .chain(uniform.params.iter())
            .all(|value| value.is_finite()));
    }

    #[test]
    fn vegetation_shadow_caster_reuses_the_color_vertex_and_instance_layouts() {
        let source = include_str!("shaders/shadow_vegetation.wgsl");
        let buffers = crate::vegetation::vegetation_vertex_buffers();
        assert_eq!(
            crate::vegetation::VEGETATION_VERTEX_BYTES as u64,
            buffers[0].array_stride
        );
        assert_eq!(
            crate::vegetation::VEGETATION_INSTANCE_BYTES as u64,
            buffers[1].array_stride
        );
        assert_eq!(wgpu::VertexStepMode::Vertex, buffers[0].step_mode);
        assert_eq!(wgpu::VertexStepMode::Instance, buffers[1].step_mode);
        for attribute in buffers.iter().flat_map(|buffer| buffer.attributes.iter()) {
            assert!(
                source.contains(&format!("@location({})", attribute.shader_location)),
                "shadow_vegetation.wgsl must read shader location {}",
                attribute.shader_location
            );
        }
        // Alpha cutoff comes from the unchanged vegetation uniform, sampling
        // the same card with the same filtering sampler as the colour pass.
        assert!(source.contains("@group(0) @binding(1)"));
        assert!(source.contains("@group(0) @binding(2)"));
        assert!(source.contains("vegetation.params.w"));
        assert!(source.contains("discard"));
        assert!(source.contains("@group(1) @binding(0)"));
    }

    /// CPU mirror of `shadow_cascade` in `terrain.wgsl`/`vegetation.wgsl`.
    fn select_cascade(view_depth: f32, splits: &[f32; CASCADE_COUNT], count: u32) -> i32 {
        let count = count as i32;
        if count <= 0 {
            return -1;
        }
        let count = count as usize;
        if view_depth < 0.0 || view_depth > splits[count - 1] {
            return -1;
        }
        for (index, split) in splits.iter().take(count).enumerate() {
            if view_depth < *split {
                return index as i32;
            }
        }
        -1
    }

    #[test]
    fn vegetation_shadow_cascade_selection_matches_the_receiver_shader() {
        let splits = [10.0, 30.0, 60.0, 100.0];
        assert_eq!(-1, select_cascade(0.0, &splits, 0));
        assert_eq!(-1, select_cascade(-1.0, &splits, 4));
        assert_eq!(0, select_cascade(0.0, &splits, 4));
        assert_eq!(0, select_cascade(9.999, &splits, 4));
        assert_eq!(1, select_cascade(10.0, &splits, 4));
        assert_eq!(2, select_cascade(30.0, &splits, 4));
        assert_eq!(3, select_cascade(60.0, &splits, 4));
        assert_eq!(-1, select_cascade(100.0, &splits, 4));
        assert_eq!(-1, select_cascade(100.1, &splits, 4));
        // Unused splits only matter up to `cascade_count`.
        assert_eq!(1, select_cascade(20.0, &splits, 2));
        assert_eq!(-1, select_cascade(20.0, &splits, 0));

        let terrain = test_terrain();
        let frame = test_frame(&terrain).with_shadows(CsmSettings::default());
        let csm = frame.shadow_csm_frame().expect("valid cascades");
        let uniform = TerrainShadowUniform::new(&frame.shadow_camera, &csm);
        assert_eq!(4.0, uniform.params[3]);
        assert_eq!(crate::shadow::DEFAULT_SHADOW_STRENGTH, uniform.params[2]);
        assert_eq!(
            csm.splits, uniform.cascade_splits,
            "the receiver occupies the same split layout as the terrain shader"
        );
    }

    #[test]
    fn terrain_shadows_are_opt_in_and_zero_cascades_disable_them() {
        let terrain = test_terrain();
        let frame = test_frame(&terrain);
        assert!(frame.shadows.is_none());
        assert!(frame.shadow_csm_frame().is_none());

        let enabled = frame.clone().with_shadows(CsmSettings::default());
        assert_eq!(Some(CsmSettings::default()), enabled.shadows);
        assert_eq!(
            CASCADE_COUNT as u32,
            enabled.shadow_csm_frame().unwrap().cascade_count
        );

        let disabled = enabled.clone().without_shadows();
        assert!(disabled.shadows.is_none());
        assert!(disabled.shadow_csm_frame().is_none());

        let zero = frame.clone().with_shadows(CsmSettings {
            cascade_count: 0,
            ..CsmSettings::default()
        });
        assert!(zero.shadows.is_none(), "zero cascades disable shadows");
        assert!(zero.shadow_csm_frame().is_none());

        // Invalid scalar settings are sanitized, not passed to the GPU.
        let sanitized = frame.clone().with_shadows(CsmSettings {
            cascade_count: 9,
            resolution: 0,
            lambda: f32::NAN,
            depth_bias: -1.0,
            shadow_strength: f32::NAN,
        });
        assert_eq!(
            Some(CsmSettings {
                cascade_count: CASCADE_COUNT as u32,
                resolution: 16,
                lambda: crate::shadow::DEFAULT_SPLIT_LAMBDA,
                depth_bias: 0.0,
                shadow_strength: crate::shadow::DEFAULT_SHADOW_STRENGTH,
            }),
            sanitized.shadows
        );
    }

    #[test]
    fn atmosphere_is_opt_in_and_reuses_the_terrain_camera() {
        let terrain = test_terrain();
        let frame = test_frame(&terrain);
        assert!(frame.atmosphere.is_none());
        assert!(frame.atmosphere_frame().is_none());

        let settings = AtmosphereSettings {
            fog_density: 0.002,
            ..AtmosphereSettings::default()
        };
        let with_atmosphere = frame.clone().with_atmosphere(settings);
        assert_eq!(Some(settings.sanitized()), with_atmosphere.atmosphere);
        let payload = with_atmosphere
            .atmosphere_frame()
            .expect("atmosphere payload");
        assert_eq!(frame.view_proj, payload.view_proj);
        assert_eq!(frame.camera_origin, payload.camera_origin);
        assert_eq!(settings.sanitized(), payload.settings);

        // Public field writes are sanitized again when the payload is built.
        let unsanitized = TerrainFrame {
            atmosphere: Some(AtmosphereSettings {
                fog_density: f32::NAN,
                sun_direction: [0.0, 0.0, 0.0],
                ..AtmosphereSettings::default()
            }),
            ..frame.clone()
        };
        let payload = unsanitized.atmosphere_frame().unwrap();
        assert!(payload.settings.fog_density.is_finite());
        assert!((Vec3::from(payload.settings.sun_direction).length() - 1.0).abs() < 1e-5);

        let without = with_atmosphere.without_atmosphere();
        assert!(without.atmosphere.is_none());
        assert!(without.atmosphere_frame().is_none());
    }

    #[test]
    fn water_is_opt_in_and_reuses_the_terrain_camera_light_and_atmosphere() {
        let terrain = test_terrain();
        let frame = test_frame(&terrain);
        assert!(frame.water.is_none());
        assert!(frame.water_frame().is_none());

        let water = WaterSettings {
            enabled: true,
            water_level: 42.0,
            radius: 512.0,
            grid_quads: 4,
            ..WaterSettings::default()
        };
        let atmosphere = AtmosphereSettings {
            fog_density: 0.001,
            ..AtmosphereSettings::default()
        };
        let frame = frame.with_atmosphere(atmosphere).with_water(water);
        assert_eq!(Some(water.sanitized()), frame.water);

        let payload = frame.water_frame().expect("water payload");
        assert_eq!(frame.view_proj, payload.view_proj);
        assert_eq!(frame.camera_origin, payload.camera_origin);
        assert_eq!(water.sanitized(), payload.settings);
        let expected_direction = frame.light.unit_direction();
        assert_eq!(
            [
                expected_direction.x,
                expected_direction.y,
                expected_direction.z
            ],
            payload.light_direction
        );
        let sanitized_atmosphere = atmosphere.sanitized();
        assert_eq!(sanitized_atmosphere.zenith_color, payload.sky_zenith);
        assert_eq!(sanitized_atmosphere.horizon_color, payload.sky_horizon);
        assert_eq!(sanitized_atmosphere.fog_color, payload.fog_color);

        let without = frame.without_water();
        assert!(without.water.is_none());
        assert!(without.water_frame().is_none());

        // `enabled = false` keeps the value but builds no payload/pass.
        let disabled = test_frame(&terrain).with_water(WaterSettings {
            enabled: false,
            ..water
        });
        assert!(disabled.water.is_some());
        assert!(disabled.water_frame().is_none());
    }

    #[test]
    fn pbr_lighting_and_ibl_are_opt_in_and_sanitized() {
        let terrain = test_terrain();
        let frame = test_frame(&terrain);
        assert!(!frame.pbr_lighting, "the simplified path is the default");
        assert!(frame.ibl.is_none());
        assert_eq!(0.0, TerrainFrameUniform::new(&frame).light_direction[3]);

        let lit = frame.clone().with_pbr_lighting(true);
        assert!(lit.pbr_lighting);
        let packed = TerrainFrameUniform::new(&lit);
        assert_eq!(1.0, packed.light_direction[3]);
        assert!(
            packed.light_direction[..3]
                .iter()
                .all(|value| value.is_finite()),
            "the lighting flag must not disturb the light direction"
        );

        let settings = IblSettings {
            enabled: true,
            cubemap_size: 8,
            intensity: 0.75,
            ..IblSettings::default()
        };
        let with_ibl = lit.clone().with_ibl_settings(settings);
        let ibl = with_ibl.ibl.as_ref().expect("IBL bake");
        assert!(ibl.is_enabled());
        assert_eq!(settings.sanitized(), ibl.settings);
        assert_eq!(8, ibl.cubemap.size);

        let without = with_ibl.clone().without_ibl();
        assert!(without.ibl.is_none());
        assert!(without.pbr_lighting, "IBL removal keeps the lighting flag");

        // An explicitly disabled bake stays as data, but the shader takes the
        // constant-ambient branch because `params.z` is zero.
        let disabled = lit.clone().with_ibl_settings(IblSettings {
            enabled: false,
            cubemap_size: 8,
            ..IblSettings::default()
        });
        let bake = disabled.ibl.as_ref().expect("disabled bake is retained");
        assert!(!bake.is_enabled());
        assert_eq!(0.0, bake.uniform().params[2]);

        // Invalid settings are sanitized by the same builder PBR uses.
        let sanitized = lit.with_ibl_settings(IblSettings {
            enabled: true,
            sun_direction: [0.0, 0.0, 0.0],
            intensity: f32::NAN,
            cubemap_size: 200,
            ..IblSettings::default()
        });
        let bake = sanitized.ibl.as_ref().expect("sanitized bake");
        assert!((Vec3::from(bake.settings.sun_direction).length() - 1.0).abs() < 1e-5);
        assert!(bake.settings.intensity.is_finite());
        assert_eq!(crate::ibl::MAX_IBL_CUBEMAP_SIZE, bake.cubemap.size);
    }

    #[test]
    fn terrain_ibl_uniform_reuses_the_pbr_sh_packing_and_zero_fallback() {
        use crate::ibl::{sh_uniform_rows, IblUniform};

        assert_eq!(160, std::mem::size_of::<IblUniform>());
        assert_eq!(16, std::mem::align_of::<IblUniform>());
        assert_eq!(0, std::mem::offset_of!(IblUniform, sh));
        assert_eq!(144, std::mem::offset_of!(IblUniform, params));

        let settings = IblSettings {
            enabled: true,
            cubemap_size: 8,
            intensity: 0.75,
            ..IblSettings::default()
        };
        let ibl = Ibl::generate(settings);
        let uniform = ibl.uniform();
        assert_eq!(sh_uniform_rows(&ibl.sh), uniform.sh);
        assert_eq!([0.75, 3.0, 1.0, 0.0], uniform.params);
        assert!(uniform.sh.iter().flatten().all(|value| value.is_finite()));

        let fallback = IblUniform::disabled();
        assert_eq!(IblUniform::default(), fallback);
        assert_eq!([0.0; 4], fallback.params);
        assert!(fallback.sh.iter().flatten().all(|value| *value == 0.0));
    }

    #[test]
    fn group_three_is_the_shared_ibl_layout() {
        let entries = crate::ibl::ibl_bind_group_layout_entries();
        assert_eq!(3, entries.len());

        assert_eq!(0, entries[0].binding);
        assert_eq!(wgpu::ShaderStages::FRAGMENT, entries[0].visibility);
        assert!(matches!(
            entries[0].ty,
            wgpu::BindingType::Buffer {
                ty: wgpu::BufferBindingType::Uniform,
                has_dynamic_offset: false,
                ..
            }
        ));

        assert_eq!(1, entries[1].binding);
        assert_eq!(wgpu::ShaderStages::FRAGMENT, entries[1].visibility);
        assert!(matches!(
            entries[1].ty,
            wgpu::BindingType::Texture {
                sample_type: wgpu::TextureSampleType::Float { filterable: true },
                view_dimension: wgpu::TextureViewDimension::Cube,
                multisampled: false,
            }
        ));

        assert_eq!(2, entries[2].binding);
        assert_eq!(wgpu::ShaderStages::FRAGMENT, entries[2].visibility);
        assert!(matches!(
            entries[2].ty,
            wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering)
        ));
    }

    #[test]
    fn shared_shadow_uniform_reuses_one_camera_frame_csm() {
        let terrain = test_terrain();
        let eye = Vec3::new(15_616.0, 420.0, 512.0);
        let camera = CameraFrame::from_look_at(
            eye,
            eye + Vec3::new(0.0, -0.5, -10.0),
            CAMERA_FOV_Y,
            0.5,
            50_000.0,
            800.0,
            600.0,
        )
        .expect("valid camera frame");
        let frame = TerrainFrame::from_camera_frame(&terrain, &camera)
            .without_frustum()
            .with_shadows(CsmSettings::default());

        // Terrain's own preparation and the renderer's shared preparation must
        // derive the same cascade set from the one `CameraFrame`.
        let terrain_csm = frame.shadow_csm_frame().expect("terrain csm");
        let shared_csm = CsmFrame::compute(
            camera.render_eye(),
            camera.forward,
            frame.light.unit_direction(),
            camera.aspect,
            camera.near,
            camera.far,
            CsmSettings::default(),
        );
        assert_eq!(terrain_csm, shared_csm);

        let from_camera = TerrainShadowUniform::new(&frame.shadow_camera, &terrain_csm);
        let from_shared = TerrainShadowUniform::from_forward(camera.forward, &shared_csm);
        assert_eq!(from_camera, from_shared);
        assert_eq!(4.0, from_shared.params[3]);
        assert_eq!(camera.far, from_shared.cascade_splits[CASCADE_COUNT - 1]);
    }

    #[test]
    fn csm_integration_produces_finite_matrices_and_monotonic_splits() {
        let terrain = test_terrain();
        let projection = directx::perspective(CAMERA_FOV_Y, 4.0 / 3.0, CAMERA_NEAR, CAMERA_FAR);
        let view = look_at_mat4(Vec3::ZERO, Vec3::new(0.3, -0.4, 1.0), Vec3::Y);
        let frame = TerrainFrame::new(
            &terrain,
            [0.0, 0.0, 0.0],
            projection * view,
            LodCamera::new(Vec3::ZERO),
        )
        .without_frustum()
        .with_shadows(CsmSettings::default());

        let csm = frame.shadow_csm_frame().expect("enabled frame");
        assert_eq!(CASCADE_COUNT as u32, csm.cascade_count);
        assert!(csm.is_enabled());
        assert!(csm.light_view_proj.iter().all(|matrix| matrix.is_finite()));
        for pair in csm.splits.windows(2) {
            assert!(pair[1] >= pair[0], "splits must be monotonic");
        }
        assert_eq!(CAMERA_FAR, csm.splits[CASCADE_COUNT - 1]);
        assert!(csm.texel_uv > 0.0 && csm.texel_uv.is_finite());

        // The derived shadow camera follows the view direction.
        assert!(
            frame
                .shadow_camera
                .forward
                .dot(Vec3::new(0.3, -0.4, 1.0).normalize())
                > 0.999,
            "forward must come from the view-projection inverse"
        );
        assert!((frame.shadow_camera.aspect - 4.0 / 3.0).abs() < 1e-3);

        // An invalid forward disables the frame instead of returning NaNs.
        let mut invalid = frame.shadow_camera;
        invalid.forward = Vec3::NAN;
        let invalid = frame.with_shadow_camera(invalid);
        assert!(invalid.shadow_csm_frame().is_none());
    }

    #[test]
    fn shadow_camera_defaults_are_safe() {
        let camera = TerrainShadowCamera::default();
        assert_eq!(Vec3::NEG_Z, camera.forward);
        assert_eq!(16.0 / 9.0, camera.aspect);
        assert_eq!(CAMERA_NEAR, camera.near);
        assert_eq!(CAMERA_FAR, camera.far);

        let derived = TerrainShadowCamera::from_view_proj(Mat4::IDENTITY);
        assert!(derived.forward.is_finite());
        assert!(derived.aspect.is_finite() && derived.aspect >= 0.1);
        assert_eq!(CAMERA_NEAR, derived.near);
        assert_eq!(CAMERA_FAR, derived.far);
    }

    #[test]
    fn group_one_layout_keeps_group_zero_unchanged() {
        assert_eq!(3, terrain_shadow_bind_group_layout_entries().len());
        let entries = terrain_shadow_bind_group_layout_entries();
        assert_eq!(0, entries[0].binding);
        assert!(matches!(
            entries[0].ty,
            wgpu::BindingType::Buffer {
                ty: wgpu::BufferBindingType::Uniform,
                has_dynamic_offset: false,
                ..
            }
        ));
        assert_eq!(wgpu::ShaderStages::FRAGMENT, entries[0].visibility);

        assert_eq!(1, entries[1].binding);
        assert!(matches!(
            entries[1].ty,
            wgpu::BindingType::Texture {
                sample_type: wgpu::TextureSampleType::Depth,
                view_dimension: wgpu::TextureViewDimension::D2Array,
                multisampled: false,
            }
        ));

        assert_eq!(2, entries[2].binding);
        assert!(matches!(
            entries[2].ty,
            wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Comparison)
        ));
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
    fn normal_maps_are_opt_in_and_use_the_spare_uniform_lane() {
        let terrain = test_terrain();
        let normals = TerrainNormalMaps::default();
        let plain = test_frame(&terrain);
        assert!(plain.normal_maps.is_none());
        assert_eq!(0.0, TerrainFrameUniform::new(&plain).ambient[3]);
        assert_eq!(208, std::mem::size_of::<TerrainFrameUniform>());

        let with_normals = plain.clone().with_normal_maps(&normals);
        assert_eq!(Some(&normals), with_normals.normal_maps);
        let packed = TerrainFrameUniform::new(&with_normals);
        assert_eq!(1.0, packed.ambient[3]);
        assert_eq!(
            0.0, packed.params[3],
            "detail normals must not enable the albedo texture branch"
        );
        assert!(
            packed.ambient[..3].iter().all(|value| value.is_finite()),
            "the normal flag must not disturb ambient RGB"
        );
        assert_eq!(
            packed.light_direction[3],
            TerrainFrameUniform::new(&plain).light_direction[3],
            "the PBR flag is independent of detail normals"
        );

        let removed = with_normals.clone().without_normal_maps();
        assert!(removed.normal_maps.is_none());
        assert_eq!(0.0, TerrainFrameUniform::new(&removed).ambient[3]);

        // Albedo and normal maps are independent opt-ins.
        let textures = TerrainTextures::default();
        let both = plain
            .clone()
            .with_textures(&textures)
            .with_normal_maps(&normals);
        let packed = TerrainFrameUniform::new(&both);
        assert_eq!(1.0, packed.params[3]);
        assert_eq!(1.0, packed.ambient[3]);
        assert_eq!(
            0.0,
            TerrainFrameUniform::new(&plain.with_normal_maps(&normals)).params[3]
        );
    }

    #[test]
    fn group_zero_keeps_existing_bindings_and_adds_normals_after_them() {
        let entries = terrain_frame_bind_group_layout_entries();
        assert_eq!(5, entries.len());
        let bindings: Vec<u32> = entries.iter().map(|entry| entry.binding).collect();
        assert_eq!(vec![0, 1, 2, 3, 4], bindings);
        assert_eq!(wgpu::ShaderStages::VERTEX_FRAGMENT, entries[0].visibility);
        assert!(matches!(
            entries[0].ty,
            wgpu::BindingType::Buffer {
                ty: wgpu::BufferBindingType::Uniform,
                has_dynamic_offset: false,
                ..
            }
        ));
        for (index, entry) in entries.iter().enumerate().skip(1) {
            assert_eq!(wgpu::ShaderStages::FRAGMENT, entry.visibility);
            if index % 2 == 1 {
                assert!(matches!(
                    entry.ty,
                    wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2Array,
                        multisampled: false,
                    }
                ));
            } else {
                assert!(matches!(
                    entry.ty,
                    wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering)
                ));
            }
        }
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

    #[test]
    fn terrain_frame_derives_every_camera_field_from_a_shared_frame() {
        let terrain = test_terrain();
        let eye = Vec3::new(15_616.0, 420.0, 512.0);
        let target = eye + Vec3::new(0.0, -0.4, -10.0);
        let camera = oncraft_client_core::CameraFrame::from_look_at(
            eye,
            target,
            CAMERA_FOV_Y,
            0.5,
            50_000.0,
            800.0,
            600.0,
        )
        .expect("valid camera frame");

        let frame = TerrainFrame::from_camera_frame(&terrain, &camera);
        assert_eq!(camera.view_proj, frame.view_proj);
        assert_eq!(
            [f64::from(eye.x), f64::from(eye.y), f64::from(eye.z)],
            frame.camera_origin
        );
        assert_eq!(eye, frame.lod_camera.position);
        assert_eq!(camera.forward, frame.shadow_camera.forward);
        assert_eq!(camera.aspect, frame.shadow_camera.aspect);
        assert_eq!(camera.near, frame.shadow_camera.near);
        assert_eq!(camera.far, frame.shadow_camera.far);
        assert!(frame.validate().is_ok());

        // Retrofitting an existing frame keeps its content/options and only
        // replaces the camera fields.
        let retrofit = test_frame(&terrain)
            .with_max_chunks(7)
            .with_camera_frame(&camera);
        assert_eq!(camera.view_proj, retrofit.view_proj);
        assert_eq!(7, retrofit.max_chunks);
        assert_eq!(frame.camera_origin, retrofit.camera_origin);
    }
}
