//! Opt-in FXAA on the final LDR/tonemapped image.
//!
//! FXAA is a *display-space* antialiasing pass: it reads the already
//! tonemapped sRGB image and writes the final `frame-color` target. It never
//! samples or writes `hdr-color`, so HDR lighting, SSAO and bloom keep their
//! existing arithmetic. The pass runs after `tonemap` in the HDR graph and
//! after the last 3D pass in the sRGB graph, always before `overlay`.
//!
//! ## Why an offscreen LDR target
//!
//! A render pass cannot sample the texture it writes. Instead of copying
//! `frame-color` into a scratch texture, the opt-in frame routes the LDR image
//! through [`FxaaTarget`] (same format as the frame target) and the `fxaa`
//! node reads that texture and writes `frame-color`. This works for
//! window/surface targets too and adds no copy.
//!
//! ## Variant
//!
//! [`shaders/fxaa.wgsl`](shaders/fxaa.wgsl) implements the compact
//! FXAA 3.11-style quality preset: 5-tap cross luma edge detection with an
//! early out, 8-neighbour luma gradients, a directional 4-tap resolve and the
//! `rgbA`/`rgbB` clamp that keeps the result inside the local luma range.
//! Luma is computed after a `1/2.2` perceptual encode because the sRGB sampler
//! returns linear values; colour blending itself stays linear and the sRGB
//! target performs the only encode on write.
//!
//! ## Default path
//!
//! [`FrameOptions::default`] has `fxaa = false`. The four existing
//! `render*` entry points pass that default, so they keep their previous
//! graphs, pass sets and bytes. When FXAA is disabled no pass is encoded and
//! [`crate::FrameTimings::fxaa_pixels`] stays `0`.
//!
//! [`FrameOptions`] also carries the opt-in [`FrameOptions::taa`] flag. TAA is
//! implemented in [`crate::taa`] and runs before FXAA when both are enabled; it
//! does not change any FXAA arithmetic.

/// Opt-in per-frame toggles that are not part of the scene description.
///
/// The default is the pre-FXAA renderer: no graph node, no pass, no pixels.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct FrameOptions {
    /// Run the `fxaa` node on the final LDR/tonemapped image, before `overlay`.
    pub fxaa: bool,
    /// Run the `particles` node when the caller supplied a non-empty
    /// [`crate::ParticleFrame`]. `false` keeps the pre-particle graph.
    pub particles: bool,
    /// Run the opt-in temporal anti-aliasing node. TAA runs after tonemap (or
    /// after the last sRGB writer) and before FXAA/overlay, so both may be
    /// enabled in the same frame: TAA first, then FXAA.
    pub taa: bool,
    /// Run a depth-only prepass for the opaque PBR batches and switch their
    /// colour pipeline to `depth_compare = Equal` with depth writes disabled.
    /// Off by default. The prepass writes exactly the depth the colour pass
    /// would have written, so pixels are unchanged; the cost is a second
    /// geometry pass, the benefit is that later colour work can use a
    /// depth-tested `Equal` pass and the prepass can be reused by effects.
    pub depth_prepass: bool,
    /// Write per-object screen-space motion vectors for PBR instances and make
    /// TAA consume them. Off by default. Pixels outside the PBR batches keep a
    /// zero/invalid vector and fall back to camera-only reprojection, so
    /// terrain, vegetation and particles remain camera-only (documented).
    pub motion_vectors: bool,
}

impl FrameOptions {
    /// Explicitly disabled options, identical to [`Self::default`].
    pub const NONE: Self = Self {
        fxaa: false,
        particles: false,
        taa: false,
        depth_prepass: false,
        motion_vectors: false,
    };

    /// Options with FXAA enabled.
    pub const FXAA: Self = Self {
        fxaa: true,
        particles: false,
        taa: false,
        depth_prepass: false,
        motion_vectors: false,
    };

    /// Options with particles enabled.
    pub const PARTICLES: Self = Self {
        fxaa: false,
        particles: true,
        taa: false,
        depth_prepass: false,
        motion_vectors: false,
    };

    /// Options with temporal anti-aliasing enabled.
    pub const TAA: Self = Self {
        fxaa: false,
        particles: false,
        taa: true,
        depth_prepass: false,
        motion_vectors: false,
    };

    /// Enable FXAA for this frame.
    pub fn with_fxaa(mut self) -> Self {
        self.fxaa = true;
        self
    }

    /// Enable the opt-in particle pass for this frame.
    pub fn with_particles(mut self) -> Self {
        self.particles = true;
        self
    }

    /// Enable the depth-only opaque prepass for this frame.
    pub fn with_depth_prepass(mut self) -> Self {
        self.depth_prepass = true;
        self
    }

    /// Enable per-object motion vectors for PBR instances.
    pub fn with_motion_vectors(mut self) -> Self {
        self.motion_vectors = true;
        self
    }

    /// Enable opt-in temporal anti-aliasing for this frame.
    pub fn with_taa(mut self) -> Self {
        self.taa = true;
        self
    }

    /// Whether this frame opted into the FXAA pass.
    pub fn fxaa_enabled(self) -> bool {
        self.fxaa
    }

    /// Whether this frame opted into the particle pass.
    pub fn particles_enabled(self) -> bool {
        self.particles
    }

    /// Whether this frame opted into the TAA pass.
    pub fn taa_enabled(self) -> bool {
        self.taa
    }

    /// Whether this frame opted into the depth prepass.
    pub fn depth_prepass_enabled(self) -> bool {
        self.depth_prepass
    }

    /// Whether this frame opted into per-object motion vectors.
    pub fn motion_vectors_enabled(self) -> bool {
        self.motion_vectors
    }
}

/// Whether the LDR FXAA pipeline can be built for `format`.
///
/// The pass needs an 8-bit, filterable colour target because it samples the
/// tonemapped image with a linear sampler. Rgba16Float is an HDR format, not an
/// LDR post input, and wide float formats are rejected. A renderer whose
/// target format is unsupported still constructs and renders normally; it just
/// reports [`crate::WgpuRenderer::fxaa_supported`] as `false` and ignores the
/// opt-in instead of panicking.
pub fn fxaa_format_supported(format: wgpu::TextureFormat) -> bool {
    matches!(
        format,
        wgpu::TextureFormat::Rgba8Unorm
            | wgpu::TextureFormat::Rgba8UnormSrgb
            | wgpu::TextureFormat::Bgra8Unorm
            | wgpu::TextureFormat::Bgra8UnormSrgb
    )
}

/// Format and usages of the offscreen LDR image read by the FXAA pass.
///
/// It follows the frame target's format so the existing 3D pipelines and the
/// tonemap pipeline can write it unchanged. `COPY_SRC` keeps the opt-in water
/// SSR working when the frame is routed through this target.
pub(crate) fn fxaa_target_descriptor(
    format: wgpu::TextureFormat,
    width: u32,
    height: u32,
) -> wgpu::TextureDescriptor<'static> {
    wgpu::TextureDescriptor {
        label: Some("oncraft-fxaa-ldr-color"),
        size: wgpu::Extent3d {
            width,
            height,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT
            | wgpu::TextureUsages::TEXTURE_BINDING
            | wgpu::TextureUsages::COPY_SRC,
        view_formats: &[],
    }
}

/// Offscreen LDR image that the `fxaa` node reads.
pub(crate) struct FxaaTarget {
    texture: wgpu::Texture,
    view: wgpu::TextureView,
    format: wgpu::TextureFormat,
    size: [u32; 2],
}

impl FxaaTarget {
    pub(crate) fn new(
        device: &wgpu::Device,
        format: wgpu::TextureFormat,
        width: u32,
        height: u32,
    ) -> Self {
        let texture = device.create_texture(&fxaa_target_descriptor(format, width, height));
        let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
        Self {
            texture,
            view,
            format,
            size: [width, height],
        }
    }

    pub(crate) fn texture(&self) -> &wgpu::Texture {
        &self.texture
    }

    pub(crate) fn view(&self) -> &wgpu::TextureView {
        &self.view
    }

    pub(crate) fn format(&self) -> wgpu::TextureFormat {
        self.format
    }

    pub(crate) fn size(&self) -> [u32; 2] {
        self.size
    }
}

/// `x`/`y` are `1/width` and `1/height`; `zw` stay reserved for a future
/// quality preset switch. 16 bytes keeps the uniform block aligned.
#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, Default, PartialEq, bytemuck::Pod, bytemuck::Zeroable)]
struct FxaaUniform {
    texel: [f32; 4],
}

pub(crate) struct FxaaRenderer {
    bind_group_layout: wgpu::BindGroupLayout,
    sampler: wgpu::Sampler,
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    pipeline: wgpu::RenderPipeline,
}

impl FxaaRenderer {
    /// Build the pipeline for `target_format`, or `None` when the format cannot
    /// be used as an LDR post input. `None` is the graceful-degradation path:
    /// the renderer keeps its default graph and ignores the opt-in.
    pub(crate) fn new(device: &wgpu::Device, target_format: wgpu::TextureFormat) -> Option<Self> {
        if !fxaa_format_supported(target_format) {
            return None;
        }
        let bind_group_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-fxaa-bgl"),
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
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-fxaa-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Nearest,
            ..Default::default()
        });
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-fxaa-uniform"),
            size: std::mem::size_of::<FxaaUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        // A one-pixel dummy view keeps the bind group complete until the first
        // `rebind`/`prepare` pair. It can never be sampled by a submitted frame
        // because the renderer rebinds before selecting the FXAA graph.
        let dummy = device.create_texture(&fxaa_target_descriptor(target_format, 1, 1));
        let dummy_view = dummy.create_view(&wgpu::TextureViewDescriptor::default());
        let bind_group =
            create_bind_group(device, &bind_group_layout, &dummy_view, &sampler, &uniform);
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-fxaa-layout"),
            bind_group_layouts: &[Some(&bind_group_layout)],
            immediate_size: 0,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-fxaa-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/fxaa.wgsl").into()),
        });
        let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("oncraft-fxaa-pipeline"),
            layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState {
                module: &shader,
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
                module: &shader,
                entry_point: Some("fs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format: target_format,
                    blend: None,
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            multiview_mask: None,
            cache: None,
        });
        Some(Self {
            bind_group_layout,
            sampler,
            uniform,
            bind_group,
            pipeline,
        })
    }

    /// Point the pass at the recreated LDR view after a resize.
    pub(crate) fn rebind(&mut self, device: &wgpu::Device, ldr_view: &wgpu::TextureView) {
        self.bind_group = create_bind_group(
            device,
            &self.bind_group_layout,
            ldr_view,
            &self.sampler,
            &self.uniform,
        );
    }

    /// Upload the texel size before the command buffer is submitted.
    ///
    /// Zero sizes are clamped to one texel: the renderer rejects a zero-size
    /// resize, but the guard keeps a hand-built options path from writing a
    /// non-finite uniform.
    pub(crate) fn prepare(&self, queue: &wgpu::Queue, size: [u32; 2]) {
        let width = size[0].max(1) as f32;
        let height = size[1].max(1) as f32;
        let uniform = FxaaUniform {
            texel: [1.0 / width, 1.0 / height, 0.0, 0.0],
        };
        queue.write_buffer(&self.uniform, 0, bytemuck::bytes_of(&uniform));
    }

    /// Fullscreen pass from the LDR image into the final frame target. No depth
    /// attachment: the triangle covers every pixel and must not disturb the 3D
    /// depth buffer.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
    ) {
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-fxaa"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: color_view,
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
        pass.set_pipeline(&self.pipeline);
        pass.set_bind_group(0, &self.bind_group, &[]);
        pass.draw(0..3, 0..1);
    }
}

fn create_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    ldr_view: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
    uniform: &wgpu::Buffer,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-fxaa-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::TextureView(ldr_view),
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fxaa_uniform_matches_the_wgsl_layout() {
        assert_eq!(16, std::mem::size_of::<FxaaUniform>());
        assert_eq!(16, std::mem::align_of::<FxaaUniform>());
    }

    #[test]
    fn frame_options_default_to_disabled() {
        let options = FrameOptions::default();
        assert!(!options.fxaa);
        assert!(!options.fxaa_enabled());
        assert!(!options.particles);
        assert!(!options.particles_enabled());
        assert!(!options.taa);
        assert!(!options.taa_enabled());
        assert_eq!(FrameOptions::NONE, options);
        assert!(FrameOptions::FXAA.fxaa_enabled());
        assert!(FrameOptions::default().with_fxaa().fxaa_enabled());
        assert!(FrameOptions::PARTICLES.particles_enabled());
        assert!(FrameOptions::default().with_particles().particles_enabled());
        assert!(FrameOptions::TAA.taa_enabled());
        assert!(FrameOptions::default().with_taa().taa_enabled());
        assert!(FrameOptions::default()
            .with_fxaa()
            .with_particles()
            .with_taa()
            .taa_enabled());
    }

    #[test]
    fn only_eight_bit_ldr_formats_are_supported() {
        for format in [
            wgpu::TextureFormat::Rgba8Unorm,
            wgpu::TextureFormat::Rgba8UnormSrgb,
            wgpu::TextureFormat::Bgra8Unorm,
            wgpu::TextureFormat::Bgra8UnormSrgb,
        ] {
            assert!(fxaa_format_supported(format), "{format:?} is LDR");
        }
        for format in [
            wgpu::TextureFormat::Rgba16Float,
            wgpu::TextureFormat::Rgba32Float,
            wgpu::TextureFormat::R8Unorm,
            wgpu::TextureFormat::Depth32Float,
        ] {
            assert!(!fxaa_format_supported(format), "{format:?} is not LDR RGBA");
        }
    }

    #[test]
    fn fxaa_target_follows_the_frame_extent_and_usage() {
        let descriptor = fxaa_target_descriptor(wgpu::TextureFormat::Rgba8UnormSrgb, 320, 200);
        assert_eq!(320, descriptor.size.width);
        assert_eq!(200, descriptor.size.height);
        assert_eq!(1, descriptor.mip_level_count);
        assert_eq!(1, descriptor.sample_count);
        assert!(descriptor
            .usage
            .contains(wgpu::TextureUsages::RENDER_ATTACHMENT));
        assert!(descriptor
            .usage
            .contains(wgpu::TextureUsages::TEXTURE_BINDING));
        assert!(
            descriptor.usage.contains(wgpu::TextureUsages::COPY_SRC),
            "water SSR may resolve the LDR target with a raw copy"
        );
    }

    #[test]
    fn unsupported_format_constructs_no_pipeline_instead_of_panicking() {
        let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
        descriptor.backends = wgpu::Backends::NOOP;
        descriptor.backend_options.noop = wgpu::NoopBackendOptions::enabled();
        descriptor.backend_options.noop.features = Some(wgpu::Features::empty());
        let instance = wgpu::Instance::new(descriptor);
        let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
            power_preference: wgpu::PowerPreference::LowPower,
            force_fallback_adapter: false,
            compatible_surface: None,
            apply_limit_buckets: false,
        }))
        .expect("noop adapter");
        let (device, _queue) =
            pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
                label: Some("fxaa-unsupported-test"),
                required_features: wgpu::Features::empty(),
                required_limits: wgpu::Limits::default(),
                experimental_features: wgpu::ExperimentalFeatures::disabled(),
                memory_hints: wgpu::MemoryHints::Performance,
                trace: wgpu::Trace::Off,
            }))
            .expect("noop device");

        assert!(
            FxaaRenderer::new(&device, wgpu::TextureFormat::Rgba16Float).is_none(),
            "HDR float targets must degrade to the default graph"
        );
        assert!(
            FxaaRenderer::new(&device, wgpu::TextureFormat::Rgba8UnormSrgb).is_some(),
            "supported LDR formats must build the pipeline"
        );
    }
}
