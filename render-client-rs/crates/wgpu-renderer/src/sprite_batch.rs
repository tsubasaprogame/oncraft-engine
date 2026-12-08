//! 2D-слой спрайтов: инстансы, атласные UV и батчи.
//!
//! ## Зачем отдельный модуль
//!
//! Space Rangers-подобному интерфейсу нужны тысячи спрайтов из атласов:
//! иконки, рамки, корабли, кнопки. Рисовать каждый спрайт отдельным draw
//! call-ом нельзя, поэтому здесь строится CPU-описание кадра, которое
//! GPU-проход превращает в один вызов на атлас в пределах слоя.
//!
//! 3D-путь и render graph не трогаются: модуль ничего не знает о сцене,
//! камере и существующих пайплайнах. Точка интеграции описана в конце
//! документации модуля.
//!
//! ## Координаты
//!
//! `position` — центр спрайта в пикселях, `size` — полный размер в
//! пикселях. Ось Y растёт вниз, как в UI. `rotation` — радианы; при
//! положительном угле спрайт поворачивается по часовой стрелке на экране.
//! Цвет — линейный RGBA: конвертацию из sRGB делает вызывающий код, как и
//! для остальных констант рендерера.
//!
//! ## Правило батчинга
//!
//! 1. `layer` — жёсткая граница порядка: все спрайты слоя 0 рисуются
//!    раньше всех спрайтов слоя 1.
//! 2. Внутри слоя спрайты группируются по атласу (`texture`). Порядок
//!    батчей детерминирован: `(layer, texture)` по возрастанию.
//! 3. Внутри батча инстансы отсортированы по `(sortY, insertion id)`:
//!    меньший `sortY` рисуется раньше, при равном `sortY` сохраняется
//!    порядок добавления в [`SpriteBatch`].
//!
//! Группировка по атласу сильнее `sortY` в пределах слоя. Если двум
//! спрайтам из разных атласов нужен строгий порядок перекрытия, их нужно
//! развести по слоям. Это осознанный компромисс: иначе один атлас на
//! кадр распадался бы на тысячи батчей.
//!
//! ## Точка интеграции с GPU
//!
//! Готовый [`SpriteBatches`] содержит отсортированные инстансы и диапазоны
//! для отрисовки. Будущий 2D-проход (после HUD или отдельным слоем render
//! graph) должен:
//!
//! 1. загрузить `instances` в instance-буфер через
//!    [`SpriteBatches::instance_bytes`] и `queue.write_buffer`;
//! 2. привязать атлас и сэмплер как `@group(0) @binding(0/1)`;
//! 3. для каждого [`SpriteDrawBatch`] вызвать `draw(0..6, start..start+count)`
//!    с шестью вершинами квада, которые шейдер строит по `vertex_index`;
//!    instance-буфер — слот 0, `step_mode = Instance`.
//!
//! Раскладка инстанса зафиксирована [`SpriteInstance`] и
//! [`SPRITE_INSTANCE_ATTRIBUTES`]. Шейдер разворачивает угол квада вокруг
//! центра: `position ± size * 0.5`, затем поворот и выборка `uv_rect` с
//! умножением на `color`. `layer` и `texture` — ключи CPU-батчинга; шейдер
//! может их игнорировать. Отдельный пайплайн здесь не создаётся: без
//! интеграции в render graph он был бы мёртвым кодом, а 3D-рендерер по
//! условию задачи не меняется.

use std::collections::BTreeMap;
use std::ops::Range;

use bytemuck::{Pod, Zeroable};

/// Идентификатор атласа (текстуры) в 2D-слое.
pub type AtlasId = u32;

/// Прямоугольник в пикселях атласа: `x`, `y`, ширина и высота.
///
/// Ширина и высота — размеры региона, а не правая и нижняя границы.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct PixelRect {
    pub x: u32,
    pub y: u32,
    pub width: u32,
    pub height: u32,
}

impl PixelRect {
    pub const fn new(x: u32, y: u32, width: u32, height: u32) -> Self {
        Self {
            x,
            y,
            width,
            height,
        }
    }

    /// Правая граница без переполнения.
    pub const fn right(self) -> u32 {
        self.x.saturating_add(self.width)
    }

    /// Нижняя граница без переполнения.
    pub const fn bottom(self) -> u32 {
        self.y.saturating_add(self.height)
    }
}

/// Нормализованный UV-прямоугольник: `[u0, v0, u1, v1]` в `[0, 1]`.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct UvRect {
    pub u0: f32,
    pub v0: f32,
    pub u1: f32,
    pub v1: f32,
}

impl UvRect {
    /// Весь атлас.
    pub const FULL: Self = Self {
        u0: 0.0,
        v0: 0.0,
        u1: 1.0,
        v1: 1.0,
    };

    /// Вырожденный UV: используется для атласа нулевого размера.
    pub const ZERO: Self = Self {
        u0: 0.0,
        v0: 0.0,
        u1: 0.0,
        v1: 0.0,
    };

    /// Пиксельный прямоугольник атласа → нормализованный UV.
    ///
    /// Координаты обрезаются по границам атласа, чтобы ошибка в манифесте
    /// не выводила выборку за пределы текстуры. Атлас нулевого размера
    /// даёт [`UvRect::ZERO`], а не деление на ноль.
    pub fn from_pixel_rect(rect: PixelRect, atlas_size: [u32; 2]) -> Self {
        let [atlas_width, atlas_height] = atlas_size;
        if atlas_width == 0 || atlas_height == 0 {
            return Self::ZERO;
        }

        let width = atlas_width as f32;
        let height = atlas_height as f32;
        let x0 = rect.x.min(atlas_width) as f32 / width;
        let y0 = rect.y.min(atlas_height) as f32 / height;
        let x1 = rect.right().min(atlas_width) as f32 / width;
        let y1 = rect.bottom().min(atlas_height) as f32 / height;

        Self {
            u0: x0,
            v0: y0,
            u1: x1,
            v1: y1,
        }
    }

    /// Отразить регион по горизонтали и/или вертикали.
    ///
    /// Флаги не занимают места в инстансе: перестановка краёв UV делает ту
    /// же работу бесплатно на CPU.
    pub fn with_flip(mut self, flip_x: bool, flip_y: bool) -> Self {
        if flip_x {
            std::mem::swap(&mut self.u0, &mut self.u1);
        }
        if flip_y {
            std::mem::swap(&mut self.v0, &mut self.v1);
        }
        self
    }

    /// Массив в порядке GPU-атрибута `uv_rect`.
    pub const fn to_array(self) -> [f32; 4] {
        [self.u0, self.v0, self.u1, self.v1]
    }
}

/// Один спрайт в формате, пригодном для instance-буфера.
///
/// Поля идут без padding-а: 16 float = 64 байта, выравнивание 4.
/// Порядок и смещения закреплены тестом и [`SPRITE_INSTANCE_ATTRIBUTES`].
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct SpriteInstance {
    /// Центр в пикселях, Y вниз.
    pub position: [f32; 2],
    /// Полный размер в пикселях.
    pub size: [f32; 2],
    /// `[u0, v0, u1, v1]` в `[0, 1]`.
    pub uv_rect: [f32; 4],
    /// Линейный RGBA.
    pub color: [f32; 4],
    /// Поворот вокруг центра в радианах; на экране положительный — по часовой.
    pub rotation: f32,
    /// Ключ сортировки внутри слоя: меньшее значение рисуется раньше.
    pub sort_y: f32,
    /// Слой: жёсткая граница порядка отрисовки.
    pub layer: i32,
    /// Атлас, из которого берётся спрайт.
    pub texture: AtlasId,
}

/// Размер одного инстанса в байтах.
pub const SPRITE_INSTANCE_BYTES: usize = std::mem::size_of::<SpriteInstance>();

/// Сколько float занимает один инстанс.
pub const SPRITE_INSTANCE_FLOATS: usize = SPRITE_INSTANCE_BYTES / 4;

/// Вершин в одном кваде: два треугольника.
pub const SPRITE_QUAD_VERTICES: u32 = 6;

/// Атрибуты instance-буфера, совпадающие с [`SpriteInstance`].
///
/// `step_mode` буфера — [`wgpu::VertexStepMode::Instance`].
pub const SPRITE_INSTANCE_ATTRIBUTES: [wgpu::VertexAttribute; 8] = [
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
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32x4,
        offset: 32,
        shader_location: 3,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32,
        offset: 48,
        shader_location: 4,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Float32,
        offset: 52,
        shader_location: 5,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Sint32,
        offset: 56,
        shader_location: 6,
    },
    wgpu::VertexAttribute {
        format: wgpu::VertexFormat::Uint32,
        offset: 60,
        shader_location: 7,
    },
];

impl SpriteInstance {
    /// Собрать спрайт без поворота.
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        position: [f32; 2],
        size: [f32; 2],
        uv_rect: UvRect,
        color: [f32; 4],
        layer: i32,
        sort_y: f32,
        texture: AtlasId,
    ) -> Self {
        Self {
            position,
            size,
            uv_rect: uv_rect.to_array(),
            color,
            rotation: 0.0,
            sort_y,
            layer,
            texture,
        }
    }

    /// Собрать спрайт по левому верхнему углу, как удобно UI-компоновке.
    #[allow(clippy::too_many_arguments)]
    pub fn from_top_left(
        top_left: [f32; 2],
        size: [f32; 2],
        uv_rect: UvRect,
        color: [f32; 4],
        layer: i32,
        sort_y: f32,
        texture: AtlasId,
    ) -> Self {
        let position = [top_left[0] + size[0] * 0.5, top_left[1] + size[1] * 0.5];
        Self::new(position, size, uv_rect, color, layer, sort_y, texture)
    }

    /// Задать поворот в радианах.
    pub const fn with_rotation(mut self, rotation: f32) -> Self {
        self.rotation = rotation;
        self
    }
}

impl Default for SpriteInstance {
    fn default() -> Self {
        Self {
            position: [0.0, 0.0],
            size: [1.0, 1.0],
            uv_rect: UvRect::FULL.to_array(),
            color: [1.0, 1.0, 1.0, 1.0],
            rotation: 0.0,
            sort_y: 0.0,
            layer: 0,
            texture: 0,
        }
    }
}

/// Один draw call: диапазон инстансов одного атласа в одном слое.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct SpriteDrawBatch {
    /// Слой, к которому относится батч.
    pub layer: i32,
    /// Атлас, который нужно привязать перед вызовом.
    pub texture: AtlasId,
    /// Первый индекс в [`SpriteBatches::instances`].
    pub instance_start: u32,
    /// Сколько инстансов рисовать.
    pub instance_count: u32,
}

impl SpriteDrawBatch {
    /// Диапазон инстансов для `draw(0..6, start..start + count)`.
    pub fn instance_range(&self) -> Range<u32> {
        self.instance_start..self.instance_start + self.instance_count
    }

    pub const fn is_empty(&self) -> bool {
        self.instance_count == 0
    }
}

/// Результат [`SpriteBatch::build_batches`]: готовые инстансы и draw-диапазоны.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct SpriteBatches {
    /// Отсортированные инстансы; порядок совпадает с батчами.
    pub instances: Vec<SpriteInstance>,
    /// Батчи в детерминированном порядке `(layer, texture)`.
    pub batches: Vec<SpriteDrawBatch>,
}

impl SpriteBatches {
    /// Сколько draw call-ов нужно на кадр.
    pub fn draw_call_count(&self) -> usize {
        self.batches.len()
    }

    pub fn is_empty(&self) -> bool {
        self.instances.is_empty()
    }

    /// Байты инстансов для `queue.write_buffer`.
    pub fn instance_bytes(&self) -> &[u8] {
        as_bytes(&self.instances)
    }
}

/// Накопитель спрайтов кадра.
///
/// `add` присваивает монотонный insertion id; он участвует в сортировке
/// только как tie-breaker при равном `sortY`, поэтому одинаковый порядок
/// вызовов всегда даёт одинаковый кадр.
#[derive(Clone, Debug, Default)]
pub struct SpriteBatch {
    entries: Vec<SpriteEntry>,
    next_id: u64,
}

#[derive(Clone, Copy, Debug)]
struct SpriteEntry {
    instance: SpriteInstance,
    insertion_id: u64,
}

impl SpriteBatch {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn with_capacity(capacity: usize) -> Self {
        Self {
            entries: Vec::with_capacity(capacity),
            next_id: 0,
        }
    }

    /// Добавить спрайт и получить его insertion id.
    pub fn add(&mut self, sprite: SpriteInstance) -> u64 {
        let insertion_id = self.next_id;
        self.next_id += 1;
        self.entries.push(SpriteEntry {
            instance: sprite,
            insertion_id,
        });
        insertion_id
    }

    /// Очистить кадр и начать нумерацию вставок заново.
    pub fn clear(&mut self) {
        self.entries.clear();
        self.next_id = 0;
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    /// Спрайты в порядке добавления.
    pub fn iter(&self) -> impl ExactSizeIterator<Item = &SpriteInstance> {
        self.entries.iter().map(|entry| &entry.instance)
    }

    /// Сортировать и сгруппировать спрайты в батчи.
    ///
    /// Сортировка стабильна и использует `f32::total_cmp`: `NaN` не ломает
    /// порядок и не приводит к панике, хотя в обычном кадре `sortY` конечен.
    pub fn build_batches(&self) -> SpriteBatches {
        if self.entries.is_empty() {
            return SpriteBatches::default();
        }

        let mut order: Vec<usize> = (0..self.entries.len()).collect();
        order.sort_by(|left, right| {
            let left = &self.entries[*left];
            let right = &self.entries[*right];
            left.instance
                .layer
                .cmp(&right.instance.layer)
                .then_with(|| left.instance.sort_y.total_cmp(&right.instance.sort_y))
                .then_with(|| left.insertion_id.cmp(&right.insertion_id))
        });

        // BTreeMap, а не HashMap: порядок батчей обязан быть детерминированным.
        // Внутри каждой группы инстансы уже идут в порядке (sortY, id), потому
        // что мы обходим отсортированный `order`.
        let mut grouped: BTreeMap<(i32, AtlasId), Vec<SpriteInstance>> = BTreeMap::new();
        for index in order {
            let entry = &self.entries[index];
            grouped
                .entry((entry.instance.layer, entry.instance.texture))
                .or_default()
                .push(entry.instance);
        }

        let mut instances = Vec::with_capacity(self.entries.len());
        let mut batches = Vec::with_capacity(grouped.len());
        for ((layer, texture), group) in grouped {
            let instance_start = instances.len() as u32;
            let instance_count = group.len() as u32;
            instances.extend(group);
            batches.push(SpriteDrawBatch {
                layer,
                texture,
                instance_start,
                instance_count,
            });
        }

        SpriteBatches { instances, batches }
    }
}

/// Байты инстансов для `queue.write_buffer`.
pub fn as_bytes(instances: &[SpriteInstance]) -> &[u8] {
    bytemuck::cast_slice(instances)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sprite(texture: AtlasId, layer: i32, sort_y: f32, x: f32) -> SpriteInstance {
        SpriteInstance::new(
            [x, 0.0],
            [10.0, 10.0],
            UvRect::FULL,
            [1.0, 1.0, 1.0, 1.0],
            layer,
            sort_y,
            texture,
        )
    }

    fn xs(built: &SpriteBatches) -> Vec<f32> {
        built
            .instances
            .iter()
            .map(|sprite| sprite.position[0])
            .collect()
    }

    #[test]
    fn uv_maps_pixel_rect_to_normalized_atlas_coords() {
        let uv = UvRect::from_pixel_rect(PixelRect::new(16, 8, 64, 32), [256, 128]);
        assert_eq!([0.0625, 0.0625, 0.3125, 0.3125], uv.to_array());

        let full = UvRect::from_pixel_rect(PixelRect::new(0, 0, 256, 128), [256, 128]);
        assert_eq!(UvRect::FULL, full);
    }

    #[test]
    fn uv_clamps_to_atlas_and_survives_a_zero_sized_atlas() {
        let clamped = UvRect::from_pixel_rect(PixelRect::new(250, 120, 100, 100), [256, 128]);
        assert_eq!([250.0 / 256.0, 120.0 / 128.0, 1.0, 1.0], clamped.to_array());

        let zero = UvRect::from_pixel_rect(PixelRect::new(1, 2, 3, 4), [0, 0]);
        assert_eq!(UvRect::ZERO, zero);
    }

    #[test]
    fn uv_flip_flags_swap_the_matching_edges() {
        let uv = UvRect::from_pixel_rect(PixelRect::new(16, 8, 64, 32), [256, 128]);

        assert_eq!(
            [0.3125, 0.0625, 0.0625, 0.3125],
            uv.with_flip(true, false).to_array()
        );
        assert_eq!(
            [0.0625, 0.3125, 0.3125, 0.0625],
            uv.with_flip(false, true).to_array()
        );
        assert_eq!(
            [0.3125, 0.3125, 0.0625, 0.0625],
            uv.with_flip(true, true).to_array()
        );
    }

    #[test]
    fn stable_y_sort_keeps_insertion_order_for_equal_y() {
        let mut batch = SpriteBatch::new();
        batch.add(sprite(0, 0, 5.0, 1.0));
        batch.add(sprite(0, 0, 1.0, 2.0));
        batch.add(sprite(0, 0, 5.0, 3.0));
        batch.add(sprite(0, 0, 1.0, 4.0));

        let built = batch.build_batches();
        assert_eq!(1, built.batches.len());
        assert_eq!(vec![2.0, 4.0, 1.0, 3.0], xs(&built));
        // Повторная сборка не зависит от порядка обхода внутренних структур.
        assert_eq!(built, batch.build_batches());
    }

    #[test]
    fn layers_are_grouped_before_atlases() {
        let mut batch = SpriteBatch::new();
        // Слой важнее sortY: спрайт слоя 0 с большим Y всё равно идёт первым.
        batch.add(sprite(1, 10, 0.0, 0.0));
        batch.add(sprite(0, 0, 100.0, 1.0));
        batch.add(sprite(0, 10, 50.0, 2.0));
        batch.add(sprite(1, 0, 200.0, 3.0));

        let built = batch.build_batches();
        let keys: Vec<(i32, AtlasId)> = built
            .batches
            .iter()
            .map(|batch| (batch.layer, batch.texture))
            .collect();
        assert_eq!(vec![(0, 0), (0, 1), (10, 0), (10, 1)], keys);
        assert_eq!(4, built.draw_call_count());

        for batch in &built.batches {
            let range = batch.instance_range();
            let instances = &built.instances[range.start as usize..range.end as usize];
            assert_eq!(1, instances.len());
            assert!(instances
                .iter()
                .all(|sprite| sprite.layer == batch.layer && sprite.texture == batch.texture));
        }
    }

    #[test]
    fn ten_thousand_sprites_from_one_atlas_are_one_draw_call() {
        let mut batch = SpriteBatch::with_capacity(10_000);
        for index in 0..10_000 {
            batch.add(sprite(7, 3, (index % 100) as f32, index as f32));
        }

        let built = batch.build_batches();
        assert_eq!(1, built.draw_call_count());
        assert_eq!(10_000, built.instances.len());
        assert_eq!(
            SpriteDrawBatch {
                layer: 3,
                texture: 7,
                instance_start: 0,
                instance_count: 10_000,
            },
            built.batches[0]
        );
        assert_eq!(10_000 * SPRITE_INSTANCE_BYTES, built.instance_bytes().len());
    }

    #[test]
    fn two_interleaved_atlases_are_two_draw_calls() {
        let mut batch = SpriteBatch::new();
        for index in 0..1_000 {
            let texture = if index % 2 == 0 { 1 } else { 2 };
            batch.add(sprite(texture, 0, index as f32, index as f32));
        }

        let built = batch.build_batches();
        assert_eq!(2, built.draw_call_count());
        assert_eq!(
            (1, 500),
            (built.batches[0].texture, built.batches[0].instance_count)
        );
        assert_eq!(
            (2, 500),
            (built.batches[1].texture, built.batches[1].instance_count)
        );
        assert_eq!(
            SpriteDrawBatch {
                layer: 0,
                texture: 1,
                instance_start: 0,
                instance_count: 500,
            },
            built.batches[0]
        );
        assert_eq!(500, built.batches[1].instance_start);
    }

    #[test]
    fn empty_batch_produces_no_instances_and_no_draw_calls() {
        let built = SpriteBatch::new().build_batches();
        assert!(built.is_empty());
        assert_eq!(0, built.instances.len());
        assert_eq!(0, built.draw_call_count());
        assert!(built.instance_bytes().is_empty());
        assert_eq!(SpriteBatches::default(), built);
    }

    #[test]
    fn instance_layout_is_packed_and_matches_vertex_attributes() {
        assert_eq!(16, SPRITE_INSTANCE_FLOATS);
        assert_eq!(64, SPRITE_INSTANCE_BYTES);
        assert_eq!(SPRITE_INSTANCE_BYTES, std::mem::size_of::<SpriteInstance>());
        assert_eq!(4, std::mem::align_of::<SpriteInstance>());

        let offsets: Vec<u64> = SPRITE_INSTANCE_ATTRIBUTES
            .iter()
            .map(|attribute| attribute.offset)
            .collect();
        assert_eq!(vec![0, 8, 16, 32, 48, 52, 56, 60], offsets);
        assert_eq!(
            wgpu::VertexFormat::Float32x2,
            SPRITE_INSTANCE_ATTRIBUTES[0].format
        );
        assert_eq!(
            wgpu::VertexFormat::Float32x4,
            SPRITE_INSTANCE_ATTRIBUTES[3].format
        );
        assert_eq!(
            wgpu::VertexFormat::Sint32,
            SPRITE_INSTANCE_ATTRIBUTES[6].format
        );
        assert_eq!(
            wgpu::VertexFormat::Uint32,
            SPRITE_INSTANCE_ATTRIBUTES[7].format
        );
        assert_eq!(6, SPRITE_QUAD_VERTICES);
    }

    #[test]
    fn bytes_are_exactly_the_instance_array() {
        let mut batch = SpriteBatch::new();
        batch.add(SpriteInstance::default());
        batch.add(SpriteInstance::default());
        let built = batch.build_batches();
        assert_eq!(2 * SPRITE_INSTANCE_BYTES, as_bytes(&built.instances).len());
    }

    #[test]
    fn top_left_helper_keeps_center_and_rotation() {
        let sprite = SpriteInstance::from_top_left(
            [10.0, 20.0],
            [40.0, 60.0],
            UvRect::FULL,
            [1.0, 0.5, 0.25, 1.0],
            2,
            3.0,
            4,
        )
        .with_rotation(0.5);

        assert_eq!([30.0, 50.0], sprite.position);
        assert_eq!([40.0, 60.0], sprite.size);
        assert_eq!(0.5, sprite.rotation);
        assert_eq!(2, sprite.layer);
        assert_eq!(3.0, sprite.sort_y);
        assert_eq!(4, sprite.texture);
    }

    #[test]
    fn clear_resets_the_insertion_sequence() {
        let mut batch = SpriteBatch::new();
        assert_eq!(0, batch.add(SpriteInstance::default()));
        assert_eq!(1, batch.add(SpriteInstance::default()));
        batch.clear();
        assert!(batch.is_empty());
        assert_eq!(0, batch.add(SpriteInstance::default()));
    }
}
