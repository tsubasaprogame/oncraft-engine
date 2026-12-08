//! Image-based lighting for the PBR path: SH9 diffuse irradiance and a CPU
//! prefiltered specular cubemap.
//!
//! ## Scope
//!
//! The environment is procedural (sky/horizon/ground gradient plus a broad sun
//! lobe), so no texture assets or new crates are needed. [`IblSettings`] is the
//! opt-in configuration; [`Ibl::generate`] bakes both representations once on
//! the CPU:
//!
//! * [`Sh9`] — nine RGB coefficients (L2) projected with a deterministic
//!   Fibonacci-sphere quadrature. Reconstruction applies the Lambert
//!   convolution factors `π`, `2π/3` and `π/4`, so a constant environment of
//!   radiance `c` evaluates to irradiance `πc` in every direction.
//! * [`IblCubemap`] — six faces with a full roughness mip chain. Each texel is
//!   integrated with GGX importance sampling of the same environment. Mip 0
//!   is a mirror probe, the last mip is fully rough.
//!
//! The GPU side stores the SH coefficients in [`IblUniform`] (nine `vec4`s,
//! `w = 0`, matching the WGSL `array<vec4<f32>, 9>`) and uploads the cubemap as
//! `Rgba16Float`, so values above one survive on the HDR path.
//!
//! ## Split-sum specular
//!
//! [`brdf_approx`] is the Karis analytic approximation used by the fragment
//! shader. It returns the `A * f0 + B` scale applied to the prefiltered
//! environment sample; no BRDF LUT texture is created.
//!
//! ## Opt-in
//!
//! [`IblSettings::default`] has `enabled = false`. `PbrFrame::ibl` is `None`
//! by default, and the shader keeps the original constant-ambient branch
//! unless an enabled [`Ibl`] is supplied.

use bytemuck::{Pod, Zeroable};
use glam::{Vec2, Vec3};

/// Default cubemap edge length. Small enough to bake on the CPU in a frame.
pub const DEFAULT_IBL_CUBEMAP_SIZE: u32 = 64;
/// Minimum cubemap edge length accepted by [`IblSettings::sanitized`].
pub const MIN_IBL_CUBEMAP_SIZE: u32 = 8;
/// Maximum cubemap edge length accepted by [`IblSettings::sanitized`].
pub const MAX_IBL_CUBEMAP_SIZE: u32 = 256;
/// Number of L2 spherical-harmonic coefficients (one per basis function).
pub const SH_COEFFICIENT_COUNT: usize = 9;
/// Directions used by [`Sh9::project_environment`].
pub const SH_PROJECTION_SAMPLES: usize = 4096;
/// GGX samples per cubemap texel.
pub const PREFILTER_SAMPLES: usize = 64;

const GOLDEN_ANGLE: f32 = 2.399_963_2;
const PI: f32 = std::f32::consts::PI;
const FOUR_PI: f32 = 4.0 * PI;
const SH_Y00: f32 = 0.282_094_8;
const SH_Y1: f32 = 0.488_602_52;
const SH_Y2_XY: f32 = 1.092_548_4;
const SH_Y2_Z: f32 = 0.315_391_57;
const SH_Y2_XY2: f32 = 0.546_274_2;
const SUN_LOBE_EXPONENT: f32 = 32.0;
// Sanitized maxima keep a baked cubemap below the Rgba16Float range
// (65504) even with a strong sun: 64 * 256 = 16384.
const MAX_IBL_COLOR_CHANNEL: f32 = 64.0;
const MAX_IBL_SUN_INTENSITY: f32 = 256.0;
const MAX_IBL_INTENSITY: f32 = 64.0;

/// CPU configuration for the opt-in IBL path.
///
/// Colours are linear RGB. `intensity` scales the whole environment;
/// `sun_intensity` scales only the sun lobe. Values are sanitized by
/// [`Self::sanitized`] before projection.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct IblSettings {
    /// When `false`, the renderer keeps the constant-ambient shader path.
    pub enabled: bool,
    /// Linear RGB radiance at the zenith.
    pub sky_color: [f32; 3],
    /// Linear RGB radiance at the horizon.
    pub horizon_color: [f32; 3],
    /// Linear RGB radiance at the nadir.
    pub ground_color: [f32; 3],
    /// Linear RGB colour of the sun lobe.
    pub sun_color: [f32; 3],
    /// Direction from the surface toward the sun. Normalized when baked.
    pub sun_direction: [f32; 3],
    /// Multiplier for the sun lobe only.
    pub sun_intensity: f32,
    /// Multiplier for the whole environment (sky, ground and sun).
    pub intensity: f32,
    /// Cubemap edge length; rounded to a power of two in `8..=256`.
    pub cubemap_size: u32,
}

impl Default for IblSettings {
    fn default() -> Self {
        Self {
            enabled: false,
            sky_color: [0.08, 0.15, 0.30],
            horizon_color: [0.32, 0.38, 0.45],
            ground_color: [0.045, 0.04, 0.035],
            sun_color: [1.0, 0.92, 0.78],
            sun_direction: [0.45, 1.0, 0.3],
            sun_intensity: 8.0,
            intensity: 1.0,
            cubemap_size: DEFAULT_IBL_CUBEMAP_SIZE,
        }
    }
}

impl IblSettings {
    /// Clamp the configuration into a range that cannot produce NaN or an
    /// unsupported texture size.
    pub fn sanitized(self) -> Self {
        let sun_direction = {
            let direction = Vec3::from(self.sun_direction);
            if direction.is_finite() && direction.length_squared() > 1e-12 {
                direction.normalize().to_array()
            } else {
                Vec3::Y.to_array()
            }
        };
        Self {
            enabled: self.enabled,
            sky_color: sanitize_color(self.sky_color),
            horizon_color: sanitize_color(self.horizon_color),
            ground_color: sanitize_color(self.ground_color),
            sun_color: sanitize_color(self.sun_color),
            sun_direction,
            sun_intensity: finite_or(self.sun_intensity, 0.0).clamp(0.0, MAX_IBL_SUN_INTENSITY),
            intensity: finite_or(self.intensity, 1.0).clamp(0.0, MAX_IBL_INTENSITY),
            cubemap_size: sanitize_cubemap_size(self.cubemap_size),
        }
    }
}

/// Procedural environment shared by the SH projection and the cubemap bake.
///
/// The global [`IblSettings::intensity`] is not baked here: both the SH block
/// and the cubemap stay normalized and the fragment shader applies the
/// multiplier once (`IblUniform::params.x`).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct IblEnvironment {
    pub sky_color: Vec3,
    pub horizon_color: Vec3,
    pub ground_color: Vec3,
    pub sun_color: Vec3,
    pub sun_direction: Vec3,
    pub sun_intensity: f32,
}

impl IblEnvironment {
    /// Build the environment from a sanitized copy of the settings.
    pub fn from_settings(settings: &IblSettings) -> Self {
        let settings = settings.sanitized();
        Self {
            sky_color: Vec3::from(settings.sky_color),
            horizon_color: Vec3::from(settings.horizon_color),
            ground_color: Vec3::from(settings.ground_color),
            sun_color: Vec3::from(settings.sun_color),
            sun_direction: Vec3::from(settings.sun_direction),
            sun_intensity: settings.sun_intensity,
        }
    }

    /// Linear radiance arriving from `direction` (unit length expected).
    ///
    /// The gradient is continuous at the horizon; the sun is a broad lobe
    /// (`cos^32`) rather than a hard disk because a strict disk is not
    /// representable by L2 SH and would only alias the CPU quadrature.
    pub fn radiance(&self, direction: Vec3) -> Vec3 {
        let direction = normalize_or_fallback(direction, Vec3::Y);
        let vertical = direction.y.clamp(-1.0, 1.0);
        let gradient = if vertical >= 0.0 {
            self.horizon_color.lerp(self.sky_color, vertical.sqrt())
        } else {
            self.horizon_color
                .lerp(self.ground_color, (-vertical).sqrt())
        };
        let sun_cos = direction.dot(self.sun_direction).max(0.0);
        let sun = self.sun_color * self.sun_intensity * sun_cos.powf(SUN_LOBE_EXPONENT);
        gradient + sun
    }
}

/// Nine RGB coefficients of the real L2 spherical-harmonic basis.
///
/// Order: `Y00, Y1-1(y), Y10(z), Y11(x), Y2-2(xy), Y2-1(yz), Y20, Y21(xz),
/// Y22(x²-y²)`.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Sh9 {
    pub coeffs: [[f32; 3]; SH_COEFFICIENT_COUNT],
}

impl Default for Sh9 {
    fn default() -> Self {
        Self {
            coeffs: [[0.0; 3]; SH_COEFFICIENT_COUNT],
        }
    }
}

impl Sh9 {
    /// Exact projection of a constant environment of radiance `color`.
    pub fn project_constant(color: [f32; 3]) -> Self {
        let mut coeffs = [[0.0; 3]; SH_COEFFICIENT_COUNT];
        // ∫ Y00 dω = Y00 * 4π; only the first coefficient is non-zero.
        let scale = FOUR_PI * SH_Y00;
        coeffs[0] = [color[0] * scale, color[1] * scale, color[2] * scale];
        Self { coeffs }
    }

    /// Project an environment with the default sample count.
    pub fn project_environment(environment: &IblEnvironment) -> Self {
        Self::project_environment_with_samples(environment, SH_PROJECTION_SAMPLES)
    }

    /// Project an environment with an explicit quadrature size.
    ///
    /// The Fibonacci sphere is deterministic and uniformly covers the sphere;
    /// each sample contributes `4π / n`.
    pub fn project_environment_with_samples(environment: &IblEnvironment, samples: usize) -> Self {
        let samples = samples.max(1);
        let mut accumulator = [[0.0_f32; 3]; SH_COEFFICIENT_COUNT];
        for index in 0..samples {
            let direction = fibonacci_direction(index, samples);
            let radiance = environment.radiance(direction);
            for (coefficient, value) in accumulator.iter_mut().zip(0..SH_COEFFICIENT_COUNT) {
                let basis = sh_basis(value, direction);
                coefficient[0] += radiance.x * basis;
                coefficient[1] += radiance.y * basis;
                coefficient[2] += radiance.z * basis;
            }
        }
        let weight = FOUR_PI / samples as f32;
        for coefficient in &mut accumulator {
            coefficient[0] *= weight;
            coefficient[1] *= weight;
            coefficient[2] *= weight;
        }
        Self {
            coeffs: accumulator,
        }
    }

    /// Irradiance `E(n)` for a surface normal, convolved with the Lambert
    /// clamped-cosine kernel. Negative ringing is clamped to zero.
    pub fn irradiance(&self, normal: Vec3) -> Vec3 {
        let normal = normalize_or_fallback(normal, Vec3::Y);
        let mut result = Vec3::ZERO;
        for (index, coefficient) in self.coeffs.iter().enumerate() {
            result += Vec3::from(*coefficient) * sh_basis(index, normal) * sh_band_factor(index);
        }
        result.max(Vec3::ZERO)
    }

    /// Luminance of the DC term; useful for diagnostics and tests.
    pub fn average_radiance(&self) -> Vec3 {
        Vec3::from(self.coeffs[0]) / (FOUR_PI * SH_Y00)
    }
}

/// One mip level of the prefiltered cubemap.
#[derive(Clone, Debug, PartialEq)]
pub struct CubemapMip {
    /// Edge length at this mip level.
    pub size: u32,
    /// GGX roughness baked into this mip (`0` is mirror, `1` is fully rough).
    pub roughness: f32,
    /// Six faces in `+X, -X, +Y, -Y, +Z, -Z` order; RGBA texels in row-major
    /// order with the first row at the top of the face.
    pub faces: [Vec<[f32; 4]>; 6],
}

/// CPU-side prefiltered specular environment.
#[derive(Clone, Debug, PartialEq)]
pub struct IblCubemap {
    /// Edge length of mip 0.
    pub size: u32,
    /// Mip chain, mip 0 first. Each mip doubles as a roughness level.
    pub mips: Vec<CubemapMip>,
}

impl IblCubemap {
    /// Number of mip levels (at least one for a generated cubemap).
    pub fn mip_count(&self) -> u32 {
        self.mips.len() as u32
    }

    /// Face data of one mip level.
    pub fn mip(&self, level: usize) -> Option<&CubemapMip> {
        self.mips.get(level)
    }
}

/// Baked IBL: settings, SH irradiance and the prefiltered cubemap.
#[derive(Clone, Debug, PartialEq)]
pub struct Ibl {
    pub settings: IblSettings,
    pub sh: Sh9,
    pub cubemap: IblCubemap,
}

impl Ibl {
    /// Bake SH and the cubemap from the procedural environment.
    ///
    /// This is CPU work (about 2M environment evaluations at the default
    /// 64² cubemap); cache the result and pass it to `PbrFrame::with_ibl`
    /// instead of rebuilding it every frame.
    pub fn generate(settings: IblSettings) -> Self {
        let settings = settings.sanitized();
        let environment = IblEnvironment::from_settings(&settings);
        let sh = Sh9::project_environment(&environment);
        let cubemap = generate_cubemap(&environment, settings.cubemap_size);
        Self {
            settings,
            sh,
            cubemap,
        }
    }

    pub fn is_enabled(&self) -> bool {
        self.settings.enabled
    }

    /// Pack the SH coefficients and the few shader parameters into the
    /// 16-byte-aligned uniform. `params = [intensity, max_mip, enabled, 0]`.
    pub fn uniform(&self) -> IblUniform {
        IblUniform {
            sh: sh_uniform_rows(&self.sh),
            params: [
                self.settings.intensity,
                self.cubemap.mip_count().saturating_sub(1) as f32,
                if self.settings.enabled { 1.0 } else { 0.0 },
                0.0,
            ],
        }
    }
}

/// GPU-facing IBL block: nine `vec4`s for L2 SH plus parameters.
///
/// The `w` lane of every SH row is zero. The explicit `vec4` layout matches
/// WGSL's uniform address space (array elements are 16-byte aligned) and is
/// what makes the buffer safe to upload with `bytemuck`.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct IblUniform {
    pub sh: [[f32; 4]; SH_COEFFICIENT_COUNT],
    /// `x` environment intensity, `y` highest cubemap mip,
    /// `z` enabled flag, `w` reserved.
    pub params: [f32; 4],
}

impl IblUniform {
    /// All-zero block used while IBL is absent or disabled.
    pub fn disabled() -> Self {
        Self::zeroed()
    }
}

impl Default for IblUniform {
    fn default() -> Self {
        Self::disabled()
    }
}

/// Pack SH coefficients into rows with a zero `w` lane.
pub fn sh_uniform_rows(sh: &Sh9) -> [[f32; 4]; SH_COEFFICIENT_COUNT] {
    std::array::from_fn(|index| {
        [
            sh.coeffs[index][0],
            sh.coeffs[index][1],
            sh.coeffs[index][2],
            0.0,
        ]
    })
}

/// Bind group layout used by both the PBR and terrain IBL groups.
///
/// Binding 0 is the [`IblUniform`] block (nine SH rows plus parameters),
/// binding 1 is the prefiltered `Rgba16Float` cubemap and binding 2 is the
/// filtering sampler. The group is always complete: a caller that does not opt
/// in binds a zero cubemap and a zero uniform, so neither pipeline layout
/// depends on the IBL toggle.
pub(crate) fn ibl_bind_group_layout_entries() -> [wgpu::BindGroupLayoutEntry; 3] {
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
                sample_type: wgpu::TextureSampleType::Float { filterable: true },
                view_dimension: wgpu::TextureViewDimension::Cube,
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
    ]
}

pub(crate) fn create_ibl_bind_group_layout(
    device: &wgpu::Device,
    label: &str,
) -> wgpu::BindGroupLayout {
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some(label),
        entries: &ibl_bind_group_layout_entries(),
    })
}

/// Linear, clamp-to-edge sampler for a prefiltered IBL cubemap. The mip range
/// covers the full baked roughness chain.
pub(crate) fn create_ibl_sampler(device: &wgpu::Device, label: &str) -> wgpu::Sampler {
    device.create_sampler(&wgpu::SamplerDescriptor {
        label: Some(label),
        address_mode_u: wgpu::AddressMode::ClampToEdge,
        address_mode_v: wgpu::AddressMode::ClampToEdge,
        address_mode_w: wgpu::AddressMode::ClampToEdge,
        mag_filter: wgpu::FilterMode::Linear,
        min_filter: wgpu::FilterMode::Linear,
        mipmap_filter: wgpu::MipmapFilterMode::Linear,
        lod_min_clamp: 0.0,
        lod_max_clamp: 16.0,
        ..Default::default()
    })
}

/// GPU resources for one IBL bake: SH/parameter uniform, prefiltered cubemap,
/// bind group and the settings that produced them.
pub(crate) struct IblGpu {
    _uniform: wgpu::Buffer,
    _texture: wgpu::Texture,
    bind_group: wgpu::BindGroup,
    settings: Option<IblSettings>,
}

impl IblGpu {
    /// A zero `1x1x6` cubemap plus a zero [`IblUniform`], bound while IBL is
    /// absent or disabled. The shader checks `params.z` before sampling.
    pub(crate) fn fallback(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        layout: &wgpu::BindGroupLayout,
        sampler: &wgpu::Sampler,
    ) -> Self {
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-ibl-uniform"),
            size: std::mem::size_of::<IblUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&IblUniform::disabled()));

        let texture = create_ibl_cube(device, 1, 1);
        // Six 1x1 RGBA16F texels: 6 * 8 bytes.
        let zeros = [0_u8; 6 * 8];
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &texture,
                mip_level: 0,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            &zeros,
            wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(8),
                rows_per_image: Some(1),
            },
            wgpu::Extent3d {
                width: 1,
                height: 1,
                depth_or_array_layers: 6,
            },
        );
        let view = texture.create_view(&wgpu::TextureViewDescriptor {
            label: Some("oncraft-ibl-cube-view"),
            dimension: Some(wgpu::TextureViewDimension::Cube),
            ..Default::default()
        });
        let bind_group = create_ibl_bind_group(device, layout, sampler, &uniform, &view);
        Self {
            _uniform: uniform,
            _texture: texture,
            bind_group,
            settings: None,
        }
    }

    /// Upload one enabled bake. A bake without mips degenerates to the fallback
    /// so the shader never samples an uninitialized texture.
    pub(crate) fn upload(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        layout: &wgpu::BindGroupLayout,
        sampler: &wgpu::Sampler,
        ibl: &Ibl,
    ) -> Self {
        let mip_count = ibl.cubemap.mips.len() as u32;
        if mip_count == 0 {
            return Self::fallback(device, queue, layout, sampler);
        }
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-ibl-uniform"),
            size: std::mem::size_of::<IblUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&ibl.uniform()));

        let size = ibl.cubemap.size.max(1);
        let texture = create_ibl_cube(device, size, mip_count);
        for (level, mip) in ibl.cubemap.mips.iter().enumerate() {
            let level_size = mip.size.max(1);
            debug_assert_eq!((level_size * level_size) as usize, mip.faces[0].len());
            for (face, texels) in mip.faces.iter().enumerate() {
                let mut bytes = Vec::with_capacity(texels.len() * 8);
                for texel in texels {
                    for channel in texel {
                        bytes.extend_from_slice(&f32_to_f16_bits(*channel).to_le_bytes());
                    }
                }
                queue.write_texture(
                    wgpu::TexelCopyTextureInfo {
                        texture: &texture,
                        mip_level: level as u32,
                        origin: wgpu::Origin3d {
                            x: 0,
                            y: 0,
                            z: face as u32,
                        },
                        aspect: wgpu::TextureAspect::All,
                    },
                    &bytes,
                    wgpu::TexelCopyBufferLayout {
                        offset: 0,
                        bytes_per_row: Some(level_size * 8),
                        rows_per_image: Some(level_size),
                    },
                    wgpu::Extent3d {
                        width: level_size,
                        height: level_size,
                        depth_or_array_layers: 1,
                    },
                );
            }
        }
        let view = texture.create_view(&wgpu::TextureViewDescriptor {
            label: Some("oncraft-ibl-cube-view"),
            dimension: Some(wgpu::TextureViewDimension::Cube),
            ..Default::default()
        });
        let bind_group = create_ibl_bind_group(device, layout, sampler, &uniform, &view);
        Self {
            _uniform: uniform,
            _texture: texture,
            bind_group,
            settings: Some(ibl.settings),
        }
    }

    pub(crate) fn bind_group(&self) -> &wgpu::BindGroup {
        &self.bind_group
    }

    /// `true` while an enabled bake (not the zero fallback) is bound.
    pub(crate) fn is_active(&self) -> bool {
        self.settings.is_some()
    }
}

/// Result of [`sync_ibl_gpu`]. Callers use it for diagnostics; PBR ignores it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum IblGpuUpdate {
    /// The current bind group already matches the requested bake.
    Unchanged,
    /// A new bake was uploaded.
    Uploaded,
    /// The fallback replaced a previously active bake.
    Removed,
}

/// Upload an IBL bake only when its sanitized settings differ from the bake
/// already on the GPU, and restore the zero fallback when IBL is absent or
/// disabled. This is the single caching path for the PBR and terrain groups.
pub(crate) fn sync_ibl_gpu(
    current: &mut IblGpu,
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    layout: &wgpu::BindGroupLayout,
    sampler: &wgpu::Sampler,
    ibl: Option<&Ibl>,
) -> IblGpuUpdate {
    match ibl {
        Some(ibl) if ibl.is_enabled() => {
            if current.settings != Some(ibl.settings) {
                *current = IblGpu::upload(device, queue, layout, sampler, ibl);
                IblGpuUpdate::Uploaded
            } else {
                IblGpuUpdate::Unchanged
            }
        }
        _ => {
            if current.settings.is_some() {
                *current = IblGpu::fallback(device, queue, layout, sampler);
                IblGpuUpdate::Removed
            } else {
                IblGpuUpdate::Unchanged
            }
        }
    }
}

fn create_ibl_cube(device: &wgpu::Device, size: u32, mip_count: u32) -> wgpu::Texture {
    device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-ibl-cube"),
        size: wgpu::Extent3d {
            width: size,
            height: size,
            depth_or_array_layers: 6,
        },
        mip_level_count: mip_count.max(1),
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba16Float,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    })
}

fn create_ibl_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    sampler: &wgpu::Sampler,
    uniform: &wgpu::Buffer,
    view: &wgpu::TextureView,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-ibl-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: uniform.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(view),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::Sampler(sampler),
            },
        ],
    })
}

/// Build the prefiltered cubemap and its roughness mip chain.
///
/// `size` is rounded to a power of two in `8..=256`. The mip count is
/// `log2(size) + 1`; mip `0` is roughness `0`, the last mip is roughness `1`.
pub fn generate_cubemap(environment: &IblEnvironment, size: u32) -> IblCubemap {
    let size = sanitize_cubemap_size(size);
    let mip_count = size.ilog2() + 1;
    let mut mips = Vec::with_capacity(mip_count as usize);
    for level in 0..mip_count {
        let level_size = (size >> level).max(1);
        let roughness = if mip_count <= 1 {
            0.0
        } else {
            level as f32 / (mip_count - 1) as f32
        };
        let faces = std::array::from_fn(|face| {
            let mut texels = vec![[0.0_f32; 4]; (level_size * level_size) as usize];
            for y in 0..level_size {
                for x in 0..level_size {
                    let u = 2.0 * (x as f32 + 0.5) / level_size as f32 - 1.0;
                    let v = 2.0 * (y as f32 + 0.5) / level_size as f32 - 1.0;
                    let normal = cubemap_direction(face, u, v);
                    let radiance = prefilter_radiance(environment, normal, roughness);
                    texels[(y * level_size + x) as usize] =
                        [radiance.x, radiance.y, radiance.z, 1.0];
                }
            }
            texels
        });
        mips.push(CubemapMip {
            size: level_size,
            roughness,
            faces,
        });
    }
    IblCubemap { size, mips }
}

/// Direction of a cubemap texel. `u` and `v` are in `-1..=1`, with `v = -1`
/// at the top row. The mapping matches the WebGPU/D3D cube convention so the
/// hardware sampler reads the baked faces without seams or mirroring.
pub fn cubemap_direction(face: usize, u: f32, v: f32) -> Vec3 {
    let direction = match face {
        0 => Vec3::new(1.0, -v, -u),  // +X
        1 => Vec3::new(-1.0, -v, u),  // -X
        2 => Vec3::new(u, 1.0, v),    // +Y
        3 => Vec3::new(u, -1.0, -v),  // -Y
        4 => Vec3::new(u, -v, 1.0),   // +Z
        _ => Vec3::new(-u, -v, -1.0), // -Z
    };
    direction.normalize_or_zero()
}

/// Karis' analytic split-sum BRDF approximation, matching `pbr.wgsl`.
///
/// Returns the factor applied to the prefiltered specular radiance:
/// `f0 * scale + bias`.
pub fn brdf_approx(f0: Vec3, roughness: f32, n_dot_v: f32) -> Vec3 {
    let roughness = finite_or(roughness, 1.0).clamp(0.0, 1.0);
    let n_dot_v = finite_or(n_dot_v, 0.0).clamp(0.0, 1.0);
    let c0 = [(-1.0_f32), -0.0275, -0.572, 0.022];
    let c1 = [1.0_f32, 0.0425, 1.04, -0.04];
    let r: Vec<_> = c0
        .iter()
        .zip(c1.iter())
        .map(|(c0, c1)| roughness * c0 + c1)
        .collect();
    let a004 = (r[0] * r[0]).min((-9.28 * n_dot_v).exp2()) * r[0] + r[1];
    let scale = -1.04 * a004 + r[2];
    let bias = 1.04 * a004 + r[3];
    f0 * scale + Vec3::splat(bias)
}

/// Convert an f32 to IEEE-754 binary16 bits (round to nearest, ties to even).
///
/// The renderer stores the cubemap as `Rgba16Float`; doing the conversion
/// here keeps the crate free of a `half` dependency. NaN is normalized to a
/// quiet payload and overflow becomes infinity.
pub fn f32_to_f16_bits(value: f32) -> u16 {
    let bits = value.to_bits();
    let sign = ((bits >> 16) & 0x8000) as u16;
    let exponent = ((bits >> 23) & 0xFF) as i32 - 127 + 15;
    let mantissa = bits & 0x7F_FFFF;

    if exponent >= 0x1F {
        if ((bits >> 23) & 0xFF) == 0xFF && mantissa != 0 {
            return sign | 0x7E00;
        }
        return sign | 0x7C00;
    }

    if exponent <= 0 {
        if exponent < -10 {
            return sign;
        }
        let mantissa_with_hidden = mantissa | 0x80_0000;
        let shift = (14 - exponent) as u32;
        let mut half_mantissa = mantissa_with_hidden >> shift;
        let remainder = mantissa_with_hidden & ((1_u32 << shift) - 1);
        let halfway = 1_u32 << (shift - 1);
        if remainder > halfway || (remainder == halfway && (half_mantissa & 1) == 1) {
            half_mantissa += 1;
        }
        return sign | half_mantissa as u16;
    }

    let mut half = ((exponent as u16) << 10) | ((mantissa >> 13) as u16);
    let remainder = mantissa & 0x1FFF;
    if remainder > 0x1000 || (remainder == 0x1000 && (half & 1) == 1) {
        half += 1;
    }
    sign | half
}

/// Clamp a requested cubemap size to a power of two in the supported range.
pub fn sanitize_cubemap_size(size: u32) -> u32 {
    let clamped = size.clamp(MIN_IBL_CUBEMAP_SIZE, MAX_IBL_CUBEMAP_SIZE);
    clamped.next_power_of_two().min(MAX_IBL_CUBEMAP_SIZE)
}

fn sh_basis(index: usize, normal: Vec3) -> f32 {
    let x = normal.x;
    let y = normal.y;
    let z = normal.z;
    match index {
        0 => SH_Y00,
        1 => SH_Y1 * y,
        2 => SH_Y1 * z,
        3 => SH_Y1 * x,
        4 => SH_Y2_XY * x * y,
        5 => SH_Y2_XY * y * z,
        6 => SH_Y2_Z * (3.0 * z * z - 1.0),
        7 => SH_Y2_XY * x * z,
        _ => SH_Y2_XY2 * (x * x - y * y),
    }
}

fn sh_band_factor(index: usize) -> f32 {
    match index {
        0 => PI,
        1..=3 => 2.0 * PI / 3.0,
        _ => PI / 4.0,
    }
}

fn fibonacci_direction(index: usize, samples: usize) -> Vec3 {
    let count = samples.max(1) as f32;
    let y = 1.0 - 2.0 * (index as f32 + 0.5) / count;
    let radius = (1.0 - y * y).max(0.0).sqrt();
    let phi = index as f32 * GOLDEN_ANGLE;
    Vec3::new(phi.cos() * radius, y, phi.sin() * radius)
}

fn prefilter_radiance(environment: &IblEnvironment, normal: Vec3, roughness: f32) -> Vec3 {
    let normal = normalize_or_fallback(normal, Vec3::Y);
    if roughness <= 1e-4 {
        return environment.radiance(normal);
    }
    let view = normal;
    let mut color = Vec3::ZERO;
    let mut weight = 0.0;
    for index in 0..PREFILTER_SAMPLES {
        let xi = hammersley(index as u32, PREFILTER_SAMPLES as u32);
        let half = importance_sample_ggx(xi, normal, roughness);
        let light = (-view).reflect(half);
        let n_dot_l = light.dot(normal);
        if n_dot_l > 0.0 {
            color += environment.radiance(light) * n_dot_l;
            weight += n_dot_l;
        }
    }
    if weight > 1e-6 {
        color / weight
    } else {
        environment.radiance(normal)
    }
}

fn hammersley(index: u32, count: u32) -> Vec2 {
    Vec2::new(
        index as f32 / count.max(1) as f32,
        radical_inverse_vdc(index),
    )
}

fn radical_inverse_vdc(mut bits: u32) -> f32 {
    bits = bits.rotate_right(16);
    bits = ((bits & 0x5555_5555) << 1) | ((bits & 0xAAAA_AAAA) >> 1);
    bits = ((bits & 0x3333_3333) << 2) | ((bits & 0xCCCC_CCCC) >> 2);
    bits = ((bits & 0x0F0F_0F0F) << 4) | ((bits & 0xF0F0_F0F0) >> 4);
    bits = ((bits & 0x00FF_00FF) << 8) | ((bits & 0xFF00_FF00) >> 8);
    bits as f32 * 2.328_306_4e-10
}

fn importance_sample_ggx(xi: Vec2, normal: Vec3, roughness: f32) -> Vec3 {
    let alpha = roughness * roughness;
    let phi = 2.0 * PI * xi.x;
    let cos_theta = ((1.0 - xi.y) / (1.0 + (alpha * alpha - 1.0) * xi.y)).sqrt();
    let sin_theta = (1.0 - cos_theta * cos_theta).max(0.0).sqrt();
    let local = Vec3::new(sin_theta * phi.cos(), sin_theta * phi.sin(), cos_theta);
    tangent_to_world(local, normal)
}

fn tangent_to_world(local: Vec3, normal: Vec3) -> Vec3 {
    let up = if normal.z.abs() < 0.999 {
        Vec3::Z
    } else {
        Vec3::X
    };
    let tangent = up.cross(normal).normalize_or_zero();
    let bitangent = normal.cross(tangent);
    tangent * local.x + bitangent * local.y + normal * local.z
}

fn sanitize_color(color: [f32; 3]) -> [f32; 3] {
    [
        finite_or(color[0], 0.0).clamp(0.0, MAX_IBL_COLOR_CHANNEL),
        finite_or(color[1], 0.0).clamp(0.0, MAX_IBL_COLOR_CHANNEL),
        finite_or(color[2], 0.0).clamp(0.0, MAX_IBL_COLOR_CHANNEL),
    ]
}

fn finite_or(value: f32, fallback: f32) -> f32 {
    if value.is_finite() {
        value
    } else {
        fallback
    }
}

fn normalize_or_fallback(direction: Vec3, fallback: Vec3) -> Vec3 {
    if direction.is_finite() && direction.length_squared() > 1e-12 {
        direction.normalize()
    } else {
        fallback
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn constant_environment(color: [f32; 3]) -> IblEnvironment {
        IblEnvironment {
            sky_color: Vec3::from(color),
            horizon_color: Vec3::from(color),
            ground_color: Vec3::from(color),
            sun_color: Vec3::ZERO,
            sun_direction: Vec3::Y,
            sun_intensity: 0.0,
        }
    }

    fn directional_environment() -> IblEnvironment {
        IblEnvironment {
            sky_color: Vec3::new(0.02, 0.03, 0.05),
            horizon_color: Vec3::new(0.01, 0.015, 0.02),
            ground_color: Vec3::new(0.005, 0.005, 0.005),
            sun_color: Vec3::new(1.0, 0.95, 0.85),
            sun_direction: Vec3::Y,
            sun_intensity: 20.0,
        }
    }

    #[test]
    fn constant_environment_projects_to_constant_irradiance() {
        let color = [0.35, 0.5, 0.75];
        let environment = constant_environment(color);
        let projected = Sh9::project_environment(&environment);
        let expected = Vec3::from(color) * PI;
        for normal in [
            Vec3::Y,
            Vec3::NEG_Y,
            Vec3::X,
            Vec3::NEG_X,
            Vec3::Z,
            Vec3::new(1.0, 1.0, 1.0),
            Vec3::new(-0.3, 0.8, 0.5),
        ] {
            let irradiance = projected.irradiance(normal.normalize());
            assert!(
                (irradiance - expected).length() < 2e-3,
                "constant irradiance {irradiance:?} != {expected:?} for {normal:?}"
            );
        }

        let exact = Sh9::project_constant(color);
        for normal in [Vec3::Y, Vec3::NEG_Y, Vec3::X] {
            let irradiance = exact.irradiance(normal);
            assert!((irradiance - expected).length() < 1e-5);
        }
    }

    #[test]
    fn directional_environment_is_stronger_toward_the_sun() {
        let environment = directional_environment();
        let projected = Sh9::project_environment(&environment);
        let up = projected.irradiance(Vec3::Y);
        let down = projected.irradiance(Vec3::NEG_Y);
        let side = projected.irradiance(Vec3::X);
        assert!(
            up.x > down.x * 3.0 && up.x > side.x * 1.5,
            "sunlit upward irradiance must dominate: up={up:?} down={down:?} side={side:?}"
        );
        assert!(up.y > down.y && up.z > down.z);
        assert!(up.is_finite() && down.is_finite());
    }

    #[test]
    fn average_radiance_recovers_the_dc_term() {
        let projected = Sh9::project_constant([0.2, 0.4, 0.6]);
        let average = projected.average_radiance();
        assert!((average - Vec3::new(0.2, 0.4, 0.6)).length() < 1e-6);
    }

    #[test]
    fn cubemap_has_six_faces_per_mip_and_finite_texels() {
        let cubemap = generate_cubemap(&directional_environment(), 16);
        assert_eq!(16, cubemap.size);
        assert_eq!(5, cubemap.mip_count(), "4x4, 8x8 and 16x16 plus 1x1");
        let mut expected_size = 16;
        for mip in &cubemap.mips {
            assert_eq!(expected_size, mip.size);
            assert_eq!(6, mip.faces.len());
            for (face_index, face) in mip.faces.iter().enumerate() {
                assert_eq!(
                    (mip.size * mip.size) as usize,
                    face.len(),
                    "face {face_index} at mip {}",
                    mip.size
                );
                for texel in face {
                    assert!(
                        texel.iter().all(|value| value.is_finite() && *value >= 0.0),
                        "non-finite/negative texel {texel:?}"
                    );
                    assert_eq!(1.0, texel[3]);
                }
            }
            expected_size = (expected_size / 2).max(1);
        }
        let last = cubemap.mips.last().unwrap();
        assert_eq!(1.0, last.roughness);
        assert_eq!(0.0, cubemap.mips[0].roughness);
    }

    #[test]
    fn cubemap_prefilter_preserves_a_constant_environment() {
        let color = [0.2, 0.4, 0.6];
        let cubemap = generate_cubemap(&constant_environment(color), 8);
        for mip in &cubemap.mips {
            for face in &mip.faces {
                for texel in face {
                    assert!(
                        (Vec3::new(texel[0], texel[1], texel[2]) - Vec3::from(color)).length()
                            < 2e-3,
                        "prefiltered constant environment must stay constant: {texel:?}"
                    );
                }
            }
        }
    }

    #[test]
    fn prefiltered_cubemap_is_brighter_toward_a_directional_sun() {
        let cubemap = generate_cubemap(&directional_environment(), 8);
        let mip = &cubemap.mips[0];
        let center = (mip.size / 2) * mip.size + mip.size / 2;
        let up = mip.faces[2][center as usize]; // +Y face
        let down = mip.faces[3][center as usize]; // -Y face
        assert!(
            up[0] > down[0] * 3.0,
            "sun-facing cubemap texel must dominate: up={up:?} down={down:?}"
        );
    }

    #[test]
    fn cubemap_directions_are_unit_length_and_cover_all_axes() {
        for face in 0..6 {
            for (u, v) in [
                (-1.0, -1.0),
                (1.0, -1.0),
                (-1.0, 1.0),
                (1.0, 1.0),
                (0.0, 0.0),
            ] {
                let direction = cubemap_direction(face, u, v);
                assert!(
                    (direction.length() - 1.0).abs() < 1e-6,
                    "face {face} direction is not unit: {direction:?}"
                );
            }
        }
        let centers: Vec<Vec3> = (0..6)
            .map(|face| cubemap_direction(face, 0.0, 0.0))
            .collect();
        assert_eq!(Vec3::X, centers[0]);
        assert_eq!(Vec3::NEG_X, centers[1]);
        assert_eq!(Vec3::Y, centers[2]);
        assert_eq!(Vec3::NEG_Y, centers[3]);
        assert_eq!(Vec3::Z, centers[4]);
        assert_eq!(Vec3::NEG_Z, centers[5]);
    }

    #[test]
    fn ibl_settings_are_sanitized() {
        let settings = IblSettings {
            enabled: true,
            sky_color: [-1.0, f32::NAN, 2.0],
            horizon_color: [f32::INFINITY, 0.5, f32::NEG_INFINITY],
            ground_color: [0.1, -0.2, 0.3],
            sun_color: [f32::NAN, 1.0, -1.0],
            sun_direction: [0.0, 0.0, 0.0],
            sun_intensity: -4.0,
            intensity: f32::NAN,
            cubemap_size: 200,
        }
        .sanitized();
        assert_eq!([0.0, 0.0, 2.0], settings.sky_color);
        assert_eq!([0.0, 0.5, 0.0], settings.horizon_color);
        assert_eq!([0.1, 0.0, 0.3], settings.ground_color);
        assert_eq!([0.0, 1.0, 0.0], settings.sun_color);
        assert_eq!([0.0, 1.0, 0.0], settings.sun_direction);
        assert_eq!(0.0, settings.sun_intensity);
        assert_eq!(1.0, settings.intensity);
        assert_eq!(256, settings.cubemap_size);
        assert_eq!(MIN_IBL_CUBEMAP_SIZE, sanitize_cubemap_size(0));
        assert_eq!(MAX_IBL_CUBEMAP_SIZE, sanitize_cubemap_size(10_000));
        assert_eq!(32, sanitize_cubemap_size(17));
    }

    #[test]
    fn ibl_uniform_is_16_byte_aligned_and_matches_wgsl_layout() {
        assert_eq!(160, std::mem::size_of::<IblUniform>());
        assert_eq!(16, std::mem::align_of::<IblUniform>());
        assert_eq!(0, std::mem::offset_of!(IblUniform, sh));
        assert_eq!(144, std::mem::offset_of!(IblUniform, params));
        for index in 0..SH_COEFFICIENT_COUNT {
            assert_eq!(
                index * 16,
                std::mem::offset_of!(IblUniform, sh) + index * 16
            );
        }

        let settings = IblSettings {
            enabled: true,
            cubemap_size: 16,
            intensity: 0.75,
            ..IblSettings::default()
        };
        let ibl = Ibl::generate(settings);
        let uniform = ibl.uniform();
        assert_eq!(0.75, uniform.params[0]);
        assert_eq!(4.0, uniform.params[1]);
        assert_eq!(1.0, uniform.params[2]);
        assert_eq!(0.0, uniform.params[3]);
        for (index, row) in uniform.sh.iter().enumerate() {
            assert_eq!(0.0, row[3]);
            assert_eq!(ibl.sh.coeffs[index][0], row[0]);
            assert_eq!(ibl.sh.coeffs[index][1], row[1]);
            assert_eq!(ibl.sh.coeffs[index][2], row[2]);
        }
    }

    #[test]
    fn disabled_ibl_generates_but_uniform_marks_it_disabled() {
        let ibl = Ibl::generate(IblSettings::default());
        assert!(!ibl.is_enabled());
        assert_eq!(0.0, ibl.uniform().params[2]);
        assert_eq!(IblUniform::disabled(), IblUniform::default());
    }

    #[test]
    fn brdf_approximation_is_finite_and_matches_fresnel_at_normal_incidence() {
        let f0 = Vec3::new(0.04, 0.04, 0.04);
        let normal = brdf_approx(f0, 0.0, 1.0);
        assert!(
            (normal - f0).length() < 0.02,
            "roughness 0 normal incidence should reproduce f0: {normal:?}"
        );
        for roughness in [0.0, 0.1, 0.5, 1.0] {
            for n_dot_v in [0.0, 0.25, 0.75, 1.0] {
                let value = brdf_approx(Vec3::new(0.04, 0.2, 0.9), roughness, n_dot_v);
                assert!(value.is_finite(), "{roughness} {n_dot_v} -> {value:?}");
            }
        }
        let grazing = brdf_approx(f0, 0.5, 0.0);
        assert!(
            grazing.x > 0.1,
            "grazing angle must add a Fresnel highlight: {grazing:?}"
        );
    }

    #[test]
    fn float_to_half_matches_ieee_round_trips() {
        assert_eq!(0x0000, f32_to_f16_bits(0.0));
        assert_eq!(0x8000, f32_to_f16_bits(-0.0));
        assert_eq!(0x3C00, f32_to_f16_bits(1.0));
        assert_eq!(0x3800, f32_to_f16_bits(0.5));
        assert_eq!(0x4000, f32_to_f16_bits(2.0));
        assert_eq!(0xC000, f32_to_f16_bits(-2.0));
        assert_eq!(0x7BFF, f32_to_f16_bits(65504.0));
        assert_eq!(0x7C00, f32_to_f16_bits(100_000.0));
        assert_eq!(0x0001, f32_to_f16_bits(2.0_f32.powi(-24)));
        assert_eq!(0x0000, f32_to_f16_bits(2.0_f32.powi(-25)));
        assert_eq!(0x0001, f32_to_f16_bits(1.5 * 2.0_f32.powi(-25)));
        assert_eq!(0x7E00, f32_to_f16_bits(f32::NAN));
        assert_eq!(0xFC00, f32_to_f16_bits(f32::NEG_INFINITY));
    }

    #[test]
    fn generated_ibl_is_finite_for_default_and_extreme_settings() {
        let settings = IblSettings {
            enabled: true,
            cubemap_size: 8,
            ..IblSettings::default()
        };
        let ibl = Ibl::generate(settings);
        assert_eq!(4, ibl.cubemap.mip_count());
        assert!(ibl
            .sh
            .coeffs
            .iter()
            .flatten()
            .all(|value| value.is_finite()));
        for mip in &ibl.cubemap.mips {
            for face in &mip.faces {
                assert!(face.iter().flatten().all(|value| value.is_finite()));
            }
        }

        let extreme = IblSettings {
            enabled: true,
            sky_color: [f32::MAX, f32::MAX, f32::MAX],
            sun_intensity: f32::MAX,
            intensity: f32::MAX,
            cubemap_size: 1,
            ..IblSettings::default()
        };
        let sanitized = extreme.sanitized();
        assert_eq!(MIN_IBL_CUBEMAP_SIZE, sanitized.cubemap_size);
        assert!(sanitized.sun_intensity.is_finite());
        assert!(sanitized.intensity.is_finite());

        let baked = Ibl::generate(extreme);
        assert!(baked
            .sh
            .coeffs
            .iter()
            .flatten()
            .all(|value| value.is_finite()));
        for mip in &baked.cubemap.mips {
            for face in &mip.faces {
                assert!(face.iter().flatten().all(|value| value.is_finite()));
            }
        }
    }
}
