//! wgpu-рендерер: устройство, пайплайны и кадр.
//!
//! ## Два режима цели
//!
//! * `Offscreen` — цвет в текстуру; он же используется тестами на NOOP.
//! * `Surface` — окно; создаётся native-shell-ом и передаётся сюда как
//!   `SurfaceTarget`. Рендерер владеет surface и конфигурацией, но не окном.
//!
//! ## Почему lifecycle отдельным типом
//!
//! Проверки «нулевой размер», «кадров в полёте не больше трёх» и
//! «shutdown идемпотентен» не требуют GPU. Вынесенные в [`RenderLifecycle`],
//! они проверяются на хосте без создания устройства — это важно, пока
//! GPU-приёмка разрешена только в песочнице.

use std::collections::BTreeMap;
use std::path::Path;
use std::time::Instant;

use glam::Vec3;
use oncraft_client_core::{
    world_from_map, BodyKind, FrameTimings, PreparedFrame, PresentationModel, ViewDescription,
    CAMERA_FAR, CAMERA_FOV_Y, CAMERA_NEAR, MAP_TO_WORLD,
};

use crate::atmosphere::{AtmosphereFrame, AtmosphereRenderer, AtmosphereSettings};
use crate::b8;
use crate::bloom::BloomRenderer;
use crate::body_batch;
use crate::city_background::CityBackground;
use crate::cloud;
use crate::cloud2d;
use crate::culling::{CullingStats, Frustum};
use crate::device::{create_instance, AdapterChoice, RendererOptions, SkyMode};
use crate::error::RenderError;
use crate::fxaa::{FrameOptions, FxaaRenderer, FxaaTarget};
use crate::gpu_timing::{timestamp_feature_request, GpuTimers};
use crate::hdr::{HdrTarget, HDR_FORMAT};
use crate::hiz::{
    HiZFamily, HiZFrameRequest, HiZOcclusionStats, HiZRenderer, HiZSupport, DEFAULT_HIZ_DEPTH_BIAS,
};
use crate::instance_batch;
use crate::model_asset;
use crate::model_scene::{
    ModelInstanceFrame, ModelInstanceStats, ModelScene, ModelSceneError, ModelSceneRenderer,
    ModelSceneStats,
};
use crate::overlay::{
    self, OverlayFrame, OverlayImage, OverlayImageQuad, OverlayVertex, SolidVertex,
    OVERLAY_VERTEX_BYTES, SOLID_VERTEX_BYTES,
};
use crate::particles::{ParticleFrame, ParticleRenderer};
use crate::pbr::{PbrFrame, PbrGpuCullingStats, PbrGpuSupport, PbrGpuVisible, PbrRenderer};
use crate::post::HdrPostSettings;
use crate::render_graph::{
    RenderGraphBuilder, RenderGraphPlan, RenderNode, ResourceDesc, TextureExtent,
};
use crate::scene::{self, SceneUniform};
use crate::shadow::{
    CascadeCasterStats, CsmCamera, CsmFrame, CsmSettings, ShadowCasterCounts, ShadowRenderer,
    SharedShadowCullingStats, CASCADE_COUNT,
};
use crate::skinning::{SkinnedFrame, SkinningFrameOptions, SkinningRenderer};
use crate::sky::{self, SkyUniform};
use crate::ssao::SsaoRenderer;
use crate::taa::{camera_relative_view_proj as taa_relative_view_proj, TaaFrameInput, TaaRenderer};
use crate::terrain_render::{TerrainFrame, TerrainRenderer};
use crate::text::GlyphAtlas;
use crate::tonemap::{TonemapRenderer, TonemapSettings};
use crate::vegetation::{VegetationGpuCullingStats, VegetationGpuSupport, VegetationInstance};
use crate::water::WaterSceneColor;

pub const DEPTH_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Depth32Float;
const OFFSCREEN_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8UnormSrgb;

/// What an inline overlay callback receives for one frame.
///
/// The callback is the only access an overlay gets to renderer-owned GPU
/// objects: one device, one queue, the frame encoder, the final colour target
/// and its extent. There is no depth view, no swapchain and no mutable
/// renderer state, so an overlay cannot change what the frame already encoded.
///
/// The callback runs after every scene pass and after the whole post chain
/// (tonemap, TAA, FXAA, HUD overlay), immediately before the single
/// `Queue::submit` of the frame. It may open its own render pass on `target`
/// with `LoadOp::Load`; it must not submit the encoder or present the surface.
#[derive(Debug)]
pub struct OverlayTarget<'a> {
    pub device: &'a wgpu::Device,
    pub queue: &'a wgpu::Queue,
    pub encoder: &'a mut wgpu::CommandEncoder,
    /// Final LDR colour target of the frame (`frame-color`), already containing
    /// the tonemapped scene and the glyph HUD.
    pub target: &'a wgpu::TextureView,
    /// Format of `target` (surface format or `Rgba8UnormSrgb` headless), so an
    /// overlay pipeline can be built without guessing from the view.
    pub format: wgpu::TextureFormat,
    pub width: u32,
    pub height: u32,
}

/// Narrow callback type for [`WgpuRenderer::render_with_presentation_and_pbr_and_skinned_and_overlay`].
///
/// `FnMut` because a caller such as an immediate-mode UI keeps its painter
/// state between frames. The reference itself is borrowed for one frame only.
pub type OverlayCallback<'a> = &'a mut dyn FnMut(OverlayTarget<'_>);
const INITIAL_INSTANCE_CAPACITY: usize = 64;
const INITIAL_BODY_CAPACITY: usize = 64;
const MAX_FRAMES_IN_FLIGHT: u32 = 3;

/// Состояние, не зависящее от GPU.
#[derive(Debug, Clone)]
pub struct RenderLifecycle {
    frames_in_flight: u32,
    size: [u32; 2],
    frame_index: u64,
    history_generation: u64,
    shut_down: bool,
}

impl RenderLifecycle {
    pub fn new(frames_in_flight: u32, size: [u32; 2]) -> Result<Self, RenderError> {
        if !(1..=MAX_FRAMES_IN_FLIGHT).contains(&frames_in_flight) {
            return Err(RenderError::InvalidFramesInFlight(frames_in_flight));
        }
        if size[0] == 0 || size[1] == 0 {
            return Err(RenderError::ZeroSize);
        }
        Ok(Self {
            frames_in_flight,
            size,
            frame_index: 0,
            history_generation: 0,
            shut_down: false,
        })
    }

    pub fn frames_in_flight(&self) -> u32 {
        self.frames_in_flight
    }

    pub fn size(&self) -> [u32; 2] {
        self.size
    }

    pub fn frame_index(&self) -> u64 {
        self.frame_index
    }

    pub fn history_generation(&self) -> u64 {
        self.history_generation
    }

    pub fn is_shut_down(&self) -> bool {
        self.shut_down
    }

    /// Изменить размер. Возвращает `true`, если ресурсы нужно пересоздать.
    pub fn resize(&mut self, width: u32, height: u32) -> Result<bool, RenderError> {
        if width == 0 || height == 0 {
            return Err(RenderError::ZeroSize);
        }
        if self.size == [width, height] {
            return Ok(false);
        }
        self.size = [width, height];
        Ok(true)
    }

    /// Начать кадр: проверка shutdown и монотонный номер.
    pub fn next_frame(&mut self) -> Result<u64, RenderError> {
        if self.shut_down {
            return Err(RenderError::Shutdown);
        }
        self.frame_index += 1;
        Ok(self.frame_index)
    }

    /// Сбросить историю временных технологий. Возвращает новое поколение.
    pub fn reset_history(&mut self) -> u64 {
        self.history_generation += 1;
        self.history_generation
    }

    /// Идемпотентная остановка. `true` — остановка произошла сейчас.
    pub fn shutdown(&mut self) -> bool {
        if self.shut_down {
            return false;
        }
        self.shut_down = true;
        true
    }
}

struct RenderPipelines {
    scene: wgpu::RenderPipeline,
    bodies: wgpu::RenderPipeline,
    jumps: wgpu::RenderPipeline,
    rings: wgpu::RenderPipeline,
    stars: wgpu::RenderPipeline,
    star_glow: wgpu::RenderPipeline,
    orbits: wgpu::RenderPipeline,
    earth: wgpu::RenderPipeline,
    sky: wgpu::RenderPipeline,
}

/// Uniform звезды: позиция камеры для лимбового потемнения.
#[repr(C)]
#[derive(Clone, Copy, Debug, Default, bytemuck::Pod, bytemuck::Zeroable)]
struct StarUniform {
    camera: [f32; 4],
}

struct MeshBuffers {
    vertices: wgpu::Buffer,
    indices: wgpu::Buffer,
    index_count: u32,
}

struct EarthResources {
    mesh: MeshBuffers,
    bind_group: wgpu::BindGroup,
}

struct InstanceBuffer {
    buffer: wgpu::Buffer,
    capacity: usize,
}

struct RenderResources {
    scene_bgl: wgpu::BindGroupLayout,
    sky_bgl: wgpu::BindGroupLayout,
    earth_bgl: wgpu::BindGroupLayout,
    scene_uniform: wgpu::Buffer,
    sky_uniform: wgpu::Buffer,
    scene_bind_group: wgpu::BindGroup,
    sky_bind_group: wgpu::BindGroup,
    ship_vertices: wgpu::Buffer,
    ship_vertex_count: u32,
    ship_instances: InstanceBuffer,
    sphere: MeshBuffers,
    ring_vertices: wgpu::Buffer,
    ring_vertex_count: u32,
    planet_ring_vertices: wgpu::Buffer,
    planet_ring_vertex_count: u32,
    planet_ring_instances: InstanceBuffer,
    body_instances: InstanceBuffer,
    jump_instances: InstanceBuffer,
    earth: Option<EarthResources>,
    earth_instances: InstanceBuffer,
    star_bgl: wgpu::BindGroupLayout,
    star_uniform: wgpu::Buffer,
    star_bind_group: wgpu::BindGroup,
    star_instances: InstanceBuffer,
    orbit_vertices: wgpu::Buffer,
    orbit_vertex_count: u32,
    orbit_instances: InstanceBuffer,
    cloud: cloud::CloudRenderer,
    cloud2d: cloud2d::Cloud2dRenderer,
}

enum RenderTarget {
    Surface {
        surface: wgpu::Surface<'static>,
        config: wgpu::SurfaceConfiguration,
    },
    Offscreen {
        texture: wgpu::Texture,
    },
}

struct DepthTarget {
    _texture: wgpu::Texture,
    view: wgpu::TextureView,
}

/// Opt-in per-object screen-space velocity target. `rg` is
/// `prev_uv - cur_uv`, `b` is validity (`0` = no object vector, use the
/// camera-only fallback). `Rgba16Float` keeps fast objects precise and gives
/// the shader an explicit validity lane, so a legitimate zero vector is not
/// confused with a missing surface.
pub(crate) const VELOCITY_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba16Float;

struct VelocityTarget {
    _texture: wgpu::Texture,
    view: wgpu::TextureView,
    size: [u32; 2],
}

impl VelocityTarget {
    fn new(device: &wgpu::Device, width: u32, height: u32) -> Self {
        let texture = create_texture(
            device,
            "oncraft-velocity",
            VELOCITY_FORMAT,
            width,
            height,
            wgpu::TextureUsages::RENDER_ATTACHMENT
                | wgpu::TextureUsages::TEXTURE_BINDING
                | wgpu::TextureUsages::COPY_SRC,
        );
        let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
        Self {
            _texture: texture,
            view,
            size: [width, height],
        }
    }

    fn view(&self) -> &wgpu::TextureView {
        &self.view
    }

    fn size(&self) -> [u32; 2] {
        self.size
    }
}

/// Единственный тип, владеющий GPU-ресурсами.
pub struct WgpuRenderer {
    adapter: AdapterChoice,
    device: wgpu::Device,
    queue: wgpu::Queue,
    lifecycle: RenderLifecycle,
    pipelines: RenderPipelines,
    /// Same pass set compiled for the linear `Rgba16Float` HDR attachment.
    /// wgpu ties pipeline target formats to the render pass, so the opt-in
    /// path needs its own pipelines while the default set stays untouched.
    hdr_pipelines: RenderPipelines,
    resources: RenderResources,
    target: RenderTarget,
    depth: DepthTarget,
    /// Opt-in per-object motion-vector target. Allocated with the renderer and
    /// resized with the frame; only the `velocity` node binds it.
    velocity: VelocityTarget,
    /// Pixels covered by the `velocity` node in the last prepared frame. `0`
    /// when motion vectors are disabled or the graph did not include the node.
    motion_vectors_pixels: usize,
    /// Linear offscreen target for the opt-in HDR path. Created with every
    /// renderer and resized with the frame, but never bound by default calls.
    hdr: HdrTarget,
    tonemap: TonemapRenderer,
    /// Frame-target format, kept for the opt-in FXAA target.
    color_format: wgpu::TextureFormat,
    /// Offscreen LDR image used as the FXAA input. The `fxaa` node reads this
    /// texture and writes `frame-color`; it is never bound by default frames.
    ldr: FxaaTarget,
    /// FXAA pipeline. `None` when the frame target format is not an 8-bit LDR
    /// format; the opt-in is then ignored instead of panicking.
    fxaa: Option<FxaaRenderer>,
    /// Pixels processed by the `fxaa` node in the last prepared frame. `0`
    /// when FXAA is disabled or unsupported.
    fxaa_pixels: usize,
    /// Opt-in camera-only TAA. `None` when the frame target is not an 8-bit
    /// LDR format; the opt-in is then ignored.
    taa: Option<TaaRenderer>,
    /// Pixels processed by the `taa` node in the last prepared frame.
    taa_pixels: usize,
    /// Last sub-pixel jitter in pixels, for diagnostics and probes.
    taa_jitter: [f32; 2],
    /// Half-res depth-based AO plus blur/composite. Only the HDR graph
    /// dispatches it; the default path never prepares or encodes a pass.
    ssao: SsaoRenderer,
    /// Threshold + mip-chain bloom. Only the HDR graph dispatches it.
    bloom: BloomRenderer,
    overlay: OverlayGpu,
    /// Optional UI-document frame built by the native client. It is independent
    /// of the space HUD and is appended after `PresentationModel` layers.
    extra_overlay: Option<OverlayFrame>,
    /// Display scale of the window, e.g. `1.25` on a 125 % desktop. The space
    /// HUD is authored in CSS-like logical pixels, so it is laid out at
    /// `size / ui_scale` while the GPU still rasterizes the physical surface.
    ui_scale: f32,
    background: CityBackground,
    /// PBR baseline: one pipeline, one frame uniform and the built-in meshes.
    /// Draws nothing unless the caller supplies a non-empty [`PbrFrame`].
    pbr: PbrRenderer,
    /// GPU skeletal skinning. Draws nothing unless the caller supplies a
    /// non-empty [`SkinnedFrame`] through an opt-in method.
    skinning: SkinningRenderer,
    /// Static imported glTF scene. Empty by default; a scene uploaded through
    /// [`WgpuRenderer::set_model_scene`] is drawn inside the PBR node with the
    /// same camera and depth target.
    model_scene: ModelSceneRenderer,
    /// Cascaded shadow maps shared by the sRGB and HDR PBR paths.
    shadow: ShadowRenderer,
    /// GPU terrain chunks. Draws nothing unless the caller supplies a
    /// non-empty [`TerrainFrame`]; the default graph excludes its node.
    terrain: TerrainRenderer,
    /// Opt-in GPU particles. Draws nothing unless the caller supplies a
    /// non-empty [`ParticleFrame`] and `FrameOptions::particles`.
    particles: ParticleRenderer,
    /// Opt-in Hi-Z pyramid built from the previous frame's depth. Consumed only
    /// by the vegetation GPU cull; `None` resources on adapters without compute.
    hiz: HiZRenderer,
    /// Instances encoded by the `particles` node in the last prepared frame.
    /// `0` when the pass is disabled, empty or unsupported.
    particles_drawn: usize,
    /// Frustum-culling counters for the ship instance batch of the last frame.
    ship_culling: CullingStats,
    /// Last frame used the single PBR map for terrain/vegetation casters and
    /// receivers (custom `CameraFrame` + matching terrain frame).
    shared_shadow_active: bool,
    /// A shared frame has been prepared at least once, so the eager PBR map is
    /// the one shared allocation.
    shared_shadow_used: bool,
    /// Casters drawn into the shared map in `SHARED_CASTER_ORDER`:
    /// `[pbr, terrain, vegetation]`.
    shared_shadow_casters: [usize; 3],
    /// Skinned draws appended after the three base caster families.
    shared_shadow_skinned_casters: usize,
    /// Per-cascade/per-family caster culling counters for the shared map.
    shared_shadow_culling: SharedShadowCullingStats,
    /// Opt-in atmosphere sky. The `sky` graph node dispatches it when the
    /// terrain frame carries [`crate::AtmosphereSettings`] or when the renderer
    /// was created with [`SkyMode::Atmosphere`] and the frame has no terrain
    /// atmosphere of its own.
    atmosphere: AtmosphereRenderer,
    /// Renderer-wide sky fallback selected by [`RendererOptions::sky_mode`].
    sky_mode: SkyMode,
    /// Порядок проходов кадра. Строится один раз: состав проходов не
    /// зависит от содержимого кадра, а пустые проходы сами выходят раньше.
    ///
    /// Индекс: бит 0 — HDR-вариант, бит 1 — terrain-узел, бит 2 — `fxaa`,
    /// бит 3 — `particles`, бит 4 — `taa`, бит 5 — depth prepass,
    /// бит 6 — motion vectors, бит 7 — skinned-узел. Дефолтные методы
    /// выбирают вариант без FXAA, частиц, TAA и скиннинга, поэтому их план
    /// прежний.
    frame_graphs: [RenderGraphPlan; 256],
    /// Optional encoder-level timestamp ring. `None` when the adapter or device
    /// does not expose the required features; the frame path then stays
    /// byte-for-byte the same and `FrameTimings::gpu_total_ms` stays `None`.
    timers: Option<GpuTimers>,
}

impl WgpuRenderer {
    /// Headless-рендерер: цвет уходит в текстуру. Используется тестами
    /// (NOOP) и будущими offscreen-захватами.
    pub fn new_headless(
        options: RendererOptions,
        width: u32,
        height: u32,
    ) -> Result<Self, RenderError> {
        let lifecycle = RenderLifecycle::new(options.frames_in_flight, [width, height])?;
        let instance = create_instance(options.requested_backend);
        let adapter = request_adapter(&instance, &options, None)?;
        let timestamp_features = timestamp_feature_request(adapter.features());
        let (device, queue) = request_device(&adapter, timestamp_features)?;
        let timers = GpuTimers::new(&device, &queue);
        let adapter = AdapterChoice::from_adapter(&adapter);

        let target = RenderTarget::Offscreen {
            texture: create_texture(
                &device,
                "oncraft-offscreen",
                OFFSCREEN_FORMAT,
                width,
                height,
                wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
            ),
        };
        let depth = DepthTarget::new(&device, width, height);
        let hdr = HdrTarget::new(&device, width, height);
        let ldr = FxaaTarget::new(&device, OFFSCREEN_FORMAT, width, height);
        let velocity = VelocityTarget::new(&device, width, height);
        let mut fxaa = FxaaRenderer::new(&device, OFFSCREEN_FORMAT);
        if let Some(fxaa) = fxaa.as_mut() {
            fxaa.rebind(&device, ldr.view());
        }
        let taa = TaaRenderer::new(
            &device,
            OFFSCREEN_FORMAT,
            width,
            height,
            ldr.view(),
            &depth.view,
            velocity.view(),
        );
        let resources = RenderResources::new(
            &device,
            &queue,
            options.model_dir.as_deref(),
            options.sky_dir.as_deref(),
            OFFSCREEN_FORMAT,
            [width, height],
        );
        let pipelines = create_pipelines(
            &device,
            OFFSCREEN_FORMAT,
            &resources.scene_bgl,
            &resources.sky_bgl,
            &resources.earth_bgl,
            &resources.star_bgl,
        );
        let hdr_pipelines = create_pipelines(
            &device,
            HDR_FORMAT,
            &resources.scene_bgl,
            &resources.sky_bgl,
            &resources.earth_bgl,
            &resources.star_bgl,
        );
        let overlay = OverlayGpu::new(&device, &queue, OFFSCREEN_FORMAT)?;
        let background = CityBackground::new(&device, &queue, OFFSCREEN_FORMAT)?;
        let shadow = ShadowRenderer::new(&device, CsmSettings::default());
        let pbr_gpu_support = PbrGpuSupport {
            compute: adapter.capabilities.compute_culling,
            indirect: adapter.capabilities.indirect_drawing,
        };
        let mut skinning = SkinningRenderer::new(&device, OFFSCREEN_FORMAT, HDR_FORMAT);
        skinning.set_shadow_resources(&shadow);
        let vegetation_gpu_support = VegetationGpuSupport {
            compute: adapter.capabilities.compute_culling,
            indirect: adapter.capabilities.indirect_drawing,
        };
        let hiz = HiZRenderer::new(
            &device,
            &queue,
            HiZSupport {
                compute: adapter.capabilities.compute_culling,
            },
            &depth.view,
            [width, height],
        );
        let pbr = PbrRenderer::new(
            &device,
            &queue,
            OFFSCREEN_FORMAT,
            HDR_FORMAT,
            &shadow,
            pbr_gpu_support,
            hiz.bind_group_layout(),
        );
        let terrain = TerrainRenderer::new(
            &device,
            &queue,
            OFFSCREEN_FORMAT,
            HDR_FORMAT,
            vegetation_gpu_support,
            hiz.bind_group_layout(),
        );
        let particles = ParticleRenderer::new(&device, &queue, OFFSCREEN_FORMAT, HDR_FORMAT);
        let atmosphere = AtmosphereRenderer::new(&device, &queue, OFFSCREEN_FORMAT, HDR_FORMAT);
        let tonemap = TonemapRenderer::new(&device, OFFSCREEN_FORMAT, hdr.view());
        let ssao = SsaoRenderer::new(&device, &queue, width, height, &depth.view, HDR_FORMAT);
        let bloom = BloomRenderer::new(&device, width, height, hdr.view(), HDR_FORMAT);
        let shadow_resolution = shadow.settings().resolution;
        let frame_graphs = std::array::from_fn(|index| {
            build_graph(
                OFFSCREEN_FORMAT,
                index & 1 != 0,
                shadow_resolution,
                index & 2 != 0,
                index & 4 != 0,
                index & 8 != 0,
                index & 16 != 0,
                index & 32 != 0,
                index & 64 != 0,
                index & 128 != 0,
            )
        });
        let model_scene =
            ModelSceneRenderer::new(&device, &queue, OFFSCREEN_FORMAT, HDR_FORMAT, &shadow);

        Ok(Self {
            adapter,
            device,
            queue,
            lifecycle,
            pipelines,
            hdr_pipelines,
            resources,
            target,
            depth,
            velocity,
            motion_vectors_pixels: 0,
            hdr,
            tonemap,
            color_format: OFFSCREEN_FORMAT,
            model_scene,
            ldr,
            fxaa,
            fxaa_pixels: 0,
            taa,
            taa_pixels: 0,
            taa_jitter: [0.0; 2],
            ssao,
            bloom,
            overlay,
            extra_overlay: None,
            ui_scale: 1.0,
            background,
            pbr,
            skinning,
            shadow,
            terrain,
            particles,
            hiz,
            particles_drawn: 0,
            ship_culling: CullingStats::default(),
            shared_shadow_active: false,
            shared_shadow_used: false,
            shared_shadow_casters: [0; 3],
            shared_shadow_skinned_casters: 0,
            shared_shadow_culling: SharedShadowCullingStats::default(),
            atmosphere,
            sky_mode: options.sky_mode,
            frame_graphs,
            timers,
        })
    }

    /// Рендерер в окно. `window` — всё, что wgpu принимает как surface target
    /// (в native это `Arc<winit::window::Window>`).
    pub fn new_with_surface<W>(
        options: RendererOptions,
        window: W,
        width: u32,
        height: u32,
    ) -> Result<Self, RenderError>
    where
        W: Into<wgpu::SurfaceTarget<'static>>,
    {
        let lifecycle = RenderLifecycle::new(options.frames_in_flight, [width, height])?;
        let instance = create_instance(options.requested_backend);
        let surface = instance.create_surface(window)?;
        let adapter = request_adapter(&instance, &options, Some(&surface))?;
        let timestamp_features = timestamp_feature_request(adapter.features());
        let (device, queue) = request_device(&adapter, timestamp_features)?;
        let timers = GpuTimers::new(&device, &queue);
        let adapter_choice = AdapterChoice::from_adapter(&adapter);

        let capabilities = surface.get_capabilities(&adapter);
        let format = capabilities
            .formats
            .iter()
            .copied()
            .find(wgpu::TextureFormat::is_srgb)
            .or_else(|| capabilities.formats.first().copied())
            .ok_or_else(|| RenderError::CreateSurface("surface has no formats".to_string()))?;
        let mut surface_usage = wgpu::TextureUsages::RENDER_ATTACHMENT;
        // The opt-in water SSR resolves the already-shaded colour with a raw
        // texture copy. Request COPY_SRC only when the surface advertises it;
        // otherwise water keeps the sky-reflection fallback.
        if capabilities.usages.contains(wgpu::TextureUsages::COPY_SRC) {
            surface_usage |= wgpu::TextureUsages::COPY_SRC;
        }
        let config = wgpu::SurfaceConfiguration {
            usage: surface_usage,
            format,
            color_space: wgpu::SurfaceColorSpace::Auto,
            width,
            height,
            present_mode: if options.vsync {
                wgpu::PresentMode::AutoVsync
            } else {
                wgpu::PresentMode::AutoNoVsync
            },
            desired_maximum_frame_latency: options.frames_in_flight,
            alpha_mode: capabilities.alpha_modes[0],
            view_formats: vec![],
        };
        surface.configure(&device, &config);

        let depth = DepthTarget::new(&device, width, height);
        let hdr = HdrTarget::new(&device, width, height);
        let ldr = FxaaTarget::new(&device, format, width, height);
        let velocity = VelocityTarget::new(&device, width, height);
        let mut fxaa = FxaaRenderer::new(&device, format);
        if let Some(fxaa) = fxaa.as_mut() {
            fxaa.rebind(&device, ldr.view());
        }
        let taa = TaaRenderer::new(
            &device,
            format,
            width,
            height,
            ldr.view(),
            &depth.view,
            velocity.view(),
        );
        let resources = RenderResources::new(
            &device,
            &queue,
            options.model_dir.as_deref(),
            options.sky_dir.as_deref(),
            format,
            [width, height],
        );
        let pipelines = create_pipelines(
            &device,
            format,
            &resources.scene_bgl,
            &resources.sky_bgl,
            &resources.earth_bgl,
            &resources.star_bgl,
        );
        let hdr_pipelines = create_pipelines(
            &device,
            HDR_FORMAT,
            &resources.scene_bgl,
            &resources.sky_bgl,
            &resources.earth_bgl,
            &resources.star_bgl,
        );
        let overlay = OverlayGpu::new(&device, &queue, format)?;
        let background = CityBackground::new(&device, &queue, format)?;
        let shadow = ShadowRenderer::new(&device, CsmSettings::default());
        let pbr_gpu_support = PbrGpuSupport {
            compute: adapter_choice.capabilities.compute_culling,
            indirect: adapter_choice.capabilities.indirect_drawing,
        };
        let mut skinning = SkinningRenderer::new(&device, format, HDR_FORMAT);
        skinning.set_shadow_resources(&shadow);
        let vegetation_gpu_support = VegetationGpuSupport {
            compute: adapter_choice.capabilities.compute_culling,
            indirect: adapter_choice.capabilities.indirect_drawing,
        };
        let hiz = HiZRenderer::new(
            &device,
            &queue,
            HiZSupport {
                compute: adapter_choice.capabilities.compute_culling,
            },
            &depth.view,
            [width, height],
        );
        let pbr = PbrRenderer::new(
            &device,
            &queue,
            format,
            HDR_FORMAT,
            &shadow,
            pbr_gpu_support,
            hiz.bind_group_layout(),
        );
        let terrain = TerrainRenderer::new(
            &device,
            &queue,
            format,
            HDR_FORMAT,
            vegetation_gpu_support,
            hiz.bind_group_layout(),
        );
        let particles = ParticleRenderer::new(&device, &queue, format, HDR_FORMAT);
        let atmosphere = AtmosphereRenderer::new(&device, &queue, format, HDR_FORMAT);
        let tonemap = TonemapRenderer::new(&device, format, hdr.view());
        let ssao = SsaoRenderer::new(&device, &queue, width, height, &depth.view, HDR_FORMAT);
        let bloom = BloomRenderer::new(&device, width, height, hdr.view(), HDR_FORMAT);
        let shadow_resolution = shadow.settings().resolution;
        let frame_graphs = std::array::from_fn(|index| {
            build_graph(
                format,
                index & 1 != 0,
                shadow_resolution,
                index & 2 != 0,
                index & 4 != 0,
                index & 8 != 0,
                index & 16 != 0,
                index & 32 != 0,
                index & 64 != 0,
                index & 128 != 0,
            )
        });
        let model_scene = ModelSceneRenderer::new(&device, &queue, format, HDR_FORMAT, &shadow);

        Ok(Self {
            adapter: adapter_choice,
            device,
            queue,
            lifecycle,
            pipelines,
            hdr_pipelines,
            resources,
            target: RenderTarget::Surface { surface, config },
            depth,
            velocity,
            motion_vectors_pixels: 0,
            hdr,
            tonemap,
            color_format: format,
            model_scene,
            ldr,
            fxaa,
            fxaa_pixels: 0,
            taa,
            taa_pixels: 0,
            taa_jitter: [0.0; 2],
            ssao,
            bloom,
            overlay,
            extra_overlay: None,
            ui_scale: 1.0,
            background,
            pbr,
            skinning,
            shadow,
            terrain,
            particles,
            hiz,
            particles_drawn: 0,
            ship_culling: CullingStats::default(),
            shared_shadow_active: false,
            shared_shadow_used: false,
            shared_shadow_casters: [0; 3],
            shared_shadow_skinned_casters: 0,
            shared_shadow_culling: SharedShadowCullingStats::default(),
            atmosphere,
            sky_mode: options.sky_mode,
            frame_graphs,
            timers,
        })
    }

    pub fn adapter_choice(&self) -> &AdapterChoice {
        &self.adapter
    }

    /// Whether this renderer can record GPU timestamps.
    ///
    /// `false` means the adapter did not expose both timestamp features (or
    /// device creation fell back without them). In that case every
    /// [`FrameTimings`] has an empty `gpu_pass_ms` and no `gpu_total_ms`.
    pub fn gpu_timers_available(&self) -> bool {
        self.timers.is_some()
    }

    pub fn size(&self) -> [u32; 2] {
        self.lifecycle.size()
    }

    /// Format of the final colour target (`frame-color`).
    ///
    /// This is the surface format when the renderer owns a window, or
    /// `Rgba8UnormSrgb` for the headless/offscreen target. An inline overlay
    /// pipeline must be built for exactly this format.
    pub fn target_format(&self) -> wgpu::TextureFormat {
        match &self.target {
            RenderTarget::Surface { config, .. } => config.format,
            RenderTarget::Offscreen { texture } => texture.format(),
        }
    }

    pub fn frame_index(&self) -> u64 {
        self.lifecycle.frame_index()
    }

    pub fn is_shut_down(&self) -> bool {
        self.lifecycle.is_shut_down()
    }

    /// Размер offscreen HDR-цели. Она всегда совпадает с `frame-color`,
    /// включая resize; используется тестами и диагностикой.
    pub fn hdr_target_size(&self) -> [u32; 2] {
        self.hdr.size()
    }

    /// Нарисовать кадр без оверлея.
    pub fn render(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(frame, view, None, None, None, None, FrameOptions::default())
    }

    /// Нарисовать кадр без оверлея с явными per-frame опциями (FXAA).
    ///
    /// [`FrameOptions::default`] и [`Self::render`] побайтово совпадают.
    pub fn render_with_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(frame, view, None, None, None, None, options)
    }

    /// Нарисовать кадр и, если передана модель, текст HUD поверх сцены.
    pub fn render_with_presentation(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(
            frame,
            view,
            presentation,
            None,
            None,
            None,
            FrameOptions::default(),
        )
    }

    /// HUD-кадр с явными per-frame опциями.
    pub fn render_with_presentation_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(frame, view, presentation, None, None, None, options)
    }

    /// HUD-кадр с opt-in частицами. `particles = None` побайтово совпадает с
    /// [`Self::render_with_presentation_options`].
    pub fn render_with_presentation_particles_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        particles: Option<&ParticleFrame>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            presentation,
            None,
            None,
            particles,
            None,
            options,
            None,
            None,
        )
    }

    /// Upload or clear the static imported-model scene.
    ///
    /// The scene is converted to GPU buffers and textures once; the next
    /// frames only refresh the camera/light uniform. Passing `None` clears the
    /// path and restores byte-identical legacy frames. Validation and device
    /// limits are checked before any GPU object is created.
    pub fn set_model_scene(
        &mut self,
        scene: Option<&ModelScene>,
    ) -> Result<ModelSceneStats, ModelSceneError> {
        self.model_scene.set_scene(&self.device, &self.queue, scene)
    }

    /// Move one already-uploaded static draw. Only its instance block and
    /// transparent-sort centre are rewritten; meshes, textures and materials
    /// stay on the GPU. Intended for editor nudges and gizmo drags.
    pub fn update_model_scene_draw(
        &mut self,
        draw: usize,
        model: glam::Mat4,
    ) -> Result<(), ModelSceneError> {
        self.model_scene
            .update_static_draw(&self.queue, draw, model)
    }

    /// Validate and upload one named model once. The id is used by snapshot
    /// `modelInstances`; a duplicate id is rejected. Geometry, textures and
    /// material bind groups are cached until [`Self::clear_model_assets`].
    pub fn register_model_asset(
        &mut self,
        id: &str,
        scene: &ModelScene,
    ) -> Result<ModelSceneStats, ModelSceneError> {
        self.model_scene
            .register_model(&self.device, &self.queue, id, scene)
    }

    /// Insert or replace a named model asset under `id`. Geometry and material
    /// buffers are re-uploaded; existing `modelId` instances pick up the new
    /// geometry on the next `set_model_instances` call.
    pub fn upsert_model_asset(
        &mut self,
        id: &str,
        scene: &ModelScene,
    ) -> Result<ModelSceneStats, ModelSceneError> {
        self.model_scene
            .upsert_model(&self.device, &self.queue, id, scene)
    }

    /// Drop every named model and dynamic instance buffer. The static
    /// `set_model_scene` path is untouched.
    pub fn clear_model_assets(&mut self) {
        self.model_scene.clear_registered_models();
    }

    /// Number of named models currently registered for dynamic instances.
    pub fn registered_model_count(&self) -> u32 {
        self.model_scene.registered_model_count()
    }

    /// Upload this frame's dynamic instances. Only the instance buffer is
    /// rewritten; registered geometry/textures stay on the GPU. Unknown model
    /// ids are skipped with one log per id.
    pub fn set_model_instances(
        &mut self,
        frame: Option<&ModelInstanceFrame>,
    ) -> ModelInstanceStats {
        self.model_scene
            .set_instances(&self.device, &self.queue, frame)
    }

    /// Counters for the last dynamic instance frame; all zero when none was set.
    pub fn model_instance_stats(&self) -> ModelInstanceStats {
        self.model_scene.instance_stats()
    }

    /// Set an optional UI-document overlay for the next frame. `None` removes
    /// it. The native client builds it from the last rendered camera and the
    /// same glyph atlas the space HUD uses.
    pub fn set_extra_overlay(&mut self, overlay: Option<OverlayFrame>) {
        self.extra_overlay = overlay;
    }

    /// Display scale used to lay the space HUD out in logical pixels. Clamped
    /// so a bogus platform value cannot collapse or explode the layout.
    pub fn set_ui_scale(&mut self, scale: f32) {
        self.ui_scale = scale.clamp(0.5, 4.0);
    }

    /// Size the HUD is authored at: the physical surface divided by the display
    /// scale. Clip-space vertices fill the surface either way, so only the
    /// layout units change, while rasterization stays physical.
    fn hud_size(&self) -> [u32; 2] {
        b8::layout_size(self.lifecycle.size(), self.ui_scale)
    }

    /// Upload UI-document images. Keys must match `OverlayImageQuad::texture`.
    /// Replaces the previous UI image set; malformed payloads are skipped.
    pub fn set_ui_images(&mut self, images: &[OverlayImage]) {
        self.overlay.set_images(&self.device, &self.queue, images);
    }

    /// Counters for the loaded static scene; all zero when no scene is set.
    pub fn model_scene_stats(&self) -> ModelSceneStats {
        self.model_scene.stats()
    }

    /// Number of imported draws encoded in the last frame.
    pub fn model_scene_draw_count(&self) -> u32 {
        self.model_scene.draw_count()
    }

    /// Per-draw triangle total for the loaded scene.
    pub fn model_scene_triangle_count(&self) -> u64 {
        self.model_scene.triangle_count()
    }

    /// Static and dynamic draws that survived frustum culling in the last
    /// prepared frame. Before the first frame this equals the loaded draw count.
    pub fn model_scene_visible_draw_count(&self) -> u32 {
        self.model_scene.visible_draw_count()
    }

    /// Opaque/masked draws that survived the light-frustum test for one CSM
    /// cascade in the last prepared frame.
    pub fn model_scene_shadow_caster_count(&self, cascade: usize) -> u32 {
        self.model_scene.shadow_caster_count(cascade)
    }

    /// Нарисовать кадр с PBR-геометрией и одним направленным светом.
    ///
    /// PBR-узел графа открывает render pass только при непустом
    /// [`PbrFrame::draws`]. Существующие методы [`Self::render`] и
    /// [`Self::render_with_presentation`] передают `None`, поэтому старый
    /// путь и картинка космоса не меняются. Opt-in IBL задаётся на самом
    /// кадре: [`PbrFrame::with_ibl`] или [`PbrFrame::with_ibl_settings`];
    /// без него шейдер использует прежний constant-ambient путь.
    pub fn render_with_pbr(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(
            frame,
            view,
            None,
            Some(pbr),
            None,
            None,
            FrameOptions::default(),
        )
    }

    /// PBR-кадр с явными per-frame опциями.
    pub fn render_with_pbr_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(frame, view, None, Some(pbr), None, None, options)
    }

    /// Draw a frame with GPU terrain on the default sRGB target.
    ///
    /// `terrain` is camera-relative metres; the terrain node runs after the
    /// opaque space passes and before shadow/PBR. It adds no pass when
    /// [`TerrainFrame::is_empty`] is true, and the default graph (no terrain
    /// argument) stays unchanged.
    pub fn render_with_terrain(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        terrain: &TerrainFrame<'_>,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(
            frame,
            view,
            None,
            None,
            Some(terrain),
            None,
            FrameOptions::default(),
        )
    }

    /// Terrain-кадр с явными per-frame опциями.
    pub fn render_with_terrain_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        terrain: &TerrainFrame<'_>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(frame, view, None, None, Some(terrain), None, options)
    }

    /// Draw a frame with GPU terrain and the opt-in HDR post chain.
    pub fn render_with_terrain_hdr(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        terrain: &TerrainFrame<'_>,
        post: HdrPostSettings,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(
            frame,
            view,
            None,
            None,
            Some(terrain),
            Some(post),
            FrameOptions::default(),
        )
    }

    /// Terrain HDR-кадр с явными post-настройками и per-frame опциями.
    pub fn render_with_terrain_hdr_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        terrain: &TerrainFrame<'_>,
        post: HdrPostSettings,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(frame, view, None, None, Some(terrain), Some(post), options)
    }

    /// Mixed PBR + terrain sRGB frame. Pass the same
    /// [`crate::pbr::DirectionalLight`] to both frames so the scene has one sun.
    pub fn render_with_pbr_and_terrain(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        terrain: &TerrainFrame<'_>,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(
            frame,
            view,
            None,
            Some(pbr),
            Some(terrain),
            None,
            FrameOptions::default(),
        )
    }

    /// Mixed PBR + terrain frame with explicit per-frame options.
    pub fn render_with_pbr_and_terrain_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        terrain: &TerrainFrame<'_>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(frame, view, None, Some(pbr), Some(terrain), None, options)
    }

    /// Mixed PBR + terrain HDR frame.
    pub fn render_with_pbr_and_terrain_hdr(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        terrain: &TerrainFrame<'_>,
        post: HdrPostSettings,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_pbr_and_terrain_hdr_and_skinned(frame, view, pbr, terrain, post, None)
    }

    /// Mixed PBR + terrain HDR frame with optional GPU-skinned draws.
    ///
    /// Skinned draws share the same colour and depth attachments as the PBR
    /// and terrain passes and are ordered after PBR, before the HDR post
    /// chain. Passing `None` is exactly [`Self::render_with_pbr_and_terrain_hdr`].
    pub fn render_with_pbr_and_terrain_hdr_and_skinned(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        terrain: &TerrainFrame<'_>,
        post: HdrPostSettings,
        skinned: Option<&SkinnedFrame>,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            None,
            Some(pbr),
            Some(terrain),
            None,
            Some(post),
            FrameOptions::default(),
            skinned,
            None,
        )
    }

    /// Mixed PBR + terrain HDR frame with optional GPU-skinned draws and
    /// explicit per-frame options (depth prepass / motion vectors).
    #[allow(clippy::too_many_arguments)]
    pub fn render_with_pbr_and_terrain_hdr_and_skinned_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        terrain: &TerrainFrame<'_>,
        post: HdrPostSettings,
        skinned: Option<&SkinnedFrame>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            None,
            Some(pbr),
            Some(terrain),
            None,
            Some(post),
            options,
            skinned,
            None,
        )
    }

    /// PBR frame with optional GPU-skinned draws on the default sRGB target.
    ///
    /// This is the small opt-in used by clients that do not need terrain or
    /// HDR. `None` keeps the existing PBR-only path untouched.
    pub fn render_with_pbr_and_skinned(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        skinned: Option<&SkinnedFrame>,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            None,
            Some(pbr),
            None,
            None,
            None,
            FrameOptions::default(),
            skinned,
            None,
        )
    }

    /// PBR + optional GPU-skinned frame with explicit per-frame options.
    ///
    /// This is the temporal entry point: `FrameOptions::motion_vectors` makes
    /// the prepared skinned draws write into the same velocity target as PBR,
    /// and `FrameOptions::depth_prepass` adds the skinned depth-only pass after
    /// the PBR prepass. With default options it is identical to
    /// [`Self::render_with_pbr_and_skinned`].
    pub fn render_with_pbr_and_skinned_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        skinned: Option<&SkinnedFrame>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            None,
            Some(pbr),
            None,
            None,
            None,
            options,
            skinned,
            None,
        )
    }

    /// Full sRGB path: optional HUD model, PBR scene and GPU-skinned draws.
    ///
    /// This is the live-client entry point. With `skinned == None` it returns
    /// exactly the previous presentation + PBR frame.
    pub fn render_with_presentation_and_pbr_and_skinned(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        skinned: Option<&SkinnedFrame>,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_presentation_and_pbr_and_skinned_options(
            frame,
            view,
            presentation,
            pbr,
            skinned,
            FrameOptions::default(),
        )
    }

    /// Full sRGB path with explicit per-frame options (FXAA/TAA).
    pub fn render_with_presentation_and_pbr_and_skinned_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        skinned: Option<&SkinnedFrame>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            presentation,
            pbr,
            None,
            None,
            None,
            options,
            skinned,
            None,
        )
    }

    /// Full sRGB path with optional particles and explicit per-frame options.
    /// `particles = None` is byte-identical to
    /// [`Self::render_with_presentation_and_pbr_and_skinned_options`].
    #[allow(clippy::too_many_arguments)]
    pub fn render_with_presentation_and_pbr_and_skinned_particles_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        skinned: Option<&SkinnedFrame>,
        particles: Option<&ParticleFrame>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            presentation,
            pbr,
            None,
            particles,
            None,
            options,
            skinned,
            None,
        )
    }

    /// Same frame as [`Self::render_with_presentation_and_pbr_and_skinned`],
    /// plus one optional inline overlay callback.
    ///
    /// The callback is invoked at most once per frame, after all scene passes
    /// and after tonemap/TAA/FXAA/HUD, right before the only `Queue::submit`.
    /// `None` selects the exact previous path: no callback, no extra pass and
    /// no additional GPU resource. The callback receives only
    /// [`OverlayTarget`] (device, queue, encoder, final target, extent) and
    /// cannot touch depth, shadow, history or pipeline state of later frames.
    pub fn render_with_presentation_and_pbr_and_skinned_and_overlay<'a>(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        skinned: Option<&SkinnedFrame>,
        overlay: Option<OverlayCallback<'a>>,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_presentation_and_pbr_and_skinned_and_overlay_options(
            frame,
            view,
            presentation,
            pbr,
            skinned,
            FrameOptions::default(),
            overlay,
        )
    }

    /// Same frame as [`Self::render_with_presentation_and_pbr_and_skinned_and_overlay`]
    /// with explicit per-frame options (FXAA/TAA).
    #[allow(clippy::too_many_arguments)]
    pub fn render_with_presentation_and_pbr_and_skinned_and_overlay_options<'a>(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        skinned: Option<&SkinnedFrame>,
        options: FrameOptions,
        overlay: Option<OverlayCallback<'a>>,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            presentation,
            pbr,
            None,
            None,
            None,
            options,
            skinned,
            overlay,
        )
    }

    /// Same frame as
    /// [`Self::render_with_presentation_and_pbr_and_skinned_and_overlay_options`]
    /// with optional particles. `particles = None` is byte-identical to the
    /// particle-free entry point.
    #[allow(clippy::too_many_arguments)]
    pub fn render_with_presentation_and_pbr_and_skinned_and_overlay_particles_options<'a>(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        skinned: Option<&SkinnedFrame>,
        particles: Option<&ParticleFrame>,
        options: FrameOptions,
        overlay: Option<OverlayCallback<'a>>,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            presentation,
            pbr,
            None,
            particles,
            None,
            options,
            skinned,
            overlay,
        )
    }

    /// Draws prepared by the last skinned frame, for diagnostics and probes.
    pub fn skinned_draw_count(&self) -> u32 {
        self.skinning.draw_count()
    }

    /// Whether the last frame encoded the skinned depth-only prepass. False
    /// when no skinned content was present or `FrameOptions::depth_prepass` was
    /// off.
    pub fn skinned_depth_prepass_active(&self) -> bool {
        self.skinning.depth_prepass_active()
    }

    /// Skinned draws encoded into the shared velocity target in the last frame.
    pub fn skinned_velocity_draw_count(&self) -> u32 {
        self.skinning.velocity_draw_count()
    }

    /// Mixed PBR + terrain HDR frame with explicit post and per-frame options.
    pub fn render_with_pbr_and_terrain_hdr_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        terrain: &TerrainFrame<'_>,
        post: HdrPostSettings,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles(
            frame,
            view,
            None,
            Some(pbr),
            Some(terrain),
            None,
            Some(post),
            options,
        )
    }

    /// Draw a frame with opt-in GPU particles and no other 3D payload.
    ///
    /// Particle positions are camera-relative metres. The method sets
    /// [`FrameOptions::particles`] for the caller; an empty frame still encodes
    /// no pass and keeps the previous bytes.
    pub fn render_with_particles(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        particles: &ParticleFrame,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_particles_options(frame, view, particles, FrameOptions::PARTICLES)
    }

    /// Particle frame with explicit per-frame options. The `particles` flag is
    /// respected, so `FrameOptions::default()` ignores the supplied data.
    pub fn render_with_particles_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        particles: &ParticleFrame,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles(
            frame,
            view,
            None,
            None,
            None,
            Some(particles),
            None,
            options,
        )
    }

    /// PBR frame plus opt-in GPU particles on the default sRGB target.
    pub fn render_with_pbr_particles(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        particles: &ParticleFrame,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_pbr_particles_options(frame, view, pbr, particles, FrameOptions::PARTICLES)
    }

    /// PBR frame plus particles with explicit per-frame options.
    pub fn render_with_pbr_particles_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        particles: &ParticleFrame,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles(
            frame,
            view,
            None,
            Some(pbr),
            None,
            Some(particles),
            None,
            options,
        )
    }

    /// PBR + particles through the opt-in HDR post chain.
    pub fn render_with_pbr_hdr_particles(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        post: HdrPostSettings,
        particles: &ParticleFrame,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_pbr_hdr_particles_options(
            frame,
            view,
            pbr,
            post,
            particles,
            FrameOptions::PARTICLES,
        )
    }

    /// PBR + particles HDR frame with explicit per-frame options.
    pub fn render_with_pbr_hdr_particles_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        post: HdrPostSettings,
        particles: &ParticleFrame,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles(
            frame,
            view,
            None,
            Some(pbr),
            None,
            Some(particles),
            Some(post),
            options,
        )
    }

    /// Mixed PBR + terrain sRGB frame with particles.
    pub fn render_with_pbr_and_terrain_particles(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        terrain: &TerrainFrame<'_>,
        particles: &ParticleFrame,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_pbr_and_terrain_particles_options(
            frame,
            view,
            pbr,
            terrain,
            particles,
            FrameOptions::PARTICLES,
        )
    }

    /// Mixed PBR + terrain sRGB frame with particles and explicit options.
    pub fn render_with_pbr_and_terrain_particles_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        terrain: &TerrainFrame<'_>,
        particles: &ParticleFrame,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles(
            frame,
            view,
            None,
            Some(pbr),
            Some(terrain),
            Some(particles),
            None,
            options,
        )
    }

    /// Mixed PBR + terrain HDR frame with particles.
    pub fn render_with_pbr_and_terrain_hdr_particles(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        terrain: &TerrainFrame<'_>,
        post: HdrPostSettings,
        particles: &ParticleFrame,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_pbr_and_terrain_hdr_particles_options(
            frame,
            view,
            pbr,
            terrain,
            post,
            particles,
            FrameOptions::PARTICLES,
        )
    }

    /// Mixed PBR + terrain HDR frame with particles and explicit options.
    // Clippy counts `&mut self` plus the seven frame components. This is a
    // published renderer entry point; folding the arguments into a struct
    // would change the public API, so the explicit list stays.
    #[allow(clippy::too_many_arguments)]
    pub fn render_with_pbr_and_terrain_hdr_particles_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        terrain: &TerrainFrame<'_>,
        post: HdrPostSettings,
        particles: &ParticleFrame,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles(
            frame,
            view,
            None,
            Some(pbr),
            Some(terrain),
            Some(particles),
            Some(post),
            options,
        )
    }

    /// Opt-in HDR: 3D-проходы пишут линейный `Rgba16Float`, затем SSAO и
    /// bloom добавляются до ACES tonemap, который переносит кадр в
    /// `frame-color`. Оверлей/UI остаются на финальной sRGB-цели и не
    /// тонизируются.
    pub fn render_with_pbr_hdr(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_pbr_hdr_post(frame, view, pbr, HdrPostSettings::default())
    }

    /// HDR-путь с явными настройками post-цепочки (экспозиция, SSAO, bloom).
    /// `enabled = false` у стадии пропускает её проходы, не меняя граф.
    pub fn render_with_pbr_hdr_post(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        post: HdrPostSettings,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(
            frame,
            view,
            None,
            Some(pbr),
            None,
            Some(post),
            FrameOptions::default(),
        )
    }

    /// HDR-путь с post-настройками и явными per-frame опциями (FXAA).
    pub fn render_with_pbr_hdr_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        pbr: &PbrFrame,
        post: HdrPostSettings,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(frame, view, None, Some(pbr), None, Some(post), options)
    }

    /// HDR-путь для кадра с HUD-моделью: post и tonemap выполняются до
    /// оверлея.
    pub fn render_with_presentation_and_pbr_hdr(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: &PbrFrame,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_presentation_and_pbr_hdr_post(
            frame,
            view,
            presentation,
            pbr,
            HdrPostSettings::default(),
        )
    }

    /// HDR-путь с HUD-моделью и явными настройками post-цепочки.
    pub fn render_with_presentation_and_pbr_hdr_post(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: &PbrFrame,
        post: HdrPostSettings,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(
            frame,
            view,
            presentation,
            Some(pbr),
            None,
            Some(post),
            FrameOptions::default(),
        )
    }

    /// HDR-путь с HUD-моделью, post-настройками и per-frame опциями.
    pub fn render_with_presentation_and_pbr_hdr_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: &PbrFrame,
        post: HdrPostSettings,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(
            frame,
            view,
            presentation,
            Some(pbr),
            None,
            Some(post),
            options,
        )
    }

    /// Полный путь: HUD-модель и PBR-сцена в одном кадре.
    pub fn render_with_presentation_and_pbr(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_presentation_and_pbr_options(
            frame,
            view,
            presentation,
            pbr,
            FrameOptions::default(),
        )
    }

    /// HUD-модель и PBR-сцена с явными per-frame опциями (FXAA/TAA).
    pub fn render_with_presentation_and_pbr_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame(frame, view, presentation, pbr, None, None, options)
    }

    /// HUD-модель, PBR-сцена и opt-in частицы с per-frame опциями.
    /// `particles = None` побайтово совпадает с
    /// [`Self::render_with_presentation_and_pbr_options`].
    #[allow(clippy::too_many_arguments)]
    pub fn render_with_presentation_and_pbr_particles_options(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        particles: Option<&ParticleFrame>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            presentation,
            pbr,
            None,
            particles,
            None,
            options,
            None,
            None,
        )
    }

    /// Whether this renderer can run FXAA.
    ///
    /// `false` means the frame-target format is not an 8-bit LDR format (or is
    /// otherwise unsupported). Opt-in calls still return `Ok`; they simply
    /// ignore `FrameOptions::fxaa` and report `fxaa_pixels == 0`.
    pub fn fxaa_supported(&self) -> bool {
        self.fxaa.is_some()
    }

    /// Pixels processed by the FXAA pass in the last prepared frame. `0` when
    /// FXAA was disabled, the frame target format is unsupported, or the frame
    /// failed before encoding.
    pub fn fxaa_pixels(&self) -> usize {
        self.fxaa_pixels
    }

    /// Size of the offscreen LDR image used as the FXAA input. It follows the
    /// frame target through resize; used by tests and diagnostics.
    pub fn fxaa_target_size(&self) -> [u32; 2] {
        self.ldr.size()
    }

    /// Whether this renderer can run camera-only TAA.
    ///
    /// `false` means the frame-target format is not an 8-bit LDR format. Opt-in
    /// calls still return `Ok`; they ignore `FrameOptions::taa` and report
    /// `taa_pixels == 0`.
    pub fn taa_supported(&self) -> bool {
        self.taa.is_some()
    }

    /// Pixels processed by the `taa` node in the last prepared frame.
    pub fn taa_pixels(&self) -> usize {
        self.taa_pixels
    }

    /// Total TAA history resets since renderer construction (first frame,
    /// resize, camera cut, floating-origin change, explicit reset, scene
    /// identity change).
    pub fn taa_history_resets(&self) -> u64 {
        self.taa.as_ref().map_or(0, TaaRenderer::resets)
    }

    /// Size of the TAA history colour targets; `[0, 0]` when unsupported.
    pub fn taa_history_size(&self) -> [u32; 2] {
        self.taa.as_ref().map_or([0, 0], TaaRenderer::size)
    }

    /// Sub-pixel jitter used by the last TAA frame, in pixels.
    pub fn taa_jitter(&self) -> [f32; 2] {
        self.taa_jitter
    }

    /// Pixels covered by the `velocity` node in the last prepared frame. `0`
    /// when motion vectors are disabled or the graph excluded the node.
    pub fn motion_vectors_pixels(&self) -> usize {
        self.motion_vectors_pixels
    }

    /// Size of the per-object velocity target; `[0, 0]` when never allocated.
    pub fn motion_vectors_target_size(&self) -> [u32; 2] {
        self.velocity.size()
    }

    /// Instances encoded by the `particles` node in the last prepared frame.
    /// `0` when the pass is disabled, empty or the frame had no drawable
    /// particles.
    pub fn particles_drawn(&self) -> usize {
        self.particles_drawn
    }

    /// Particle texture uploads since renderer construction. The built-in soft
    /// disc counts as one; identical textures share a single upload.
    pub fn particle_texture_uploads(&self) -> u64 {
        self.particles.texture_uploads()
    }

    /// Number of GPU terrain meshes currently cached.
    pub fn terrain_cache_len(&self) -> usize {
        self.terrain.cache_len()
    }

    /// Number of terrain meshes generated since renderer creation.
    pub fn terrain_mesh_builds(&self) -> u64 {
        self.terrain.build_count()
    }

    /// Number of chunk draws selected for the last terrain frame.
    pub fn terrain_draw_count(&self) -> usize {
        self.terrain.draw_count()
    }

    /// Number of vegetation instances uploaded for the last terrain frame.
    /// `0` means no vegetation pass was encoded.
    pub fn terrain_vegetation_instances(&self) -> usize {
        self.terrain.vegetation_instances()
    }

    /// Whether the last prepared terrain frame will encode the vegetation pass.
    pub fn terrain_vegetation_active(&self) -> bool {
        self.terrain.vegetation_active()
    }

    /// Nearest-first vegetation instances that cast into the shared terrain CSM
    /// for the last prepared frame. `0` means no grass caster was drawn.
    pub fn terrain_vegetation_shadow_casters(&self) -> usize {
        self.terrain.vegetation_casters()
    }

    /// Number of near-field cell-cache rebuilds since renderer creation. A
    /// small camera move inside one cell leaves this unchanged.
    pub fn terrain_vegetation_cache_rebuilds(&self) -> u64 {
        self.terrain.vegetation_cache_rebuilds()
    }

    /// Number of near-field cells currently resident in the cache.
    pub fn terrain_vegetation_cache_cells(&self) -> usize {
        self.terrain.vegetation_cache_cells()
    }

    /// Frustum-culling and LOD counters for the last prepared vegetation list.
    ///
    /// `input` counts accepted tufts before the frustum test and the instance
    /// budget, `visible` is the uploaded instance count (equal to
    /// [`Self::terrain_vegetation_instances`]) and includes shadow-only tufts
    /// retained within `shadow_caster_distance` when culling is on, `culled`
    /// includes invalid transforms, tufts outside both the frustum and the
    /// caster distance, and the budget-truncated tail. `lod_counts[0..2]`
    /// splits visible tufts into the near and mid distance bands. All zero when
    /// no vegetation pass is prepared.
    pub fn terrain_vegetation_culling_stats(&self) -> CullingStats {
        self.terrain.vegetation_culling_stats()
    }

    /// Diagnostics for the opt-in GPU vegetation cull of the last frame.
    ///
    /// `requested` mirrors [`VegetationSettings::gpu_culling`], `supported` is
    /// the adapter's compute + indirect capability, `active` means the compute
    /// dispatch and indirect draw were actually encoded, and
    /// `fallback_reason` explains a requested-but-unavailable path. Counts are
    /// CPU-side; production never reads the GPU-written indirect arguments.
    pub fn terrain_vegetation_gpu_culling_stats(&self) -> VegetationGpuCullingStats {
        let mut stats = self.terrain.vegetation_gpu_culling_stats();
        let hiz = self.hiz.stats();
        stats.occlusion_requested = stats.occlusion_requested || hiz.vegetation_requested;
        stats.occlusion_active = hiz.vegetation_active;
        stats.occlusion_tested = hiz.vegetation_tested as usize;
        stats.occlusion_culled = hiz.vegetation_culled as usize;
        stats
    }

    /// Diagnostics for the opt-in Hi-Z occlusion path of the last prepared
    /// frame. `tested`/`culled` are filled by
    /// [`Self::read_hiz_occlusion_stats`] (probe only); production frames
    /// report zero there.
    pub fn hiz_occlusion_stats(&self) -> HiZOcclusionStats {
        self.hiz.stats()
    }

    /// Debug/acceptance helper: read the GPU-written Hi-Z counters (tested,
    /// culled, reserved, reserved) and update [`Self::hiz_occlusion_stats`].
    /// Like [`Self::read_offscreen_rgba`] this is not part of the render path.
    pub fn read_hiz_occlusion_stats(&mut self) -> Option<[u32; 4]> {
        self.hiz.read_stats(&self.device, &self.queue)
    }

    /// Debug/acceptance helper: read back the GPU-written indexed-indirect
    /// arguments and the compact visible prefix of the last GPU-culled
    /// vegetation frame. Returns `None` on the CPU path. Like
    /// [`Self::read_offscreen_rgba`] this is not part of the render path.
    pub fn read_terrain_vegetation_gpu_visible(
        &self,
    ) -> Option<(Vec<VegetationInstance>, [u32; 5])> {
        self.terrain
            .read_vegetation_gpu_visible(&self.device, &self.queue)
    }

    /// Frustum-culling counters for the last prepared PBR instance list.
    ///
    /// Culling is opt-in through [`PbrFrame::with_frustum_culling`], so the
    /// default frame reports `input == visible` and `culled == 0`. When enabled
    /// the counters are the CPU reference for both the CPU draw and the GPU
    /// compute cull. On the GPU path the CPU batch keeps every candidate for the
    /// shared CSM casters, so [`Self::pbr_gpu_culling_stats`] reports the GPU
    /// compact counts instead.
    pub fn pbr_culling_stats(&self) -> CullingStats {
        self.pbr.culling_stats()
    }

    /// Diagnostics for the opt-in GPU-driven PBR cull of the last frame.
    ///
    /// `requested` mirrors [`PbrFrame::gpu_culling`], `supported` is the
    /// adapter's compute + indirect capability, `active` means the compute
    /// dispatches and indirect draws were actually encoded, and
    /// `fallback_reason` explains a requested-but-unavailable path (including
    /// the motion-vector CPU fallback). Counts are CPU-side; production never
    /// reads the GPU-written indirect arguments.
    pub fn pbr_gpu_culling_stats(&self) -> PbrGpuCullingStats {
        let mut stats = self.pbr.gpu_culling_stats();
        let hiz = self.hiz.stats();
        stats.occlusion_active = hiz.pbr_active;
        stats.occlusion_fallback_reason = if hiz.pbr_requested && !hiz.pbr_active {
            hiz.pbr_fallback_reason.or(stats.occlusion_fallback_reason)
        } else {
            None
        };
        stats.occlusion_tested = hiz.pbr_tested as usize;
        stats.occlusion_culled = hiz.pbr_culled as usize;
        stats.occlusion_reprojection = hiz.pbr_active && hiz.reprojection_active;
        stats
    }

    /// Debug/acceptance helper: read back the GPU-written per-batch
    /// indexed-indirect arguments and compact visible prefixes of the last
    /// GPU-culled PBR frame. Returns `None` on the CPU path. Like
    /// [`Self::read_offscreen_rgba`] this is not part of the render path.
    pub fn read_pbr_gpu_visible(&self) -> Option<PbrGpuVisible> {
        self.pbr.read_gpu_visible(&self.device, &self.queue)
    }

    /// Frustum-culling counters for the ship instance batch of the last frame.
    ///
    /// Ships use the legacy `CameraView`/space-scene space, which matches the
    /// `view_proj` used for the test. Frames driven by an explicit
    /// `CameraFrame` skip ship culling (the batch stays in world space), so
    /// their counters report `input == visible`.
    pub fn ship_culling_stats(&self) -> CullingStats {
        self.ship_culling
    }

    /// Whether the last prepared terrain frame will encode the water pass.
    /// Disabled/inert water, empty terrain frames and frames without terrain
    /// report `false` and open no pass.
    pub fn terrain_water_active(&self) -> bool {
        self.terrain.water_active()
    }

    /// Vertices uploaded for the last prepared water grid; `0` when inactive.
    pub fn terrain_water_vertices(&self) -> usize {
        self.terrain.water_vertices()
    }

    /// Triangle indices in the last prepared water grid; `0` when inactive.
    pub fn terrain_water_indices(&self) -> u32 {
        self.terrain.water_indices()
    }

    /// Quads per side of the last prepared water grid; `0` when inactive.
    pub fn terrain_water_grid_quads(&self) -> u32 {
        self.terrain.water_grid_quads()
    }

    /// Whether the last prepared water frame resolved scene colour for SSR.
    pub fn terrain_water_scene_resolve_active(&self) -> bool {
        self.terrain.water_scene_resolve_active()
    }

    /// Size of the resolved scene-colour target in pixels; `[0, 0]` before the
    /// first SSR-capable water frame.
    pub fn terrain_water_scene_resolve_size(&self) -> [u32; 2] {
        self.terrain.water_scene_resolve_size()
    }

    /// Number of GPU terrain albedo texture arrays uploaded since renderer
    /// creation. Reusing the same [`crate::TerrainTextures::id`] does not
    /// increase this counter.
    pub fn terrain_texture_uploads(&self) -> u64 {
        self.terrain.texture_uploads()
    }

    /// Cached terrain texture id. Survives untextured frames; the GPU array is
    /// dropped only when a different id replaces it.
    pub fn terrain_texture_id(&self) -> Option<u64> {
        self.terrain.active_texture_id()
    }

    /// Whether the last prepared terrain frame used the textured shader path.
    pub fn terrain_textures_bound(&self) -> bool {
        self.terrain.textures_bound()
    }

    /// Number of GPU terrain normal-map arrays uploaded since renderer
    /// creation. Reusing the same [`crate::TerrainNormalMaps::id`] does not
    /// increase this counter.
    pub fn terrain_normal_map_uploads(&self) -> u64 {
        self.terrain.normal_map_uploads()
    }

    /// Cached terrain normal-map id. Survives frames without detail normals;
    /// the GPU array is dropped only when a different id replaces it.
    pub fn terrain_normal_map_id(&self) -> Option<u64> {
        self.terrain.active_normal_map_id()
    }

    /// Whether the last prepared terrain frame sampled detail normal maps.
    pub fn terrain_normal_maps_bound(&self) -> bool {
        self.terrain.normal_maps_bound()
    }

    /// Active cascades for the last prepared terrain frame; `0` when terrain
    /// self-shadows are off, empty, or invalid.
    pub fn terrain_shadow_cascades(&self) -> u32 {
        self.terrain.shadow_cascades()
    }

    /// Whether the full terrain shadow map has been allocated. Default terrain
    /// frames never allocate it.
    pub fn terrain_shadow_map_allocated(&self) -> bool {
        self.terrain.shadow_map_allocated()
    }

    /// Number of full terrain shadow-map allocations since renderer creation.
    pub fn terrain_shadow_map_allocations(&self) -> u64 {
        self.terrain.shadow_map_allocations()
    }

    /// Whether the last frame used one shared CSM for PBR, terrain and
    /// vegetation. True only for a `ViewDescription.custom_frame` scene with a
    /// non-empty matching terrain frame and PBR shadows enabled.
    pub fn shared_shadow_active(&self) -> bool {
        self.shared_shadow_active
    }

    /// Whether the single shared map has been allocated. The PBR map is created
    /// with the renderer, so this becomes true on the first shared frame and
    /// never allocates a second map.
    pub fn shared_shadow_map_allocated(&self) -> bool {
        self.shared_shadow_used
    }

    /// Number of shared shadow-map allocations. A shared scene reports exactly
    /// `1`; a renderer that never used the shared mode reports `0`.
    pub fn shared_shadow_map_allocations(&self) -> u64 {
        if self.shared_shadow_used {
            self.shadow.allocations()
        } else {
            0
        }
    }

    /// Active cascades in the shared PBR/terrain/vegetation map for the last
    /// frame; `0` when the shared mode is inactive.
    pub fn shared_shadow_cascade_count(&self) -> u32 {
        if self.shared_shadow_active {
            self.shadow.settings().cascade_count
        } else {
            0
        }
    }

    /// Casters drawn into the shared map in `SHARED_CASTER_ORDER`
    /// (`[pbr, terrain, vegetation]`) for the last frame.
    pub fn shared_shadow_casters(&self) -> [usize; 3] {
        self.shared_shadow_casters
    }

    /// PBR cube/sphere casters drawn first into the shared map.
    pub fn shared_shadow_pbr_casters(&self) -> usize {
        self.shared_shadow_casters[0]
    }

    /// Terrain chunk casters drawn after PBR casters into the shared map.
    pub fn shared_shadow_terrain_casters(&self) -> usize {
        self.shared_shadow_casters[1]
    }

    /// Alpha-tested vegetation card casters drawn last into the shared map.
    pub fn shared_shadow_vegetation_casters(&self) -> usize {
        self.shared_shadow_casters[2]
    }

    /// Skinned casters appended after PBR, terrain and vegetation. Zero when
    /// the frame had no skinned content, shadows were disabled or the shared
    /// CSM was inactive.
    pub fn shared_shadow_skinned_casters(&self) -> usize {
        self.shared_shadow_skinned_casters
    }

    /// Per-cascade/per-family caster culling counters for the last shared CSM
    /// frame. All zero when the shared mode is inactive.
    ///
    /// The existing [`Self::shared_shadow_casters`] diagnostics stay unchanged:
    /// they still report how many casters each family owned before per-cascade
    /// selection. This value reports how many were tested and encoded in every
    /// cascade.
    pub fn shared_shadow_culling_stats(&self) -> SharedShadowCullingStats {
        self.shared_shadow_culling
    }

    /// Whether the last prepared frame selected the outdoor atmosphere sky/fog.
    /// True when the terrain frame supplied atmosphere settings or the renderer
    /// was created with [`SkyMode::Atmosphere`]. The default [`SkyMode::Space`]
    /// with no terrain atmosphere reports `false` and keeps the space sky.
    pub fn terrain_atmosphere_active(&self) -> bool {
        self.atmosphere.active()
    }

    /// Number of IBL bakes uploaded for the terrain PBR path since renderer
    /// creation. A stable `IblSettings` value uploads once.
    pub fn terrain_ibl_uploads(&self) -> u64 {
        self.terrain.ibl_uploads()
    }

    /// Whether group 3 currently binds an enabled terrain IBL bake.
    pub fn terrain_ibl_active(&self) -> bool {
        self.terrain.ibl_active()
    }

    /// Drop cached terrain meshes and remembered LODs. Call this after
    /// replacing the heightmap or terrain configuration.
    pub fn clear_terrain_cache(&mut self) {
        self.terrain.clear_cache();
    }

    /// Encode the one shared depth map: for each cascade, clear once, then draw
    /// PBR meshes, terrain chunks and alpha-tested vegetation cards in that
    /// order with the same light matrix. Called inside the `terrain` graph node
    /// before the terrain colour pass, which is the first reader of the map.
    fn encode_shared_shadow(&self, encoder: &mut wgpu::CommandEncoder, csm: &CsmFrame) {
        self.shadow.encode_caster_passes(
            encoder,
            csm.cascade_count,
            "oncraft-shared-shadow",
            |pass, cascade| {
                self.pbr
                    .encode_shadow_cascade_into(pass, self.shadow.pipeline(), cascade);
                self.terrain
                    .encode_shared_casters_into(pass, cascade, &self.shadow);
                // Appended after the three base families so the documented
                // caster order is preserved; a frame without active skinned
                // shadows is a no-op here.
                self.skinning.encode_shadow_into(pass, cascade);
                // Imported static/dynamic scene draws cast last. Blend draws
                // are excluded by the encoder; without active model casters
                // this is a no-op.
                self.model_scene.encode_shadow_into(pass, cascade);
            },
        );
    }

    /// Общий путь исполнения кадра без opt-in частиц. Сохраняет прежние
    /// подписи и план; частицы передаются через
    /// [`Self::render_frame_with_particles`].
    #[allow(clippy::too_many_arguments)]
    fn render_frame(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        terrain: Option<&TerrainFrame<'_>>,
        hdr: Option<HdrPostSettings>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles(
            frame,
            view,
            presentation,
            pbr,
            terrain,
            None,
            hdr,
            options,
        )
    }

    /// Общий путь исполнения кадра. `hdr = None` — существующий sRGB-путь
    /// без post-обработки; `Some(settings)` выбирает HDR-граф, HDR-цель и
    /// post-цепочку SSAO → bloom → tonemap. `options.fxaa` only selects the
    /// extra `fxaa` node; `options.particles` and a non-empty
    /// [`ParticleFrame`] add the `particles` node. [`FrameOptions::default`]
    /// keeps the old plan.
    #[allow(clippy::too_many_arguments)]
    fn render_frame_with_particles(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        terrain: Option<&TerrainFrame<'_>>,
        particles: Option<&ParticleFrame>,
        hdr: Option<HdrPostSettings>,
        options: FrameOptions,
    ) -> Result<FrameTimings, RenderError> {
        self.render_frame_with_particles_and_skinned(
            frame,
            view,
            presentation,
            pbr,
            terrain,
            particles,
            hdr,
            options,
            None,
            None,
        )
    }

    /// Общий путь исполнения кадра с opt-in скиннингом. `skinned = None`
    /// сохраняет прежний план и картинку. `overlay = None` не добавляет ни
    /// одного прохода и не меняет картинку.
    #[allow(clippy::too_many_arguments)]
    fn render_frame_with_particles_and_skinned(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
        pbr: Option<&PbrFrame>,
        terrain: Option<&TerrainFrame<'_>>,
        particles: Option<&ParticleFrame>,
        hdr: Option<HdrPostSettings>,
        options: FrameOptions,
        skinned: Option<&SkinnedFrame>,
        overlay: Option<OverlayCallback<'_>>,
    ) -> Result<FrameTimings, RenderError> {
        self.lifecycle.next_frame()?;
        self.fxaa_pixels = 0;
        self.particles_drawn = 0;
        self.taa_pixels = 0;
        self.motion_vectors_pixels = 0;
        let started = Instant::now();

        if view.render_size != self.lifecycle.size() {
            self.resize(view.render_size[0], view.render_size[1])?;
        }

        // A custom frame opts the whole frame into one camera-relative camera:
        // scene, sky, PBR, CSM, terrain validation, SSAO and post all read the
        // same values. Without it the existing `CameraView` path is used
        // exactly as before, unless the frame opted into a floating origin /
        // metric space unit. In that case the space scene is made camera-
        // relative as well.
        let custom_frame = view.custom_frame.as_ref();
        if let Some(frame) = custom_frame {
            frame
                .validate()
                .map_err(|error| RenderError::Validation(error.to_string()))?;
        }
        let space_scene = view.space_scene();
        let view_proj = match custom_frame {
            Some(frame) => frame.view_proj,
            None => match &space_scene {
                Some(scene) => scene.view_projection(&view.current),
                None => scene::view_projection(&view.current),
            },
        };
        let (camera_eye, camera_forward, camera_near, camera_far, camera_aspect) =
            match custom_frame {
                Some(frame) => (
                    frame.render_eye(),
                    frame.forward,
                    frame.near,
                    frame.far,
                    frame.aspect,
                ),
                None => match &space_scene {
                    Some(scene) => {
                        let aspect = if view.current.view_height > 0.0
                            && view.current.view_height.is_finite()
                        {
                            (view.current.view_width / view.current.view_height).max(0.1)
                        } else {
                            16.0 / 9.0
                        };
                        (
                            scene.eye_point(&view.current),
                            scene.forward(&view.current),
                            scene.near(),
                            scene.far(),
                            aspect,
                        )
                    }
                    None => {
                        let eye = view.current.eye();
                        let forward = (view.current.target() - eye).normalize_or_zero();
                        let aspect = if view.current.view_height > 0.0 {
                            (view.current.view_width / view.current.view_height).max(0.1)
                        } else {
                            16.0 / 9.0
                        };
                        (eye, forward, CAMERA_NEAR, CAMERA_FAR, aspect)
                    }
                },
            };
        // The billboard expansion needs the same perspective scale the depth
        // buffer was rendered with. A custom frame carries its own FOV; the
        // default space/scene path uses the client-core constant.
        let camera_fov_y = custom_frame
            .map(|frame| frame.fov_y_radians)
            .unwrap_or(CAMERA_FOV_Y);
        // Orthographic frames are opt-in through `CameraFrame`; every legacy
        // space/scene/terrain path stays perspective.
        let camera_is_ortho = custom_frame.is_some_and(|frame| frame.is_orthographic());
        let camera_ortho_half_height = if camera_is_ortho {
            custom_frame.and_then(|frame| frame.ortho_half_height)
        } else {
            None
        };
        let fxaa_active = options.fxaa && self.fxaa.is_some();
        // Camera-only TAA: pick this frame's Halton jitter and resolve state
        // before any 3D uniform is written. `render_view_proj` is the only
        // matrix the 3D passes see; `view_proj` stays unjittered for validation
        // and CPU-visible overlay geometry.
        let relative_view_proj =
            taa_relative_view_proj(view_proj, camera_eye, custom_frame.is_some());
        // Camera-relative custom frames keep the world eye on `frame.eye`;
        // `camera_eye` is the render-space origin used by PBR/CSM. Reprojection
        // needs the world/render-unit eye to move history between frames.
        let taa_eye = custom_frame.map(|frame| frame.eye).unwrap_or(camera_eye);
        let mut render_view_proj = view_proj;
        let mut previous_render_view_proj = view_proj;
        let mut taa_active = false;
        if options.taa && self.taa.is_some() {
            let scene_key = u64::from(custom_frame.is_some())
                | (u64::from(terrain.is_some()) << 1)
                | (u64::from(pbr.is_some()) << 2)
                | (u64::from(hdr.is_some()) << 3)
                | (u64::from(fxaa_active) << 4)
                | (u64::from(options.motion_vectors) << 5);
            let input = TaaFrameInput {
                view_proj,
                relative_view_proj,
                eye: taa_eye,
                forward: camera_forward,
                near: camera_near,
                far: camera_far,
                fov_y: camera_fov_y,
                render_origin: [
                    view.render_origin.x,
                    view.render_origin.y,
                    view.render_origin.z,
                ],
                size: self.lifecycle.size(),
                format: self.color_format,
                scene_key,
                history_reset: view.history_reset,
                motion_vectors: options.motion_vectors,
            };
            if let Some(taa) = self.taa.as_mut() {
                if let Some(taa_frame) = taa.begin_frame(&self.queue, input) {
                    render_view_proj = taa_frame.view_proj;
                    previous_render_view_proj = taa_frame.prev_view_proj;
                    self.taa_jitter = taa_frame.jitter_px;
                    taa_active = true;
                }
            }
        }
        // Свет идёт от звезды системы: у каждой планеты свой терминатор.
        // Позиция берётся из кадра целиком (`star_position` считается до
        // отсечения), а не из видимых тел: сама звезда часто за кадром.
        // Без звезды — далёкая точка вдоль условного направления, чтобы
        // поведение осталось прежним.
        let sun_world = match &space_scene {
            Some(scene) => scene.sun_point(frame.star_position),
            None => frame
                .star_position
                .map(|(x, y)| world_from_map(x, y))
                .unwrap_or_else(|| Vec3::from(cloud::SUN_DIRECTION).normalize() * 10_000.0),
        };
        let scene_uniform = SceneUniform {
            view_proj: render_view_proj.to_cols_array_2d(),
            sun_position: [sun_world.x, sun_world.y, sun_world.z, 1.0],
        };
        self.queue.write_buffer(
            &self.resources.scene_uniform,
            0,
            bytemuck::bytes_of(&scene_uniform),
        );
        let sky_uniform = sky::sky_uniform_with_eye(
            &sky::DEFAULT_PROFILE,
            camera_eye,
            render_view_proj.inverse(),
            view.elapsed_seconds,
        );
        self.queue.write_buffer(
            &self.resources.sky_uniform,
            0,
            bytemuck::bytes_of(&sky_uniform),
        );
        let star_eye = camera_eye;
        self.queue.write_buffer(
            &self.resources.star_uniform,
            0,
            bytemuck::bytes_of(&StarUniform {
                camera: [star_eye.x, star_eye.y, star_eye.z, 0.0],
            }),
        );

        let pack_body = |body: &oncraft_client_core::PreparedBody| match &space_scene {
            Some(scene) => body_batch::pack_body_in_space(body, scene),
            None => body_batch::pack_body(body),
        };
        let mut instances = match &space_scene {
            Some(scene) => instance_batch::pack_ships_in_space(&frame.visible, scene),
            None => instance_batch::pack_ships(&frame.visible),
        };
        // Ships are packed in the same space as `view_proj`, so a plain CPU
        // frustum test is exact. A custom `CameraFrame` path leaves ships in
        // world space (there is no space scene), so culling is skipped there
        // instead of misplacing the batch.
        if custom_frame.is_none() {
            let frustum = Frustum::from_view_proj(view_proj);
            let culled = instance_batch::cull_ship_instances(&instances, Some(&frustum));
            self.ship_culling = culled.stats;
            instances = culled.instances;
        } else {
            self.ship_culling = CullingStats {
                input: instances.len(),
                visible: instances.len(),
                ..CullingStats::default()
            };
        }
        self.ensure_ship_capacity(instances.len());
        if !instances.is_empty() {
            self.queue.write_buffer(
                &self.resources.ship_instances.buffer,
                0,
                instance_batch::as_bytes(&instances),
            );
        }

        let earth_available = self.resources.earth.is_some();
        let fallback_bodies: Vec<_> = frame
            .bodies
            .iter()
            .filter(|body| {
                body.kind != BodyKind::JumpPoint
                    && body.kind != BodyKind::Star
                    && !(earth_available && body.model_id == "habitable")
            })
            .map(pack_body)
            .collect();
        let earth_bodies: Vec<_> = frame
            .bodies
            .iter()
            .filter(|body| earth_available && body.model_id == "habitable")
            .map(pack_body)
            .collect();
        let jump_bodies: Vec<_> = frame
            .bodies
            .iter()
            .filter(|body| body.kind == BodyKind::JumpPoint)
            .map(pack_body)
            .collect();
        // Кольца планет: пока только Сатурн (`modelId = "saturn"`).
        // Внешний радиус кольца — 2R планеты, внутренний — 1.1R.
        let ring_bodies: Vec<_> = frame
            .bodies
            .iter()
            .filter(|body| body.model_id == "saturn")
            .map(|body| {
                let mut instance = pack_body(body);
                instance.radius *= 2.0;
                instance
            })
            .collect();
        // Звезда системы: эмиссивное ядро плюс аддитивный ореол.
        let star_bodies: Vec<_> = frame
            .bodies
            .iter()
            .filter(|body| body.kind == BodyKind::Star)
            .map(pack_body)
            .collect();
        // Круги орбит: у планеты центр — звезда, у луны — её планета.
        let star_center = star_bodies.first().map(|star| star.center);
        let body_centers: BTreeMap<&str, [f32; 3]> = frame
            .bodies
            .iter()
            .map(|body| (body.id.as_str(), pack_body(body).center))
            .collect();
        let mut orbit_instances = Vec::new();
        for body in &frame.bodies {
            let Some(orbit_radius) = body.orbit_radius else {
                continue;
            };
            // Снапшот присылает точный центр: у барицентрической пары
            // (Плутон-Харон) он лежит вне планеты и не совпадает ни со
            // звездой, ни с позицией родителя.
            let center = match body.orbit_center {
                Some((x, y)) => {
                    let point = match &space_scene {
                        Some(scene) => scene.relative_from_map(x, y, 0.0),
                        None => world_from_map(x, y),
                    };
                    Some([point.x, point.y, point.z])
                }
                None => match &body.orbit_parent_id {
                    Some(parent) => body_centers.get(parent.as_str()).copied(),
                    None => star_center,
                },
            };
            let Some(center) = center else {
                continue;
            };
            let mut instance = pack_body(body);
            instance.center = center;
            let (scale, min_radius) = match &space_scene {
                Some(scene) => (
                    scene.world_units_per_map_unit(),
                    0.1 * scene.scale_from_legacy() as f32,
                ),
                None => (f64::from(MAP_TO_WORLD), 0.1),
            };
            instance.radius = ((f64::from(orbit_radius) * scale) as f32).max(min_radius);
            // Луны рисуются бледнее планетных орбит.
            instance.color[3] = if body.kind == BodyKind::Moon {
                0.16
            } else {
                0.26
            };
            orbit_instances.push(instance);
        }
        self.ensure_body_capacity(fallback_bodies.len());
        self.ensure_earth_capacity(earth_bodies.len());
        self.ensure_jump_capacity(jump_bodies.len());
        self.ensure_ring_capacity(ring_bodies.len());
        self.ensure_star_capacity(star_bodies.len());
        self.ensure_orbit_capacity(orbit_instances.len());
        if !ring_bodies.is_empty() {
            self.queue.write_buffer(
                &self.resources.planet_ring_instances.buffer,
                0,
                body_batch::as_bytes(&ring_bodies),
            );
        }
        if !star_bodies.is_empty() {
            self.queue.write_buffer(
                &self.resources.star_instances.buffer,
                0,
                body_batch::as_bytes(&star_bodies),
            );
        }
        if !orbit_instances.is_empty() {
            self.queue.write_buffer(
                &self.resources.orbit_instances.buffer,
                0,
                body_batch::as_bytes(&orbit_instances),
            );
        }
        if !fallback_bodies.is_empty() {
            self.queue.write_buffer(
                &self.resources.body_instances.buffer,
                0,
                body_batch::as_bytes(&fallback_bodies),
            );
        }
        if !earth_bodies.is_empty() {
            self.queue.write_buffer(
                &self.resources.earth_instances.buffer,
                0,
                body_batch::as_bytes(&earth_bodies),
            );
        }
        // Облака — у каждой планеты с атмосферой: свой профиль (Земля или
        // газовый гигант), свой uniform. Бюджет `MAX_CLOUD_BODIES` ограничен,
        // поэтому берём ближайшие тела, а рисуем дальние первыми: ближние
        // композитятся поверх. Uniform пишется до submit.
        //
        // Слой выбирается по радиусу диска на экране: вблизи — объёмный
        // raymarch, издалека — 2D-погодная карта, в зоне 90..140 px оба
        // смешиваются. Так мелкий диск не рябит высокочастотным шумом.
        let eye = camera_eye;
        let viewport_height = self.lifecycle.size()[1] as f32;
        let mut cloud_bodies: Vec<(body_batch::BodyInstance, cloud::CloudProfile, f32)> = frame
            .bodies
            .iter()
            .filter(|body| body.kind == BodyKind::Planet)
            .filter(|body| body.model_id != "habitable" || earth_available)
            .filter_map(|body| {
                cloud::CloudProfile::for_model(&body.model_id).map(|profile| {
                    let instance = pack_body(body);
                    let radius_px = cloud::projected_radius_px(
                        render_view_proj,
                        Vec3::from(instance.center),
                        instance.radius,
                        viewport_height,
                    );
                    (instance, profile, radius_px)
                })
            })
            .collect();
        cloud_bodies.sort_by(|left, right| {
            let left_distance = (Vec3::from(left.0.center) - eye).length_squared();
            let right_distance = (Vec3::from(right.0.center) - eye).length_squared();
            left_distance.total_cmp(&right_distance)
        });
        cloud_bodies.truncate(cloud::MAX_CLOUD_BODIES);
        cloud_bodies.reverse();
        let mut volumetric_count = 0;
        let mut flat_count = 0;
        for (body, profile, radius_px) in &cloud_bodies {
            let (volumetric, flat) = cloud::cloud_layer_weights(*radius_px);
            // Облака освещены тем же светилом: направление — от центра
            // планеты к звезде, а не глобальная константа. У planets по
            // разные стороны от солнца разные терминаторы.
            let sun_direction = sun_world - Vec3::from(body.center);
            if volumetric > 0.001 {
                let uniform = cloud::cloud_uniform(
                    view_proj,
                    Vec3::from(body.center),
                    body.radius,
                    eye,
                    sun_direction,
                    view.elapsed_seconds,
                    profile,
                    volumetric,
                );
                self.resources
                    .cloud
                    .update(&self.queue, volumetric_count, &uniform);
                volumetric_count += 1;
            }
            if flat > 0.001 {
                let uniform = cloud2d::cloud2d_uniform(
                    Vec3::from(body.center),
                    body.radius,
                    profile,
                    view.elapsed_seconds,
                    flat,
                    sun_direction,
                    *radius_px,
                );
                self.resources
                    .cloud2d
                    .update(&self.queue, flat_count, &uniform);
                flat_count += 1;
            }
        }
        if !jump_bodies.is_empty() {
            self.queue.write_buffer(
                &self.resources.jump_instances.buffer,
                0,
                body_batch::as_bytes(&jump_bodies),
            );
        }

        let surface_frame = self.acquire_surface_texture()?;
        let color_view = match (&surface_frame, &self.target) {
            (Some(surface_texture), _) => surface_texture
                .texture
                .create_view(&wgpu::TextureViewDescriptor::default()),
            (None, RenderTarget::Offscreen { texture, .. }) => {
                texture.create_view(&wgpu::TextureViewDescriptor::default())
            }
            (None, RenderTarget::Surface { .. }) => {
                return Err(RenderError::CreateSurface(
                    "surface frame was not acquired".to_string(),
                ));
            }
        };

        // В HDR-режиме 3D-проходы пишут в offscreen `Rgba16Float`, затем SSAO
        // и bloom добавляются до tonemap, а tonemap переносит результат в
        // `frame-color`. Оверлей всегда остаётся на финальной цели и поэтому
        // не тонизируется.
        //
        // Opt-in FXAA/TAA need an LDR image they can sample without reading the
        // attachment they write. In the sRGB path the 3D passes write the
        // renderer-owned `ldr-color`; in the HDR path `tonemap` writes it.
        // The `taa`/`fxaa` nodes then read it and write `frame-color` (or TAA
        // writes its history target for FXAA). With both disabled both branches
        // keep the previous targets.
        let hdr_settings = hdr;
        let needs_ldr = fxaa_active || taa_active;
        let scene_color_view: &wgpu::TextureView = if hdr_settings.is_some() {
            self.hdr.view()
        } else if needs_ldr {
            self.ldr.view()
        } else {
            &color_view
        };
        // Opt-in water SSR resolves this already-shaded colour into a sampled
        // texture before the water pass. Only targets that advertise COPY_SRC
        // are eligible; a surface without it keeps the sky-reflection fallback.
        let scene_color_source: Option<WaterSceneColor<'_>> = if hdr_settings.is_some() {
            let texture = self.hdr.texture();
            Some(WaterSceneColor {
                texture,
                format: texture.format(),
                width: texture.width(),
                height: texture.height(),
            })
        } else if needs_ldr {
            let texture = self.ldr.texture();
            Some(WaterSceneColor {
                texture,
                format: self.ldr.format(),
                width: texture.width(),
                height: texture.height(),
            })
        } else {
            let candidate = match (&surface_frame, &self.target) {
                (Some(surface_texture), _) => Some(&surface_texture.texture),
                (None, RenderTarget::Offscreen { texture }) => Some(texture),
                (None, RenderTarget::Surface { .. }) => None,
            };
            candidate
                .filter(|texture| texture.usage().contains(wgpu::TextureUsages::COPY_SRC))
                .map(|texture| WaterSceneColor {
                    texture,
                    format: texture.format(),
                    width: texture.width(),
                    height: texture.height(),
                })
        };
        if let Some(settings) = hdr_settings {
            self.tonemap
                .prepare(&self.queue, TonemapSettings::new(settings.exposure));
            // SSAO reconstructs view-space positions from depth. Terrain
            // writes the depth buffer with its own camera-relative projection,
            // so when a terrain frame is present its projection is the one that
            // matches those depth values. Without terrain, recover the scene
            // projection from the rigid view matrix. TAA jitters all 3D depth,
            // so the reconstruction uses the same jittered matrix.
            let projection = terrain
                .map(|_| render_view_proj)
                .or_else(|| custom_frame.map(|_| render_view_proj))
                .or_else(|| {
                    space_scene
                        .as_ref()
                        .map(|scene| render_view_proj * scene.view(&view.current).inverse())
                })
                .unwrap_or_else(|| render_view_proj * view.current.view().inverse());
            self.ssao.prepare(
                &self.queue,
                settings.ssao,
                projection,
                projection.inverse(),
                self.lifecycle.size(),
                camera_is_ortho,
            );
            self.bloom.prepare(&self.queue, settings.bloom);
        }
        if fxaa_active {
            if let Some(fxaa) = self.fxaa.as_ref() {
                fxaa.prepare(&self.queue, self.lifecycle.size());
            }
        }

        // CPU-подготовка оверлея и фона остаётся до кодирования: все
        // `queue.write_*` в любом случае попадают в submit раньше
        // командного буфера, а графу нужен готовый `overlay.has_vertices`.
        let mut overlay_frame = overlay::build_body_labels_in_space(
            &frame.bodies,
            &view.current,
            space_scene.as_ref(),
            self.lifecycle.size(),
            self.overlay.atlas(),
        );
        if let Some(model) = presentation {
            overlay_frame.append(overlay::build_overlay(
                model,
                self.hud_size(),
                self.overlay.atlas(),
            ));
        }
        if let Some(selection) = &self.extra_overlay {
            overlay_frame.append(selection.clone());
        }
        self.background.prepare(
            &self.queue,
            self.lifecycle.size(),
            presentation.is_some_and(|model| model.screen == oncraft_client_core::Screen::Facility),
        );
        let overlay_empty = overlay_frame.vertices.is_empty()
            && overlay_frame.solid.is_empty()
            && overlay_frame.images.is_empty();
        if overlay_empty {
            self.overlay.clear();
        } else {
            self.overlay.prepare(
                &self.device,
                &self.queue,
                &overlay_frame.vertices,
                &overlay_frame.solid,
                &overlay_frame.images,
            );
        }

        // A custom frame with a matching, non-empty terrain frame opts into one
        // shared CSM: PBR cubes/spheres, terrain chunks and vegetation cards
        // all draw into and sample the single PBR map. A model-scene frame
        // with opaque/masked imported draws opts into the same map even without
        // terrain, because the imported world is its only shadow source.
        // Without a custom frame, with no casters at all or with PBR shadows
        // disabled the existing separate paths stay in charge.
        let model_scene_casters = self.model_scene.has_shadow_casters();
        let pbr_shadows_enabled = pbr.is_none_or(|frame| frame.shadows);
        let shared_shadows = custom_frame.is_some()
            && (terrain.is_some_and(|frame| !frame.is_empty()) || model_scene_casters)
            && pbr_shadows_enabled;

        // A custom frame owns every camera in the frame. Validate the terrain
        // matrix before preparing any shadow state so a mismatch is rejected
        // without touching the map.
        if let (Some(frame), Some(terrain_frame)) = (custom_frame, terrain) {
            let expected_origin = [
                f64::from(frame.eye.x),
                f64::from(frame.eye.y),
                f64::from(frame.eye.z),
            ];
            if terrain_frame.view_proj != frame.view_proj
                || terrain_frame.camera_origin != expected_origin
            {
                return Err(RenderError::Validation(
                    "terrain frame camera does not match the view custom camera frame".to_string(),
                ));
            }
        }

        // PBR-данные готовятся до кодирования: uniform и инстансы уходят в
        // очередь до submit, а узел графа только открывает pass. Пустой
        // `PbrFrame` очищает счётчики и не трогает ни цвет, ни глубину.
        // CSM считается для непустого кадра с включёнными тенями; иначе узел
        // `shadow` не откроет ни одного pass-а. В shared-режиме каскады
        // считаются один раз из `CameraFrame` и используются PBR, terrain,
        // растительностью, скиненными и импортированными моделями. Ветка
        // `else` сохраняет прежний путь PBR и добавляет model-scene кадры без
        // PBR/terrain, которым нужен общий CSM.
        let mut csm_frame: Option<CsmFrame> = None;
        let mut shared_csm: Option<CsmFrame> = None;
        if shared_shadows {
            let light = pbr
                .map(|frame| frame.light)
                .or_else(|| terrain.map(|frame| frame.light))
                .unwrap_or_default();
            shared_csm = Some(self.shadow.prepare(
                &self.queue,
                CsmCamera {
                    eye: camera_eye,
                    forward: camera_forward,
                    light_direction: light.unit_direction(),
                    aspect: camera_aspect,
                    near: camera_near,
                    far: camera_far,
                },
            ));
        } else {
            let pbr_wants_csm = pbr.is_some_and(|frame| !frame.is_empty() && frame.shadows);
            let model_wants_csm = model_scene_casters && pbr_shadows_enabled;
            if pbr_wants_csm || model_wants_csm {
                // Custom frames are camera-relative: PBR instances are
                // pre-translated with `CameraFrame::render_model` and the CSM
                // eye is the render origin. The default path keeps the world
                // eye and the client-core near/far range.
                let light = pbr.map(|frame| frame.light).unwrap_or_default();
                csm_frame = Some(self.shadow.prepare(
                    &self.queue,
                    CsmCamera {
                        eye: camera_eye,
                        forward: camera_forward,
                        light_direction: light.unit_direction(),
                        aspect: camera_aspect,
                        near: camera_near,
                        far: camera_far,
                    },
                ));
            }
        }
        // The Hi-Z pyramid is prepared before the PBR and vegetation culls: it
        // needs the depth view and the camera that produced the previous
        // frame's depth. The build dispatch is encoded at the very start of
        // the command buffer, before any pass clears the depth target. Both
        // GPU culls share the pyramid but keep independent opt-in flags and
        // counters; the CPU paths never ask for a pyramid.
        let vegetation_hiz = terrain
            .and_then(|frame| frame.vegetation)
            .map(|s| s.sanitized());
        let vegetation_hiz_requested = vegetation_hiz.is_some_and(|settings| {
            settings.enabled
                && settings.gpu_culling
                && settings.occlusion_culling
                && self.adapter.capabilities.indirect_drawing
        });
        // The depth target belongs to the terrain frame's camera (or to the
        // shared render camera when no terrain was supplied). TAA jitter is
        // part of the render matrix but not of the stability gate.
        let hiz_view_proj = terrain.map_or(view_proj, |frame| frame.view_proj);
        let hiz_render_view_proj = if taa_active {
            render_view_proj
        } else {
            hiz_view_proj
        };
        let pbr_hiz_requested = pbr
            .is_some_and(|frame| frame.gpu_culling && frame.occlusion_culling)
            && self.pbr.gpu_supported()
            && !options.motion_vectors;
        let pbr_family = match (pbr_hiz_requested, pbr) {
            (true, Some(frame)) => HiZFamily {
                requested: true,
                depth_bias: frame.occlusion_depth_bias,
                reproject: frame.occlusion_reprojection,
            },
            _ => HiZFamily::disabled(),
        };
        self.hiz.prepare(
            &self.device,
            &self.queue,
            &self.depth.view,
            self.lifecycle.size(),
            &HiZFrameRequest {
                vegetation: HiZFamily {
                    requested: vegetation_hiz_requested,
                    depth_bias: vegetation_hiz.map_or(DEFAULT_HIZ_DEPTH_BIAS, |settings| {
                        settings.occlusion_depth_bias
                    }),
                    reproject: vegetation_hiz
                        .is_some_and(|settings| settings.occlusion_reprojection),
                },
                pbr: pbr_family,
                view_proj: hiz_view_proj,
                render_view_proj: hiz_render_view_proj,
            },
        );
        if let Some(pbr_frame) = pbr {
            let pbr_csm = shared_csm.as_ref().or(csm_frame.as_ref());
            self.pbr.prepare(
                &self.device,
                &self.queue,
                render_view_proj,
                previous_render_view_proj,
                camera_eye,
                pbr_frame,
                pbr_csm,
                space_scene.as_ref(),
                options.motion_vectors,
                self.hiz.pbr_bind_group(),
            );
        } else {
            self.pbr.clear();
        }
        // The static imported scene reuses the main camera, depth and one
        // directional light. A camera-relative custom frame needs the world
        // authored scene translated by `-eye`; the model-scene uniform does
        // that for both static and dynamic imported draws.
        let model_light = pbr.map(|frame| frame.light).unwrap_or_default();
        let scene_translation = if self.model_scene.is_active() {
            custom_frame.map_or(Vec3::ZERO, |frame| -frame.eye)
        } else {
            Vec3::ZERO
        };
        self.model_scene.prepare(
            &self.queue,
            render_view_proj,
            camera_eye,
            &model_light,
            scene_translation,
            shared_csm.as_ref().or(csm_frame.as_ref()),
        );
        // Per-cascade PBR caster selection is a shared-CSM-only step. The
        // default PBR shadow path keeps drawing its full batches, so nothing
        // changes when no shared CSM is active.
        if let Some(csm) = shared_csm.as_ref() {
            self.pbr
                .prepare_cascade_casters(&self.device, &self.queue, csm);
        }

        // GPU skinning is fully additive: with no frame (or an empty one) the
        // prepared list is cleared and no pass is opened. The graph node is
        // only inserted when draws are actually present.
        //
        // Skinned draws join the shared CSM only when both the frame opted into
        // shadows and the same shared cascade frame PBR/terrain/vegetation use
        // is active. Otherwise `prepare_with_shadow` writes the original
        // unshadowed uniform and no caster is encoded.
        let skinned_active = skinned.is_some_and(|frame| !frame.is_empty());
        let skinned_shadows =
            shared_shadows && skinned.is_some_and(|frame| !frame.is_empty() && frame.shadows);
        let skinned_csm = if skinned_shadows {
            shared_csm.as_ref()
        } else {
            None
        };
        let skinned_options = SkinningFrameOptions {
            depth_prepass: options.depth_prepass,
            motion_vectors: options.motion_vectors,
        };
        if let Some(skinned_frame) = skinned {
            self.skinning
                .prepare_with_shadow_and_options(
                    &self.device,
                    &self.queue,
                    render_view_proj,
                    previous_render_view_proj,
                    camera_eye,
                    skinned_frame,
                    skinned_csm,
                    skinned_options,
                )
                .map_err(|error| RenderError::Validation(error.to_string()))?;
        } else {
            self.skinning
                .prepare_with_shadow_and_options(
                    &self.device,
                    &self.queue,
                    render_view_proj,
                    previous_render_view_proj,
                    camera_eye,
                    &SkinnedFrame::default(),
                    None,
                    skinned_options,
                )
                .map_err(|error| RenderError::Validation(error.to_string()))?;
        }

        // Renderer-wide outdoor sky fallback. The terrain frame keeps precedence
        // when it carries its own atmosphere settings; otherwise SkyMode picks
        // between the original space sky and the analytic atmosphere sky.
        let sky_mode_atmosphere = (self.sky_mode == SkyMode::Atmosphere).then(|| {
            let (origin, eye) = match custom_frame {
                Some(frame) => (frame.render_origin, frame.eye),
                None => (view.render_origin, camera_eye),
            };
            AtmosphereFrame::new(
                render_view_proj,
                [
                    origin.x + f64::from(eye.x),
                    origin.y + f64::from(eye.y),
                    origin.z + f64::from(eye.z),
                ],
                AtmosphereSettings::default(),
            )
        });

        // Terrain is prepared from the caller's camera-relative frame. An
        // empty frame clears its draw list and opens no pass; an absent frame
        // selects the unchanged default graph below.
        if let Some(terrain_frame) = terrain {
            self.terrain
                .prepare(
                    &self.device,
                    &self.queue,
                    terrain_frame,
                    view.elapsed_seconds,
                    &self.depth.view,
                    scene_color_source,
                    shared_shadows,
                    taa_active.then_some(render_view_proj),
                    self.hiz.vegetation_bind_group(),
                )
                .map_err(|error| RenderError::Validation(error.to_string()))?;
            if let Some(csm) = shared_csm.as_ref() {
                self.terrain.prepare_shared_shadow(
                    &self.device,
                    &self.queue,
                    &self.shadow,
                    csm,
                    camera_forward,
                );
            }
            let atmosphere_frame = terrain_frame
                .atmosphere_frame()
                .map(|mut frame| {
                    if taa_active {
                        frame.view_proj = render_view_proj;
                    }
                    frame
                })
                .or(sky_mode_atmosphere);
            self.atmosphere
                .prepare(&self.queue, atmosphere_frame.as_ref());
        } else {
            self.terrain.clear();
            self.atmosphere
                .prepare(&self.queue, sky_mode_atmosphere.as_ref());
        }

        // Opt-in particles need the same camera-relative projection as the
        // opaque depth buffer. Empty/disabled frames clear the draw list here,
        // so the graph node (when present) encodes nothing.
        let particles_active =
            options.particles && particles.is_some_and(|particles| !particles.is_empty());
        self.particles.prepare(
            &self.device,
            &self.queue,
            if particles_active { particles } else { None },
            render_view_proj,
            camera_near,
            camera_far,
            camera_fov_y,
            camera_aspect,
            camera_ortho_half_height,
            self.lifecycle.size(),
            &self.depth.view,
        );
        self.particles_drawn = self.particles.drawn();

        self.shared_shadow_active = shared_shadows;
        let mut culling = SharedShadowCullingStats::default();
        if shared_shadows {
            self.shared_shadow_used = true;
            self.shared_shadow_casters = [
                self.pbr.instance_count(),
                self.terrain.draw_count(),
                self.terrain.vegetation_casters(),
            ];
            self.shared_shadow_skinned_casters = self.skinning.shadow_caster_count() as usize;
            if let Some(csm) = shared_csm.as_ref() {
                let active = (csm.cascade_count as usize).min(CASCADE_COUNT);
                let pbr_stats = self.pbr.shadow_cascade_stats();
                let vegetation_stats = self.terrain.vegetation_shadow_cascade_stats();
                // Terrain chunks follow the selected LOD list and skinned
                // draws have no conservative palette bound, so both families
                // are encoded into every active cascade.
                let terrain_counts = ShadowCasterCounts::unculled(self.terrain.draw_count());
                let skinned_counts =
                    ShadowCasterCounts::unculled(self.skinning.shadow_caster_count() as usize);
                culling.active_cascades = active as u32;
                for cascade in 0..active {
                    let stats = CascadeCasterStats {
                        pbr: pbr_stats[cascade],
                        terrain: terrain_counts,
                        vegetation: vegetation_stats[cascade],
                        skinned: skinned_counts,
                    };
                    culling.cascades[cascade] = stats;
                    culling.totals.add(stats);
                }
            }
        } else {
            self.shared_shadow_casters = [0; 3];
            self.shared_shadow_skinned_casters = 0;
        }
        self.shared_shadow_culling = culling;

        let mut encoder = self
            .device
            .create_command_encoder(&wgpu::CommandEncoderDescriptor {
                label: Some("oncraft-frame"),
            });
        // The depth target still holds the previous frame at this point. Build
        // the conservative pyramid before any pass clears it; the vegetation
        // cull compute encoded inside the terrain node reads the result.
        self.hiz.encode(&mut encoder);
        // Порядок как в LWJGL: небо → планеты → облака → корабли → HUD.
        // Его задаёт граф кадра, а не последовательность вызовов ниже.
        // Bit 0 — HDR, bit 1 — terrain, bit 2 — FXAA, bit 3 — particles,
        // bit 4 — TAA, bit 5 — depth prepass, bit 6 — motion vectors,
        // bit 7 — skinned. Default calls set none of them, so they select the
        // exact previous plans.
        let graph_index = usize::from(hdr_settings.is_some())
            | (usize::from(terrain.is_some()) << 1)
            | (usize::from(fxaa_active) << 2)
            | (usize::from(particles_active) << 3)
            | (usize::from(taa_active) << 4)
            | (usize::from(options.depth_prepass) << 5)
            | (usize::from(options.motion_vectors) << 6)
            | (usize::from(skinned_active) << 7);
        let frame_graph = &self.frame_graphs[graph_index];
        let pipelines = if hdr_settings.is_some() {
            &self.hdr_pipelines
        } else {
            &self.pipelines
        };
        debug_assert_eq!(
            frame_graph.validate(),
            Ok(()),
            "frame graph must validate before encoding"
        );
        // Optional GPU markers. Collecting the previous ring slot is a
        // non-blocking poll; when the adapter lacks timestamp support both
        // `timing_base` and `timing_query_set` stay `None` and not a single
        // timestamp command is recorded.
        let timing_base = match self.timers.as_mut() {
            Some(timers) => timers.begin_frame(&self.device, frame_graph.nodes().len()),
            None => None,
        };
        let timing_query_set = timing_base.and_then(|_| {
            self.timers
                .as_ref()
                .map(|timers| timers.query_set().clone())
        });
        let mut timing_labels: Vec<String> = Vec::new();
        for node in frame_graph.nodes() {
            if let (Some(base), Some(query_set)) = (timing_base, timing_query_set.as_ref()) {
                encoder.write_timestamp(query_set, base + timing_labels.len() as u32 * 2);
            }
            match node.pass_index() {
                FRAME_PASS_SKY => self.encode_sky_pass(
                    &mut encoder,
                    pipelines,
                    scene_color_view,
                    hdr_settings.is_some(),
                ),
                FRAME_PASS_SCENE => self.encode_earth_pass(
                    &mut encoder,
                    pipelines,
                    scene_color_view,
                    earth_bodies.len(),
                    fallback_bodies.len(),
                    jump_bodies.len(),
                    ring_bodies.len(),
                    star_bodies.len(),
                    orbit_instances.len(),
                ),
                FRAME_PASS_CLOUDS => {
                    // Дальние планеты получают 2D-слой поверх твёрдой
                    // поверхности, ближние — объёмный raymarch (по телу на
                    // проход).
                    if flat_count > 0 {
                        if hdr_settings.is_some() {
                            self.resources.cloud2d.encode_hdr(
                                &mut encoder,
                                scene_color_view,
                                &self.depth.view,
                                &self.resources.scene_bind_group,
                                &self.resources.sphere.vertices,
                                &self.resources.sphere.indices,
                                self.resources.sphere.index_count,
                                flat_count,
                            );
                        } else {
                            self.resources.cloud2d.encode(
                                &mut encoder,
                                scene_color_view,
                                &self.depth.view,
                                &self.resources.scene_bind_group,
                                &self.resources.sphere.vertices,
                                &self.resources.sphere.indices,
                                self.resources.sphere.index_count,
                                flat_count,
                            );
                        }
                    }
                    for index in 0..volumetric_count {
                        if hdr_settings.is_some() {
                            self.resources
                                .cloud
                                .encode_hdr(&mut encoder, scene_color_view, index);
                        } else {
                            self.resources
                                .cloud
                                .encode(&mut encoder, scene_color_view, index);
                        }
                    }
                }
                FRAME_PASS_SHIPS => self.encode_ship_pass(
                    &mut encoder,
                    pipelines,
                    scene_color_view,
                    instances.len(),
                ),
                FRAME_PASS_TERRAIN => {
                    // Shared mode writes all caster families into the one map
                    // before the terrain colour pass samples it. The later
                    // `shadow` node is a no-op in this mode.
                    if let Some(csm) = shared_csm.as_ref() {
                        self.encode_shared_shadow(&mut encoder, csm);
                    }
                    self.terrain.encode(
                        &mut encoder,
                        scene_color_view,
                        &self.depth.view,
                        hdr_settings.is_some(),
                        scene_color_source,
                    )
                }
                FRAME_PASS_SHADOW => {
                    if let Some(csm) = csm_frame.as_ref() {
                        self.shadow.encode_caster_passes(
                            &mut encoder,
                            csm.cascade_count,
                            "oncraft-shadow",
                            |pass, cascade| {
                                self.pbr.encode_shadow_into(pass, self.shadow.pipeline());
                                self.model_scene.encode_shadow_into(pass, cascade);
                            },
                        );
                    } else if let Some(csm) = shared_csm.as_ref() {
                        // A shared frame without a terrain node (model-scene
                        // only) encodes its casters here instead of the terrain
                        // pass, before the PBR/colour receivers sample the map.
                        if terrain.is_none() {
                            self.encode_shared_shadow(&mut encoder, csm);
                        }
                    }
                }
                FRAME_PASS_DEPTH_PREPASS => {
                    self.pbr
                        .encode_depth_prepass(&mut encoder, &self.depth.view);
                    // Skinned draws write the same depth attachment immediately
                    // after PBR. Both passes load/store, so the colour passes can
                    // run `Equal` without depth writes.
                    self.skinning
                        .encode_depth_prepass(&mut encoder, &self.depth.view);
                }
                FRAME_PASS_PBR => {
                    self.pbr.encode(
                        &mut encoder,
                        scene_color_view,
                        &self.depth.view,
                        hdr_settings.is_some(),
                        options.depth_prepass,
                    );
                    self.model_scene.encode(
                        &mut encoder,
                        scene_color_view,
                        &self.depth.view,
                        hdr_settings.is_some(),
                    );
                }
                FRAME_PASS_SKINNED => self.skinning.encode(
                    &mut encoder,
                    scene_color_view,
                    &self.depth.view,
                    hdr_settings.is_some(),
                    options.depth_prepass,
                ),
                FRAME_PASS_VELOCITY => {
                    // PBR and skinned draws share one velocity pass and target.
                    // The clear is unconditional so TAA never reads a stale
                    // object vector from an empty frame.
                    let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                        label: Some("oncraft-velocity"),
                        color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                            view: self.velocity.view(),
                            depth_slice: None,
                            resolve_target: None,
                            ops: wgpu::Operations {
                                load: wgpu::LoadOp::Clear(wgpu::Color::TRANSPARENT),
                                store: wgpu::StoreOp::Store,
                            },
                        })],
                        depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                            view: &self.depth.view,
                            // Read-only depth: the colour/prepass passes
                            // already wrote it.
                            depth_ops: None,
                            stencil_ops: None,
                        }),
                        ..Default::default()
                    });
                    self.pbr.encode_velocity_into(&mut pass);
                    self.skinning.encode_velocity_into(&mut pass);
                    drop(pass);
                    let [width, height] = self.lifecycle.size();
                    self.motion_vectors_pixels = (width as usize).saturating_mul(height as usize);
                }
                FRAME_PASS_PARTICLES => self.particles.encode(
                    &mut encoder,
                    scene_color_view,
                    &self.depth.view,
                    hdr_settings.is_some(),
                ),
                FRAME_PASS_SSAO => self.ssao.encode_raw(&mut encoder),
                FRAME_PASS_SSAO_BLUR => self
                    .ssao
                    .encode_blur_composite(&mut encoder, self.hdr.view()),
                FRAME_PASS_BLOOM => self.bloom.encode(&mut encoder, self.hdr.view()),
                FRAME_PASS_TONEMAP => {
                    // With TAA or FXAA the tonemapped image goes to the LDR
                    // scratch target instead of the frame target; the resolve
                    // nodes then write `frame-color` before overlay.
                    let target = if needs_ldr {
                        self.ldr.view()
                    } else {
                        &color_view
                    };
                    self.tonemap.encode(&mut encoder, target);
                }
                FRAME_PASS_TAA => {
                    if let Some(taa) = self.taa.as_ref() {
                        // When FXAA follows, it reads the TAA history target.
                        // Otherwise TAA writes the final frame target directly.
                        let target = if fxaa_active { None } else { Some(&color_view) };
                        taa.encode(&mut encoder, target);
                        let [width, height] = self.lifecycle.size();
                        self.taa_pixels = (width as usize).saturating_mul(height as usize);
                    }
                }
                FRAME_PASS_FXAA => {
                    if let Some(fxaa) = self.fxaa.as_ref() {
                        fxaa.encode(&mut encoder, &color_view);
                        let [width, height] = self.lifecycle.size();
                        self.fxaa_pixels = (width as usize).saturating_mul(height as usize);
                    }
                }
                FRAME_PASS_OVERLAY => self.encode_overlay_pass(&mut encoder, &color_view),
                pass => unreachable!("unregistered frame graph pass {pass}"),
            }
            if let (Some(base), Some(query_set)) = (timing_base, timing_query_set.as_ref()) {
                encoder.write_timestamp(query_set, base + timing_labels.len() as u32 * 2 + 1);
                timing_labels.push(node.name().to_string());
            }
        }
        // Inline overlay hook: after every scene pass and the whole post chain,
        // on the final LDR target, before the only submit of the frame. `None`
        // records nothing and leaves the command buffer identical to the
        // pre-hook path.
        if let Some(callback) = overlay {
            let [width, height] = self.lifecycle.size();
            callback(OverlayTarget {
                device: &self.device,
                queue: &self.queue,
                encoder: &mut encoder,
                target: &color_view,
                format: self.color_format,
                width,
                height,
            });
        }
        let timing_slot = match self.timers.as_mut() {
            Some(timers) => timers.encode_resolve(&mut encoder, timing_labels),
            None => None,
        };
        self.queue.submit(Some(encoder.finish()));
        // The depth target now belongs to this frame. The next frame may build
        // its pyramid from it when the un-jittered camera is unchanged, or
        // reproject it when the family opted in.
        self.hiz.finish_frame(hiz_view_proj, hiz_render_view_proj);
        if let Some(taa) = self.taa.as_mut() {
            taa.commit();
        }
        if let (Some(timers), Some(slot)) = (self.timers.as_mut(), timing_slot) {
            timers.arm(slot);
        }
        if let Some(surface_texture) = surface_frame {
            self.queue.present(surface_texture);
        }

        // Samples are asynchronous: the value belongs to an earlier frame. A
        // frame without a completed sample stays empty instead of repeating an
        // old number or inventing zero.
        let gpu = match self.timers.as_mut() {
            Some(timers) => timers.take_latest(),
            None => None,
        };
        let (gpu_total_ms, gpu_pass_ms) = match gpu {
            Some(sample) => (Some(sample.total_ms), sample.pass_ms),
            None => (None, BTreeMap::new()),
        };
        Ok(FrameTimings {
            cpu_submit_ms: started.elapsed().as_secs_f64() * 1000.0,
            gpu_total_ms,
            gpu_pass_ms,
            fxaa_pixels: self.fxaa_pixels,
            particles_drawn: self.particles_drawn,
            taa_pixels: self.taa_pixels,
            motion_vectors_pixels: self.motion_vectors_pixels,
        })
    }

    /// Прочитать offscreen-кадр в RGBA8. Только для headless-рендерера:
    /// это инструмент приёмки и тестов, а не путь отрисовки.
    pub fn read_offscreen_rgba(&self) -> Result<(u32, u32, Vec<u8>), RenderError> {
        let RenderTarget::Offscreen { texture } = &self.target else {
            return Err(RenderError::CreateSurface(
                "read_offscreen_rgba requires an offscreen target".to_string(),
            ));
        };
        let [width, height] = self.lifecycle.size();
        let unpadded = width * 4;
        let padded = unpadded.div_ceil(wgpu::COPY_BYTES_PER_ROW_ALIGNMENT)
            * wgpu::COPY_BYTES_PER_ROW_ALIGNMENT;
        let staging = self.device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-readback"),
            size: (padded * height) as u64,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
            mapped_at_creation: false,
        });
        let mut encoder = self
            .device
            .create_command_encoder(&wgpu::CommandEncoderDescriptor {
                label: Some("oncraft-readback"),
            });
        encoder.copy_texture_to_buffer(
            wgpu::TexelCopyTextureInfo {
                texture,
                mip_level: 0,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            wgpu::TexelCopyBufferInfo {
                buffer: &staging,
                layout: wgpu::TexelCopyBufferLayout {
                    offset: 0,
                    bytes_per_row: Some(padded),
                    rows_per_image: Some(height),
                },
            },
            wgpu::Extent3d {
                width,
                height,
                depth_or_array_layers: 1,
            },
        );
        self.queue.submit(Some(encoder.finish()));
        let slice = staging.slice(..);
        slice.map_async(wgpu::MapMode::Read, |_| {});
        self.device
            .poll(wgpu::PollType::wait_indefinitely())
            .map_err(|_| RenderError::Shutdown)?;
        let mapped = slice
            .get_mapped_range()
            .map_err(|_| RenderError::Shutdown)?;
        let mut rgba = Vec::with_capacity((unpadded * height) as usize);
        for row in 0..height {
            let start = (row * padded) as usize;
            rgba.extend_from_slice(&mapped[start..start + unpadded as usize]);
        }
        drop(mapped);
        staging.unmap();
        Ok((width, height, rgba))
    }

    /// Read the opt-in velocity target as `[rg, valid, 0, 0]` floats.
    ///
    /// This is an acceptance/debug helper (like [`Self::read_offscreen_rgba`]),
    /// not a render path. It decodes the `Rgba16Float` texels on the CPU so a
    /// probe can verify the exact motion-vector values.
    pub fn read_velocity_vectors(&self) -> Result<(u32, u32, Vec<[f32; 4]>), RenderError> {
        let [width, height] = self.velocity.size();
        let unpadded = width * 8;
        let padded = unpadded.div_ceil(wgpu::COPY_BYTES_PER_ROW_ALIGNMENT)
            * wgpu::COPY_BYTES_PER_ROW_ALIGNMENT;
        let staging = self.device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-velocity-readback"),
            size: (padded * height) as u64,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
            mapped_at_creation: false,
        });
        let mut encoder = self
            .device
            .create_command_encoder(&wgpu::CommandEncoderDescriptor {
                label: Some("oncraft-velocity-readback"),
            });
        encoder.copy_texture_to_buffer(
            wgpu::TexelCopyTextureInfo {
                texture: &self.velocity._texture,
                mip_level: 0,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            wgpu::TexelCopyBufferInfo {
                buffer: &staging,
                layout: wgpu::TexelCopyBufferLayout {
                    offset: 0,
                    bytes_per_row: Some(padded),
                    rows_per_image: Some(height),
                },
            },
            wgpu::Extent3d {
                width,
                height,
                depth_or_array_layers: 1,
            },
        );
        self.queue.submit(Some(encoder.finish()));
        let slice = staging.slice(..);
        slice.map_async(wgpu::MapMode::Read, |_| {});
        self.device
            .poll(wgpu::PollType::wait_indefinitely())
            .map_err(|_| RenderError::Shutdown)?;
        let mapped = slice
            .get_mapped_range()
            .map_err(|_| RenderError::Shutdown)?;
        let mut vectors = Vec::with_capacity((width * height) as usize);
        for row in 0..height {
            let start = (row * padded) as usize;
            let row_bytes = &mapped[start..start + unpadded as usize];
            let (texels, _) = row_bytes.as_chunks::<2>();
            for texel in texels {
                let bits = u16::from_le_bytes(*texel);
                vectors.push(f16_to_f32(bits));
            }
        }
        drop(mapped);
        staging.unmap();
        let mut pixels = Vec::with_capacity((width * height) as usize);
        let (chunks, _) = vectors.as_chunks::<4>();
        for values in chunks {
            pixels.push(*values);
        }
        Ok((width, height, pixels))
    }

    fn acquire_surface_texture(&self) -> Result<Option<wgpu::SurfaceTexture>, RenderError> {
        let RenderTarget::Surface { surface, .. } = &self.target else {
            return Ok(None);
        };
        match surface.get_current_texture() {
            wgpu::CurrentSurfaceTexture::Success(texture)
            | wgpu::CurrentSurfaceTexture::Suboptimal(texture) => Ok(Some(texture)),
            wgpu::CurrentSurfaceTexture::Timeout => Err(RenderError::SurfaceTimeout),
            wgpu::CurrentSurfaceTexture::Occluded => Err(RenderError::Occluded),
            wgpu::CurrentSurfaceTexture::Outdated => Err(RenderError::SurfaceOutdated),
            wgpu::CurrentSurfaceTexture::Lost => Err(RenderError::SurfaceLost),
            wgpu::CurrentSurfaceTexture::Validation => Err(RenderError::Validation(
                "surface texture validation failed".to_string(),
            )),
        }
    }

    fn encode_overlay_pass(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
    ) {
        if !self.overlay.has_vertices() && !self.background.visible() {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-overlay"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: color_view,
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
        self.background.draw(&mut pass);
        self.overlay.draw(&mut pass);
    }

    fn encode_sky_pass(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        pipelines: &RenderPipelines,
        color_view: &wgpu::TextureView,
        hdr: bool,
    ) {
        // The graph node and its order are unchanged; only the dispatched
        // pipeline differs. Without atmosphere the space sky stays untouched.
        if self.atmosphere.active() {
            self.atmosphere.encode(encoder, color_view, hdr);
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-sky"),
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
        pass.set_pipeline(&pipelines.sky);
        pass.set_bind_group(0, &self.resources.sky_bind_group, &[]);
        pass.draw(0..3, 0..1);
    }

    /// Тела и планеты. Глубина очищается здесь: корабли рисуются отдельным
    /// проходом после облачного композита, чтобы облака не ложились на них.
    #[allow(clippy::too_many_arguments)]
    fn encode_earth_pass(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        pipelines: &RenderPipelines,
        color_view: &wgpu::TextureView,
        earth_count: usize,
        body_count: usize,
        jump_count: usize,
        ring_count: usize,
        star_count: usize,
        orbit_count: usize,
    ) {
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-scene"),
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
                view: &self.depth.view,
                depth_ops: Some(wgpu::Operations {
                    load: wgpu::LoadOp::Clear(1.0),
                    store: wgpu::StoreOp::Store,
                }),
                stencil_ops: None,
            }),
            ..Default::default()
        });
        // Звезда: сначала ядро (пишет глубину), затем аддитивный ореол.
        if star_count > 0 {
            pass.set_pipeline(&pipelines.stars);
            pass.set_bind_group(0, &self.resources.scene_bind_group, &[]);
            pass.set_bind_group(1, &self.resources.star_bind_group, &[]);
            pass.set_vertex_buffer(0, self.resources.sphere.vertices.slice(..));
            pass.set_vertex_buffer(1, self.resources.star_instances.buffer.slice(..));
            pass.set_index_buffer(
                self.resources.sphere.indices.slice(..),
                wgpu::IndexFormat::Uint32,
            );
            pass.draw_indexed(
                0..self.resources.sphere.index_count,
                0,
                0..star_count as u32,
            );
            pass.set_pipeline(&pipelines.star_glow);
            pass.draw_indexed(
                0..self.resources.sphere.index_count,
                0,
                0..star_count as u32,
            );
        }
        if earth_count > 0 {
            if let Some(earth) = &self.resources.earth {
                pass.set_pipeline(&pipelines.earth);
                pass.set_bind_group(0, &self.resources.scene_bind_group, &[]);
                pass.set_bind_group(1, &earth.bind_group, &[]);
                pass.set_vertex_buffer(0, earth.mesh.vertices.slice(..));
                pass.set_vertex_buffer(1, self.resources.earth_instances.buffer.slice(..));
                pass.set_index_buffer(earth.mesh.indices.slice(..), wgpu::IndexFormat::Uint32);
                pass.draw_indexed(0..earth.mesh.index_count, 0, 0..earth_count as u32);
            }
        }
        if body_count > 0 {
            pass.set_pipeline(&pipelines.bodies);
            pass.set_bind_group(0, &self.resources.scene_bind_group, &[]);
            pass.set_vertex_buffer(0, self.resources.sphere.vertices.slice(..));
            pass.set_vertex_buffer(1, self.resources.body_instances.buffer.slice(..));
            pass.set_index_buffer(
                self.resources.sphere.indices.slice(..),
                wgpu::IndexFormat::Uint32,
            );
            pass.draw_indexed(
                0..self.resources.sphere.index_count,
                0,
                0..body_count as u32,
            );
        }
        // Кольца после тел: задняя дуга отсекается их глубиной, передняя
        // ложится поверх планеты. Глубину кольцо не пишет.
        if ring_count > 0 {
            pass.set_pipeline(&pipelines.rings);
            pass.set_bind_group(0, &self.resources.scene_bind_group, &[]);
            pass.set_vertex_buffer(0, self.resources.planet_ring_vertices.slice(..));
            pass.set_vertex_buffer(1, self.resources.planet_ring_instances.buffer.slice(..));
            pass.draw(
                0..self.resources.planet_ring_vertex_count,
                0..ring_count as u32,
            );
        }
        // Круги орбит поверх тел: линия только читает глубину.
        if orbit_count > 0 {
            pass.set_pipeline(&pipelines.orbits);
            pass.set_bind_group(0, &self.resources.scene_bind_group, &[]);
            pass.set_vertex_buffer(0, self.resources.orbit_vertices.slice(..));
            pass.set_vertex_buffer(1, self.resources.orbit_instances.buffer.slice(..));
            pass.draw(0..self.resources.orbit_vertex_count, 0..orbit_count as u32);
        }
        if jump_count > 0 {
            pass.set_pipeline(&pipelines.jumps);
            pass.set_bind_group(0, &self.resources.scene_bind_group, &[]);
            pass.set_vertex_buffer(0, self.resources.ring_vertices.slice(..));
            pass.set_vertex_buffer(1, self.resources.jump_instances.buffer.slice(..));
            pass.draw(0..self.resources.ring_vertex_count, 0..jump_count as u32);
        }
    }

    /// Корабли поверх планет и облаков; глубина загружается из прошлого прохода.
    fn encode_ship_pass(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        pipelines: &RenderPipelines,
        color_view: &wgpu::TextureView,
        ship_count: usize,
    ) {
        if ship_count == 0 {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-ships"),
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
                view: &self.depth.view,
                depth_ops: Some(wgpu::Operations {
                    load: wgpu::LoadOp::Load,
                    store: wgpu::StoreOp::Store,
                }),
                stencil_ops: None,
            }),
            ..Default::default()
        });
        pass.set_pipeline(&pipelines.scene);
        pass.set_bind_group(0, &self.resources.scene_bind_group, &[]);
        pass.set_vertex_buffer(0, self.resources.ship_vertices.slice(..));
        pass.set_vertex_buffer(1, self.resources.ship_instances.buffer.slice(..));
        pass.draw(0..self.resources.ship_vertex_count, 0..ship_count as u32);
    }

    fn ensure_ship_capacity(&mut self, needed: usize) {
        Self::ensure_instance_capacity(
            &self.device,
            &mut self.resources.ship_instances,
            needed,
            "oncraft-ship-instances",
            instance_batch::SHIP_INSTANCE_BYTES,
            INITIAL_INSTANCE_CAPACITY,
        );
    }

    fn ensure_body_capacity(&mut self, needed: usize) {
        Self::ensure_instance_capacity(
            &self.device,
            &mut self.resources.body_instances,
            needed,
            "oncraft-body-instances",
            body_batch::BODY_INSTANCE_BYTES,
            INITIAL_BODY_CAPACITY,
        );
    }

    fn ensure_earth_capacity(&mut self, needed: usize) {
        Self::ensure_instance_capacity(
            &self.device,
            &mut self.resources.earth_instances,
            needed,
            "oncraft-earth-instances",
            body_batch::BODY_INSTANCE_BYTES,
            INITIAL_BODY_CAPACITY,
        );
    }

    fn ensure_jump_capacity(&mut self, needed: usize) {
        Self::ensure_instance_capacity(
            &self.device,
            &mut self.resources.jump_instances,
            needed,
            "oncraft-jump-instances",
            body_batch::BODY_INSTANCE_BYTES,
            INITIAL_BODY_CAPACITY,
        );
    }

    fn ensure_ring_capacity(&mut self, needed: usize) {
        Self::ensure_instance_capacity(
            &self.device,
            &mut self.resources.planet_ring_instances,
            needed,
            "oncraft-planet-ring-instances",
            body_batch::BODY_INSTANCE_BYTES,
            INITIAL_BODY_CAPACITY,
        );
    }

    fn ensure_star_capacity(&mut self, needed: usize) {
        Self::ensure_instance_capacity(
            &self.device,
            &mut self.resources.star_instances,
            needed,
            "oncraft-star-instances",
            body_batch::BODY_INSTANCE_BYTES,
            INITIAL_BODY_CAPACITY,
        );
    }

    fn ensure_orbit_capacity(&mut self, needed: usize) {
        Self::ensure_instance_capacity(
            &self.device,
            &mut self.resources.orbit_instances,
            needed,
            "oncraft-orbit-instances",
            body_batch::BODY_INSTANCE_BYTES,
            INITIAL_BODY_CAPACITY,
        );
    }

    fn ensure_instance_capacity(
        device: &wgpu::Device,
        instances: &mut InstanceBuffer,
        needed: usize,
        label: &str,
        bytes_per_instance: usize,
        initial_capacity: usize,
    ) {
        if needed <= instances.capacity {
            return;
        }
        let capacity = needed.next_power_of_two().max(initial_capacity);
        *instances = InstanceBuffer::new(device, label, capacity, bytes_per_instance);
    }

    /// Пересоздать ресурсы под новый размер.
    pub fn resize(&mut self, width: u32, height: u32) -> Result<(), RenderError> {
        if !self.lifecycle.resize(width, height)? {
            return Ok(());
        }
        match &mut self.target {
            RenderTarget::Surface { surface, config } => {
                config.width = width;
                config.height = height;
                surface.configure(&self.device, config);
            }
            RenderTarget::Offscreen { texture } => {
                *texture = create_texture(
                    &self.device,
                    "oncraft-offscreen",
                    OFFSCREEN_FORMAT,
                    width,
                    height,
                    wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
                );
            }
        }
        self.depth = DepthTarget::new(&self.device, width, height);
        // The Hi-Z pyramid's depth view died with the previous target and its
        // history no longer matches the new size. The next prepare reallocates
        // and requests at least one fresh depth frame.
        self.hiz.invalidate_history();
        // Water group 1 samples the shared depth texture; the old view died
        // with the previous target, so the next prepare must rebind the new one.
        self.terrain.invalidate_water_depth_binding();
        // Particle group 0 samples the same depth texture for the soft fade.
        self.particles.invalidate_depth_binding();
        // HDR-цель повторяет размер кадра, а tonemap bind group ссылается на
        // новое представление текстуры.
        self.hdr = HdrTarget::new(&self.device, width, height);
        self.tonemap.rebind(&self.device, self.hdr.view());
        // The FXAA input follows the frame too; the sampler bind group must
        // point at the new LDR view.
        self.ldr = FxaaTarget::new(&self.device, self.color_format, width, height);
        if let Some(fxaa) = self.fxaa.as_mut() {
            fxaa.rebind(&self.device, self.ldr.view());
        }
        // The motion-vector target follows the frame; TAA rebinds it so the
        // resolve never samples a texture from the previous extent.
        self.velocity = VelocityTarget::new(&self.device, width, height);
        self.motion_vectors_pixels = 0;
        // TAA history follows the frame and the recreated depth/LDR views. A
        // resize always invalidates history.
        if let Some(taa) = self.taa.as_mut() {
            taa.resize(
                &self.device,
                self.color_format,
                width,
                height,
                self.ldr.view(),
                &self.depth.view,
                self.velocity.view(),
            );
        }
        self.taa_pixels = 0;
        self.ssao
            .resize(&self.device, width, height, &self.depth.view);
        self.bloom
            .resize(&self.device, width, height, self.hdr.view());
        self.resources.cloud.resize(
            &self.device,
            &self.queue,
            cloud::cloud_target_size(width, height),
        );
        Ok(())
    }

    /// Повторить `configure` после `SurfaceOutdated`, не меняя размер.
    pub fn reconfigure_surface(&mut self) -> Result<(), RenderError> {
        match &self.target {
            RenderTarget::Surface { surface, config } => {
                surface.configure(&self.device, config);
                Ok(())
            }
            RenderTarget::Offscreen { .. } => Ok(()),
        }
    }

    pub fn reset_history(&mut self) -> u64 {
        if let Some(taa) = self.taa.as_mut() {
            taa.request_reset();
        }
        self.lifecycle.reset_history()
    }

    /// Остановить рендерер. Повторный вызов безопасен.
    pub fn shutdown(&mut self) {
        self.lifecycle.shutdown();
    }
}

// Индексы проходов для диспетчеризации плана. Порядок выполнения задаёт
// граф; эти константы — только ключи таблицы `match` в кадре.
const FRAME_PASS_SKY: usize = 0;
const FRAME_PASS_SCENE: usize = 1;
const FRAME_PASS_CLOUDS: usize = 2;
const FRAME_PASS_SHIPS: usize = 3;
const FRAME_PASS_TERRAIN: usize = 4;
const FRAME_PASS_SHADOW: usize = 5;
const FRAME_PASS_PBR: usize = 6;
const FRAME_PASS_SSAO: usize = 7;
const FRAME_PASS_SSAO_BLUR: usize = 8;
const FRAME_PASS_BLOOM: usize = 9;
const FRAME_PASS_TONEMAP: usize = 10;
const FRAME_PASS_OVERLAY: usize = 11;
const FRAME_PASS_FXAA: usize = 12;
const FRAME_PASS_PARTICLES: usize = 13;
const FRAME_PASS_TAA: usize = 14;
const FRAME_PASS_DEPTH_PREPASS: usize = 15;
const FRAME_PASS_VELOCITY: usize = 16;
const FRAME_PASS_SKINNED: usize = 17;

/// Дефолтный sRGB-граф: существующий путь без HDR и tonemap.
#[cfg(test)]
fn build_frame_graph(color_format: wgpu::TextureFormat, shadow_resolution: u32) -> RenderGraphPlan {
    build_graph(
        color_format,
        false,
        shadow_resolution,
        false,
        false,
        false,
        false,
        false,
        false,
        false,
    )
}

/// sRGB graph with the terrain node inserted after ships and before shadow.
#[cfg(test)]
fn build_terrain_frame_graph(
    color_format: wgpu::TextureFormat,
    shadow_resolution: u32,
) -> RenderGraphPlan {
    build_graph(
        color_format,
        false,
        shadow_resolution,
        true,
        false,
        false,
        false,
        false,
        false,
        false,
    )
}

/// Opt-in HDR-граф: 3D-проходы пишут в `hdr-color`, `tonemap` переносит
/// результат в `frame-color`, оверлей остаётся поверх финальной sRGB-цели.
#[cfg(test)]
fn build_hdr_frame_graph(
    color_format: wgpu::TextureFormat,
    shadow_resolution: u32,
) -> RenderGraphPlan {
    build_graph(
        color_format,
        true,
        shadow_resolution,
        false,
        false,
        false,
        false,
        false,
        false,
        false,
    )
}

/// HDR graph with the optional terrain node.
#[cfg(test)]
fn build_terrain_hdr_frame_graph(
    color_format: wgpu::TextureFormat,
    shadow_resolution: u32,
) -> RenderGraphPlan {
    build_graph(
        color_format,
        true,
        shadow_resolution,
        true,
        false,
        false,
        false,
        false,
        false,
        false,
    )
}

/// Граф проходов кадра.
///
/// `frame-color` и `depth` — external-ресурсы: они принадлежат рендереру и
/// переживают кадр, а пишут их несколько проходов через load/store. Граф
/// сериализует использования external-ресурсов в порядке объявления, поэтому
/// план совпадает с зафиксированным порядком LWJGL-эталона:
/// небо → сцена → облака → корабли → [terrain] → PBR → HUD.
///
/// `pbr` всегда присутствует в плане, но его dispatch выходит без pass-а,
/// если кадр не передал ни одного `PbrDraw`. Так включение PBR не меняет
/// существующую картинку и не требует перестраивать граф на каждый кадр.
///
/// `terrain = true` добавляет узел `terrain` после `ships` и перед `shadow`;
/// вариант без terrain сохраняет старый план без нового узла. Пустой
/// terrain-кадр проходит через terrain-граф, но dispatch не открывает pass.
///
/// В HDR-варианте (`hdr = true`) добавляются external `hdr-color` и
/// `ssao-ao`, а между `pbr` и `overlay` идут узлы
/// `ssao` → `ssao-blur` → `bloom` → `tonemap`. Дефолтный граф строится той
/// же функцией с `hdr = false`, поэтому остаётся без изменений.
///
/// `fxaa = true` adds external `ldr-color` and an `fxaa` node between the last
/// LDR writer and `overlay`. In the sRGB variant the 3D passes write
/// `ldr-color` directly; in the HDR variant `tonemap` writes it. The `fxaa`
/// node reads `ldr-color` and writes `frame-color`, so it never samples the
/// attachment it writes and never touches `hdr-color`.
///
/// `particles = true` inserts the opt-in `particles` node after `pbr` and
/// before the HDR post chain/FXAA. It reads colour and depth and writes colour;
/// the dispatch encodes no pass when the supplied frame is empty.
///
/// `skinned = true` inserts the opt-in `skinned` node immediately after `pbr`
/// (before particles/post). It shares the scene colour and depth attachments,
/// and the dispatch encodes no pass when the supplied skinned frame is empty.
/// Callers that never pass a skinned frame keep the exact previous plan.
///
/// Transient-текстуры/буферы здесь не создаются: shadow map, HDR-цель,
/// LDR/FXAA-цель, SSAO-таргеты и bloom-мипы — external-ресурсы рендерера (они
/// живут между кадрами и пересоздаются при resize).
#[allow(clippy::too_many_arguments)]
fn build_graph(
    color_format: wgpu::TextureFormat,
    hdr: bool,
    shadow_resolution: u32,
    terrain: bool,
    fxaa: bool,
    particles: bool,
    taa: bool,
    depth_prepass: bool,
    motion_vectors: bool,
    skinned: bool,
) -> RenderGraphPlan {
    let mut builder = RenderGraphBuilder::new();
    let frame_color = builder
        .add_resource(ResourceDesc::external_texture(
            "frame-color",
            color_format,
            TextureExtent::Target,
        ))
        .expect("frame graph: frame-color must be unique");
    let depth = builder
        .add_resource(ResourceDesc::external_texture(
            "depth",
            DEPTH_FORMAT,
            TextureExtent::Target,
        ))
        .expect("frame graph: depth must be unique");
    let shadow_map = builder
        .add_resource(ResourceDesc::external_texture(
            "shadow-map",
            DEPTH_FORMAT,
            TextureExtent::Fixed {
                width: shadow_resolution,
                height: shadow_resolution,
            },
        ))
        .expect("frame graph: shadow-map must be unique");
    // Цель 3D-проходов: default — сам frame-color, HDR — offscreen текстура.
    // FXAA and/or TAA need a separate LDR image, so the last LDR writer is
    // routed into `ldr-color` instead of the final target.
    let ldr_color = if fxaa || taa {
        Some(
            builder
                .add_resource(ResourceDesc::external_texture(
                    "ldr-color",
                    color_format,
                    TextureExtent::Target,
                ))
                .expect("fxaa/taa frame graph: ldr-color must be unique"),
        )
    } else {
        None
    };
    let taa_color = if taa {
        Some(
            builder
                .add_resource(ResourceDesc::external_texture(
                    "taa-color",
                    color_format,
                    TextureExtent::Target,
                ))
                .expect("taa frame graph: taa-color must be unique"),
        )
    } else {
        None
    };
    // Opt-in per-object motion vectors. `Rgba16Float` carries a UV delta plus
    // an explicit validity lane; only the PBR velocity pass writes it.
    let velocity = if motion_vectors {
        Some(
            builder
                .add_resource(ResourceDesc::external_texture(
                    "velocity",
                    VELOCITY_FORMAT,
                    TextureExtent::Target,
                ))
                .expect("motion-vector frame graph: velocity must be unique"),
        )
    } else {
        None
    };
    let scene_color = if hdr {
        builder
            .add_resource(ResourceDesc::external_texture(
                "hdr-color",
                HDR_FORMAT,
                TextureExtent::Target,
            ))
            .expect("hdr frame graph: hdr-color must be unique")
    } else {
        ldr_color.unwrap_or(frame_color)
    };
    // Half-resolution AO target. External because the renderer owns it and
    // resizes it with the frame; the graph only orders its writer/reader.
    let ssao_ao = if hdr {
        Some(
            builder
                .add_resource(ResourceDesc::external_texture(
                    "ssao-ao",
                    wgpu::TextureFormat::R8Unorm,
                    TextureExtent::Target,
                ))
                .expect("hdr frame graph: ssao-ao must be unique"),
        )
    } else {
        None
    };

    builder
        .add_node(RenderNode::new("sky", FRAME_PASS_SKY).write(scene_color))
        .expect("frame graph: sky node");
    builder
        .add_node(
            RenderNode::new("scene", FRAME_PASS_SCENE)
                .read(scene_color)
                .write(scene_color)
                .write(depth),
        )
        .expect("frame graph: scene node");
    builder
        .add_node(
            RenderNode::new("clouds", FRAME_PASS_CLOUDS)
                .read(scene_color)
                .read(depth)
                .write(scene_color),
        )
        .expect("frame graph: clouds node");
    builder
        .add_node(
            RenderNode::new("ships", FRAME_PASS_SHIPS)
                .read(scene_color)
                .read(depth)
                .write(scene_color),
        )
        .expect("frame graph: ships node");
    // Optional terrain. The node is only inserted into the terrain graph
    // variants; callers that never supply terrain keep the exact old plan.
    // It writes both colour and depth, and runs before shadows/PBR so the
    // shared depth buffer is already populated for later passes.
    if terrain {
        builder
            .add_node(
                RenderNode::new("terrain", FRAME_PASS_TERRAIN)
                    .read(scene_color)
                    .read(depth)
                    .write(scene_color)
                    .write(depth),
            )
            .expect("frame graph: terrain node");
    }
    // Depth-only CSM for the PBR cubes/spheres. The node is shared by both
    // color paths and writes only its own depth array; the dispatch exits
    // without a pass when the frame has no PBR draws.
    builder
        .add_node(RenderNode::new("shadow", FRAME_PASS_SHADOW).write(shadow_map))
        .expect("frame graph: shadow node");
    // Opt-in depth prepass: writes the PBR depth before the colour pass. The
    // node is inserted only when the caller opted in; an empty PBR frame still
    // passes through it but the dispatch opens no pass.
    if depth_prepass {
        builder
            .add_node(
                RenderNode::new("depth-prepass", FRAME_PASS_DEPTH_PREPASS)
                    .read(depth)
                    .write(depth),
            )
            .expect("frame graph: depth-prepass node");
    }
    let mut pbr_node = RenderNode::new("pbr", FRAME_PASS_PBR)
        .read(scene_color)
        .read(depth)
        .read(shadow_map)
        .write(scene_color);
    // With a prepass the prepass owns the depth write; the colour pass runs
    // `Equal` without writes, so it only declares the read.
    if !depth_prepass {
        pbr_node = pbr_node.write(depth);
    }
    builder.add_node(pbr_node).expect("frame graph: pbr node");
    // Opt-in GPU skinning shares the PBR colour and depth buffers and runs
    // immediately after PBR so the depth test sees the opaque scene. No node
    // when the caller never supplies skinned draws.
    if skinned {
        builder
            .add_node(
                RenderNode::new("skinned", FRAME_PASS_SKINNED)
                    .read(scene_color)
                    .read(depth)
                    .write(scene_color)
                    .write(depth),
            )
            .expect("frame graph: skinned node");
    }
    // Opt-in per-object velocity pass, after the PBR colour pass wrote the
    // depth it tests against and before TAA consumes it. No node when disabled.
    if motion_vectors {
        builder
            .add_node(
                RenderNode::new("velocity", FRAME_PASS_VELOCITY)
                    .read(depth)
                    .write(velocity.expect("motion-vector frame graph: velocity must exist")),
            )
            .expect("frame graph: velocity node");
    }
    // Opt-in particles read the opaque scene colour and depth (soft fade) and
    // write colour only. They run after all opaque geometry and before the HDR
    // post chain / FXAA, and an empty frame encodes no pass. Default graphs do
    // not include the node.
    if particles {
        builder
            .add_node(
                RenderNode::new("particles", FRAME_PASS_PARTICLES)
                    .read(scene_color)
                    .read(depth)
                    .write(scene_color),
            )
            .expect("frame graph: particles node");
    }
    if hdr {
        let ssao_ao = ssao_ao.expect("hdr frame graph: ssao-ao must exist");
        let ssao = builder
            .add_node(
                RenderNode::new("ssao", FRAME_PASS_SSAO)
                    .read(depth)
                    .write(ssao_ao),
            )
            .expect("frame graph: ssao node");
        let ssao_blur = builder
            .add_node(
                RenderNode::new("ssao-blur", FRAME_PASS_SSAO_BLUR)
                    .read(ssao_ao)
                    .read(scene_color)
                    .write(scene_color)
                    .after(ssao),
            )
            .expect("frame graph: ssao-blur node");
        let bloom = builder
            .add_node(
                RenderNode::new("bloom", FRAME_PASS_BLOOM)
                    .read(scene_color)
                    .write(scene_color)
                    .after(ssao_blur),
            )
            .expect("frame graph: bloom node");
        builder
            .add_node(
                RenderNode::new("tonemap", FRAME_PASS_TONEMAP)
                    .read(scene_color)
                    .write(ldr_color.unwrap_or(frame_color))
                    .after(bloom),
            )
            .expect("frame graph: tonemap node");
    }
    // Opt-in TAA resolves the LDR image and keeps a ping-pong history. It runs
    // after the last LDR writer (tonemap in HDR, the 3D passes in sRGB) and
    // before FXAA/overlay. Without FXAA it also writes the final frame target.
    if taa {
        let mut node = RenderNode::new("taa", FRAME_PASS_TAA)
            .read(ldr_color.expect("taa graph: ldr-color must exist"))
            .read(depth)
            .write(taa_color.expect("taa graph: taa-color must exist"));
        if let Some(velocity) = velocity {
            node = node.read(velocity);
        }
        if !fxaa {
            node = node.write(frame_color);
        }
        builder.add_node(node).expect("frame graph: taa node");
    }
    // FXAA reads the already-LDR image (TAA-resolved when present) and writes
    // the final target. It runs after `tonemap` in the HDR graph and after the
    // last sRGB writer, always before `overlay`, so HUD text keeps its colours.
    if fxaa {
        let ldr_color = ldr_color.expect("fxaa graph: ldr-color must exist");
        let source = if taa {
            taa_color.expect("taa graph: taa-color must exist")
        } else {
            ldr_color
        };
        builder
            .add_node(
                RenderNode::new("fxaa", FRAME_PASS_FXAA)
                    .read(source)
                    .write(frame_color),
            )
            .expect("frame graph: fxaa node");
    }
    builder
        .add_node(
            RenderNode::new("overlay", FRAME_PASS_OVERLAY)
                .read(frame_color)
                .write(frame_color),
        )
        .expect("frame graph: overlay node");

    let plan = builder.build().expect("frame graph must be acyclic");
    debug_assert_eq!(
        plan.validate(),
        Ok(()),
        "frame graph must validate after building"
    );
    plan
}

const INITIAL_OVERLAY_VERTICES: usize = 4096;

const OVERLAY_ATTRIBUTES: [wgpu::VertexAttribute; 3] = [
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x2,
        offset: 0,
        shader_location: 0,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x2,
        offset: 8,
        shader_location: 1,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 16,
        shader_location: 2,
    },
];

/// GPU-часть оверлея: атлас, пайплайн и буфер вершин.
struct OverlayGpu {
    atlas: GlyphAtlas,
    _texture: wgpu::Texture,
    pipeline: wgpu::RenderPipeline,
    bind_group: wgpu::BindGroup,
    vertices: wgpu::Buffer,
    capacity: usize,
    count: u32,
    solid_pipeline: wgpu::RenderPipeline,
    solid_vertices: wgpu::Buffer,
    solid_capacity: usize,
    solid_count: u32,
    image_pipeline: wgpu::RenderPipeline,
    image_bind_group_layout: wgpu::BindGroupLayout,
    image_sampler: wgpu::Sampler,
    images: BTreeMap<String, GpuOverlayImage>,
    image_batches: Vec<OverlayImageBatch>,
}

struct GpuOverlayImage {
    _texture: wgpu::Texture,
    bind_group: wgpu::BindGroup,
}

struct OverlayImageBatch {
    key: String,
    buffer: wgpu::Buffer,
    capacity: usize,
    count: u32,
}

impl OverlayGpu {
    fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
    ) -> Result<Self, RenderError> {
        let atlas = GlyphAtlas::embedded_cuts(&crate::b8::SIZES)
            .map_err(|error| RenderError::Text(error.to_string()))?;

        let texture = create_texture(
            device,
            "oncraft-glyph-atlas",
            wgpu::TextureFormat::R8Unorm,
            atlas.width,
            atlas.height,
            wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        );
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &texture,
                mip_level: 0,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            &atlas.pixels,
            wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(atlas.width),
                rows_per_image: Some(atlas.height),
            },
            wgpu::Extent3d {
                width: atlas.width,
                height: atlas.height,
                depth_or_array_layers: 1,
            },
        );
        let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-glyph-sampler"),
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            ..Default::default()
        });

        let bind_group_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-overlay-bgl"),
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
            ],
        });
        let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-overlay-bg"),
            layout: &bind_group_layout,
            entries: &[
                wgpu::BindGroupEntry {
                    binding: 0,
                    resource: wgpu::BindingResource::TextureView(&view),
                },
                wgpu::BindGroupEntry {
                    binding: 1,
                    resource: wgpu::BindingResource::Sampler(&sampler),
                },
            ],
        });

        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-overlay-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/overlay.wgsl").into()),
        });
        let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-overlay-layout"),
            bind_group_layouts: &[Some(&bind_group_layout)],
            immediate_size: 0,
        });
        let vertex_buffers = [Some(wgpu::VertexBufferLayout {
            array_stride: OVERLAY_VERTEX_BYTES as u64,
            step_mode: wgpu::VertexStepMode::Vertex,
            attributes: &OVERLAY_ATTRIBUTES,
        })];
        let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("oncraft-overlay-pipeline"),
            layout: Some(&layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                buffers: &vertex_buffers,
            },
            primitive: wgpu::PrimitiveState::default(),
            depth_stencil: None,
            multisample: wgpu::MultisampleState::default(),
            fragment: Some(wgpu::FragmentState {
                module: &shader,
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
        });

        let solid_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-overlay-solid-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/overlay_solid.wgsl").into()),
        });
        let solid_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-overlay-solid-layout"),
            bind_group_layouts: &[],
            immediate_size: 0,
        });
        let solid_attributes = [
            wgpu::VertexAttribute {
                format: wgpu::VertexFormat::Float32x2,
                offset: 0,
                shader_location: 0,
            },
            wgpu::VertexAttribute {
                format: wgpu::VertexFormat::Float32x4,
                offset: 8,
                shader_location: 1,
            },
        ];
        let solid_buffers = [Some(wgpu::VertexBufferLayout {
            array_stride: SOLID_VERTEX_BYTES as u64,
            step_mode: wgpu::VertexStepMode::Vertex,
            attributes: &solid_attributes,
        })];
        let solid_pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("oncraft-overlay-solid-pipeline"),
            layout: Some(&solid_layout),
            vertex: wgpu::VertexState {
                module: &solid_shader,
                entry_point: Some("vs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                buffers: &solid_buffers,
            },
            primitive: wgpu::PrimitiveState::default(),
            depth_stencil: None,
            multisample: wgpu::MultisampleState::default(),
            fragment: Some(wgpu::FragmentState {
                module: &solid_shader,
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
        });

        let image_bind_group_layout =
            device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: Some("oncraft-overlay-image-bgl"),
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
                ],
            });
        let image_sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-overlay-image-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            ..Default::default()
        });
        let image_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-overlay-image-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/overlay_image.wgsl").into()),
        });
        let image_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-overlay-image-layout"),
            bind_group_layouts: &[Some(&image_bind_group_layout)],
            immediate_size: 0,
        });
        let image_pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("oncraft-overlay-image-pipeline"),
            layout: Some(&image_layout),
            vertex: wgpu::VertexState {
                module: &image_shader,
                entry_point: Some("vs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                buffers: &[Some(wgpu::VertexBufferLayout {
                    array_stride: OVERLAY_VERTEX_BYTES as u64,
                    step_mode: wgpu::VertexStepMode::Vertex,
                    attributes: &OVERLAY_ATTRIBUTES,
                })],
            },
            primitive: wgpu::PrimitiveState::default(),
            depth_stencil: None,
            multisample: wgpu::MultisampleState::default(),
            fragment: Some(wgpu::FragmentState {
                module: &image_shader,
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
        });

        let vertices = create_overlay_buffer(device, INITIAL_OVERLAY_VERTICES);
        let solid_vertices = create_solid_buffer(device, INITIAL_OVERLAY_VERTICES);
        Ok(Self {
            atlas,
            _texture: texture,
            pipeline,
            bind_group,
            vertices,
            capacity: INITIAL_OVERLAY_VERTICES,
            count: 0,
            solid_pipeline,
            solid_vertices,
            solid_capacity: INITIAL_OVERLAY_VERTICES,
            solid_count: 0,
            image_pipeline,
            image_bind_group_layout,
            image_sampler,
            images: BTreeMap::new(),
            image_batches: Vec::new(),
        })
    }

    fn atlas(&self) -> &GlyphAtlas {
        &self.atlas
    }

    fn has_vertices(&self) -> bool {
        self.count > 0
            || self.solid_count > 0
            || self.image_batches.iter().any(|batch| batch.count > 0)
    }

    fn clear(&mut self) {
        self.count = 0;
        self.solid_count = 0;
        for batch in &mut self.image_batches {
            batch.count = 0;
        }
    }

    /// Replace the UI image textures. Keys are the `source` strings from the
    /// document; empty or malformed payloads are skipped.
    fn set_images(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, images: &[OverlayImage]) {
        self.images.clear();
        for image in images {
            if image.width == 0
                || image.height == 0
                || image.rgba.len() as u64 != image.expected_len()
            {
                continue;
            }
            let texture = create_texture(
                device,
                "oncraft-overlay-image",
                wgpu::TextureFormat::Rgba8UnormSrgb,
                image.width,
                image.height,
                wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            );
            queue.write_texture(
                wgpu::TexelCopyTextureInfo {
                    texture: &texture,
                    mip_level: 0,
                    origin: wgpu::Origin3d::ZERO,
                    aspect: wgpu::TextureAspect::All,
                },
                &image.rgba,
                wgpu::TexelCopyBufferLayout {
                    offset: 0,
                    bytes_per_row: Some(image.width * 4),
                    rows_per_image: Some(image.height),
                },
                wgpu::Extent3d {
                    width: image.width,
                    height: image.height,
                    depth_or_array_layers: 1,
                },
            );
            let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
            let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
                label: Some("oncraft-overlay-image-bg"),
                layout: &self.image_bind_group_layout,
                entries: &[
                    wgpu::BindGroupEntry {
                        binding: 0,
                        resource: wgpu::BindingResource::TextureView(&view),
                    },
                    wgpu::BindGroupEntry {
                        binding: 1,
                        resource: wgpu::BindingResource::Sampler(&self.image_sampler),
                    },
                ],
            });
            self.images.insert(
                image.key.clone(),
                GpuOverlayImage {
                    _texture: texture,
                    bind_group,
                },
            );
        }
    }

    fn prepare(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        vertices: &[OverlayVertex],
        solid: &[SolidVertex],
        images: &[OverlayImageQuad],
    ) {
        if vertices.len() > self.capacity {
            self.capacity = vertices
                .len()
                .next_power_of_two()
                .max(INITIAL_OVERLAY_VERTICES);
            self.vertices = create_overlay_buffer(device, self.capacity);
        }
        if !vertices.is_empty() {
            queue.write_buffer(&self.vertices, 0, bytemuck::cast_slice(vertices));
        }
        self.count = vertices.len() as u32;

        if solid.len() > self.solid_capacity {
            self.solid_capacity = solid
                .len()
                .next_power_of_two()
                .max(INITIAL_OVERLAY_VERTICES);
            self.solid_vertices = create_solid_buffer(device, self.solid_capacity);
        }
        if !solid.is_empty() {
            queue.write_buffer(&self.solid_vertices, 0, bytemuck::cast_slice(solid));
        }
        self.solid_count = solid.len() as u32;

        for batch in &mut self.image_batches {
            batch.count = 0;
        }
        for quad in images {
            if !self.images.contains_key(&quad.texture) {
                continue;
            }
            let index = if let Some(index) = self
                .image_batches
                .iter()
                .position(|batch| batch.key == quad.texture)
            {
                index
            } else {
                self.image_batches.push(OverlayImageBatch {
                    key: quad.texture.clone(),
                    buffer: create_overlay_buffer(device, 6),
                    capacity: 6,
                    count: 0,
                });
                self.image_batches.len() - 1
            };
            let batch = &mut self.image_batches[index];
            let needed = batch.count as usize + quad.vertices.len();
            if needed > batch.capacity {
                batch.capacity = needed.next_power_of_two().max(6);
                batch.buffer = create_overlay_buffer(device, batch.capacity);
            }
            queue.write_buffer(
                &batch.buffer,
                batch.count as u64 * OVERLAY_VERTEX_BYTES as u64,
                bytemuck::cast_slice(&quad.vertices),
            );
            batch.count += quad.vertices.len() as u32;
        }
    }

    fn draw(&self, pass: &mut wgpu::RenderPass<'_>) {
        if self.solid_count > 0 {
            pass.set_pipeline(&self.solid_pipeline);
            pass.set_vertex_buffer(0, self.solid_vertices.slice(..));
            pass.draw(0..self.solid_count, 0..1);
        }
        for batch in &self.image_batches {
            if batch.count == 0 {
                continue;
            }
            let Some(image) = self.images.get(&batch.key) else {
                continue;
            };
            pass.set_pipeline(&self.image_pipeline);
            pass.set_bind_group(0, &image.bind_group, &[]);
            pass.set_vertex_buffer(0, batch.buffer.slice(..));
            pass.draw(0..batch.count, 0..1);
        }
        if self.count == 0 {
            return;
        }
        pass.set_pipeline(&self.pipeline);
        pass.set_bind_group(0, &self.bind_group, &[]);
        pass.set_vertex_buffer(0, self.vertices.slice(..));
        pass.draw(0..self.count, 0..1);
    }
}

fn create_solid_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-overlay-solid-vertices"),
        size: (capacity * SOLID_VERTEX_BYTES) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn create_overlay_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-overlay-vertices"),
        size: (capacity * OVERLAY_VERTEX_BYTES) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

/// Decode one IEEE 754 binary16 value (used by the velocity readback probe).
fn f16_to_f32(bits: u16) -> f32 {
    let sign = if bits & 0x8000 != 0 { -1.0 } else { 1.0 };
    let exponent = i32::from((bits >> 10) & 0x1f);
    let fraction = f32::from(bits & 0x03ff);
    if exponent == 0 {
        sign * fraction * 2.0f32.powi(-24)
    } else if exponent == 31 {
        if fraction == 0.0 {
            sign * f32::INFINITY
        } else {
            f32::NAN
        }
    } else {
        sign * (1.0 + fraction / 1024.0) * 2.0f32.powi(exponent - 15)
    }
}

fn request_adapter(
    instance: &wgpu::Instance,
    options: &RendererOptions,
    surface: Option<&wgpu::Surface<'_>>,
) -> Result<wgpu::Adapter, RenderError> {
    pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: options.power_preference,
        force_fallback_adapter: options.force_fallback_adapter,
        compatible_surface: surface,
        apply_limit_buckets: false,
    }))
    .map_err(RenderError::from)
}

fn request_device(
    adapter: &wgpu::Adapter,
    required_features: wgpu::Features,
) -> Result<(wgpu::Device, wgpu::Queue), RenderError> {
    let descriptor = |features| wgpu::DeviceDescriptor {
        label: Some("oncraft-wgpu"),
        required_features: features,
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    };
    match pollster::block_on(adapter.request_device(&descriptor(required_features))) {
        Ok(pair) => Ok(pair),
        // An adapter that advertises timestamps but rejects them at device
        // creation must not fail the whole renderer. Retry once without
        // optional features; `GpuTimers::new` then sees the empty set and
        // reports no GPU timings.
        Err(_) if !required_features.is_empty() => {
            pollster::block_on(adapter.request_device(&descriptor(wgpu::Features::empty())))
                .map_err(RenderError::from)
        }
        Err(error) => Err(RenderError::from(error)),
    }
}

fn create_texture(
    device: &wgpu::Device,
    label: &str,
    format: wgpu::TextureFormat,
    width: u32,
    height: u32,
    usage: wgpu::TextureUsages,
) -> wgpu::Texture {
    device.create_texture(&wgpu::TextureDescriptor {
        label: Some(label),
        size: wgpu::Extent3d {
            width,
            height,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format,
        usage,
        view_formats: &[],
    })
}

impl DepthTarget {
    fn new(device: &wgpu::Device, width: u32, height: u32) -> Self {
        let texture = create_texture(
            device,
            "oncraft-depth",
            DEPTH_FORMAT,
            width,
            height,
            // SSAO samples the completed depth buffer in HDR mode. The
            // default sRGB path still only uses it as an attachment.
            wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
        );
        let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
        Self {
            _texture: texture,
            view,
        }
    }
}

fn create_vertex_buffer(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    label: &str,
    bytes: &[u8],
) -> wgpu::Buffer {
    let buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some(label),
        size: bytes.len().max(4) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    if !bytes.is_empty() {
        queue.write_buffer(&buffer, 0, bytes);
    }
    buffer
}

fn create_index_buffer(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    label: &str,
    indices: &[u32],
) -> wgpu::Buffer {
    let buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some(label),
        size: (indices.len().max(1) * 4) as u64,
        usage: wgpu::BufferUsages::INDEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    if !indices.is_empty() {
        queue.write_buffer(&buffer, 0, bytemuck::cast_slice(indices));
    }
    buffer
}

impl InstanceBuffer {
    fn new(device: &wgpu::Device, label: &str, capacity: usize, bytes_per_instance: usize) -> Self {
        Self {
            buffer: device.create_buffer(&wgpu::BufferDescriptor {
                label: Some(label),
                size: (capacity.max(1) * bytes_per_instance) as u64,
                usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
                mapped_at_creation: false,
            }),
            capacity,
        }
    }
}

impl MeshBuffers {
    fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        label: &str,
        vertices: &[scene::Vertex],
        indices: &[u32],
    ) -> Self {
        Self {
            vertices: create_vertex_buffer(
                device,
                queue,
                &format!("{label}-vertices"),
                bytemuck::cast_slice(vertices),
            ),
            indices: create_index_buffer(device, queue, &format!("{label}-indices"), indices),
            index_count: indices.len() as u32,
        }
    }
}

const VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 3] = [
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

const SHIP_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 5] = [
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
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 32,
        shader_location: 5,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 48,
        shader_location: 6,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 64,
        shader_location: 7,
    },
];

fn vertex_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: scene::VERTEX_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Vertex,
        attributes: &VERTEX_ATTRIBUTES,
    }
}

fn ship_instance_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: instance_batch::SHIP_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &SHIP_INSTANCE_ATTRIBUTES,
    }
}

fn body_instance_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: body_batch::BODY_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &body_batch::BODY_INSTANCE_ATTRIBUTES,
    }
}

impl RenderResources {
    fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        models_dir: Option<&Path>,
        sky_dir: Option<&Path>,
        color_format: wgpu::TextureFormat,
        size: [u32; 2],
    ) -> Self {
        let scene_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-scene-uniform"),
            size: std::mem::size_of::<SceneUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let sky_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-sky-uniform"),
            size: std::mem::size_of::<SkyUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });

        let scene_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-scene-bgl"),
            entries: &[wgpu::BindGroupLayoutEntry {
                binding: 0,
                // Фрагмент читает `sun_position` для терминатора тел.
                visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: None,
                },
                count: None,
            }],
        });
        // Звезда: позиция камеры для лимбового потемнения и ореола.
        let star_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-star-uniform"),
            size: std::mem::size_of::<StarUniform>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let star_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-star-bgl"),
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
        let sky_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-sky-bgl"),
            entries: &[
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
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 3,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 4,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 5,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 6,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 7,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                    count: None,
                },
            ],
        });
        let earth_bgl = create_earth_bgl(device);

        let scene_bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-scene-bg"),
            layout: &scene_bgl,
            entries: &[wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                    buffer: &scene_uniform,
                    offset: 0,
                    size: None,
                }),
            }],
        });
        let star_bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-star-bg"),
            layout: &star_bgl,
            entries: &[wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                    buffer: &star_uniform,
                    offset: 0,
                    size: None,
                }),
            }],
        });
        let sky_bind_group = create_sky_bind_group(device, queue, &sky_bgl, &sky_uniform, sky_dir);

        let ship_mesh = scene::ship_mesh();
        let ship_vertex_count = ship_mesh.len() as u32;
        let ship_vertices = create_vertex_buffer(
            device,
            queue,
            "oncraft-ship-vertices",
            bytemuck::cast_slice(&ship_mesh),
        );
        let (sphere_vertices, sphere_indices) =
            scene::sphere_mesh(scene::SPHERE_SEGMENTS, scene::SPHERE_RINGS);
        let sphere = MeshBuffers::new(
            device,
            queue,
            "oncraft-sphere",
            &sphere_vertices,
            &sphere_indices,
        );
        let ring = scene::ring_mesh(scene::RING_SEGMENTS);
        let ring_vertices = create_vertex_buffer(
            device,
            queue,
            "oncraft-ring-vertices",
            bytemuck::cast_slice(&ring),
        );
        // Кольца планет: широкий аннулус (внешний радиус 2.0 R, внутренний
        // 1.1 R) — Сатурн и будущие кольцевые миры.
        let planet_ring = scene::annulus_mesh(scene::RING_SEGMENTS, 0.55);
        let planet_ring_vertices = create_vertex_buffer(
            device,
            queue,
            "oncraft-planet-ring-vertices",
            bytemuck::cast_slice(&planet_ring),
        );
        // Круги орбит: line-list единичной окружности, радиус — из инстанса.
        let orbit_circle = scene::circle_line_mesh(scene::RING_SEGMENTS);
        let orbit_vertices = create_vertex_buffer(
            device,
            queue,
            "oncraft-orbit-vertices",
            bytemuck::cast_slice(&orbit_circle),
        );

        let cloud = cloud::CloudRenderer::new(
            device,
            queue,
            color_format,
            HDR_FORMAT,
            cloud::cloud_target_size(size[0], size[1]),
        );
        let weather_view = cloud
            .weather_texture()
            .create_view(&wgpu::TextureViewDescriptor::default());
        let cloud2d = cloud2d::Cloud2dRenderer::new(
            device,
            color_format,
            HDR_FORMAT,
            &scene_bgl,
            &weather_view,
        );

        Self {
            scene_bgl,
            sky_bgl,
            earth_bgl: earth_bgl.clone(),
            scene_uniform,
            sky_uniform,
            scene_bind_group,
            sky_bind_group,
            ship_vertices,
            ship_vertex_count,
            ship_instances: InstanceBuffer::new(
                device,
                "oncraft-ship-instances",
                INITIAL_INSTANCE_CAPACITY,
                instance_batch::SHIP_INSTANCE_BYTES,
            ),
            sphere,
            ring_vertices,
            ring_vertex_count: ring.len() as u32,
            planet_ring_vertices,
            planet_ring_vertex_count: planet_ring.len() as u32,
            planet_ring_instances: InstanceBuffer::new(
                device,
                "oncraft-planet-ring-instances",
                INITIAL_BODY_CAPACITY,
                body_batch::BODY_INSTANCE_BYTES,
            ),
            body_instances: InstanceBuffer::new(
                device,
                "oncraft-body-instances",
                INITIAL_BODY_CAPACITY,
                body_batch::BODY_INSTANCE_BYTES,
            ),
            jump_instances: InstanceBuffer::new(
                device,
                "oncraft-jump-instances",
                INITIAL_BODY_CAPACITY,
                body_batch::BODY_INSTANCE_BYTES,
            ),
            earth: create_earth_resources(device, queue, &earth_bgl, models_dir),
            earth_instances: InstanceBuffer::new(
                device,
                "oncraft-earth-instances",
                INITIAL_BODY_CAPACITY,
                body_batch::BODY_INSTANCE_BYTES,
            ),
            star_bgl,
            star_uniform,
            star_bind_group,
            star_instances: InstanceBuffer::new(
                device,
                "oncraft-star-instances",
                INITIAL_BODY_CAPACITY,
                body_batch::BODY_INSTANCE_BYTES,
            ),
            orbit_vertices,
            orbit_vertex_count: orbit_circle.len() as u32,
            orbit_instances: InstanceBuffer::new(
                device,
                "oncraft-orbit-instances",
                INITIAL_BODY_CAPACITY,
                body_batch::BODY_INSTANCE_BYTES,
            ),
            cloud,
            cloud2d,
        }
    }
}

fn create_earth_bgl(device: &wgpu::Device) -> wgpu::BindGroupLayout {
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("oncraft-earth-bgl"),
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
                ty: wgpu::BindingType::Texture {
                    sample_type: wgpu::TextureSampleType::Float { filterable: true },
                    view_dimension: wgpu::TextureViewDimension::D2,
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
        ],
    })
}

fn create_sampler(device: &wgpu::Device) -> wgpu::Sampler {
    device.create_sampler(&wgpu::SamplerDescriptor {
        label: Some("oncraft-planet-sampler"),
        address_mode_u: wgpu::AddressMode::Repeat,
        address_mode_v: wgpu::AddressMode::ClampToEdge,
        address_mode_w: wgpu::AddressMode::ClampToEdge,
        mag_filter: wgpu::FilterMode::Linear,
        min_filter: wgpu::FilterMode::Linear,
        mipmap_filter: wgpu::MipmapFilterMode::Linear,
        // Эталон сэмплирует планету с анизотропией: на шаре у горизонта
        // тексели сжаты сильнее всего, и без этого они «звенят».
        anisotropy_clamp: 4,
        ..Default::default()
    })
}

/// Сэмплер атласов неба: U повторяется по долготе, V прижат к полюсам.
fn create_sky_sampler(device: &wgpu::Device) -> wgpu::Sampler {
    device.create_sampler(&wgpu::SamplerDescriptor {
        label: Some("oncraft-sky-sampler"),
        address_mode_u: wgpu::AddressMode::Repeat,
        address_mode_v: wgpu::AddressMode::ClampToEdge,
        address_mode_w: wgpu::AddressMode::ClampToEdge,
        mag_filter: wgpu::FilterMode::Linear,
        min_filter: wgpu::FilterMode::Linear,
        mipmap_filter: wgpu::MipmapFilterMode::Linear,
        ..Default::default()
    })
}

/// Сэмплер галактики: атлас не повторяется ни по одной оси.
fn create_galaxy_sampler(device: &wgpu::Device) -> wgpu::Sampler {
    device.create_sampler(&wgpu::SamplerDescriptor {
        label: Some("oncraft-galaxy-sampler"),
        address_mode_u: wgpu::AddressMode::ClampToEdge,
        address_mode_v: wgpu::AddressMode::ClampToEdge,
        address_mode_w: wgpu::AddressMode::ClampToEdge,
        mag_filter: wgpu::FilterMode::Linear,
        min_filter: wgpu::FilterMode::Linear,
        mipmap_filter: wgpu::MipmapFilterMode::Linear,
        ..Default::default()
    })
}

/// Создать атлас неба с полной мип-цепью (box-фильтр на CPU).
fn create_layered_texture(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    label: &str,
    asset: &model_asset::TextureAsset,
) -> wgpu::TextureView {
    create_mip_texture(
        device,
        queue,
        label,
        asset,
        wgpu::TextureFormat::Rgba8UnormSrgb,
    )
}

/// Пять атласов неба плюс uniform и два сэмплера.
fn create_sky_bind_group(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    layout: &wgpu::BindGroupLayout,
    uniform: &wgpu::Buffer,
    sky_dir: Option<&Path>,
) -> wgpu::BindGroup {
    let mut assets: [Option<model_asset::TextureAsset>; model_asset::SKY_TEXTURE_FILES.len()] =
        match sky_dir {
            Some(directory) => model_asset::load_layered_sky(directory),
            None => std::array::from_fn(|_| None),
        };
    let placeholder = model_asset::TextureAsset {
        width: 1,
        height: 1,
        rgba: vec![0, 0, 0, 0],
    };
    let views: [wgpu::TextureView; model_asset::SKY_TEXTURE_FILES.len()] =
        std::array::from_fn(|index| {
            let asset = assets[index].take().unwrap_or_else(|| placeholder.clone());
            create_layered_texture(device, queue, model_asset::SKY_TEXTURE_FILES[index], &asset)
        });
    let layered_sampler = create_sky_sampler(device);
    let galaxy_sampler = create_galaxy_sampler(device);
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-sky-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                    buffer: uniform,
                    offset: 0,
                    size: None,
                }),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(&views[0]),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::TextureView(&views[1]),
            },
            wgpu::BindGroupEntry {
                binding: 3,
                resource: wgpu::BindingResource::TextureView(&views[2]),
            },
            wgpu::BindGroupEntry {
                binding: 4,
                resource: wgpu::BindingResource::TextureView(&views[3]),
            },
            wgpu::BindGroupEntry {
                binding: 5,
                resource: wgpu::BindingResource::TextureView(&views[4]),
            },
            wgpu::BindGroupEntry {
                binding: 6,
                resource: wgpu::BindingResource::Sampler(&layered_sampler),
            },
            wgpu::BindGroupEntry {
                binding: 7,
                resource: wgpu::BindingResource::Sampler(&galaxy_sampler),
            },
        ],
    })
}

/// Создать текстуру с полной мип-цепью (box-фильтр на CPU).
///
/// Эталон на JVM отдаёт PNG через `StbTexture`, а тот зовёт
/// `glGenerateMipmap`. Без мипов линейный сэмплер на minification читает
/// только нулевой уровень — отсюда «пиксельная» Земля при движении камеры.
fn create_mip_texture(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    label: &str,
    asset: &model_asset::TextureAsset,
    format: wgpu::TextureFormat,
) -> wgpu::TextureView {
    let levels = model_asset::generate_mip_chain(asset);
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some(label),
        size: wgpu::Extent3d {
            width: asset.width,
            height: asset.height,
            depth_or_array_layers: 1,
        },
        mip_level_count: levels.len() as u32,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    for (level, data) in levels.iter().enumerate() {
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &texture,
                mip_level: level as u32,
                origin: wgpu::Origin3d::ZERO,
                aspect: wgpu::TextureAspect::All,
            },
            &data.rgba,
            wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(data.width * 4),
                rows_per_image: Some(data.height),
            },
            wgpu::Extent3d {
                width: data.width,
                height: data.height,
                depth_or_array_layers: 1,
            },
        );
    }
    texture.create_view(&wgpu::TextureViewDescriptor::default())
}

fn create_earth_resources(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    earth_bgl: &wgpu::BindGroupLayout,
    models_dir: Option<&Path>,
) -> Option<EarthResources> {
    let models_dir = models_dir?;
    let asset = match model_asset::load_earth(models_dir) {
        Ok(asset) => asset,
        Err(error) => {
            eprintln!("earth model unavailable: {error}");
            return None;
        }
    };
    let mesh = MeshBuffers::new(
        device,
        queue,
        "oncraft-earth",
        &asset.model.vertices,
        &asset.model.indices,
    );
    let base = create_mip_texture(
        device,
        queue,
        "oncraft-earth-base",
        &asset.base,
        wgpu::TextureFormat::Rgba8UnormSrgb,
    );
    let night = create_mip_texture(
        device,
        queue,
        "oncraft-earth-night",
        &asset.night,
        wgpu::TextureFormat::Rgba8Unorm,
    );
    let sampler = create_sampler(device);
    let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-earth-bg"),
        layout: earth_bgl,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::TextureView(&base),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(&night),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::Sampler(&sampler),
            },
        ],
    });
    Some(EarthResources { mesh, bind_group })
}

fn create_pipelines(
    device: &wgpu::Device,
    color_format: wgpu::TextureFormat,
    scene_bgl: &wgpu::BindGroupLayout,
    sky_bgl: &wgpu::BindGroupLayout,
    earth_bgl: &wgpu::BindGroupLayout,
    star_bgl: &wgpu::BindGroupLayout,
) -> RenderPipelines {
    let scene_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-scene-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/scene.wgsl").into()),
    });
    let body_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-body-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/body.wgsl").into()),
    });
    let ring_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-ring-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/ring.wgsl").into()),
    });
    let star_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-star-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/star.wgsl").into()),
    });
    let orbit_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-orbit-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/orbit.wgsl").into()),
    });
    let jump_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-jump-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/jump.wgsl").into()),
    });
    let earth_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-earth-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/earth.wgsl").into()),
    });
    let sky_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-sky-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/sky.wgsl").into()),
    });

    let scene_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("oncraft-scene-layout"),
        bind_group_layouts: &[Some(scene_bgl)],
        immediate_size: 0,
    });
    let earth_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("oncraft-earth-layout"),
        bind_group_layouts: &[Some(scene_bgl), Some(earth_bgl)],
        immediate_size: 0,
    });
    let sky_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("oncraft-sky-layout"),
        bind_group_layouts: &[Some(sky_bgl)],
        immediate_size: 0,
    });
    let star_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("oncraft-star-layout"),
        bind_group_layouts: &[Some(scene_bgl), Some(star_bgl)],
        immediate_size: 0,
    });
    let orbit_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("oncraft-orbit-layout"),
        bind_group_layouts: &[Some(scene_bgl)],
        immediate_size: 0,
    });

    let ship_buffers = [Some(vertex_layout()), Some(ship_instance_layout())];
    let body_buffers = [Some(vertex_layout()), Some(body_instance_layout())];

    let scene = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-scene-pipeline"),
        layout: Some(&scene_layout),
        vertex: wgpu::VertexState {
            module: &scene_shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &ship_buffers,
        },
        primitive: wgpu::PrimitiveState::default(),
        depth_stencil: Some(depth_state()),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: &scene_shader,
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
    });

    let bodies = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-body-pipeline"),
        layout: Some(&scene_layout),
        vertex: wgpu::VertexState {
            module: &body_shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &body_buffers,
        },
        primitive: wgpu::PrimitiveState::default(),
        depth_stencil: Some(depth_state()),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: &body_shader,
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
    });

    let jumps = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-jump-pipeline"),
        layout: Some(&scene_layout),
        vertex: wgpu::VertexState {
            module: &jump_shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &body_buffers,
        },
        primitive: wgpu::PrimitiveState::default(),
        depth_stencil: Some(depth_state()),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: &jump_shader,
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
    });

    let earth = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-earth-pipeline"),
        layout: Some(&earth_layout),
        vertex: wgpu::VertexState {
            module: &earth_shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &body_buffers,
        },
        primitive: wgpu::PrimitiveState::default(),
        depth_stencil: Some(depth_state()),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: &earth_shader,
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
    });

    let rings = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-planet-ring-pipeline"),
        layout: Some(&scene_layout),
        vertex: wgpu::VertexState {
            module: &ring_shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &body_buffers,
        },
        primitive: wgpu::PrimitiveState {
            // Кольцо видно с обеих сторон: задняя дуга прячется за планетой
            // по depth-тесту, а не отсекается намоткой.
            cull_mode: None,
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            // Глубину не пишем: кольцо полупрозрачное и не должно
            // отсекать облака и корабли.
            depth_write_enabled: Some(false),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState::default(),
        }),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: &ring_shader,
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
    });

    let stars = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-star-pipeline"),
        layout: Some(&star_layout),
        vertex: wgpu::VertexState {
            module: &star_shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &body_buffers,
        },
        primitive: wgpu::PrimitiveState::default(),
        depth_stencil: Some(depth_state()),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: &star_shader,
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
    });

    let star_glow = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-star-glow-pipeline"),
        layout: Some(&star_layout),
        vertex: wgpu::VertexState {
            module: &star_shader,
            entry_point: Some("vs_glow"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &body_buffers,
        },
        primitive: wgpu::PrimitiveState::default(),
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            // Ореол аддитивный и не пишет глубину.
            depth_write_enabled: Some(false),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState::default(),
        }),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: &star_shader,
            entry_point: Some("fs_glow"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            targets: &[Some(wgpu::ColorTargetState {
                format: color_format,
                blend: Some(wgpu::BlendState {
                    color: wgpu::BlendComponent {
                        src_factor: wgpu::BlendFactor::One,
                        dst_factor: wgpu::BlendFactor::One,
                        operation: wgpu::BlendOperation::Add,
                    },
                    alpha: wgpu::BlendComponent {
                        src_factor: wgpu::BlendFactor::One,
                        dst_factor: wgpu::BlendFactor::One,
                        operation: wgpu::BlendOperation::Add,
                    },
                }),
                write_mask: wgpu::ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    });

    let orbits = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-orbit-pipeline"),
        layout: Some(&orbit_layout),
        vertex: wgpu::VertexState {
            module: &orbit_shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &body_buffers,
        },
        primitive: wgpu::PrimitiveState {
            topology: wgpu::PrimitiveTopology::LineList,
            cull_mode: None,
            ..Default::default()
        },
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            // Линия орбиты только читает глубину: за телами прячется,
            // но ничего не перекрывает для следующих проходов.
            depth_write_enabled: Some(false),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState::default(),
        }),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: &orbit_shader,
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
    });

    let sky = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-sky-pipeline"),
        layout: Some(&sky_layout),
        vertex: wgpu::VertexState {
            module: &sky_shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &[],
        },
        primitive: wgpu::PrimitiveState::default(),
        depth_stencil: None,
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: &sky_shader,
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
    });

    RenderPipelines {
        scene,
        bodies,
        jumps,
        rings,
        stars,
        star_glow,
        orbits,
        earth,
        sky,
    }
}

fn depth_state() -> wgpu::DepthStencilState {
    wgpu::DepthStencilState {
        format: DEPTH_FORMAT,
        depth_write_enabled: Some(true),
        // Тела и корабли могут стоять на одной глубине; стабильный порядок
        // подготовки кадра решает, кто окажется сверху.
        depth_compare: Some(wgpu::CompareFunction::LessEqual),
        stencil: wgpu::StencilState::default(),
        bias: wgpu::DepthBiasState::default(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::render_graph::ResourceKind;
    use crate::shadow::DEFAULT_SHADOW_RESOLUTION;

    #[test]
    fn frame_graph_matches_the_fixed_pass_order() {
        let plan = build_frame_graph(OFFSCREEN_FORMAT, DEFAULT_SHADOW_RESOLUTION);

        assert_eq!(
            vec!["sky", "scene", "clouds", "ships", "shadow", "pbr", "overlay"],
            plan.ordered_names().collect::<Vec<_>>()
        );
        assert_eq!(
            vec![
                FRAME_PASS_SKY,
                FRAME_PASS_SCENE,
                FRAME_PASS_CLOUDS,
                FRAME_PASS_SHIPS,
                FRAME_PASS_SHADOW,
                FRAME_PASS_PBR,
                FRAME_PASS_OVERLAY,
            ],
            plan.pass_indices()
        );
        // Дефолтный граф не знает ни HDR-цели, ни post-узлов.
        assert!(plan.resource_id("hdr-color").is_none());
        assert!(plan.resource_id("ssao-ao").is_none());
        assert!(plan.node_by_name("tonemap").is_none());
        assert!(plan.node_by_name("ssao").is_none());
        assert!(plan.node_by_name("ssao-blur").is_none());
        assert!(plan.node_by_name("bloom").is_none());
        assert_eq!(Ok(()), plan.validate());
    }

    #[test]
    fn hdr_graph_runs_ssao_bloom_tonemap_before_overlay() {
        let plan = build_hdr_frame_graph(OFFSCREEN_FORMAT, DEFAULT_SHADOW_RESOLUTION);
        assert_eq!(
            vec![
                "sky",
                "scene",
                "clouds",
                "ships",
                "shadow",
                "pbr",
                "ssao",
                "ssao-blur",
                "bloom",
                "tonemap",
                "overlay",
            ],
            plan.ordered_names().collect::<Vec<_>>()
        );
        assert_eq!(
            vec![
                FRAME_PASS_SKY,
                FRAME_PASS_SCENE,
                FRAME_PASS_CLOUDS,
                FRAME_PASS_SHIPS,
                FRAME_PASS_SHADOW,
                FRAME_PASS_PBR,
                FRAME_PASS_SSAO,
                FRAME_PASS_SSAO_BLUR,
                FRAME_PASS_BLOOM,
                FRAME_PASS_TONEMAP,
                FRAME_PASS_OVERLAY,
            ],
            plan.pass_indices()
        );

        let hdr = plan.resource_id("hdr-color").expect("hdr-color");
        let ao = plan.resource_id("ssao-ao").expect("ssao-ao");
        let color = plan.resource_id("frame-color").expect("frame-color");
        let depth = plan.resource_id("depth").expect("depth");
        assert_eq!(
            ResourceKind::Texture {
                format: HDR_FORMAT,
                extent: TextureExtent::Target,
            },
            plan.resources()[hdr.index()].kind()
        );
        assert_eq!(
            ResourceKind::Texture {
                format: wgpu::TextureFormat::R8Unorm,
                extent: TextureExtent::Target,
            },
            plan.resources()[ao.index()].kind()
        );

        let pbr = plan.node_by_name("pbr").expect("pbr node");
        assert!(pbr.reads().contains(&hdr));
        assert!(pbr.writes().contains(&hdr));
        assert!(
            !pbr.writes().contains(&color),
            "3D passes must not write the final sRGB target in HDR mode"
        );

        let ssao = plan.node_by_name("ssao").expect("ssao node");
        assert!(ssao.reads().contains(&depth));
        assert!(ssao.writes().contains(&ao));
        let ssao_blur = plan.node_by_name("ssao-blur").expect("ssao-blur node");
        assert!(ssao_blur.reads().contains(&ao));
        assert!(ssao_blur.reads().contains(&hdr));
        assert!(ssao_blur.writes().contains(&hdr));
        let bloom = plan.node_by_name("bloom").expect("bloom node");
        assert!(bloom.reads().contains(&hdr));
        assert!(bloom.writes().contains(&hdr));

        let tonemap = plan.node_by_name("tonemap").expect("tonemap node");
        assert!(tonemap.reads().contains(&hdr));
        assert!(tonemap.writes().contains(&color));

        let overlay = plan.node_by_name("overlay").expect("overlay node");
        assert!(overlay.reads().contains(&color));
        assert!(
            !overlay.reads().contains(&hdr),
            "HUD must stay on the final sRGB target"
        );

        let names: Vec<&str> = plan.ordered_names().collect();
        let position = |name: &str| {
            names
                .iter()
                .position(|candidate| *candidate == name)
                .unwrap_or_else(|| panic!("{name} missing from {names:?}"))
        };
        assert!(position("pbr") < position("ssao"));
        assert!(position("ssao") < position("ssao-blur"));
        assert!(position("ssao-blur") < position("bloom"));
        assert!(position("bloom") < position("tonemap"));
        assert!(position("tonemap") < position("overlay"));
        assert_eq!(Ok(()), plan.validate());
    }

    #[test]
    fn fxaa_graph_runs_after_the_last_ldr_writer_before_overlay() {
        for (hdr, terrain) in [(false, false), (false, true), (true, false), (true, true)] {
            let plan = build_graph(
                OFFSCREEN_FORMAT,
                hdr,
                DEFAULT_SHADOW_RESOLUTION,
                terrain,
                true,
                false,
                false,
                false,
                false,
                false,
            );
            assert_eq!(Ok(()), plan.validate());
            let names: Vec<&str> = plan.ordered_names().collect();
            let position = |name: &str| {
                names
                    .iter()
                    .position(|candidate| *candidate == name)
                    .unwrap_or_else(|| panic!("{name} missing from {names:?}"))
            };
            let color = plan.resource_id("frame-color").expect("frame-color");
            let ldr = plan.resource_id("ldr-color").expect("ldr-color");
            let fxaa = plan.node_by_name("fxaa").expect("fxaa node");
            assert!(fxaa.reads().contains(&ldr));
            assert!(fxaa.writes().contains(&color));
            assert!(position("fxaa") < position("overlay"));

            if hdr {
                let hdr_color = plan.resource_id("hdr-color").expect("hdr-color");
                let tonemap = plan.node_by_name("tonemap").expect("tonemap node");
                assert!(tonemap.reads().contains(&hdr_color));
                assert!(tonemap.writes().contains(&ldr));
                assert!(
                    !tonemap.writes().contains(&color),
                    "FXAA needs the tonemapped LDR image, not the final target"
                );
                assert!(position("tonemap") < position("fxaa"));
            } else {
                let pbr = plan.node_by_name("pbr").expect("pbr node");
                assert!(pbr.writes().contains(&ldr));
                assert!(
                    !pbr.writes().contains(&color),
                    "with FXAA the sRGB 3D passes write the LDR scratch target"
                );
                assert!(position("pbr") < position("fxaa"));
            }

            // The default variant of the same graph has no FXAA node or LDR
            // target, which is what keeps default frames byte-identical.
            let default = build_graph(
                OFFSCREEN_FORMAT,
                hdr,
                DEFAULT_SHADOW_RESOLUTION,
                terrain,
                false,
                false,
                false,
                false,
                false,
                false,
            );
            assert!(default.node_by_name("fxaa").is_none());
            assert!(default.resource_id("ldr-color").is_none());
        }
    }

    #[test]
    fn taa_graph_runs_after_the_ldr_writer_and_before_fxaa_overlay() {
        for (hdr, terrain, fxaa) in [
            (false, false, false),
            (false, true, false),
            (true, false, false),
            (true, true, false),
            (false, false, true),
            (true, true, true),
        ] {
            let plan = build_graph(
                OFFSCREEN_FORMAT,
                hdr,
                DEFAULT_SHADOW_RESOLUTION,
                terrain,
                fxaa,
                false,
                true,
                false,
                false,
                false,
            );
            assert_eq!(Ok(()), plan.validate());
            let names: Vec<&str> = plan.ordered_names().collect();
            let position = |name: &str| {
                names
                    .iter()
                    .position(|candidate| *candidate == name)
                    .unwrap_or_else(|| panic!("{name} missing from {names:?}"))
            };
            let color = plan.resource_id("frame-color").expect("frame-color");
            let ldr = plan.resource_id("ldr-color").expect("ldr-color");
            let taa_color = plan.resource_id("taa-color").expect("taa-color");
            let depth = plan.resource_id("depth").expect("depth");
            let taa = plan.node_by_name("taa").expect("taa node");
            assert!(taa.reads().contains(&ldr));
            assert!(taa.reads().contains(&depth));
            assert!(taa.writes().contains(&taa_color));
            assert_eq!(
                !fxaa,
                taa.writes().contains(&color),
                "TAA writes frame-color only when FXAA does not follow"
            );
            assert!(position("taa") < position("overlay"));
            if hdr {
                assert!(position("tonemap") < position("taa"));
            } else {
                assert!(position("pbr") < position("taa"));
            }
            if fxaa {
                let fxaa_node = plan.node_by_name("fxaa").expect("fxaa node");
                assert!(fxaa_node.reads().contains(&taa_color));
                assert!(fxaa_node.writes().contains(&color));
                assert!(position("taa") < position("fxaa"));
            } else {
                assert!(plan.node_by_name("fxaa").is_none());
            }

            let default = build_graph(
                OFFSCREEN_FORMAT,
                hdr,
                DEFAULT_SHADOW_RESOLUTION,
                terrain,
                fxaa,
                false,
                false,
                false,
                false,
                false,
            );
            assert!(default.node_by_name("taa").is_none());
            assert!(default.resource_id("taa-color").is_none());
        }
    }

    #[test]
    fn particle_graph_runs_after_pbr_before_post_and_fxaa() {
        for (hdr, terrain, fxaa) in [
            (false, false, false),
            (false, true, false),
            (false, false, true),
            (true, false, false),
            (true, true, false),
            (true, true, true),
        ] {
            let plan = build_graph(
                OFFSCREEN_FORMAT,
                hdr,
                DEFAULT_SHADOW_RESOLUTION,
                terrain,
                fxaa,
                true,
                false,
                false,
                false,
                false,
            );
            assert_eq!(Ok(()), plan.validate());
            let names: Vec<&str> = plan.ordered_names().collect();
            let position = |name: &str| {
                names
                    .iter()
                    .position(|candidate| *candidate == name)
                    .unwrap_or_else(|| panic!("{name} missing from {names:?}"))
            };
            let color = if hdr {
                plan.resource_id("hdr-color").expect("hdr-color")
            } else if fxaa {
                plan.resource_id("ldr-color").expect("ldr-color")
            } else {
                plan.resource_id("frame-color").expect("frame-color")
            };
            let depth = plan.resource_id("depth").expect("depth");
            let particles = plan.node_by_name("particles").expect("particles node");
            assert!(particles.reads().contains(&color));
            assert!(particles.reads().contains(&depth));
            assert!(particles.writes().contains(&color));
            assert!(
                !particles.writes().contains(&depth),
                "particles must not write scene depth"
            );

            assert!(position("pbr") < position("particles"));
            assert!(position("ships") < position("particles"));
            if terrain {
                assert!(position("terrain") < position("particles"));
            }
            if hdr {
                assert!(position("particles") < position("ssao"));
                assert!(position("particles") < position("tonemap"));
            }
            if fxaa {
                assert!(position("particles") < position("fxaa"));
            }
            assert!(position("particles") < position("overlay"));

            // The same graph without the opt-in keeps the old node list.
            let default = build_graph(
                OFFSCREEN_FORMAT,
                hdr,
                DEFAULT_SHADOW_RESOLUTION,
                terrain,
                fxaa,
                false,
                false,
                false,
                false,
                false,
            );
            assert!(default.node_by_name("particles").is_none());
        }
    }

    #[test]
    fn skinned_graph_runs_after_pbr_before_particles_and_post() {
        for (hdr, terrain) in [(false, false), (false, true), (true, false), (true, true)] {
            let plan = build_graph(
                OFFSCREEN_FORMAT,
                hdr,
                DEFAULT_SHADOW_RESOLUTION,
                terrain,
                false,
                true,
                false,
                false,
                false,
                true,
            );
            assert_eq!(Ok(()), plan.validate());
            let names: Vec<&str> = plan.ordered_names().collect();
            let position = |name: &str| {
                names
                    .iter()
                    .position(|candidate| *candidate == name)
                    .unwrap_or_else(|| panic!("{name} missing from {names:?}"))
            };
            let skinned = plan.node_by_name("skinned").expect("skinned node");
            let color = if hdr {
                plan.resource_id("hdr-color").expect("hdr-color")
            } else {
                plan.resource_id("frame-color").expect("frame-color")
            };
            let depth = plan.resource_id("depth").expect("depth");
            assert!(skinned.reads().contains(&color));
            assert!(skinned.reads().contains(&depth));
            assert!(skinned.writes().contains(&color));
            assert!(skinned.writes().contains(&depth));
            assert!(position("pbr") < position("skinned"));
            assert!(position("skinned") < position("particles"));
            if hdr {
                assert!(position("skinned") < position("ssao"));
                assert!(position("skinned") < position("tonemap"));
            }
            assert!(position("skinned") < position("overlay"));

            let default = build_graph(
                OFFSCREEN_FORMAT,
                hdr,
                DEFAULT_SHADOW_RESOLUTION,
                terrain,
                false,
                true,
                false,
                false,
                false,
                false,
            );
            assert!(default.node_by_name("skinned").is_none());
        }
    }

    #[test]
    fn terrain_graph_inserts_terrain_after_ships_before_shadow() {
        for plan in [
            build_terrain_frame_graph(OFFSCREEN_FORMAT, DEFAULT_SHADOW_RESOLUTION),
            build_terrain_hdr_frame_graph(OFFSCREEN_FORMAT, DEFAULT_SHADOW_RESOLUTION),
        ] {
            let names: Vec<&str> = plan.ordered_names().collect();
            let position = |name: &str| {
                names
                    .iter()
                    .position(|candidate| *candidate == name)
                    .unwrap_or_else(|| panic!("{name} missing from {names:?}"))
            };
            assert!(position("ships") < position("terrain"));
            assert!(position("terrain") < position("shadow"));
            assert!(position("shadow") < position("pbr"));
            assert_eq!(Ok(()), plan.validate());

            let color = if plan.node_by_name("tonemap").is_some() {
                plan.resource_id("hdr-color").expect("hdr-color")
            } else {
                plan.resource_id("frame-color").expect("frame-color")
            };
            let depth = plan.resource_id("depth").expect("depth");
            let terrain = plan.node_by_name("terrain").expect("terrain node");
            assert!(terrain.reads().contains(&color));
            assert!(terrain.reads().contains(&depth));
            assert!(terrain.writes().contains(&color));
            assert!(terrain.writes().contains(&depth));
        }

        // The default graphs keep the exact old node list.
        assert!(
            build_frame_graph(OFFSCREEN_FORMAT, DEFAULT_SHADOW_RESOLUTION)
                .node_by_name("terrain")
                .is_none()
        );
        assert!(
            build_hdr_frame_graph(OFFSCREEN_FORMAT, DEFAULT_SHADOW_RESOLUTION)
                .node_by_name("terrain")
                .is_none()
        );
    }

    #[test]
    fn frame_graph_tracks_the_shared_color_depth_and_shadow_attachments() {
        let plan = build_frame_graph(OFFSCREEN_FORMAT, DEFAULT_SHADOW_RESOLUTION);
        let color = plan.resource_id("frame-color").expect("frame-color");
        let depth = plan.resource_id("depth").expect("depth");
        let shadow_map = plan.resource_id("shadow-map").expect("shadow-map");

        assert!(!plan.resources()[color.index()].is_transient());
        assert!(plan.node_by_name("scene").unwrap().reads().contains(&color));
        assert!(plan
            .node_by_name("scene")
            .unwrap()
            .writes()
            .contains(&depth));
        assert!(plan.node_by_name("ships").unwrap().reads().contains(&depth));
        let shadow = plan.node_by_name("shadow").expect("shadow node");
        assert!(shadow.writes().contains(&shadow_map));
        assert!(
            !shadow.writes().contains(&color),
            "the shadow pass must be depth-only"
        );
        assert!(
            !shadow.writes().contains(&depth),
            "the shadow pass owns its own depth array"
        );
        let pbr = plan.node_by_name("pbr").expect("pbr node");
        assert!(pbr.reads().contains(&color));
        assert!(pbr.reads().contains(&depth));
        assert!(pbr.reads().contains(&shadow_map));
        assert!(pbr.writes().contains(&color));
        assert!(pbr.writes().contains(&depth));
        assert!(plan
            .node_by_name("overlay")
            .unwrap()
            .reads()
            .contains(&color));

        assert_eq!(
            ResourceKind::Texture {
                format: DEPTH_FORMAT,
                extent: TextureExtent::Fixed {
                    width: DEFAULT_SHADOW_RESOLUTION,
                    height: DEFAULT_SHADOW_RESOLUTION,
                },
            },
            plan.resources()[shadow_map.index()].kind()
        );

        // Shadow map, HDR, SSAO and bloom targets are external (owned by the
        // renderer); the graph allocates no transient resources.
        assert_eq!(0, plan.transient_resources().count());
    }

    #[test]
    fn shadow_node_runs_after_scene_and_ships_before_pbr() {
        for plan in [
            build_frame_graph(OFFSCREEN_FORMAT, DEFAULT_SHADOW_RESOLUTION),
            build_hdr_frame_graph(OFFSCREEN_FORMAT, DEFAULT_SHADOW_RESOLUTION),
        ] {
            let names: Vec<&str> = plan.ordered_names().collect();
            let shadow = names
                .iter()
                .position(|name| *name == "shadow")
                .expect("shadow");
            let ships = names
                .iter()
                .position(|name| *name == "ships")
                .expect("ships");
            let pbr = names.iter().position(|name| *name == "pbr").expect("pbr");
            assert!(ships < shadow, "shadow follows the opaque scene/ships");
            assert!(shadow < pbr, "pbr must sample the completed shadow map");
        }
    }

    #[test]
    fn pbr_node_runs_after_opaque_scene_and_before_overlay() {
        let plan = build_frame_graph(OFFSCREEN_FORMAT, DEFAULT_SHADOW_RESOLUTION);
        let names: Vec<&str> = plan.ordered_names().collect();
        let pbr = names.iter().position(|name| *name == "pbr").expect("pbr");
        let ships = names
            .iter()
            .position(|name| *name == "ships")
            .expect("ships");
        let overlay = names
            .iter()
            .position(|name| *name == "overlay")
            .expect("overlay");
        assert!(ships < pbr, "pbr must see the depth written by ships");
        assert!(pbr < overlay, "HUD must stay on top of PBR");
    }
}
