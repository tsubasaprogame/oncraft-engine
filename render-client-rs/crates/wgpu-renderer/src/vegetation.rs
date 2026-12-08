//! Deterministic instanced grass tufts on top of the GPU terrain.
//!
//! The vegetation slice is deliberately small: one procedural tuft mesh (three
//! crossed quads), one instance per tuft and one instanced draw call for the
//! whole frame. There are no textures, normal maps, CSM samples, IBL samples or
//! GPU culling.
//!
//! ## Placement
//!
//! For every [`TerrainDrawPlan`] selected by the terrain LOD planner the CPU
//! tries `tufts_per_chunk` candidates. Candidate attributes come from
//! [`vegetation_hash`], a pure integer hash of `(chunk_x, chunk_z, lod, index)`.
//! There is no RNG state and no wall clock: the same terrain, draw list and
//! settings always produce the same instances.
//!
//! Each candidate samples the terrain with [`Terrain::sample_at`] and
//! [`Terrain::normal_at`]. Missing samples (outside the world) and slopes whose
//! normal is below [`VEGETATION_MIN_NORMAL_Y`] are rejected. The surviving
//! world position is converted to camera-relative metres with an `f64`
//! subtraction before the `f32` rounding, exactly like terrain vertices, so a
//! 16 km world does not lose centimetre precision. The budget
//! [`VegetationSettings::max_instances`] truncates the list deterministically
//! (plans arrive nearest-first, then chunk `z`/`x`).
//!
//! ## Geometry
//!
//! [`vegetation_mesh`] builds three quads at 0°, 60° and 120°. Each quad is a
//! tapered blade: full width at the ground, narrow at the tip, with a per-vertex
//! gradient in `uv.y` (`0` ground, `1` tip). Normals tilt only slightly away
//! from `+Y`, so crossed blades receive readable directional light from every
//! side without a second lighting model. The mesh has 12 vertices, 18 indices
//! and needs no culling; the vegetation pipeline uses `cull_mode: None`.
//!
//! ## GPU layout
//!
//! ```text
//! VegetationVertex: 32 bytes, align 16
//!   offset  0  position vec3<f32>   location 0
//!   offset 12  normal   vec3<f32>   location 1
//!   offset 24  uv       vec2<f32>   location 2  (x side, y gradient)
//!
//! VegetationInstance: 32 bytes, align 16
//!   offset  0  position  vec4<f32>  location 3  (xyz camera-relative, w phase)
//!   offset 16  transform vec4<f32>  location 4  (yaw, height, width, variation)
//! ```
//!
//! [`VegetationUniform`] is 208 bytes: a `mat4x4<f32>` followed by nine
//! `vec4` rows. It carries the same terrain camera, directional light and
//! atmosphere fog colour; there is no second camera or light.
//!
//! ## Draw order
//!
//! The renderer prepares the instances from the terrain draw list and encodes
//! them as a second pass **inside** the `terrain` graph node, after the terrain
//! colour pass. Both colour and depth use `LoadOp::Load`, so vegetation is
//! depth-tested against the terrain and an empty list opens no pass at all.

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3};

use oncraft_client_core::Terrain;

use crate::pbr::DirectionalLight;
use crate::renderer::DEPTH_FORMAT;
use crate::terrain_render::{camera_relative_position, TerrainDrawPlan, TerrainFrame};

/// Bytes per packed procedural vegetation vertex.
pub const VEGETATION_VERTEX_BYTES: usize = 32;

/// Bytes per vegetation instance.
pub const VEGETATION_INSTANCE_BYTES: usize = 32;

/// Vertices in one procedural tuft (three crossed quads, four vertices each).
pub const VEGETATION_VERTEX_COUNT: usize = 12;

/// Triangle indices in one procedural tuft (three quads, two triangles each).
pub const VEGETATION_INDEX_COUNT: usize = 18;

/// Default candidates per selected chunk.
pub const DEFAULT_VEGETATION_TUFTS_PER_CHUNK: u32 = 64;

/// Default total instance budget for one frame.
pub const DEFAULT_MAX_VEGETATION_INSTANCES: usize = 32_768;

/// Upper bound accepted by [`VegetationSettings::sanitized`] for
/// `tufts_per_chunk`.
pub const MAX_VEGETATION_TUFTS_PER_CHUNK: u32 = 4_096;

/// Upper bound accepted by [`VegetationSettings::sanitized`] for
/// `max_instances`.
pub const MAX_VEGETATION_INSTANCES: usize = 1_000_000;

/// Largest accepted tuft height/width in metres.
pub const MAX_VEGETATION_SIZE_METERS: f32 = 32.0;

/// Largest accepted wind amplitude multiplier.
pub const MAX_VEGETATION_WIND: f32 = 16.0;

/// Largest accepted linear colour channel.
pub const MAX_VEGETATION_COLOR: f32 = 16.0;

/// A terrain normal needs at least this `y` component for vegetation to grow.
/// This rejects cliffs and very steep hills without an extra slope texture.
pub const VEGETATION_MIN_NORMAL_Y: f32 = 0.72;

/// Default fog colour used when the frame has no atmosphere. When atmosphere
/// is present its `fog_color` is reused instead.
pub const DEFAULT_VEGETATION_FOG_COLOR: [f32; 3] = [0.62, 0.72, 0.82];

/// Deterministic vegetation parameters. `Copy` and free of runtime state.
///
/// [`Self::default`] is safely disabled: no frame draws vegetation until a
/// caller passes `enabled = true` (or uses [`TerrainFrame::with_vegetation`]).
/// [`Self::sanitized`] clamps every scalar, orders the min/max pairs and
/// replaces NaN/infinity with the documented defaults.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct VegetationSettings {
    /// Master switch. `false` opens no vegetation pass and keeps terrain pixels
    /// identical.
    pub enabled: bool,
    /// Candidates generated per selected chunk. LOD/height sampling may reject
    /// some of them.
    pub tufts_per_chunk: u32,
    /// Total instances allowed in one frame. Placed nearest-first.
    pub max_instances: usize,
    /// Minimum tuft height in metres.
    pub min_height: f32,
    /// Maximum tuft height in metres.
    pub max_height: f32,
    /// Minimum tuft width in metres.
    pub min_width: f32,
    /// Maximum tuft width in metres.
    pub max_width: f32,
    /// Instances closer than this camera distance are skipped.
    pub min_distance: f32,
    /// Instances farther than this camera distance are skipped.
    pub max_distance: f32,
    /// Wind sway amplitude multiplier. `0` disables motion.
    pub wind_strength: f32,
    /// Per-instance colour variation in `0..=1`.
    pub color_variation: f32,
    /// Exponential fog density in inverse metres.
    pub fog_density: f32,
    /// Exponential height falloff in inverse metres. `0` makes fog uniform.
    pub fog_height_falloff: f32,
    /// Linear RGB colour at the base of a blade.
    pub base_color: [f32; 3],
    /// Linear RGB colour at the tip of a blade.
    pub tip_color: [f32; 3],
}

impl VegetationSettings {
    /// Clamp and order all values so placement and the GPU never receive NaN,
    /// negative sizes, a reversed distance range or an out-of-range colour.
    pub fn sanitized(self) -> Self {
        let default = Self::default();
        let (min_height, max_height) = sanitize_range(
            self.min_height,
            self.max_height,
            default.min_height,
            default.max_height,
            MAX_VEGETATION_SIZE_METERS,
        );
        let (min_width, max_width) = sanitize_range(
            self.min_width,
            self.max_width,
            default.min_width,
            default.max_width,
            MAX_VEGETATION_SIZE_METERS,
        );
        let (min_distance, max_distance) = sanitize_range(
            self.min_distance,
            self.max_distance,
            default.min_distance,
            default.max_distance,
            f32::MAX,
        );
        Self {
            enabled: self.enabled,
            tufts_per_chunk: self.tufts_per_chunk.min(MAX_VEGETATION_TUFTS_PER_CHUNK),
            max_instances: self.max_instances.min(MAX_VEGETATION_INSTANCES),
            min_height,
            max_height,
            min_width,
            max_width,
            min_distance,
            max_distance,
            wind_strength: sanitize_scalar(
                self.wind_strength,
                default.wind_strength,
                0.0,
                MAX_VEGETATION_WIND,
            ),
            color_variation: sanitize_scalar(
                self.color_variation,
                default.color_variation,
                0.0,
                1.0,
            ),
            fog_density: sanitize_scalar(self.fog_density, default.fog_density, 0.0, 1.0),
            fog_height_falloff: sanitize_scalar(
                self.fog_height_falloff,
                default.fog_height_falloff,
                0.0,
                1.0,
            ),
            base_color: sanitize_color(self.base_color, default.base_color),
            tip_color: sanitize_color(self.tip_color, default.tip_color),
        }
    }

    /// `true` when this settings value can produce at least one instance.
    pub fn is_effective(&self) -> bool {
        let settings = self.sanitized();
        settings.enabled
            && settings.tufts_per_chunk > 0
            && settings.max_instances > 0
            && settings.max_distance >= settings.min_distance
    }
}

impl Default for VegetationSettings {
    fn default() -> Self {
        Self {
            enabled: false,
            tufts_per_chunk: DEFAULT_VEGETATION_TUFTS_PER_CHUNK,
            max_instances: DEFAULT_MAX_VEGETATION_INSTANCES,
            min_height: 0.35,
            max_height: 0.9,
            min_width: 0.12,
            max_width: 0.28,
            min_distance: 0.0,
            max_distance: 1_200.0,
            wind_strength: 0.35,
            color_variation: 0.25,
            fog_density: 0.00035,
            fog_height_falloff: 0.0009,
            base_color: [0.10, 0.22, 0.06],
            tip_color: [0.42, 0.62, 0.18],
        }
    }
}

fn sanitize_range(
    min: f32,
    max: f32,
    default_min: f32,
    default_max: f32,
    maximum: f32,
) -> (f32, f32) {
    let low = if min.is_finite() {
        min.clamp(0.0, maximum)
    } else {
        default_min
    };
    let high = if max.is_finite() {
        max.clamp(0.0, maximum)
    } else {
        default_max
    };
    if low <= high {
        (low, high)
    } else {
        (high, low)
    }
}

fn sanitize_scalar(value: f32, fallback: f32, minimum: f32, maximum: f32) -> f32 {
    if value.is_finite() {
        value.clamp(minimum, maximum)
    } else {
        fallback.clamp(minimum, maximum)
    }
}

fn sanitize_color(value: [f32; 3], fallback: [f32; 3]) -> [f32; 3] {
    std::array::from_fn(|index| {
        if value[index].is_finite() {
            value[index].clamp(0.0, MAX_VEGETATION_COLOR)
        } else {
            fallback[index]
        }
    })
}

/// One packed procedural tuft vertex.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct VegetationVertex {
    /// Local tuft position: `x` across the blade, `y` up (`0..1`), `z` zero.
    pub position: [f32; 3],
    /// Local tuft normal (mostly `+Y`, tilted toward the quad facing).
    pub normal: [f32; 3],
    /// `x` side coordinate, `y` gradient from ground (`0`) to tip (`1`).
    pub uv: [f32; 2],
}

/// One instanced vegetation tuft.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct VegetationInstance {
    /// Camera-relative base position in metres, `w` = wind phase in radians.
    pub position: [f32; 4],
    /// `x` yaw radians, `y` height metres, `z` width metres, `w` colour
    /// variation in `0..=1`.
    pub transform: [f32; 4],
}

const VEGETATION_VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 3] = [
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

const VEGETATION_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 2] = [
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 0,
        shader_location: 3,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 16,
        shader_location: 4,
    },
];

fn vegetation_vertex_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: VEGETATION_VERTEX_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Vertex,
        attributes: &VEGETATION_VERTEX_ATTRIBUTES,
    }
}

fn vegetation_instance_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: VEGETATION_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &VEGETATION_INSTANCE_ATTRIBUTES,
    }
}

/// Build the deterministic 12-vertex/18-index procedural tuft.
///
/// Three tapered quads at 0°, 60° and 120° cross at the base. The normals point
/// mostly up with a small horizontal tilt so every blade is readable under the
/// one directional light even though the pipeline draws both faces.
pub fn vegetation_mesh() -> (Vec<VegetationVertex>, Vec<u16>) {
    const ANGLES: [f32; 3] = [
        0.0,
        std::f32::consts::FRAC_PI_3,
        2.0 * std::f32::consts::FRAC_PI_3,
    ];
    const BOTTOM_HALF_WIDTH: f32 = 0.5;
    const TOP_HALF_WIDTH: f32 = 0.15;

    let mut vertices = Vec::with_capacity(VEGETATION_VERTEX_COUNT);
    let mut indices = Vec::with_capacity(VEGETATION_INDEX_COUNT);
    for angle in ANGLES {
        let (sin, cos) = angle.sin_cos();
        let right = Vec3::new(cos, 0.0, sin);
        let facing = Vec3::new(-sin, 0.0, cos);
        let normal = (Vec3::Y * 0.9 + facing * 0.3).normalize();
        let base = vertices.len() as u16;
        let corners = [
            (-right * BOTTOM_HALF_WIDTH, [0.0, 0.0]),
            (right * BOTTOM_HALF_WIDTH, [1.0, 0.0]),
            (right * TOP_HALF_WIDTH + Vec3::Y, [1.0, 1.0]),
            (-right * TOP_HALF_WIDTH + Vec3::Y, [0.0, 1.0]),
        ];
        for (position, uv) in corners {
            vertices.push(VegetationVertex {
                position: position.to_array(),
                normal: normal.to_array(),
                uv,
            });
        }
        indices.extend_from_slice(&[base, base + 1, base + 2, base, base + 2, base + 3]);
    }
    (vertices, indices)
}

/// `splitmix64` finalizer; every step is integer-only and deterministic.
fn mix64(mut value: u64) -> u64 {
    value = (value ^ (value >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    value = (value ^ (value >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    value ^ (value >> 31)
}

/// Stable hash for one vegetation candidate.
///
/// The inputs are exactly the selected chunk, LOD and candidate index. The hash
/// is independent of map iteration, time, threads and RNG state.
pub fn vegetation_hash(chunk_x: u32, chunk_z: u32, lod: u32, index: u32) -> u64 {
    let mut state = 0x243F_6A88_85A3_08D3u64;
    state = mix64(state ^ u64::from(chunk_x).wrapping_mul(0x9E37_79B9_7F4A_7C15));
    state = mix64(state ^ u64::from(chunk_z).wrapping_mul(0xC2B2_AE3D_27D4_EB4F));
    state = mix64(state ^ u64::from(lod).wrapping_mul(0x1656_67B1_9E37_79F9));
    state = mix64(state ^ u64::from(index).wrapping_mul(0x85EB_CA6B_27D4_EB2F));
    state
}

fn hash_unit(hash: u64, salt: u64) -> f32 {
    let value = mix64(hash ^ salt.wrapping_mul(0x9E37_79B9_7F4A_7C15));
    // 24 high bits are exact in f32 and strictly below 1.
    ((value >> 40) as f32) * (1.0 / 16_777_216.0)
}

fn lerp(min: f32, max: f32, unit: f32) -> f32 {
    min + (max - min) * unit
}

const SALT_X: u64 = 0x01;
const SALT_Z: u64 = 0x02;
const SALT_YAW: u64 = 0x03;
const SALT_HEIGHT: u64 = 0x04;
const SALT_WIDTH: u64 = 0x05;
const SALT_VARIATION: u64 = 0x06;
const SALT_PHASE: u64 = 0x07;

/// Placement counts for debugging and tests.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct VegetationPlacementStats {
    /// Candidates inspected before the budget stopped generation.
    pub candidates: usize,
    /// Candidates rejected because `normal.y < VEGETATION_MIN_NORMAL_Y`.
    pub rejected_slope: usize,
    /// Candidates whose terrain sample/normal was outside the world.
    pub rejected_out_of_world: usize,
    /// Candidates outside the configured distance range.
    pub rejected_distance: usize,
    /// Candidates dropped because `max_instances` was already reached.
    pub truncated: usize,
}

/// Deterministic placement result.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct VegetationPlacement {
    pub instances: Vec<VegetationInstance>,
    pub stats: VegetationPlacementStats,
}

/// Generate deterministic camera-relative tuft instances for a terrain draw
/// list. Pure function: no clocks, RNG or GPU resources.
pub fn place_vegetation(
    terrain: &Terrain,
    plans: &[TerrainDrawPlan],
    camera_origin: [f64; 3],
    settings: VegetationSettings,
) -> VegetationPlacement {
    let settings = settings.sanitized();
    let mut placement = VegetationPlacement::default();
    if !settings.is_effective() {
        return placement;
    }
    let total_candidates = plans
        .len()
        .saturating_mul(settings.tufts_per_chunk as usize);
    let height_scale = terrain.config().height_scale;
    let mut budget_reached = false;

    'plans: for plan in plans {
        let bounds = plan.bounds;
        let span_x = bounds.max_x - bounds.min_x;
        let span_z = bounds.max_z - bounds.min_z;
        for index in 0..settings.tufts_per_chunk {
            if placement.instances.len() >= settings.max_instances {
                budget_reached = true;
                break 'plans;
            }
            placement.stats.candidates += 1;
            let hash = vegetation_hash(plan.chunk.x, plan.chunk.z, plan.lod, index);
            let x = bounds.min_x + span_x * hash_unit(hash, SALT_X);
            let z = bounds.min_z + span_z * hash_unit(hash, SALT_Z);
            let Some(sample) = terrain.sample_at(x, z) else {
                placement.stats.rejected_out_of_world += 1;
                continue;
            };
            let Some(normal) = terrain.normal_at(x, z) else {
                placement.stats.rejected_out_of_world += 1;
                continue;
            };
            if normal.y < VEGETATION_MIN_NORMAL_Y {
                placement.stats.rejected_slope += 1;
                continue;
            }
            let world = Vec3::new(x, sample * height_scale, z);
            let relative = camera_relative_position(world, camera_origin);
            let distance = Vec3::from(relative).length();
            if !distance.is_finite()
                || distance < settings.min_distance
                || distance > settings.max_distance
            {
                placement.stats.rejected_distance += 1;
                continue;
            }
            let yaw = hash_unit(hash, SALT_YAW) * std::f32::consts::TAU;
            let height = lerp(
                settings.min_height,
                settings.max_height,
                hash_unit(hash, SALT_HEIGHT),
            );
            let width = lerp(
                settings.min_width,
                settings.max_width,
                hash_unit(hash, SALT_WIDTH),
            );
            let variation = hash_unit(hash, SALT_VARIATION);
            let phase = hash_unit(hash, SALT_PHASE) * std::f32::consts::TAU;
            placement.instances.push(VegetationInstance {
                position: [relative[0], relative[1], relative[2], phase],
                transform: [yaw, height, width, variation],
            });
        }
    }

    if budget_reached {
        placement.stats.truncated = total_candidates.saturating_sub(placement.stats.candidates);
    }
    placement
}

/// GPU uniform for vegetation. Every member after the matrix is a `vec4`, so
/// the Rust and WGSL layouts stay 16-byte aligned; total size is 208 bytes.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct VegetationUniform {
    /// Camera-relative view-projection.
    pub view_proj: [[f32; 4]; 4],
    /// World-space camera origin in metres, `w` unused.
    pub camera_origin: [f32; 4],
    /// Unit direction toward the light, `w` unused.
    pub light_direction: [f32; 4],
    /// Linear RGB light colour premultiplied by intensity, `w` unused.
    pub light_color: [f32; 4],
    /// Linear RGB ambient irradiance, `w` unused.
    pub ambient: [f32; 4],
    /// Linear RGB blade base colour, `w` unused.
    pub base_color: [f32; 4],
    /// Linear RGB blade tip colour, `w` unused.
    pub tip_color: [f32; 4],
    /// `x` elapsed seconds, `y` wind strength, `z` colour variation, `w` unused.
    pub params: [f32; 4],
    /// Linear RGB distance-fog colour, `w` unused.
    pub fog_color: [f32; 4],
    /// `x` fog density, `y` height falloff, `z`/`w` reserved.
    pub fog_params: [f32; 4],
}

impl VegetationUniform {
    /// Pack a sanitized vegetation uniform from the existing terrain frame.
    /// The atmosphere fog colour is reused when present; density and height
    /// falloff come from the vegetation settings.
    pub fn new(frame: &TerrainFrame<'_>, elapsed_seconds: f32) -> Self {
        let settings = frame.vegetation.unwrap_or_default().sanitized();
        let direction = frame.light.unit_direction();
        let intensity = if frame.light.intensity.is_finite() {
            frame.light.intensity.max(0.0)
        } else {
            0.0
        };
        let light_color = finite_color(frame.light.color);
        let ambient = finite_color(frame.light.ambient);
        let fog_color = frame
            .atmosphere
            .map(|atmosphere| finite_color(atmosphere.sanitized().fog_color))
            .unwrap_or_else(|| finite_color(DEFAULT_VEGETATION_FOG_COLOR));
        let elapsed = if elapsed_seconds.is_finite() {
            elapsed_seconds.max(0.0)
        } else {
            0.0
        };
        Self {
            view_proj: frame.view_proj.to_cols_array_2d(),
            camera_origin: [
                sanitize_origin_channel(frame.camera_origin[0]),
                sanitize_origin_channel(frame.camera_origin[1]),
                sanitize_origin_channel(frame.camera_origin[2]),
                0.0,
            ],
            light_direction: [direction.x, direction.y, direction.z, 0.0],
            light_color: [
                light_color[0] * intensity,
                light_color[1] * intensity,
                light_color[2] * intensity,
                0.0,
            ],
            ambient: [ambient[0], ambient[1], ambient[2], 0.0],
            base_color: color4(settings.base_color),
            tip_color: color4(settings.tip_color),
            params: [
                elapsed,
                settings.wind_strength,
                settings.color_variation,
                0.0,
            ],
            fog_color: color4(fog_color),
            fog_params: [settings.fog_density, settings.fog_height_falloff, 0.0, 0.0],
        }
    }

    /// Defined zero-ish uniform used before the first frame writes real data.
    pub fn disabled() -> Self {
        let default = VegetationSettings::default();
        let light = DirectionalLight::default();
        let direction = light.unit_direction();
        Self {
            view_proj: Mat4::IDENTITY.to_cols_array_2d(),
            camera_origin: [0.0; 4],
            light_direction: [direction.x, direction.y, direction.z, 0.0],
            light_color: [0.0; 4],
            ambient: [0.0; 4],
            base_color: color4(default.base_color),
            tip_color: color4(default.tip_color),
            params: [0.0; 4],
            fog_color: color4(DEFAULT_VEGETATION_FOG_COLOR),
            fog_params: [0.0; 4],
        }
    }
}

impl Default for VegetationUniform {
    fn default() -> Self {
        Self::disabled()
    }
}

fn sanitize_origin_channel(value: f64) -> f32 {
    if value.is_finite() && value.abs() <= f64::from(f32::MAX) {
        value as f32
    } else {
        0.0
    }
}

fn finite_color(color: [f32; 3]) -> [f32; 3] {
    std::array::from_fn(|index| {
        if color[index].is_finite() {
            color[index].max(0.0)
        } else {
            0.0
        }
    })
}

fn color4(color: [f32; 3]) -> [f32; 4] {
    let color = finite_color(color);
    [color[0], color[1], color[2], 1.0]
}

fn create_pipeline(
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
                Some(vegetation_vertex_layout()),
                Some(vegetation_instance_layout()),
            ],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            strip_index_format: None,
            front_face: wgpu::FrontFace::Ccw,
            // Thin crossed blades are visible from both sides.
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

/// GPU vegetation state: one mesh, one instance buffer and sRGB/HDR pipelines.
pub(crate) struct VegetationRenderer {
    pipeline: wgpu::RenderPipeline,
    hdr_pipeline: wgpu::RenderPipeline,
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    vertex_buffer: wgpu::Buffer,
    index_buffer: wgpu::Buffer,
    instance_buffer: wgpu::Buffer,
    instance_capacity: usize,
    instance_count: usize,
    active: bool,
}

impl VegetationRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
    ) -> Self {
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-vegetation-uniform"),
            size: std::mem::size_of::<VegetationUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(
            &uniform,
            0,
            bytemuck::bytes_of(&VegetationUniform::disabled()),
        );
        let bind_group_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-vegetation-bgl"),
            entries: &[wgpu::BindGroupLayoutEntry {
                binding: 0,
                visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: None,
                },
                count: None,
            }],
        });
        let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-vegetation-bg"),
            layout: &bind_group_layout,
            entries: &[wgpu::BindGroupEntry {
                binding: 0,
                resource: uniform.as_entire_binding(),
            }],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-vegetation-layout"),
            bind_group_layouts: &[Some(&bind_group_layout)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-vegetation-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/vegetation.wgsl").into()),
        });
        let pipeline = create_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-vegetation-pipeline",
        );
        let hdr_pipeline = create_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-vegetation-hdr-pipeline",
        );

        let (vertices, indices) = vegetation_mesh();
        let vertex_buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-vegetation-vertices"),
            size: std::mem::size_of_val(vertices.as_slice()) as u64,
            usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&vertex_buffer, 0, bytemuck::cast_slice(&vertices));
        let index_buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-vegetation-indices"),
            size: std::mem::size_of_val(indices.as_slice()) as u64,
            usage: wgpu::BufferUsages::INDEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&index_buffer, 0, bytemuck::cast_slice(&indices));

        let instance_capacity = 256;
        let instance_buffer = create_instance_buffer(device, instance_capacity);
        Self {
            pipeline,
            hdr_pipeline,
            uniform,
            bind_group,
            vertex_buffer,
            index_buffer,
            instance_buffer,
            instance_capacity,
            instance_count: 0,
            active: false,
        }
    }

    /// Place and upload the instances for this frame. Called only from the
    /// terrain prepare path after the draw list is known.
    pub(crate) fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        frame: &TerrainFrame<'_>,
        plans: &[TerrainDrawPlan],
        elapsed_seconds: f32,
    ) {
        self.active = false;
        self.instance_count = 0;
        let Some(settings) = frame.vegetation else {
            return;
        };
        let settings = settings.sanitized();
        if !settings.is_effective() || plans.is_empty() {
            return;
        }
        let placement = place_vegetation(frame.terrain, plans, frame.camera_origin, settings);
        if placement.instances.is_empty() {
            return;
        }
        ensure_instance_capacity(
            device,
            &mut self.instance_buffer,
            &mut self.instance_capacity,
            placement.instances.len(),
        );
        queue.write_buffer(
            &self.instance_buffer,
            0,
            bytemuck::cast_slice(&placement.instances),
        );
        queue.write_buffer(
            &self.uniform,
            0,
            bytemuck::bytes_of(&VegetationUniform::new(frame, elapsed_seconds)),
        );
        self.instance_count = placement.instances.len();
        self.active = true;
    }

    pub(crate) fn clear(&mut self) {
        self.active = false;
        self.instance_count = 0;
    }

    pub(crate) fn instance_count(&self) -> usize {
        self.instance_count
    }

    pub(crate) fn active(&self) -> bool {
        self.active
    }

    /// Encode the second pass inside the terrain graph node. No pass is opened
    /// for an empty vegetation list, so the terrain-only pixels stay identical.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        hdr: bool,
    ) {
        if !self.active || self.instance_count == 0 {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-terrain-vegetation"),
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
        pass.set_bind_group(0, &self.bind_group, &[]);
        pass.set_vertex_buffer(0, self.vertex_buffer.slice(..));
        pass.set_vertex_buffer(1, self.instance_buffer.slice(..));
        pass.set_index_buffer(self.index_buffer.slice(..), wgpu::IndexFormat::Uint16);
        pass.draw_indexed(
            0..VEGETATION_INDEX_COUNT as u32,
            0,
            0..self.instance_count as u32,
        );
    }
}

fn create_instance_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    let size = (capacity.max(1) * VEGETATION_INSTANCE_BYTES) as u64;
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-vegetation-instances"),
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
    let new_capacity = needed.next_power_of_two().max(256);
    *buffer = create_instance_buffer(device, new_capacity);
    *capacity = new_capacity;
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_client_core::{Heightmap, LodCamera, TerrainConfig};

    fn terrain_from(heightmap: Heightmap, world: f32, height_scale: f32) -> Terrain {
        let mut config = TerrainConfig::new(world, 4, 4, height_scale, 3).unwrap();
        config.base_segments = 4;
        Terrain::new(config, heightmap).unwrap()
    }

    fn flat_terrain() -> Terrain {
        terrain_from(Heightmap::flat(9, 9, 0.5).unwrap(), 1024.0, 100.0)
    }

    fn plans(terrain: &Terrain) -> Vec<TerrainDrawPlan> {
        let frame = TerrainFrame::new(
            terrain,
            [0.0, 0.0, 0.0],
            Mat4::IDENTITY,
            LodCamera::new(Vec3::new(0.0, 500.0, 0.0)),
        )
        .without_frustum()
        .with_max_chunks(16);
        crate::terrain_render::TerrainLodState::new().plan(&frame)
    }

    fn enabled() -> VegetationSettings {
        VegetationSettings {
            enabled: true,
            ..VegetationSettings::default()
        }
    }

    #[test]
    fn placement_is_deterministic_for_the_same_inputs() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = enabled();
        let left = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        let right = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        assert_eq!(left, right);
        assert!(!left.instances.is_empty());
        assert_eq!(
            plans.len() * settings.tufts_per_chunk as usize,
            left.instances.len()
        );
        for instance in &left.instances {
            assert!(instance.position.iter().all(|value| value.is_finite()));
            assert!(instance.transform.iter().all(|value| value.is_finite()));
            assert!((0.0..1.0).contains(&instance.transform[3]));
        }
    }

    #[test]
    fn placement_is_camera_relative_at_16_km() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = enabled();
        let settings = VegetationSettings {
            max_distance: 1.0e9,
            ..settings
        };
        let near = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        let far = place_vegetation(&terrain, &plans, [15_900.0, 0.0, 15_900.0], settings);
        assert_eq!(near.instances.len(), far.instances.len());
        for (near, far) in near.instances.iter().zip(&far.instances) {
            // Instance positions are camera-relative: the same world tuft is
            // shifted by exactly the camera origin, with no f32 world rounding.
            let expected_x = near.position[0] - 15_900.0;
            let expected_z = near.position[2] - 15_900.0;
            assert!((far.position[0] - expected_x).abs() < 0.01, "{far:?}");
            assert!((far.position[2] - expected_z).abs() < 0.01, "{far:?}");
            assert_eq!(near.position[1], far.position[1]);
        }
    }

    #[test]
    fn steep_slopes_are_rejected() {
        let flat = flat_terrain();
        let steep = terrain_from(
            Heightmap::from_fn(9, 9, |x, _| x as f32 / 8.0).unwrap(),
            64.0,
            512.0,
        );
        let flat_plan = plans(&flat);
        let steep_plan = plans(&steep);
        let settings = enabled();
        let flat_placement = place_vegetation(&flat, &flat_plan, [0.0, 0.0, 0.0], settings);
        let steep_placement = place_vegetation(&steep, &steep_plan, [0.0, 0.0, 0.0], settings);
        assert!(!flat_placement.instances.is_empty());
        assert!(steep_placement.instances.is_empty());
        assert!(steep_placement.stats.rejected_slope > 0);
    }

    #[test]
    fn max_instances_truncates_the_budget_deterministically() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let settings = VegetationSettings {
            max_instances: 17,
            tufts_per_chunk: 32,
            ..enabled()
        };
        let placement = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        assert_eq!(17, placement.instances.len());
        assert!(placement.stats.truncated > 0);
        let repeated = place_vegetation(&terrain, &plans, [0.0, 0.0, 0.0], settings);
        assert_eq!(placement, repeated);

        let zero = place_vegetation(
            &terrain,
            &plans,
            [0.0, 0.0, 0.0],
            VegetationSettings {
                max_instances: 0,
                ..enabled()
            },
        );
        assert!(zero.instances.is_empty());
    }

    #[test]
    fn distance_range_culls_instances() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let too_near = place_vegetation(
            &terrain,
            &plans,
            [0.0, 0.0, 0.0],
            VegetationSettings {
                min_distance: 1.0e9,
                ..enabled()
            },
        );
        assert!(too_near.instances.is_empty());
        assert!(too_near.stats.rejected_distance > 0);

        let too_far = place_vegetation(
            &terrain,
            &plans,
            [0.0, 0.0, 0.0],
            VegetationSettings {
                max_distance: 0.0,
                ..enabled()
            },
        );
        assert!(too_far.instances.is_empty());
        assert!(too_far.stats.rejected_distance > 0);
    }

    #[test]
    fn disabled_settings_produce_no_instances_and_no_work() {
        let terrain = flat_terrain();
        let plans = plans(&terrain);
        let placement = place_vegetation(
            &terrain,
            &plans,
            [0.0, 0.0, 0.0],
            VegetationSettings::default(),
        );
        assert!(placement.instances.is_empty());
        assert_eq!(VegetationPlacementStats::default(), placement.stats);
    }

    #[test]
    fn settings_are_sanitized() {
        let sanitized = VegetationSettings {
            enabled: true,
            tufts_per_chunk: u32::MAX,
            max_instances: usize::MAX,
            min_height: f32::NAN,
            max_height: -4.0,
            min_width: 8.0,
            max_width: 2.0,
            min_distance: 100.0,
            max_distance: 10.0,
            wind_strength: f32::INFINITY,
            color_variation: 9.0,
            fog_density: -1.0,
            fog_height_falloff: f32::NAN,
            base_color: [f32::NAN, -2.0, 1.0],
            tip_color: [100.0, 2.0, 3.0],
        }
        .sanitized();
        assert_eq!(MAX_VEGETATION_TUFTS_PER_CHUNK, sanitized.tufts_per_chunk);
        assert_eq!(MAX_VEGETATION_INSTANCES, sanitized.max_instances);
        assert_eq!(
            (0.0, VegetationSettings::default().min_height),
            (sanitized.min_height, sanitized.max_height)
        );
        assert_eq!((2.0, 8.0), (sanitized.min_width, sanitized.max_width));
        assert_eq!(
            (10.0, 100.0),
            (sanitized.min_distance, sanitized.max_distance)
        );
        assert!(sanitized.wind_strength.is_finite());
        assert_eq!(1.0, sanitized.color_variation);
        assert_eq!(0.0, sanitized.fog_density);
        assert!(sanitized.fog_height_falloff.is_finite());
        assert_eq!(
            [VegetationSettings::default().base_color[0], 0.0, 1.0],
            sanitized.base_color
        );
        assert_eq!([MAX_VEGETATION_COLOR, 2.0, 3.0], sanitized.tip_color);
    }

    #[test]
    fn vertex_and_instance_layouts_are_16_byte_aligned() {
        assert_eq!(32, std::mem::size_of::<VegetationVertex>());
        assert_eq!(
            VEGETATION_VERTEX_BYTES,
            std::mem::size_of::<VegetationVertex>()
        );
        assert_eq!(16, std::mem::align_of::<VegetationVertex>());
        assert_eq!(0, std::mem::offset_of!(VegetationVertex, position));
        assert_eq!(12, std::mem::offset_of!(VegetationVertex, normal));
        assert_eq!(24, std::mem::offset_of!(VegetationVertex, uv));

        let layout = vegetation_vertex_layout();
        assert_eq!(VEGETATION_VERTEX_BYTES as u64, layout.array_stride);
        assert_eq!(wgpu::VertexStepMode::Vertex, layout.step_mode);
        assert_eq!(3, layout.attributes.len());
        assert_eq!(
            vec![0, 12, 24],
            layout
                .attributes
                .iter()
                .map(|attribute| attribute.offset)
                .collect::<Vec<_>>()
        );
        assert_eq!(
            vec![0, 1, 2],
            layout
                .attributes
                .iter()
                .map(|attribute| attribute.shader_location)
                .collect::<Vec<_>>()
        );

        assert_eq!(32, std::mem::size_of::<VegetationInstance>());
        assert_eq!(
            VEGETATION_INSTANCE_BYTES,
            std::mem::size_of::<VegetationInstance>()
        );
        assert_eq!(16, std::mem::align_of::<VegetationInstance>());
        assert_eq!(0, std::mem::offset_of!(VegetationInstance, position));
        assert_eq!(16, std::mem::offset_of!(VegetationInstance, transform));

        let instance_layout = vegetation_instance_layout();
        assert_eq!(
            VEGETATION_INSTANCE_BYTES as u64,
            instance_layout.array_stride
        );
        assert_eq!(wgpu::VertexStepMode::Instance, instance_layout.step_mode);
        assert_eq!(2, instance_layout.attributes.len());
        assert_eq!(
            vec![0, 16],
            instance_layout
                .attributes
                .iter()
                .map(|attribute| attribute.offset)
                .collect::<Vec<_>>()
        );
        assert_eq!(
            vec![3, 4],
            instance_layout
                .attributes
                .iter()
                .map(|attribute| attribute.shader_location)
                .collect::<Vec<_>>()
        );
    }

    #[test]
    fn procedural_mesh_has_three_crossed_tapered_quads() {
        let (vertices, indices) = vegetation_mesh();
        assert_eq!(VEGETATION_VERTEX_COUNT, vertices.len());
        assert_eq!(VEGETATION_INDEX_COUNT, indices.len());
        assert!(indices
            .iter()
            .all(|index| (*index as usize) < vertices.len()));
        assert!(vertices.iter().all(|vertex| {
            vertex.position[1] >= 0.0
                && vertex.position[1] <= 1.0
                && vertex.uv[1] >= 0.0
                && vertex.uv[1] <= 1.0
                && (vertex.normal[1] > 0.8)
        }));
    }

    #[test]
    fn terrain_frame_vegetation_is_opt_in_and_removable() {
        let terrain = flat_terrain();
        let frame = TerrainFrame::new(
            &terrain,
            [0.0, 0.0, 0.0],
            Mat4::IDENTITY,
            LodCamera::new(Vec3::ZERO),
        );
        assert!(frame.vegetation.is_none());

        let settings = VegetationSettings {
            enabled: true,
            min_height: 9.0,
            max_height: 1.0,
            ..VegetationSettings::default()
        };
        let enabled = frame.clone().with_vegetation(settings);
        let stored = enabled.vegetation.expect("vegetation settings");
        assert_eq!((1.0, 9.0), (stored.min_height, stored.max_height));
        assert!(enabled.without_vegetation().vegetation.is_none());
    }

    #[test]
    fn uniform_is_finite_and_uses_the_terrain_camera() {
        let terrain = flat_terrain();
        let mut frame = TerrainFrame::new(
            &terrain,
            [16_000.0, 200.0, 16_000.0],
            Mat4::IDENTITY,
            LodCamera::new(Vec3::ZERO),
        );
        frame = frame.with_vegetation(VegetationSettings {
            enabled: true,
            ..VegetationSettings::default()
        });
        let uniform = VegetationUniform::new(&frame, 12.5);
        assert_eq!(208, std::mem::size_of::<VegetationUniform>());
        assert_eq!(16, std::mem::align_of::<VegetationUniform>());
        assert_eq!(
            frame.view_proj,
            Mat4::from_cols_array_2d(&uniform.view_proj)
        );
        assert_eq!(16_000.0, uniform.camera_origin[0]);
        assert_eq!(12.5, uniform.params[0]);
        assert!(uniform
            .light_direction
            .iter()
            .chain(uniform.light_color.iter())
            .chain(uniform.ambient.iter())
            .chain(uniform.base_color.iter())
            .chain(uniform.tip_color.iter())
            .chain(uniform.fog_color.iter())
            .chain(uniform.fog_params.iter())
            .all(|value| value.is_finite()));
    }
}
