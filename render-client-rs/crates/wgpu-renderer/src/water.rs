//! Opt-in camera-centred water plane for terrain scenes.
//!
//! The slice adds one deterministic grid at a world water level, driven by the
//! existing [`TerrainFrame`] camera, directional light and (optional)
//! [`AtmosphereSettings`](crate::atmosphere::AtmosphereSettings) sky colours.
//! It also adds one resolved scene-colour texture (a copy of the already shaded
//! colour, see below) used for screen-space reflection/refraction. There is no
//! second camera, light, observation pass or planar reflection.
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
//! approximate sky reflection (zenith/horizon plus a sun glow) with a
//! physically shaped Schlick Fresnel term, adds a Blinn-Phong sun highlight and
//! applies the same exponential height fog as terrain. Output is linear radiance
//! plus a depth-dependent alpha; the pass uses standard alpha blending and
//! writes no depth, so terrain and vegetation in the shared depth buffer occlude
//! it correctly.
//!
//! ## Depth-aware refraction and foam
//!
//! Group 1 binds the shared scene `Depth32Float` texture (as a read-only depth
//! attachment in the same pass), a non-filtering sampler and the camera-relative
//! inverse view-projection. For every water fragment the shader samples the
//! scene depth, reconstructs the camera-relative scene position under the water
//! and computes
//!
//! ```text
//! thickness = water_surface_y - scene_y   (metres, clamped to >= 0)
//! ```
//!
//! A background depth (`1.0`) or a degenerate reconstruction falls back to the
//! deep-water thickness, so the shader never produces NaN. Thickness drives a
//! shallow tint and a transparent-to-opaque alpha ramp (`refraction_depth`,
//! `refraction_strength`) plus a deterministic wave-modulated foam band
//! (`foam_thickness`, `foam_strength`, `foam_color`). The depth sample is
//! displaced slightly by the wave normal; the same distorted UV feeds the
//! screen-space colour refraction described below.
//!
//! ## Screen-space reflection/refraction and LOD
//!
//! Before the water pass the renderer copies the already-shaded terrain,
//! vegetation and space colour into a dedicated sampled texture
//! ([`WaterSceneColor`]). Water therefore never samples the colour target it is
//! writing; the copy is a plain [`wgpu::CommandEncoder::copy_texture_to_texture`]
//! into `TEXTURE_BINDING | COPY_DST`, with no second camera or light. Group 2
//! binds that resolved colour and a linear clamp sampler. Group 0 and group 1
//! (depth) keep their contents, and terrain/vegetation groups are untouched.
//!
//! The shader distorts the fragment UV by the wave normal, samples the scene
//! colour for a Fresnel-weighted reflection and a thin-water refraction tint,
//! and validates both the UV bounds and the resolved depth. Out-of-screen UVs or
//! a background depth fall back to the previous sky/sun reflection and deep-water
//! colour, so SSR can never introduce garbage. Thickness still drives the
//! shallow tint, alpha ramp and shoreline foam exactly as before.
//!
//! The grid keeps `grid_quads²` quads but no longer ends at `radius`. `radius`
//! is the dense inner ring; `lod_rings` graded annuli continue to
//! `outer_radius` with geometrically growing cells, and the fragment alpha fades
//! out over the last third of `outer_radius`. Positions are still
//! `world - camera_origin` in `f64` and waves remain world-anchored.
//!
//! There are no planar reflections, a second camera/light, underwater rendering
//! or water shadows in this slice.

use bytemuck::{Pod, Zeroable};
use glam::Mat4;

use crate::pbr::DirectionalLight;
use crate::terrain_render::TerrainFrame;

/// Default number of quads per grid side.
pub const DEFAULT_WATER_GRID_QUADS: u32 = 128;

/// Largest grid side accepted by [`WaterSettings::sanitized`].
pub const MAX_WATER_GRID_QUADS: u32 = 256;

/// Default radius of the dense inner ring of the camera-centred water plane.
pub const DEFAULT_WATER_RADIUS: f32 = 2_048.0;

/// Default outer radius of the graded water LOD mesh in metres. Far beyond the
/// old hard 2 km edge and well into the exponential fog.
pub const DEFAULT_WATER_OUTER_RADIUS: f32 = 16_384.0;

/// Default number of nested LOD rings between `radius` and `outer_radius`.
pub const DEFAULT_WATER_LOD_RINGS: u32 = 4;

/// Largest accepted number of nested LOD rings.
pub const MAX_WATER_LOD_RINGS: u32 = 8;

/// Largest accepted water radius in metres.
pub const MAX_WATER_RADIUS: f32 = 65_536.0;

/// Screen-space UV scale applied to the wave normal for the depth-refraction
/// sample. Mirrored by `water.wgsl`.
pub const WATER_REFRACTION_UV_SCALE: f32 = 0.012;

/// Screen-space UV scale applied to the wave normal for the colour reflection
/// sample. Mirrored by `water.wgsl`.
pub const WATER_REFLECTION_UV_SCALE: f32 = 0.050;

/// Smallest/largest valid screen UV accepted by the SSR/refraction guards.
pub const WATER_SCREEN_UV_MARGIN: f32 = 0.001;

/// Depth values at or above this are treated as background (sky) samples.
pub const WATER_BACKGROUND_DEPTH: f32 = 0.999_999;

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

/// Largest accepted depth at which thin water becomes fully deep-tinted.
pub const MAX_WATER_REFRACTION_DEPTH: f32 = 4_096.0;

/// Smallest accepted depth ramp; keeps the shader division/smoothstep stable.
pub const MIN_WATER_REFRACTION_DEPTH: f32 = 0.05;

/// Largest accepted foam band width in metres.
pub const MAX_WATER_FOAM_THICKNESS: f32 = 4_096.0;

/// Largest accepted Schlick exponent.
pub const MAX_WATER_FRESNEL_POWER: f32 = 16.0;

/// Largest accepted sky-reflection multiplier.
pub const MAX_WATER_REFLECTION_STRENGTH: f32 = 8.0;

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
    /// Radius of the dense inner ring of the camera-centred grid in metres.
    /// `0` disables the plane.
    pub radius: f32,
    /// Outer radius of the graded LOD mesh in metres. Clamped to at least
    /// [`Self::radius`]; the shader fades alpha over the last third.
    pub outer_radius: f32,
    /// Number of nested LOD rings between `radius` and `outer_radius`.
    pub lod_rings: u32,
    /// Quads per grid side. `1` is the smallest usable grid.
    pub grid_quads: u32,
    /// Linear RGB colour of deep water.
    pub deep_color: [f32; 3],
    /// Linear RGB colour of shallow water at steep view angles.
    pub shallow_color: [f32; 3],
    /// Water thickness in metres at which the body reaches its deep colour and
    /// full opacity. Thinner water is lighter and more transparent.
    pub refraction_depth: f32,
    /// How strongly thin water lowers alpha, `0..=1`; `0` keeps the previous
    /// constant-opacity response.
    pub refraction_strength: f32,
    /// Width of the shoreline foam band in metres. `0` disables foam.
    pub foam_thickness: f32,
    /// Foam intensity in `0..=1`.
    pub foam_strength: f32,
    /// Linear RGB colour of shoreline foam.
    pub foam_color: [f32; 3],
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
    /// Normal-incidence reflectance `F0` used by Schlick, `0..=1`.
    pub fresnel_base: f32,
    /// Schlick exponent; physically 5, larger values tighten the grazing lobe.
    pub fresnel_power: f32,
    /// Multiplier on the reflected sky radiance.
    pub reflection_strength: f32,
    /// Multiplier on the Blinn-Phong sun highlight.
    pub sun_specular: f32,
    /// Multiplier `0..=1` on the screen-space scene-colour reflection.
    pub scene_reflection_strength: f32,
    /// Multiplier `0..=1` on the screen-space scene-colour refraction tint.
    pub scene_refraction_strength: f32,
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
        let radius = sanitize_scalar(self.radius, default.radius, 0.0, MAX_WATER_RADIUS);
        let outer_radius = sanitize_scalar(
            self.outer_radius,
            default.outer_radius,
            0.0,
            MAX_WATER_RADIUS,
        )
        .max(radius);
        Self {
            enabled: self.enabled,
            water_level: sanitize_scalar(
                self.water_level,
                default.water_level,
                -MAX_WATER_LEVEL_ABS,
                MAX_WATER_LEVEL_ABS,
            ),
            radius,
            outer_radius,
            lod_rings: self.lod_rings.clamp(1, MAX_WATER_LOD_RINGS),
            grid_quads: self.grid_quads.clamp(1, MAX_WATER_GRID_QUADS),
            deep_color: sanitize_color(self.deep_color, default.deep_color),
            shallow_color: sanitize_color(self.shallow_color, default.shallow_color),
            refraction_depth: sanitize_scalar(
                self.refraction_depth,
                default.refraction_depth,
                MIN_WATER_REFRACTION_DEPTH,
                MAX_WATER_REFRACTION_DEPTH,
            ),
            refraction_strength: sanitize_scalar(
                self.refraction_strength,
                default.refraction_strength,
                0.0,
                1.0,
            ),
            foam_thickness: sanitize_scalar(
                self.foam_thickness,
                default.foam_thickness,
                0.0,
                MAX_WATER_FOAM_THICKNESS,
            ),
            foam_strength: sanitize_scalar(self.foam_strength, default.foam_strength, 0.0, 1.0),
            foam_color: sanitize_color(self.foam_color, default.foam_color),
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
            fresnel_base: sanitize_scalar(self.fresnel_base, default.fresnel_base, 0.0, 1.0),
            fresnel_power: sanitize_scalar(
                self.fresnel_power,
                default.fresnel_power,
                1.0,
                MAX_WATER_FRESNEL_POWER,
            ),
            reflection_strength: sanitize_scalar(
                self.reflection_strength,
                default.reflection_strength,
                0.0,
                MAX_WATER_REFLECTION_STRENGTH,
            ),
            sun_specular: sanitize_scalar(
                self.sun_specular,
                default.sun_specular,
                0.0,
                MAX_WATER_SUN_SPECULAR,
            ),
            scene_reflection_strength: sanitize_scalar(
                self.scene_reflection_strength,
                default.scene_reflection_strength,
                0.0,
                1.0,
            ),
            scene_refraction_strength: sanitize_scalar(
                self.scene_refraction_strength,
                default.scene_refraction_strength,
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
            outer_radius: DEFAULT_WATER_OUTER_RADIUS,
            lod_rings: DEFAULT_WATER_LOD_RINGS,
            grid_quads: DEFAULT_WATER_GRID_QUADS,
            deep_color: [0.012, 0.055, 0.095],
            shallow_color: [0.055, 0.24, 0.28],
            refraction_depth: 8.0,
            refraction_strength: 0.75,
            foam_thickness: 2.5,
            foam_strength: 0.55,
            foam_color: [0.78, 0.86, 0.90],
            opacity: 0.85,
            wave_amplitude: 0.6,
            wave_frequency: 0.08,
            wave_speed: 1.2,
            fresnel_strength: 1.0,
            fresnel_base: 0.02,
            fresnel_power: 5.0,
            reflection_strength: 1.15,
            sun_specular: 1.5,
            scene_reflection_strength: 0.85,
            scene_refraction_strength: 0.6,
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

/// Outer radii of the nested LOD rings, innermost first.
///
/// The dense inner ring ends at `settings.radius`; the returned list continues
/// geometrically to `settings.outer_radius`, one entry per [`WaterSettings::lod_rings`]
/// band. A sanitized `lod_rings = 1` returns just `outer_radius`.
pub fn water_lod_ring_radii(settings: WaterSettings) -> Vec<f32> {
    let settings = settings.sanitized();
    let rings = settings.lod_rings.max(1);
    let radius = f64::from(settings.radius);
    let outer = f64::from(settings.outer_radius).max(radius);
    let mut radii = Vec::with_capacity(rings as usize);
    for index in 0..rings {
        let value = if rings == 1 {
            outer
        } else if index == 0 {
            radius
        } else {
            radius * (outer / radius).powf(f64::from(index) / f64::from(rings - 1))
        };
        radii.push(finite_or_f64(value, outer) as f32);
    }
    radii
}

/// Number of nested LOD rings between the dense radius and the outer edge.
pub fn water_lod_ring_count(settings: WaterSettings) -> u32 {
    settings.sanitized().lod_rings
}

fn finite_or_f64(value: f64, fallback: f64) -> f64 {
    if value.is_finite() {
        value
    } else {
        fallback
    }
}

/// Piecewise-linear distance from the camera centre for a normalized radial
/// parameter `t` in `0..=1`.
///
/// The first band (half of the parameter range) maps to the dense
/// `[0, radius]` region, then each outer ring receives half of the remaining
/// parameter range. Cell size therefore doubles per ring while the grid keeps
/// the same `(grid_quads + 1)²` topology.
fn water_radial_offset(t: f64, radius: f64, outer: f64, rings: u32) -> f64 {
    let t = t.clamp(0.0, 1.0);
    let rings = rings.max(1);
    let mut t0 = 0.0;
    let mut previous = 0.0;
    for index in 0..rings {
        let share = if index + 1 == rings {
            1.0 - t0
        } else {
            0.5_f64.powi(index as i32 + 1)
        };
        let t1 = (t0 + share).min(1.0);
        let radius_end = if rings == 1 {
            outer
        } else if index == 0 {
            radius
        } else {
            radius * (outer / radius).powf(f64::from(index) / f64::from(rings - 1))
        };
        if t <= t1 || index + 1 == rings {
            let local = if t1 > t0 {
                ((t - t0) / (t1 - t0)).clamp(0.0, 1.0)
            } else {
                1.0
            };
            return previous + (radius_end - previous) * local;
        }
        t0 = t1;
        previous = radius_end;
    }
    outer
}

/// Camera-relative offset on one grid axis for line `index` of `quads`.
fn water_axis_offset(index: u32, quads: u32, settings: &WaterSettings) -> f64 {
    let quads = quads.max(1);
    let u = -1.0 + 2.0 * f64::from(index) / f64::from(quads);
    let sign = if u < 0.0 { -1.0 } else { 1.0 };
    let radial = water_radial_offset(
        u.abs(),
        f64::from(settings.radius),
        f64::from(settings.outer_radius),
        settings.lod_rings,
    );
    sign * radial
}

/// `true` when `uv` is finite and strictly inside the screen guard.
///
/// Mirrors `screen_uv_valid` in `water.wgsl`; CPU tools and tests use it to
/// prove the SSR/refraction fallbacks.
pub fn water_screen_uv_in_bounds(uv: [f32; 2]) -> bool {
    uv.iter().all(|value| value.is_finite())
        && uv[0] >= WATER_SCREEN_UV_MARGIN
        && uv[0] <= 1.0 - WATER_SCREEN_UV_MARGIN
        && uv[1] >= WATER_SCREEN_UV_MARGIN
        && uv[1] <= 1.0 - WATER_SCREEN_UV_MARGIN
}

/// Normal-driven screen-space UV used for the scene-colour sample.
///
/// Returns `None` when the distorted UV leaves the screen guard, which is the
/// shader's fallback trigger. `strength` and `scale` are clamped/validated.
pub fn water_distorted_screen_uv(
    fragment_uv: [f32; 2],
    normal: [f32; 3],
    strength: f32,
    scale: f32,
) -> Option<[f32; 2]> {
    if !fragment_uv.iter().all(|value| value.is_finite())
        || !normal.iter().all(|value| value.is_finite())
        || !strength.is_finite()
        || !scale.is_finite()
    {
        return None;
    }
    let strength = strength.clamp(0.0, 1.0);
    let uv = [
        fragment_uv[0] + normal[0] * strength * scale,
        fragment_uv[1] + normal[2] * strength * scale,
    ];
    water_screen_uv_in_bounds(uv).then_some(uv)
}

/// `true` when a sampled scene depth can be used for SSR/refraction.
///
/// Background depth (`>= WATER_BACKGROUND_DEPTH`), negative probes and
/// non-finite values are rejected so the shader keeps the sky fallback.
pub fn water_depth_sample_valid(depth: f32) -> bool {
    depth.is_finite() && (0.0..WATER_BACKGROUND_DEPTH).contains(&depth)
}

/// A copyable scene-colour source for the resolve texture.
///
/// The renderer passes the already-shaded colour target (offscreen sRGB or the
/// HDR target) here. Water copies it with `copy_texture_to_texture` before its
/// own pass, so the fragment shader samples a texture it never writes.
#[derive(Clone, Copy)]
pub(crate) struct WaterSceneColor<'a> {
    pub texture: &'a wgpu::Texture,
    pub format: wgpu::TextureFormat,
    pub width: u32,
    pub height: u32,
}

/// Optional scene targets for one water frame.
///
/// The depth view is always required (the water pass samples and tests it);
/// scene colour is present only when the current target advertises `COPY_SRC`,
/// and the projection override is set by the TAA path.
pub(crate) struct WaterFrameInputs<'a> {
    pub depth_view: &'a wgpu::TextureView,
    pub scene_color: Option<WaterSceneColor<'a>>,
    pub view_proj_override: Option<Mat4>,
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

/// Group 1: inverse view-projection, the shared scene depth and a
/// non-filtering sampler.
///
/// The depth texture is also the pass's read-only depth attachment. wgpu allows
/// that combination on backends with `READ_ONLY_DEPTH_STENCIL` (Vulkan does), so
/// the water pass samples the scene depth it is tested against without a copy.
fn water_depth_bind_group_layout_entries() -> [wgpu::BindGroupLayoutEntry; 3] {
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
                view_dimension: wgpu::TextureViewDimension::D2,
                multisampled: false,
            },
            count: None,
        },
        wgpu::BindGroupLayoutEntry {
            binding: 2,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::NonFiltering),
            count: None,
        },
    ]
}

fn create_water_depth_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    uniform: &wgpu::Buffer,
    depth_view: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-water-depth-bg"),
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

/// Group 2: the resolved scene colour and a linear clamp sampler.
///
/// The texture is filled by a `copy_texture_to_texture` before the water pass,
/// so water samples a texture it never writes. The same layout always exists;
/// without a copyable target the renderer binds a 1x1 black fallback and the
/// uniform flag disables SSR.
fn water_resolve_bind_group_layout_entries() -> [wgpu::BindGroupLayoutEntry; 2] {
    [
        wgpu::BindGroupLayoutEntry {
            binding: 0,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty: wgpu::BindingType::Texture {
                sample_type: wgpu::TextureSampleType::Float { filterable: true },
                view_dimension: wgpu::TextureViewDimension::D2,
                multisampled: false,
            },
            count: None,
        },
        wgpu::BindGroupLayoutEntry {
            binding: 1,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
            count: None,
        },
    ]
}

fn create_water_resolve_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    view: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
    label: &str,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some(label),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::TextureView(view),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::Sampler(sampler),
            },
        ],
    })
}

/// Resolve texture descriptor: sampled after the copy, never rendered to.
pub(crate) fn water_resolve_texture_descriptor(
    format: wgpu::TextureFormat,
    width: u32,
    height: u32,
) -> wgpu::TextureDescriptor<'static> {
    wgpu::TextureDescriptor {
        label: Some("oncraft-water-scene-resolve"),
        size: wgpu::Extent3d {
            width: width.max(1),
            height: height.max(1),
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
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
    [-std::f64::consts::FRAC_1_SQRT_2, -0.707_106_781_186_547_5],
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

/// Largest water column accepted by the CPU thickness helper (metres).
pub const MAX_WATER_THICKNESS: f32 = 1_000_000.0;

fn smoothstep(edge0: f32, edge1: f32, value: f32) -> f32 {
    // `partial_cmp` keeps the NaN contract of the previous `!(edge1 > edge0)`:
    // an unordered edge is treated as an invalid ramp, not as "greater".
    if edge1.partial_cmp(&edge0) != Some(std::cmp::Ordering::Greater) || !value.is_finite() {
        return 0.0;
    }
    let t = ((value - edge0) / (edge1 - edge0)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

/// Vertical water column in metres between the water surface and the scene.
///
/// `surface_relative_y` and `scene_relative_y` are camera-relative metres. A
/// background depth (or a non-finite reconstruction) returns
/// `deep_fallback`, so the shader treats open water as deep. The result is
/// always finite and non-negative.
pub fn water_thickness(
    surface_relative_y: f32,
    scene_relative_y: f32,
    background: bool,
    deep_fallback: f32,
) -> f32 {
    let fallback = if deep_fallback.is_finite() {
        deep_fallback.clamp(0.0, MAX_WATER_THICKNESS)
    } else {
        0.0
    };
    if background {
        return fallback;
    }
    let thickness = surface_relative_y - scene_relative_y;
    if thickness.is_finite() {
        thickness.clamp(0.0, MAX_WATER_THICKNESS)
    } else {
        fallback
    }
}

/// `0` in infinitely thin water, `1` once the column reaches `refraction_depth`.
///
/// This is the same smoothstep the shader applies to the reconstructed
/// thickness; it drives both the shallow tint and the alpha ramp.
pub fn water_depth_fade(thickness: f32, refraction_depth: f32) -> f32 {
    if !thickness.is_finite() {
        return 1.0;
    }
    let depth = if refraction_depth.is_finite() {
        refraction_depth.clamp(MIN_WATER_REFRACTION_DEPTH, MAX_WATER_REFRACTION_DEPTH)
    } else {
        MIN_WATER_REFRACTION_DEPTH
    };
    smoothstep(0.0, depth, thickness.max(0.0))
}

/// Deterministic wave/noise modulation for the foam band, `0..=1`.
///
/// Two stable sine octaves in world XZ and elapsed seconds. There is no RNG or
/// wall clock: the same world position and time always produce the same value.
pub fn water_foam_noise(world_x: f64, world_z: f64, elapsed_seconds: f64) -> f32 {
    let x = sanitize_finite(world_x);
    let z = sanitize_finite(world_z);
    let time = sanitize_finite(elapsed_seconds);
    let cross = (x * 0.9 + time * 0.8).sin() * (z * 1.1 - time * 0.6).cos();
    let diagonal = ((x + z) * 1.9 - time * 1.3).sin();
    let first = 0.5 + 0.5 * cross;
    let second = 0.5 + 0.5 * diagonal;
    (0.65 * first + 0.35 * second).clamp(0.0, 1.0) as f32
}

/// Shoreline foam coverage, `0..=1`.
///
/// The band is wide near thickness `0` and fades to zero at `foam_thickness`.
/// `noise` (see [`water_foam_noise`]) breaks up the band deterministically;
/// `foam_thickness <= 0` or `foam_strength == 0` disables it.
pub fn water_foam_amount(
    thickness: f32,
    foam_thickness: f32,
    foam_strength: f32,
    noise: f32,
) -> f32 {
    if !thickness.is_finite()
        || !foam_thickness.is_finite()
        || !foam_strength.is_finite()
        || foam_thickness <= 0.0
        || foam_strength <= 0.0
    {
        return 0.0;
    }
    let band = 1.0
        - smoothstep(
            foam_thickness * 0.5,
            foam_thickness.clamp(0.0, MAX_WATER_FOAM_THICKNESS),
            thickness.max(0.0),
        );
    let modulation = if noise.is_finite() {
        0.35 + 0.65 * noise.clamp(0.0, 1.0)
    } else {
        0.35
    };
    (band * foam_strength.clamp(0.0, 1.0) * modulation).clamp(0.0, 1.0)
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
    let water_level = f64::from(settings.water_level);
    let mut vertices = Vec::with_capacity(water_grid_vertex_count(quads));
    for z in 0..=quads {
        let offset_z = water_axis_offset(z, quads, &settings);
        let world_z = camera[2] + offset_z;
        let v = f64::from(z) / f64::from(quads);
        for x in 0..=quads {
            let offset_x = water_axis_offset(x, quads, &settings);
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

/// Group-1 uniform: the camera-relative inverse view-projection used to
/// reconstruct scene positions from the shared depth texture.
///
/// The matrix is 64 bytes, a multiple of 16. A singular or non-finite
/// projection falls back to the identity, and the shader still clamps every
/// reconstruction, so the matrix can never introduce NaN into the water colour.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct WaterDepthUniform {
    pub inverse_view_proj: [[f32; 4]; 4],
}

/// Size of [`WaterDepthUniform`] in bytes: 64.
pub const WATER_DEPTH_UNIFORM_BYTES: usize = std::mem::size_of::<WaterDepthUniform>();

impl WaterDepthUniform {
    /// Invert the camera-relative view-projection without ever emitting NaN.
    pub fn new(view_proj: Mat4) -> Self {
        let inverse = view_proj.inverse();
        let finite = inverse
            .to_cols_array()
            .iter()
            .all(|value| value.is_finite());
        let matrix = if finite { inverse } else { Mat4::IDENTITY };
        Self {
            inverse_view_proj: matrix.to_cols_array_2d(),
        }
    }

    /// Defined disabled uniform bound before the first water frame.
    pub fn disabled() -> Self {
        Self::new(Mat4::IDENTITY)
    }
}

impl Default for WaterDepthUniform {
    fn default() -> Self {
        Self::disabled()
    }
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

    /// Pack the CPU payload into the group-0 GPU uniform at time `0`.
    pub fn uniform(&self) -> WaterUniform {
        self.uniform_at(0.0)
    }

    /// Pack the group-0 uniform with the elapsed time used by foam noise.
    pub fn uniform_at(&self, elapsed_seconds: f32) -> WaterUniform {
        WaterUniform::new(self, elapsed_seconds)
    }

    /// Pack the group-1 inverse view-projection uniform.
    pub fn depth_uniform(&self) -> WaterDepthUniform {
        WaterDepthUniform::new(self.view_proj)
    }
}

/// GPU uniform for the water pass. Every member after the matrix is a `vec4`,
/// so the Rust and WGSL layouts are 16-byte aligned: 64 bytes of matrix plus
/// fourteen rows = 288 bytes.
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
    /// Linear RGB shoreline foam colour, `w` unused.
    pub foam_color: [f32; 4],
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
    /// `x` fog density, `y` height falloff, `z` outer LOD radius, `w` enabled.
    pub params2: [f32; 4],
    /// `x` refraction depth, `y` refraction strength, `z` foam thickness,
    /// `w` foam strength.
    pub params3: [f32; 4],
    /// `x` Fresnel `F0`, `y` Schlick exponent, `z` reflection strength,
    /// `w` elapsed seconds for foam noise.
    pub params4: [f32; 4],
    /// `x` scene-reflection strength, `y` scene-refraction strength,
    /// `z` reserved, `w` scene-colour resolve active flag.
    pub params5: [f32; 4],
}

/// Size of [`WaterUniform`] in bytes: 304, a multiple of 16.
pub const WATER_UNIFORM_BYTES: usize = std::mem::size_of::<WaterUniform>();

impl WaterUniform {
    /// Pack a sanitized water frame with the elapsed time for foam noise. All
    /// scalar fields are finite.
    pub fn new(frame: &WaterFrame, elapsed_seconds: f32) -> Self {
        let settings = frame.settings.sanitized();
        let elapsed = if elapsed_seconds.is_finite() {
            elapsed_seconds.max(0.0)
        } else {
            0.0
        };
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
            foam_color: color4(settings.foam_color),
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
                settings.outer_radius,
                if settings.enabled { 1.0 } else { 0.0 },
            ],
            params3: [
                settings.refraction_depth,
                settings.refraction_strength,
                settings.foam_thickness,
                settings.foam_strength,
            ],
            params4: [
                settings.fresnel_base,
                settings.fresnel_power,
                settings.reflection_strength,
                elapsed,
            ],
            params5: [
                settings.scene_reflection_strength,
                settings.scene_refraction_strength,
                0.0,
                0.0,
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
            foam_color: color4(settings.foam_color),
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
                settings.outer_radius,
                0.0,
            ],
            params3: [
                settings.refraction_depth,
                settings.refraction_strength,
                settings.foam_thickness,
                settings.foam_strength,
            ],
            params4: [
                settings.fresnel_base,
                settings.fresnel_power,
                settings.reflection_strength,
                0.0,
            ],
            params5: [
                settings.scene_reflection_strength,
                settings.scene_refraction_strength,
                0.0,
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

/// GPU resolve target for the already-shaded scene colour.
struct WaterResolve {
    _texture: wgpu::Texture,
    _view: wgpu::TextureView,
    bind_group: wgpu::BindGroup,
    size: [u32; 2],
    format: wgpu::TextureFormat,
}

/// GPU water state: group-0/group-1 uniforms, sRGB/HDR pipelines and one grid.
pub(crate) struct WaterRenderer {
    pipeline: wgpu::RenderPipeline,
    hdr_pipeline: wgpu::RenderPipeline,
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    /// Group 1: inverse view-projection plus the shared scene depth.
    depth_layout: wgpu::BindGroupLayout,
    depth_uniform: wgpu::Buffer,
    depth_sampler: wgpu::Sampler,
    /// Rebuilt lazily in `prepare`; invalidated when the renderer replaces its
    /// depth texture on resize.
    depth_bind_group: Option<wgpu::BindGroup>,
    /// Group 2: resolved scene colour plus a linear clamp sampler.
    resolve_layout: wgpu::BindGroupLayout,
    resolve_sampler: wgpu::Sampler,
    _fallback_resolve: wgpu::Texture,
    _fallback_resolve_view: wgpu::TextureView,
    fallback_resolve_bind_group: wgpu::BindGroup,
    /// Lazily (re)created when the scene-colour size/format changes.
    resolve: Option<WaterResolve>,
    resolve_ready: bool,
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
        let depth_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-water-depth-bgl"),
            entries: &water_depth_bind_group_layout_entries(),
        });
        let depth_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-water-depth-uniform"),
            size: WATER_DEPTH_UNIFORM_BYTES as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(
            &depth_uniform,
            0,
            bytemuck::bytes_of(&WaterDepthUniform::disabled()),
        );
        let depth_sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-water-depth-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Nearest,
            min_filter: wgpu::FilterMode::Nearest,
            mipmap_filter: wgpu::MipmapFilterMode::Nearest,
            ..Default::default()
        });
        // Group 2 is always complete: a 1x1 black texture keeps the pipeline
        // layout stable when the frame has no copyable colour target.
        let resolve_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-water-resolve-bgl"),
            entries: &water_resolve_bind_group_layout_entries(),
        });
        let resolve_sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-water-resolve-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Nearest,
            ..Default::default()
        });
        let fallback_resolve = device.create_texture(&water_resolve_texture_descriptor(
            wgpu::TextureFormat::Rgba8UnormSrgb,
            1,
            1,
        ));
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &fallback_resolve,
                mip_level: 0,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            &[0, 0, 0, 255],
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
        let fallback_resolve_view =
            fallback_resolve.create_view(&wgpu::TextureViewDescriptor::default());
        let fallback_resolve_bind_group = create_water_resolve_bind_group(
            device,
            &resolve_layout,
            &fallback_resolve_view,
            &resolve_sampler,
            "oncraft-water-resolve-fallback-bg",
        );
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-water-layout"),
            bind_group_layouts: &[
                Some(&bind_group_layout),
                Some(&depth_layout),
                Some(&resolve_layout),
            ],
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
            depth_layout,
            depth_uniform,
            depth_sampler,
            depth_bind_group: None,
            resolve_layout,
            resolve_sampler,
            _fallback_resolve: fallback_resolve,
            _fallback_resolve_view: fallback_resolve_view,
            fallback_resolve_bind_group,
            resolve: None,
            resolve_ready: false,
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
        inputs: WaterFrameInputs<'_>,
    ) {
        let WaterFrameInputs {
            depth_view,
            scene_color,
            view_proj_override,
        } = inputs;
        self.active = false;
        self.vertex_count = 0;
        self.resolve_ready = false;
        let Some(mut water_frame) = frame.water_frame() else {
            return;
        };
        if let Some(view_proj) = view_proj_override {
            water_frame.view_proj = view_proj;
        }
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

        // A copyable scene-colour source enables SSR. The copy itself is
        // encoded at draw time, after terrain/vegetation and before water.
        if let Some(scene) = scene_color {
            if scene.width > 0 && scene.height > 0 {
                let size = [scene.width, scene.height];
                let needs_rebuild = self
                    .resolve
                    .as_ref()
                    .map(|resolve| resolve.size != size || resolve.format != scene.format)
                    .unwrap_or(true);
                if needs_rebuild {
                    let texture = device.create_texture(&water_resolve_texture_descriptor(
                        scene.format,
                        size[0],
                        size[1],
                    ));
                    let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
                    let bind_group = create_water_resolve_bind_group(
                        device,
                        &self.resolve_layout,
                        &view,
                        &self.resolve_sampler,
                        "oncraft-water-resolve-bg",
                    );
                    self.resolve = Some(WaterResolve {
                        _texture: texture,
                        _view: view,
                        bind_group,
                        size,
                        format: scene.format,
                    });
                }
                self.resolve_ready = self.resolve.is_some();
            }
        }

        let mut uniform = WaterUniform::new(&water_frame, elapsed as f32);
        uniform.params5[3] = if self.resolve_ready { 1.0 } else { 0.0 };
        queue.write_buffer(&self.uniform, 0, bytemuck::bytes_of(&uniform));
        queue.write_buffer(
            &self.depth_uniform,
            0,
            bytemuck::bytes_of(&water_frame.depth_uniform()),
        );
        if self.depth_bind_group.is_none() {
            self.depth_bind_group = Some(create_water_depth_bind_group(
                device,
                &self.depth_layout,
                &self.depth_uniform,
                depth_view,
                &self.depth_sampler,
            ));
        }
        self.vertex_count = vertices.len();
        self.grid_quads = quads;
        self.active = true;
    }

    /// Drop the group-1 bind group after the renderer replaces its depth
    /// texture. The next prepared water frame binds the new view.
    pub(crate) fn invalidate_depth_binding(&mut self) {
        self.depth_bind_group = None;
    }

    pub(crate) fn clear(&mut self) {
        self.active = false;
        self.vertex_count = 0;
        self.resolve_ready = false;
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

    /// Whether the last prepared frame resolved scene colour for SSR.
    pub(crate) fn resolve_active(&self) -> bool {
        self.resolve_ready
    }

    /// Size of the resolve target in pixels, or `[0, 0]` before the first frame.
    pub(crate) fn resolve_size(&self) -> [u32; 2] {
        self.resolve.as_ref().map_or([0, 0], |resolve| resolve.size)
    }

    /// Encode the water pass after terrain and vegetation. Colour is loaded and
    /// depth is attached read-only (the shader samples the same texture); alpha
    /// blending composites water over the already drawn scene.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        hdr: bool,
        scene_color: Option<WaterSceneColor<'_>>,
    ) {
        if !self.active || self.index_count == 0 {
            return;
        }
        let Some(depth_bind_group) = &self.depth_bind_group else {
            // `prepare` creates this together with the grid; a missing group
            // means the depth target changed without a new prepare. Skipping
            // the draw is safer than binding an incomplete group.
            return;
        };
        // Resolve the already-shaded scene into a sampled texture. This is a
        // raw texel copy, so sRGB values are not decoded/re-encoded and the
        // colour is exact. Water then samples this copy, never the attachment
        // it writes.
        let resolve_bind_group = match (&self.resolve, scene_color) {
            (Some(resolve), Some(scene))
                if self.resolve_ready
                    && resolve.format == scene.format
                    && resolve.size == [scene.width, scene.height] =>
            {
                encoder.copy_texture_to_texture(
                    wgpu::TexelCopyTextureInfo {
                        texture: scene.texture,
                        mip_level: 0,
                        origin: wgpu::Origin3d::ZERO,
                        aspect: wgpu::TextureAspect::All,
                    },
                    wgpu::TexelCopyTextureInfo {
                        texture: &resolve._texture,
                        mip_level: 0,
                        origin: wgpu::Origin3d::ZERO,
                        aspect: wgpu::TextureAspect::All,
                    },
                    wgpu::Extent3d {
                        width: resolve.size[0],
                        height: resolve.size[1],
                        depth_or_array_layers: 1,
                    },
                );
                &resolve.bind_group
            }
            _ => &self.fallback_resolve_bind_group,
        };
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
                // Read-only: the fragment shader samples the same texture as
                // `texture_depth_2d`. On backends with read-only depth support
                // (Vulkan) this is one shared depth buffer, not a copy.
                depth_ops: None,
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
        pass.set_bind_group(1, depth_bind_group, &[]);
        pass.set_bind_group(2, resolve_bind_group, &[]);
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
            outer_radius: f32::NAN,
            lod_rings: 0,
            grid_quads: 0,
            deep_color: [f32::NAN, -1.0, 1_000.0],
            shallow_color: [f32::INFINITY, 0.5, -0.1],
            refraction_depth: f32::NAN,
            refraction_strength: -2.0,
            foam_thickness: -1.0,
            foam_strength: 9.0,
            foam_color: [f32::NAN, 0.5, -3.0],
            opacity: 9.0,
            wave_amplitude: f32::NAN,
            wave_frequency: f32::INFINITY,
            wave_speed: -3.0,
            fresnel_strength: f32::NAN,
            fresnel_base: 2.0,
            fresnel_power: f32::NAN,
            reflection_strength: -3.0,
            sun_specular: 1_000.0,
            scene_reflection_strength: f32::NAN,
            scene_refraction_strength: -2.0,
            fog_density: -1.0,
            fog_height_falloff: f32::NAN,
        }
        .sanitized();
        let default = WaterSettings::default();
        assert_eq!(default.water_level, sanitized.water_level);
        assert_eq!(0.0, sanitized.radius);
        assert_eq!(default.outer_radius, sanitized.outer_radius);
        assert_eq!(1, sanitized.lod_rings);
        assert_eq!(1, sanitized.grid_quads);
        assert_eq!(default.deep_color[0], sanitized.deep_color[0]);
        assert_eq!(0.0, sanitized.deep_color[1]);
        assert_eq!(MAX_WATER_COLOR, sanitized.deep_color[2]);
        assert_eq!(0.0, sanitized.shallow_color[2]);
        assert_eq!(default.refraction_depth, sanitized.refraction_depth);
        assert_eq!(0.0, sanitized.refraction_strength);
        assert_eq!(0.0, sanitized.foam_thickness);
        assert_eq!(1.0, sanitized.foam_strength);
        assert_eq!(default.foam_color[0], sanitized.foam_color[0]);
        assert_eq!(0.0, sanitized.foam_color[2]);
        assert_eq!(1.0, sanitized.opacity);
        assert_eq!(default.wave_amplitude, sanitized.wave_amplitude);
        assert_eq!(default.wave_frequency, sanitized.wave_frequency);
        assert_eq!(0.0, sanitized.wave_speed);
        assert_eq!(default.fresnel_strength, sanitized.fresnel_strength);
        assert_eq!(1.0, sanitized.fresnel_base);
        assert_eq!(default.fresnel_power, sanitized.fresnel_power);
        assert_eq!(0.0, sanitized.reflection_strength);
        assert_eq!(MAX_WATER_SUN_SPECULAR, sanitized.sun_specular);
        assert_eq!(
            default.scene_reflection_strength,
            sanitized.scene_reflection_strength
        );
        assert_eq!(0.0, sanitized.scene_refraction_strength);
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
    fn diagonal_wave_direction_keeps_the_exact_constant() {
        // The clippy cleanup replaced the decimal literal with
        // `f64::consts::FRAC_1_SQRT_2`; pinning the constant keeps the water
        // animation and its pixel output from drifting.
        assert_eq!(-std::f64::consts::FRAC_1_SQRT_2, WAVE_DIRECTIONS[2][0]);
        let length = WAVE_DIRECTIONS[2][0].hypot(WAVE_DIRECTIONS[2][1]);
        assert!((length - 1.0).abs() < 1e-12, "{length}");
    }

    #[test]
    fn smoothstep_rejects_unordered_or_non_finite_inputs() {
        assert_eq!(0.0, smoothstep(1.0, 1.0, 0.5), "zero-width ramp");
        assert_eq!(0.0, smoothstep(2.0, 1.0, 1.5), "inverted ramp");
        assert_eq!(0.0, smoothstep(f32::NAN, 1.0, 0.5), "NaN lower edge");
        assert_eq!(0.0, smoothstep(0.0, f32::NAN, 0.5), "NaN upper edge");
        assert_eq!(0.0, smoothstep(0.0, 1.0, f32::NAN), "NaN value");
        assert_eq!(0.0, smoothstep(0.0, 1.0, f32::INFINITY), "infinite value");
        assert!((smoothstep(0.0, 1.0, 0.5) - 0.5).abs() < 1e-6);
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
        assert_eq!(
            [
                DEFAULT_WATER_OUTER_RADIUS,
                -227.5,
                DEFAULT_WATER_OUTER_RADIUS
            ],
            last.position
        );

        let first = mesh.vertices.first().expect("grid vertices");
        assert_eq!(
            [
                -DEFAULT_WATER_OUTER_RADIUS,
                -227.5,
                -DEFAULT_WATER_OUTER_RADIUS
            ],
            first.position
        );
        assert_eq!([0.0, 0.0], first.uv);
        assert_eq!([1.0, 1.0], last.uv);

        // The middle line stays at the camera centre even with the graded LOD.
        assert_eq!([0.0, -227.5, 0.0], mesh.vertices[4].position);

        // A centimetre offset must survive the f64 subtraction at 16 km.
        let offset = build_water_vertices(
            WaterSettings {
                radius: 0.0,
                outer_radius: 0.0,
                ..settings
            },
            camera,
            0.0,
        );
        assert!(offset.is_empty(), "zero radius disables the grid");

        let mesh = build_water_mesh(
            WaterSettings {
                radius: 0.01,
                outer_radius: 0.01,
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

        assert_eq!(304, std::mem::size_of::<WaterUniform>());
        assert_eq!(WATER_UNIFORM_BYTES, std::mem::size_of::<WaterUniform>());
        assert_eq!(0, WATER_UNIFORM_BYTES % 16);
        assert_eq!(16, std::mem::align_of::<WaterUniform>());
        assert_eq!(0, std::mem::offset_of!(WaterUniform, view_proj));
        assert_eq!(64, std::mem::offset_of!(WaterUniform, camera_origin));
        assert_eq!(80, std::mem::offset_of!(WaterUniform, light_direction));
        assert_eq!(96, std::mem::offset_of!(WaterUniform, light_color));
        assert_eq!(112, std::mem::offset_of!(WaterUniform, deep_color));
        assert_eq!(128, std::mem::offset_of!(WaterUniform, shallow_color));
        assert_eq!(144, std::mem::offset_of!(WaterUniform, foam_color));
        assert_eq!(160, std::mem::offset_of!(WaterUniform, sky_zenith));
        assert_eq!(176, std::mem::offset_of!(WaterUniform, sky_horizon));
        assert_eq!(192, std::mem::offset_of!(WaterUniform, fog_color));
        assert_eq!(208, std::mem::offset_of!(WaterUniform, params0));
        assert_eq!(224, std::mem::offset_of!(WaterUniform, params1));
        assert_eq!(240, std::mem::offset_of!(WaterUniform, params2));
        assert_eq!(256, std::mem::offset_of!(WaterUniform, params3));
        assert_eq!(272, std::mem::offset_of!(WaterUniform, params4));
        assert_eq!(288, std::mem::offset_of!(WaterUniform, params5));

        assert_eq!(64, std::mem::size_of::<WaterDepthUniform>());
        assert_eq!(
            WATER_DEPTH_UNIFORM_BYTES,
            std::mem::size_of::<WaterDepthUniform>()
        );
        assert_eq!(16, std::mem::align_of::<WaterDepthUniform>());
        assert_eq!(
            0,
            std::mem::offset_of!(WaterDepthUniform, inverse_view_proj)
        );
    }

    #[test]
    fn uniform_packs_settings_and_stays_finite() {
        let settings = WaterSettings {
            enabled: true,
            water_level: 42.0,
            opacity: 0.6,
            fresnel_strength: 2.0,
            fresnel_base: 0.03,
            fresnel_power: 6.0,
            reflection_strength: 1.4,
            sun_specular: 3.0,
            wave_amplitude: 1.25,
            wave_frequency: 0.2,
            wave_speed: 4.0,
            refraction_depth: 9.0,
            refraction_strength: 0.5,
            foam_thickness: 3.0,
            foam_strength: 0.4,
            foam_color: [0.8, 0.9, 1.0],
            fog_density: 0.01,
            fog_height_falloff: 0.02,
            radius: 512.0,
            scene_reflection_strength: 0.9,
            scene_refraction_strength: 0.7,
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
        let uniform = frame.uniform_at(2.5);
        assert_eq!([42.0, 0.6, 2.0, 3.0], uniform.params0);
        assert_eq!([1.25, 0.2, 4.0, 0.0], uniform.params1);
        assert_eq!(
            [0.01, 0.02, DEFAULT_WATER_OUTER_RADIUS, 1.0],
            uniform.params2
        );
        assert_eq!([9.0, 0.5, 3.0, 0.4], uniform.params3);
        assert_eq!([0.03, 6.0, 1.4, 2.5], uniform.params4);
        assert_eq!([0.9, 0.7, 0.0, 0.0], uniform.params5);
        assert_eq!([0.8, 0.9, 1.0, 1.0], uniform.foam_color);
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
            .chain(uniform.foam_color.iter())
            .chain(uniform.sky_zenith.iter())
            .chain(uniform.sky_horizon.iter())
            .chain(uniform.fog_color.iter())
            .chain(uniform.params0.iter())
            .chain(uniform.params1.iter())
            .chain(uniform.params2.iter())
            .chain(uniform.params3.iter())
            .chain(uniform.params4.iter())
            .chain(uniform.params5.iter())
            .all(|value| value.is_finite()));

        let depth = frame.depth_uniform();
        assert!(depth
            .inverse_view_proj
            .iter()
            .flatten()
            .all(|v| v.is_finite()));
        assert_eq!(
            WaterDepthUniform::disabled().inverse_view_proj,
            Mat4::IDENTITY.to_cols_array_2d()
        );
        assert_eq!(0.0, WaterUniform::disabled().params2[3]);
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

    #[test]
    fn thickness_helper_is_non_negative_finite_and_background_safe() {
        assert_eq!(6.0, water_thickness(10.0, 4.0, false, 8.0));
        assert_eq!(0.0, water_thickness(10.0, 10.0, false, 8.0));
        assert_eq!(
            0.0,
            water_thickness(10.0, 12.0, false, 8.0),
            "geometry above the surface has no water column"
        );
        assert_eq!(
            8.0,
            water_thickness(10.0, 4.0, true, 8.0),
            "background depth uses the deep fallback"
        );
        assert_eq!(
            8.0,
            water_thickness(f32::NAN, 4.0, false, 8.0),
            "a non-finite surface falls back instead of producing NaN"
        );
        assert!(water_thickness(f32::INFINITY, f32::NEG_INFINITY, false, 8.0).is_finite());
    }

    #[test]
    fn depth_fade_ramps_from_transparent_to_deep() {
        assert_eq!(0.0, water_depth_fade(0.0, 8.0));
        assert_eq!(1.0, water_depth_fade(8.0, 8.0));
        assert_eq!(1.0, water_depth_fade(100.0, 8.0));
        let middle = water_depth_fade(4.0, 8.0);
        assert!(middle > 0.0 && middle < 1.0);
        assert!(water_depth_fade(2.0, 8.0) < middle);
        assert_eq!(0.0, water_depth_fade(-5.0, 8.0));
        assert_eq!(
            1.0,
            water_depth_fade(1.0, 0.0),
            "zero depth is clamped to the safe minimum, not divided by zero"
        );
        assert_eq!(1.0, water_depth_fade(f32::NAN, 8.0));
    }

    #[test]
    fn foam_is_bounded_shore_weighted_and_deterministic() {
        let shore = water_foam_amount(0.0, 2.5, 0.55, 0.5);
        let middle = water_foam_amount(2.0, 2.5, 0.55, 0.5);
        let deep = water_foam_amount(2.5, 2.5, 0.55, 0.5);
        assert!(shore > middle);
        assert!(middle > 0.0);
        assert_eq!(0.0, deep, "foam ends at the band width");
        assert_eq!(0.0, water_foam_amount(0.0, 0.0, 1.0, 0.5));
        assert_eq!(0.0, water_foam_amount(0.0, 2.5, 0.0, 0.5));
        assert_eq!(0.0, water_foam_amount(f32::NAN, 2.5, 1.0, 0.5));

        let noise = water_foam_noise(123.5, -88.25, 7.0);
        assert!((0.0..=1.0).contains(&noise));
        assert_eq!(noise, water_foam_noise(123.5, -88.25, 7.0));
        assert_ne!(noise, water_foam_noise(123.5, -88.25, 8.0));
        assert!(water_foam_noise(f64::NAN, f64::INFINITY, f64::NAN).is_finite());
    }

    #[test]
    fn depth_bind_group_binds_inverse_projection_depth_and_non_filtering_sampler() {
        let entries = water_depth_bind_group_layout_entries();
        assert_eq!(3, entries.len());
        assert_eq!(0, entries[0].binding);
        assert!(matches!(
            entries[0].ty,
            wgpu::BindingType::Buffer {
                ty: wgpu::BufferBindingType::Uniform,
                has_dynamic_offset: false,
                min_binding_size: None,
            }
        ));
        assert_eq!(1, entries[1].binding);
        match entries[1].ty {
            wgpu::BindingType::Texture {
                sample_type,
                view_dimension,
                multisampled,
            } => {
                assert_eq!(wgpu::TextureSampleType::Depth, sample_type);
                assert_eq!(wgpu::TextureViewDimension::D2, view_dimension);
                assert!(!multisampled);
            }
            other => panic!("depth binding must be a texture, got {other:?}"),
        }
        assert_eq!(2, entries[2].binding);
        assert!(matches!(
            entries[2].ty,
            wgpu::BindingType::Sampler(wgpu::SamplerBindingType::NonFiltering)
        ));
        for entry in entries {
            assert_eq!(wgpu::ShaderStages::FRAGMENT, entry.visibility);
            assert_eq!(None, entry.count);
        }
    }

    #[test]
    fn resolve_bind_group_binds_filterable_colour_and_linear_sampler() {
        let entries = water_resolve_bind_group_layout_entries();
        assert_eq!(2, entries.len());
        assert_eq!(0, entries[0].binding);
        match entries[0].ty {
            wgpu::BindingType::Texture {
                sample_type,
                view_dimension,
                multisampled,
            } => {
                assert_eq!(
                    wgpu::TextureSampleType::Float { filterable: true },
                    sample_type
                );
                assert_eq!(wgpu::TextureViewDimension::D2, view_dimension);
                assert!(!multisampled);
            }
            other => panic!("resolve binding must be a texture, got {other:?}"),
        }
        assert_eq!(1, entries[1].binding);
        assert!(matches!(
            entries[1].ty,
            wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering)
        ));
        for entry in entries {
            assert_eq!(wgpu::ShaderStages::FRAGMENT, entry.visibility);
            assert_eq!(None, entry.count);
        }
    }

    #[test]
    fn resolve_texture_is_copy_destination_and_sampleable() {
        let descriptor =
            water_resolve_texture_descriptor(wgpu::TextureFormat::Rgba16Float, 640, 360);
        assert_eq!(wgpu::TextureFormat::Rgba16Float, descriptor.format);
        assert_eq!(640, descriptor.size.width);
        assert_eq!(360, descriptor.size.height);
        assert_eq!(1, descriptor.mip_level_count);
        assert_eq!(1, descriptor.sample_count);
        assert!(descriptor.usage.contains(wgpu::TextureUsages::COPY_DST));
        assert!(descriptor
            .usage
            .contains(wgpu::TextureUsages::TEXTURE_BINDING));
        assert!(
            !descriptor
                .usage
                .contains(wgpu::TextureUsages::RENDER_ATTACHMENT),
            "water samples the copy, it never renders into it"
        );
    }

    #[test]
    fn nested_lod_rings_grow_to_the_outer_radius_with_the_same_topology() {
        let settings = WaterSettings {
            enabled: true,
            radius: 2_048.0,
            outer_radius: 16_384.0,
            lod_rings: 4,
            grid_quads: 8,
            ..WaterSettings::default()
        };
        assert_eq!(4, water_lod_ring_count(settings));
        let radii = water_lod_ring_radii(settings);
        assert_eq!(4, radii.len());
        assert_eq!(2_048.0, radii[0]);
        assert_eq!(16_384.0, *radii.last().unwrap());
        for pair in radii.windows(2) {
            assert!(pair[1] > pair[0], "rings must grow outward");
        }

        let mesh = build_water_mesh(settings, [0.0; 3], 0.0);
        assert_eq!(water_grid_vertex_count(8), mesh.vertex_count());
        assert_eq!(water_grid_index_count(8), mesh.index_count());
        let max_offset = mesh
            .vertices
            .iter()
            .map(|vertex| vertex.position[0].abs().max(vertex.position[2].abs()))
            .fold(0.0_f32, f32::max);
        assert_eq!(16_384.0, max_offset);
        // Dense centre: the cell next to the centre is `4 * radius / quads`
        // (half the index range covers the inner radius), while the outer ring
        // is much coarser.
        let centre_step = mesh.vertices[5].position[0] - mesh.vertices[4].position[0];
        let last_step = mesh.vertices[8].position[0] - mesh.vertices[7].position[0];
        assert!((centre_step - 4.0 * 2_048.0 / 8.0).abs() < 1.0);
        assert!(last_step > centre_step * 2.0);

        // One ring is a plain uniform mesh to the outer radius.
        let single = WaterSettings {
            lod_rings: 1,
            ..settings
        };
        assert_eq!(1, water_lod_ring_count(single));
        assert_eq!(vec![16_384.0], water_lod_ring_radii(single));

        // Both grids are deterministic for the same camera/time.
        assert_eq!(
            build_water_mesh(settings, [1.0, 2.0, 3.0], 4.0),
            build_water_mesh(settings, [1.0, 2.0, 3.0], 4.0)
        );
    }

    #[test]
    fn screen_space_uv_guards_reject_out_of_screen_and_non_finite_samples() {
        assert!(water_screen_uv_in_bounds([0.5, 0.5]));
        assert!(!water_screen_uv_in_bounds([0.0, 0.5]));
        assert!(!water_screen_uv_in_bounds([1.0, 0.5]));
        assert!(!water_screen_uv_in_bounds([0.5, -0.1]));
        assert!(!water_screen_uv_in_bounds([f32::NAN, 0.5]));

        let inside =
            water_distorted_screen_uv([0.5, 0.5], [0.0, 1.0, 0.0], 1.0, WATER_REFLECTION_UV_SCALE);
        assert_eq!(Some([0.5, 0.5]), inside);

        let normal_driven =
            water_distorted_screen_uv([0.5, 0.5], [0.5, 0.5, -0.5], 1.0, WATER_REFLECTION_UV_SCALE)
                .expect("normal-driven sample stays on screen");
        assert!(normal_driven[0] > 0.5);
        assert!(normal_driven[1] < 0.5);

        assert_eq!(
            None,
            water_distorted_screen_uv([0.01, 0.5], [-1.0, 0.0, 0.0], 1.0, 0.05),
            "a normal that pushes the UV off screen must fall back"
        );
        assert_eq!(
            None,
            water_distorted_screen_uv([0.5, 0.5], [f32::NAN, 1.0, 0.0], 1.0, 0.05)
        );

        assert!(water_depth_sample_valid(0.25));
        assert!(!water_depth_sample_valid(1.0));
        assert!(!water_depth_sample_valid(-0.1));
        assert!(!water_depth_sample_valid(f32::NAN));
    }
}
