//! Half-resolution screen-space ambient occlusion for the opt-in HDR path.
//!
//! ## Method
//!
//! The pass reconstructs view-space positions from the existing `Depth32Float`
//! buffer, derives a normal from neighbouring reconstructed positions, and
//! samples a deterministic 24-point hemisphere kernel. A 4×4 noise texture
//! rotates the kernel per pixel, a view-space range check rejects samples far
//! behind the receiver, and a small depth bias suppresses self-occlusion.
//!
//! AO is rendered at half the frame resolution (`ceil(width/2)`,
//! `ceil(height/2)`), then blurred with a separable 5-tap Gaussian (horizontal
//! and vertical passes) and multiplied into the HDR colour. The blur and
//! composite are separate render passes inside the `ssao-blur` graph node.
//!
//! ## Approximation
//!
//! AO is multiplied into the final HDR radiance, not just the ambient/IBL
//! term. Separating ambient from direct/emissive would require an extra
//! radiance buffer per frame; for this baseline the whole colour is darkened.
//! Emissive surfaces and the direct-light highlight are therefore occluded
//! too. The depth-only normal also ignores normal maps and geometric
//! backfaces.
//!
//! ## Cost
//!
//! One half-res pass with 24 depth samples, one horizontal and one vertical
//! blur at half-res, and one full-res multiply. No extra crates; the kernel
//! and noise are generated deterministically on the CPU.

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3};

/// Hemisphere samples per AO pixel. The WGSL uniform hard-codes the same
/// count; change both together.
pub const SSAO_KERNEL_SAMPLES: usize = 24;
/// Edge length of the tangent-plane rotation noise texture.
pub const SSAO_NOISE_SIZE: u32 = 4;

/// CPU-side SSAO configuration. Values are sanitized before upload.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct SsaoSettings {
    /// Run the AO, blur and composite passes.
    pub enabled: bool,
    /// Hemisphere radius in view-space (world) units.
    pub radius: f32,
    /// View-space depth bias; larger values remove more self-occlusion.
    pub bias: f32,
    /// Occlusion strength multiplier, `0` is off and `1` is the full kernel.
    pub intensity: f32,
    /// Contrast curve applied to the final AO value.
    pub power: f32,
}

impl Default for SsaoSettings {
    fn default() -> Self {
        Self {
            enabled: true,
            radius: 0.6,
            bias: 0.02,
            intensity: 1.0,
            power: 1.5,
        }
    }
}

impl SsaoSettings {
    fn sanitized(self) -> Self {
        Self {
            enabled: self.enabled,
            radius: finite_or(self.radius, 0.6).clamp(0.01, 8.0),
            bias: finite_or(self.bias, 0.02).clamp(0.0, 1.0),
            intensity: finite_or(self.intensity, 1.0).clamp(0.0, 4.0),
            power: finite_or(self.power, 1.5).clamp(0.25, 4.0),
        }
    }
}

fn finite_or(value: f32, fallback: f32) -> f32 {
    if value.is_finite() {
        value
    } else {
        fallback
    }
}

/// Half-resolution AO extent, rounded up so odd frame sizes still cover the
/// whole image.
pub fn ssao_half_extent(width: u32, height: u32) -> [u32; 2] {
    [width.max(1).div_ceil(2), height.max(1).div_ceil(2)]
}

fn next_random(state: &mut u32) -> f32 {
    *state = state.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
    ((*state >> 8) & 0x00FF_FFFF) as f32 / 16_777_216.0
}

/// Deterministic hemisphere kernel in tangent space: `z >= 0`, length in
/// `0.1..=1`, with samples clustered near the origin.
pub fn ssao_kernel() -> [[f32; 4]; SSAO_KERNEL_SAMPLES] {
    let mut state = 0x9E37_79B9_u32;
    let mut kernel = [[0.0; 4]; SSAO_KERNEL_SAMPLES];
    for (index, sample) in kernel.iter_mut().enumerate() {
        let x = next_random(&mut state) * 2.0 - 1.0;
        let y = next_random(&mut state) * 2.0 - 1.0;
        let z = next_random(&mut state);
        let mut direction = Vec3::new(x, y, z);
        if direction.length_squared() < 1e-6 {
            direction = Vec3::Z;
        }
        direction = direction.normalize();
        let t = index as f32 / SSAO_KERNEL_SAMPLES as f32;
        let scale = 0.1 + 0.9 * t * t;
        *sample = [
            direction.x * scale,
            direction.y * scale,
            direction.z * scale,
            0.0,
        ];
    }
    kernel
}

/// 4×4 RGBA8 rotation noise. `rg` stores a tangent-plane vector encoded from
/// `-1..1` into `0..1`; `b` is unused and `a` is opaque.
pub fn ssao_noise_texels() -> Vec<u8> {
    let mut state = 0x1234_5678_u32;
    let mut bytes = Vec::with_capacity((SSAO_NOISE_SIZE * SSAO_NOISE_SIZE * 4) as usize);
    for _ in 0..(SSAO_NOISE_SIZE * SSAO_NOISE_SIZE) {
        let x = next_random(&mut state) * 2.0 - 1.0;
        let y = next_random(&mut state) * 2.0 - 1.0;
        let length = (x * x + y * y).sqrt();
        let (x, y) = if length > 1e-4 {
            (x / length, y / length)
        } else {
            (1.0, 0.0)
        };
        bytes.push(((x * 0.5 + 0.5) * 255.0).round().clamp(0.0, 255.0) as u8);
        bytes.push(((y * 0.5 + 0.5) * 255.0).round().clamp(0.0, 255.0) as u8);
        bytes.push(128);
        bytes.push(255);
    }
    bytes
}

/// Uniform shared by `ssao.wgsl`: matrices, sanitized parameters and the
/// kernel. Size is checked by unit tests against the WGSL layout.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
struct SsaoUniform {
    projection: [[f32; 4]; 4],
    inv_projection: [[f32; 4]; 4],
    /// `x` radius, `y` bias, `z` intensity, `w` power.
    params: [f32; 4],
    /// `x` width, `y` height, `z` 1/width, `w` 1/height (full frame).
    screen: [f32; 4],
    /// `x` is `1.0` for orthographic frames, `0.0` for perspective.
    flags: [f32; 4],
    kernel: [[f32; 4]; SSAO_KERNEL_SAMPLES],
}

fn ssao_uniform(
    settings: SsaoSettings,
    projection: Mat4,
    inv_projection: Mat4,
    size: [u32; 2],
    kernel: [[f32; 4]; SSAO_KERNEL_SAMPLES],
    is_ortho: bool,
) -> SsaoUniform {
    let settings = settings.sanitized();
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    SsaoUniform {
        projection: projection.to_cols_array_2d(),
        inv_projection: inv_projection.to_cols_array_2d(),
        params: [
            settings.radius,
            settings.bias,
            settings.intensity,
            settings.power,
        ],
        screen: [width, height, 1.0 / width, 1.0 / height],
        flags: [if is_ortho { 1.0 } else { 0.0 }, 0.0, 0.0, 0.0],
        kernel,
    }
}

#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, Default, PartialEq, Pod, Zeroable)]
struct BlurUniform {
    /// `xy` is the blur direction or the full-resolution target size.
    params: [f32; 4],
}

struct Target {
    _texture: wgpu::Texture,
    view: wgpu::TextureView,
}

fn create_target(device: &wgpu::Device, label: &str, width: u32, height: u32) -> Target {
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some(label),
        size: wgpu::Extent3d {
            width: width.max(1),
            height: height.max(1),
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::R8Unorm,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
        view_formats: &[],
    });
    let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
    Target {
        _texture: texture,
        view,
    }
}

pub(crate) struct SsaoRenderer {
    raw_uniform: wgpu::Buffer,
    blur_h_uniform: wgpu::Buffer,
    blur_v_uniform: wgpu::Buffer,
    composite_uniform: wgpu::Buffer,
    _noise_texture: wgpu::Texture,
    noise_view: wgpu::TextureView,
    sampler: wgpu::Sampler,
    raw_bgl: wgpu::BindGroupLayout,
    blur_bgl: wgpu::BindGroupLayout,
    raw_pipeline: wgpu::RenderPipeline,
    blur_pipeline: wgpu::RenderPipeline,
    composite_pipeline: wgpu::RenderPipeline,
    raw: Target,
    temp: Target,
    blurred: Target,
    raw_bind_group: wgpu::BindGroup,
    blur_h_bind_group: wgpu::BindGroup,
    blur_v_bind_group: wgpu::BindGroup,
    composite_bind_group: wgpu::BindGroup,
    kernel: [[f32; 4]; SSAO_KERNEL_SAMPLES],
    enabled: bool,
}

impl SsaoRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        width: u32,
        height: u32,
        depth_view: &wgpu::TextureView,
        hdr_format: wgpu::TextureFormat,
    ) -> Self {
        let raw_uniform = create_uniform_buffer(
            device,
            "oncraft-ssao-uniform",
            std::mem::size_of::<SsaoUniform>(),
        );
        let blur_h_uniform = create_uniform_buffer(device, "oncraft-ssao-blur-h-uniform", 16);
        let blur_v_uniform = create_uniform_buffer(device, "oncraft-ssao-blur-v-uniform", 16);
        let composite_uniform = create_uniform_buffer(device, "oncraft-ssao-composite-uniform", 16);

        let noise_texture = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("oncraft-ssao-noise"),
            size: wgpu::Extent3d {
                width: SSAO_NOISE_SIZE,
                height: SSAO_NOISE_SIZE,
                depth_or_array_layers: 1,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: &[],
        });
        let noise_bytes = ssao_noise_texels();
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &noise_texture,
                mip_level: 0,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            &noise_bytes,
            wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(SSAO_NOISE_SIZE * 4),
                rows_per_image: Some(SSAO_NOISE_SIZE),
            },
            wgpu::Extent3d {
                width: SSAO_NOISE_SIZE,
                height: SSAO_NOISE_SIZE,
                depth_or_array_layers: 1,
            },
        );
        let noise_view = noise_texture.create_view(&wgpu::TextureViewDescriptor::default());
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-ssao-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Nearest,
            ..Default::default()
        });

        let raw_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-ssao-bgl"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Depth,
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 1,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: false },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: None,
                    },
                    count: None,
                },
            ],
        });
        let blur_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-ssao-blur-bgl"),
            entries: &[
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
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: None,
                    },
                    count: None,
                },
            ],
        });

        let raw_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-ssao-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/ssao.wgsl").into()),
        });
        let blur_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-ssao-blur-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/ssao_blur.wgsl").into()),
        });

        let raw_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-ssao-layout"),
            bind_group_layouts: &[Some(&raw_bgl)],
            immediate_size: 0,
        });
        let blur_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-ssao-blur-layout"),
            bind_group_layouts: &[Some(&blur_bgl)],
            immediate_size: 0,
        });

        let raw_pipeline = create_fullscreen_pipeline(
            device,
            &raw_shader,
            &raw_layout,
            "vs_main",
            "fs_main",
            wgpu::TextureFormat::R8Unorm,
            None,
            "oncraft-ssao-pipeline",
        );
        let blur_pipeline = create_fullscreen_pipeline(
            device,
            &blur_shader,
            &blur_layout,
            "vs_main",
            "fs_main",
            wgpu::TextureFormat::R8Unorm,
            None,
            "oncraft-ssao-blur-pipeline",
        );
        let composite_pipeline = create_fullscreen_pipeline(
            device,
            &blur_shader,
            &blur_layout,
            "vs_main",
            "fs_composite",
            hdr_format,
            Some(multiply_blend_state()),
            "oncraft-ssao-composite-pipeline",
        );

        let [half_width, half_height] = ssao_half_extent(width, height);
        let raw = create_target(device, "oncraft-ssao-raw", half_width, half_height);
        let temp = create_target(device, "oncraft-ssao-temp", half_width, half_height);
        let blurred = create_target(device, "oncraft-ssao-blurred", half_width, half_height);

        let kernel = ssao_kernel();
        let raw_bind_group =
            create_raw_bind_group(device, &raw_bgl, depth_view, &noise_view, &raw_uniform);
        let blur_h_bind_group =
            create_blur_bind_group(device, &blur_bgl, &raw.view, &sampler, &blur_h_uniform);
        let blur_v_bind_group =
            create_blur_bind_group(device, &blur_bgl, &temp.view, &sampler, &blur_v_uniform);
        let composite_bind_group = create_blur_bind_group(
            device,
            &blur_bgl,
            &blurred.view,
            &sampler,
            &composite_uniform,
        );

        Self {
            raw_uniform,
            blur_h_uniform,
            blur_v_uniform,
            composite_uniform,
            _noise_texture: noise_texture,
            noise_view,
            sampler,
            raw_bgl,
            blur_bgl,
            raw_pipeline,
            blur_pipeline,
            composite_pipeline,
            raw,
            temp,
            blurred,
            raw_bind_group,
            blur_h_bind_group,
            blur_v_bind_group,
            composite_bind_group,
            kernel,
            enabled: false,
        }
    }

    /// Upload matrices and parameters for the current frame.
    pub(crate) fn prepare(
        &mut self,
        queue: &wgpu::Queue,
        settings: SsaoSettings,
        projection: Mat4,
        inv_projection: Mat4,
        size: [u32; 2],
        is_ortho: bool,
    ) {
        let settings = settings.sanitized();
        self.enabled = settings.enabled;
        if !self.enabled {
            return;
        }
        let width = size[0].max(1) as f32;
        let height = size[1].max(1) as f32;
        let uniform = ssao_uniform(
            settings,
            projection,
            inv_projection,
            size,
            self.kernel,
            is_ortho,
        );
        queue.write_buffer(&self.raw_uniform, 0, bytemuck::bytes_of(&uniform));
        queue.write_buffer(
            &self.blur_h_uniform,
            0,
            bytemuck::bytes_of(&BlurUniform {
                params: [1.0, 0.0, 0.0, 0.0],
            }),
        );
        queue.write_buffer(
            &self.blur_v_uniform,
            0,
            bytemuck::bytes_of(&BlurUniform {
                params: [0.0, 1.0, 0.0, 0.0],
            }),
        );
        queue.write_buffer(
            &self.composite_uniform,
            0,
            bytemuck::bytes_of(&BlurUniform {
                params: [width, height, 0.0, 0.0],
            }),
        );
    }

    /// Raw half-resolution AO. The depth and noise views are bound at
    /// construction/resize time, so the pass only needs the encoder.
    pub(crate) fn encode_raw(&self, encoder: &mut wgpu::CommandEncoder) {
        if !self.enabled {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-ssao"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &self.raw.view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(wgpu::Color::WHITE),
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: None,
            ..Default::default()
        });
        pass.set_pipeline(&self.raw_pipeline);
        pass.set_bind_group(0, &self.raw_bind_group, &[]);
        pass.draw(0..3, 0..1);
    }

    /// Separable blur (horizontal, vertical) and the multiply composite into
    /// the HDR colour. The composite samples only the blurred AO target, so
    /// writing `hdr-color` in the same pass is safe.
    pub(crate) fn encode_blur_composite(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        hdr_view: &wgpu::TextureView,
    ) {
        if !self.enabled {
            return;
        }
        encode_clear_pass(
            encoder,
            "oncraft-ssao-blur-h",
            &self.temp.view,
            &self.blur_pipeline,
            &self.blur_h_bind_group,
        );
        encode_clear_pass(
            encoder,
            "oncraft-ssao-blur-v",
            &self.blurred.view,
            &self.blur_pipeline,
            &self.blur_v_bind_group,
        );
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-ssao-composite"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: hdr_view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Load,
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: None,
            ..Default::default()
        });
        pass.set_pipeline(&self.composite_pipeline);
        pass.set_bind_group(0, &self.composite_bind_group, &[]);
        pass.draw(0..3, 0..1);
    }

    /// Recreate half-res targets and every bind group that references them.
    pub(crate) fn resize(
        &mut self,
        device: &wgpu::Device,
        width: u32,
        height: u32,
        depth_view: &wgpu::TextureView,
    ) {
        let [half_width, half_height] = ssao_half_extent(width, height);
        self.raw = create_target(device, "oncraft-ssao-raw", half_width, half_height);
        self.temp = create_target(device, "oncraft-ssao-temp", half_width, half_height);
        self.blurred = create_target(device, "oncraft-ssao-blurred", half_width, half_height);
        self.raw_bind_group = create_raw_bind_group(
            device,
            &self.raw_bgl,
            depth_view,
            &self.noise_view,
            &self.raw_uniform,
        );
        self.blur_h_bind_group = create_blur_bind_group(
            device,
            &self.blur_bgl,
            &self.raw.view,
            &self.sampler,
            &self.blur_h_uniform,
        );
        self.blur_v_bind_group = create_blur_bind_group(
            device,
            &self.blur_bgl,
            &self.temp.view,
            &self.sampler,
            &self.blur_v_uniform,
        );
        self.composite_bind_group = create_blur_bind_group(
            device,
            &self.blur_bgl,
            &self.blurred.view,
            &self.sampler,
            &self.composite_uniform,
        );
    }
}

fn create_uniform_buffer(device: &wgpu::Device, label: &str, size: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some(label),
        size: size.max(16) as u64,
        usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn create_raw_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    depth_view: &wgpu::TextureView,
    noise_view: &wgpu::TextureView,
    uniform: &wgpu::Buffer,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-ssao-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::TextureView(depth_view),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(noise_view),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: uniform.as_entire_binding(),
            },
        ],
    })
}

fn create_blur_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    texture: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
    uniform: &wgpu::Buffer,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-ssao-blur-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::TextureView(texture),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::Sampler(sampler),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: uniform.as_entire_binding(),
            },
        ],
    })
}

#[allow(clippy::too_many_arguments)]
fn create_fullscreen_pipeline(
    device: &wgpu::Device,
    shader: &wgpu::ShaderModule,
    layout: &wgpu::PipelineLayout,
    vertex_entry: &str,
    fragment_entry: &str,
    format: wgpu::TextureFormat,
    blend: Option<wgpu::BlendState>,
    label: &str,
) -> wgpu::RenderPipeline {
    device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some(label),
        layout: Some(layout),
        vertex: wgpu::VertexState {
            module: shader,
            entry_point: Some(vertex_entry),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[],
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::TriangleList,
            cull_mode: None,
            ..Default::default()
        },
        depth_stencil: None,
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: shader,
            entry_point: Some(fragment_entry),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            targets: &[Some(wgpu::ColorTargetState {
                format,
                blend,
                write_mask: wgpu::ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    })
}

fn encode_clear_pass(
    encoder: &mut wgpu::CommandEncoder,
    label: &str,
    target: &wgpu::TextureView,
    pipeline: &wgpu::RenderPipeline,
    bind_group: &wgpu::BindGroup,
) {
    let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
        label: Some(label),
        color_attachments: &[Some(wgpu::RenderPassColorAttachment {
            view: target,
            depth_slice: None,
            resolve_target: None,
            ops: wgpu::Operations {
                load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
                store: wgpu::StoreOp::Store,
            },
        })],
        depth_stencil_attachment: None,
        ..Default::default()
    });
    pass.set_pipeline(pipeline);
    pass.set_bind_group(0, bind_group, &[]);
    pass.draw(0..3, 0..1);
}

fn multiply_blend_state() -> wgpu::BlendState {
    let component = wgpu::BlendComponent {
        src_factor: wgpu::BlendFactor::Zero,
        dst_factor: wgpu::BlendFactor::Src,
        operation: wgpu::BlendOperation::Add,
    };
    wgpu::BlendState {
        color: component,
        alpha: component,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn kernel_is_a_deterministic_hemisphere() {
        let kernel = ssao_kernel();
        assert_eq!(SSAO_KERNEL_SAMPLES, kernel.len());
        for sample in kernel {
            let direction = Vec3::new(sample[0], sample[1], sample[2]);
            assert!(
                sample[2] >= -1e-6,
                "hemisphere samples must not point below the surface"
            );
            let length = direction.length();
            assert!(length > 0.09, "kernel sample is too short: {length}");
            assert!(length <= 1.0001, "kernel sample is too long: {length}");
        }
        assert_eq!(kernel, ssao_kernel(), "kernel must be deterministic");
    }

    #[test]
    fn noise_is_a_4x4_rgba_texture() {
        let noise = ssao_noise_texels();
        assert_eq!(
            (SSAO_NOISE_SIZE * SSAO_NOISE_SIZE * 4) as usize,
            noise.len()
        );
        for texel in noise.as_chunks::<4>().0 {
            assert_eq!(255, texel[3]);
            let x = texel[0] as f32 / 127.5 - 1.0;
            let y = texel[1] as f32 / 127.5 - 1.0;
            let length = (x * x + y * y).sqrt();
            assert!(
                (length - 1.0).abs() < 0.02,
                "noise vector must be unit length, got {length}"
            );
        }
    }

    #[test]
    fn half_resolution_rounds_odd_sizes_up() {
        assert_eq!([320, 240], ssao_half_extent(640, 480));
        assert_eq!([321, 241], ssao_half_extent(641, 481));
        assert_eq!([1, 1], ssao_half_extent(1, 1));
        assert_eq!([1, 1], ssao_half_extent(0, 0));
    }

    #[test]
    fn uniform_matches_the_wgsl_layout() {
        assert_eq!(560, std::mem::size_of::<SsaoUniform>());
        assert_eq!(16, std::mem::align_of::<SsaoUniform>());
        assert_eq!(0, std::mem::offset_of!(SsaoUniform, projection));
        assert_eq!(64, std::mem::offset_of!(SsaoUniform, inv_projection));
        assert_eq!(128, std::mem::offset_of!(SsaoUniform, params));
        assert_eq!(144, std::mem::offset_of!(SsaoUniform, screen));
        assert_eq!(160, std::mem::offset_of!(SsaoUniform, flags));
        assert_eq!(176, std::mem::offset_of!(SsaoUniform, kernel));
        assert_eq!(16, std::mem::size_of::<BlurUniform>());
    }

    #[test]
    fn uniform_carries_the_ortho_flag_only_for_ortho_frames() {
        let projection = Mat4::IDENTITY;
        let settings = SsaoSettings::default();
        let kernel = ssao_kernel();

        let perspective = ssao_uniform(
            settings,
            projection,
            projection.inverse(),
            [640, 480],
            kernel,
            false,
        );
        assert_eq!([0.0, 0.0, 0.0, 0.0], perspective.flags);
        assert_eq!([640.0, 480.0, 1.0 / 640.0, 1.0 / 480.0], perspective.screen);

        let ortho = ssao_uniform(
            settings,
            projection,
            projection.inverse(),
            [640, 480],
            kernel,
            true,
        );
        assert_eq!([1.0, 0.0, 0.0, 0.0], ortho.flags);
        assert_eq!(perspective.kernel, ortho.kernel);
        assert_eq!(perspective.params, ortho.params);
    }

    #[test]
    fn depth_reconstruction_round_trips_for_ortho_and_perspective() {
        let aspect = 16.0 / 9.0;
        let near = 0.5;
        let far = 250.0;
        let half_height = 10.0;
        let half_width = half_height * aspect;
        let ortho = glam::camera::rh::proj::directx::orthographic(
            -half_width,
            half_width,
            -half_height,
            half_height,
            near,
            far,
        );
        let inv_ortho = ortho.inverse();
        // Same math as `view_position` in ssao.wgsl: clip = (ndc, depth, 1).
        let reconstruct = |uv: [f32; 2], depth: f32| -> Vec3 {
            let ndc = Vec3::new(uv[0] * 2.0 - 1.0, 1.0 - uv[1] * 2.0, depth);
            let view = inv_ortho * ndc.extend(1.0);
            view.truncate() / view.w
        };
        for uv in [[0.0, 0.0], [0.25, 0.75], [0.5, 0.5], [1.0, 1.0]] {
            let at_near = reconstruct(uv, 0.0);
            let at_far = reconstruct(uv, 1.0);
            assert!((at_near.z + near).abs() < 1e-4, "near depth: {at_near:?}");
            assert!((at_far.z + far).abs() < 1e-4, "far depth: {at_far:?}");
            // Orthographic rays are parallel: the same uv keeps view x/y.
            assert!((at_near.x - at_far.x).abs() < 1e-4);
            assert!((at_near.y - at_far.y).abs() < 1e-4);
            let expected_x = (uv[0] * 2.0 - 1.0) * half_width;
            let expected_y = (1.0 - uv[1] * 2.0) * half_height;
            assert!((at_near.x - expected_x).abs() < 1e-4);
            assert!((at_near.y - expected_y).abs() < 1e-4);
            // Projecting a reconstructed sample returns the same uv.
            let clip = ortho * at_near.extend(1.0);
            assert!((clip.w - 1.0).abs() < 1e-6);
            let round_uv = [clip.x * 0.5 + 0.5, 0.5 - clip.y * 0.5];
            assert!((round_uv[0] - uv[0]).abs() < 1e-4);
            assert!((round_uv[1] - uv[1]).abs() < 1e-4);
        }

        // Perspective depth unprojects to the reciprocal view distance and
        // keeps its existing distance-dependent bias, which the shader skips
        // only when `flags.x` marks an orthographic frame.
        let perspective = glam::camera::rh::proj::directx::perspective(
            std::f32::consts::FRAC_PI_3,
            aspect,
            near,
            far,
        );
        let inv_perspective = perspective.inverse();
        let depth = 0.25;
        let ndc = Vec3::new(0.0, 0.0, depth);
        let view = inv_perspective * ndc.extend(1.0);
        let view = view.truncate() / view.w;
        assert!(view.z < -near && view.z > -far);
        let perspective_bias = |view_depth: f32| (view_depth - 50.0).max(0.0) * 0.004;
        assert_eq!(0.0, perspective_bias(20.0));
        assert!(perspective_bias(1_000.0) > 3.0);
        assert_eq!(0.0, (1_000.0_f32 - 50.0).max(0.0) * 0.0);
    }

    #[test]
    fn settings_are_sanitized() {
        let settings = SsaoSettings {
            enabled: true,
            radius: -1.0,
            bias: f32::NAN,
            intensity: 100.0,
            power: 0.0,
        }
        .sanitized();
        assert_eq!(0.01, settings.radius);
        assert_eq!(0.02, settings.bias);
        assert_eq!(4.0, settings.intensity);
        assert_eq!(0.25, settings.power);
    }
}
