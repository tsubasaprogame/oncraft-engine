//! Текст: атлас глифов и раскладка строк.
//!
//! ## Почему атлас строится на CPU
//!
//! Растеризация шрифта не зависит от GPU и должна проверяться без устройства.
//! `fontdue` разбирает TrueType и отдаёт битмап глифа; здесь он раскладывается
//! в один атлас методом полок (shelf packing). На GPU уходит одна текстура,
//! а не отдельный объект на букву.
//!
//! ## Почему шрифт встроен
//!
//! `Inter-Medium.ttf` распространяется под SIL Open Font License 1.1
//! (`assets/fonts/Inter-LICENSE.txt`) и совпадает с весом 500 эталона B8.
//! Он покрывает кириллицу, латиницу и типографские знаки; `font_probe`-тест
//! падает, если покрытие потеряется.
//!
//! ## Чего здесь нет
//!
//! Шейпинга сложных письменностей, лигатур и переносов по слогам. Для
//! русского и английского интерфейса достаточно посимвольной раскладки;
//! перенос строк — по словам и явному `\n`.

use std::collections::BTreeMap;

use fontdue::{Font, FontSettings};

/// Встроенный шрифт интерфейса.
pub const DEFAULT_FONT_BYTES: &[u8] = include_bytes!("../../../assets/fonts/Inter-Medium.ttf");

/// Размер атласа. 2048² вмещает семь кеглей 9–30 px: каждый кегль
/// растрируется втрое крупнее и занимает отдельную полку.
pub const ATLAS_SIZE: u32 = 2048;

/// Размер шрифта по умолчанию в пикселях.
pub const DEFAULT_FONT_PX: f32 = 24.0;

/// Во столько раз атлас растрируется крупнее логического размера шрифта.
const SUPERSAMPLE: f32 = 3.0;

/// Радиус distance field вокруг глифа в текселях атласа. Поле шире пикселя
/// сглаживания на всех кеглях, поэтому край остаётся ровным, а не зависит от
/// субпиксельной фазы растра.
const SDF_RADIUS: u32 = 4;

/// Отступ между глифами в атласе, пиксели.
const GLYPH_PADDING: u32 = 1;

/// Ошибка построения атласа.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TextError {
    /// Шрифт не разобрался.
    Font(String),
    /// Атлас не вместил набор.
    AtlasFull { glyph: char },
}

impl std::fmt::Display for TextError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Font(detail) => write!(f, "cannot load font: {detail}"),
            Self::AtlasFull { glyph } => {
                write!(f, "glyph atlas is full while placing {glyph:?}")
            }
        }
    }
}

impl std::error::Error for TextError {}

/// Глиф в атласе.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct GlyphInfo {
    /// UV-прямоугольник в [0, 1].
    pub u0: f32,
    pub v0: f32,
    pub u1: f32,
    pub v1: f32,
    /// Размер битмапа в логических пикселях.
    ///
    /// Дробный: битмап в атласе растрирован с запасом, и деление на этот запас
    /// не обязано давать целое число. Округление здесь было ошибкой — каждый
    /// глиф получал свой коэффициент масштаба, поэтому соседние буквы выглядели
    /// то шире, то уже, то выше, то ниже.
    pub width: f32,
    pub height: f32,
    /// Смещение от пера до левого края битмапа.
    pub xmin: f32,
    /// Смещение от базовой линии до нижнего края битмапа (вверх положительно).
    pub ymin: f32,
    /// Ширина продвижения пера.
    pub advance: f32,
}

/// Один кегль атласа: метрики и глифы, растрированные под этот размер.
#[derive(Debug, Clone)]
pub struct Cut {
    /// Логический размер кегля в пикселях.
    pub px: f32,
    pub ascent: f32,
    pub line_height: f32,
    glyphs: BTreeMap<char, GlyphInfo>,
}

impl Cut {
    /// Глиф этого кегля.
    pub fn glyph(&self, character: char) -> Option<&GlyphInfo> {
        self.glyphs.get(&character)
    }
}

/// Атлас глифов: одна текстура `R8Unorm` и метрики.
///
/// В текстуре лежат несколько кеглей. Мелкий HUD (9–13 px) рисуется своим
/// растром, а не уменьшенным 24 px: при масштабе 0.4 глифы теряли штрихи и
/// интерфейс выглядел размытым.
#[derive(Debug, Clone)]
pub struct GlyphAtlas {
    pub width: u32,
    pub height: u32,
    /// Альфа-канал `ATLAS_SIZE`², построчно.
    pub pixels: Vec<u8>,
    /// Полуширина distance field в текселях атласа. Значение в `pixels`
    /// закодировано как `0.5 + distance / (2 * sdf_spread)`.
    pub sdf_spread: f32,
    /// Метрики кегля по умолчанию ([`DEFAULT_FONT_PX`] или первый из списка).
    pub ascent: f32,
    pub line_height: f32,
    /// Кегль по умолчанию.
    pub default_px: f32,
    glyphs: BTreeMap<char, GlyphInfo>,
    cuts: BTreeMap<u16, Cut>,
}

impl GlyphAtlas {
    /// Построить атлас из байтов шрифта.
    pub fn build(font_bytes: &[u8], px: f32) -> Result<Self, TextError> {
        Self::build_cuts(font_bytes, &[px])
    }

    /// Построить атлас из нескольких кеглей в одной текстуре.
    ///
    /// Кегли растрируются от крупного к мелкому, поэтому мелкие полки лежат
    /// после крупных и не дробят упаковку. Кегль по умолчанию — 24 px, если он
    /// есть в списке: на него опираются старые экраны с масштабом от `layout`.
    pub fn build_cuts(font_bytes: &[u8], sizes: &[f32]) -> Result<Self, TextError> {
        let font = Font::from_bytes(font_bytes, FontSettings::default())
            .map_err(|error| TextError::Font(error.to_string()))?;
        let mut sizes: Vec<f32> = sizes.iter().copied().filter(|size| *size > 0.0).collect();
        if sizes.is_empty() {
            return Err(TextError::Font("no font sizes requested".to_string()));
        }
        sizes.sort_by(|a, b| b.partial_cmp(a).unwrap_or(std::cmp::Ordering::Equal));
        sizes.dedup_by(|a, b| (*a - *b).abs() < 0.01);

        // Атлас растрируется крупнее, а метрики хранятся в логических пикселях:
        // HUD рисует текст в 8–14 px, и без запаса глифы размываются.
        let supersample = SUPERSAMPLE;

        let mut pixels = vec![0u8; (ATLAS_SIZE * ATLAS_SIZE) as usize];
        let mut pen_x = 0u32;
        let mut pen_y = 0u32;
        let mut row_height = 0u32;
        let mut cuts = BTreeMap::new();

        for px in &sizes {
            let px = *px;
            let line_metrics = font
                .horizontal_line_metrics(px)
                .ok_or_else(|| TextError::Font("font has no horizontal metrics".to_string()))?;
            let raster_px = px * supersample;
            // Новая полка на каждый кегль: глифы разной высоты не должны
            // перемешиваться внутри одной полки.
            if pen_x > 0 {
                pen_x = 0;
                pen_y += row_height + GLYPH_PADDING;
                row_height = 0;
            }
            let mut glyphs = BTreeMap::new();

            for character in charset() {
                let (metrics, bitmap) = font.rasterize(character, raster_px);
                let coverage_width = metrics.width as u32;
                let coverage_height = metrics.height as u32;
                let advance = metrics.advance_width;

                if coverage_width == 0 || coverage_height == 0 {
                    // Пробелы и другие нулевые глифы: только продвижение.
                    glyphs.insert(
                        character,
                        GlyphInfo {
                            u0: 0.0,
                            v0: 0.0,
                            u1: 0.0,
                            v1: 0.0,
                            width: 0.0,
                            height: 0.0,
                            xmin: metrics.xmin as f32 / supersample,
                            ymin: metrics.ymin as f32 / supersample,
                            advance: advance / supersample,
                        },
                    );
                    continue;
                }

                // Distance field с полем вокруг глифа: край можно сглаживать
                // по производной, поэтому он не зависит от того, попал ли
                // глиф на целый пиксель.
                let field = sdf_field(
                    &bitmap,
                    coverage_width as usize,
                    coverage_height as usize,
                    SDF_RADIUS as usize,
                );
                let glyph_width = coverage_width + SDF_RADIUS * 2;
                let glyph_height = coverage_height + SDF_RADIUS * 2;

                if pen_x + glyph_width + GLYPH_PADDING > ATLAS_SIZE {
                    pen_x = 0;
                    pen_y += row_height + GLYPH_PADDING;
                    row_height = 0;
                }
                if pen_y + glyph_height + GLYPH_PADDING > ATLAS_SIZE {
                    return Err(TextError::AtlasFull { glyph: character });
                }

                for row in 0..glyph_height {
                    let source = (row * glyph_width) as usize;
                    let target = ((pen_y + row) * ATLAS_SIZE + pen_x) as usize;
                    pixels[target..target + glyph_width as usize]
                        .copy_from_slice(&field[source..source + glyph_width as usize]);
                }

                glyphs.insert(
                    character,
                    GlyphInfo {
                        u0: pen_x as f32 / ATLAS_SIZE as f32,
                        v0: pen_y as f32 / ATLAS_SIZE as f32,
                        u1: (pen_x + glyph_width) as f32 / ATLAS_SIZE as f32,
                        v1: (pen_y + glyph_height) as f32 / ATLAS_SIZE as f32,
                        // Квад включает поле SDF, поэтому ширина больше
                        // покрытия на два радиуса, а смещение сдвинуто назад.
                        width: glyph_width as f32 / supersample,
                        height: glyph_height as f32 / supersample,
                        xmin: (metrics.xmin as f32 - SDF_RADIUS as f32) / supersample,
                        ymin: (metrics.ymin as f32 - SDF_RADIUS as f32) / supersample,
                        advance: advance / supersample,
                    },
                );

                pen_x += glyph_width + GLYPH_PADDING;
                row_height = row_height.max(glyph_height);
            }

            cuts.insert(
                key(px),
                Cut {
                    px,
                    ascent: line_metrics.ascent,
                    line_height: line_metrics.new_line_size,
                    glyphs,
                },
            );
        }

        let default_px = if sizes
            .iter()
            .any(|size| (*size - DEFAULT_FONT_PX).abs() < 0.01)
        {
            DEFAULT_FONT_PX
        } else {
            sizes[0]
        };
        let default = cuts
            .get(&key(default_px))
            .or_else(|| cuts.values().next())
            .ok_or_else(|| TextError::Font("no cuts built".to_string()))?;

        Ok(Self {
            width: ATLAS_SIZE,
            height: ATLAS_SIZE,
            pixels,
            sdf_spread: SDF_RADIUS as f32,
            ascent: default.ascent,
            line_height: default.line_height,
            default_px: default.px,
            glyphs: default.glyphs.clone(),
            cuts,
        })
    }

    /// Атлас из встроенного шрифта.
    pub fn embedded(px: f32) -> Result<Self, TextError> {
        Self::build(DEFAULT_FONT_BYTES, px)
    }

    /// Встроенный шрифт в нескольких кеглях интерфейса.
    pub fn embedded_cuts(sizes: &[f32]) -> Result<Self, TextError> {
        Self::build_cuts(DEFAULT_FONT_BYTES, sizes)
    }

    pub fn glyph(&self, character: char) -> Option<&GlyphInfo> {
        self.glyphs.get(&character)
    }

    /// Кегль, ближайший к `px`. Для отсутствующего размера экран рисует
    /// ближайший растром и масштабирует его — так старые однокегельные атласы
    /// продолжают работать.
    pub fn cut(&self, px: f32) -> (f32, &Cut) {
        let target = key(px);
        let size = self
            .cuts
            .keys()
            .min_by_key(|candidate| candidate.abs_diff(target))
            .copied()
            .unwrap_or_else(|| key(self.default_px));
        let cut = self
            .cuts
            .get(&size)
            .expect("atlas has at least one cut by construction");
        (cut.px, cut)
    }

    /// Масштаб от кегля атласа к логическому размеру `px`.
    pub fn scale_at(&self, px: f32) -> f32 {
        let (cut_px, _) = self.cut(px);
        if cut_px > 0.0 {
            px / cut_px
        } else {
            1.0
        }
    }

    /// Логический запас вокруг глифа, который добавляет distance field.
    pub fn ink_margin(&self) -> f32 {
        self.sdf_spread / SUPERSAMPLE
    }

    /// Ascent кегля, ближайшего к `px`, в логических пикселях этого кегля.
    pub fn ascent_at(&self, px: f32) -> f32 {
        self.cut(px).1.ascent
    }

    /// Высота строки кегля, ближайшего к `px`.
    pub fn line_height_at(&self, px: f32) -> f32 {
        self.cut(px).1.line_height
    }

    /// Ширина строки в пикселях, если рисовать кеглем `px` с трекингом `tracking`.
    pub fn measure_at(&self, text: &str, px: f32, tracking: f32) -> f32 {
        let (cut_px, cut) = self.cut(px);
        let scale = if cut_px > 0.0 { px / cut_px } else { 1.0 };
        let fallback = cut
            .glyphs
            .get(&'?')
            .map(|glyph| glyph.advance)
            .unwrap_or(px * 0.5);
        let mut count = 0u32;
        let mut width = 0.0;
        for character in text.chars().filter(|character| *character != '\n') {
            count += 1;
            width += cut
                .glyphs
                .get(&character)
                .map(|glyph| glyph.advance)
                .unwrap_or(fallback);
        }
        width * scale + tracking * count as f32
    }

    /// Символы, которых нет в кегле, ближайшем к `px`.
    pub fn missing_glyphs_at(&self, text: &str, px: f32) -> Vec<char> {
        let cut = self.cut(px).1;
        let mut missing = Vec::new();
        for character in text.chars() {
            if character == '\n' || character == '\r' {
                continue;
            }
            if !cut.glyphs.contains_key(&character) && !missing.contains(&character) {
                missing.push(character);
            }
        }
        missing
    }

    /// Символы, для которых в атласе нет глифа. Уникальны и в порядке появления.
    pub fn missing_glyphs(&self, text: &str) -> Vec<char> {
        let mut missing = Vec::new();
        for character in text.chars() {
            if character == '\n' || character == '\r' {
                continue;
            }
            if !self.glyphs.contains_key(&character) && !missing.contains(&character) {
                missing.push(character);
            }
        }
        missing
    }

    /// Ширина строки в пикселях при масштабе 1.
    pub fn measure(&self, text: &str) -> f32 {
        text.chars()
            .filter(|character| *character != '\n')
            .map(|character| {
                self.glyphs
                    .get(&character)
                    .map(|glyph| glyph.advance)
                    .unwrap_or(self.fallback_advance())
            })
            .sum()
    }

    fn fallback_advance(&self) -> f32 {
        self.glyphs
            .get(&'?')
            .map(|glyph| glyph.advance)
            .unwrap_or(DEFAULT_FONT_PX * 0.5)
    }
}

/// Один квад текста в пикселях экрана и UV атласа.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TextQuad {
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub height: f32,
    pub u0: f32,
    pub v0: f32,
    pub u1: f32,
    pub v1: f32,
}

/// Разложить текст построчно.
///
/// `origin` — верхний левый угол первой строки; базой считается
/// `origin.y + ascent * scale`. Явный `\n` переносит строку, ширина не
/// ограничивается — перенос по словам делает [`wrap`].
pub fn layout(atlas: &GlyphAtlas, text: &str, origin: [f32; 2], scale: f32) -> Vec<TextQuad> {
    let scale = if scale > 0.0 { scale } else { 1.0 };
    let mut quads = Vec::new();
    let mut pen_x = origin[0];
    let mut line = 0.0f32;

    for character in text.chars() {
        if character == '\n' {
            pen_x = origin[0];
            line += 1.0;
            continue;
        }
        let glyph = atlas.glyph(character).or_else(|| atlas.glyph('?')).copied();
        let Some(glyph) = glyph else {
            continue;
        };
        if glyph.width > 0.0 && glyph.height > 0.0 {
            let baseline = origin[1] + (atlas.ascent + atlas.line_height * line) * scale;
            quads.push(TextQuad {
                // Positions stay fractional: the logical metrics are exact
                // thirds of the supersampled bitmaps, so every glyph is drawn
                // at the same scale and subpixel placement only shifts the
                // coverage, it no longer changes the letter's size.
                x: pen_x + glyph.xmin * scale,
                y: baseline - (glyph.ymin + glyph.height) * scale,
                width: glyph.width * scale,
                height: glyph.height * scale,
                u0: glyph.u0,
                v0: glyph.v0,
                u1: glyph.u1,
                v1: glyph.v1,
            });
        }
        pen_x += glyph.advance * scale;
    }
    quads
}

/// Разложить строку кеглем `px` с трекингом в логических пикселях.
///
/// Кегль берётся из атласа (ближайший), поэтому мелкие метки рисуются
/// собственным растром, а не уменьшенным крупным. `tracking` добавляется к
/// каждому межбуквенному интервалу, включая последний, как `letter-spacing` в
/// CSS.
pub fn layout_at(
    atlas: &GlyphAtlas,
    text: &str,
    origin: [f32; 2],
    px: f32,
    tracking: f32,
) -> Vec<TextQuad> {
    let (cut_px, cut) = atlas.cut(px);
    let scale = if cut_px > 0.0 { px / cut_px } else { 1.0 };
    let mut quads = Vec::new();
    let mut pen_x = origin[0];
    let mut line = 0.0f32;

    for character in text.chars() {
        if character == '\n' {
            pen_x = origin[0];
            line += 1.0;
            continue;
        }
        let glyph = cut
            .glyphs
            .get(&character)
            .or_else(|| cut.glyphs.get(&'?'))
            .copied();
        let Some(glyph) = glyph else {
            continue;
        };
        if glyph.width > 0.0 && glyph.height > 0.0 {
            let baseline = origin[1] + (cut.ascent + cut.line_height * line) * scale;
            quads.push(TextQuad {
                // See `layout`: exact metrics, fractional position.
                x: pen_x + glyph.xmin * scale,
                y: baseline - (glyph.ymin + glyph.height) * scale,
                width: glyph.width * scale,
                height: glyph.height * scale,
                u0: glyph.u0,
                v0: glyph.v0,
                u1: glyph.u1,
                v1: glyph.v1,
            });
        }
        pen_x += glyph.advance * scale + tracking;
    }
    quads
}

/// Перенести текст по словам под ширину `max_width` (в пикселях при scale 1).
pub fn wrap(atlas: &GlyphAtlas, text: &str, max_width: f32) -> Vec<String> {
    let mut lines = Vec::new();
    for paragraph in text.split('\n') {
        let mut current = String::new();
        for word in paragraph.split_whitespace() {
            let candidate = if current.is_empty() {
                word.to_string()
            } else {
                format!("{current} {word}")
            };
            if !current.is_empty() && atlas.measure(&candidate) > max_width {
                lines.push(current);
                current = word.to_string();
            } else {
                current = candidate;
            }
        }
        lines.push(current);
    }
    lines
}

/// Перенести текст по словам для кегля `px` с трекингом `tracking` в пикселях.
pub fn wrap_at(
    atlas: &GlyphAtlas,
    text: &str,
    max_width: f32,
    px: f32,
    tracking: f32,
) -> Vec<String> {
    let mut lines = Vec::new();
    for paragraph in text.split('\n') {
        let mut current = String::new();
        for word in paragraph.split_whitespace() {
            let candidate = if current.is_empty() {
                word.to_string()
            } else {
                format!("{current} {word}")
            };
            if !current.is_empty() && atlas.measure_at(&candidate, px, tracking) > max_width {
                lines.push(current);
                current = word.to_string();
            } else {
                current = candidate;
            }
        }
        lines.push(current);
    }
    lines
}

/// Ключ кегля: логический размер, округлённый до пикселя.
fn key(px: f32) -> u16 {
    px.round().clamp(0.0, f32::from(u16::MAX)) as u16
}

/// Signed distance field вокруг покрытия глифа.
///
/// `bitmap` — `width × height` покрытие из `fontdue`; результат — поле
/// `(width + 2 * radius) × (height + 2 * radius)`, закодированное как
/// `0.5 + distance / (2 * radius)`, где расстояние положительно внутри буквы.
/// Пиксельное поле нужно обеим сторонам конвейера: шейдеру — чтобы сгладить
/// край по производной, CPU-превью — чтобы показать то же самое.
fn sdf_field(bitmap: &[u8], width: usize, height: usize, radius: usize) -> Vec<u8> {
    let padded_width = width + radius * 2;
    let padded_height = height + radius * 2;
    let mut inside = vec![false; padded_width * padded_height];
    for row in 0..height {
        for column in 0..width {
            inside[(row + radius) * padded_width + column + radius] =
                bitmap[row * width + column] >= 128;
        }
    }
    if !inside.iter().any(|filled| *filled) {
        return vec![0u8; padded_width * padded_height];
    }

    // Расстояние до противоположной стороны контура в текселях. 0.5 — половина
    // текселя: центры пикселей стоят на полпикселя от математического края.
    let outside = squared_distance(&inside, padded_width, padded_height, false);
    let nearest_inside = squared_distance(&inside, padded_width, padded_height, true);
    let boundary = radius as f32;
    let mut field = vec![0u8; padded_width * padded_height];
    for index in 0..field.len() {
        let distance = if inside[index] {
            outside[index].sqrt() - 0.5
        } else {
            -(nearest_inside[index].sqrt() - 0.5)
        };
        let value = 0.5 + distance / (2.0 * boundary);
        field[index] = (value.clamp(0.0, 1.0) * 255.0).round() as u8;
    }
    field
}

/// Квадрат евклидова расстояния до ближайшего пикселя, равного `seed`.
///
/// Двухпроходный exact distance transform (Felzenszwalb–Huttenlocher): сначала
/// каждая строка, затем каждый столбец. Атлас строится один раз, но тесты
/// вызывают его часто, поэтому O(n) на глиф важнее простоты перебора.
fn squared_distance(mask: &[bool], width: usize, height: usize, seed: bool) -> Vec<f32> {
    const FAR: f32 = 1.0e9;
    let mut values = vec![0.0f32; width * height];
    for row in 0..height {
        for column in 0..width {
            values[row * width + column] = if mask[row * width + column] == seed {
                0.0
            } else {
                FAR
            };
        }
        distance_1d(&mut values[row * width..(row + 1) * width]);
    }

    let mut column = vec![0.0f32; height];
    for x in 0..width {
        for y in 0..height {
            column[y] = values[y * width + x];
        }
        distance_1d(&mut column);
        for y in 0..height {
            values[y * width + x] = column[y];
        }
    }
    values
}

/// Одномерный exact distance transform; `values` уже содержит 0 у seed-пикселей
/// и большое число у остальных. Строка без seed остаётся нетронутой.
fn distance_1d(values: &mut [f32]) {
    const FAR: f32 = 1.0e9;
    if values.iter().all(|value| *value >= FAR * 0.5) {
        return;
    }
    let count = values.len();
    let mut result = vec![0.0f32; count];
    let mut sites = vec![0usize; count];
    let mut breaks = vec![0.0f32; count + 1];
    let mut last = 0usize;
    sites[0] = 0;
    breaks[0] = f32::NEG_INFINITY;
    breaks[1] = f32::INFINITY;

    for q in 1..count {
        let mut intersection = ((values[q] + (q * q) as f32)
            - (values[sites[last]] + (sites[last] * sites[last]) as f32))
            / (2.0 * q as f32 - 2.0 * sites[last] as f32);
        while intersection <= breaks[last] {
            last -= 1;
            intersection = ((values[q] + (q * q) as f32)
                - (values[sites[last]] + (sites[last] * sites[last]) as f32))
                / (2.0 * q as f32 - 2.0 * sites[last] as f32);
        }
        last += 1;
        sites[last] = q;
        breaks[last] = intersection;
        breaks[last + 1] = f32::INFINITY;
    }

    last = 0;
    for (q, slot) in result.iter_mut().enumerate() {
        while breaks[last + 1] < q as f32 {
            last += 1;
        }
        let offset = q as f32 - sites[last] as f32;
        *slot = offset * offset + values[sites[last]];
    }
    values.copy_from_slice(&result);
}

/// Набор символов интерфейса: ASCII, кириллица и типографские знаки.
pub fn charset() -> Vec<char> {
    let mut characters: Vec<char> = (32u8..=126u8).map(char::from).collect();
    characters.extend('\u{0401}'..='\u{0451}');
    characters.extend("—–−…«»№•₡·↑↓←→".chars());
    characters
}

#[cfg(test)]
mod tests {
    use super::*;

    fn atlas() -> GlyphAtlas {
        GlyphAtlas::embedded(DEFAULT_FONT_PX).expect("embedded font builds")
    }

    #[test]
    fn atlas_covers_the_interface_charset() {
        let atlas = atlas();
        let missing = atlas.missing_glyphs(
            "ЭКРАН: КОСМОС — КРЕДИТЫ: 1000 — ПИЛОТ: Ranger — Принять — Позже — ₡ 12480 · ТРЮМ 12/200 − +",
        );
        assert!(missing.is_empty(), "missing glyphs: {missing:?}");
        assert!(atlas.measure("Привет") > 0.0);
        assert!(atlas.line_height > atlas.ascent);
    }

    #[test]
    fn every_charset_glyph_is_present_or_reported() {
        let atlas = atlas();
        let missing: Vec<char> = charset()
            .into_iter()
            .filter(|character| atlas.glyph(*character).is_none())
            .collect();
        assert!(missing.is_empty(), "atlas lacks: {missing:?}");
    }

    #[test]
    fn unknown_characters_are_reported_not_silently_drawn() {
        let atlas = atlas();
        assert_eq!(vec!['☃'], atlas.missing_glyphs("снег ☃"));
    }

    #[test]
    fn layout_advances_and_wraps_on_newline() {
        let atlas = atlas();
        let quads = layout(&atlas, "AB\nC", [10.0, 5.0], 1.0);
        assert_eq!(3, quads.len());
        assert!(quads[1].x > quads[0].x, "B is right of A");
        assert!(
            quads[2].x < quads[1].x,
            "the third glyph starts a new line at the left edge"
        );
        assert!(quads[2].y > quads[0].y, "the new line is lower");
    }

    #[test]
    fn glyph_metrics_stay_fractional() {
        let atlas = atlas();
        // The atlas rasterizes glyphs at 3x and divides the metrics back.
        // Rounding those thirds gave each glyph its own scale factor, so
        // neighbouring letters visibly differed in width and height.
        let fractional = charset()
            .into_iter()
            .filter_map(|character| atlas.glyph(character).copied())
            .any(|glyph| {
                glyph.width.fract().abs() > 0.01
                    || glyph.height.fract().abs() > 0.01
                    || glyph.ymin.fract().abs() > 0.01
            });
        assert!(fractional, "glyph metrics were rounded to whole pixels");
    }

    #[test]
    fn glyphs_in_a_line_share_one_baseline() {
        let atlas = atlas();
        let text = "Ауф.";
        let quads = layout(&atlas, text, [0.0, 0.0], 1.0);
        assert_eq!(text.chars().count(), quads.len());
        for (character, quad) in text.chars().zip(quads) {
            let glyph = atlas.glyph(character).expect("glyph is in the atlas");
            let baseline = quad.y + glyph.ymin + glyph.height;
            assert!(
                (baseline - atlas.ascent).abs() < 0.01,
                "{character:?} sits on {baseline}, expected {}",
                atlas.ascent
            );
        }
    }

    #[test]
    fn fractional_origin_is_preserved() {
        let atlas = atlas();
        let whole = layout(&atlas, "AB", [10.0, 0.0], 1.0)[0].x;
        let quarter = layout(&atlas, "AB", [10.25, 0.0], 1.0)[0].x;
        assert!(
            (quarter - whole - 0.25).abs() < 0.001,
            "text placement rounded the origin to a whole pixel"
        );
    }

    #[test]
    fn scale_multiplies_size_and_advance() {
        let atlas = atlas();
        let normal = layout(&atlas, "A", [0.0, 0.0], 1.0)[0];
        let doubled = layout(&atlas, "A", [0.0, 0.0], 2.0)[0];
        assert!((doubled.width - normal.width * 2.0).abs() < 1e-6);
        assert!((doubled.height - normal.height * 2.0).abs() < 1e-6);
    }

    #[test]
    fn uv_stays_inside_the_atlas() {
        let atlas = atlas();
        for quad in layout(&atlas, "ЖюЁё«»—…", [0.0, 0.0], 1.0) {
            assert!((0.0..=1.0).contains(&quad.u0));
            assert!((0.0..=1.0).contains(&quad.v0));
            assert!((0.0..=1.0).contains(&quad.u1));
            assert!((0.0..=1.0).contains(&quad.v1));
            assert!(quad.u0 <= quad.u1);
            assert!(quad.v0 <= quad.v1);
        }
    }

    #[test]
    fn non_empty_glyphs_leave_ink_in_the_atlas() {
        let atlas = atlas();
        assert!(atlas.pixels.iter().any(|pixel| *pixel > 0));
    }

    #[test]
    fn distance_field_is_high_inside_and_low_outside() {
        let field = sdf_field(&[255; 9], 3, 3, 2);
        let width = 7;
        for row in 0..width {
            eprintln!("{:?}", &field[row * width..(row + 1) * width]);
        }
        let center = field[3 * width + 3];
        assert!(center > 200, "center is {center}, expected inside ink");
        assert!(field[0] < 40, "outside is {}", field[0]);
        let edge = field[3 * width + 2];
        assert!(
            (60..=200).contains(&edge),
            "the pixel next to the edge should be on the ramp, got {edge}"
        );
    }

    #[test]
    fn wrap_keeps_words_and_respects_width() {
        let atlas = atlas();
        let lines = wrap(&atlas, "Диспетчер станции приветствует вас", 200.0);
        assert!(lines.len() > 1);
        for line in &lines {
            assert!(atlas.measure(line) <= 200.0, "line too wide: {line:?}");
        }
        assert_eq!(
            "Диспетчер станции приветствует вас",
            lines.join(" "),
            "wrapping must not lose or reorder words"
        );
    }
}
