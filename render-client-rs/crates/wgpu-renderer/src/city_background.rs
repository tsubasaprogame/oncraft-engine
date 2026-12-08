//! Городской фон станционного экрана из эталона B8.
//!
//! Один полноэкранный квад с textured-sample: `cover`-подгонка под окно, чтобы
//! аспект не растягивал сцену. Рисуется до HUD, только на экране станции.

use crate::error::RenderError;
use crate::model_asset::load_png;

/// Кадр из `ui-web/prototypes/assets/b8-city-isometric.jpg`, приведён к 1600×900.
const CITY_PNG: &[u8] = include_bytes!("../../../assets/backgrounds/b8-city.png");
const VERTEX_COUNT: u32 = 6;
const VERTEX_BYTES: u64 = 16;

const VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 2] = [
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
];

pub struct CityBackground {
    pipeline: wgpu::RenderPipeline,
    bind_group: wgpu::BindGroup,
    vertices: wgpu::Buffer,
    image_aspect: f32,
    visible: bool,
}

impl CityBackground {
    pub fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        format: wgpu::TextureFormat,
    ) -> Result<Self, RenderError> {
        let image = load_png(CITY_PNG).map_err(RenderError::Background)?;
        let size = wgpu::Extent3d {
            width: image.width,
            height: image.height,
            depth_or_array_layers: 1,
        };
        let texture = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("oncraft-city-background"),
            size,
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8UnormSrgb,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: &[],
        });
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
                bytes_per_row: Some(4 * image.width),
                rows_per_image: Some(image.height),
            },
            size,
        );
        let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-city-sampler"),
            address_mode_u: wgpu::AddressMode::ClampToEdge,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            ..Default::default()
        });
        let bind_group_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("oncraft-city-bgl"),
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
            label: Some("oncraft-city-bg"),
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
            label: Some("oncraft-city-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/city.wgsl").into()),
        });
        let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-city-layout"),
            bind_group_layouts: &[Some(&bind_group_layout)],
            immediate_size: 0,
        });
        let vertex_buffers = [Some(wgpu::VertexBufferLayout {
            array_stride: VERTEX_BYTES,
            step_mode: wgpu::VertexStepMode::Vertex,
            attributes: &VERTEX_ATTRIBUTES,
        })];
        let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("oncraft-city-pipeline"),
            layout: Some(&layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: Default::default(),
                buffers: &vertex_buffers,
            },
            fragment: Some(wgpu::FragmentState {
                module: &shader,
                entry_point: Some("fs_main"),
                compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format,
                    blend: None,
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            primitive: wgpu::PrimitiveState::default(),
            depth_stencil: None,
            multisample: wgpu::MultisampleState::default(),
            multiview_mask: None,
            cache: None,
        });
        let vertices = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-city-vertices"),
            size: VERTEX_BYTES * u64::from(VERTEX_COUNT),
            usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });

        Ok(Self {
            pipeline,
            bind_group,
            vertices,
            image_aspect: image.width as f32 / image.height as f32,
            visible: false,
        })
    }

    pub fn visible(&self) -> bool {
        self.visible
    }

    /// Обновить `cover`-UV под размер окна и видимость экрана.
    pub fn prepare(&mut self, queue: &wgpu::Queue, size: [u32; 2], visible: bool) {
        if !visible {
            self.visible = false;
            return;
        }
        let width = size[0].max(1) as f32;
        let height = size[1].max(1) as f32;
        let view_aspect = width / height;
        let (u0, u1, v0, v1) = if view_aspect > self.image_aspect {
            // Окно шире картинки: заполняем ширину, обрезаем верх и низ.
            let visible_h = self.image_aspect / view_aspect;
            let inset = (1.0 - visible_h) / 2.0;
            (0.0, 1.0, inset, 1.0 - inset)
        } else {
            // Окно уже картинки: заполняем высоту, обрезаем бока.
            let visible_w = view_aspect / self.image_aspect;
            let inset = (1.0 - visible_w) / 2.0;
            (inset, 1.0 - inset, 0.0, 1.0)
        };
        let quad = [
            (-1.0f32, -1.0f32, u0, v1),
            (1.0, -1.0, u1, v1),
            (1.0, 1.0, u1, v0),
            (-1.0, -1.0, u0, v1),
            (1.0, 1.0, u1, v0),
            (-1.0, 1.0, u0, v0),
        ];
        let mut bytes = Vec::with_capacity(quad.len() * VERTEX_BYTES as usize);
        for vertex in quad {
            for value in [vertex.0, vertex.1, vertex.2, vertex.3] {
                bytes.extend_from_slice(&value.to_le_bytes());
            }
        }
        queue.write_buffer(&self.vertices, 0, &bytes);
        self.visible = true;
    }

    pub fn draw(&self, pass: &mut wgpu::RenderPass<'_>) {
        if !self.visible {
            return;
        }
        pass.set_pipeline(&self.pipeline);
        pass.set_bind_group(0, &self.bind_group, &[]);
        pass.set_vertex_buffer(0, self.vertices.slice(..));
        pass.draw(0..VERTEX_COUNT, 0..1);
    }
}
