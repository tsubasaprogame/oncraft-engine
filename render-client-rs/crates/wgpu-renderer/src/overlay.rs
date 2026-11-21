//! Оверлей HUD: модель представления → вершины текста.
//!
//! ## Почему вершины строятся здесь, а не в рендерере
//!
//! Раскладка HUD — функция от `PresentationModel` и размера окна. Её можно
//! проверить без GPU: какие строки, в каком порядке, какие реплики показаны.
//! Рендерер получает готовый список треугольников и не знает, что такое
//! «активность» или «рынок».
//!
//! ## Чего здесь нет
//!
//! Скролла, панелей и иконок. Текст рисуется поверх сцены; если он не
//! помещается по высоте, [`OverlayFrame::truncated`] честно говорит об этом,
//! вместо тихого обрезания без следа.

use bytemuck::{Pod, Zeroable};
use oncraft_client_core::{
    BodyKind, CameraView, PreparedBody, PresentationModel, Screen, MAP_TO_WORLD,
};

use crate::text::{self, GlyphAtlas};

/// Вершина оверлея: пиксельная позиция → clip, UV атласа, цвет.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct OverlayVertex {
    pub position: [f32; 2],
    pub uv: [f32; 2],
    pub color: [f32; 4],
}

/// Размер вершины: 8 float = 32 байта.
pub const OVERLAY_VERTEX_BYTES: usize = std::mem::size_of::<OverlayVertex>();

/// Вершина сплошной панели: готовая clip-позиция и цвет.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct SolidVertex {
    pub position: [f32; 2],
    pub color: [f32; 4],
}

/// Размер вершины панели: 6 float = 24 байта.
pub const SOLID_VERTEX_BYTES: usize = std::mem::size_of::<SolidVertex>();

/// Готовый кадр оверлея.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct OverlayFrame {
    pub vertices: Vec<OverlayVertex>,
    /// Панели и полосы: рисуются до текста.
    pub solid: Vec<SolidVertex>,
    /// Строки в порядке отрисовки — для тестов и диагностики.
    pub lines: Vec<String>,
    /// Символы, для которых в атласе не нашлось глифа.
    pub missing_glyphs: Vec<char>,
    /// Текст не поместился по высоте и не был нарисован.
    pub truncated: bool,
    /// Кликабельные строки: реплики диалога и действия активностей.
    pub regions: Vec<HitRegion>,
}

/// Что произойдёт при клике по строке оверлея.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum OverlayAction {
    ChooseDialogue { choice_id: String },
    AcceptActivity { activity_id: String },
    TurnInActivity { activity_id: String },
    BuyItem { template_id: String },
    SellItem { instance_id: String },
}

/// Прямоугольник строки в пикселях: `[x0, y0, x1, y1]`, y растёт вниз.
#[derive(Debug, Clone, PartialEq)]
pub struct HitRegion {
    pub rect: [f32; 4],
    pub action: OverlayAction,
}

impl HitRegion {
    pub fn contains(&self, x: f32, y: f32) -> bool {
        x >= self.rect[0] && x <= self.rect[2] && y >= self.rect[1] && y <= self.rect[3]
    }
}

impl OverlayFrame {
    /// Добавить другой слой после текущих вершин.
    ///
    /// Подписи тел строятся первыми, HUD добавляется вторым и рисуется
    /// поверх: подпись не должна перекрывать интерактивную строку.
    pub fn append(&mut self, mut later: OverlayFrame) {
        self.vertices.append(&mut later.vertices);
        self.solid.append(&mut later.solid);
        self.lines.append(&mut later.lines);
        for glyph in later.missing_glyphs {
            if !self.missing_glyphs.contains(&glyph) {
                self.missing_glyphs.push(glyph);
            }
        }
        self.truncated |= later.truncated;
        self.regions.append(&mut later.regions);
    }
}

/// Найти действие под точкой. Регионы не пересекаются по построению, но
/// при равенстве выбирается первый — порядок строк стабилен.
pub fn hit_test(frame: &OverlayFrame, x: f32, y: f32) -> Option<&OverlayAction> {
    frame
        .regions
        .iter()
        .find(|region| region.contains(x, y))
        .map(|region| &region.action)
}

const MARGIN: f32 = 24.0;
const LINE_GAP: f32 = 4.0;

/// Подписи тел мельче HUD, иначе сцена превращается в список названий.
const LABEL_SCALE: f32 = 0.55;
/// Просвет между верхней точкой тела и нижним краем подписи, в мире.
const LABEL_GAP: f32 = 0.6;
const LABEL_COLOR: [f32; 4] = [0.82, 0.90, 1.0, 0.92];
/// Тёмная подложка: без неё подпись тонет в текстуре планеты.
const LABEL_BG: [f32; 4] = [0.01, 0.03, 0.02, 0.72];

const PRIMARY: [f32; 4] = [0.95, 0.97, 1.0, 1.0];
const MUTED: [f32; 4] = [0.68, 0.74, 0.84, 0.9];
const WARNING: [f32; 4] = [1.0, 0.78, 0.42, 1.0];
const DISABLED: [f32; 4] = [0.52, 0.56, 0.63, 0.75];

// Палитра B8 `classic-green`, к которой уже приведён live web HUD.
const B8_PANEL: [f32; 4] = [0.031, 0.055, 0.035, 0.92];
const B8_RAISED: [f32; 4] = [0.055, 0.086, 0.055, 0.94];
const B8_ACCENT: [f32; 4] = [0.718, 0.953, 0.420, 1.0];
const B8_INK: [f32; 4] = [0.929, 0.949, 0.914, 1.0];
const B8_MUTED: [f32; 4] = [0.553, 0.596, 0.541, 1.0];
const B8_LINE: [f32; 4] = [0.718, 0.953, 0.420, 0.32];
const B8_WARN: [f32; 4] = [1.0, 0.55, 0.35, 1.0];
const BAR_BG: [f32; 4] = [0.075, 0.105, 0.075, 0.95];

/// Построить оверлей для кадра.
pub fn build_overlay(
    model: &PresentationModel,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
    if model.screen == Screen::Space {
        return build_space_hud(model, size, atlas);
    }
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let max_width = (width - MARGIN * 2.0).max(atlas.measure("Ж") * 4.0);
    let mut painter = Painter {
        atlas,
        width,
        height,
        max_width,
        y: MARGIN,
        frame: OverlayFrame::default(),
    };

    painter.heading(&format!("ЭКРАН: {}", screen_label(model.screen)));
    let system = if model.system_id.is_empty() {
        "—"
    } else {
        model.system_id.as_str()
    };
    painter.line(&format!("СИСТЕМА: {system}"), MUTED);
    if let Some(target) = &model.pending_landing {
        painter.line(&format!("ПОСАДКА: {target}"), WARNING);
    }
    if let Some(credits) = model.credits {
        painter.line(&format!("КРЕДИТЫ: {credits}"), MUTED);
    } else {
        painter.line("КРЕДИТЫ: —", MUTED);
    }
    if let Some(name) = &model.player_name {
        painter.line(&format!("ПИЛОТ: {name}"), MUTED);
    }
    match &model.ship {
        Some(ship) => {
            let hull_color = if ship.max_hull_hp > 0
                && i64::from(ship.hull_hp) * 4 <= i64::from(ship.max_hull_hp)
            {
                WARNING
            } else {
                PRIMARY
            };
            painter.line(
                &format!("КОРПУС: {}/{}", ship.hull_hp, ship.max_hull_hp),
                hull_color,
            );
            if ship.max_shield_hp > 0 {
                let shield_color = if i64::from(ship.shield_hp) * 4 <= i64::from(ship.max_shield_hp)
                {
                    WARNING
                } else {
                    PRIMARY
                };
                painter.line(
                    &format!("ЩИТ: {}/{}", ship.shield_hp, ship.max_shield_hp),
                    shield_color,
                );
            } else {
                painter.line("ЩИТ: —", DISABLED);
            }
        }
        None => {
            // Игрока нет в снапшоте — не подставляем чужие числа.
            painter.line("КОРПУС: —", DISABLED);
            painter.line("ЩИТ: —", DISABLED);
        }
    }
    if let Some(combat) = &model.combat {
        painter.line(
            &format!(
                "ХОД: {} • ТИКОВ: {}/{}",
                combat.turn_number, combat.tick_remaining, combat.ticks_total
            ),
            WARNING,
        );
        match &combat.target_id {
            Some(target) => painter.line(&format!("ЦЕЛЬ: {target}"), PRIMARY),
            None => painter.line("ЦЕЛЬ: —", MUTED),
        }
    }
    // Оружие — только в космосе: на станции экран занят диалогом и рынком.
    if model.screen == Screen::Space && model.ship.is_some() {
        if model.weapons.is_empty() {
            painter.line("ОРУЖИЕ: —", DISABLED);
        } else {
            painter.heading("ОРУЖИЕ");
            for weapon in &model.weapons {
                let target = weapon.target_id.as_deref().unwrap_or("—");
                let color = if weapon.target_id.is_some() {
                    PRIMARY
                } else {
                    MUTED
                };
                painter.line(
                    &format!(
                        "СЛОТ {}: {} • урон {} • дальность {} -> {}",
                        weapon.slot_index, weapon.module_id, weapon.damage, weapon.range, target
                    ),
                    color,
                );
            }
        }
    }

    if let Some(dialogue) = &model.dialogue {
        painter.heading(&format!("ДИАЛОГ: {}", dialogue.title));
        painter.line(&format!("{}: {}", dialogue.speaker, dialogue.body), PRIMARY);
        for (index, choice) in dialogue.choices.iter().enumerate() {
            let color = if choice.enabled { PRIMARY } else { DISABLED };
            let text = format!("{}. {}", index + 1, choice.text);
            if choice.enabled {
                painter.interactive_line(
                    &text,
                    color,
                    OverlayAction::ChooseDialogue {
                        choice_id: choice.id.clone(),
                    },
                );
            } else {
                painter.line(&text, color);
            }
        }
        if dialogue.terminal {
            painter.line("ЗАВЕРШЕНИЕ ДИАЛОГА", MUTED);
        }
    }

    if model.empty_activities() {
        painter.line("АКТИВНОСТЕЙ НЕТ", WARNING);
    } else {
        for activity in &model.activities {
            let color = if activity.ready_to_turn_in {
                WARNING
            } else {
                PRIMARY
            };
            let text = format!("{} — {}", activity.title, activity_label(activity.status));
            // Действия активностей доступны только на станции и только когда
            // диалог не перекрывает экран: клавиатура в открытом диалоге тоже
            // не отправляет действия активностей.
            let action = if model.screen == Screen::Facility && model.dialogue.is_none() {
                if activity.can_accept {
                    Some(OverlayAction::AcceptActivity {
                        activity_id: activity.id.clone(),
                    })
                } else if activity.can_turn_in {
                    Some(OverlayAction::TurnInActivity {
                        activity_id: activity.id.clone(),
                    })
                } else {
                    None
                }
            } else {
                None
            };
            match action {
                Some(action) => painter.interactive_line(&text, color, action),
                None => painter.line(&text, color),
            }
        }
    }

    if let Some(market) = &model.market {
        painter.line(
            &format!("РЫНОК: {} предложений", market.offers.len()),
            MUTED,
        );
        if market.offers.is_empty() {
            painter.line("ПРЕДЛОЖЕНИЙ НЕТ", WARNING);
        }
        // Рынок интерактивен только на станции и когда его не перекрывает
        // диалог. Подсказка обязательна: Shift-покупка не должна быть
        // скрытым жестом.
        let market_active = model.screen == Screen::Facility && model.dialogue.is_none();
        if market_active && !market.offers.is_empty() {
            painter.line("Shift+ЛКМ по покупке — до 5 шт.", MUTED);
        }
        for offer in &market.offers {
            let affordable = model.credits.is_none_or(|credits| offer.price <= credits);
            let in_stock = offer.stock.is_none_or(|stock| stock > 0);
            let buy_enabled = market_active && offer.can_buy && affordable && in_stock;
            let stock = offer
                .stock
                .map(|stock| format!(", склад {stock}"))
                .unwrap_or_default();
            let buy_text = format!(
                "КУПИТЬ {} — {} кр (есть {}{})",
                offer.template_id, offer.price, offer.owned_count, stock
            );
            if buy_enabled {
                painter.interactive_line(
                    &buy_text,
                    PRIMARY,
                    OverlayAction::BuyItem {
                        template_id: offer.template_id.clone(),
                    },
                );
            } else {
                painter.line(&buy_text, DISABLED);
            }

            if let Some(instance_id) = offer.sellable_instance_ids.first() {
                let sell_text = format!("ПРОДАТЬ {} — {} кр", offer.template_id, offer.sell_price);
                if market_active {
                    painter.interactive_line(
                        &sell_text,
                        PRIMARY,
                        OverlayAction::SellItem {
                            instance_id: instance_id.clone(),
                        },
                    );
                } else {
                    painter.line(&sell_text, DISABLED);
                }
            }
        }
    }

    painter.frame
}

/// Подписи тел сцены: `id` над верхней точкой тела.
///
/// Позиция проецируется той же перспективной камерой, что и сцена, поэтому
/// подпись остаётся над планетой при движении и зуме. Кликов у подписей нет:
/// интерактивен только HUD. Подписи, которые накладываются друг на друга
/// (тела на одной линии взгляда), пропускаются: читаемая подпись одного тела
/// полезнее стопки нечитаемых.
pub fn build_body_labels(
    bodies: &[PreparedBody],
    camera: &CameraView,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
    const PILL_PAD_X: f32 = 4.0;
    const PILL_PAD_Y: f32 = 2.0;
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let line_height = atlas.line_height * LABEL_SCALE;
    let mut frame = OverlayFrame::default();
    let mut occupied: Vec<[f32; 4]> = Vec::new();

    for body in bodies {
        // Звезда — фон системы, а не объект навигации: её подпись только
        // заслоняла бы центр карты.
        if body.kind == BodyKind::Star {
            continue;
        }
        let label_height = body.radius * MAP_TO_WORLD + LABEL_GAP;
        let Some((screen_x, screen_y)) =
            camera.project_map_point(body.x, body.y, label_height, width, height)
        else {
            // Тело за камерой: подпись без него была бы ложной.
            continue;
        };
        let text_width = atlas.measure(&body.id) * LABEL_SCALE;
        let origin = [screen_x - text_width * 0.5, screen_y - line_height];

        // Полностью за кадром — не тратим вершины. Частично видимую подпись
        // оставляем: её обрежет GPU, а не логика раскладки.
        if origin[0] > width
            || origin[0] + text_width < 0.0
            || origin[1] > height
            || origin[1] + line_height < 0.0
        {
            continue;
        }
        let pill = [
            origin[0] - PILL_PAD_X,
            origin[1] - PILL_PAD_Y,
            origin[0] + text_width + PILL_PAD_X,
            origin[1] + line_height + PILL_PAD_Y,
        ];
        if occupied.iter().any(|other| overlaps(*other, pill)) {
            continue;
        }
        occupied.push(pill);
        push_rect(&mut frame, width, height, pill, LABEL_BG);
        for missing in atlas.missing_glyphs(&body.id) {
            if !frame.missing_glyphs.contains(&missing) {
                frame.missing_glyphs.push(missing);
            }
        }
        frame.lines.push(body.id.clone());
        for quad in text::layout(atlas, &body.id, origin, LABEL_SCALE) {
            push_quad(&mut frame.vertices, quad, LABEL_COLOR, width, height);
        }
    }

    frame
}

/// Прямоугольники пересекаются хотя бы по площади.
fn overlaps(a: [f32; 4], b: [f32; 4]) -> bool {
    a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3]
}

fn push_rect(frame: &mut OverlayFrame, width: f32, height: f32, rect: [f32; 4], color: [f32; 4]) {
    let x0 = clip_x(rect[0], width);
    let x1 = clip_x(rect[2], width);
    let y0 = clip_y(rect[1], height);
    let y1 = clip_y(rect[3], height);
    for position in [[x0, y0], [x1, y0], [x1, y1], [x0, y0], [x1, y1], [x0, y1]] {
        frame.solid.push(SolidVertex { position, color });
    }
}

fn push_panel(
    frame: &mut OverlayFrame,
    width: f32,
    height: f32,
    rect: [f32; 4],
    fill: [f32; 4],
    border: [f32; 4],
) {
    let [x, y, x1, y1] = rect;
    let w = x1 - x;
    let h = y1 - y;
    push_rect(frame, width, height, rect, fill);
    if border[3] <= 0.0 {
        return;
    }
    let t = 1.0;
    push_rect(frame, width, height, [x, y, x + w, y + t], border);
    push_rect(frame, width, height, [x, y + h - t, x + w, y + h], border);
    push_rect(frame, width, height, [x, y, x + t, y + h], border);
    push_rect(frame, width, height, [x + w - t, y, x + w, y + h], border);
}

/// Кисть B8-кокпита: панели, бары и текст в произвольной точке.
struct Cockpit<'a> {
    atlas: &'a GlyphAtlas,
    width: f32,
    height: f32,
    frame: OverlayFrame,
}

impl Cockpit<'_> {
    fn panel(&mut self, x: f32, y: f32, w: f32, h: f32, fill: [f32; 4], border: [f32; 4]) {
        push_panel(
            &mut self.frame,
            self.width,
            self.height,
            [x, y, x + w, y + h],
            fill,
            border,
        );
    }

    fn rect(&mut self, rect: [f32; 4], color: [f32; 4]) {
        push_rect(&mut self.frame, self.width, self.height, rect, color);
    }

    fn bar(&mut self, x: f32, y: f32, w: f32, h: f32, fraction: f32, color: [f32; 4]) {
        self.rect([x, y, x + w, y + h], BAR_BG);
        let filled = fraction.clamp(0.0, 1.0) * w;
        if filled > 0.0 {
            self.rect([x, y, x + filled, y + h], color);
        }
    }

    fn text(&mut self, text: &str, x: f32, y: f32, scale: f32, color: [f32; 4]) -> f32 {
        let scale = scale.max(0.1);
        for missing in self.atlas.missing_glyphs(text) {
            if !self.frame.missing_glyphs.contains(&missing) {
                self.frame.missing_glyphs.push(missing);
            }
        }
        self.frame.lines.push(text.to_string());
        let mut right = x;
        for quad in text::layout(self.atlas, text, [x, y], scale) {
            right = right.max(quad.x + quad.width);
            push_quad(
                &mut self.frame.vertices,
                quad,
                color,
                self.width,
                self.height,
            );
        }
        right - x
    }

    fn text_right(&mut self, text: &str, right: f32, y: f32, scale: f32, color: [f32; 4]) {
        let width = self.atlas.measure(text) * scale;
        self.text(text, right - width, y, scale, color);
    }

    fn text_center(&mut self, text: &str, center: f32, y: f32, scale: f32, color: [f32; 4]) {
        let width = self.atlas.measure(text) * scale;
        self.text(text, center - width * 0.5, y, scale, color);
    }

    fn fit(&self, text: &str, max_width: f32, scale: f32) -> String {
        if self.atlas.measure(text) * scale <= max_width {
            return text.to_string();
        }
        let ellipsis = "…";
        let ellipsis_width = self.atlas.measure(ellipsis) * scale;
        let mut result = String::new();
        let mut width = 0.0;
        for character in text.chars() {
            let advance = self.atlas.measure(&character.to_string()) * scale;
            if width + advance + ellipsis_width > max_width {
                break;
            }
            result.push(character);
            width += advance;
        }
        result.push_str(ellipsis);
        result
    }
}

fn hull_color(ship: &oncraft_client_core::ShipStatusView) -> [f32; 4] {
    if ship.max_hull_hp > 0 && i64::from(ship.hull_hp) * 4 <= i64::from(ship.max_hull_hp) {
        B8_WARN
    } else {
        B8_ACCENT
    }
}

fn shield_color(ship: &oncraft_client_core::ShipStatusView) -> [f32; 4] {
    if ship.max_shield_hp > 0 && i64::from(ship.shield_hp) * 4 <= i64::from(ship.max_shield_hp) {
        B8_WARN
    } else {
        [0.55, 0.80, 1.0, 1.0]
    }
}

/// B8-кокпит космоса: верхняя строка, корпус/щит, активности, цель,
/// оружие и нижняя панель. Все числа — из снапшота, без макетных значений.
pub fn build_space_hud(
    model: &PresentationModel,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
    const TOP_H: f32 = 52.0;
    const BOTTOM_H: f32 = 46.0;
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let margin = 18.0;
    let mut hud = Cockpit {
        atlas,
        width,
        height,
        frame: OverlayFrame::default(),
    };

    // Верхняя строка: система слева, кредиты и ход справа.
    hud.panel(0.0, 0.0, width, TOP_H, B8_PANEL, B8_LINE);
    hud.rect([0.0, TOP_H - 2.0, width, TOP_H], B8_ACCENT);
    let system = if model.system_id.is_empty() {
        "—".to_string()
    } else {
        model.system_id.to_uppercase()
    };
    hud.text(&format!("СИСТЕМА {system}"), margin, 8.0, 0.58, B8_INK);
    hud.text("СВОБОДНЫЙ ПОЛЁТ", margin, 28.0, 0.38, B8_MUTED);
    let credits = model
        .credits
        .map(|credits| credits.to_string())
        .unwrap_or_else(|| "—".to_string());
    hud.text_right(
        &format!("КРЕДИТЫ {credits}"),
        width - margin,
        10.0,
        0.48,
        B8_INK,
    );
    let turn = model
        .combat
        .as_ref()
        .map(|combat| combat.turn_number.to_string())
        .unwrap_or_else(|| "—".to_string());
    hud.text_right(&format!("ХОД {turn}"), width - margin, 30.0, 0.4, B8_MUTED);

    // Корпус и щит.
    let vx = margin;
    let vy = TOP_H + 10.0;
    let vw = 300.0;
    let vh = 104.0;
    hud.panel(vx, vy, vw, vh, B8_PANEL, B8_LINE);
    match &model.ship {
        Some(ship) => {
            let hull = hull_color(ship);
            hud.text("КОРПУС", vx + 12.0, vy + 10.0, 0.4, B8_MUTED);
            hud.text_right(
                &format!("{}/{}", ship.hull_hp, ship.max_hull_hp),
                vx + vw - 12.0,
                vy + 10.0,
                0.48,
                hull,
            );
            let hull_fraction = if ship.max_hull_hp > 0 {
                ship.hull_hp as f32 / ship.max_hull_hp as f32
            } else {
                0.0
            };
            hud.bar(vx + 12.0, vy + 29.0, vw - 24.0, 5.0, hull_fraction, hull);

            let shield = shield_color(ship);
            hud.text("ЩИТ", vx + 12.0, vy + 43.0, 0.4, B8_MUTED);
            hud.text_right(
                &format!("{}/{}", ship.shield_hp, ship.max_shield_hp),
                vx + vw - 12.0,
                vy + 43.0,
                0.48,
                shield,
            );
            let shield_fraction = if ship.max_shield_hp > 0 {
                ship.shield_hp as f32 / ship.max_shield_hp as f32
            } else {
                0.0
            };
            hud.bar(
                vx + 12.0,
                vy + 62.0,
                vw - 24.0,
                5.0,
                shield_fraction,
                shield,
            );
        }
        None => {
            hud.text("КОРПУС —", vx + 12.0, vy + 12.0, 0.44, B8_MUTED);
            hud.text("ЩИТ —", vx + 12.0, vy + 42.0, 0.44, B8_MUTED);
        }
    }
    if let Some(target) = &model.pending_landing {
        hud.text(
            &format!("ПОСАДКА {}", target),
            vx + 12.0,
            vy + 82.0,
            0.4,
            B8_WARN,
        );
    }

    // Активности.
    let ay = vy + vh + 10.0;
    let ah = 142.0;
    hud.panel(vx, ay, vw, ah, B8_PANEL, B8_LINE);
    hud.text("АКТИВНОСТИ", vx + 12.0, ay + 9.0, 0.42, B8_ACCENT);
    if model.activities.is_empty() {
        hud.text("НЕТ АКТИВНОСТЕЙ", vx + 12.0, ay + 30.0, 0.4, B8_MUTED);
    } else {
        for (index, activity) in model.activities.iter().take(5).enumerate() {
            let y = ay + 30.0 + index as f32 * 18.0;
            let color = if activity.ready_to_turn_in {
                B8_WARN
            } else {
                B8_INK
            };
            let title = hud.fit(&activity.title, vw - 120.0, 0.38);
            hud.text(&title, vx + 12.0, y, 0.38, color);
            hud.text_right(
                activity_label(activity.status),
                vx + vw - 12.0,
                y,
                0.34,
                B8_MUTED,
            );
        }
        if model.activities.len() > 5 {
            hud.text(
                &format!("+{}", model.activities.len() - 5),
                vx + 12.0,
                ay + 120.0,
                0.34,
                B8_MUTED,
            );
        }
    }

    // Карточка цели.
    let tw = 240.0;
    let tx = width - margin - tw;
    let ty = TOP_H + 10.0;
    let th = 92.0;
    hud.panel(tx, ty, tw, th, B8_PANEL, B8_LINE);
    hud.text("ЦЕЛЬ", tx + 12.0, ty + 9.0, 0.4, B8_ACCENT);
    if let Some(combat) = &model.combat {
        let target = combat.target_id.as_deref().unwrap_or("—");
        let target = hud.fit(target, tw - 24.0, 0.5);
        hud.text(&target, tx + 12.0, ty + 28.0, 0.5, B8_INK);
        hud.text(
            &format!("ТИКИ {}/{}", combat.tick_remaining, combat.ticks_total),
            tx + 12.0,
            ty + 50.0,
            0.38,
            B8_MUTED,
        );
        let targeted = model
            .weapons
            .iter()
            .filter(|weapon| weapon.target_id.is_some())
            .count();
        hud.text(
            &format!("ОРУЖИЕ {}/{}", targeted, model.weapons.len()),
            tx + 12.0,
            ty + 68.0,
            0.38,
            B8_MUTED,
        );
    } else {
        hud.text("НЕТ ЦЕЛИ", tx + 12.0, ty + 30.0, 0.46, B8_MUTED);
        hud.text(
            "ЛКМ ПО КОРАБЛЮ — ВЫБОР",
            tx + 12.0,
            ty + 50.0,
            0.34,
            B8_MUTED,
        );
    }

    // Док оружия.
    let dock_h = 100.0;
    let dock_w = (width - margin * 2.0).clamp(320.0, 680.0);
    let dx = (width - dock_w) * 0.5;
    let dy = height - BOTTOM_H - 10.0 - dock_h;
    hud.panel(dx, dy, dock_w, dock_h, B8_RAISED, B8_LINE);
    hud.text("ОРУЖИЕ", dx + 14.0, dy + 9.0, 0.44, B8_ACCENT);
    hud.text_right("A — ВСЁ", dx + dock_w - 14.0, dy + 10.0, 0.36, B8_MUTED);
    if model.weapons.is_empty() {
        hud.text("НЕ УСТАНОВЛЕНО", dx + 14.0, dy + 34.0, 0.4, B8_MUTED);
    } else {
        let columns = 2usize;
        let column_width = (dock_w - 40.0) / columns as f32;
        for (index, weapon) in model.weapons.iter().take(8).enumerate() {
            let column = index % columns;
            let row = index / columns;
            let cx = dx + 14.0 + column as f32 * (column_width + 12.0);
            let cy = dy + 32.0 + row as f32 * 18.0;
            let label = format!("{}  {}", index + 1, weapon.module_id);
            let label = hud.fit(&label, column_width - 78.0, 0.38);
            let color = if weapon.target_id.is_some() {
                B8_INK
            } else {
                B8_MUTED
            };
            hud.text(&label, cx, cy, 0.38, color);
            let target = weapon.target_id.as_deref().unwrap_or("—");
            let target = hud.fit(target, column_width * 0.32, 0.34);
            hud.text_right(
                &target,
                cx + column_width,
                cy,
                0.34,
                if weapon.target_id.is_some() {
                    B8_ACCENT
                } else {
                    B8_MUTED
                },
            );
        }
        if model.weapons.len() > 8 {
            hud.text(
                &format!("+{}", model.weapons.len() - 8),
                dx + 14.0,
                dy + 82.0,
                0.34,
                B8_MUTED,
            );
        }
    }

    // Свободный полёт: короткая подсказка слева над доком.
    if model.combat.is_none() {
        let mh = 54.0;
        let my = height - BOTTOM_H - 10.0 - mh;
        hud.panel(margin, my, 270.0, mh, B8_PANEL, B8_LINE);
        hud.text("СВОБОДНЫЙ ПОЛЁТ", margin + 12.0, my + 9.0, 0.42, B8_ACCENT);
        hud.text(
            "ЛКМ ПО ПРОСТРАНСТВУ — КУРС",
            margin + 12.0,
            my + 30.0,
            0.34,
            B8_MUTED,
        );
    }

    // Нижняя панель.
    let by = height - BOTTOM_H;
    hud.panel(0.0, by, width, BOTTOM_H, B8_PANEL, B8_LINE);
    hud.rect([0.0, by, width, by + 2.0], B8_ACCENT);
    hud.text("МЕНЮ  ESC", margin, by + 14.0, 0.42, B8_INK);
    hud.text_center(
        "ЛКМ КУРС  •  A ОРУЖИЕ  •  L ПОСАДКА",
        width * 0.5,
        by + 14.0,
        0.36,
        B8_MUTED,
    );
    hud.text_right(
        "ЗАВЕРШИТЬ ХОД  SPACE",
        width - margin,
        by + 14.0,
        0.42,
        B8_ACCENT,
    );

    hud.frame
}

struct Painter<'a> {
    atlas: &'a GlyphAtlas,
    width: f32,
    height: f32,
    max_width: f32,
    y: f32,
    frame: OverlayFrame,
}

impl Painter<'_> {
    fn heading(&mut self, text: &str) {
        self.push_text(text, PRIMARY);
    }

    fn line(&mut self, text: &str, color: [f32; 4]) {
        self.push_text_action(text, color, None);
    }

    fn interactive_line(&mut self, text: &str, color: [f32; 4], action: OverlayAction) {
        self.push_text_action(text, color, Some(action));
    }

    fn push_text(&mut self, text: &str, color: [f32; 4]) {
        self.push_text_action(text, color, None);
    }

    fn push_text_action(&mut self, text: &str, color: [f32; 4], action: Option<OverlayAction>) {
        for line in text::wrap(self.atlas, text, self.max_width) {
            if line.is_empty() {
                continue;
            }
            self.push_line_action(&line, color, action.as_ref());
        }
    }

    fn push_line_action(&mut self, line: &str, color: [f32; 4], action: Option<&OverlayAction>) {
        if self.y + self.atlas.line_height > self.height - MARGIN {
            self.frame.truncated = true;
            return;
        }
        for missing in self.atlas.missing_glyphs(line) {
            if !self.frame.missing_glyphs.contains(&missing) {
                self.frame.missing_glyphs.push(missing);
            }
        }
        self.frame.lines.push(line.to_string());
        if let Some(action) = action {
            // Строка целиком: клик по любому месту строки, а не только по
            // глифам. Так попадание не зависит от пробелов и кириллицы.
            self.frame.regions.push(HitRegion {
                rect: [
                    MARGIN,
                    self.y,
                    self.width - MARGIN,
                    self.y + self.atlas.line_height,
                ],
                action: action.clone(),
            });
        }

        for quad in text::layout(self.atlas, line, [MARGIN, self.y], 1.0) {
            push_quad(
                &mut self.frame.vertices,
                quad,
                color,
                self.width,
                self.height,
            );
        }
        self.y += self.atlas.line_height + LINE_GAP;
    }
}

fn push_quad(
    vertices: &mut Vec<OverlayVertex>,
    quad: text::TextQuad,
    color: [f32; 4],
    width: f32,
    height: f32,
) {
    let x0 = clip_x(quad.x, width);
    let x1 = clip_x(quad.x + quad.width, width);
    // Пиксельный y растёт вниз, clip — вверх.
    let y0 = clip_y(quad.y, height);
    let y1 = clip_y(quad.y + quad.height, height);

    let corners = [
        ([x0, y0], [quad.u0, quad.v0]),
        ([x1, y0], [quad.u1, quad.v0]),
        ([x1, y1], [quad.u1, quad.v1]),
        ([x0, y0], [quad.u0, quad.v0]),
        ([x1, y1], [quad.u1, quad.v1]),
        ([x0, y1], [quad.u0, quad.v1]),
    ];
    for (position, uv) in corners {
        vertices.push(OverlayVertex {
            position,
            uv,
            color,
        });
    }
}

fn clip_x(pixels: f32, width: f32) -> f32 {
    pixels / width * 2.0 - 1.0
}

fn clip_y(pixels: f32, height: f32) -> f32 {
    1.0 - pixels / height * 2.0
}

fn screen_label(screen: Screen) -> &'static str {
    match screen {
        Screen::Space => "КОСМОС",
        Screen::Planet => "ПЛАНЕТА",
        Screen::Facility => "СТАНЦИЯ",
    }
}

fn activity_label(status: oncraft_protocol::RenderActivityStatus) -> &'static str {
    match status {
        oncraft_protocol::RenderActivityStatus::Available => "ДОСТУПНА",
        oncraft_protocol::RenderActivityStatus::Active => "АКТИВНА",
        oncraft_protocol::RenderActivityStatus::ReadyToTurnIn => "МОЖНО СДАТЬ",
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_client_core::{ActivityView, BodyKind, MarketView, OfferView};
    use oncraft_protocol::{decode_server_line, RenderActivityStatus, RenderServerMessage};

    fn atlas() -> GlyphAtlas {
        GlyphAtlas::embedded(text::DEFAULT_FONT_PX).expect("atlas")
    }

    fn model(json: &str) -> PresentationModel {
        let snapshot = match decode_server_line(json).unwrap() {
            RenderServerMessage::Snapshot(snapshot) => snapshot,
            other => panic!("expected snapshot, got {other:?}"),
        };
        PresentationModel::from_snapshot(&snapshot)
    }

    fn fixture() -> PresentationModel {
        let path = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/snapshot-v1.json");
        let text = std::fs::read_to_string(path).unwrap();
        model(text.trim_end())
    }

    const DIALOGUE: &str = r#"{
        "type":"SNAPSHOT","sequence":7,"tick":60,"systemId":"sol",
        "worldPhase":"PLANNING","ships":[],"bodies":[],
        "location":{"kind":"FACILITY","systemId":"sol","facilityId":"f1"},
        "interaction":{"credits":250,
            "player":{"playerId":"p","name":"Ranger"},
            "dialogue":{"sessionId":"s1","dialogueId":"d1","npcId":"n",
                "title":"Диспетчер","speaker":"Диспетчер",
                "body":"Приветствую на станции",
                "choices":[{"id":"accept","text":"Принять"},
                           {"id":"later","text":"Позже","enabled":false}]},
            "activities":[],
            "market":{"offers":[{"templateId":"laser","kind":"module","price":50,
                "ownedCount":0,"canBuy":true}]}}
    }"#;

    #[test]
    fn fixture_overlay_shows_system_vitals_weapons_and_activity() {
        let frame = build_overlay(&fixture(), [1280, 720], &atlas());
        assert!(frame.lines[0].starts_with("СИСТЕМА "));
        assert!(frame.lines.iter().any(|line| line == "СИСТЕМА SOL"));
        assert!(frame.lines.iter().any(|line| line == "КРЕДИТЫ 1000"));
        assert!(frame.lines.iter().any(|line| line == "КОРПУС"));
        assert!(frame.lines.iter().any(|line| line == "200/200"));
        assert!(frame.lines.iter().any(|line| line == "ЩИТ"));
        assert!(frame.lines.iter().any(|line| line == "100/100"));
        assert!(frame.lines.iter().any(|line| line == "ОРУЖИЕ"));
        assert!(frame
            .lines
            .iter()
            .any(|line| line.contains("laser_mk1") && line.starts_with('1')));
        assert!(
            frame
                .lines
                .iter()
                .any(|line| line.contains("Стенд механик")),
            "activity line missing: {:?}",
            frame.lines
        );
        assert!(frame.lines.iter().any(|line| line == "АКТИВНА"));
        assert!(
            frame.missing_glyphs.is_empty(),
            "{:?}",
            frame.missing_glyphs
        );
        assert!(
            !frame.solid.is_empty(),
            "B8-панели должны рисоваться отдельными квадами"
        );
    }

    #[test]
    fn empty_activities_are_an_explicit_state() {
        let frame = build_overlay(&model(DIALOGUE), [1280, 720], &atlas());
        assert!(
            frame.lines.iter().any(|line| line == "АКТИВНОСТЕЙ НЕТ"),
            "empty state missing: {:?}",
            frame.lines
        );
    }

    #[test]
    fn missing_player_ship_is_shown_as_unknown_not_zero() {
        let frame = build_overlay(&model(DIALOGUE), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "КОРПУС: —"));
        assert!(frame.lines.iter().any(|line| line == "ЩИТ: —"));
        assert!(!frame.lines.iter().any(|line| line.starts_with("КОРПУС: 0")));
    }

    const COMBAT: &str = r#"{
        "type":"SNAPSHOT","sequence":9,"tick":90,"systemId":"sol",
        "worldPhase":"RESOLVING",
        "ships":[{"id":"player","player":true,"position":{"x":0.0,"y":0.0},
                  "heading":0.0,"speed":0.0,"hullHp":100,"maxHullHp":100,
                  "shieldHp":50,"maxShieldHp":100,"modelId":"mk1",
                  "weapons":[{"slotIndex":0,"moduleId":"laser_mk1","damage":8,
                              "range":200,"initiative":5,"damageType":"ENERGY"}]}],
        "bodies":[],
        "combat":{"turnNumber":12,"resolutionTicksTotal":10,"tickRemaining":4,
                  "sharedTargetId":"npc-1",
                  "weaponTargets":[{"slotIndex":0,"targetId":"npc-1"}],
                  "lastShots":[]}
    }"#;

    #[test]
    fn combat_turn_and_target_are_visible() {
        let frame = build_overlay(&model(COMBAT), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "ХОД 12"));
        assert!(frame.lines.iter().any(|line| line == "ЦЕЛЬ"));
        assert!(frame.lines.iter().any(|line| line == "npc-1"));
        assert!(frame.lines.iter().any(|line| line == "ТИКИ 4/10"));
        assert!(frame.lines.iter().any(|line| line == "ОРУЖИЕ 1/1"));
    }

    #[test]
    fn planning_has_no_combat_lines() {
        let frame = build_overlay(&fixture(), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "ХОД —"));
        assert!(frame.lines.iter().any(|line| line == "НЕТ ЦЕЛИ"));
        assert!(!frame.lines.iter().any(|line| line.starts_with("ТИКИ ")));
    }

    #[test]
    fn weapons_are_hidden_on_a_facility_screen() {
        let facility = COMBAT.replace(
            "\"bodies\":[],",
            "\"bodies\":[],\"location\":{\"kind\":\"FACILITY\",\"systemId\":\"sol\"},",
        );
        let frame = build_overlay(&model(&facility), [1280, 720], &atlas());
        assert!(!frame.lines.iter().any(|line| line == "ОРУЖИЕ"));
        assert!(!frame.lines.iter().any(|line| line.starts_with("СЛОТ ")));
    }

    #[test]
    fn pending_landing_is_visible_until_the_core_confirms_it() {
        let json = r#"{
            "type":"SNAPSHOT","sequence":10,"tick":100,"systemId":"sol",
            "worldPhase":"PLANNING","ships":[],"bodies":[],
            "location":{"kind":"SPACE","systemId":"sol",
                        "pendingLanding":{"targetId":"earth","requestTick":42}}
        }"#;
        let frame = build_overlay(&model(json), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "ПОСАДКА earth"));

        let idle = build_overlay(&fixture(), [1280, 720], &atlas());
        assert!(!idle.lines.iter().any(|line| line.starts_with("ПОСАДКА ")));
    }

    #[test]
    fn dialogue_choices_keep_core_text_and_disabled_state() {
        let frame = build_overlay(&model(DIALOGUE), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line.contains("Принять")));
        assert!(frame.lines.iter().any(|line| line.contains("Позже")));
        assert!(frame.lines.iter().any(|line| line.starts_with("РЫНОК:")));
        assert!(
            frame.vertices.iter().any(|vertex| vertex.color == DISABLED),
            "disabled choice must be dimmed"
        );
    }

    #[test]
    fn vertices_form_quads_with_uv_inside_the_atlas() {
        let frame = build_overlay(&fixture(), [1280, 720], &atlas());
        assert!(!frame.vertices.is_empty());
        assert_eq!(0, frame.vertices.len() % 6, "two triangles per glyph");
        for vertex in &frame.vertices {
            for value in vertex.uv {
                assert!((0.0..=1.0).contains(&value), "uv {value} outside atlas");
            }
            for value in vertex.position {
                assert!((-1.0..=1.0).contains(&value), "clip {value} outside screen");
            }
        }
    }

    #[test]
    fn a_tiny_window_reports_truncation_instead_of_dropping_text_silently() {
        let frame = build_overlay(&model(DIALOGUE), [200, 80], &atlas());
        assert!(frame.truncated);
    }

    #[test]
    fn characters_missing_from_the_font_are_reported() {
        let json = DIALOGUE.replace("Принять", "Снег ☃");
        let frame = build_overlay(&model(&json), [1280, 720], &atlas());
        assert_eq!(vec!['☃'], frame.missing_glyphs);
    }

    #[test]
    fn only_enabled_dialogue_choices_become_clickable() {
        let frame = build_overlay(&model(DIALOGUE), [1280, 720], &atlas());
        let actions: Vec<&OverlayAction> =
            frame.regions.iter().map(|region| &region.action).collect();
        assert!(actions.iter().any(|action| matches!(
            action,
            OverlayAction::ChooseDialogue { choice_id } if choice_id == "accept"
        )));
        assert!(
            !actions.iter().any(|action| matches!(
                action,
                OverlayAction::ChooseDialogue { choice_id } if choice_id == "later"
            )),
            "disabled choice must not be clickable"
        );
    }

    fn activity(id: &str, can_accept: bool, can_turn_in: bool) -> ActivityView {
        ActivityView {
            id: id.to_string(),
            title: id.to_string(),
            body: String::new(),
            objective: None,
            status: if can_turn_in {
                RenderActivityStatus::ReadyToTurnIn
            } else {
                RenderActivityStatus::Available
            },
            ready_to_turn_in: can_turn_in,
            can_accept,
            can_turn_in,
            current_step_id: None,
            progress: 0,
            choices: Vec::new(),
            reward_credits: 0,
        }
    }

    #[test]
    fn activity_clicks_exist_only_on_the_facility_screen() {
        let mut presentation = PresentationModel {
            activities: vec![
                activity("accept-me", true, false),
                activity("turn-in-me", false, true),
            ],
            ..PresentationModel::default()
        };
        presentation.screen = Screen::Facility;
        let facility = build_overlay(&presentation, [1280, 720], &atlas());
        assert!(facility.regions.iter().any(|region| matches!(
            &region.action,
            OverlayAction::AcceptActivity { activity_id } if activity_id == "accept-me"
        )));
        assert!(facility.regions.iter().any(|region| matches!(
            &region.action,
            OverlayAction::TurnInActivity { activity_id } if activity_id == "turn-in-me"
        )));

        presentation.screen = Screen::Space;
        let space = build_overlay(&presentation, [1280, 720], &atlas());
        assert!(
            space.regions.is_empty(),
            "space activities are informational, not buttons"
        );

        presentation.screen = Screen::Facility;
        presentation.dialogue = model(DIALOGUE).dialogue;
        let with_dialogue = build_overlay(&presentation, [1280, 720], &atlas());
        assert!(
            !with_dialogue.regions.iter().any(|region| matches!(
                region.action,
                OverlayAction::AcceptActivity { .. } | OverlayAction::TurnInActivity { .. }
            )),
            "an open dialogue must be the only interactive layer"
        );
    }

    fn offer(
        template_id: &str,
        price: i64,
        can_buy: bool,
        stock: Option<i32>,
        sell_price: i64,
        sellable: &[&str],
    ) -> OfferView {
        OfferView {
            template_id: template_id.to_string(),
            kind: "module".to_string(),
            price,
            owned_count: 0,
            can_buy,
            stock,
            sell_price,
            sellable_instance_ids: sellable.iter().map(|id| id.to_string()).collect(),
        }
    }

    fn market_model() -> PresentationModel {
        PresentationModel {
            screen: Screen::Facility,
            credits: Some(100),
            market: Some(MarketView {
                offers: vec![
                    offer("laser", 50, true, Some(2), 10, &["inst-1"]),
                    offer("expensive", 500, true, Some(1), 0, &[]),
                    offer("blocked", 10, false, Some(1), 0, &[]),
                    offer("empty", 10, true, Some(0), 0, &[]),
                ],
            }),
            ..PresentationModel::default()
        }
    }

    #[test]
    fn market_rows_are_clickable_only_when_affordable_and_available() {
        let frame = build_overlay(&market_model(), [1280, 720], &atlas());
        let buys: Vec<&str> = frame
            .regions
            .iter()
            .filter_map(|region| match &region.action {
                OverlayAction::BuyItem { template_id } => Some(template_id.as_str()),
                _ => None,
            })
            .collect();
        assert_eq!(vec!["laser"], buys, "only the affordable in-stock offer");
        assert!(frame.regions.iter().any(|region| matches!(
            &region.action,
            OverlayAction::SellItem { instance_id } if instance_id == "inst-1"
        )));
        assert!(frame
            .lines
            .iter()
            .any(|line| line.contains("КУПИТЬ laser") && line.contains("50")));
        assert!(frame
            .lines
            .iter()
            .any(|line| line.contains("ПРОДАТЬ laser") && line.contains("10")));
        assert!(
            frame
                .lines
                .iter()
                .any(|line| line.contains("Shift+ЛКМ") && line.contains("5")),
            "shift-buy must be visible, not a hidden gesture"
        );
    }

    #[test]
    fn market_is_text_only_under_dialogue_and_outside_the_facility() {
        let mut presentation = market_model();
        presentation.dialogue = model(DIALOGUE).dialogue;
        let with_dialogue = build_overlay(&presentation, [1280, 720], &atlas());
        assert!(!with_dialogue.regions.iter().any(|region| matches!(
            region.action,
            OverlayAction::BuyItem { .. } | OverlayAction::SellItem { .. }
        )));
        assert!(with_dialogue
            .lines
            .iter()
            .any(|line| line.starts_with("КУПИТЬ laser")));
        assert!(
            !with_dialogue
                .lines
                .iter()
                .any(|line| line.contains("Shift+ЛКМ")),
            "no accelerator hint when the market is not interactive"
        );

        presentation.screen = Screen::Space;
        presentation.dialogue = None;
        let in_space = build_overlay(&presentation, [1280, 720], &atlas());
        assert!(!in_space.regions.iter().any(|region| matches!(
            region.action,
            OverlayAction::BuyItem { .. } | OverlayAction::SellItem { .. }
        )));
    }

    #[test]
    fn hit_test_uses_the_visible_row_rectangle() {
        let frame = build_overlay(&model(DIALOGUE), [1280, 720], &atlas());
        let region = frame
            .regions
            .iter()
            .find(|region| matches!(region.action, OverlayAction::ChooseDialogue { .. }))
            .expect("clickable dialogue choice");
        let x = (region.rect[0] + region.rect[2]) * 0.5;
        let y = (region.rect[1] + region.rect[3]) * 0.5;
        assert_eq!(Some(&region.action), hit_test(&frame, x, y));
        assert_eq!(None, hit_test(&frame, x, region.rect[3] + 100.0));
        assert_eq!(None, hit_test(&frame, region.rect[2] + 100.0, y));
    }

    // --- подписи тел ---

    fn body(id: &str, x: f32, y: f32, radius: f32) -> PreparedBody {
        PreparedBody {
            id: id.to_string(),
            x,
            y,
            radius,
            kind: BodyKind::Planet,
            model_id: "test".to_string(),
            orbit_radius: None,
            orbit_parent_id: None,
            orbit_center: None,
        }
    }

    #[test]
    fn star_gets_no_label() {
        let camera = CameraView::default();
        let mut star = body("star", 0.0, 0.0, 40.0);
        star.kind = BodyKind::Star;
        let labels = build_body_labels(
            &[star, body("earth", 0.0, 200.0, 20.0)],
            &camera,
            [800, 600],
            &atlas(),
        );
        assert_eq!(vec!["earth"], labels.lines);
    }

    #[test]
    fn body_labels_follow_world_positions_and_stay_above_the_planet() {
        let camera = CameraView::default();
        let labels = build_body_labels(
            &[
                body("earth", 0.0, 0.0, 20.0),
                body("mars", 0.0, 200.0, 20.0),
            ],
            &camera,
            [800, 600],
            &atlas(),
        );

        assert_eq!(vec!["earth", "mars"], labels.lines);
        assert_eq!(0, labels.vertices.len() % 6, "two triangles per glyph");
        assert!(
            labels
                .vertices
                .iter()
                .all(|vertex| vertex.position[1] > 0.0),
            "подпись должна быть выше центра тела в clip-пространстве"
        );
        for vertex in &labels.vertices {
            for value in vertex.position {
                assert!((-1.0..=1.0).contains(&value), "clip {value} outside screen");
            }
        }

        // Второе тело выше в мире — подпись выше на экране.
        let earth_quads = text::layout(&atlas(), "earth", [0.0, 0.0], LABEL_SCALE).len();
        let mars_top = labels.vertices[earth_quads * 6].position[1];
        assert!(mars_top > labels.vertices[0].position[1]);
    }

    #[test]
    fn overlapping_body_labels_are_not_stacked() {
        let labels = build_body_labels(
            &[body("earth", 0.0, 0.0, 10.0), body("near", 0.0, 1.0, 10.0)],
            &CameraView::default(),
            [800, 600],
            &atlas(),
        );

        assert_eq!(vec!["earth"], labels.lines);
        assert_eq!(1, labels.solid.len() / 6, "одна подложка на подпись");
    }

    #[test]
    fn labels_far_outside_the_view_are_skipped() {
        let labels = build_body_labels(
            &[body("far", 100_000.0, 0.0, 10.0)],
            &CameraView::default(),
            [800, 600],
            &atlas(),
        );

        assert!(labels.lines.is_empty());
        assert!(labels.vertices.is_empty());
    }

    #[test]
    fn hud_is_appended_after_labels_and_keeps_its_regions() {
        let mut layer = build_body_labels(
            &[body("earth", 0.0, 0.0, 10.0)],
            &CameraView::default(),
            [1280, 720],
            &atlas(),
        );
        let hud = build_overlay(&model(DIALOGUE), [1280, 720], &atlas());
        let hud_lines = hud.lines.len();
        let hud_regions = hud.regions.len();
        assert!(hud_regions > 0, "dialogue and market must stay clickable");

        layer.append(hud);

        assert_eq!(1 + hud_lines, layer.lines.len());
        assert_eq!(hud_regions, layer.regions.len());
        assert_eq!("earth", layer.lines[0]);
        assert!(layer.lines[1].starts_with("ЭКРАН: "));
    }
}
