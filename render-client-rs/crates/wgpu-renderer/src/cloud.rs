//! Объёмные облака планет — порт `VolumetricCloudRenderer` из LWJGL-эталона,
//! обобщённый на профили планет.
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
//! * сам ray-march — построчный порт `cloud.frag`; константы эталона стали
//!   [`CloudProfile`], поэтому одна и та же технология даёт тонкий земной
//!   слой и толстый полосчатый слой газового гиганта;
//! * вместо сферы-оболочки луч считается fullscreen-проходом: границы
//!   профиля находятся аналитически (`ray_sphere`), поэтому нет
//!   зависимости от тесселяции, намотки и клиппинга меша;
//! * low-res проход и tent-композит сохранены, масштаб поднят до 0.80,
//!   чтобы апскейл не читался как «пиксели» при движении камеры.
//!
//! ## Несколько планет за кадр
//!
//! Uniform всех облачных тел лежит в одном буфере с шагом 256 байт
//! (динамический offset), общие шумовые и погодная текстуры переиспользуются.
//! Рендерер вызывает [`CloudRenderer::encode`] по разу на тело; бюджет —
//! [`MAX_CLOUD_BODIES`].
//!
//! ## Отличие по времени
//!
//! Эталон перезапекает кубическую погодную карту по keyframe-часам. Здесь
//! погодная карта запекается один раз на `t = 0`: поле эволюционирует очень
//! медленно (0.0021 погодных единицы в секунду), поэтому за игровую сессию
//! разница незаметна. Анимация ветра и вращения слоёв идёт от времени кадра.

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3};

use crate::model_asset;

/// Радиус твёрдой поверхности, ниже которой луч обрывается.
pub const GROUND_RADIUS: f32 = 1.0;
/// Масштаб low-res буфера. 0.80 — качество DETAIL эталона: на 0.60
/// апскейл давал заметную «пиксельность» облаков при движении камеры.
pub const CLOUD_FRAMEBUFFER_SCALE: f32 = 0.80;
/// Формат low-res буфера: линейный цвет, sRGB-кодирование делает target.
pub const CLOUD_TARGET_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8UnormSrgb;
/// Размер объёмов шума (эталон: 64³).
pub const NOISE_SIZE: u32 = 64;
/// Ширина и высота погодной карты.
pub const WEATHER_WIDTH: u32 = 512;
pub const WEATHER_HEIGHT: u32 = 256;
/// Направление на солнце в мире (эталон: `-( -0.45, -1, -0.3 )`).
pub const SUN_DIRECTION: [f32; 3] = [0.45, 1.0, 0.3];

/// Сколько планет с облаками рисуется за кадр. Каждая планета — отдельный
/// fullscreen raymarch; бюджет ограничен, чтобы система с десятком газовых
/// гигантов не превращалась в 10 полноэкранных проходов.
pub const MAX_CLOUD_BODIES: usize = 4;

/// Тип облачной атмосферы. Разная физика вида: у газового гиганта широкая
/// полосчатая облачность без «башен», у землеподобной — тонкий слой.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum CloudKind {
    Earthlike,
    GasGiant,
    /// Плотный парниковый слой (Венера).
    Greenhouse,
    /// Ледяной гигант: тонкие полосы, холодный оттенок.
    IceGiant,
}

/// Настройки облачного слоя одной планеты. Константы эталона стали
/// профилем: раньше они были зашиты в `cloud.frag`.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct CloudProfile {
    pub kind: CloudKind,
    pub coverage: f32,
    pub softness: f32,
    pub density: f32,
    pub detail: f32,
    pub towering: f32,
    /// Сила широтных полос (0 — Земля, 1 — газовый гигант).
    pub bands: f32,
    /// Нижняя и верхняя границы слоя в радиусах планеты.
    pub bottom: f32,
    pub top: f32,
    pub steps: f32,
    pub tint: [f32; 3],
    pub sky_tint: [f32; 3],
    /// Большое пятно: широта и долгота (рад), угловой размер, сила.
    /// У Земли нули — пятна нет.
    pub spot: [f32; 4],
}

/// Землеподобный слой: те же числа, что в `VolumetricCloudRenderer`.
pub const EARTHLIKE_CLOUDS: CloudProfile = CloudProfile {
    kind: CloudKind::Earthlike,
    coverage: 0.42,
    softness: 0.24,
    density: 0.75,
    detail: 0.7,
    towering: 0.55,
    bands: 0.0,
    bottom: 1.008,
    top: 1.033,
    steps: 48.0,
    tint: [1.0, 1.0, 1.0],
    sky_tint: [0.78, 0.84, 0.95],
    spot: [0.0, 0.0, 0.0, 0.0],
};

/// Газовая атмосфера: глубокий полосчатый слой, тёплый оттенок.
/// Пятно — Большое красное пятно в южном полушарии, живёт своей скоростью.
pub const GAS_GIANT_CLOUDS: CloudProfile = CloudProfile {
    kind: CloudKind::GasGiant,
    coverage: 0.58,
    softness: 0.30,
    density: 0.90,
    detail: 0.45,
    towering: 0.20,
    bands: 1.0,
    bottom: 1.0,
    top: 1.07,
    steps: 64.0,
    tint: [1.0, 0.93, 0.82],
    sky_tint: [0.95, 0.85, 0.75],
    // -22° широты, долгота 69°, угловой радиус 0.30 рад.
    spot: [-0.38, 1.2, 0.30, 1.0],
};

/// Венера: плотный кремово-жёлтый слой почти без просветов. Башен нет —
/// облачный покров ровный, полос нет.
pub const VENUS_CLOUDS: CloudProfile = CloudProfile {
    kind: CloudKind::Greenhouse,
    coverage: 0.72,
    softness: 0.38,
    density: 1.0,
    detail: 0.25,
    towering: 0.10,
    bands: 0.0,
    bottom: 1.0,
    top: 1.055,
    steps: 48.0,
    tint: [1.0, 0.95, 0.78],
    sky_tint: [1.0, 0.85, 0.60],
    spot: [0.0, 0.0, 0.0, 0.0],
};

/// Сатурн: спокойные золотистые полосы без большого пятна.
pub const SATURN_CLOUDS: CloudProfile = CloudProfile {
    kind: CloudKind::GasGiant,
    coverage: 0.50,
    softness: 0.30,
    density: 0.85,
    detail: 0.40,
    towering: 0.15,
    bands: 1.0,
    bottom: 1.0,
    top: 1.06,
    steps: 64.0,
    tint: [0.98, 0.90, 0.72],
    sky_tint: [0.95, 0.88, 0.70],
    spot: [0.0, 0.0, 0.0, 0.0],
};

/// Уран: бледно-бирюзовый, почти безликий слой. Полосы слабые.
pub const URANUS_CLOUDS: CloudProfile = CloudProfile {
    kind: CloudKind::IceGiant,
    coverage: 0.55,
    softness: 0.35,
    density: 0.75,
    detail: 0.30,
    towering: 0.08,
    bands: 0.6,
    bottom: 1.0,
    top: 1.045,
    steps: 48.0,
    tint: [0.78, 0.93, 0.95],
    sky_tint: [0.70, 0.85, 0.90],
    spot: [0.0, 0.0, 0.0, 0.0],
};

/// Нептун: глубокий синий слой с полосами и быстрыми ветрами.
pub const NEPTUNE_CLOUDS: CloudProfile = CloudProfile {
    kind: CloudKind::IceGiant,
    coverage: 0.60,
    softness: 0.32,
    density: 0.85,
    detail: 0.40,
    towering: 0.15,
    bands: 0.8,
    bottom: 1.0,
    top: 1.05,
    steps: 56.0,
    tint: [0.62, 0.78, 1.0],
    sky_tint: [0.55, 0.70, 0.90],
    spot: [0.0, 0.0, 0.0, 0.0],
};

/// Океанический мир: как Земля, но облаков больше.
pub const OCEAN_CLOUDS: CloudProfile = CloudProfile {
    kind: CloudKind::Earthlike,
    coverage: 0.52,
    softness: 0.26,
    density: 0.8,
    detail: 0.65,
    towering: 0.45,
    bands: 0.0,
    bottom: 1.006,
    top: 1.032,
    steps: 48.0,
    tint: [1.0, 1.0, 1.0],
    sky_tint: [0.78, 0.84, 0.95],
    spot: [0.0, 0.0, 0.0, 0.0],
};

impl CloudProfile {
    /// Профиль по `modelId` тела. `None` — облаков нет (луны, станции,
    /// пустынные/ледяные миры без атмосферы).
    ///
    /// Контент задаёт профиль явно (`jupiter`, `saturn`, ...), потому что
    /// тип один на несколько планет; старые id типов поддержаны для
    /// фикстур и обратной совместимости.
    pub fn for_model(model_id: &str) -> Option<Self> {
        match model_id {
            "habitable" | "earth" => Some(EARTHLIKE_CLOUDS),
            "gas_giant" | "jupiter" => Some(GAS_GIANT_CLOUDS),
            "saturn" => Some(SATURN_CLOUDS),
            "uranus" => Some(URANUS_CLOUDS),
            "neptune" => Some(NEPTUNE_CLOUDS),
            "venus" | "greenhouse" => Some(VENUS_CLOUDS),
            "ocean" => Some(OCEAN_CLOUDS),
            _ => None,
        }
    }
}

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
    /// Покрытие, мягкость, плотность, детализация.
    pub params2: [f32; 4],
    /// Башенность, сила полос, нижняя и верхняя границы слоя.
    pub params3: [f32; 4],
    /// Цвет облака (rgb) и серебряный множитель (w).
    pub tint: [f32; 4],
    /// Цвет неба (rgb) и прозрачность объёмного слоя (w): 0 — облака
    /// полностью отданы 2D-слою дальнего плана.
    pub sky_tint: [f32; 4],
    /// Большое пятно: широта, долгота, угловой размер, сила.
    pub params4: [f32; 4],
}

pub const CLOUD_UNIFORM_BYTES: usize = std::mem::size_of::<CloudUniform>();

/// Шаг динамического offset: wgpu требует выравнивание 256 байт.
pub const CLOUD_UNIFORM_STRIDE: usize = 256;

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
/// `time_seconds` — время анимации (в LWJGL это `tick / 30`); `opacity` —
/// доля объёмного слоя при переходе к 2D-облакам дальнего плана.
// The eight inputs are the public per-planet cloud contract (camera, planet,
// light, time, profile, fade); grouping them into a struct would change the
// published helper API and every call site for no functional gain.
#[allow(clippy::too_many_arguments)]
pub fn cloud_uniform(
    view_projection: Mat4,
    center: Vec3,
    radius: f32,
    eye: Vec3,
    sun_direction: Vec3,
    time_seconds: f32,
    profile: &CloudProfile,
    opacity: f32,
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
        params: [rotation.cos(), rotation.sin(), 1.0, profile.steps],
        params2: [
            profile.coverage,
            profile.softness,
            profile.density,
            profile.detail,
        ],
        params3: [profile.towering, profile.bands, profile.bottom, profile.top],
        tint: [profile.tint[0], profile.tint[1], profile.tint[2], 1.0],
        sky_tint: [
            profile.sky_tint[0],
            profile.sky_tint[1],
            profile.sky_tint[2],
            opacity.clamp(0.0, 1.0),
        ],
        params4: profile.spot,
    }
}

/// Радиус планеты на экране в пикселях.
///
/// Для перспективной матрицы `clip.y = f * view.y`, а `w` — глубина, поэтому
/// радиус диска ≈ `radius * f * height / (2 * depth)`. По этой величине
/// рендерер выбирает объёмные облака (близко) или 2D-слой (далеко).
pub fn projected_radius_px(view_projection: Mat4, center: Vec3, radius: f32, height: f32) -> f32 {
    let clip = view_projection * center.extend(1.0);
    let depth = clip.w.abs().max(1e-3);
    let focal = view_projection.y_axis.y.abs();
    radius.max(0.0) * focal * height * 0.5 / depth
}

/// Порог переключения облаков на 2D-слой, пикселей радиуса диска.
pub const CLOUD_2D_NEAR_PX: f32 = 90.0;
/// Верхняя граница кроссфейда: дальше этого объёмных облаков нет.
pub const CLOUD_2D_FAR_PX: f32 = 140.0;

/// Доли объёмного и 2D-слоя по радиусу диска на экране.
///
/// В переходной зоне `90..140 px` оба слоя смешиваются, поэтому облака не
/// «прыгают» при пересечении порога.
pub fn cloud_layer_weights(radius_px: f32) -> (f32, f32) {
    let span = (CLOUD_2D_FAR_PX - CLOUD_2D_NEAR_PX).max(1.0);
    let volumetric = ((radius_px - CLOUD_2D_NEAR_PX) / span).clamp(0.0, 1.0);
    (volumetric, 1.0 - volumetric)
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
    hdr_composite_pipeline: wgpu::RenderPipeline,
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
        hdr_color_format: wgpu::TextureFormat,
        size: [u32; 2],
    ) -> Self {
        let (noise_texture, erosion_texture, weather_texture) = bake_fields(device, queue);

        // Один буфер на все облачные тела: динамический offset 256 байт —
        // требование wgpu к выравниванию uniform-границ.
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("oncraft-cloud-uniform"),
            size: (CLOUD_UNIFORM_STRIDE * MAX_CLOUD_BODIES) as u64,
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
                        size: wgpu::BufferSize::new(CLOUD_UNIFORM_BYTES as u64),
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
        let composite_pipeline = create_composite_pipeline(
            device,
            &composite_shader,
            &composite_layout,
            color_format,
            "oncraft-cloud-composite-pipeline",
        );
        let hdr_composite_pipeline = create_composite_pipeline(
            device,
            &composite_shader,
            &composite_layout,
            hdr_color_format,
            "oncraft-cloud-composite-hdr-pipeline",
        );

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
            hdr_composite_pipeline,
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
        queue.write_buffer(&self.composite_uniform, 0, bytemuck::bytes_of(&uniform));
    }

    /// Записать uniform облачного тела `index`. Должно идти до submit.
    pub fn update(&self, queue: &wgpu::Queue, index: usize, uniform: &CloudUniform) {
        debug_assert!(index < MAX_CLOUD_BODIES);
        queue.write_buffer(
            &self.uniform,
            (index * CLOUD_UNIFORM_STRIDE) as u64,
            bytemuck::bytes_of(uniform),
        );
    }

    /// Нарисовать облака тела `index` в low-res цель и скомпоновать поверх кадра.
    pub fn encode(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        index: usize,
    ) {
        self.encode_with_pipeline(encoder, color_view, index, false);
    }

    /// То же, но композит в линейную HDR-цель: отдельный пайплайн нужен
    /// потому, что wgpu требует совпадения формата color attachment.
    pub fn encode_hdr(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        index: usize,
    ) {
        self.encode_with_pipeline(encoder, color_view, index, true);
    }

    fn encode_with_pipeline(
        &self,
        encoder: &mut wgpu::CommandEncoder,
        color_view: &wgpu::TextureView,
        index: usize,
        hdr: bool,
    ) {
        debug_assert!(index < MAX_CLOUD_BODIES);
        let offset = (index * CLOUD_UNIFORM_STRIDE) as u32;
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
            pass.set_bind_group(0, &self.bind_group, &[offset]);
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
            pass.set_pipeline(if hdr {
                &self.hdr_composite_pipeline
            } else {
                &self.composite_pipeline
            });
            pass.set_bind_group(0, &self.composite_bind_group, &[]);
            pass.draw(0..3, 0..1);
        }
    }

    /// Текстуры полей. Держим их живыми до уничтожения рендерера.
    pub fn field_textures(&self) -> (&wgpu::Texture, &wgpu::Texture, &wgpu::Texture) {
        (
            &self.noise_texture,
            &self.erosion_texture,
            &self.weather_texture,
        )
    }

    /// Погодная карта с мип-цепью — общая с 2D-слоем дальнего плана.
    pub fn weather_texture(&self) -> &wgpu::Texture {
        &self.weather_texture
    }
}

fn create_composite_pipeline(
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
    })
}

fn create_cloud_bgl(device: &wgpu::Device) -> wgpu::BindGroupLayout {
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("oncraft-cloud-bgl"),
        entries: &[
            uniform_entry_dynamic(0),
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
    uniform_entry_inner(binding, false)
}

/// Uniform облачного тела: у каждой планеты свой offset в общем буфере.
fn uniform_entry_dynamic(binding: u32) -> wgpu::BindGroupLayoutEntry {
    uniform_entry_inner(binding, true)
}

fn uniform_entry_inner(binding: u32, dynamic: bool) -> wgpu::BindGroupLayoutEntry {
    wgpu::BindGroupLayoutEntry {
        binding,
        // CloudUniforms читается и вершинным, и фрагментным шейдером;
        // WeatherUniforms — compute-шейдером. Один layout на все стадии.
        visibility: wgpu::ShaderStages::VERTEX_FRAGMENT | wgpu::ShaderStages::COMPUTE,
        ty: wgpu::BindingType::Buffer {
            ty: wgpu::BufferBindingType::Uniform,
            has_dynamic_offset: dynamic,
            // Размер фиксируем только для облачного uniform: у погодного и
            // композитного буферы меньше (32 и 16 байт), общий минимум их
            // сломал бы. Для них хватает проверки WGSL-структуры.
            min_binding_size: if dynamic {
                wgpu::BufferSize::new(CLOUD_UNIFORM_BYTES as u64)
            } else {
                None
            },
        },
        count: None,
    }
}

fn texture_entry(
    binding: u32,
    dimension: wgpu::TextureViewDimension,
) -> wgpu::BindGroupLayoutEntry {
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
    // Погодная карта нужна ещё и 2D-слою: мип-цепь строится на CPU после
    // запекания, поэтому карта читается обратно через staging-буфер.
    let weather_bytes = (WEATHER_WIDTH * WEATHER_HEIGHT) as u64 * 4;
    let weather_staging = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("oncraft-cloud-weather-readback"),
        size: weather_bytes,
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });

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
    encoder.copy_buffer_to_buffer(&weather_buffer, 0, &weather_staging, 0, weather_bytes);
    queue.submit(Some(encoder.finish()));

    let weather_texture = create_weather_texture(device, queue, &weather_staging);
    (noise_texture, erosion_texture, weather_texture)
}

/// Прочитать запечённую погодную карту и создать текстуру с мип-цепью.
///
/// Мипы обязательны 2D-слою: издалека сэмплер должен брать размытые уровни,
/// иначе та же карта алиасит на маленьком диске. Стоимость — один readback
/// на старте (512×256 RGBA, полмегабайта).
fn create_weather_texture(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    staging: &wgpu::Buffer,
) -> wgpu::Texture {
    let slice = staging.slice(..);
    slice.map_async(wgpu::MapMode::Read, |_| {});
    device
        .poll(wgpu::PollType::wait_indefinitely())
        .expect("weather readback poll");
    let asset = {
        let data = slice.get_mapped_range().expect("weather readback mapped");
        model_asset::TextureAsset {
            width: WEATHER_WIDTH,
            height: WEATHER_HEIGHT,
            rgba: data.to_vec(),
        }
    };
    staging.unmap();
    let levels = model_asset::generate_mip_chain(&asset);
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("oncraft-cloud-weather"),
        size: wgpu::Extent3d {
            width: WEATHER_WIDTH,
            height: WEATHER_HEIGHT,
            depth_or_array_layers: 1,
        },
        mip_level_count: levels.len() as u32,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8Unorm,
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
    texture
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
        assert!((offset[2] - 3.138_39).abs() < 1e-3, "{offset:?}");
    }

    #[test]
    fn uniform_layout_is_a_multiple_of_sixteen() {
        assert_eq!(208, CLOUD_UNIFORM_BYTES);
        assert_eq!(16, COMPOSITE_UNIFORM_BYTES);
        assert_eq!(32, WEATHER_UNIFORM_BYTES);
        const {
            assert!(CLOUD_UNIFORM_STRIDE >= CLOUD_UNIFORM_BYTES);
        }
    }

    #[test]
    fn cloud_target_keeps_aspect_and_never_collapses() {
        assert_eq!([1024, 576], cloud_target_size(1280, 720));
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
            &EARTHLIKE_CLOUDS,
            0.75,
        );
        assert_eq!([0.0, 0.0, 7.0, 0.0], uniform.camera_local);
        assert!((uniform.sun_direction[1] - 0.8796).abs() < 1e-3);
        assert_eq!([0.0, 0.0, 0.0, 0.0], uniform.wind_time);
        assert_eq!(1.0, uniform.params[0]);
        assert_eq!(0.0, uniform.params[1]);
        assert_eq!(EARTHLIKE_CLOUDS.steps, uniform.params[3]);
        assert_eq!(EARTHLIKE_CLOUDS.coverage, uniform.params2[0]);
        assert_eq!(EARTHLIKE_CLOUDS.bottom, uniform.params3[2]);
        assert_eq!(0.75, uniform.sky_tint[3]);
        assert_eq!(EARTHLIKE_CLOUDS.spot, uniform.params4);
    }

    #[test]
    fn profiles_are_selected_by_model_and_differ() {
        assert_eq!(Some(EARTHLIKE_CLOUDS), CloudProfile::for_model("habitable"));
        assert_eq!(Some(GAS_GIANT_CLOUDS), CloudProfile::for_model("gas_giant"));
        assert_eq!(None, CloudProfile::for_model("moon"));
        assert_eq!(None, CloudProfile::for_model(""));
        const {
            assert!(GAS_GIANT_CLOUDS.bands > 0.0);
            assert!(EARTHLIKE_CLOUDS.bands < 0.01);
            assert!(GAS_GIANT_CLOUDS.top > EARTHLIKE_CLOUDS.top);
        }
        // Пятно есть только у газового гиганта.
        assert_eq!(0.0, EARTHLIKE_CLOUDS.spot[3]);
        const {
            assert!(GAS_GIANT_CLOUDS.spot[3] > 0.0);
            assert!(GAS_GIANT_CLOUDS.spot[2] > 0.0);
        }
    }

    #[test]
    fn cloud_layer_weights_crossfade_between_thresholds() {
        assert_eq!((0.0, 1.0), cloud_layer_weights(40.0));
        assert_eq!((0.0, 1.0), cloud_layer_weights(CLOUD_2D_NEAR_PX));
        assert_eq!((1.0, 0.0), cloud_layer_weights(CLOUD_2D_FAR_PX));
        assert_eq!((1.0, 0.0), cloud_layer_weights(400.0));
        let (near, far) = cloud_layer_weights(115.0);
        assert!((near - 0.5).abs() < 1e-3);
        assert!((near + far - 1.0).abs() < 1e-6);
    }

    #[test]
    fn solar_system_planets_get_their_own_profiles() {
        assert_eq!(Some(EARTHLIKE_CLOUDS), CloudProfile::for_model("earth"));
        assert_eq!(Some(GAS_GIANT_CLOUDS), CloudProfile::for_model("jupiter"));
        assert_eq!(Some(SATURN_CLOUDS), CloudProfile::for_model("saturn"));
        assert_eq!(Some(URANUS_CLOUDS), CloudProfile::for_model("uranus"));
        assert_eq!(Some(NEPTUNE_CLOUDS), CloudProfile::for_model("neptune"));
        assert_eq!(Some(VENUS_CLOUDS), CloudProfile::for_model("venus"));
        // У твёрдых миров Солнечной системы облаков нет.
        for model in ["mercury", "mars", "ceres", "pluto", "moon"] {
            assert_eq!(None, CloudProfile::for_model(model), "{model}");
        }
        // Сатурн без пятна, Юпитер с пятном.
        assert_eq!(0.0, SATURN_CLOUDS.spot[3]);
        const {
            assert!(GAS_GIANT_CLOUDS.spot[3] > 0.0);
        }
        // Венера плотнее Земли, полос у неё нет.
        const {
            assert!(VENUS_CLOUDS.coverage > EARTHLIKE_CLOUDS.coverage);
        }
        assert_eq!(0.0, VENUS_CLOUDS.bands);
        // Ледяные гиганты полосатые, но слабее газовых.
        const {
            assert!(URANUS_CLOUDS.bands > 0.0);
            assert!(URANUS_CLOUDS.bands < GAS_GIANT_CLOUDS.bands);
            assert!(NEPTUNE_CLOUDS.tint[2] > NEPTUNE_CLOUDS.tint[0]);
            assert!(URANUS_CLOUDS.tint[1] > URANUS_CLOUDS.tint[0]);
        }
    }

    #[test]
    fn projected_radius_shrinks_with_distance() {
        // Простая перспектива с f = 1 (fov 90°) и глубиной w = -z.
        let projection = Mat4::from_cols(
            glam::Vec4::new(1.0, 0.0, 0.0, 0.0),
            glam::Vec4::new(0.0, 1.0, 0.0, 0.0),
            glam::Vec4::new(0.0, 0.0, -1.0, -1.0),
            glam::Vec4::new(0.0, 0.0, 0.0, 0.0),
        );
        let close = projected_radius_px(projection, Vec3::new(0.0, 0.0, -100.0), 10.0, 720.0);
        let far = projected_radius_px(projection, Vec3::new(0.0, 0.0, -400.0), 10.0, 720.0);
        // Радиус диска = r * f * height / (2 * depth).
        assert!((close - 36.0).abs() < 0.5, "{close}");
        assert!((far - 9.0).abs() < 0.5, "{far}");
        assert!(close > far);
    }
}
