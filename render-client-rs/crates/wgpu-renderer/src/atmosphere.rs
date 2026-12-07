//! Opt-in outdoor atmosphere sky and distance fog for terrain frames.
//!
//! The default renderer keeps the space sky and the original terrain colour
//! arithmetic. A [`TerrainFrame`](crate::TerrainFrame) that calls
//! [`TerrainFrame::with_atmosphere`](crate::TerrainFrame::with_atmosphere)
//! selects a fullscreen analytic sky and adds exponential height fog to the
//! terrain fragment shader. Both use one [`AtmosphereSettings`] value and the
//! terrain camera, never a second camera.
//!
//! ## Sky model
//!
//! `shaders/atmosphere.wgsl` reconstructs the camera-relative view ray from
//! `inverse(view_proj)` and evaluates a three-colour gradient
//! (zenith → horizon → ground), a horizon haze band, a sun disk and a sun glow
//! with simple Rayleigh and Henyey–Greenstein/Mie phase terms. It needs no
//! textures and no external crates; output is linear radiance, so the default
//! `Rgba8UnormSrgb` target encodes it and the HDR path writes
//! `Rgba16Float` before ACES tonemapping.
//!
//! ## Fog model
//!
//! `terrain.wgsl` group 2 carries the same packed settings. Fog blends terrain
//! radiance toward `fog_color` with exponential height falloff:
//!
//! ```text
//! density(h)   = exp(-falloff * max(h, 0))
//! optical      = fog_density * distance * 0.5 * (density(camera) + density(fragment))
//! fog_amount   = 1 - exp(-optical)
//! ```
//!
//! `distance` is the camera-relative fragment distance and `h` is the
//! camera-relative height plus the terrain camera height. With `enabled = 0`
//! the shader returns the pre-atmosphere colour unchanged.

use bytemuck::{Pod, Zeroable};
use glam::Mat4;

/// Largest linear colour channel accepted by [`AtmosphereSettings::sanitized`].
pub const MAX_ATMOSPHERE_COLOR: f32 = 16.0;
/// Largest sun intensity multiplier accepted by sanitization.
pub const MAX_ATMOSPHERE_SUN_INTENSITY: f32 = 64.0;
/// Largest sky intensity multiplier accepted by sanitization.
pub const MAX_ATMOSPHERE_SKY_INTENSITY: f32 = 16.0;

/// Outdoor atmosphere parameters shared by the sky shader and terrain fog.
///
/// The type is `Copy`; construct it directly or start from
/// [`AtmosphereSettings::default`] (Earth-like daylight). Every field is
/// sanitized before it reaches the GPU: non-finite values fall back to the
/// default, colours/intensities are clamped to documented ranges and the sun
/// direction is normalized. A zero direction also falls back to the default.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct AtmosphereSettings {
    /// Unit direction from the surface toward the sun. Normalized when packed;
    /// a zero or non-finite vector uses the default sun.
    pub sun_direction: [f32; 3],
    /// Linear RGB sun colour.
    pub sun_color: [f32; 3],
    /// Sun radiance multiplier. Clamped to `0..=64`; default `3.0`.
    pub sun_intensity: f32,
    /// Linear RGB sky radiance overhead.
    pub zenith_color: [f32; 3],
    /// Linear RGB sky radiance at the horizon.
    pub horizon_color: [f32; 3],
    /// Linear RGB colour below the horizon when no terrain covers it.
    pub ground_color: [f32; 3],
    /// Linear RGB distance-fog colour. Matching the horizon keeps distant
    /// terrain fading into the sky.
    pub fog_color: [f32; 3],
    /// Fog density in inverse metres at sea level. Clamped to `0..=1`.
    pub fog_density: f32,
    /// Exponential height falloff in inverse metres. `0` disables the height
    /// term (uniform density); clamped to `0..=1`.
    pub fog_height_falloff: f32,
    /// Angular radius of the sun disk in degrees. Clamped to `0.05..=20`.
    pub sun_disk_size: f32,
    /// Multiplier applied to the sky gradient (not the sun). Clamped to
    /// `0..=16`; default `1.0`.
    pub sky_intensity: f32,
}

impl AtmosphereSettings {
    /// Earth-like daylight with a blue zenith, pale horizon, warm sun and
    /// bluish distance haze.
    pub fn earth_default() -> Self {
        Self::default()
    }

    /// Clamp and normalize every value so the GPU never receives NaN, an
    /// infinite radiance or a degenerate sun direction.
    pub fn sanitized(self) -> Self {
        let default = Self::default();
        let sun_direction = sanitize_direction(self.sun_direction, default.sun_direction);
        Self {
            sun_direction,
            sun_color: sanitize_color(self.sun_color, default.sun_color),
            sun_intensity: sanitize_scalar(
                self.sun_intensity,
                default.sun_intensity,
                0.0,
                MAX_ATMOSPHERE_SUN_INTENSITY,
            ),
            zenith_color: sanitize_color(self.zenith_color, default.zenith_color),
            horizon_color: sanitize_color(self.horizon_color, default.horizon_color),
            ground_color: sanitize_color(self.ground_color, default.ground_color),
            fog_color: sanitize_color(self.fog_color, default.fog_color),
            fog_density: sanitize_scalar(self.fog_density, default.fog_density, 0.0, 1.0),
            fog_height_falloff: sanitize_scalar(
                self.fog_height_falloff,
                default.fog_height_falloff,
                0.0,
                1.0,
            ),
            sun_disk_size: sanitize_scalar(self.sun_disk_size, default.sun_disk_size, 0.05, 20.0),
            sky_intensity: sanitize_scalar(
                self.sky_intensity,
                default.sky_intensity,
                0.0,
                MAX_ATMOSPHERE_SKY_INTENSITY,
            ),
        }
    }

    /// Cosine of the sun disk angular radius, used by the sky shader.
    pub fn sun_disk_cosine(&self) -> f32 {
        let size = self.sanitized().sun_disk_size;
        size.to_radians().cos().clamp(-1.0, 1.0)
    }
}

impl Default for AtmosphereSettings {
    fn default() -> Self {
        Self {
            // Matches `DirectionalLight::DEFAULT_DIRECTION`, so a caller that
            // passes the same light to terrain and atmosphere sees one sun.
            sun_direction: [0.45, 1.0, 0.3],
            sun_color: [1.0, 0.96, 0.9],
            sun_intensity: 3.0,
            zenith_color: [0.10, 0.26, 0.62],
            horizon_color: [0.62, 0.76, 0.92],
            ground_color: [0.13, 0.14, 0.12],
            fog_color: [0.62, 0.72, 0.82],
            fog_density: 0.00035,
            fog_height_falloff: 0.0009,
            sun_disk_size: 1.1,
            sky_intensity: 1.0,
        }
    }
}

fn sanitize_direction(value: [f32; 3], fallback: [f32; 3]) -> [f32; 3] {
    let direction = glam::Vec3::from(value);
    let length_squared = direction.length_squared();
    if value.iter().all(|channel| channel.is_finite())
        && length_squared > 1e-8
        && length_squared < f32::MAX
    {
        let length = length_squared.sqrt();
        // Keep already-normalized values bit-stable so sanitizing twice does
        // not drift; only renormalize vectors that are actually off the unit
        // sphere.
        if (length - 1.0).abs() <= 1e-6 {
            direction.to_array()
        } else {
            (direction / length).to_array()
        }
    } else {
        let fallback = glam::Vec3::from(fallback);
        if fallback.length_squared() > 1e-8 {
            fallback.normalize().to_array()
        } else {
            [0.0, 1.0, 0.0]
        }
    }
}

fn sanitize_color(value: [f32; 3], fallback: [f32; 3]) -> [f32; 3] {
    std::array::from_fn(|index| {
        if value[index].is_finite() {
            value[index].clamp(0.0, MAX_ATMOSPHERE_COLOR)
        } else {
            fallback[index]
        }
    })
}

fn sanitize_scalar(value: f32, fallback: f32, minimum: f32, maximum: f32) -> f32 {
    if value.is_finite() {
        value.clamp(minimum, maximum)
    } else {
        fallback.clamp(minimum, maximum)
    }
}

fn sanitize_origin_channel(value: f64) -> f32 {
    if value.is_finite() && value.abs() <= f64::from(f32::MAX) {
        value as f32
    } else {
        0.0
    }
}

/// One prepared atmosphere payload: the terrain camera plus settings.
///
/// [`TerrainFrame::atmosphere_frame`](crate::TerrainFrame::atmosphere_frame)
/// builds it from the existing camera-relative `view_proj` and
/// `camera_origin`; there is no second camera and no world-space matrix.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct AtmosphereFrame {
    /// Camera-relative view-projection (eye at the origin).
    pub view_proj: Mat4,
    /// World-space camera origin in metres, matching the terrain frame.
    pub camera_origin: [f64; 3],
    /// Sanitized atmosphere settings.
    pub settings: AtmosphereSettings,
}

impl AtmosphereFrame {
    /// Build a payload with sanitized settings.
    pub fn new(view_proj: Mat4, camera_origin: [f64; 3], settings: AtmosphereSettings) -> Self {
        Self {
            view_proj,
            camera_origin,
            settings: settings.sanitized(),
        }
    }

    /// Pack the CPU payload into the GPU uniform.
    pub fn uniform(&self) -> AtmosphereUniform {
        AtmosphereUniform::new(self)
    }
}

/// GPU uniform shared by the atmosphere sky (group 0) and terrain fog
/// (group 2). Every member is a `vec4` after the matrix, so the Rust and WGSL
/// layouts are 16-byte aligned: 64 bytes of matrix plus eight `vec4` rows =
/// 192 bytes.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct AtmosphereUniform {
    /// Camera-relative inverse view-projection, eye at the origin.
    pub inverse_view_projection: [[f32; 4]; 4],
    /// World-space camera origin in metres, `w` unused.
    pub camera_origin: [f32; 4],
    /// Unit direction toward the sun in `xyz`; `w` is the cosine of the sun
    /// disk angular radius.
    pub sun_direction: [f32; 4],
    /// Linear RGB sun colour premultiplied by intensity, `w` unused.
    pub sun_color: [f32; 4],
    /// Linear RGB zenith colour, `w` unused.
    pub zenith_color: [f32; 4],
    /// Linear RGB horizon colour, `w` unused.
    pub horizon_color: [f32; 4],
    /// Linear RGB below-horizon colour, `w` unused.
    pub ground_color: [f32; 4],
    /// Linear RGB fog colour, `w` unused.
    pub fog_color: [f32; 4],
    /// `x` fog density, `y` height falloff, `z` sky intensity, `w` enabled.
    pub params: [f32; 4],
}

/// Size of [`AtmosphereUniform`] in bytes: 192, a multiple of 16.
pub const ATMOSPHERE_UNIFORM_BYTES: usize = std::mem::size_of::<AtmosphereUniform>();

impl AtmosphereUniform {
    /// Pack a sanitized atmosphere frame. A singular view-projection falls back
    /// to identity so every uniform field stays finite (the shader then still
    /// produces a deterministic, non-NaN sky).
    pub fn new(frame: &AtmosphereFrame) -> Self {
        let settings = frame.settings.sanitized();
        let inverse = frame.view_proj.inverse();
        let inverse_view_projection = if inverse.is_finite() {
            inverse.to_cols_array_2d()
        } else {
            Mat4::IDENTITY.to_cols_array_2d()
        };
        Self {
            inverse_view_projection,
            camera_origin: [
                sanitize_origin_channel(frame.camera_origin[0]),
                sanitize_origin_channel(frame.camera_origin[1]),
                sanitize_origin_channel(frame.camera_origin[2]),
                0.0,
            ],
            sun_direction: [
                settings.sun_direction[0],
                settings.sun_direction[1],
                settings.sun_direction[2],
                settings.sun_disk_cosine(),
            ],
            sun_color: [
                settings.sun_color[0] * settings.sun_intensity,
                settings.sun_color[1] * settings.sun_intensity,
                settings.sun_color[2] * settings.sun_intensity,
                0.0,
            ],
            zenith_color: [
                settings.zenith_color[0],
                settings.zenith_color[1],
                settings.zenith_color[2],
                0.0,
            ],
            horizon_color: [
                settings.horizon_color[0],
                settings.horizon_color[1],
                settings.horizon_color[2],
                0.0,
            ],
            ground_color: [
                settings.ground_color[0],
                settings.ground_color[1],
                settings.ground_color[2],
                0.0,
            ],
            fog_color: [
                settings.fog_color[0],
                settings.fog_color[1],
                settings.fog_color[2],
                0.0,
            ],
            params: [
                settings.fog_density,
                settings.fog_height_falloff,
                settings.sky_intensity,
                1.0,
            ],
        }
    }

    /// Uniform bound to whichever frame does not select atmosphere. The sky
    /// never samples it (the space pipeline is used) and the terrain shader
    /// returns the old colour before any fog arithmetic.
    pub fn disabled() -> Self {
        let settings = AtmosphereSettings::default();
        Self {
            inverse_view_projection: Mat4::IDENTITY.to_cols_array_2d(),
            camera_origin: [0.0; 4],
            sun_direction: [
                settings.sun_direction[0],
                settings.sun_direction[1],
                settings.sun_direction[2],
                settings.sun_disk_cosine(),
            ],
            sun_color: [0.0; 4],
            zenith_color: [0.0; 4],
            horizon_color: [0.0; 4],
            ground_color: [0.0; 4],
            fog_color: [0.0; 4],
            params: [
                settings.fog_density,
                settings.fog_height_falloff,
                settings.sky_intensity,
                0.0,
            ],
        }
    }
}

/// Bind-group layout for one atmosphere uniform. The sky binds it at group 0
/// and terrain at group 2; both shaders only read it from the fragment stage.
pub(crate) fn bind_group_layout(device: &wgpu::Device) -> wgpu::BindGroupLayout {
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("oncraft-atmosphere-bgl"),
        entries: &[wgpu::BindGroupLayoutEntry {
            binding: 0,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty: wgpu::BindingType::Buffer {
                ty: wgpu::BufferBindingType::Uniform,
                has_dynamic_offset: false,
                min_binding_size: None,
            },
            count: None,
        }],
    })
}

pub(crate) fn create_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    uniform: &wgpu::Buffer,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-atmosphere-bg"),
        layout,
        entries: &[wgpu::BindGroupEntry {
            binding: 0,
            resource: uniform.as_entire_binding(),
        }],
    })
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
            buffers: &[],
        },
        primitive: wgpu::PrimitiveState::default(),
        depth_stencil: None,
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

/// GPU atmosphere sky: one uniform, one bind group and sRGB/HDR pipelines.
///
/// The renderer prepares it once per frame from the terrain payload and uses it
/// only for the existing `sky` graph node. Without atmosphere the space sky
/// pipeline and its bind group stay untouched.
pub(crate) struct AtmosphereRenderer {
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    pipeline: wgpu::RenderPipeline,
    hdr_pipeline: wgpu::RenderPipeline,
    active: bool,
}

impl AtmosphereRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
    ) -> Self {
        let layout = bind_group_layout(device);
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-atmosphere-uniform"),
            size: ATMOSPHERE_UNIFORM_BYTES as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(
            &uniform,
            0,
            bytemuck::bytes_of(&AtmosphereUniform::disabled()),
        );
        let bind_group = create_bind_group(device, &layout, &uniform);
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-atmosphere-layout"),
            bind_group_layouts: &[Some(&layout)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-atmosphere-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/atmosphere.wgsl").into()),
        });
        let pipeline = create_pipeline(
            device,
            &shader,
            &pipeline_layout,
            color_format,
            "oncraft-atmosphere-pipeline",
        );
        let hdr_pipeline = create_pipeline(
            device,
            &shader,
            &pipeline_layout,
            hdr_color_format,
            "oncraft-atmosphere-hdr-pipeline",
        );
        Self {
            uniform,
            bind_group,
            pipeline,
            hdr_pipeline,
            active: false,
        }
    }

    /// Write the frame payload and remember whether this frame selects the
    /// atmosphere sky. `None` clears the toggle without touching the space
    /// sky bind group.
    pub(crate) fn prepare(&mut self, queue: &wgpu::Queue, frame: Option<&AtmosphereFrame>) -> bool {
        match frame {
            Some(frame) => {
                queue.write_buffer(
                    &self.uniform,
                    0,
                    bytemuck::bytes_of(&AtmosphereUniform::new(frame)),
                );
                self.active = true;
            }
            None => self.active = false,
        }
        self.active
    }

    pub(crate) fn clear(&mut self) {
        self.active = false;
    }

    pub(crate) fn active(&self) -> bool {
        self.active
    }

    /// Encode the fullscreen atmosphere sky into the scene colour target. The
    /// pass uses the same clear as the space sky; the triangle covers it.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        hdr: bool,
    ) {
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-atmosphere-sky"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: color_view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(wgpu::Color {
                        r: 0.01,
                        g: 0.01,
                        b: 0.02,
                        a: 1.0,
                    }),
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: None,
            ..Default::default()
        });
        pass.set_pipeline(if hdr {
            &self.hdr_pipeline
        } else {
            &self.pipeline
        });
        pass.set_bind_group(0, &self.bind_group, &[]);
        pass.draw(0..3, 0..1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use glam::camera::rh::{proj::directx, view::look_at_mat4};
    use glam::{Vec3, Vec4};

    fn test_frame(settings: AtmosphereSettings) -> AtmosphereFrame {
        let view = look_at_mat4(Vec3::ZERO, Vec3::new(0.1, -0.2, -1.0), Vec3::Y);
        let projection = directx::perspective(60.0f32.to_radians(), 4.0 / 3.0, 0.5, 50_000.0);
        AtmosphereFrame::new(projection * view, [16_000.0, 420.0, 16_000.0], settings)
    }

    #[test]
    fn default_settings_are_earth_like_and_finite() {
        let settings = AtmosphereSettings::default();
        let sanitized = settings.sanitized();
        assert_eq!(settings.sun_color, sanitized.sun_color);
        assert_eq!(settings.sun_intensity, sanitized.sun_intensity);
        assert_eq!(settings.zenith_color, sanitized.zenith_color);
        assert_eq!(settings.horizon_color, sanitized.horizon_color);
        assert_eq!(settings.ground_color, sanitized.ground_color);
        assert_eq!(settings.fog_color, sanitized.fog_color);
        assert_eq!(settings.fog_density, sanitized.fog_density);
        assert_eq!(settings.fog_height_falloff, sanitized.fog_height_falloff);
        assert_eq!(settings.sun_disk_size, sanitized.sun_disk_size);
        assert_eq!(settings.sky_intensity, sanitized.sky_intensity);
        assert!((Vec3::from(sanitized.sun_direction).length() - 1.0).abs() < 1e-5);
        assert!(settings.sun_intensity > 0.0);
        assert!(settings.sky_intensity > 0.0);
        assert!(settings.fog_density > 0.0);
        assert!(settings.fog_height_falloff > 0.0);
        assert!(settings.sun_disk_size > 0.0);
        for color in [
            settings.sun_color,
            settings.zenith_color,
            settings.horizon_color,
            settings.ground_color,
            settings.fog_color,
        ] {
            assert!(color.iter().all(|channel| channel.is_finite()));
            assert!(color.iter().all(|channel| *channel >= 0.0));
        }
        // The zenith is blue and darker than the pale horizon.
        assert!(settings.zenith_color[2] > settings.zenith_color[0]);
        assert!(settings.horizon_color[0] > settings.zenith_color[0]);
    }

    #[test]
    fn sanitize_replaces_non_finite_values_and_clamps_ranges() {
        let sanitized = AtmosphereSettings {
            sun_direction: [f32::NAN, 0.0, f32::INFINITY],
            sun_color: [f32::NAN, -1.0, f32::INFINITY],
            sun_intensity: f32::NAN,
            zenith_color: [-2.0, f32::NAN, 1_000.0],
            horizon_color: [f32::INFINITY, 0.5, -0.1],
            ground_color: [f32::NAN, f32::NAN, f32::NAN],
            fog_color: [f32::INFINITY, -1.0, 2.0],
            fog_density: f32::INFINITY,
            fog_height_falloff: -1.0,
            sun_disk_size: 500.0,
            sky_intensity: f32::NAN,
        }
        .sanitized();

        assert!((Vec3::from(sanitized.sun_direction).length() - 1.0).abs() < 1e-5);
        assert_eq!([1.0, 0.0, 0.9], sanitized.sun_color);
        assert_eq!(
            AtmosphereSettings::default().sun_intensity,
            sanitized.sun_intensity
        );
        assert_eq!(0.0, sanitized.zenith_color[0]);
        assert_eq!(MAX_ATMOSPHERE_COLOR, sanitized.zenith_color[2]);
        assert!(sanitized
            .horizon_color
            .iter()
            .all(|channel| channel.is_finite() && *channel >= 0.0));
        assert_eq!(
            AtmosphereSettings::default().ground_color,
            sanitized.ground_color
        );
        assert_eq!(0.0, sanitized.fog_color[1]);
        assert_eq!(
            AtmosphereSettings::default().fog_density,
            sanitized.fog_density
        );
        assert_eq!(0.0, sanitized.fog_height_falloff);
        assert_eq!(20.0, sanitized.sun_disk_size);
        assert_eq!(
            AtmosphereSettings::default().sky_intensity,
            sanitized.sky_intensity
        );

        // A zero sun vector also uses the default instead of dividing by zero.
        let zero = AtmosphereSettings {
            sun_direction: [0.0, 0.0, 0.0],
            ..AtmosphereSettings::default()
        }
        .sanitized();
        let expected = AtmosphereSettings::default().sanitized().sun_direction;
        assert!((Vec3::from(zero.sun_direction) - Vec3::from(expected)).length() < 1e-6);
        assert!((Vec3::from(zero.sun_direction).length() - 1.0).abs() < 1e-6);
    }

    #[test]
    fn uniform_layout_is_192_bytes_and_16_byte_aligned() {
        assert_eq!(192, std::mem::size_of::<AtmosphereUniform>());
        assert_eq!(
            ATMOSPHERE_UNIFORM_BYTES,
            std::mem::size_of::<AtmosphereUniform>()
        );
        assert_eq!(0, ATMOSPHERE_UNIFORM_BYTES % 16);
        assert_eq!(16, std::mem::align_of::<AtmosphereUniform>());
        assert_eq!(
            0,
            std::mem::offset_of!(AtmosphereUniform, inverse_view_projection)
        );
        assert_eq!(64, std::mem::offset_of!(AtmosphereUniform, camera_origin));
        assert_eq!(80, std::mem::offset_of!(AtmosphereUniform, sun_direction));
        assert_eq!(96, std::mem::offset_of!(AtmosphereUniform, sun_color));
        assert_eq!(112, std::mem::offset_of!(AtmosphereUniform, zenith_color));
        assert_eq!(128, std::mem::offset_of!(AtmosphereUniform, horizon_color));
        assert_eq!(144, std::mem::offset_of!(AtmosphereUniform, ground_color));
        assert_eq!(160, std::mem::offset_of!(AtmosphereUniform, fog_color));
        assert_eq!(176, std::mem::offset_of!(AtmosphereUniform, params));
    }

    #[test]
    fn uniform_packs_sun_disk_and_enabled_flag() {
        let settings = AtmosphereSettings {
            sun_direction: [0.0, 2.0, 0.0],
            sun_color: [0.5, 0.25, 0.125],
            sun_intensity: 4.0,
            fog_density: 0.001,
            fog_height_falloff: 0.002,
            sky_intensity: 1.5,
            sun_disk_size: 2.0,
            ..AtmosphereSettings::default()
        };
        let frame = test_frame(settings);
        let uniform = frame.uniform();
        assert_eq!(
            [0.0, 1.0, 0.0],
            [
                uniform.sun_direction[0],
                uniform.sun_direction[1],
                uniform.sun_direction[2]
            ]
        );
        assert!((uniform.sun_direction[3] - 2.0f32.to_radians().cos()).abs() < 1e-6);
        assert_eq!([2.0, 1.0, 0.5, 0.0], uniform.sun_color);
        assert_eq!([0.001, 0.002, 1.5, 1.0], uniform.params);
        assert_eq!([16_000.0, 420.0, 16_000.0, 0.0], uniform.camera_origin);
        assert!(uniform
            .inverse_view_projection
            .iter()
            .flatten()
            .all(|value| value.is_finite()));

        let disabled = AtmosphereUniform::disabled();
        assert_eq!(0.0, disabled.params[3]);
        assert!(disabled.sun_color.iter().all(|value| *value == 0.0));
    }

    #[test]
    fn singular_view_projection_falls_back_to_a_finite_uniform() {
        let frame = AtmosphereFrame::new(
            Mat4::ZERO,
            [f64::MAX, f64::MIN_POSITIVE, -16_000.0],
            AtmosphereSettings::default(),
        );
        let uniform = frame.uniform();
        assert_eq!(
            Mat4::IDENTITY.to_cols_array_2d(),
            uniform.inverse_view_projection
        );
        assert!(uniform
            .inverse_view_projection
            .iter()
            .flatten()
            .chain(uniform.camera_origin.iter())
            .chain(uniform.sun_direction.iter())
            .chain(uniform.sun_color.iter())
            .chain(uniform.zenith_color.iter())
            .chain(uniform.horizon_color.iter())
            .chain(uniform.ground_color.iter())
            .chain(uniform.fog_color.iter())
            .chain(uniform.params.iter())
            .all(|value| value.is_finite()));
    }

    /// CPU mirror of the shader's key terms. The GPU probe checks pixels; this
    /// test keeps the ray reconstruction and radiance math finite on the host,
    /// including a degenerate matrix that sanitization replaced with identity.
    fn sky_radiance(uniform: &AtmosphereUniform, ndc: Vec3) -> [f32; 3] {
        let near = Vec4::new(ndc.x, ndc.y, 0.0, 1.0);
        let far = Vec4::new(ndc.x, ndc.y, 1.0, 1.0);
        let matrix = Mat4::from_cols_array_2d(&uniform.inverse_view_projection);
        let near = matrix * near;
        let far = matrix * far;
        if near.w.abs() < 1e-6 || far.w.abs() < 1e-6 {
            return [0.0, 0.0, 0.0];
        }
        let direction = (far.truncate() / far.w - near.truncate() / near.w).normalize();
        let up = direction.y.clamp(-1.0, 1.0);
        let zenith = Vec3::from_slice(&uniform.zenith_color[..3]);
        let horizon = Vec3::from_slice(&uniform.horizon_color[..3]);
        let ground = Vec3::from_slice(&uniform.ground_color[..3]);
        let mut color = zenith.lerp(horizon, (1.0 - up.max(0.0)).powf(4.0));
        if up < 0.0 {
            color = color.lerp(ground, (-up / 0.35).clamp(0.0, 1.0));
        }
        let haze_falloff =
            14.0 + (10.0 - 14.0) * (uniform.camera_origin[1].max(0.0) / 4000.0).clamp(0.0, 1.0);
        let haze = (-up.abs() * haze_falloff).exp();
        color = color.lerp(horizon, haze * 0.30);
        let sun = Vec3::from_slice(&uniform.sun_direction[..3]).normalize();
        let cos_theta = direction.dot(sun).clamp(-1.0, 1.0);
        let rayleigh = 0.75 * (1.0 + cos_theta * cos_theta);
        let g = 0.76f32;
        let mie_denom = (1.0 + g * g - 2.0 * g * cos_theta).max(1e-4);
        let mie = (1.0 - g * g) / (4.0 * std::f32::consts::PI * mie_denom * mie_denom.sqrt());
        let phase = 0.35 * rayleigh + 0.8 * mie;
        let disk_cos = uniform.sun_direction[3].clamp(-1.0, 1.0);
        let disk = smoothstep(disk_cos - 0.0008, disk_cos + 0.0008, cos_theta);
        let glow = 0.18 * cos_theta.max(0.0).powf(24.0) + 0.35 * cos_theta.max(0.0).powf(512.0);
        let sun_color = Vec3::from_slice(&uniform.sun_color[..3]);
        let radiance = color * uniform.params[2] + sun_color * (disk + glow * phase * 1.2);
        radiance.max(Vec3::ZERO).to_array()
    }

    fn smoothstep(edge0: f32, edge1: f32, x: f32) -> f32 {
        let t = ((x - edge0) / (edge1 - edge0)).clamp(0.0, 1.0);
        t * t * (3.0 - 2.0 * t)
    }

    #[test]
    fn sky_math_is_finite_and_has_a_gradient() {
        let frame = test_frame(AtmosphereSettings::default());
        let uniform = frame.uniform();
        let mut colors = Vec::new();
        for ndc in [
            Vec3::new(-0.9, -0.9, 0.0),
            Vec3::new(0.0, 0.9, 0.0),
            Vec3::new(0.9, 0.9, 0.0),
        ] {
            let color = sky_radiance(&uniform, ndc);
            assert!(color.iter().all(|channel| channel.is_finite()));
            colors.push(color);
        }
        // Looking up is not the same radiance as looking down.
        let up = Vec3::from(colors[1]);
        let down = Vec3::from(colors[0]);
        assert!((up - down).length() > 0.05);

        let degenerate =
            AtmosphereFrame::new(Mat4::ZERO, [0.0, 0.0, 0.0], AtmosphereSettings::default())
                .uniform();
        for ndc in [Vec3::new(0.0, 0.0, 0.0), Vec3::new(1.0, -1.0, 0.0)] {
            assert!(sky_radiance(&degenerate, ndc)
                .iter()
                .all(|channel| channel.is_finite()));
        }
    }
}
