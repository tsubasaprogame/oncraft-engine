//! 2D-облака дальнего плана.
//!
//! ## Зачем два пути
//!
//! Объёмный raymarch хорош вблизи, но когда диск планеты занимает десятки
//! пикселей, один пиксель накрывает много облачных деталей: картинка
//! начинает рябить и «болеть глазам». На дальних дистанциях вместо марша
//! рисуется та же погодная карта как альбедо на чуть большей сфере:
//! гладкие облачные поля, широтные полосы газового гиганта и его пятно.
//! В переходной зоне `90..140 px` оба слоя смешиваются
//! ([`crate::cloud::cloud_layer_weights`]), поэтому переключение незаметно.
//!
//! ## Общие данные
//!
//! Погодная карта — та же equirect-текстура `cloud_weather.wgsl` с полной
//! мип-цепью (строится при запекании), поэтому издалека сэмплер берёт
//! размытые уровни без алиасинга. Профиль планеты приходит через uniform:
//! покрытие, мягкость, полосы, цвет и большое пятно.

use bytemuck::{Pod, Zeroable};
use glam::Vec3;

use crate::cloud::CloudProfile;
use crate::renderer::DEPTH_FORMAT;
use crate::scene::VERTEX_BYTES;

/// Сколько тел может рисовать 2D-слой за кадр.
pub const MAX_CLOUD2D_BODIES: usize = crate::cloud::MAX_CLOUD_BODIES;

/// Uniform одного облачного тела.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct Cloud2dUniform {
    /// Центр планеты в мире (xyz) и радиус (w).
    pub center_radius: [f32; 4],
    /// Покрытие, мягкость, прозрачность слоя, сила полос.
    pub params: [f32; 4],
    /// Время (x), сила зонального дрейфа (y), радиус диска на экране (z).
    pub motion: [f32; 4],
    /// Направление на солнце (xyz).
    pub sun: [f32; 4],
    /// Цвет облаков (rgb) и ambient (w).
    pub tint: [f32; 4],
    /// Пятно: широта, долгота, угловой размер, сила.
    pub spot: [f32; 4],
}

pub const CLOUD2D_UNIFORM_BYTES: usize = std::mem::size_of::<Cloud2dUniform>();

/// Шаг динамического offset: выравнивание uniform-границ в wgpu.
pub const CLOUD2D_UNIFORM_STRIDE: usize = 256;

/// Собрать uniform 2D-облаков для одной планеты.
#[allow(clippy::too_many_arguments)]
pub fn cloud2d_uniform(
    center: Vec3,
    radius: f32,
    profile: &CloudProfile,
    time_seconds: f32,
    opacity: f32,
    sun_direction: Vec3,
    radius_px: f32,
) -> Cloud2dUniform {
    let radius = radius.max(0.001);
    let sun = sun_direction.normalize_or_zero();
    let time = time_seconds.max(0.0);
    // Земле тоже нужен медленный дрейф, но слабее зональных ветров.
    let wind = if profile.bands > 0.0 {
        profile.bands
    } else {
        0.4
    };
    Cloud2dUniform {
        center_radius: [center.x, center.y, center.z, radius],
        params: [
            profile.coverage,
            profile.softness,
            opacity.clamp(0.0, 1.0),
            profile.bands,
        ],
        motion: [time, wind, radius_px.max(0.0), 0.0],
        sun: [sun.x, sun.y, sun.z, 0.0],
        tint: [profile.tint[0], profile.tint[1], profile.tint[2], 0.0],
        spot: profile.spot,
    }
}

/// GPU-часть 2D-облаков: пайплайн, uniform и привязки.
pub struct Cloud2dRenderer {
    uniform: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    pipeline: wgpu::RenderPipeline,
    hdr_pipeline: wgpu::RenderPipeline,
}

impl Cloud2dRenderer {
    /// Создать пайплайн. `weather_view` — погодная карта с мипами.
    pub fn new(
        device: &wgpu::Device,
        color_format: wgpu::TextureFormat,
        hdr_color_format: wgpu::TextureFormat,
        scene_bgl: &wgpu::BindGroupLayout,
        weather_view: &wgpu::TextureView,
    ) -> Self {
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-cloud2d-uniform"),
            size: (CLOUD2D_UNIFORM_STRIDE * MAX_CLOUD2D_BODIES) as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let bgl = create_bind_group_layout(device);
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("oncraft-cloud2d-sampler"),
            address_mode_u: wgpu::AddressMode::Repeat,
            address_mode_v: wgpu::AddressMode::ClampToEdge,
            address_mode_w: wgpu::AddressMode::ClampToEdge,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            mipmap_filter: wgpu::MipmapFilterMode::Linear,
            ..Default::default()
        });
        let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("oncraft-cloud2d-bg"),
            layout: &bgl,
            entries: &[
                wgpu::BindGroupEntry {
                    binding: 0,
                    resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                        buffer: &uniform,
                        offset: 0,
                        size: wgpu::BufferSize::new(CLOUD2D_UNIFORM_BYTES as u64),
                    }),
                },
                wgpu::BindGroupEntry {
                    binding: 1,
                    resource: wgpu::BindingResource::TextureView(weather_view),
                },
                wgpu::BindGroupEntry {
                    binding: 2,
                    resource: wgpu::BindingResource::Sampler(&sampler),
                },
            ],
        });

        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("oncraft-cloud2d-shader"),
            source: wgpu::ShaderSource::Wgsl(include_str!("shaders/cloud2d.wgsl").into()),
        });
        let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("oncraft-cloud2d-layout"),
            bind_group_layouts: &[Some(scene_bgl), Some(&bgl)],
            immediate_size: 0,
        });
        let pipeline = create_cloud2d_pipeline(
            device,
            &shader,
            &layout,
            color_format,
            "oncraft-cloud2d-pipeline",
        );
        let hdr_pipeline = create_cloud2d_pipeline(
            device,
            &shader,
            &layout,
            hdr_color_format,
            "oncraft-cloud2d-hdr-pipeline",
        );

        Self {
            uniform,
            bind_group,
            pipeline,
            hdr_pipeline,
        }
    }

    /// Записать uniform тела `index`. Должно идти до submit.
    pub fn update(&self, queue: &wgpu::Queue, index: usize, uniform: &Cloud2dUniform) {
        debug_assert!(index < MAX_CLOUD2D_BODIES);
        queue.write_buffer(
            &self.uniform,
            (index * CLOUD2D_UNIFORM_STRIDE) as u64,
            bytemuck::bytes_of(uniform),
        );
    }

    /// Нарисовать сферы 2D-облаков поверх готовых тел кадра.
    ///
    /// Отдельный проход с загрузкой depth (не очисткой): объёмные облака
    /// идут позже и тоже без записи глубины.
    #[allow(clippy::too_many_arguments)]
    pub fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        scene_bind_group: &wgpu::BindGroup,
        sphere_vertices: &wgpu::Buffer,
        sphere_indices: &wgpu::Buffer,
        sphere_index_count: u32,
        count: usize,
    ) {
        self.encode_with_target(
            encoder,
            color_view,
            depth_view,
            scene_bind_group,
            sphere_vertices,
            sphere_indices,
            sphere_index_count,
            count,
            false,
        );
    }

    /// 2D-слой в линейную HDR-цель. Отдельный пайплайн нужен из-за формата
    /// color attachment.
    #[allow(clippy::too_many_arguments)]
    pub fn encode_hdr(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        scene_bind_group: &wgpu::BindGroup,
        sphere_vertices: &wgpu::Buffer,
        sphere_indices: &wgpu::Buffer,
        sphere_index_count: u32,
        count: usize,
    ) {
        self.encode_with_target(
            encoder,
            color_view,
            depth_view,
            scene_bind_group,
            sphere_vertices,
            sphere_indices,
            sphere_index_count,
            count,
            true,
        );
    }

    #[allow(clippy::too_many_arguments)]
    fn encode_with_target(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        depth_view: &wgpu::TextureView,
        scene_bind_group: &wgpu::BindGroup,
        sphere_vertices: &wgpu::Buffer,
        sphere_indices: &wgpu::Buffer,
        sphere_index_count: u32,
        count: usize,
        hdr: bool,
    ) {
        if count == 0 {
            return;
        }
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("oncraft-cloud2d"),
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
                view: depth_view,
                depth_ops: Some(wgpu::Operations {
                    load: wgpu::LoadOp::Load,
                    store: wgpu::StoreOp::Store,
                }),
                stencil_ops: None,
            }),
            ..Default::default()
        });
        pass.set_pipeline(if hdr {
            &self.hdr_pipeline
        } else {
            &self.pipeline
        });
        pass.set_bind_group(0, scene_bind_group, &[]);
        pass.set_vertex_buffer(0, sphere_vertices.slice(..));
        pass.set_index_buffer(sphere_indices.slice(..), wgpu::IndexFormat::Uint32);
        for index in 0..count.min(MAX_CLOUD2D_BODIES) {
            let offset = (index * CLOUD2D_UNIFORM_STRIDE) as u32;
            pass.set_bind_group(1, &self.bind_group, &[offset]);
            pass.draw_indexed(0..sphere_index_count, 0, 0..1);
        }
    }
}

fn create_cloud2d_pipeline(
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
            buffers: &[Some(vertex_layout())],
        },
        primitive: wgpu::PrimitiveState::default(),
        depth_stencil: Some(wgpu::DepthStencilState {
            format: DEPTH_FORMAT,
            // Слой лежит поверх твёрдой поверхности, но глубину не пишет:
            // корабли и кольца после него остаются видны.
            depth_write_enabled: Some(false),
            depth_compare: Some(wgpu::CompareFunction::LessEqual),
            stencil: wgpu::StencilState::default(),
            bias: wgpu::DepthBiasState::default(),
        }),
        multisample: wgpu::MultisampleState::default(),
        fragment: Some(wgpu::FragmentState {
            module: shader,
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
    })
}

fn create_bind_group_layout(device: &wgpu::Device) -> wgpu::BindGroupLayout {
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("oncraft-cloud2d-bgl"),
        entries: &[
            wgpu::BindGroupLayoutEntry {
                binding: 0,
                visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Uniform,
                    has_dynamic_offset: true,
                    min_binding_size: wgpu::BufferSize::new(CLOUD2D_UNIFORM_BYTES as u64),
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

fn vertex_layout() -> wgpu::VertexBufferLayout<'static> {
    wgpu::VertexBufferLayout {
        array_stride: VERTEX_BYTES as u64,
        step_mode: wgpu::VertexStepMode::Vertex,
        attributes: &[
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
        ],
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::cloud::{EARTHLIKE_CLOUDS, GAS_GIANT_CLOUDS};

    #[test]
    fn uniform_layout_matches_the_shader() {
        assert_eq!(96, CLOUD2D_UNIFORM_BYTES);
        const {
            assert!(CLOUD2D_UNIFORM_STRIDE >= CLOUD2D_UNIFORM_BYTES);
        }
    }

    #[test]
    fn uniform_carries_profile_and_fade() {
        let uniform = cloud2d_uniform(
            Vec3::new(10.0, 20.0, 30.0),
            5.0,
            &GAS_GIANT_CLOUDS,
            12.0,
            0.4,
            Vec3::new(0.45, 1.0, 0.3),
            80.0,
        );
        assert_eq!([10.0, 20.0, 30.0, 5.0], uniform.center_radius);
        assert_eq!(GAS_GIANT_CLOUDS.coverage, uniform.params[0]);
        assert_eq!(0.4, uniform.params[2]);
        assert_eq!(12.0, uniform.motion[0]);
        assert_eq!(GAS_GIANT_CLOUDS.spot, uniform.spot);
        assert!(uniform.motion[1] > 0.0);
        // У Земли дрейф слабее, но не нулевой.
        let earth = cloud2d_uniform(Vec3::ZERO, 5.0, &EARTHLIKE_CLOUDS, 0.0, 1.0, Vec3::Y, 200.0);
        assert!(earth.motion[1] > 0.0);
        assert!(earth.motion[1] < uniform.motion[1]);
    }
}
