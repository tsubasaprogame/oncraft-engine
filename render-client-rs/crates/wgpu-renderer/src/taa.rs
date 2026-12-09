//! Opt-in temporal anti-aliasing with camera jitter and history reprojection.
//!
//! TAA is a camera-first temporal resolve. The renderer jitters the projection
//! of every 3D pass by a sub-pixel Halton `(2, 3)` offset, renders the frame,
//! and then resolves the LDR image against the previous resolved history.
//! Reprojection uses per-object motion vectors when the frame supplies them
//! (PBR instances) and falls back to camera-only reconstruction everywhere
//! else. Overlay/HUD is drawn afterwards with the exact unjittered projection
//! and never enters history.
//!
//! ## Where it runs
//!
//! The pass reads the already-LDR image: `ldr-color` after `tonemap` in the HDR
//! graph, or the last sRGB 3D writer in the default (sRGB) graph. It writes the
//! next ping-pong history colour plus a linear-depth history pixel. With FXAA
//! enabled the `fxaa` node reads the TAA output; without FXAA the TAA pass also
//! writes `frame-color` directly. Overlay always runs last.
//!
//! Chosen over an HDR insert before bloom: the existing `ssao-blur`, `bloom`
//! and `tonemap` pipelines are bound to the single `hdr-color` texture. A
//! pre-bloom TAA would either sample and write the same attachment or require
//! rebinding the whole post chain to a ping-pong HDR target plus a full-frame
//! HDR copy. The LDR slot already exists for FXAA, keeps HDR arithmetic
//! untouched, and gives history the same 8-bit encoding the display receives.
//! The cost is that highlight antialiasing is clamped in LDR.
//!
//! ## Reprojection
//!
//! For a pixel we either read a per-object screen-space velocity from the
//! `velocity` target (`previous_uv = uv + velocity`) or reconstruct the
//! camera-only point: read the current jittered depth, unproject it with the
//! inverse current camera-relative view-projection, move the eye-relative point
//! into the previous frame (`world - eye_prev = rel + (eye_cur - eye_prev)`) and
//! project it with the previous jittered camera-relative matrix. The previous
//! depth history rejects camera-path disocclusions; a 3x3 min/max neighbourhood
//! clamps the history colour. History weight is a stable `0.9`.
//!
//! ## Motion vectors
//!
//! [`crate::WgpuRenderer::render_with_pbr_options`] can opt into motion vectors
//! with [`crate::FrameOptions::motion_vectors`]. PBR instances then record
//! `prev_clip - cur_clip` in NDC/screen-UV space in a dedicated `velocity`
//! pass. The jitter of both matrices matches the TAA matrices, so the sampled
//! previous pixel is the one the previous frame actually rendered. A
//! non-finite, zero-validity or out-of-range vector falls back to camera-only
//! reprojection; terrain, vegetation and particles never write the target and
//! therefore always take that fallback.
//!
//! ## Resets
//!
//! History is discarded on the first frame, resize/format change, an explicit
//! `ViewDescription::history_reset`, a floating-origin change, a camera cut
//! (translation > 500 m, forward dot < 0.98, FOV delta > 0.02 rad, or a
//! near/far change > 1 %), and a scene identity change (custom frame, terrain,
//! HDR, FXAA or a different frame format).

use glam::{Mat4, Vec3};

/// History weight for a valid reprojection. The current frame contributes
/// `1 - HISTORY_WEIGHT`; keeping the factor fixed makes convergence and static
/// scene stability predictable.
pub const HISTORY_WEIGHT: f32 = 0.9;

/// Camera translation that is treated as a cut instead of motion.
pub const MAX_CAMERA_CUT_TRANSLATION: f32 = 500.0;
/// Forward-vector dot below which the camera is considered to have cut.
pub const MIN_CAMERA_CUT_FORWARD_DOT: f32 = 0.98;
/// FOV change in radians that resets history.
pub const MAX_CAMERA_CUT_FOV_DELTA: f32 = 0.02;
/// Relative near/far change that resets history.
pub const MAX_CAMERA_CUT_LENS_CHANGE: f32 = 0.01;

/// Whether the LDR TAA pipeline can be built for `format`.
///
/// TAA shares the FXAA LDR constraints: an 8-bit filterable colour target.
/// Unsupported formats keep the default graph; the opt-in is ignored instead
/// of panicking and `taa_pixels` stays `0`.
pub fn taa_format_supported(format: wgpu::TextureFormat) -> bool {
    matches!(
        format,
        wgpu::TextureFormat::Rgba8Unorm
            | wgpu::TextureFormat::Rgba8UnormSrgb
            | wgpu::TextureFormat::Bgra8Unorm
            | wgpu::TextureFormat::Bgra8UnormSrgb
    )
}

/// Radical inverse in `base`, the building block of the Halton sequence.
///
/// `index = 0` yields `0.0`; the sequence is deterministic and needs no RNG.
pub fn halton(mut index: u32, base: u32) -> f32 {
    debug_assert!(base >= 2);
    let mut factor = 1.0 / base as f32;
    let mut result = 0.0;
    while index > 0 {
        result += factor * (index % base) as f32;
        index /= base;
        factor /= base as f32;
    }
    result
}

/// Sub-pixel jitter in pixels for a 1-based Halton sample.
///
/// The result is in `[-0.5, 0.5]`; positive `y` is down (framebuffer space).
pub fn taa_jitter(index: u32) -> [f32; 2] {
    [halton(index, 2) - 0.5, halton(index, 3) - 0.5]
}

/// Convert a pixel-space jitter into a clip-space translation and apply it to
/// `view_proj`.
///
/// NDC x grows right and NDC y grows up, while jitter `y` grows down, hence the
/// negated y term. The translation is applied to clip x/y scaled by `w`, which
/// is exactly a post-projection NDC offset.
pub fn jittered_view_proj(view_proj: Mat4, jitter_px: [f32; 2], size: [u32; 2]) -> Mat4 {
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let offset = Vec3::new(
        2.0 * jitter_px[0] / width,
        -2.0 * jitter_px[1] / height,
        0.0,
    );
    Mat4::from_translation(offset) * view_proj
}

/// Eye-relative view-projection for reprojection.
///
/// Custom camera frames already carry an eye-at-origin matrix. The legacy/space
/// paths build `projection * look_at(eye, target)`, so multiplying by
/// `translate(+eye)` removes the eye translation and yields the same form.
pub fn camera_relative_view_proj(view_proj: Mat4, eye: Vec3, custom_frame: bool) -> Mat4 {
    if custom_frame {
        view_proj
    } else {
        view_proj * Mat4::from_translation(eye)
    }
}

/// Largest screen-space velocity accepted from the `velocity` target, in UV
/// units. Anything larger is treated as invalid so a corrupt texel can never
/// pull history from an arbitrary location.
pub const MAX_VELOCITY_UV: f32 = 1.0e6;

/// Sanitize a sampled motion vector.
///
/// `valid` is the target's validity lane; `velocity` is `prev_uv - cur_uv` in
/// UV units. The function accepts a zero vector (a surface that did not move on
/// screen) but rejects a zero validity lane and every non-finite or absurdly
/// large component. The WGSL resolve mirrors these exact conditions and falls
/// back to camera-only reprojection on `None`.
pub fn sanitize_velocity(velocity: [f32; 2], valid: bool) -> Option<[f32; 2]> {
    if !valid {
        return None;
    }
    if !velocity[0].is_finite() || !velocity[1].is_finite() {
        return None;
    }
    if velocity[0].abs() > MAX_VELOCITY_UV || velocity[1].abs() > MAX_VELOCITY_UV {
        return None;
    }
    Some(velocity)
}

#[repr(C, align(16))]
#[derive(Clone, Copy, Debug, PartialEq, bytemuck::Pod, bytemuck::Zeroable)]
struct TaaUniform {
    inv_view_proj: [[f32; 4]; 4],
    prev_view_proj: [[f32; 4]; 4],
    eye_delta: [f32; 4],
    params: [f32; 4],
    size: [f32; 4],
}

/// Camera snapshot kept across frames for cut detection and reprojection.
#[derive(Clone, Copy, Debug, PartialEq)]
struct TaaCamera {
    /// Previous/current camera-relative jittered view-projection. Used by the
    /// camera-only reprojection path.
    relative_view_proj: Mat4,
    /// Previous/current render-space jittered view-projection. PBR models are
    /// authored in render space (world for the default path, camera-relative
    /// for custom frames), so the motion-vector pass needs this matrix too.
    render_view_proj: Mat4,
    eye: Vec3,
    forward: Vec3,
    near: f32,
    far: f32,
    fov_y: f32,
    render_origin: [f64; 3],
    size: [u32; 2],
    format: wgpu::TextureFormat,
    scene_key: u64,
}

/// Per-frame camera input supplied by the renderer.
pub(crate) struct TaaFrameInput {
    pub view_proj: Mat4,
    pub relative_view_proj: Mat4,
    pub eye: Vec3,
    pub forward: Vec3,
    pub near: f32,
    pub far: f32,
    pub fov_y: f32,
    pub render_origin: [f64; 3],
    pub size: [u32; 2],
    pub format: wgpu::TextureFormat,
    pub scene_key: u64,
    pub history_reset: bool,
    /// Whether this frame enabled the per-object velocity target. The shader
    /// then prefers a valid motion vector and falls back to the camera path.
    pub motion_vectors: bool,
}

/// Jitter and matrices the renderer must use for this frame's 3D passes.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct TaaFrame {
    pub jitter_px: [f32; 2],
    pub view_proj: Mat4,
    /// Previous frame's jittered render-space view-projection. Equal to
    /// `view_proj` when history was reset or no previous frame exists, which
    /// makes the motion-vector pass produce a zero vector.
    pub prev_view_proj: Mat4,
}

struct TaaColor {
    _texture: wgpu::Texture,
    view: wgpu::TextureView,
}

struct TaaDepthHistory {
    _texture: wgpu::Texture,
    view: wgpu::TextureView,
}

struct TaaPipelines {
    single: wgpu::RenderPipeline,
    to_frame: wgpu::RenderPipeline,
}

fn color_descriptor(
    format: wgpu::TextureFormat,
    width: u32,
    height: u32,
) -> wgpu::TextureDescriptor<'static> {
    wgpu::TextureDescriptor {
        label: Some("oncraft-taa-color"),
        size: wgpu::Extent3d {
            width,
            height,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
        view_formats: &[],
    }
}

fn depth_descriptor(width: u32, height: u32) -> wgpu::TextureDescriptor<'static> {
    wgpu::TextureDescriptor {
        label: Some("oncraft-taa-depth-history"),
        size: wgpu::Extent3d {
            width,
            height,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::R32Float,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
        view_formats: &[],
    }
}

pub(crate) struct TaaRenderer {
    pipelines: TaaPipelines,
    bind_group_layout: wgpu::BindGroupLayout,
    sampler: wgpu::Sampler,
    uniform: wgpu::Buffer,
    color: [TaaColor; 2],
    depth: [TaaDepthHistory; 2],
    bind_groups: [wgpu::BindGroup; 2],
    size: [u32; 2],
    format: wgpu::TextureFormat,
    history_index: usize,
    active_read_index: Option<usize>,
    initialized: bool,
    frame_counter: u32,
    resets: u64,
    force_reset: bool,
    prev_camera: Option<TaaCamera>,
    pending: Option<(TaaCamera, usize)>,
}

impl TaaRenderer {
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn new(
        device: &wgpu::Device,
        format: wgpu::TextureFormat,
        width: u32,
        height: u32,
        current_color: &wgpu::TextureView,
        scene_depth: &wgpu::TextureView,
        velocity: &wgpu::TextureView,
    ) -> Option<Self> {
        if !taa_format_supported(format) || width == 0 || height == 0 {
            return None;
        }
        let bind_group_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-taa-bgl"),
            entries: &[
                texture_entry(0, wgpu::TextureSampleType::Float { filterable: true }),
                texture_entry(1, wgpu::TextureSampleType::Float { filterable: true }),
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
                        sample_type: wgpu::TextureSampleType::Depth,
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                texture_entry(4, wgpu::TextureSampleType::Float { filterable: false }),
                wgpu::BindGroupLayoutEntry {
                    binding: 5,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: None,
                    },
                    count: None,
                },
                texture_entry(6, wgpu::TextureSampleType::Float { filterable: false }),
            ],
        });
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-taa-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Nearest,
            ..Default::default()
        });
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-taa-uniform"),
            size: std::mem::size_of::<TaaUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let pipelines = build_pipelines(device, &bind_group_layout, format);
        let color = std::array::from_fn(|_index| {
            let texture = device.create_texture(&color_descriptor(format, width, height));
            let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
            TaaColor {
                _texture: texture,
                view,
            }
        });
        let depth = std::array::from_fn(|_index| {
            let texture = device.create_texture(&depth_descriptor(width, height));
            let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
            TaaDepthHistory {
                _texture: texture,
                view,
            }
        });
        let bind_groups = std::array::from_fn(|index| {
            create_bind_group(
                device,
                &bind_group_layout,
                &sampler,
                &uniform,
                current_color,
                &color[index].view,
                &depth[index].view,
                scene_depth,
                velocity,
            )
        });
        Some(Self {
            pipelines,
            bind_group_layout,
            sampler,
            uniform,
            color,
            depth,
            bind_groups,
            size: [width, height],
            format,
            history_index: 0,
            active_read_index: None,
            initialized: false,
            frame_counter: 0,
            resets: 0,
            force_reset: false,
            prev_camera: None,
            pending: None,
        })
    }

    pub(crate) fn size(&self) -> [u32; 2] {
        self.size
    }

    pub(crate) fn resets(&self) -> u64 {
        self.resets
    }

    /// Ask the next `begin_frame` to discard history. Used by
    /// [`crate::WgpuRenderer::reset_history`].
    pub(crate) fn request_reset(&mut self) {
        self.force_reset = true;
    }

    /// Recreate history targets after a frame resize or format change.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn resize(
        &mut self,
        device: &wgpu::Device,
        format: wgpu::TextureFormat,
        width: u32,
        height: u32,
        current_color: &wgpu::TextureView,
        scene_depth: &wgpu::TextureView,
        velocity: &wgpu::TextureView,
    ) {
        if width == 0 || height == 0 {
            return;
        }
        if format != self.format {
            self.pipelines = build_pipelines(device, &self.bind_group_layout, format);
            self.format = format;
        }
        self.size = [width, height];
        for target in &mut self.color {
            target._texture = device.create_texture(&color_descriptor(format, width, height));
            target.view = target
                ._texture
                .create_view(&wgpu::TextureViewDescriptor::default());
        }
        for history in &mut self.depth {
            history._texture = device.create_texture(&depth_descriptor(width, height));
            history.view = history
                ._texture
                .create_view(&wgpu::TextureViewDescriptor::default());
        }
        for index in 0..2 {
            self.bind_groups[index] = create_bind_group(
                device,
                &self.bind_group_layout,
                &self.sampler,
                &self.uniform,
                current_color,
                &self.color[index].view,
                &self.depth[index].view,
                scene_depth,
                velocity,
            );
        }
        self.history_index = 0;
        self.active_read_index = None;
        self.initialized = false;
        self.frame_counter = 0;
        self.force_reset = true;
        self.prev_camera = None;
        self.pending = None;
    }

    /// Choose this frame's jitter, write the resolve uniform and arm the pass.
    ///
    /// Returns the jittered matrices the 3D passes must use. The caller must
    /// call [`Self::commit`] after submitting the frame so the written history
    /// becomes the next frame's read target.
    pub(crate) fn begin_frame(
        &mut self,
        queue: &wgpu::Queue,
        input: TaaFrameInput,
    ) -> Option<TaaFrame> {
        if input.size != self.size || input.format != self.format || zero_size(input.size) {
            return None;
        }
        let current = TaaCamera {
            relative_view_proj: input.relative_view_proj,
            render_view_proj: input.view_proj,
            eye: input.eye,
            forward: input.forward,
            near: input.near,
            far: input.far,
            fov_y: input.fov_y,
            render_origin: input.render_origin,
            size: input.size,
            format: input.format,
            scene_key: input.scene_key,
        };
        let cut = self
            .prev_camera
            .is_some_and(|previous| camera_cut(&previous, &current));
        let reset = self.force_reset
            || input.history_reset
            || !self.initialized
            || cut
            || self.prev_camera.is_none();
        self.force_reset = false;
        if reset {
            self.resets = self.resets.saturating_add(1);
            self.frame_counter = 0;
            self.initialized = false;
            self.prev_camera = None;
        }

        let jitter = taa_jitter(self.frame_counter.saturating_add(1));
        self.frame_counter = self.frame_counter.wrapping_add(1);
        let jittered_render = jittered_view_proj(input.view_proj, jitter, input.size);
        let jittered_relative = jittered_view_proj(input.relative_view_proj, jitter, input.size);

        let history_valid = !reset && self.initialized;
        let (previous_view_proj, previous_render_view_proj, eye_delta) =
            match (history_valid, self.prev_camera) {
                (true, Some(previous)) => (
                    previous.relative_view_proj,
                    previous.render_view_proj,
                    current.eye - previous.eye,
                ),
                _ => (jittered_relative, jittered_render, Vec3::ZERO),
            };
        let uniform = TaaUniform {
            inv_view_proj: jittered_relative.inverse().to_cols_array_2d(),
            prev_view_proj: previous_view_proj.to_cols_array_2d(),
            eye_delta: [eye_delta.x, eye_delta.y, eye_delta.z, 0.0],
            params: [
                current.near,
                current.far,
                if history_valid { HISTORY_WEIGHT } else { 0.0 },
                if history_valid { 1.0 } else { 0.0 },
            ],
            // `z` selects the motion-vector reprojection branch in the shader.
            size: [
                input.size[0] as f32,
                input.size[1] as f32,
                if input.motion_vectors { 1.0 } else { 0.0 },
                0.0,
            ],
        };
        queue.write_buffer(&self.uniform, 0, bytemuck::bytes_of(&uniform));

        let read_index = self.history_index % 2;
        let write_index = 1 - read_index;
        self.active_read_index = Some(read_index);
        self.pending = Some((
            TaaCamera {
                relative_view_proj: jittered_relative,
                render_view_proj: jittered_render,
                ..current
            },
            write_index,
        ));
        Some(TaaFrame {
            jitter_px: jitter,
            view_proj: jittered_render,
            prev_view_proj: previous_render_view_proj,
        })
    }

    /// Encode the resolve. `frame_target` is `Some` when FXAA is disabled and
    /// the resolved image must go straight to `frame-color`; otherwise FXAA
    /// reads the history target.
    pub(crate) fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        frame_target: Option<&wgpu::TextureView>,
    ) {
        let Some(read_index) = self.active_read_index else {
            return;
        };
        let write_index = 1 - read_index;
        let mut attachments = vec![
            Some(color_attachment(&self.color[write_index].view)),
            Some(color_attachment(&self.depth[write_index].view)),
        ];
        if let Some(target) = frame_target {
            attachments.push(Some(color_attachment(target)));
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-taa"),
            color_attachments: &attachments,
            depth_stencil_attachment: None,
            ..Default::default()
        });
        pass.set_pipeline(if frame_target.is_some() {
            &self.pipelines.to_frame
        } else {
            &self.pipelines.single
        });
        pass.set_bind_group(0, &self.bind_groups[read_index], &[]);
        pass.draw(0..3, 0..1);
    }

    /// Promote the written history target and remember the camera for the next
    /// frame. Call after the command buffer was submitted.
    pub(crate) fn commit(&mut self) {
        if let Some((camera, write_index)) = self.pending.take() {
            self.prev_camera = Some(camera);
            self.history_index = write_index;
            self.initialized = true;
            self.active_read_index = None;
        }
    }
}

fn zero_size(size: [u32; 2]) -> bool {
    size[0] == 0 || size[1] == 0
}

fn texture_entry(binding: u32, sample_type: wgpu::TextureSampleType) -> wgpu::BindGroupLayoutEntry {
    wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::FRAGMENT,
        ty: wgpu::BindingType::Texture {
            sample_type,
            view_dimension: wgpu::TextureViewDimension::D2,
            multisampled: false,
        },
        count: None,
    }
}

fn color_attachment(view: &wgpu::TextureView) -> wgpu::RenderPassColorAttachment<'_> {
    wgpu::RenderPassColorAttachment {
        view,
        depth_slice: None,
        resolve_target: None,
        ops: wgpu::Operations {
            load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
            store: wgpu::StoreOp::Store,
        },
    }
}

fn build_pipelines(
    device: &wgpu::Device,
    bind_group_layout: &wgpu::BindGroupLayout,
    format: wgpu::TextureFormat,
) -> TaaPipelines {
    let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("oncraft-taa-layout"),
        bind_group_layouts: &[Some(bind_group_layout)],
        immediate_size: 0,
    });
    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-taa-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/taa.wgsl").into()),
    });
    let make = |label: &str, entry: &str, targets: &[Option<wgpu::ColorTargetState>]| {
        device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some(label),
            layout: Some(&layout),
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
                entry_point: Some(entry),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                targets,
            }),
            multiview_mask: None,
            cache: None,
        })
    };
    let color = |write_mask: wgpu::ColorWrites| {
        Some(wgpu::ColorTargetState {
            format,
            blend: None,
            write_mask,
        })
    };
    let depth = || {
        Some(wgpu::ColorTargetState {
            format: wgpu::TextureFormat::R32Float,
            blend: None,
            write_mask: wgpu::ColorWrites::RED,
        })
    };
    TaaPipelines {
        single: make(
            "oncraft-taa-pipeline",
            "fs_main",
            &[color(wgpu::ColorWrites::ALL), depth()],
        ),
        to_frame: make(
            "oncraft-taa-frame-pipeline",
            "fs_frame",
            &[
                color(wgpu::ColorWrites::ALL),
                depth(),
                color(wgpu::ColorWrites::ALL),
            ],
        ),
    }
}

#[allow(clippy::too_many_arguments)]
fn create_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    sampler: &wgpu::Sampler,
    uniform: &wgpu::Buffer,
    current_color: &wgpu::TextureView,
    history_color: &wgpu::TextureView,
    history_depth: &wgpu::TextureView,
    scene_depth: &wgpu::TextureView,
    velocity: &wgpu::TextureView,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-taa-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::TextureView(current_color),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(history_color),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::Sampler(sampler),
            },
            wgpu::BindGroupEntry {
                binding: 3,
                resource: wgpu::BindingResource::TextureView(scene_depth),
            },
            wgpu::BindGroupEntry {
                binding: 4,
                resource: wgpu::BindingResource::TextureView(history_depth),
            },
            wgpu::BindGroupEntry {
                binding: 5,
                resource: uniform.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 6,
                resource: wgpu::BindingResource::TextureView(velocity),
            },
        ],
    })
}

fn relative_change(previous: f32, current: f32) -> f32 {
    let scale = previous.abs().max(current.abs()).max(1.0e-6);
    (current - previous).abs() / scale
}

/// Whether the camera/scene change is a cut rather than continuous motion.
fn camera_cut(previous: &TaaCamera, current: &TaaCamera) -> bool {
    if previous.scene_key != current.scene_key
        || previous.format != current.format
        || previous.size != current.size
        || previous.render_origin != current.render_origin
    {
        return true;
    }
    let translation = (current.eye - previous.eye).length();
    if !translation.is_finite() || translation > MAX_CAMERA_CUT_TRANSLATION {
        return true;
    }
    let dot = previous.forward.dot(current.forward);
    if !dot.is_finite() || dot < MIN_CAMERA_CUT_FORWARD_DOT {
        return true;
    }
    if !current.fov_y.is_finite()
        || (current.fov_y - previous.fov_y).abs() > MAX_CAMERA_CUT_FOV_DELTA
    {
        return true;
    }
    relative_change(previous.near, current.near) > MAX_CAMERA_CUT_LENS_CHANGE
        || relative_change(previous.far, current.far) > MAX_CAMERA_CUT_LENS_CHANGE
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn halton_sequence_is_deterministic_and_bounded() {
        assert_eq!(0.0, halton(0, 2));
        assert_eq!(0.5, halton(1, 2));
        assert!((halton(1, 3) - 1.0 / 3.0).abs() < 1.0e-6);
        for index in 1..64 {
            let sample = taa_jitter(index);
            assert!((-0.5..=0.5).contains(&sample[0]), "{sample:?}");
            assert!((-0.5..=0.5).contains(&sample[1]), "{sample:?}");
            assert_eq!(sample, taa_jitter(index), "no RNG, same index same value");
        }
        assert_ne!(taa_jitter(1), taa_jitter(2));
    }

    #[test]
    fn jitter_translation_is_one_pixel_peak_to_peak() {
        let view_proj = Mat4::IDENTITY;
        let jittered = jittered_view_proj(view_proj, [0.5, 0.5], [100, 50]);
        // NDC x offset is 2 * 0.5 / 100, y is negated for screen-space down.
        assert!((jittered.w_axis.x - 0.01).abs() < 1.0e-6);
        assert!((jittered.w_axis.y + 0.02).abs() < 1.0e-6);
        assert_eq!(0.0, jittered.w_axis.z);
    }

    #[test]
    fn relative_matrix_removes_the_default_eye_translation() {
        let eye = Vec3::new(10.0, 2.0, -3.0);
        let view = Mat4::from_translation(-eye);
        let view_proj = Mat4::IDENTITY * view;
        let relative = camera_relative_view_proj(view_proj, eye, false);
        // An eye-relative point at the origin is the eye itself.
        let clip = relative * Vec3::ZERO.extend(1.0);
        assert!((clip - Vec3::ZERO.extend(1.0)).length() < 1.0e-6);

        let custom = camera_relative_view_proj(view_proj, eye, true);
        assert_eq!(view_proj, custom);
    }

    fn camera() -> TaaCamera {
        TaaCamera {
            relative_view_proj: Mat4::IDENTITY,
            render_view_proj: Mat4::IDENTITY,
            eye: Vec3::new(1_000.0, 20.0, 30.0),
            forward: Vec3::NEG_Z,
            near: 0.5,
            far: 50_000.0,
            fov_y: 1.0,
            render_origin: [0.0; 3],
            size: [640, 480],
            format: wgpu::TextureFormat::Rgba8UnormSrgb,
            scene_key: 1,
        }
    }

    #[test]
    fn continuous_camera_motion_is_not_a_cut() {
        let previous = camera();
        let mut current = camera();
        current.eye += Vec3::new(3.0, 0.0, 0.0);
        current.forward = Vec3::new(-0.01, 0.0, -1.0).normalize();
        assert!(!camera_cut(&previous, &current));
    }

    #[test]
    fn teleport_rotation_zoom_origin_and_scene_changes_are_cuts() {
        let previous = camera();

        let mut teleport = camera();
        teleport.eye += Vec3::new(0.0, 0.0, 2_000.0);
        assert!(camera_cut(&previous, &teleport));

        let mut rotate = camera();
        rotate.forward = Vec3::new(-1.0, 0.0, 0.0);
        assert!(camera_cut(&previous, &rotate));

        let mut zoom = camera();
        zoom.fov_y += 0.1;
        assert!(camera_cut(&previous, &zoom));

        let mut lens = camera();
        lens.far *= 1.5;
        assert!(camera_cut(&previous, &lens));

        let mut origin = camera();
        origin.render_origin = [10.0, 0.0, 0.0];
        assert!(camera_cut(&previous, &origin));

        let mut scene = camera();
        scene.scene_key = 2;
        assert!(camera_cut(&previous, &scene));

        let mut format = camera();
        format.format = wgpu::TextureFormat::Rgba16Float;
        assert!(camera_cut(&previous, &format));
    }

    #[test]
    fn uniform_matches_the_wgsl_layout() {
        assert_eq!(176, std::mem::size_of::<TaaUniform>());
        assert_eq!(16, std::mem::align_of::<TaaUniform>());
        assert_eq!(0, std::mem::offset_of!(TaaUniform, inv_view_proj));
        assert_eq!(64, std::mem::offset_of!(TaaUniform, prev_view_proj));
        assert_eq!(128, std::mem::offset_of!(TaaUniform, eye_delta));
        assert_eq!(144, std::mem::offset_of!(TaaUniform, params));
        assert_eq!(160, std::mem::offset_of!(TaaUniform, size));
    }

    #[test]
    fn velocity_sanitizer_accepts_zero_and_rejects_invalid_values() {
        assert_eq!(Some([0.0, 0.0]), sanitize_velocity([0.0, 0.0], true));
        assert_eq!(Some([0.25, -0.5]), sanitize_velocity([0.25, -0.5], true));
        assert_eq!(None, sanitize_velocity([0.25, -0.5], false));
        assert_eq!(None, sanitize_velocity([f32::NAN, 0.0], true));
        assert_eq!(None, sanitize_velocity([0.0, f32::INFINITY], true));
        assert_eq!(None, sanitize_velocity([MAX_VELOCITY_UV * 2.0, 0.0], true));
    }

    #[test]
    fn only_eight_bit_ldr_formats_are_supported() {
        for format in [
            wgpu::TextureFormat::Rgba8Unorm,
            wgpu::TextureFormat::Rgba8UnormSrgb,
            wgpu::TextureFormat::Bgra8Unorm,
            wgpu::TextureFormat::Bgra8UnormSrgb,
        ] {
            assert!(taa_format_supported(format), "{format:?}");
        }
        for format in [
            wgpu::TextureFormat::Rgba16Float,
            wgpu::TextureFormat::Depth32Float,
            wgpu::TextureFormat::R32Float,
        ] {
            assert!(!taa_format_supported(format), "{format:?}");
        }
    }
}
