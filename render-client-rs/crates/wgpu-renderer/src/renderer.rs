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
use std::time::Instant;

use oncraft_client_core::{FrameTimings, PreparedFrame, PresentationModel, ViewDescription};

use crate::body_batch;
use crate::device::{create_instance, AdapterChoice, RendererOptions};
use crate::error::RenderError;
use crate::instance_batch;
use crate::overlay::{self, OverlayVertex, OVERLAY_VERTEX_BYTES};
use crate::scene::{self, SceneUniform, SHIP_VERTEX_COUNT};
use crate::sky::{self, SkyUniform};
use crate::text::{self, GlyphAtlas};

pub const DEPTH_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Depth32Float;
const OFFSCREEN_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8UnormSrgb;
const INITIAL_INSTANCE_CAPACITY: usize = 64;
const INITIAL_BODY_CAPACITY: usize = 64;
const BODY_VERTEX_COUNT: u32 = 6;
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
    sky: wgpu::RenderPipeline,
}

struct RenderResources {
    scene_bgl: wgpu::BindGroupLayout,
    sky_bgl: wgpu::BindGroupLayout,
    scene_uniform: wgpu::Buffer,
    sky_uniform: wgpu::Buffer,
    scene_bind_group: wgpu::BindGroup,
    sky_bind_group: wgpu::BindGroup,
    vertices: wgpu::Buffer,
    instances: wgpu::Buffer,
    instance_capacity: usize,
    bodies: wgpu::Buffer,
    body_capacity: usize,
}

enum RenderTarget {
    Surface {
        surface: wgpu::Surface<'static>,
        config: wgpu::SurfaceConfiguration,
    },
    Offscreen {
        _texture: wgpu::Texture,
    },
}

struct DepthTarget {
    _texture: wgpu::Texture,
    view: wgpu::TextureView,
}

/// Единственный тип, владеющий GPU-ресурсами.
pub struct WgpuRenderer {
    adapter: AdapterChoice,
    device: wgpu::Device,
    queue: wgpu::Queue,
    lifecycle: RenderLifecycle,
    pipelines: RenderPipelines,
    resources: RenderResources,
    target: RenderTarget,
    depth: DepthTarget,
    overlay: OverlayGpu,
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
        let (device, queue) = request_device(&adapter)?;
        let adapter = AdapterChoice::from_adapter(&adapter);

        let target = RenderTarget::Offscreen {
            _texture: create_texture(
                &device,
                "oncraft-offscreen",
                OFFSCREEN_FORMAT,
                width,
                height,
                wgpu::TextureUsages::RENDER_ATTACHMENT,
            ),
        };
        let depth = DepthTarget::new(&device, width, height);
        let resources = RenderResources::new(&device, &queue);
        let pipelines = create_pipelines(
            &device,
            OFFSCREEN_FORMAT,
            &resources.scene_bgl,
            &resources.sky_bgl,
        );
        let overlay = OverlayGpu::new(&device, &queue, OFFSCREEN_FORMAT)?;

        Ok(Self {
            adapter,
            device,
            queue,
            lifecycle,
            pipelines,
            resources,
            target,
            depth,
            overlay,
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
        let (device, queue) = request_device(&adapter)?;
        let adapter_choice = AdapterChoice::from_adapter(&adapter);

        let capabilities = surface.get_capabilities(&adapter);
        let format = capabilities
            .formats
            .iter()
            .copied()
            .find(wgpu::TextureFormat::is_srgb)
            .or_else(|| capabilities.formats.first().copied())
            .ok_or_else(|| RenderError::CreateSurface("surface has no formats".to_string()))?;
        let config = wgpu::SurfaceConfiguration {
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT,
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
        let resources = RenderResources::new(&device, &queue);
        let pipelines = create_pipelines(&device, format, &resources.scene_bgl, &resources.sky_bgl);
        let overlay = OverlayGpu::new(&device, &queue, format)?;

        Ok(Self {
            adapter: adapter_choice,
            device,
            queue,
            lifecycle,
            pipelines,
            resources,
            target: RenderTarget::Surface { surface, config },
            depth,
            overlay,
        })
    }

    pub fn adapter_choice(&self) -> &AdapterChoice {
        &self.adapter
    }

    pub fn size(&self) -> [u32; 2] {
        self.lifecycle.size()
    }

    pub fn frame_index(&self) -> u64 {
        self.lifecycle.frame_index()
    }

    pub fn is_shut_down(&self) -> bool {
        self.lifecycle.is_shut_down()
    }

    /// Нарисовать кадр без оверлея.
    pub fn render(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
    ) -> Result<FrameTimings, RenderError> {
        self.render_with_presentation(frame, view, None)
    }

    /// Нарисовать кадр и, если передана модель, текст HUD поверх сцены.
    pub fn render_with_presentation(
        &mut self,
        frame: &PreparedFrame,
        view: &ViewDescription,
        presentation: Option<&PresentationModel>,
    ) -> Result<FrameTimings, RenderError> {
        self.lifecycle.next_frame()?;
        let started = Instant::now();

        if view.render_size != self.lifecycle.size() {
            self.resize(view.render_size[0], view.render_size[1])?;
        }

        let view_proj = scene::view_projection(&view.current);
        let scene_uniform = SceneUniform {
            view_proj: view_proj.to_cols_array_2d(),
        };
        self.queue.write_buffer(
            &self.resources.scene_uniform,
            0,
            bytemuck::bytes_of(&scene_uniform),
        );
        let sky_uniform = sky::sky_uniform(&view.current, view.elapsed_seconds);
        self.queue.write_buffer(
            &self.resources.sky_uniform,
            0,
            bytemuck::bytes_of(&sky_uniform),
        );

        let instances = instance_batch::pack_ships(&frame.visible);
        self.ensure_instance_capacity(instances.len());
        if !instances.is_empty() {
            self.queue.write_buffer(
                &self.resources.instances,
                0,
                instance_batch::as_bytes(&instances),
            );
        }

        let bodies = body_batch::pack_bodies(&frame.bodies);
        self.ensure_body_capacity(bodies.len());
        if !bodies.is_empty() {
            self.queue
                .write_buffer(&self.resources.bodies, 0, body_batch::as_bytes(&bodies));
        }

        let surface_frame = self.acquire_surface_texture()?;
        let color_view = match (&surface_frame, &self.target) {
            (Some(surface_texture), _) => surface_texture
                .texture
                .create_view(&wgpu::TextureViewDescriptor::default()),
            (None, RenderTarget::Offscreen { _texture, .. }) => {
                _texture.create_view(&wgpu::TextureViewDescriptor::default())
            }
            (None, RenderTarget::Surface { .. }) => {
                return Err(RenderError::CreateSurface(
                    "surface frame was not acquired".to_string(),
                ))
            }
        };

        let mut encoder = self
            .device
            .create_command_encoder(&wgpu::CommandEncoderDescriptor {
                label: Some("oncraft-frame"),
            });
        self.encode_sky_pass(&mut encoder, &color_view);
        self.encode_scene_pass(&mut encoder, &color_view, bodies.len(), instances.len());
        let mut overlay_frame = overlay::build_body_labels(
            &frame.bodies,
            &view.current,
            self.lifecycle.size(),
            self.overlay.atlas(),
        );
        if let Some(model) = presentation {
            overlay_frame.append(overlay::build_overlay(
                model,
                self.lifecycle.size(),
                self.overlay.atlas(),
            ));
        }
        if overlay_frame.vertices.is_empty() {
            self.overlay.clear();
        } else {
            self.overlay
                .prepare(&self.device, &self.queue, &overlay_frame.vertices);
            self.encode_overlay_pass(&mut encoder, &color_view);
        }
        self.queue.submit(Some(encoder.finish()));
        if let Some(surface_texture) = surface_frame {
            self.queue.present(surface_texture);
        }

        Ok(FrameTimings {
            cpu_submit_ms: started.elapsed().as_secs_f64() * 1000.0,
            // GPU-таймеры появятся только вместе с TIMESTAMP_QUERY и A/B.
            // Пустая карта честнее нулевых значений.
            gpu_pass_ms: BTreeMap::new(),
        })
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
        if !self.overlay.has_vertices() {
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
        self.overlay.draw(&mut pass);
    }

    fn encode_sky_pass(&self, encoder: &mut wgpu::CommandEncoder, color_view: &wgpu::TextureView) {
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
        pass.set_pipeline(&self.pipelines.sky);
        pass.set_bind_group(0, &self.resources.sky_bind_group, &[]);
        pass.draw(0..3, 0..1);
    }

    fn encode_scene_pass(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        body_count: usize,
        instance_count: usize,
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
        // Тела рисуются до кораблей: они на z=0.5 и не перекрывают игрока.
        if body_count > 0 {
            pass.set_pipeline(&self.pipelines.bodies);
            pass.set_bind_group(0, &self.resources.scene_bind_group, &[]);
            pass.set_vertex_buffer(0, self.resources.bodies.slice(..));
            pass.draw(0..BODY_VERTEX_COUNT, 0..body_count as u32);
        }
        if instance_count == 0 {
            return;
        }
        pass.set_pipeline(&self.pipelines.scene);
        pass.set_bind_group(0, &self.resources.scene_bind_group, &[]);
        pass.set_vertex_buffer(0, self.resources.vertices.slice(..));
        pass.set_vertex_buffer(1, self.resources.instances.slice(..));
        pass.draw(0..SHIP_VERTEX_COUNT, 0..instance_count as u32);
    }

    fn ensure_instance_capacity(&mut self, needed: usize) {
        if needed <= self.resources.instance_capacity {
            return;
        }
        let capacity = needed.next_power_of_two().max(INITIAL_INSTANCE_CAPACITY);
        self.resources.instances = create_instance_buffer(&self.device, capacity);
        self.resources.instance_capacity = capacity;
    }

    fn ensure_body_capacity(&mut self, needed: usize) {
        if needed <= self.resources.body_capacity {
            return;
        }
        let capacity = needed.next_power_of_two().max(INITIAL_BODY_CAPACITY);
        self.resources.bodies = create_body_buffer(&self.device, capacity);
        self.resources.body_capacity = capacity;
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
            RenderTarget::Offscreen { _texture } => {
                *_texture = create_texture(
                    &self.device,
                    "oncraft-offscreen",
                    OFFSCREEN_FORMAT,
                    width,
                    height,
                    wgpu::TextureUsages::RENDER_ATTACHMENT,
                );
            }
        }
        self.depth = DepthTarget::new(&self.device, width, height);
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
        self.lifecycle.reset_history()
    }

    /// Остановить рендерер. Повторный вызов безопасен.
    pub fn shutdown(&mut self) {
        self.lifecycle.shutdown();
    }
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
}

impl OverlayGpu {
    fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
    ) -> Result<Self, RenderError> {
        let atlas = GlyphAtlas::embedded(text::DEFAULT_FONT_PX)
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

        let vertices = create_overlay_buffer(device, INITIAL_OVERLAY_VERTICES);
        Ok(Self {
            atlas,
            _texture: texture,
            pipeline,
            bind_group,
            vertices,
            capacity: INITIAL_OVERLAY_VERTICES,
            count: 0,
        })
    }

    fn atlas(&self) -> &GlyphAtlas {
        &self.atlas
    }

    fn has_vertices(&self) -> bool {
        self.count > 0
    }

    fn clear(&mut self) {
        self.count = 0;
    }

    fn prepare(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, vertices: &[OverlayVertex]) {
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
    }

    fn draw(&self, pass: &mut wgpu::RenderPass<'_>) {
        pass.set_pipeline(&self.pipeline);
        pass.set_bind_group(0, &self.bind_group, &[]);
        pass.set_vertex_buffer(0, self.vertices.slice(..));
        pass.draw(0..self.count, 0..1);
    }
}

fn create_overlay_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-overlay-vertices"),
        size: (capacity * OVERLAY_VERTEX_BYTES) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn request_adapter(
    instance: &wgpu::Instance,
    options: &RendererOptions,
    surface: Option<&wgpu::Surface<'_>>,
) -> Result<wgpu::Adapter, RenderError> {
    pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: options.power_preference,
        force_fallback_adapter: false,
        compatible_surface: surface,
        apply_limit_buckets: false,
    }))
    .map_err(RenderError::from)
}

fn request_device(adapter: &wgpu::Adapter) -> Result<(wgpu::Device, wgpu::Queue), RenderError> {
    pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("oncraft-wgpu"),
        required_features: wgpu::Features::empty(),
        required_limits: wgpu::Limits::default(),
        experimental_features: wgpu::ExperimentalFeatures::disabled(),
        memory_hints: wgpu::MemoryHints::Performance,
        trace: wgpu::Trace::Off,
    }))
    .map_err(RenderError::from)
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
            wgpu::TextureUsages::RENDER_ATTACHMENT,
        );
        let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
        Self {
            _texture: texture,
            view,
        }
    }
}

fn create_instance_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-ship-instances"),
        size: (capacity * instance_batch::SHIP_INSTANCE_BYTES) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

fn create_body_buffer(device: &wgpu::Device, capacity: usize) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-body-instances"),
        size: (capacity * body_batch::BODY_INSTANCE_BYTES) as u64,
        usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

const SHIP_VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 1] = [wgpu::VertexAttribute {
    format: wgpu::VertexFormat::Float32x2,
    offset: 0,
    shader_location: 0,
}];

const SHIP_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 5] = [
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 0,
        shader_location: 1,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 16,
        shader_location: 2,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 32,
        shader_location: 3,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 48,
        shader_location: 4,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 64,
        shader_location: 5,
    },
];

impl RenderResources {
    fn new(device: &wgpu::Device, queue: &wgpu::Queue) -> Self {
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
                visibility: wgpu::ShaderStages::VERTEX,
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
        });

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
        let sky_bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-sky-bg"),
            layout: &sky_bgl,
            entries: &[wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                    buffer: &sky_uniform,
                    offset: 0,
                    size: None,
                }),
            }],
        });

        let vertices = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-ship-vertices"),
            size: std::mem::size_of_val(&scene::SHIP_VERTICES) as u64,
            usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        // Вершины корабля неизменны: заливаются один раз при создании.
        queue.write_buffer(&vertices, 0, bytemuck::cast_slice(&scene::SHIP_VERTICES));
        let instances = create_instance_buffer(device, INITIAL_INSTANCE_CAPACITY);
        let bodies = create_body_buffer(device, INITIAL_BODY_CAPACITY);

        Self {
            scene_bgl,
            sky_bgl,
            scene_uniform,
            sky_uniform,
            scene_bind_group,
            sky_bind_group,
            vertices,
            instances,
            instance_capacity: INITIAL_INSTANCE_CAPACITY,
            bodies,
            body_capacity: INITIAL_BODY_CAPACITY,
        }
    }
}

fn create_pipelines(
    device: &wgpu::Device,
    color_format: wgpu::TextureFormat,
    scene_bgl: &wgpu::BindGroupLayout,
    sky_bgl: &wgpu::BindGroupLayout,
) -> RenderPipelines {
    let scene_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-scene-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/scene.wgsl").into()),
    });
    let body_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-body-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/body.wgsl").into()),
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
    let sky_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("oncraft-sky-layout"),
        bind_group_layouts: &[Some(sky_bgl)],
        immediate_size: 0,
    });

    let vertex_buffers = [
        Some(wgpu::VertexBufferLayout {
            array_stride: scene::VERTEX_BYTES as u64,
            step_mode: wgpu::VertexStepMode::Vertex,
            attributes: &SHIP_VERTEX_ATTRIBUTES,
        }),
        Some(wgpu::VertexBufferLayout {
            array_stride: instance_batch::SHIP_INSTANCE_BYTES as u64,
            step_mode: wgpu::VertexStepMode::Instance,
            attributes: &SHIP_INSTANCE_ATTRIBUTES,
        }),
    ];

    let scene = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some("oncraft-scene-pipeline"),
        layout: Some(&scene_layout),
        vertex: wgpu::VertexState {
            module: &scene_shader,
            entry_point: Some("vs_main"),
            compilation_options: wgpu::PipelineCompilationOptions::default(),
            buffers: &vertex_buffers,
        },
        primitive: wgpu::PrimitiveState::default(),
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            depth_write_enabled: Some(true),
            depth_compare: Some(wgpu::CompareFunction::Less),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState::default(),
        }),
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

    let body_buffers = [Some(wgpu::VertexBufferLayout {
        array_stride: body_batch::BODY_INSTANCE_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Instance,
        attributes: &body_batch::BODY_INSTANCE_ATTRIBUTES,
    })];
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
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            depth_write_enabled: Some(true),
            // Корабли в z=0 проходят поверх тел в z=0.5; тела между собой
            // перекрываются в подготовленном порядке.
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState::default(),
        }),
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

    RenderPipelines { scene, bodies, sky }
}
