//! Terrain core: heightmap, chunks, LOD и бесшовные меши без GPU.
//!
//! Модуль не знает о `wgpu`: он выдаёт CPU-меш и правила выбора LOD, а
//! рендерер только загружает вершины/индексы в буферы. Здесь нет ни
//! текстурирования, ни материалов — только геометрия и веса слоёв splat.
//!
//! # Мир
//!
//! Мир квадратный и центрирован в начале координат: `x` и `z` лежат в
//! `[-world_size / 2, +world_size / 2]`, `y` направлен вверх. Сэмплы
//! [`Heightmap`] нормированы (0..1), мировые высоты — `sample *
//! height_scale`.
//!
//! # LOD и швы
//!
//! Соседние чанки на общей границе используют одни и те же мировые
//! координаты вершин: позиция считается от индекса чанка, а не накоплением
//! `chunk_size`, поэтому конечные точки рёбер совпадают. На разных LOD
//! низкодетальное ребро — хорда между вершинами высокодетального, и
//! вертикальное расхождение ограничено ошибкой LOD.
//!
//! Каждый чанк строит вертикальную юбку (skirt) по всему периметру:
//! верхняя кромка юбки — ровно вершины видимого края, нижняя опущена на
//! [`TerrainConfig::skirt_depth_meters`]. **Правило шва:** глубина юбки
//! должна быть не меньше максимального вертикального расхождения краёв
//! соседних LOD (с запасом). Тогда более высокий край своей юбкой
//! перекрывает щель до более низкого; юбки есть с обеих сторон, поэтому
//! порядок отрисовки не важен. Юбка не меняет верхнюю поверхность и не
//! выходит за границы чанка по `x/z`, поэтому z-fighting на ходимой
//! поверхности не появляется.
//!
//! # Детерминизм
//!
//! Все вычисления — чистые функции от конфигурации, heightmap и камеры.
//! Нет `HashMap`, случайности, времени или параллельных редукций: один и
//! тот же вход даёт побитово тот же меш.

use std::fmt;

use glam::{Vec2, Vec3};

/// Количество слоёв splat-маски. Ровно столько весов отдаёт
/// [`SplatWeights`]; рендерер упаковывает их в texture array/vertex attribute.
pub const TERRAIN_SPLAT_LAYERS: usize = 4;

/// Индексы слоёв splat в порядке [`SplatWeights::weights`].
pub const SPLAT_SAND: usize = 0;
pub const SPLAT_GRASS: usize = 1;
pub const SPLAT_ROCK: usize = 2;
pub const SPLAT_SNOW: usize = 3;

/// Референсная высота окна, для которой заданы дистанции LOD по умолчанию.
pub const LOD_REFERENCE_VIEWPORT_HEIGHT: f32 = 1080.0;
/// Референсный вертикальный FOV (60°), для которого заданы дистанции LOD.
pub const LOD_REFERENCE_FOV_Y: f32 = std::f32::consts::FRAC_PI_3;

pub const DEFAULT_WORLD_SIZE_METERS: f32 = 16_384.0;
/// Количество чанков по каждой оси: 64×64 при 16×16 км даёт чанк 256 м.
pub const DEFAULT_CHUNKS: u32 = 64;
pub const DEFAULT_HEIGHT_SCALE_METERS: f32 = 512.0;
/// 4 LOD-кольца: 0 — самый детальный, 3 — самый грубый.
pub const DEFAULT_MAX_LOD_LEVELS: u32 = 4;
/// Квадов на сторону чанка на LOD 0.
pub const DEFAULT_BASE_SEGMENTS: u32 = 32;
pub const DEFAULT_LOD_SCREEN_ERROR_PIXELS: f32 = 16.0;
pub const DEFAULT_LOD_HYSTERESIS: f32 = 0.1;
/// Глубина юбки по умолчанию как доля `height_scale`.
pub const DEFAULT_SKIRT_DEPTH_RATIO: f32 = 0.125;

/// Ошибки terrain core. Все проверки выполняются без паник: битые входные
/// данные возвращают вариант ошибки, а не `NaN` в меше.
#[derive(Debug, Clone, PartialEq)]
pub enum TerrainError {
    EmptyHeightmap,
    SampleCountMismatch { expected: usize, actual: usize },
    NonFiniteSample { index: usize },
    SampleIndexOutOfBounds { x: u32, z: u32 },
    InvalidWorldSize(f32),
    InvalidChunkCount { chunks_x: u32, chunks_z: u32 },
    InvalidHeightScale(f32),
    InvalidLodLevels(u32),
    InvalidBaseSegments(u32),
    InvalidLodDistances { expected: usize, actual: usize },
    InvalidLodDistance { lod: usize, value: f32 },
    NonIncreasingLodDistances { lod: usize },
    InvalidLodScreenError(f32),
    InvalidHysteresis(f32),
    InvalidSkirtDepth(f32),
    InvalidLod { lod: u32, max_lod: u32 },
    InvalidChunk { x: u32, z: u32 },
    SampleOutOfBounds { x: f32, z: f32 },
    MeshTooLarge,
}

impl fmt::Display for TerrainError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::EmptyHeightmap => write!(f, "heightmap must have non-zero width and height"),
            Self::SampleCountMismatch { expected, actual } => {
                write!(f, "heightmap expects {expected} samples, got {actual}")
            }
            Self::NonFiniteSample { index } => {
                write!(f, "heightmap sample {index} is not finite")
            }
            Self::SampleIndexOutOfBounds { x, z } => {
                write!(f, "heightmap sample index ({x}, {z}) is out of bounds")
            }
            Self::InvalidWorldSize(value) => write!(f, "invalid terrain world size: {value}"),
            Self::InvalidChunkCount { chunks_x, chunks_z } => {
                write!(f, "invalid terrain chunk count: {chunks_x}x{chunks_z}")
            }
            Self::InvalidHeightScale(value) => write!(f, "invalid terrain height scale: {value}"),
            Self::InvalidLodLevels(value) => write!(f, "invalid LOD level count: {value}"),
            Self::InvalidBaseSegments(value) => write!(f, "invalid LOD base segments: {value}"),
            Self::InvalidLodDistances { expected, actual } => {
                write!(f, "expected {expected} LOD distances, got {actual}")
            }
            Self::InvalidLodDistance { lod, value } => {
                write!(f, "LOD distance {lod} is invalid: {value}")
            }
            Self::NonIncreasingLodDistances { lod } => {
                write!(
                    f,
                    "LOD distance {lod} must be greater than the previous one"
                )
            }
            Self::InvalidLodScreenError(value) => {
                write!(f, "invalid LOD screen error budget: {value}")
            }
            Self::InvalidHysteresis(value) => write!(f, "invalid LOD hysteresis: {value}"),
            Self::InvalidSkirtDepth(value) => write!(f, "invalid skirt depth: {value}"),
            Self::InvalidLod { lod, max_lod } => {
                write!(f, "LOD {lod} is out of range 0..={max_lod}")
            }
            Self::InvalidChunk { x, z } => write!(f, "chunk ({x}, {z}) is out of bounds"),
            Self::SampleOutOfBounds { x, z } => {
                write!(f, "terrain sample ({x}, {z}) is outside the world")
            }
            Self::MeshTooLarge => write!(f, "terrain mesh does not fit into 32-bit indices"),
        }
    }
}

impl std::error::Error for TerrainError {}

// ---------------------------------------------------------------------------
// Heightmap
// ---------------------------------------------------------------------------

/// Сетка высот: `width × height` сэмплов в row-major порядке, `x` — быстрая
/// ось. Значения нормированы; мировую высоту даёт умножение на
/// [`TerrainConfig::height_scale`].
#[derive(Debug, Clone, PartialEq)]
pub struct Heightmap {
    width: u32,
    height: u32,
    samples: Vec<f32>,
}

impl Heightmap {
    /// Создать heightmap из готовых сэмплов. `NaN`/бесконечности запрещены:
    /// иначе они попадут в меш и нормали.
    pub fn new(width: u32, height: u32, samples: Vec<f32>) -> Result<Self, TerrainError> {
        if width == 0 || height == 0 {
            return Err(TerrainError::EmptyHeightmap);
        }
        let expected = width as usize * height as usize;
        if samples.len() != expected {
            return Err(TerrainError::SampleCountMismatch {
                expected,
                actual: samples.len(),
            });
        }
        if let Some(index) = samples.iter().position(|value| !value.is_finite()) {
            return Err(TerrainError::NonFiniteSample { index });
        }
        Ok(Self {
            width,
            height,
            samples,
        })
    }

    /// Построить heightmap функцией от индексов `(x, z)`.
    pub fn from_fn(
        width: u32,
        height: u32,
        mut sample: impl FnMut(u32, u32) -> f32,
    ) -> Result<Self, TerrainError> {
        if width == 0 || height == 0 {
            return Err(TerrainError::EmptyHeightmap);
        }
        let mut samples = Vec::with_capacity(width as usize * height as usize);
        for z in 0..height {
            for x in 0..width {
                samples.push(sample(x, z));
            }
        }
        Self::new(width, height, samples)
    }

    /// Плоская карта с одним значением во всех сэмплах.
    pub fn flat(width: u32, height: u32, value: f32) -> Result<Self, TerrainError> {
        Self::from_fn(width, height, |_, _| value)
    }

    pub fn width(&self) -> u32 {
        self.width
    }

    pub fn height(&self) -> u32 {
        self.height
    }

    /// Сырые сэмплы в row-major порядке.
    pub fn samples(&self) -> &[f32] {
        &self.samples
    }

    /// Сэмпл по индексу сетки.
    pub fn get(&self, x: u32, z: u32) -> Option<f32> {
        if x >= self.width || z >= self.height {
            return None;
        }
        self.samples.get((z * self.width + x) as usize).copied()
    }

    /// Изменить сэмпл. Значение обязано быть конечным.
    pub fn set(&mut self, x: u32, z: u32, value: f32) -> Result<(), TerrainError> {
        if x >= self.width || z >= self.height {
            return Err(TerrainError::SampleIndexOutOfBounds { x, z });
        }
        if !value.is_finite() {
            return Err(TerrainError::NonFiniteSample {
                index: (z * self.width + x) as usize,
            });
        }
        self.samples[(z * self.width + x) as usize] = value;
        Ok(())
    }

    /// Минимум и максимум сэмплов.
    pub fn height_range(&self) -> (f32, f32) {
        let mut min = self.samples[0];
        let mut max = self.samples[0];
        for &value in &self.samples[1..] {
            min = min.min(value);
            max = max.max(value);
        }
        (min, max)
    }

    /// Детерминированная билинейная выборка в нормированных координатах.
    /// Координаты зажимаются в `[0, 1]`; `NaN` трактуется как 0. Углы
    /// возвращают ровно угловые сэмплы, центр — билинейную смесь.
    pub fn sample_normalized(&self, u: f32, v: f32) -> f32 {
        let u = if u.is_finite() {
            u.clamp(0.0, 1.0)
        } else {
            0.0
        };
        let v = if v.is_finite() {
            v.clamp(0.0, 1.0)
        } else {
            0.0
        };

        let fx = u * (self.width - 1) as f32;
        let fz = v * (self.height - 1) as f32;

        let x0 = fx.floor().min((self.width - 1) as f32) as u32;
        let z0 = fz.floor().min((self.height - 1) as f32) as u32;
        let x1 = (x0 + 1).min(self.width - 1);
        let z1 = (z0 + 1).min(self.height - 1);

        let tx = fx - x0 as f32;
        let tz = fz - z0 as f32;

        let h00 = self.samples[(z0 * self.width + x0) as usize];
        let h10 = self.samples[(z0 * self.width + x1) as usize];
        let h01 = self.samples[(z1 * self.width + x0) as usize];
        let h11 = self.samples[(z1 * self.width + x1) as usize];

        let top = h00 + (h10 - h00) * tx;
        let bottom = h01 + (h11 - h01) * tx;
        top + (bottom - top) * tz
    }

    /// Выборка в мировых координатах `x/z`. Точка вне мира (с допуском на
    /// округление границ) даёт `None`; внутри — билинейную высоту сэмпла.
    pub fn sample_world(&self, x: f32, z: f32, world_size_meters: f32) -> Option<f32> {
        if !world_size_meters.is_finite() || world_size_meters <= 0.0 {
            return None;
        }
        if !x.is_finite() || !z.is_finite() {
            return None;
        }
        let half = world_size_meters * 0.5;
        let epsilon = world_size_meters * 1.0e-6;
        if x < -half - epsilon || x > half + epsilon || z < -half - epsilon || z > half + epsilon {
            return None;
        }
        let x = x.clamp(-half, half);
        let z = z.clamp(-half, half);
        let u = x / world_size_meters + 0.5;
        let v = z / world_size_meters + 0.5;
        Some(self.sample_normalized(u, v))
    }

    /// Нормаль из центральных разностей. `height_scale` переводит
    /// нормированные сэмплы в метры. Вне мира возвращает `None`; на плоской
    /// карте — ровно `+Y`.
    pub fn normal_world(
        &self,
        x: f32,
        z: f32,
        world_size_meters: f32,
        height_scale: f32,
    ) -> Option<Vec3> {
        self.sample_world(x, z, world_size_meters)?;
        if !height_scale.is_finite() {
            return None;
        }
        let half = world_size_meters * 0.5;
        let u = (x.clamp(-half, half) / world_size_meters + 0.5).clamp(0.0, 1.0);
        let v = (z.clamp(-half, half) / world_size_meters + 0.5).clamp(0.0, 1.0);

        let step_u = if self.width > 1 {
            1.0 / (self.width - 1) as f32
        } else {
            0.0
        };
        let step_v = if self.height > 1 {
            1.0 / (self.height - 1) as f32
        } else {
            0.0
        };
        let left = self.sample_normalized(u - step_u, v);
        let right = self.sample_normalized(u + step_u, v);
        let down = self.sample_normalized(u, v - step_v);
        let up = self.sample_normalized(u, v + step_v);

        let dx = if self.width > 1 {
            world_size_meters / (self.width - 1) as f32
        } else {
            world_size_meters
        };
        let dz = if self.height > 1 {
            world_size_meters / (self.height - 1) as f32
        } else {
            world_size_meters
        };

        // y = height(x, z); нормаль = normalize(-dh/dx, 1, -dh/dz).
        let dh_dx = (right - left) * height_scale / (2.0 * dx);
        let dh_dz = (up - down) * height_scale / (2.0 * dz);
        let normal = Vec3::new(-dh_dx, 1.0, -dh_dz);
        let length = normal.length();
        if length.is_finite() && length > 0.0 {
            Some(normal / length)
        } else {
            Some(Vec3::Y)
        }
    }
}

// ---------------------------------------------------------------------------
// Config and camera
// ---------------------------------------------------------------------------

/// Параметры мира, LOD и юбок. После `new`/`Default` конфигурация валидна;
/// [`Self::validate`] проверяет и вручную собранные структуры.
#[derive(Debug, Clone, PartialEq)]
pub struct TerrainConfig {
    pub world_size_meters: f32,
    pub chunks_x: u32,
    pub chunks_z: u32,
    /// Метры на единицу нормированного сэмпла heightmap.
    pub height_scale: f32,
    /// Сколько LOD-уровней доступно: `0..max_lod_levels`.
    pub max_lod_levels: u32,
    /// Квадов на сторону чанка на LOD 0; каждый следующий LOD делит на 2.
    pub base_segments: u32,
    /// Бюджет экранной ошибки (пиксели) на референсном окне 1080p/60°.
    /// Из него выводятся дистанции LOD по умолчанию.
    pub lod_screen_error_pixels: f32,
    /// Максимальная дистанция (метры) для LOD `i`, `i = 0..max_lod_levels-1`.
    /// Последний LOD работает дальше последней дистанции.
    pub lod_distances_meters: Vec<f32>,
    /// Доля дистанции, на которую LOD «залипает» при переключении.
    pub lod_hysteresis: f32,
    /// Вертикальная глубина юбки по периметру чанка.
    pub skirt_depth_meters: f32,
}

impl TerrainConfig {
    /// Конфигурация с разумными значениями для 16×16 км (64×64 чанка).
    pub fn new(
        world_size_meters: f32,
        chunks_x: u32,
        chunks_z: u32,
        height_scale: f32,
        max_lod_levels: u32,
    ) -> Result<Self, TerrainError> {
        let skirt_depth_meters = if height_scale.is_finite() && height_scale > 0.0 {
            (height_scale * DEFAULT_SKIRT_DEPTH_RATIO).max(1.0)
        } else {
            1.0
        };
        let mut config = Self {
            world_size_meters,
            chunks_x,
            chunks_z,
            height_scale,
            max_lod_levels,
            base_segments: DEFAULT_BASE_SEGMENTS,
            lod_screen_error_pixels: DEFAULT_LOD_SCREEN_ERROR_PIXELS,
            lod_distances_meters: Vec::new(),
            lod_hysteresis: DEFAULT_LOD_HYSTERESIS,
            skirt_depth_meters,
        };
        config.lod_distances_meters = config.reference_lod_distances();
        config.validate()?;
        Ok(config)
    }

    /// Проверить все поля. Вызывается [`Terrain::new`] и доступен для
    /// конфигураций, собранных вручную.
    pub fn validate(&self) -> Result<(), TerrainError> {
        if !self.world_size_meters.is_finite() || self.world_size_meters <= 0.0 {
            return Err(TerrainError::InvalidWorldSize(self.world_size_meters));
        }
        if self.chunks_x == 0 || self.chunks_z == 0 {
            return Err(TerrainError::InvalidChunkCount {
                chunks_x: self.chunks_x,
                chunks_z: self.chunks_z,
            });
        }
        if !self.height_scale.is_finite() || self.height_scale <= 0.0 {
            return Err(TerrainError::InvalidHeightScale(self.height_scale));
        }
        if self.max_lod_levels == 0 {
            return Err(TerrainError::InvalidLodLevels(self.max_lod_levels));
        }
        if self.base_segments == 0 {
            return Err(TerrainError::InvalidBaseSegments(self.base_segments));
        }
        if !self.lod_screen_error_pixels.is_finite() || self.lod_screen_error_pixels <= 0.0 {
            return Err(TerrainError::InvalidLodScreenError(
                self.lod_screen_error_pixels,
            ));
        }

        let expected = self.max_lod_levels.saturating_sub(1) as usize;
        if self.lod_distances_meters.len() != expected {
            return Err(TerrainError::InvalidLodDistances {
                expected,
                actual: self.lod_distances_meters.len(),
            });
        }
        let mut previous = 0.0f32;
        for (lod, distance) in self.lod_distances_meters.iter().copied().enumerate() {
            if !distance.is_finite() || distance <= 0.0 {
                return Err(TerrainError::InvalidLodDistance {
                    lod,
                    value: distance,
                });
            }
            if lod > 0 && distance <= previous {
                return Err(TerrainError::NonIncreasingLodDistances { lod });
            }
            previous = distance;
        }

        if !self.lod_hysteresis.is_finite()
            || self.lod_hysteresis < 0.0
            || self.lod_hysteresis >= 1.0
        {
            return Err(TerrainError::InvalidHysteresis(self.lod_hysteresis));
        }
        if !self.skirt_depth_meters.is_finite() || self.skirt_depth_meters <= 0.0 {
            return Err(TerrainError::InvalidSkirtDepth(self.skirt_depth_meters));
        }
        Ok(())
    }

    /// Размер чанка по оси X в метрах.
    pub fn chunk_size_x_meters(&self) -> f32 {
        self.world_size_meters / self.chunks_x as f32
    }

    /// Размер чанка по оси Z в метрах.
    pub fn chunk_size_z_meters(&self) -> f32 {
        self.world_size_meters / self.chunks_z as f32
    }

    /// Больший из размеров чанка: из него считается экранная ошибка.
    pub fn chunk_size_meters(&self) -> f32 {
        self.chunk_size_x_meters().max(self.chunk_size_z_meters())
    }

    /// Квадов на сторону чанка для LOD. Каждый следующий LOD делит число
    /// квадов на два, но не ниже одного.
    pub fn lod_segments(&self, lod: u32) -> u32 {
        self.base_segments.checked_shr(lod).unwrap_or(0).max(1)
    }

    /// Максимальный допустимый индекс LOD.
    pub fn max_lod(&self) -> u32 {
        self.max_lod_levels.saturating_sub(1)
    }

    /// Оценка геометрической ошибки LOD в метрах: шаг вершин по ребру
    /// чанка. Используется для экранной ошибки и дистанций по умолчанию.
    pub fn geometric_error_meters(&self, lod: u32) -> f32 {
        self.chunk_size_meters() / self.lod_segments(lod) as f32
    }

    /// Дистанции LOD по умолчанию: шаг вершины проецируется в
    /// `lod_screen_error_pixels` пикселей на референсной камере.
    fn reference_lod_distances(&self) -> Vec<f32> {
        let count = self.max_lod_levels.saturating_sub(1) as usize;
        let projection =
            reference_projection_scale() / self.lod_screen_error_pixels.max(f32::MIN_POSITIVE);
        (0..count)
            .map(|lod| self.geometric_error_meters(lod as u32) * projection)
            .collect()
    }
}

impl Default for TerrainConfig {
    fn default() -> Self {
        Self::new(
            DEFAULT_WORLD_SIZE_METERS,
            DEFAULT_CHUNKS,
            DEFAULT_CHUNKS,
            DEFAULT_HEIGHT_SCALE_METERS,
            DEFAULT_MAX_LOD_LEVELS,
        )
        .expect("default terrain config is valid")
    }
}

/// Камера, из которой выбирается LOD. Позиция — мировые координаты;
/// `fov_y_radians` и `viewport_height` задают проецирование экранной ошибки.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct LodCamera {
    pub position: Vec3,
    pub fov_y_radians: f32,
    pub viewport_height: f32,
}

impl Default for LodCamera {
    fn default() -> Self {
        Self {
            position: Vec3::ZERO,
            fov_y_radians: LOD_REFERENCE_FOV_Y,
            viewport_height: LOD_REFERENCE_VIEWPORT_HEIGHT,
        }
    }
}

impl LodCamera {
    pub fn new(position: Vec3) -> Self {
        Self {
            position,
            ..Self::default()
        }
    }

    /// Масштаб проецирования `viewport_height / (2 * tan(fov/2))`.
    /// Некорректные поля дают референсный масштаб, а не `NaN`.
    pub fn projection_scale(&self) -> f32 {
        projection_scale_for(self.fov_y_radians, self.viewport_height)
    }
}

fn projection_scale_for(fov_y_radians: f32, viewport_height: f32) -> f32 {
    if fov_y_radians.is_finite()
        && fov_y_radians > 0.01
        && fov_y_radians < std::f32::consts::PI - 0.01
        && viewport_height.is_finite()
        && viewport_height > 0.0
    {
        viewport_height / (2.0 * (fov_y_radians * 0.5).tan())
    } else {
        reference_projection_scale()
    }
}

fn reference_projection_scale() -> f32 {
    LOD_REFERENCE_VIEWPORT_HEIGHT / (2.0 * (LOD_REFERENCE_FOV_Y * 0.5).tan())
}

/// Экранная ошибка LOD в пикселях: `geometric_error * projection / distance`.
/// Нужна для профилирования и проверки бюджета; выбор LOD использует ту же
/// формулу через дистанции. Не даёт `NaN`/`inf` на нулевой дистанции.
pub fn screen_error_pixels(
    config: &TerrainConfig,
    lod: u32,
    distance_meters: f32,
    camera: &LodCamera,
) -> f32 {
    if !distance_meters.is_finite() {
        return f32::INFINITY;
    }
    let distance = distance_meters.max(0.001);
    config.geometric_error_meters(lod) * camera.projection_scale() / distance
}

// ---------------------------------------------------------------------------
// Chunk bounds
// ---------------------------------------------------------------------------

/// Мировые границы чанка. `y` — диапазон `0..height_scale`; точные высоты
/// зависят от heightmap, но для LOD-дистанции достаточно этого AABB.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ChunkBounds {
    pub min_x: f32,
    pub max_x: f32,
    pub min_z: f32,
    pub max_z: f32,
    pub min_y: f32,
    pub max_y: f32,
}

impl ChunkBounds {
    pub fn center(&self) -> Vec3 {
        Vec3::new(
            (self.min_x + self.max_x) * 0.5,
            (self.min_y + self.max_y) * 0.5,
            (self.min_z + self.max_z) * 0.5,
        )
    }

    pub fn center_xz(&self) -> Vec2 {
        Vec2::new(
            (self.min_x + self.max_x) * 0.5,
            (self.min_z + self.max_z) * 0.5,
        )
    }

    pub fn size_x(&self) -> f32 {
        self.max_x - self.min_x
    }

    pub fn size_z(&self) -> f32 {
        self.max_z - self.min_z
    }

    pub fn contains_xz(&self, x: f32, z: f32) -> bool {
        x.is_finite()
            && z.is_finite()
            && x >= self.min_x
            && x <= self.max_x
            && z >= self.min_z
            && z <= self.max_z
    }

    /// Расстояние до AABB. Для нефинитной точки — бесконечность: LOD
    /// выберет самый грубый уровень вместо паники.
    pub fn distance_to(&self, point: Vec3) -> f32 {
        if !point.x.is_finite() || !point.y.is_finite() || !point.z.is_finite() {
            return f32::INFINITY;
        }
        let dx = axis_distance(point.x, self.min_x, self.max_x);
        let dy = axis_distance(point.y, self.min_y, self.max_y);
        let dz = axis_distance(point.z, self.min_z, self.max_z);
        (dx * dx + dy * dy + dz * dz).sqrt()
    }
}

fn axis_distance(value: f32, min: f32, max: f32) -> f32 {
    if value < min {
        min - value
    } else if value > max {
        value - max
    } else {
        0.0
    }
}

// ---------------------------------------------------------------------------
// Chunk, LOD and mesh
// ---------------------------------------------------------------------------

/// Чанк terrain: индекс в сетке мира. Индексы `0..chunks_x/z`; чанк хранит
/// только координаты, конфигурация приходит в методы.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct TerrainChunk {
    pub x: u32,
    pub z: u32,
}

impl TerrainChunk {
    pub const fn new(x: u32, z: u32) -> Self {
        Self { x, z }
    }

    /// Мировые границы чанка или `None`, если индекс вне сетки.
    pub fn bounds(&self, config: &TerrainConfig) -> Option<ChunkBounds> {
        if self.x >= config.chunks_x || self.z >= config.chunks_z {
            return None;
        }
        let min_x = chunk_vertex_world_x(self.x, 0.0, config);
        let max_x = chunk_vertex_world_x(self.x, 1.0, config);
        let min_z = chunk_vertex_world_z(self.z, 0.0, config);
        let max_z = chunk_vertex_world_z(self.z, 1.0, config);
        Some(ChunkBounds {
            min_x,
            max_x,
            min_z,
            max_z,
            min_y: 0.0,
            max_y: config.height_scale,
        })
    }

    pub fn center(&self, config: &TerrainConfig) -> Option<Vec3> {
        self.bounds(config).map(|bounds| bounds.center())
    }

    /// Расстояние от камеры до AABB чанка.
    pub fn distance_to(&self, config: &TerrainConfig, point: Vec3) -> Option<f32> {
        self.bounds(config).map(|bounds| bounds.distance_to(point))
    }

    /// Выбрать LOD по расстоянию и экранной ошибке с гистерезисом.
    ///
    /// Дистанции из [`TerrainConfig::lod_distances_meters`] заданы для
    /// референсной камеры 1080p/60° и масштабируются проекцией текущей
    /// камеры: на 4K детальный LOD остаётся дальше, на широком FOV —
    /// ближе. `previous_lod` — LOD этого же чанка на прошлом кадре;
    /// `None` даёт свежий выбор без залипания. Функция чистая и
    /// детерминированная: при одинаковых аргументах всегда возвращает
    /// один и тот же уровень.
    pub fn select_lod(
        &self,
        config: &TerrainConfig,
        camera: &LodCamera,
        previous_lod: Option<u32>,
    ) -> Option<u32> {
        let bounds = self.bounds(config)?;
        let max_lod = config.max_lod();
        let distance = bounds.distance_to(camera.position);
        let projection_ratio = camera.projection_scale() / reference_projection_scale();

        let mut raw_lod = 0u32;
        for (index, base_distance) in config.lod_distances_meters.iter().copied().enumerate() {
            let threshold = base_distance * projection_ratio;
            if distance > threshold {
                raw_lod = index as u32 + 1;
            } else {
                break;
            }
        }
        raw_lod = raw_lod.min(max_lod);

        let mut lod = previous_lod.unwrap_or(raw_lod).min(max_lod);
        if lod < raw_lod {
            while lod < raw_lod {
                let Some(base_distance) = config.lod_distances_meters.get(lod as usize) else {
                    break;
                };
                let threshold = *base_distance * projection_ratio;
                if distance > threshold * (1.0 + config.lod_hysteresis) {
                    lod += 1;
                } else {
                    break;
                }
            }
        } else if lod > raw_lod {
            while lod > raw_lod {
                let Some(base_distance) = config.lod_distances_meters.get((lod - 1) as usize)
                else {
                    break;
                };
                let threshold = *base_distance * projection_ratio;
                if distance < threshold * (1.0 - config.lod_hysteresis) {
                    lod -= 1;
                } else {
                    break;
                }
            }
        }
        Some(lod)
    }

    /// Сгенерировать CPU-меш чанка на заданном LOD.
    ///
    /// Верхняя поверхность — регулярная сетка `segments × segments` с UV
    /// `0..1` на чанк, нормалями из heightmap и CCW-обходом при взгляде
    /// сверху. По периметру добавляется вертикальная юбка: её верхние
    /// вершины совпадают с крайними вершинами поверхности, нижние опущены
    /// на `skirt_depth_meters`. Индексы сначала идут для поверхности, потом
    /// для юбки; [`TerrainMesh::top_index_count`] отделяет их.
    pub fn mesh(
        &self,
        config: &TerrainConfig,
        heightmap: &Heightmap,
        lod: u32,
    ) -> Result<TerrainMesh, TerrainError> {
        config.validate()?;
        if self.bounds(config).is_none() {
            return Err(TerrainError::InvalidChunk {
                x: self.x,
                z: self.z,
            });
        }
        if lod >= config.max_lod_levels {
            return Err(TerrainError::InvalidLod {
                lod,
                max_lod: config.max_lod(),
            });
        }

        let segments = config.lod_segments(lod);
        let n = segments as usize;
        let stride = n + 1;

        let top_vertex_count = stride
            .checked_mul(stride)
            .ok_or(TerrainError::MeshTooLarge)?;
        let skirt_vertex_count = n.checked_mul(4).ok_or(TerrainError::MeshTooLarge)?;
        let total_vertices = top_vertex_count
            .checked_add(skirt_vertex_count)
            .ok_or(TerrainError::MeshTooLarge)?;
        let top_index_count = 6usize
            .checked_mul(n)
            .and_then(|value| value.checked_mul(n))
            .ok_or(TerrainError::MeshTooLarge)?;
        let skirt_index_count = 24usize.checked_mul(n).ok_or(TerrainError::MeshTooLarge)?;
        let total_indices = top_index_count
            .checked_add(skirt_index_count)
            .ok_or(TerrainError::MeshTooLarge)?;
        if total_vertices > u32::MAX as usize {
            return Err(TerrainError::MeshTooLarge);
        }

        let mut positions = Vec::with_capacity(total_vertices);
        let mut normals = Vec::with_capacity(total_vertices);
        let mut uvs = Vec::with_capacity(total_vertices);

        for z_index in 0..=n {
            let v = z_index as f32 / n as f32;
            let world_z = chunk_vertex_world_z(self.z, v, config);
            for x_index in 0..=n {
                let u = x_index as f32 / n as f32;
                let world_x = chunk_vertex_world_x(self.x, u, config);
                let sample = heightmap
                    .sample_world(world_x, world_z, config.world_size_meters)
                    .ok_or(TerrainError::SampleOutOfBounds {
                        x: world_x,
                        z: world_z,
                    })?;
                let normal = heightmap
                    .normal_world(
                        world_x,
                        world_z,
                        config.world_size_meters,
                        config.height_scale,
                    )
                    .ok_or(TerrainError::SampleOutOfBounds {
                        x: world_x,
                        z: world_z,
                    })?;
                positions.push(Vec3::new(world_x, sample * config.height_scale, world_z));
                normals.push(normal);
                uvs.push(Vec2::new(u, v));
            }
        }

        let mut indices = Vec::with_capacity(total_indices);
        for z_index in 0..n {
            for x_index in 0..n {
                let a = z_index * stride + x_index;
                let b = a + 1;
                let c = a + stride;
                let d = c + 1;
                // (a, c, b) и (b, c, d) дают нормаль +Y при обходе сверху.
                indices.extend_from_slice(&[a as u32, c as u32, b as u32]);
                indices.extend_from_slice(&[b as u32, c as u32, d as u32]);
            }
        }

        // Юбка: нижнее кольцо по периметру, по одной вершине на граничную
        // вершину поверхности. Верхние вершины переиспользуются из сетки,
        // поэтому щели между поверхностью и юбкой нет.
        let skirt_start = positions.len();
        for ring_index in 0..skirt_vertex_count {
            let (top_index, outward) = skirt_ring_vertex(ring_index, n, stride);
            let top = positions[top_index];
            positions.push(Vec3::new(top.x, top.y - config.skirt_depth_meters, top.z));
            normals.push(outward);
            uvs.push(uvs[top_index]);
        }

        for ring_index in 0..skirt_vertex_count {
            let next = (ring_index + 1) % skirt_vertex_count;
            let (top_a, _) = skirt_ring_vertex(ring_index, n, stride);
            let (top_b, _) = skirt_ring_vertex(next, n, stride);
            let bottom_a = skirt_start + ring_index;
            let bottom_b = skirt_start + next;
            // Обход (top_a, top_b, bottom_b) даёт внешнюю нормаль для
            // кольца, идущего против часовой стрелки при взгляде сверху.
            indices.extend_from_slice(&[
                top_a as u32,
                top_b as u32,
                bottom_b as u32,
                top_a as u32,
                bottom_b as u32,
                bottom_a as u32,
            ]);
        }

        Ok(TerrainMesh {
            lod,
            segments,
            positions,
            normals,
            uvs,
            indices,
            top_vertex_count,
            top_index_count,
            skirt_depth_meters: config.skirt_depth_meters,
        })
    }
}

fn chunk_vertex_world_x(chunk_x: u32, local_u: f32, config: &TerrainConfig) -> f32 {
    ((chunk_x as f32 + local_u) / config.chunks_x as f32 - 0.5) * config.world_size_meters
}

fn chunk_vertex_world_z(chunk_z: u32, local_v: f32, config: &TerrainConfig) -> f32 {
    ((chunk_z as f32 + local_v) / config.chunks_z as f32 - 0.5) * config.world_size_meters
}

/// Вершина кольца юбки: индекс верхней вершины и внешняя нормаль.
///
/// Кольцо идёт против часовой стрелки при взгляде сверху: юг (+X), восток
/// (+Z), север (-X), запад (-Z). Углы получают биссектрису внешних нормалей,
/// чтобы вертикальный шов на углу не был тёмным.
fn skirt_ring_vertex(ring_index: usize, segments: usize, stride: usize) -> (usize, Vec3) {
    let n = segments;
    let neg_z = Vec3::new(0.0, 0.0, -1.0);
    let pos_x = Vec3::new(1.0, 0.0, 0.0);
    let pos_z = Vec3::new(0.0, 0.0, 1.0);
    let neg_x = Vec3::new(-1.0, 0.0, 0.0);

    if ring_index == 0 {
        // (0, 0): запад + юг.
        (0, normalized_horizontal(neg_x + neg_z))
    } else if ring_index < n {
        // Юг: i = ring_index, j = 0.
        (ring_index, neg_z)
    } else if ring_index == n {
        // (n, 0): юг + восток.
        (n, normalized_horizontal(pos_x + neg_z))
    } else if ring_index < 2 * n {
        // Восток: i = n, j = ring_index - n.
        (n + (ring_index - n) * stride, pos_x)
    } else if ring_index == 2 * n {
        // (n, n): восток + север.
        (n * stride + n, normalized_horizontal(pos_x + pos_z))
    } else if ring_index < 3 * n {
        // Север: i = 3n - ring_index, j = n.
        ((3 * n - ring_index) + n * stride, pos_z)
    } else if ring_index == 3 * n {
        // (0, n): север + запад.
        (n * stride, normalized_horizontal(neg_x + pos_z))
    } else {
        // Запад: i = 0, j = 4n - ring_index.
        ((4 * n - ring_index) * stride, neg_x)
    }
}

fn normalized_horizontal(value: Vec3) -> Vec3 {
    let length = value.length();
    if length.is_finite() && length > 0.0 {
        value / length
    } else {
        Vec3::Y
    }
}

/// Готовый CPU-меш чанка. Позиции/нормали — мировые, UV локальны для чанка
/// (`0..1`). Первые [`Self::top_vertex_count`] вершин — поверхность,
/// остальные — нижнее кольцо юбки.
#[derive(Debug, Clone, PartialEq)]
pub struct TerrainMesh {
    pub lod: u32,
    pub segments: u32,
    pub positions: Vec<Vec3>,
    pub normals: Vec<Vec3>,
    pub uvs: Vec<Vec2>,
    pub indices: Vec<u32>,
    pub top_vertex_count: usize,
    /// Сколько индексов в начале буфера описывают верхнюю поверхность.
    /// Дальше идут индексы юбки.
    pub top_index_count: usize,
    pub skirt_depth_meters: f32,
}

impl TerrainMesh {
    pub fn vertex_count(&self) -> usize {
        self.positions.len()
    }

    pub fn triangle_count(&self) -> usize {
        self.indices.len() / 3
    }

    pub fn skirt_vertex_count(&self) -> usize {
        self.positions.len().saturating_sub(self.top_vertex_count)
    }
}

// ---------------------------------------------------------------------------
// Splat weights
// ---------------------------------------------------------------------------

/// Нормализованные веса четырёх слоёв splat. Сумма всегда 1 (с точностью
/// f32), значения неотрицательны и конечны.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct SplatWeights {
    weights: [f32; TERRAIN_SPLAT_LAYERS],
}

impl Default for SplatWeights {
    fn default() -> Self {
        Self {
            weights: [0.0, 1.0, 0.0, 0.0],
        }
    }
}

impl SplatWeights {
    /// Нормализовать произвольные веса. Отрицательные и нефинитные
    /// значения обнуляются; нулевая сумма даёт траву по умолчанию.
    pub fn new(weights: [f32; TERRAIN_SPLAT_LAYERS]) -> Self {
        Self::normalized(weights)
    }

    /// Детерминированная маска от нормированной высоты `0..1` и крутизны
    /// `0..1` (0 — плоско, 1 — вертикально):
    /// * песок — низины и пологие места;
    /// * трава — средние высоты и умеренный уклон;
    /// * камень — крутые склоны и высокие плато;
    /// * снег — высокие вершины без крутых стен.
    pub fn from_height_slope(height01: f32, slope01: f32) -> Self {
        let height = if height01.is_finite() {
            height01.clamp(0.0, 1.0)
        } else {
            0.0
        };
        let slope = if slope01.is_finite() {
            slope01.clamp(0.0, 1.0)
        } else {
            0.0
        };

        let sand = (1.0 - smoothstep(0.04, 0.18, height)) * (1.0 - smoothstep(0.25, 0.55, slope));
        let grass = smoothstep(0.05, 0.22, height)
            * (1.0 - smoothstep(0.35, 0.65, height))
            * (1.0 - smoothstep(0.35, 0.7, slope));
        let rock = smoothstep(0.25, 0.55, slope)
            + smoothstep(0.55, 0.85, height) * (1.0 - smoothstep(0.7, 0.9, slope));
        let snow = smoothstep(0.72, 0.92, height) * (1.0 - smoothstep(0.5, 0.8, slope));

        Self::normalized([sand, grass, rock, snow])
    }

    fn normalized(mut weights: [f32; TERRAIN_SPLAT_LAYERS]) -> Self {
        for weight in &mut weights {
            *weight = if weight.is_finite() {
                weight.max(0.0)
            } else {
                0.0
            };
        }
        let sum: f32 = weights.iter().sum();
        if sum.is_finite() && sum > 1.0e-6 {
            for weight in &mut weights {
                *weight /= sum;
            }
        } else {
            weights = [0.0, 1.0, 0.0, 0.0];
        }
        Self { weights }
    }

    pub fn weights(&self) -> [f32; TERRAIN_SPLAT_LAYERS] {
        self.weights
    }

    pub fn layer(&self, layer: usize) -> f32 {
        self.weights.get(layer).copied().unwrap_or(0.0)
    }

    pub fn sum(&self) -> f32 {
        self.weights.iter().sum()
    }

    /// Индекс слоя с максимальным весом.
    pub fn dominant(&self) -> usize {
        let mut best = 0;
        for (index, weight) in self.weights.iter().enumerate() {
            if *weight > self.weights[best] {
                best = index;
            }
        }
        best
    }
}

fn smoothstep(edge0: f32, edge1: f32, value: f32) -> f32 {
    if edge1 <= edge0 {
        return if value < edge0 { 0.0 } else { 1.0 };
    }
    let t = ((value - edge0) / (edge1 - edge0)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

// ---------------------------------------------------------------------------
// Terrain facade
// ---------------------------------------------------------------------------

/// Владелец конфигурации и heightmap: удобные мировые запросы и генерация
/// чанков без ручной передачи параметров.
#[derive(Debug, Clone, PartialEq)]
pub struct Terrain {
    config: TerrainConfig,
    heightmap: Heightmap,
}

impl Terrain {
    pub fn new(config: TerrainConfig, heightmap: Heightmap) -> Result<Self, TerrainError> {
        config.validate()?;
        Ok(Self { config, heightmap })
    }

    pub fn config(&self) -> &TerrainConfig {
        &self.config
    }

    pub fn heightmap(&self) -> &Heightmap {
        &self.heightmap
    }

    /// Высота поверхности в метрах или `None` вне мира.
    pub fn height_at(&self, x: f32, z: f32) -> Option<f32> {
        self.heightmap
            .sample_world(x, z, self.config.world_size_meters)
            .map(|sample| sample * self.config.height_scale)
    }

    /// Нормированный сэмпл heightmap (0..1) в мировых координатах.
    pub fn sample_at(&self, x: f32, z: f32) -> Option<f32> {
        self.heightmap
            .sample_world(x, z, self.config.world_size_meters)
    }

    /// Мировая нормаль поверхности или `None` вне мира.
    pub fn normal_at(&self, x: f32, z: f32) -> Option<Vec3> {
        self.heightmap.normal_world(
            x,
            z,
            self.config.world_size_meters,
            self.config.height_scale,
        )
    }

    /// Веса splat в точке: высота нормируется сэмплом, крутизна — `1 -
    /// normal.y`. Вне мира — `None`.
    pub fn splat_at(&self, x: f32, z: f32) -> Option<SplatWeights> {
        let sample = self.sample_at(x, z)?;
        let normal = self.normal_at(x, z)?;
        let slope = (1.0 - normal.y.clamp(-1.0, 1.0)).clamp(0.0, 1.0);
        Some(SplatWeights::from_height_slope(sample, slope))
    }

    /// Чанк по индексу, если он существует.
    pub fn chunk(&self, x: u32, z: u32) -> Option<TerrainChunk> {
        if x < self.config.chunks_x && z < self.config.chunks_z {
            Some(TerrainChunk::new(x, z))
        } else {
            None
        }
    }

    /// Все чанки в стабильном порядке: сначала Z, внутри — X.
    pub fn chunks(&self) -> impl Iterator<Item = TerrainChunk> + '_ {
        let chunks_x = self.config.chunks_x;
        let chunks_z = self.config.chunks_z;
        (0..chunks_z).flat_map(move |z| (0..chunks_x).map(move |x| TerrainChunk::new(x, z)))
    }

    pub fn mesh(&self, chunk: TerrainChunk, lod: u32) -> Result<TerrainMesh, TerrainError> {
        chunk.mesh(&self.config, &self.heightmap, lod)
    }

    pub fn select_lod(
        &self,
        chunk: TerrainChunk,
        camera: &LodCamera,
        previous_lod: Option<u32>,
    ) -> Option<u32> {
        chunk.select_lod(&self.config, camera, previous_lod)
    }
}
