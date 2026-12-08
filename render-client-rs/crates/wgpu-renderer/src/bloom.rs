//! Threshold + mip-chain bloom for the opt-in HDR path.
//!
//! ## Chain
//!
//! Five `Rgba16Float` mips start at half the frame resolution and halve down
//! to a 1×1 floor. The first pass applies a soft-knee threshold and writes the
//! half-res mip; each following pass is a 4-tap box downsample. The upsample
//! chain then walks back from the smallest mip with a 9-tap tent filter and
//! additive blending, so every mip contributes to the next larger one. A final
//! additive composite adds the largest bloom mip into `hdr-color` before the
//! ACES tonemap.
//!
//! All bloom work stays linear and inside the HDR target. The default sRGB
//! path never constructs or reads any of it.

use bytemuck::{Pod, Zeroable};

/// Number of bloom mips. The first mip is half resolution.
pub const BLOOM_MIP_COUNT: usize = 5;

/// CPU-side bloom configuration. Values are sanitized before upload.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct BloomSettings {
    /// Run the threshold, downsample, upsample and composite passes.
    pub enabled: bool,
    /// Linear HDR brightness above which a pixel starts to bloom.
    pub threshold: f32,
    /// Soft-knee fraction of the threshold, `0` is a hard cutoff.
    pub soft_knee: f32,
    /// Additive composite strength.
    pub intensity: f32,
}

impl Default for BloomSettings {
    fn default() -> Self {
        Self {
            enabled: true,
            threshold: 1.0,
            soft_knee: 0.5,
            intensity: 0.12,
        }
    }
}

impl BloomSettings {
    fn sanitized(self) -> Self {
        Self {
            enabled: self.enabled,
            threshold: finite_or(self.threshold, 1.0).clamp(0.0, 64.0),
            soft_knee: finite_or(self.soft_knee, 0.5).clamp(0.0, 1.0),
            intensity: finite_or(self.intensity, 0.12).clamp(0.0, 8.0),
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

/// Extent of one bloom mip. Mip 0 is half the frame (rounded up), each next
/// mip halves again and never drops below one texel.
pub fn bloom_mip_extent(width: u32, height: u32, mip: usize) -> [u32; 2] {
    let base_width = width.max(1).div_ceil(2);
    let base_height = height.max(1).div_ceil(2);
    let shift = mip.min(BLOOM_MIP_COUNT - 1);
    [(base_width >> shift).max(1), (base_height >> shift).max(1)]
}

#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, Default, PartialEq, Pod, Zeroable)]
struct BloomUniform {
    /// `x` threshold, `y` soft knee, `z` intensity, `w` reserved.
    params: [f32; 4],
}

struct BloomMip {
    _texture: wgpu::Texture,
    view: wgpu::TextureView,
}

impl BloomMip {
    fn new(device: &wgpu::Device, label: &str, width: u32, height: u32) -> Self {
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
            format: wgpu::TextureFormat::Rgba16Float,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
            view_formats: &[],
        });
        let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
        Self {
            _texture: texture,
            view,
        }
    }
}

pub(crate) struct BloomRenderer {
    uniform: wgpu::Buffer,
    sampler: wgpu::Sampler,
    bgl: wgpu::BindGroupLayout,
    threshold_pipeline: wgpu::RenderPipeline,
    downsample_pipeline: wgpu::RenderPipeline,
    upsample_pipeline: wgpu::RenderPipeline,
    composite_pipeline: wgpu::RenderPipeline,
    mips: Vec<BloomMip>,
    threshold_bind_group: wgpu::BindGroup,
    downsample_bind_groups: Vec<wgpu::BindGroup>,
    upsample_bind_groups: Vec<wgpu::BindGroup>,
    composite_bind_group: wgpu::BindGroup,
    enabled: bool,
}

impl BloomRenderer {
    pub(crate) fn new(
        device: &wgpu::Device,
        width: u32,
        height: u32,
        hdr_view: &wgpu::TextureView,
        hdr_format: wgpu::TextureFormat,
    ) -> Self {
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-bloom-uniform"),
            size: std::mem::size_of::<BloomUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-bloom-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Nearest,
            ..Default::default()
        });
        let bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-bloom-bgl"),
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
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-bloom-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/bloom.wgsl").into()),
        });
        let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-bloom-layout"),
            bind_group_layouts: &[Some(&bgl)],
            immediate_size: 0,
        });
        let threshold_pipeline = create_pipeline(
            device,
            &shader,
            &layout,
            "fs_main",
            wgpu::TextureFormat::Rgba16Float,
            None,
            "oncraft-bloom-threshold-pipeline",
        );
        let downsample_pipeline = create_pipeline(
            device,
            &shader,
            &layout,
            "fs_downsample",
            wgpu::TextureFormat::Rgba16Float,
            None,
            "oncraft-bloom-downsample-pipeline",
        );
        let upsample_pipeline = create_pipeline(
            device,
            &shader,
            &layout,
            "fs_upsample",
            wgpu::TextureFormat::Rgba16Float,
            Some(additive_blend_state()),
            "oncraft-bloom-upsample-pipeline",
        );
        let composite_pipeline = create_pipeline(
            device,
            &shader,
            &layout,
            "fs_composite",
            hdr_format,
            Some(additive_blend_state()),
            "oncraft-bloom-composite-pipeline",
        );

        let mips = create_mips(device, width, height);
        let (
            threshold_bind_group,
            downsample_bind_groups,
            upsample_bind_groups,
            composite_bind_group,
        ) = create_bind_groups(device, &bgl, &mips, hdr_view, &sampler, &uniform);

        Self {
            uniform,
            sampler,
            bgl,
            threshold_pipeline,
            downsample_pipeline,
            upsample_pipeline,
            composite_pipeline,
            mips,
            threshold_bind_group,
            downsample_bind_groups,
            upsample_bind_groups,
            composite_bind_group,
            enabled: false,
        }
    }

    pub(crate) fn prepare(&mut self, queue: &wgpu::Queue, settings: BloomSettings) {
        let settings = settings.sanitized();
        self.enabled = settings.enabled;
        if !self.enabled {
            return;
        }
        queue.write_buffer(
            &self.uniform,
            0,
            bytemuck::bytes_of(&BloomUniform {
                params: [
                    settings.threshold,
                    settings.soft_knee,
                    settings.intensity,
                    0.0,
                ],
            }),
        );
    }

    pub(crate) fn encode(&self, encoder: &mut wgpu::CommandEncoder, hdr_view: &wgpu::TextureView) {
        if !self.enabled || self.mips.is_empty() {
            return;
        }
        encode_clear_pass(
            encoder,
            "oncraft-bloom-threshold",
            &self.mips[0].view,
            &self.threshold_pipeline,
            &self.threshold_bind_group,
        );
        for mip in 1..self.mips.len() {
            encode_clear_pass(
                encoder,
                "oncraft-bloom-downsample",
                &self.mips[mip].view,
                &self.downsample_pipeline,
                &self.downsample_bind_groups[mip - 1],
            );
        }
        // Walk from the smallest mip back to mip 0. Additive blending keeps
        // the downsampled contribution already stored in each target.
        for mip in (0..self.mips.len() - 1).rev() {
            encode_load_pass(
                encoder,
                "oncraft-bloom-upsample",
                &self.mips[mip].view,
                &self.upsample_pipeline,
                &self.upsample_bind_groups[mip],
            );
        }
        encode_load_pass(
            encoder,
            "oncraft-bloom-composite",
            hdr_view,
            &self.composite_pipeline,
            &self.composite_bind_group,
        );
    }

    pub(crate) fn resize(
        &mut self,
        device: &wgpu::Device,
        width: u32,
        height: u32,
        hdr_view: &wgpu::TextureView,
    ) {
        self.mips = create_mips(device, width, height);
        let (
            threshold_bind_group,
            downsample_bind_groups,
            upsample_bind_groups,
            composite_bind_group,
        ) = create_bind_groups(
            device,
            &self.bgl,
            &self.mips,
            hdr_view,
            &self.sampler,
            &self.uniform,
        );
        self.threshold_bind_group = threshold_bind_group;
        self.downsample_bind_groups = downsample_bind_groups;
        self.upsample_bind_groups = upsample_bind_groups;
        self.composite_bind_group = composite_bind_group;
    }
}

fn create_mips(device: &wgpu::Device, width: u32, height: u32) -> Vec<BloomMip> {
    (0..BLOOM_MIP_COUNT)
        .map(|mip| {
            let [mip_width, mip_height] = bloom_mip_extent(width, height, mip);
            BloomMip::new(device, "oncraft-bloom-mip", mip_width, mip_height)
        })
        .collect()
}

fn create_bind_groups(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    mips: &[BloomMip],
    hdr_view: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
    uniform: &wgpu::Buffer,
) -> (
    wgpu::BindGroup,
    Vec<wgpu::BindGroup>,
    Vec<wgpu::BindGroup>,
    wgpu::BindGroup,
) {
    let threshold = create_bind_group(device, layout, hdr_view, sampler, uniform);
    let mut downsample = Vec::with_capacity(mips.len().saturating_sub(1));
    let mut upsample = Vec::with_capacity(mips.len().saturating_sub(1));
    for mip in 0..mips.len().saturating_sub(1) {
        downsample.push(create_bind_group(
            device,
            layout,
            &mips[mip].view,
            sampler,
            uniform,
        ));
        upsample.push(create_bind_group(
            device,
            layout,
            &mips[mip + 1].view,
            sampler,
            uniform,
        ));
    }
    let composite = create_bind_group(device, layout, &mips[0].view, sampler, uniform);
    (threshold, downsample, upsample, composite)
}

fn create_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    texture: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
    uniform: &wgpu::Buffer,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-bloom-bg"),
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

fn create_pipeline(
    device: &wgpu::Device,
    shader: &wgpu::ShaderModule,
    layout: &wgpu::PipelineLayout,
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
            entry_point: Some("vs_main"),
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

fn encode_load_pass(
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
                load: wgpu::LoadOp::Load,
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

fn additive_blend_state() -> wgpu::BlendState {
    let component = wgpu::BlendComponent {
        src_factor: wgpu::BlendFactor::One,
        dst_factor: wgpu::BlendFactor::One,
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
    fn bloom_mips_start_at_half_resolution_and_halve() {
        let sizes: Vec<[u32; 2]> = (0..BLOOM_MIP_COUNT)
            .map(|mip| bloom_mip_extent(640, 480, mip))
            .collect();
        assert_eq!(
            vec![[320, 240], [160, 120], [80, 60], [40, 30], [20, 15],],
            sizes
        );
    }

    #[test]
    fn bloom_mips_round_odd_sizes_and_never_hit_zero() {
        let sizes: Vec<[u32; 2]> = (0..BLOOM_MIP_COUNT)
            .map(|mip| bloom_mip_extent(641, 481, mip))
            .collect();
        assert_eq!(
            vec![[321, 241], [160, 120], [80, 60], [40, 30], [20, 15],],
            sizes
        );
        for mip in 0..BLOOM_MIP_COUNT {
            assert_eq!([1, 1], bloom_mip_extent(1, 1, mip));
        }
        // Out-of-range mip indices are clamped to the last mip.
        assert_eq!([20, 15], bloom_mip_extent(640, 480, 99));
    }

    #[test]
    fn bloom_uniform_matches_the_wgsl_layout() {
        assert_eq!(16, std::mem::size_of::<BloomUniform>());
        assert_eq!(16, std::mem::align_of::<BloomUniform>());
    }

    #[test]
    fn bloom_settings_are_sanitized() {
        let settings = BloomSettings {
            enabled: true,
            threshold: f32::NAN,
            soft_knee: -1.0,
            intensity: 100.0,
        }
        .sanitized();
        assert_eq!(1.0, settings.threshold);
        assert_eq!(0.0, settings.soft_knee);
        assert_eq!(8.0, settings.intensity);
    }
}
