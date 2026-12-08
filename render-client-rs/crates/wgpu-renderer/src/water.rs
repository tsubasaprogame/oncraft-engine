//! Opt-in camera-centred water plane for terrain scenes.
//!
//! This is the first water slice. It adds one deterministic grid at a world
//! water level, driven by the existing [`TerrainFrame`] camera, directional
//! light and (optional) [`AtmosphereSettings`](crate::atmosphere::AtmosphereSettings)
//! sky colours. There is no second camera, light, texture, reflection pass or
//! refraction buffer.
//!
//! ## Geometry
//!
//! [`build_water_vertices`] evaluates a `(grid_quads + 1)²` camera-centred grid
//! in camera-relative metres. World positions and the wave phase are computed in
//! `f64`; only the small relative result is rounded to `f32`, so the plane keeps
//! the same 16 km precision as terrain. The vertex wave is a deterministic sum
//! of three sine/Gerstner-like components with analytic derivatives; the normal
//! is `normalize(-dh/dx, 1, -dh/dz)` and falls back to `+Y` when the gradient is
//! degenerate.
//!
//! The grid is rebuilt per frame because the waves animate and the grid follows
//! the camera. The index buffer is static for a given `grid_quads` and is only
//! re-uploaded when that setting changes.
//!
//! ## Shading
//!
//! `shaders/water.wgsl` mixes deep and shallow linear colours, blends in an
//! approximate sky reflection (zenith/horizon plus a sun glow) with a Schlick
//! Fresnel term, adds a Blinn-Phong sun highlight and applies the same
//! exponential height fog as terrain. Output is linear radiance plus
//! `WaterSettings::opacity` alpha; the pass uses standard alpha blending and
//! writes no depth, so terrain and vegetation in the shared depth buffer occlude
//! it correctly.
//!
//! There are no screen-space reflections, refraction, foam, underwater
//! rendering or water shadows in this slice.

use bytemuck::{Pod, Zeroable};
use glam::Mat4;

use crate::pbr::DirectionalLight;
use crate::terrain_render::TerrainFrame;

/// Default number of quads per grid side.
pub const DEFAULT_WATER_GRID_QUADS: u32 = 128;

/// Largest grid side accepted by [`WaterSettings::sanitized`].
pub const MAX_WATER_GRID_QUADS: u32 = 256;

/// Default radius of the camera-centred water plane in metres.
pub const DEFAULT_WATER_RADIUS: f32 = 2_048.0;

/// Largest accepted water radius in metres.
pub const MAX_WATER_RADIUS: f32 = 65_536.0;

/// Largest accepted absolute water level in metres.
pub const MAX_WATER_LEVEL_ABS: f32 = 1_000_000.0;

/// Largest accepted linear colour channel.
pub const MAX_WATER_COLOR: f32 = 16.0;

/// Largest accepted wave amplitude in metres.
pub const MAX_WATER_WAVE_AMPLITUDE: f32 = 64.0;

/// Largest accepted wave frequency in radians per metre.
pub const MAX_WATER_WAVE_FREQUENCY: f32 = 8.0;

/// Largest accepted wave speed multiplier.
pub const MAX_WATER_WAVE_SPEED: f32 = 64.0;

/// Largest accepted Fresnel multiplier.
pub const MAX_WATER_FRESNEL: f32 = 8.0;

/// Largest accepted sun-specular multiplier.
pub const MAX_WATER_SUN_SPECULAR: f32 = 64.0;

/// Default sky zenith used when the frame has no atmosphere.
pub const DEFAULT_WATER_SKY_ZENITH: [f32; 3] = [0.10, 0.26, 0.62];

/// Default sky horizon used when the frame has no atmosphere.
pub const DEFAULT_WATER_SKY_HORIZON: [f32; 3] = [0.62, 0.76, 0.92];

/// Default fog colour used when the frame has no atmosphere.
pub const DEFAULT_WATER_FOG_COLOR: [f32; 3] = [0.62, 0.72, 0.82];

/// Bytes per packed water vertex: position/normal `vec3`, uv `vec2`.
pub const WATER_VERTEX_BYTES: usize = 32;

/// Deterministic water parameters. `Copy` and free of runtime state.
///
/// [`Self::default`] is safely disabled: no frame opens a water pass until a
/// caller sets `enabled = true` (or uses
/// [`TerrainFrame::with_water`](crate::TerrainFrame::with_water)).
/// [`Self::sanitized`] clamps every scalar, replaces NaN/infinity with the
/// documented defaults and normalizes colours into a non-negative range.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct WaterSettings {
    /// Master switch. `false` opens no water pass and keeps terrain pixels
    /// identical.
    pub enabled: bool,
    /// World-space water level in metres (absolute Y).
    pub water_level: f32,
    /// Radius of the camera-centred grid in metres. `0` disables the plane.
    pub radius: f32,
    /// Quads per grid side. `1` is the smallest usable grid.
    pub grid_quads: u32,
    /// Linear RGB colour of deep water.
    pub deep_color: [f32; 3],
    /// Linear RGB colour of shallow water at steep view angles.
    pub shallow_color: [f32; 3],
    /// Alpha written by the water fragment in `0..=1`.
    pub opacity: f32,
    /// Vertex wave amplitude in metres.
    pub wave_amplitude: f32,
    /// Base wave frequency in radians per metre.
    pub wave_frequency: f32,
    /// Wave animation speed in radians per second.
    pub wave_speed: f32,
    /// Multiplier on the Schlick Fresnel grazing term.
    pub fresnel_strength: f32,
    /// Multiplier on the Blinn-Phong sun highlight.
    pub sun_specular: f32,
    /// Exponential fog density in inverse metres.
    pub fog_density: f32,
    /// Exponential fog height falloff in inverse metres. `0` is uniform.
    pub fog_height_falloff: f32,
}

impl WaterSettings {
    /// Clamp and sanitize every value so the CPU wave math and the GPU never
    /// receive NaN, negative sizes or a degenerate grid.
    pub fn sanitized(self) -> Self {
        let default = Self::default();
        Self {
            enabled: self.enabled,
            water_level: sanitize_scalar(
                self.water_level,
                default.water_level,
                -MAX_WATER_LEVEL_ABS,
                MAX_WATER_LEVEL_ABS,
            ),
            radius: sanitize_scalar(self.radius, default.radius, 0.0, MAX_WATER_RADIUS),
            grid_quads: self.grid_quads.clamp(1, MAX_WATER_GRID_QUADS),
            deep_color: sanitize_color(self.deep_color, default.deep_color),
            shallow_color: sanitize_color(self.shallow_color, default.shallow_color),
            opacity: sanitize_scalar(self.opacity, default.opacity, 0.0, 1.0),
            wave_amplitude: sanitize_scalar(
                self.wave_amplitude,
                default.wave_amplitude,
                0.0,
                MAX_WATER_WAVE_AMPLITUDE,
            ),
            wave_frequency: sanitize_scalar(
                self.wave_frequency,
                default.wave_frequency,
                0.0,
                MAX_WATER_WAVE_FREQUENCY,
            ),
            wave_speed: sanitize_scalar(
                self.wave_speed,
                default.wave_speed,
                0.0,
                MAX_WATER_WAVE_SPEED,
            ),
            fresnel_strength: sanitize_scalar(
                self.fresnel_strength,
                default.fresnel_strength,
                0.0,
                MAX_WATER_FRESNEL,
            ),
            sun_specular: sanitize_scalar(
                self.sun_specular,
                default.sun_specular,
                0.0,
                MAX_WATER_SUN_SPECULAR,
            ),
            fog_density: sanitize_scalar(self.fog_density, default.fog_density, 0.0, 1.0),
            fog_height_falloff: sanitize_scalar(
                self.fog_height_falloff,
                default.fog_height_falloff,
                0.0,
                1.0,
            ),
        }
    }

    /// `true` when this settings value can produce a visible grid.
    pub fn is_effective(&self) -> bool {
        let settings = self.sanitized();
        settings.enabled
            && settings.radius > 0.0
            && settings.grid_quads > 0
            && settings.opacity > 0.0
    }
}

impl Default for WaterSettings {
    fn default() -> Self {
        Self {
            enabled: false,
            water_level: 0.0,
            radius: DEFAULT_WATER_RADIUS,
            grid_quads: DEFAULT_WATER_GRID_QUADS,
            deep_color: [0.012, 0.055, 0.095],
            shallow_color: [0.055, 0.24, 0.28],
            opacity: 0.85,
            wave_amplitude: 0.6,
            wave_frequency: 0.08,
            wave_speed: 1.2,
            fresnel_strength: 1.0,
            sun_specular: 1.5,
            fog_density: 0.00035,
            fog_height_falloff: 0.0009,
        }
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
            value[index].clamp(0.0, MAX_WATER_COLOR)
        } else {
            fallback[index]
        }
    })
}

fn finite_color(value: [f32; 3]) -> [f32; 3] {
    std::array::from_fn(|index| {
        if value[index].is_finite() {
            value[index].max(0.0)
        } else {
            0.0
        }
    })
}

fn sanitize_origin_channel(value: f64) -> f64 {
    if value.is_finite() && value.abs() <= f64::from(f32::MAX) {
        value
    } else {
        0.0
    }
}

fn sanitize_origin_f32(value: f64) -> f32 {
    sanitize_origin_channel(value) as f32
}

/// One packed water vertex in camera-relative metres.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct WaterVertex {
    /// Camera-relative position in metres, Y is the wavy water level.
    pub position: [f32; 3],
    /// Unit surface normal after the vertex wave.
    pub normal: [f32; 3],
    /// Normalized grid coordinates in `0..1`.
    pub uv: [f32; 2],
}

const WATER_VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 3] = [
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

pub(crate) fn water_vertex_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: WATER_VERTEX_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Vertex,
        attributes: &WATER_VERTEX_ATTRIBUTES,
    }
}

/// One built water grid, ready for upload or inspection in tests.
#[derive(Clone, Debug, PartialEq)]
pub struct WaterMesh {
    pub vertices: Vec<WaterVertex>,
    pub indices: Vec<u32>,
}

impl WaterMesh {
    pub fn vertex_count(&self) -> usize {
        self.vertices.len()
    }

    pub fn index_count(&self) -> usize {
        self.indices.len()
    }
}

/// Number of vertices in a `quads × quads` grid.
pub const fn water_grid_vertex_count(quads: u32) -> usize {
    ((quads as usize) + 1) * ((quads as usize) + 1)
}

/// Number of triangle indices in a `quads × quads` grid.
pub const fn water_grid_index_count(quads: u32) -> usize {
    (quads as usize) * (quads as usize) * 6
}

/// Static triangle indices for one grid size.
pub fn water_grid_indices(quads: u32) -> Vec<u32> {
    let stride = quads as usize + 1;
    let mut indices = Vec::with_capacity(water_grid_index_count(quads));
    for z in 0..quads as usize {
        for x in 0..quads as usize {
            let base = (z * stride + x) as u32;
            let next_row = base + stride as u32;
            indices.extend_from_slice(&[
                base,
                base + 1,
                next_row,
                base + 1,
                next_row + 1,
                next_row,
            ]);
        }
    }
    indices
}

/// Deterministic unit wave directions for the three components.
const WAVE_DIRECTIONS: [[f64; 2]; 3] = [
    [1.0, 0.0],
    [0.514_495_755_427_526_5, 0.857_492_925_712_544_1],
    [-0.707_106_781_186_547_6, -0.707_106_781_186_547_5],
];

const WAVE_FREQUENCY_MULTIPLIERS: [f64; 3] = [1.0, 1.73, 2.71];
const WAVE_AMPLITUDE_WEIGHTS: [f64; 3] = [0.62, 0.26, 0.12];
const WAVE_PHASES: [f64; 3] = [0.0, 1.7, 4.2];

/// Wave height and analytic normal at one absolute world position.
///
/// The result is deterministic for the same world position, time and sanitized
/// settings. All trig and normalization run in `f64`; the caller converts only
/// the final small value to `f32`.
fn water_wave_values(
    world_x: f64,
    world_z: f64,
    elapsed_seconds: f64,
    settings: &WaterSettings,
) -> (f64, [f64; 3]) {
    let amplitude = f64::from(settings.wave_amplitude);
    let frequency = f64::from(settings.wave_frequency);
    let speed = f64::from(settings.wave_speed);
    let mut height = 0.0;
    let mut dh_dx = 0.0;
    let mut dh_dz = 0.0;
    for index in 0..3 {
        let direction = WAVE_DIRECTIONS[index];
        let multiplier = WAVE_FREQUENCY_MULTIPLIERS[index];
        let wave_number = frequency * multiplier;
        let wave_amplitude = amplitude * WAVE_AMPLITUDE_WEIGHTS[index];
        let phase = wave_number * (direction[0] * world_x + direction[1] * world_z)
            + speed * multiplier * elapsed_seconds
            + WAVE_PHASES[index];
        let sine = phase.sin();
        let cosine = phase.cos();
        height += wave_amplitude * sine;
        dh_dx += wave_amplitude * wave_number * direction[0] * cosine;
        dh_dz += wave_amplitude * wave_number * direction[1] * cosine;
    }
    let normal = normalize3([-dh_dx, 1.0, -dh_dz]);
    (height, normal)
}

fn normalize3(vector: [f64; 3]) -> [f64; 3] {
    let length_squared = vector[0] * vector[0] + vector[1] * vector[1] + vector[2] * vector[2];
    if length_squared.is_finite() && length_squared > 1e-18 {
        let inverse = 1.0 / length_squared.sqrt();
        [
            vector[0] * inverse,
            vector[1] * inverse,
            vector[2] * inverse,
        ]
    } else {
        [0.0, 1.0, 0.0]
    }
}

/// Public wave sample for tests and tools.
///
/// Returns `(height_metres, unit_normal)`. Settings are sanitized first; a
/// non-finite time becomes `0`.
pub fn water_wave(
    world_x: f64,
    world_z: f64,
    elapsed_seconds: f64,
    settings: &WaterSettings,
) -> (f32, [f32; 3]) {
    let settings = settings.sanitized();
    let elapsed = if elapsed_seconds.is_finite() {
        elapsed_seconds
    } else {
        0.0
    };
    let (height, normal) = water_wave_values(
        sanitize_finite(world_x),
        sanitize_finite(world_z),
        elapsed,
        &settings,
    );
    (
        height as f32,
        [normal[0] as f32, normal[1] as f32, normal[2] as f32],
    )
}

fn sanitize_finite(value: f64) -> f64 {
    if value.is_finite() {
        value
    } else {
        0.0
    }
}

/// Build the camera-centred vertex grid for one frame.
///
/// Positions are `world - camera_origin` computed in `f64` and only then cast
/// to `f32`. The grid spans `[-radius, +radius]` on both axes. Disabled or
/// ineffective settings return an empty buffer.
pub fn build_water_vertices(
    settings: WaterSettings,
    camera_origin: [f64; 3],
    elapsed_seconds: f64,
) -> Vec<WaterVertex> {
    let settings = settings.sanitized();
    if !settings.is_effective() {
        return Vec::new();
    }
    let quads = settings.grid_quads;
    let camera = [
        sanitize_origin_channel(camera_origin[0]),
        sanitize_origin_channel(camera_origin[1]),
        sanitize_origin_channel(camera_origin[2]),
    ];
    let elapsed = if elapsed_seconds.is_finite() {
        elapsed_seconds
    } else {
        0.0
    };
    let radius = f64::from(settings.radius);
    let step = (2.0 * radius) / f64::from(quads);
    let water_level = f64::from(settings.water_level);
    let mut vertices = Vec::with_capacity(water_grid_vertex_count(quads));
    for z in 0..=quads {
        let offset_z = -radius + f64::from(z) * step;
        let world_z = camera[2] + offset_z;
        let v = f64::from(z) / f64::from(quads);
        for x in 0..=quads {
            let offset_x = -radius + f64::from(x) * step;
            let world_x = camera[0] + offset_x;
            let (height, normal) = water_wave_values(world_x, world_z, elapsed, &settings);
            // The subtraction happens before any f32 rounding; the relative
            // result is small even when the world position is 16 km away.
            let relative_x = world_x - camera[0];
            let relative_y = (water_level + height) - camera[1];
            let relative_z = world_z - camera[2];
            vertices.push(WaterVertex {
                position: [relative_x as f32, relative_y as f32, relative_z as f32],
                normal: [normal[0] as f32, normal[1] as f32, normal[2] as f32],
                uv: [(f64::from(x) / f64::from(quads)) as f32, v as f32],
            });
        }
    }
    vertices
}

/// Build both the vertex grid and the static index buffer.
pub fn build_water_mesh(
    settings: WaterSettings,
    camera_origin: [f64; 3],
    elapsed_seconds: f64,
) -> WaterMesh {
    let vertices = build_water_vertices(settings, camera_origin, elapsed_seconds);
    let indices = if vertices.is_empty() {
        Vec::new()
    } else {
        water_grid_indices(settings.sanitized().grid_quads)
    };
    WaterMesh { vertices, indices }
}

/// One prepared water payload: the terrain camera plus water/sky settings.
///
/// Built by [`Self::from_terrain`] from the existing terrain frame; there is no
/// second camera and no second light.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct WaterFrame {
    /// Camera-relative view-projection (eye at the origin).
    pub view_proj: Mat4,
    /// World-space camera origin in metres.
    pub camera_origin: [f64; 3],
    /// Sanitized water settings.
    pub settings: WaterSettings,
    /// Unit direction toward the shared directional light.
    pub light_direction: [f32; 3],
    /// Linear RGB light colour premultiplied by intensity.
    pub light_color: [f32; 3],
    /// Linear RGB sky radiance overhead (atmosphere or fallback).
    pub sky_zenith: [f32; 3],
    /// Linear RGB sky radiance at the horizon (atmosphere or fallback).
    pub sky_horizon: [f32; 3],
    /// Linear RGB distance-fog colour (atmosphere or fallback).
    pub fog_color: [f32; 3],
}

impl WaterFrame {
    /// Build a water payload from the existing terrain frame.
    ///
    /// Returns `None` when water is absent, disabled or ineffective. The
    /// atmosphere, when present, contributes only its sky/fog colours; the sun
    /// is the terrain [`DirectionalLight`] already attached to the frame.
    pub fn from_terrain(frame: &TerrainFrame<'_>) -> Option<Self> {
        let settings = frame.water?.sanitized();
        if !settings.is_effective() {
            return None;
        }
        let atmosphere = frame.atmosphere.map(|settings| settings.sanitized());
        let sky_zenith = atmosphere
            .map(|settings| settings.zenith_color)
            .unwrap_or(DEFAULT_WATER_SKY_ZENITH);
        let sky_horizon = atmosphere
            .map(|settings| settings.horizon_color)
            .unwrap_or(DEFAULT_WATER_SKY_HORIZON);
        let fog_color = atmosphere
            .map(|settings| settings.fog_color)
            .unwrap_or(DEFAULT_WATER_FOG_COLOR);
        let light = frame.light;
        let direction = light.unit_direction();
        let intensity = if light.intensity.is_finite() {
            light.intensity.max(0.0)
        } else {
            0.0
        };
        let light_color = finite_color(light.color);
        Some(Self {
            view_proj: frame.view_proj,
            camera_origin: frame.camera_origin,
            settings,
            light_direction: [direction.x, direction.y, direction.z],
            light_color: [
                light_color[0] * intensity,
                light_color[1] * intensity,
                light_color[2] * intensity,
            ],
            sky_zenith,
            sky_horizon,
            fog_color,
        })
    }

    /// Pack the CPU payload into the group-0 GPU uniform.
    pub fn uniform(&self) -> WaterUniform {
        WaterUniform::new(self)
    }
}

/// GPU uniform for the water pass. Every member after the matrix is a `vec4`,
/// so the Rust and WGSL layouts are 16-byte aligned: 64 bytes of matrix plus
/// eleven rows = 240 bytes.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct WaterUniform {
    /// Camera-relative view-projection.
    pub view_proj: [[f32; 4]; 4],
    /// World-space camera origin in metres, `w` unused.
    pub camera_origin: [f32; 4],
    /// Unit direction toward the light in `xyz`, `w` reserved.
    pub light_direction: [f32; 4],
    /// Linear RGB light colour premultiplied by intensity, `w` unused.
    pub light_color: [f32; 4],
    /// Linear RGB deep-water colour, `w` unused.
    pub deep_color: [f32; 4],
    /// Linear RGB shallow-water colour, `w` unused.
    pub shallow_color: [f32; 4],
    /// Linear RGB sky zenith, `w` unused.
    pub sky_zenith: [f32; 4],
    /// Linear RGB sky horizon, `w` unused.
    pub sky_horizon: [f32; 4],
    /// Linear RGB distance-fog colour, `w` unused.
    pub fog_color: [f32; 4],
    /// `x` water level, `y` opacity, `z` Fresnel strength, `w` sun specular.
    pub params0: [f32; 4],
    /// `x` wave amplitude, `y` wave frequency, `z` wave speed, `w` reserved.
    pub params1: [f32; 4],
    /// `x` fog density, `y` height falloff, `z` grid radius, `w` enabled.
    pub params2: [f32; 4],
}

/// Size of [`WaterUniform`] in bytes: 240, a multiple of 16.
pub const WATER_UNIFORM_BYTES: usize = std::mem::size_of::<WaterUniform>();

impl WaterUniform {
    /// Pack a sanitized water frame. All scalar fields are finite.
    pub fn new(frame: &WaterFrame) -> Self {
        let settings = frame.settings.sanitized();
        let direction = glam::Vec3::from(frame.light_direction);
        let direction = if direction.is_finite() && direction.length_squared() > 1e-12 {
            direction.normalize()
        } else {
            DirectionalLight::default().unit_direction()
        };
        Self {
            view_proj: frame.view_proj.to_cols_array_2d(),
            camera_origin: [
                sanitize_origin_f32(frame.camera_origin[0]),
                sanitize_origin_f32(frame.camera_origin[1]),
                sanitize_origin_f32(frame.camera_origin[2]),
                0.0,
            ],
            light_direction: [direction.x, direction.y, direction.z, 0.0],
            light_color: color4(frame.light_color),
            deep_color: color4(settings.deep_color),
            shallow_color: color4(settings.shallow_color),
            sky_zenith: color4(frame.sky_zenith),
            sky_horizon: color4(frame.sky_horizon),
            fog_color: color4(frame.fog_color),
            params0: [
                settings.water_level,
                settings.opacity,
                settings.fresnel_strength,
                settings.sun_specular,
            ],
            params1: [
                settings.wave_amplitude,
                settings.wave_frequency,
                settings.wave_speed,
                0.0,
            ],
            params2: [
                settings.fog_density,
                settings.fog_height_falloff,
                settings.radius,
                if settings.enabled { 1.0 } else { 0.0 },
            ],
        }
    }

    /// Defined disabled uniform used before the first water frame.
    pub fn disabled() -> Self {
        let settings = WaterSettings::default();
        let light = DirectionalLight::default();
        let direction = light.unit_direction();
        Self {
            view_proj: Mat4::IDENTITY.to_cols_array_2d(),
            camera_origin: [0.0; 4],
            light_direction: [direction.x, direction.y, direction.z, 0.0],
            light_color: [0.0; 4],
            deep_color: color4(settings.deep_color),
            shallow_color: color4(settings.shallow_color),
            sky_zenith: color4(DEFAULT_WATER_SKY_ZENITH),
            sky_horizon: color4(DEFAULT_WATER_SKY_HORIZON),
            fog_color: color4(DEFAULT_WATER_FOG_COLOR),
            params0: [
                settings.water_level,
                settings.opacity,
                settings.fresnel_strength,
                settings.sun_specular,
            ],
            params1: [
                settings.wave_amplitude,
                settings.wave_frequency,
                settings.wave_speed,
                0.0,
            ],
            params2: [
                settings.fog_density,
                settings.fog_height_falloff,
                settings.radius,
                0.0,
            ],
        }
    }
}

impl Default for WaterUniform {
    fn default() -> Self {
        Self::disabled()
    }
}

fn color4(color: [f32; 3]) -> [f32; 4] {
    let color = finite_color(color);
    [color[0], color[1], color[2], 1.0]
}

fn create_water_pipeline(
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
            buffers: &[Some(water_vertex_layout())],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            strip_index_format: None,
            front_face: wgpu::FrontFace::Ccw,
            // The plane is viewed from above in this slice; no culling keeps
            // the winding independent of camera height and future LOD.
            cull_mode: None,
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: crate::renderer::DEPTH_FORMAT,
            // Water is transparent: it is tested against terrain/vegetation but
            // must not write depth or occlude later geometry.
            depth_write_enabled: Some(false),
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
                blend: Some(wgpu::BlendState::ALPHA_BLENDING),
                write_mask: wgpu::ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    })
}

fn create_vertex_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-water-vertices"),
        size: (capacity.max(1) * WATER_VERTEX_BYTES) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn create_index_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-water-indices"),
        size: (capacity.max(1) * std::mem::size_of::<u32>()) as u64,
        usage: wgpu::BufferUsages::INDEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn ensure_vertex_capacity(
    device: &wgpu::Device,
    buffer: &mut wgpu::Buffer,
    capacity: &mut usize,
    needed: usize,
) {
    if needed <= *capacity {
        return;
    }
    let new_capacity = needed.next_power_of_two().max(water_grid_vertex_count(16));
    *buffer = create_vertex_buffer(device, new_capacity);
    *capacity = new_capacity;
}

fn ensure_index_capacity(
    device: &wgpu::Device,
    buffer: &mut wgpu::Buffer,
    capacity: &mut usize,
    needed: usize,
) {
    if needed <= *capacity {
        return;
    }
    let new_capacity = needed.next_power_of_two().max(water_grid_index_count(16));
    *buffer = create_index_buffer(device, new_capacity);
    *capacity = new_capacity;
}

/// GPU water state: one group-0 uniform, sRGB/HDR pipelines and one grid.
pub(crate) struct WaterRenderer {
    pipeline: wgpu::RenderPipeline,
    hdr_pipeline: wgpu::RenderPipeline,
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    vertex_buffer: wgpu::Buffer,
    vertex_capacity: usize,
    index_buffer: wgpu::Buffer,
    index_capacity: usize,
    /// Grid size of the currently uploaded index buffer.
    index_quads: Option<u32>,
    index_count: u32,
    vertex_count: usize,
    grid_quads: u32,
    active: bool,
}

impl WaterRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
    ) -> Self {
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-water-uniform"),
            size: WATER_UNIFORM_BYTES as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&WaterUniform::disabled()));
        let bind_group_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-water-bgl"),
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
            label: Some("oncraft-water-bg"),
            layout: &bind_group_layout,
            entries: &[wgpu::BindGroupEntry {
                binding: 0,
                resource: uniform.as_entire_binding(),
            }],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-water-layout"),
            bind_group_layouts: &[Some(&bind_group_layout)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-water-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/water.wgsl").into()),
        });
        let pipeline = create_water_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-water-pipeline",
        );
        let hdr_pipeline = create_water_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-water-hdr-pipeline",
        );
        let vertex_capacity = water_grid_vertex_count(16);
        let index_capacity = water_grid_index_count(16);
        Self {
            pipeline,
            hdr_pipeline,
            uniform,
            bind_group,
            vertex_buffer: create_vertex_buffer(device, vertex_capacity),
            vertex_capacity,
            index_buffer: create_index_buffer(device, index_capacity),
            index_capacity,
            index_quads: None,
            index_count: 0,
            vertex_count: 0,
            grid_quads: 0,
            active: false,
        }
    }

    /// Rebuild and upload the water grid for the current terrain frame.
    ///
    /// Called only after the terrain draw list is known; empty or disabled
    /// water returns with `active = false` and opens no pass.
    pub(crate) fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        frame: &TerrainFrame<'_>,
        elapsed_seconds: f32,
    ) {
        self.active = false;
        self.vertex_count = 0;
        let Some(water_frame) = frame.water_frame() else {
            return;
        };
        let settings = water_frame.settings;
        if !settings.is_effective() {
            return;
        }
        let elapsed = if elapsed_seconds.is_finite() {
            f64::from(elapsed_seconds.max(0.0))
        } else {
            0.0
        };
        let vertices = build_water_vertices(settings, water_frame.camera_origin, elapsed);
        if vertices.is_empty() {
            return;
        }
        ensure_vertex_capacity(
            device,
            &mut self.vertex_buffer,
            &mut self.vertex_capacity,
            vertices.len(),
        );
        queue.write_buffer(&self.vertex_buffer, 0, bytemuck::cast_slice(&vertices));

        let quads = settings.grid_quads;
        if self.index_quads != Some(quads) {
            let indices = water_grid_indices(quads);
            ensure_index_capacity(
                device,
                &mut self.index_buffer,
                &mut self.index_capacity,
                indices.len(),
            );
            queue.write_buffer(&self.index_buffer, 0, bytemuck::cast_slice(&indices));
            self.index_quads = Some(quads);
            self.index_count = indices.len() as u32;
        }

        queue.write_buffer(
            &self.uniform,
            0,
            bytemuck::bytes_of(&WaterUniform::new(&water_frame)),
        );
        self.vertex_count = vertices.len();
        self.grid_quads = quads;
        self.active = true;
    }

    pub(crate) fn clear(&mut self) {
        self.active = false;
        self.vertex_count = 0;
    }

    pub(crate) fn active(&self) -> bool {
        self.active
    }

    pub(crate) fn vertex_count(&self) -> usize {
        self.vertex_count
    }

    pub(crate) fn index_count(&self) -> u32 {
        self.index_count
    }

    pub(crate) fn grid_quads(&self) -> u32 {
        self.grid_quads
    }

    /// Encode the water pass after terrain and vegetation. Both colour and
    /// depth are loaded; depth writes are disabled and alpha blending composites
    /// water over the already drawn scene.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        hdr: bool,
    ) {
        if !self.active || self.index_count == 0 {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-terrain-water"),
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
        pass.set_index_buffer(self.index_buffer.slice(..), wgpu::IndexFormat::Uint32);
        pass.draw_indexed(0..self.index_count, 0, 0..1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn enabled_settings() -> WaterSettings {
        WaterSettings {
            enabled: true,
            water_level: 12.5,
            radius: 100.0,
            grid_quads: 2,
            ..WaterSettings::default()
        }
    }

    #[test]
    fn defaults_are_disabled_and_sanitize_is_idempotent() {
        let default = WaterSettings::default();
        assert!(!default.enabled);
        assert!(!default.is_effective());
        assert_eq!(default, default.sanitized());

        let enabled = enabled_settings();
        assert_eq!(enabled, enabled.sanitized());
        assert!(enabled.is_effective());
    }

    #[test]
    fn sanitize_replaces_non_finite_values_and_clamps_ranges() {
        let sanitized = WaterSettings {
            enabled: true,
            water_level: f32::INFINITY,
            radius: -4.0,
            grid_quads: 0,
            deep_color: [f32::NAN, -1.0, 1_000.0],
            shallow_color: [f32::INFINITY, 0.5, -0.1],
            opacity: 9.0,
            wave_amplitude: f32::NAN,
            wave_frequency: f32::INFINITY,
            wave_speed: -3.0,
            fresnel_strength: f32::NAN,
            sun_specular: 1_000.0,
            fog_density: -1.0,
            fog_height_falloff: f32::NAN,
        }
        .sanitized();
        let default = WaterSettings::default();
        assert_eq!(default.water_level, sanitized.water_level);
        assert_eq!(0.0, sanitized.radius);
        assert_eq!(1, sanitized.grid_quads);
        assert_eq!(default.deep_color[0], sanitized.deep_color[0]);
        assert_eq!(0.0, sanitized.deep_color[1]);
        assert_eq!(MAX_WATER_COLOR, sanitized.deep_color[2]);
        assert_eq!(0.0, sanitized.shallow_color[2]);
        assert_eq!(1.0, sanitized.opacity);
        assert_eq!(default.wave_amplitude, sanitized.wave_amplitude);
        assert_eq!(default.wave_frequency, sanitized.wave_frequency);
        assert_eq!(0.0, sanitized.wave_speed);
        assert_eq!(default.fresnel_strength, sanitized.fresnel_strength);
        assert_eq!(MAX_WATER_SUN_SPECULAR, sanitized.sun_specular);
        assert_eq!(0.0, sanitized.fog_density);
        assert_eq!(default.fog_height_falloff, sanitized.fog_height_falloff);
        assert!(
            !sanitized.is_effective(),
            "a sanitized zero radius disables the grid"
        );

        let zero_radius = WaterSettings {
            radius: 0.0,
            ..enabled_settings()
        };
        assert!(!zero_radius.is_effective());
    }

    #[test]
    fn grid_counts_follow_the_quad_setting() {
        assert_eq!(1, water_grid_vertex_count(0));
        assert_eq!(0, water_grid_index_count(0));
        assert_eq!(9, water_grid_vertex_count(2));
        assert_eq!(24, water_grid_index_count(2));
        assert_eq!(16_641, water_grid_vertex_count(DEFAULT_WATER_GRID_QUADS));
        assert_eq!(98_304, water_grid_index_count(DEFAULT_WATER_GRID_QUADS));

        let indices = water_grid_indices(2);
        assert_eq!(24, indices.len());
        assert_eq!(
            vec![0, 1, 3, 1, 4, 3, 1, 2, 4, 2, 5, 4, 3, 4, 6, 4, 7, 6, 4, 5, 7, 5, 8, 7],
            indices
        );
        assert!(indices.iter().all(|index| *index < 9));
    }

    #[test]
    fn mesh_has_finite_wave_positions_and_unit_normals() {
        let settings = WaterSettings {
            grid_quads: 8,
            wave_amplitude: 1.5,
            ..enabled_settings()
        };
        let mesh = build_water_mesh(settings, [15_900.0, 240.0, 15_900.0], 3.0);
        assert_eq!(water_grid_vertex_count(8), mesh.vertex_count());
        assert_eq!(water_grid_index_count(8), mesh.index_count());
        for vertex in &mesh.vertices {
            assert!(vertex.position.iter().all(|value| value.is_finite()));
            assert!(vertex.normal.iter().all(|value| value.is_finite()));
            let length = (vertex.normal[0] * vertex.normal[0]
                + vertex.normal[1] * vertex.normal[1]
                + vertex.normal[2] * vertex.normal[2])
                .sqrt();
            assert!(
                (length - 1.0).abs() < 1e-4,
                "water normal must be unit length, got {length}"
            );
            assert!(vertex.normal[1] > 0.0, "water normal must point up");
        }
    }

    #[test]
    fn waves_are_deterministic_and_repeatable() {
        let settings = WaterSettings {
            grid_quads: 4,
            wave_amplitude: 2.0,
            ..enabled_settings()
        };
        let left = build_water_mesh(settings, [1_234.5, 100.0, -987.25], 7.5);
        let right = build_water_mesh(settings, [1_234.5, 100.0, -987.25], 7.5);
        assert_eq!(left, right);

        let first = water_wave(500.0, -200.0, 2.0, &settings);
        let second = water_wave(500.0, -200.0, 2.0, &settings);
        assert_eq!(first, second);
        assert!(first.0.is_finite());
        assert!(first.1.iter().all(|value| value.is_finite()));

        // A different time changes the wave.
        let later = water_wave(500.0, -200.0, 2.5, &settings);
        assert_ne!(first, later);

        // Non-finite inputs fall back instead of producing NaN.
        let rebound = water_wave(f64::NAN, f64::INFINITY, f64::NAN, &settings);
        assert!(rebound.0.is_finite());
        assert!(rebound.1.iter().all(|value| value.is_finite()));
    }

    #[test]
    fn flat_water_packs_camera_relative_metres_in_f64() {
        let settings = WaterSettings {
            // Zero amplitude isolates geometry precision from world-anchored
            // wave phases.
            wave_amplitude: 0.0,
            radius: 100.0,
            grid_quads: 2,
            water_level: 12.5,
            ..enabled_settings()
        };
        let camera = [15_900.0, 240.0, 15_900.0];
        let mesh = build_water_mesh(settings, camera, 0.0);
        let last = mesh.vertices.last().expect("grid vertices");
        assert_eq!([100.0, -227.5, 100.0], last.position);

        let first = mesh.vertices.first().expect("grid vertices");
        assert_eq!([-100.0, -227.5, -100.0], first.position);
        assert_eq!([0.0, 0.0], first.uv);
        assert_eq!([1.0, 1.0], last.uv);

        // A centimetre offset must survive the f64 subtraction at 16 km.
        let offset = build_water_vertices(
            WaterSettings {
                radius: 0.0,
                ..settings
            },
            camera,
            0.0,
        );
        assert!(offset.is_empty(), "zero radius disables the grid");

        let mesh = build_water_mesh(
            WaterSettings {
                radius: 0.01,
                grid_quads: 1,
                ..settings
            },
            [15_900.01, 240.0, 15_900.0],
            0.0,
        );
        assert_eq!(4, mesh.vertex_count());
        let right_edge = mesh.vertices[1].position[0];
        assert!(
            (right_edge - 0.01).abs() < 1e-4,
            "expected 0.01 m relative edge, got {right_edge}"
        );
    }

    #[test]
    fn vertex_and_uniform_layouts_are_16_byte_aligned() {
        assert_eq!(32, std::mem::size_of::<WaterVertex>());
        assert_eq!(WATER_VERTEX_BYTES, std::mem::size_of::<WaterVertex>());
        assert_eq!(16, std::mem::align_of::<WaterVertex>());
        assert_eq!(0, std::mem::offset_of!(WaterVertex, position));
        assert_eq!(12, std::mem::offset_of!(WaterVertex, normal));
        assert_eq!(24, std::mem::offset_of!(WaterVertex, uv));

        let layout = water_vertex_layout();
        assert_eq!(WATER_VERTEX_BYTES as u64, layout.array_stride);
        assert_eq!(wgpu::VertexStepMode::Vertex, layout.step_mode);
        let offsets: Vec<u64> = WATER_VERTEX_ATTRIBUTES
            .iter()
            .map(|attribute| attribute.offset)
            .collect();
        assert_eq!(vec![0, 12, 24], offsets);
        let locations: Vec<u32> = WATER_VERTEX_ATTRIBUTES
            .iter()
            .map(|attribute| attribute.shader_location)
            .collect();
        assert_eq!(vec![0, 1, 2], locations);

        assert_eq!(240, std::mem::size_of::<WaterUniform>());
        assert_eq!(WATER_UNIFORM_BYTES, std::mem::size_of::<WaterUniform>());
        assert_eq!(0, WATER_UNIFORM_BYTES % 16);
        assert_eq!(16, std::mem::align_of::<WaterUniform>());
        assert_eq!(0, std::mem::offset_of!(WaterUniform, view_proj));
        assert_eq!(64, std::mem::offset_of!(WaterUniform, camera_origin));
        assert_eq!(80, std::mem::offset_of!(WaterUniform, light_direction));
        assert_eq!(96, std::mem::offset_of!(WaterUniform, light_color));
        assert_eq!(112, std::mem::offset_of!(WaterUniform, deep_color));
        assert_eq!(128, std::mem::offset_of!(WaterUniform, shallow_color));
        assert_eq!(144, std::mem::offset_of!(WaterUniform, sky_zenith));
        assert_eq!(160, std::mem::offset_of!(WaterUniform, sky_horizon));
        assert_eq!(176, std::mem::offset_of!(WaterUniform, fog_color));
        assert_eq!(192, std::mem::offset_of!(WaterUniform, params0));
        assert_eq!(208, std::mem::offset_of!(WaterUniform, params1));
        assert_eq!(224, std::mem::offset_of!(WaterUniform, params2));
    }

    #[test]
    fn uniform_packs_settings_and_stays_finite() {
        let settings = WaterSettings {
            enabled: true,
            water_level: 42.0,
            opacity: 0.6,
            fresnel_strength: 2.0,
            sun_specular: 3.0,
            wave_amplitude: 1.25,
            wave_frequency: 0.2,
            wave_speed: 4.0,
            fog_density: 0.01,
            fog_height_falloff: 0.02,
            radius: 512.0,
            ..WaterSettings::default()
        };
        let frame = WaterFrame {
            view_proj: Mat4::IDENTITY,
            camera_origin: [16_000.0, 420.0, 16_000.0],
            settings,
            light_direction: [0.0, 1.0, 0.0],
            light_color: [2.0, 2.0, 2.0],
            sky_zenith: DEFAULT_WATER_SKY_ZENITH,
            sky_horizon: DEFAULT_WATER_SKY_HORIZON,
            fog_color: DEFAULT_WATER_FOG_COLOR,
        };
        let uniform = frame.uniform();
        assert_eq!([42.0, 0.6, 2.0, 3.0], uniform.params0);
        assert_eq!([1.25, 0.2, 4.0, 0.0], uniform.params1);
        assert_eq!([0.01, 0.02, 512.0, 1.0], uniform.params2);
        assert_eq!([16_000.0, 420.0, 16_000.0, 0.0], uniform.camera_origin);
        assert_eq!([2.0, 2.0, 2.0, 1.0], uniform.light_color);
        assert!(uniform
            .view_proj
            .iter()
            .flatten()
            .chain(uniform.camera_origin.iter())
            .chain(uniform.light_direction.iter())
            .chain(uniform.light_color.iter())
            .chain(uniform.deep_color.iter())
            .chain(uniform.shallow_color.iter())
            .chain(uniform.sky_zenith.iter())
            .chain(uniform.sky_horizon.iter())
            .chain(uniform.fog_color.iter())
            .chain(uniform.params0.iter())
            .chain(uniform.params1.iter())
            .chain(uniform.params2.iter())
            .all(|value| value.is_finite()));

        let disabled = WaterUniform::disabled();
        assert_eq!(0.0, disabled.params2[3]);
    }

    #[test]
    fn disabled_settings_build_no_grid() {
        let settings = WaterSettings {
            grid_quads: 8,
            ..WaterSettings::default()
        };
        let mesh = build_water_mesh(settings, [0.0; 3], 0.0);
        assert!(mesh.vertices.is_empty());
        assert!(mesh.indices.is_empty());
    }
}
