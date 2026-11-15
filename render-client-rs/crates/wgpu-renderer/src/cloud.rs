//! Объёмные облака Земли — порт `VolumetricCloudRenderer` из LWJGL-эталона.
//!
//! ## Что переносится
//!
//! Эталон рисует облачную оболочку (сфера радиуса `1.033`) ray-march-ом по
//! трёхмерному шуму: погодная карта задаёт покрытие, две 3D-текстуры —
//! форму и эрозию, солнце подсвечивает каждую точку пятью шагами. Результат
//! пишется в low-res текстуру и композитится на кадр с tent-фильтром.
//!
//! Здесь:
//! * шумовые 3D-текстуры запекаются compute-шейдером один раз при старте
//!   (аналог `cloud-noise.frag` + рендера по слоям);
//! * погодная карта запекается compute-шейдером в equirect-текстуру
//!   вместо cubemap: поле зависит только от направления, шва по долготе нет
//!   (направление на границе совпадает), а ориентация граней cube-map не
//!   влияет на вид;
//! * сам ray-march — построчный порт `cloud.frag` с теми же константами;
//! * вместо сферы-оболочки луч считается fullscreen-проходом: границы
//!   `1.008..1.033` находятся аналитически (`ray_sphere`), поэтому нет
//!   зависимости от тесселяции, намотки и клиппинга меша;
//! * low-res проход и tent-композит сохранены.
//!
//! ## Отличие по времени
//!
//! Эталон перезапекает кубическую погодную карту по keyframe-часам. Здесь
//! погодная карта запекается один раз на `t = 0`: поле эволюционирует очень
//! медленно (0.0021 погодных единицы в секунду), поэтому за игровую сессию
//! разница незаметна. Анимация ветра и вращения слоёв идёт от времени кадра.

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3};


/// Внешний радиус облачной оболочки (локальные координаты планеты).
pub const CLOUD_TOP: f32 = 1.033;
/// Нижняя граница облачного слоя.
pub const CLOUD_BOTTOM: f32 = 1.008;
/// Радиус твёрдой поверхности, ниже которой луч обрывается.
pub const GROUND_RADIUS: f32 = 1.0;
/// Число шагов ray-march-а для качества BALANCED (эталон: 48).
pub const CLOUD_STEPS: f32 = 48.0;
/// Масштаб low-res буфера (эталон BALANCED: 0.60).
pub const CLOUD_FRAMEBUFFER_SCALE: f32 = 0.60;
/// Формат low-res буфера: линейный цвет, sRGB-кодирование делает target.
pub const CLOUD_TARGET_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8UnormSrgb;
/// Размер объёмов шума (эталон: 64³).
pub const NOISE_SIZE: u32 = 64;
/// Ширина и высота погодной карты.
pub const WEATHER_WIDTH: u32 = 512;
pub const WEATHER_HEIGHT: u32 = 256;
/// Направление на солнце в мире (эталон: `-( -0.45, -1, -0.3 )`).
pub const SUN_DIRECTION: [f32; 3] = [0.45, 1.0, 0.3];

/// Uniform облачного прохода. Layout повторяет `cloud.wgsl`.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct CloudUniform {
    pub inverse_view_projection: [[f32; 4]; 4],
    pub camera_local: [f32; 4],
    pub sun_direction: [f32; 4],
    /// Ветер (xyz) и время кадра (w).
    pub wind_time: [f32; 4],
    /// cos/sin поворота слоя, экспозиция и число шагов.
    pub params: [f32; 4],
}

pub const CLOUD_UNIFORM_BYTES: usize = std::mem::size_of::<CloudUniform>();

/// Uniform запекания погодной карты.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct WeatherBakeUniform {
    pub time: f32,
    pub width: f32,
    pub height: f32,
    pub cloud_scale: f32,
    pub seed_offset: [f32; 4],
}

pub const WEATHER_UNIFORM_BYTES: usize = std::mem::size_of::<WeatherBakeUniform>();

/// Uniform композита: размер текселя low-res буфера.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct CompositeUniform {
    pub low_texel: [f32; 4],
}

pub const COMPOSITE_UNIFORM_BYTES: usize = std::mem::size_of::<CompositeUniform>();

/// Детерминированный seedOffset из `CubeWeatherField`.
pub fn weather_seed_offset(seed: u32) -> [f32; 3] {
    let mut state = if seed == 0 { 1 } else { seed };
    let mut next = || {
        state = state.wrapping_add(0x6D2B79F5);
        let mut t = state;
        t = (t ^ (t >> 15)).wrapping_mul(t | 1);
        t ^= t.wrapping_add((t ^ (t >> 7)).wrapping_mul(t | 61));
        (t ^ (t >> 14)) as f32 / 4_294_967_296.0
    };
    [
        next() * 100.0 - 50.0,
        next() * 100.0 - 50.0,
        next() * 100.0 - 50.0,
    ]
}

/// Собрать uniform облака для одной планеты.
///
/// `time_seconds` — время анимации (в LWJGL это `tick / 30`).
pub fn cloud_uniform(
    view_projection: Mat4,
    center: Vec3,
    radius: f32,
    eye: Vec3,
    sun_direction: Vec3,
    time_seconds: f32,
) -> CloudUniform {
    let radius = radius.max(0.001);
    let camera_local = (eye - center) / radius;
    let sun = sun_direction.normalize_or_zero();
    let time = time_seconds.max(0.0);
    let rotation = time * 0.0035;
    CloudUniform {
        inverse_view_projection: view_projection.inverse().to_cols_array_2d(),
        camera_local: [camera_local.x, camera_local.y, camera_local.z, 0.0],
        sun_direction: [sun.x, sun.y, sun.z, 0.0],
        wind_time: [time * 0.004, time * 0.0012, time * -0.0024, time],
        params: [rotation.cos(), rotation.sin(), 1.0, CLOUD_STEPS],
    }
}

/// Uniform запекания погодной карты.
pub fn weather_bake_uniform(seed: u32) -> WeatherBakeUniform {
    let seed_offset = weather_seed_offset(seed);
    WeatherBakeUniform {
        time: 0.0,
        width: WEATHER_WIDTH as f32,
        height: WEATHER_HEIGHT as f32,
        cloud_scale: 3.2,
        seed_offset: [seed_offset[0], seed_offset[1], seed_offset[2], 0.0],
    }
}

/// Размер low-res буфера по размеру кадра.
pub fn cloud_target_size(width: u32, height: u32) -> [u32; 2] {
    [
        ((width as f32 * CLOUD_FRAMEBUFFER_SCALE) as u32).max(1),
        ((height as f32 * CLOUD_FRAMEBUFFER_SCALE) as u32).max(1),
    ]
}

/// GPU-часть облаков: генераторы шума/погоды, пайплайны и low-res цель.
pub struct CloudRenderer {
    noise_texture: wgpu::Texture,
    erosion_texture: wgpu::Texture,
    weather_texture: wgpu::Texture,
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    composite_uniform: wgpu::Buffer,
    composite_bgl: wgpu::BindGroupLayout,
    composite_bind_group: wgpu::BindGroup,
    cloud_pipeline: wgpu::RenderPipeline,
    composite_pipeline: wgpu::RenderPipeline,
    low_texture: wgpu::Texture,
    low_view: wgpu::TextureView,
    sampler: wgpu::Sampler,
    size: [u32; 2],
}

impl CloudRenderer {
    /// Создать ресурсы и запечь шум/погоду. Запекание — один submit.
    pub fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color_format: wgpu::TextureFormat,
        size: [u32; 2],
    ) -> Self {
        let (noise_texture, erosion_texture, weather_texture) = bake_fields(device, queue);

        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-cloud-uniform"),
            size: CLOUD_UNIFORM_BYTES as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let cloud_bgl = create_cloud_bgl(device);
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-cloud-sampler"),
            address_mode_u: wgpu::AddressMode::Repeat,
            address_mode_v: wgpu::AddressMode::Repeat,
            address_mode_w: wgpu::AddressMode::Repeat,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Nearest,
            ..Default::default()
        });
        let noise_view = noise_texture.create_view(&wgpu::TextureViewDescriptor::default());
        let erosion_view = erosion_texture.create_view(&wgpu::TextureViewDescriptor::default());
        let weather_view = weather_texture.create_view(&wgpu::TextureViewDescriptor::default());
        let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-cloud-bg"),
            layout: &cloud_bgl,
            entries: &[
                wgpu::BindGroupEntry {
                    binding: 0,
                    resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                        buffer: &uniform,
                        offset: 0,
                        size: None,
                    }),
                },
                wgpu::BindGroupEntry {
                    binding: 1,
                    resource: wgpu::BindingResource::TextureView(&noise_view),
                },
                wgpu::BindGroupEntry {
                    binding: 2,
                    resource: wgpu::BindingResource::TextureView(&erosion_view),
                },
                wgpu::BindGroupEntry {
                    binding: 3,
                    resource: wgpu::BindingResource::TextureView(&weather_view),
                },
                wgpu::BindGroupEntry {
                    binding: 4,
                    resource: wgpu::BindingResource::Sampler(&sampler),
                },
            ],
        });

        let composite_bgl = create_composite_bgl(device);
        let composite_uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-cloud-composite-uniform"),
            size: COMPOSITE_UNIFORM_BYTES as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let (low_texture, low_view) = create_low_target(device, size);
        let composite_bind_group = create_composite_bind_group(
            device,
            &composite_bgl,
            &low_view,
            &composite_uniform,
            &sampler,
        );

        let cloud_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-cloud-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/cloud.wgsl").into()),
        });
        let composite_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-cloud-composite-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/cloud_composite.wgsl").into()),
        });
        let cloud_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-cloud-layout"),
            bind_group_layouts: &[Some(&cloud_bgl)],
            immediate_size: 0,
        });
        let composite_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-cloud-composite-layout"),
            bind_group_layouts: &[Some(&composite_bgl)],
            immediate_size: 0,
        });
        let cloud_pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("oncraft-cloud-pipeline"),
            layout: Some(&cloud_layout),
            vertex: wgpu::VertexState {
                module: &cloud_shader,
                entry_point: Some("vs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                buffers: &[],
            },
            primitive: wgpu::PrimitiveState {
                cull_mode: Some(wgpu::Face::Back),
                ..Default::default()
            },
            depth_stencil: None,
            multisample: wgpu::MultisampleState::default(),
            fragment: Some(wgpu::FragmentState {
                module: &cloud_shader,
                entry_point: Some("fs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format: CLOUD_TARGET_FORMAT,
                    blend: Some(wgpu::BlendState {
                        color: wgpu::BlendComponent {
                            src_factor: wgpu::BlendFactor::SrcAlpha,
                            dst_factor: wgpu::BlendFactor::OneMinusSrcAlpha,
                            operation: wgpu::BlendOperation::Add,
                        },
                        alpha: wgpu::BlendComponent {
                            src_factor: wgpu::BlendFactor::One,
                            dst_factor: wgpu::BlendFactor::OneMinusSrcAlpha,
                            operation: wgpu::BlendOperation::Add,
                        },
                    }),
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            multiview_mask: None,
            cache: None,
        });
        let composite_pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("oncraft-cloud-composite-pipeline"),
            layout: Some(&composite_layout),
            vertex: wgpu::VertexState {
                module: &composite_shader,
                entry_point: Some("vs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                buffers: &[],
            },
            primitive: wgpu::PrimitiveState::default(),
            depth_stencil: None,
            multisample: wgpu::MultisampleState::default(),
            fragment: Some(wgpu::FragmentState {
                module: &composite_shader,
                entry_point: Some("fs_main"),
                compilation_options: wgpu::PipelineCompilationOptions::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format: color_format,
                    // Эталон: GL_ONE / GL_ONE_MINUS_SRC_ALPHA — цвет уже
                    // накоплен как premultiplied.
                    blend: Some(wgpu::BlendState {
                        color: wgpu::BlendComponent {
                            src_factor: wgpu::BlendFactor::One,
                            dst_factor: wgpu::BlendFactor::OneMinusSrcAlpha,
                            operation: wgpu::BlendOperation::Add,
                        },
                        alpha: wgpu::BlendComponent {
                            src_factor: wgpu::BlendFactor::One,
                            dst_factor: wgpu::BlendFactor::OneMinusSrcAlpha,
                            operation: wgpu::BlendOperation::Add,
                        },
                    }),
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            multiview_mask: None,
            cache: None,
        });

        let renderer = Self {
            noise_texture,
            erosion_texture,
            weather_texture,
            uniform,
            bind_group,
            composite_uniform,
            composite_bgl,
            composite_bind_group,
            cloud_pipeline,
            composite_pipeline,
            low_texture,
            low_view,
            sampler,
            size,
        };
        renderer.write_composite_uniform(queue);
        renderer
    }

    /// Размер low-res цели.
    pub fn size(&self) -> [u32; 2] {
        self.size
    }

    /// Пересоздать low-res цель под новый размер кадра.
    pub fn resize(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, size: [u32; 2]) {
        let size = [size[0].max(1), size[1].max(1)];
        if size == self.size {
            return;
        }
        self.size = size;
        let (texture, view) = create_low_target(device, size);
        self.low_texture = texture;
        self.low_view = view;
        self.composite_bind_group = create_composite_bind_group(
            device,
            &self.composite_bgl,
            &self.low_view,
            &self.composite_uniform,
            &self.sampler,
        );
        self.write_composite_uniform(queue);
    }

    fn write_composite_uniform(&self, queue: &wgpu::Queue) {
        let uniform = CompositeUniform {
            low_texel: [
                1.0 / self.size[0] as f32,
                1.0 / self.size[1] as f32,
                0.0,
                0.0,
            ],
        };
        queue.write_buffer(
            &self.composite_uniform,
            0,
            bytemuck::bytes_of(&uniform),
        );
    }

    /// Записать uniform кадра. Должно идти до submit.
    pub fn update(&self, queue: &wgpu::Queue, uniform: &CloudUniform) {
        queue.write_buffer(&self.uniform, 0, bytemuck::bytes_of(uniform));
    }

    /// Нарисовать облака в low-res цель и скомпоновать поверх кадра.
    pub fn encode(&self, encoder: &mut wgpu::CommandEncoder, color_view: &wgpu::TextureView) {
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("oncraft-cloud"),
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: &self.low_view,
                    depth_slice: None,
                    resolve_target: None,
                    ops: wgpu::Operations {
                        load: wgpu::LoadOp::Clear(wgpu::Color::TRANSPARENT),
                        store: wgpu::StoreOp::Store,
                    },
                })],
                depth_stencil_attachment: None,
                ..Default::default()
            });
            pass.set_pipeline(&self.cloud_pipeline);
            pass.set_bind_group(0, &self.bind_group, &[]);
            pass.draw(0..3, 0..1);
        }
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("oncraft-cloud-composite"),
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
            pass.set_pipeline(&self.composite_pipeline);
            pass.set_bind_group(0, &self.composite_bind_group, &[]);
            pass.draw(0..3, 0..1);
        }
    }

    /// Текстуры полей. Держим их живыми до уничтожения рендерера.
    pub fn field_textures(&self) -> (&wgpu::Texture, &wgpu::Texture, &wgpu::Texture) {
        (&self.noise_texture, &self.erosion_texture, &self.weather_texture)
    }
}

fn create_cloud_bgl(device: &wgpu::Device) -> wgpu::BindGroupLayout {
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("oncraft-cloud-bgl"),
        entries: &[
            uniform_entry(0),
            texture_entry(1, wgpu::TextureViewDimension::D3),
            texture_entry(2, wgpu::TextureViewDimension::D3),
            texture_entry(3, wgpu::TextureViewDimension::D2),
            wgpu::BindGroupLayoutEntry {
                binding: 4,
                visibility: wgpu::ShaderStages::FRAGMENT,
                ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                count: None,
            },
        ],
    })
}

fn create_composite_bgl(device: &wgpu::Device) -> wgpu::BindGroupLayout {
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("oncraft-cloud-composite-bgl"),
        entries: &[
            texture_entry(0, wgpu::TextureViewDimension::D2),
            wgpu::BindGroupLayoutEntry {
                binding: 1,
                visibility: wgpu::ShaderStages::FRAGMENT,
                ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                count: None,
            },
            uniform_entry(2),
        ],
    })
}

fn uniform_entry(binding: u32) -> wgpu::BindGroupLayoutEntry {
    wgpu::BindGroupLayoutEntry {
        binding,
        // CloudUniforms читается и вершинным, и фрагментным шейдером;
        // WeatherUniforms — compute-шейдером. Один layout на все стадии.
        visibility: wgpu::ShaderStages::VERTEX_FRAGMENT | wgpu::ShaderStages::COMPUTE,
        ty: wgpu::BindingType::Buffer {
            ty: wgpu::BufferBindingType::Uniform,
            has_dynamic_offset: false,
            min_binding_size: None,
        },
        count: None,
    }
}

fn texture_entry(binding: u32, dimension: wgpu::TextureViewDimension) -> wgpu::BindGroupLayoutEntry {
    wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::FRAGMENT,
        ty: wgpu::BindingType::Texture {
            sample_type: wgpu::TextureSampleType::Float { filterable: true },
            view_dimension: dimension,
            multisampled: false,
        },
        count: None,
    }
}

fn create_composite_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    low_view: &wgpu::TextureView,
    uniform: &wgpu::Buffer,
    sampler: &wgpu::Sampler,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-cloud-composite-bg"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::TextureView(low_view),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::Sampler(sampler),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                    buffer: uniform,
                    offset: 0,
                    size: None,
                }),
            },
        ],
    })
}

fn create_low_target(device: &wgpu::Device, size: [u32; 2]) -> (wgpu::Texture, wgpu::TextureView) {
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-cloud-low"),
        size: wgpu::Extent3d {
            width: size[0].max(1),
            height: size[1].max(1),
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: CLOUD_TARGET_FORMAT,
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
        view_formats: &[],
    });
    let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
    (texture, view)
}

/// Запечь объёмы шума и погодную карту. Один submit на всё.
fn bake_fields(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
) -> (wgpu::Texture, wgpu::Texture, wgpu::Texture) {
    let volume_bytes = (NOISE_SIZE * NOISE_SIZE * NOISE_SIZE) as u64 * 4;
    let noise_buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-cloud-noise-bake"),
        size: volume_bytes,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_SRC,
        mapped_at_creation: false,
    });
    let erosion_buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-cloud-erosion-bake"),
        size: volume_bytes,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_SRC,
        mapped_at_creation: false,
    });

    let noise_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-cloud-noise-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/cloud_noise.wgsl").into()),
    });
    let noise_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("oncraft-cloud-noise-bgl"),
        entries: &[storage_entry(0), storage_entry(1)],
    });
    let noise_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("oncraft-cloud-noise-layout"),
        bind_group_layouts: &[Some(&noise_bgl)],
        immediate_size: 0,
    });
    let noise_pipeline = device.create_compute_pipeline(&wgpu::ComputePipelineDescriptor {
        label: Some("oncraft-cloud-noise-pipeline"),
        layout: Some(&noise_layout),
        module: &noise_shader,
        entry_point: Some("bake"),
        compilation_options: wgpu::PipelineCompilationOptions::default(),
        cache: None,
    });
    let noise_bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-cloud-noise-bg"),
        layout: &noise_bgl,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: noise_buffer.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: erosion_buffer.as_entire_binding(),
            },
        ],
    });

    let weather_uniform = weather_bake_uniform(17);
    let weather_buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-cloud-weather-bake"),
        size: (WEATHER_WIDTH * WEATHER_HEIGHT) as u64 * 4,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_SRC,
        mapped_at_creation: false,
    });
    let weather_uniform_buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-cloud-weather-uniform"),
        size: WEATHER_UNIFORM_BYTES as u64,
        usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    queue.write_buffer(
        &weather_uniform_buffer,
        0,
        bytemuck::bytes_of(&weather_uniform),
    );
    let weather_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("oncraft-cloud-weather-shader"),
        source: wgpu::ShaderSource::Wgsl(include_str!("shaders/cloud_weather.wgsl").into()),
    });
    let weather_bgl = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("oncraft-cloud-weather-bgl"),
        entries: &[storage_entry(0), uniform_entry(1)],
    });
    let weather_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("oncraft-cloud-weather-layout"),
        bind_group_layouts: &[Some(&weather_bgl)],
        immediate_size: 0,
    });
    let weather_pipeline = device.create_compute_pipeline(&wgpu::ComputePipelineDescriptor {
        label: Some("oncraft-cloud-weather-pipeline"),
        layout: Some(&weather_layout),
        module: &weather_shader,
        entry_point: Some("bake"),
        compilation_options: wgpu::PipelineCompilationOptions::default(),
        cache: None,
    });
    let weather_bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("oncraft-cloud-weather-bg"),
        layout: &weather_bgl,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: weather_buffer.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                    buffer: &weather_uniform_buffer,
                    offset: 0,
                    size: None,
                }),
            },
        ],
    });

    let noise_texture = create_field_texture(
        device,
        "oncraft-cloud-noise",
        [NOISE_SIZE, NOISE_SIZE, NOISE_SIZE],
        wgpu::TextureViewDimension::D3,
    );
    let erosion_texture = create_field_texture(
        device,
        "oncraft-cloud-erosion",
        [NOISE_SIZE, NOISE_SIZE, NOISE_SIZE],
        wgpu::TextureViewDimension::D3,
    );
    let weather_texture = create_field_texture(
        device,
        "oncraft-cloud-weather",
        [WEATHER_WIDTH, WEATHER_HEIGHT, 1],
        wgpu::TextureViewDimension::D2,
    );

    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
        label: Some("oncraft-cloud-bake"),
    });
    {
        let mut pass = encoder.begin_compute_pass(&wgpu::ComputePassDescriptor {
            label: Some("oncraft-cloud-noise-pass"),
            timestamp_writes: None,
        });
        pass.set_pipeline(&noise_pipeline);
        pass.set_bind_group(0, &noise_bind_group, &[]);
        pass.dispatch_workgroups(NOISE_SIZE / 4, NOISE_SIZE / 4, NOISE_SIZE / 4);
    }
    encoder.copy_buffer_to_texture(
        wgpu::TexelCopyBufferInfo {
            buffer: &noise_buffer,
            layout: wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(NOISE_SIZE * 4),
                rows_per_image: Some(NOISE_SIZE),
            },
        },
        wgpu::TexelCopyTextureInfo {
            texture: &noise_texture,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        wgpu::Extent3d {
            width: NOISE_SIZE,
            height: NOISE_SIZE,
            depth_or_array_layers: NOISE_SIZE,
        },
    );
    encoder.copy_buffer_to_texture(
        wgpu::TexelCopyBufferInfo {
            buffer: &erosion_buffer,
            layout: wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(NOISE_SIZE * 4),
                rows_per_image: Some(NOISE_SIZE),
            },
        },
        wgpu::TexelCopyTextureInfo {
            texture: &erosion_texture,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        wgpu::Extent3d {
            width: NOISE_SIZE,
            height: NOISE_SIZE,
            depth_or_array_layers: NOISE_SIZE,
        },
    );
    {
        let mut pass = encoder.begin_compute_pass(&wgpu::ComputePassDescriptor {
            label: Some("oncraft-cloud-weather-pass"),
            timestamp_writes: None,
        });
        pass.set_pipeline(&weather_pipeline);
        pass.set_bind_group(0, &weather_bind_group, &[]);
        pass.dispatch_workgroups(WEATHER_WIDTH / 8, WEATHER_HEIGHT / 8, 1);
    }
    encoder.copy_buffer_to_texture(
        wgpu::TexelCopyBufferInfo {
            buffer: &weather_buffer,
            layout: wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(WEATHER_WIDTH * 4),
                rows_per_image: Some(WEATHER_HEIGHT),
            },
        },
        wgpu::TexelCopyTextureInfo {
            texture: &weather_texture,
            mip_level: 0,
            origin: wgpu::Origin3d::ZERO,
            aspect: wgpu::TextureAspect::All,
        },
        wgpu::Extent3d {
            width: WEATHER_WIDTH,
            height: WEATHER_HEIGHT,
            depth_or_array_layers: 1,
        },
    );
    queue.submit(Some(encoder.finish()));

    (noise_texture, erosion_texture, weather_texture)
}

fn storage_entry(binding: u32) -> wgpu::BindGroupLayoutEntry {
    wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::COMPUTE,
        ty: wgpu::BindingType::Buffer {
            ty: wgpu::BufferBindingType::Storage { read_only: false },
            has_dynamic_offset: false,
            min_binding_size: None,
        },
        count: None,
    }
}

fn create_field_texture(
    device: &wgpu::Device,
    label: &str,
    dimensions: [u32; 3],
    dimension: wgpu::TextureViewDimension,
) -> wgpu::Texture {
    let texture_dimension = match dimension {
        wgpu::TextureViewDimension::D3 => wgpu::TextureDimension::D3,
        _ => wgpu::TextureDimension::D2,
    };
    device.create_texture(&wgpu::TextureDescriptor {
        label: Some(label),
        size: wgpu::Extent3d {
            width: dimensions[0],
            height: dimensions[1],
            depth_or_array_layers: dimensions[2],
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: texture_dimension,
        format: wgpu::TextureFormat::Rgba8Unorm,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn weather_seed_offset_matches_the_kotlin_reference() {
        let offset = weather_seed_offset(17);
        assert!((offset[0] - 17.715029).abs() < 1e-3, "{offset:?}");
        assert!((offset[1] + 30.734308).abs() < 1e-3, "{offset:?}");
        assert!((offset[2] - 3.138390).abs() < 1e-3, "{offset:?}");
    }

    #[test]
    fn uniform_layout_is_a_multiple_of_sixteen() {
        assert_eq!(128, CLOUD_UNIFORM_BYTES);
        assert_eq!(16, COMPOSITE_UNIFORM_BYTES);
        assert_eq!(32, WEATHER_UNIFORM_BYTES);
    }

    #[test]
    fn cloud_target_keeps_aspect_and_never_collapses() {
        assert_eq!([768, 432], cloud_target_size(1280, 720));
        assert_eq!([1, 1], cloud_target_size(1, 1));
    }

    #[test]
    fn cloud_uniform_puts_the_camera_in_planet_local_space() {
        let view_projection = Mat4::IDENTITY;
        let uniform = cloud_uniform(
            view_projection,
            Vec3::new(10.0, 0.0, 0.0),
            5.0,
            Vec3::new(10.0, 0.0, 35.0),
            Vec3::new(0.45, 1.0, 0.3),
            0.0,
        );
        assert_eq!([0.0, 0.0, 7.0, 0.0], uniform.camera_local);
        assert!((uniform.sun_direction[1] - 0.8796).abs() < 1e-3);
        assert_eq!([0.0, 0.0, 0.0, 0.0], uniform.wind_time);
        assert_eq!(1.0, uniform.params[0]);
        assert_eq!(0.0, uniform.params[1]);
        assert_eq!(CLOUD_STEPS, uniform.params[3]);
    }

}
