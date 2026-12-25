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
    BodyKind, CameraView, ContextMenuView, HoverTargetView, PreparedBody, PresentationModel,
    RacePhaseView, RichTextView, RpgPhaseView, Screen, SpaceScene, MAP_TO_WORLD,
};

use crate::b8::{palette, Fonts, Paint, RichRun, Role};
use crate::ui_kit::{draw_text_at, push_panel, push_quad, push_rect};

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

/// One textured UI quad. `texture` is the key supplied in [`OverlayImage`].
#[derive(Debug, Clone, PartialEq)]
pub struct OverlayImageQuad {
    pub texture: String,
    pub vertices: [OverlayVertex; 6],
}

/// RGBA8 image uploaded for UI-document image widgets.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OverlayImage {
    pub key: String,
    pub width: u32,
    pub height: u32,
    pub rgba: Vec<u8>,
}

impl OverlayImage {
    /// Byte length expected by the GPU upload.
    pub fn expected_len(&self) -> u64 {
        u64::from(self.width) * u64::from(self.height) * 4
    }
}

/// Готовый кадр оверлея.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct OverlayFrame {
    pub vertices: Vec<OverlayVertex>,
    /// Панели и полосы: рисуются до текста.
    pub solid: Vec<SolidVertex>,
    /// Textured image quads, grouped by image key during preparation.
    pub images: Vec<OverlayImageQuad>,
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
    ChooseDialogue {
        choice_id: String,
    },
    AcceptActivity {
        activity_id: String,
    },
    TurnInActivity {
        activity_id: String,
    },
    BuyItem {
        template_id: String,
    },
    SellItem {
        instance_id: String,
    },
    Refuel,
    ContextItem {
        index: usize,
    },
    EnterFacility {
        facility_id: String,
    },
    Takeoff,
    SelectSlot {
        slot_index: i32,
    },
    SelectMarketRow {
        index: usize,
    },
    MarketQuantity {
        delta: i32,
    },
    /// A click landed on the selection panel background: consume it so it does
    /// not fall through to 3D picking.
    SelectionPanel,
    /// Close the current 3D selection.
    CloseSelection,
    /// A modal UI-document window swallowed the pointer over its backdrop.
    ModalBackdrop,
    /// Generic UI-document action. The document owns the id/payload; the native
    /// window routes known ids and logs the rest.
    UiAction {
        id: String,
        payload: Option<String>,
    },
}

/// Text and optional screen marker for the 3D selection panel.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct SelectionView {
    pub title: String,
    pub lines: Vec<String>,
    /// Screen-space rectangle `[x0, y0, x1, y1]` in pixels; y grows down.
    pub marker: Option<[f32; 4]>,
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
        self.images.append(&mut later.images);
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

/// Подписи тел мельче HUD, иначе сцена превращается в список названий.
const LABEL_SCALE: f32 = 0.55;
/// Просвет между верхней точкой тела и нижним краем подписи, в мире.
const LABEL_GAP: f32 = 0.6;
const LABEL_COLOR: [f32; 4] = [0.82, 0.90, 1.0, 0.92];
/// Тёмная подложка: без неё подпись тонет в текстуре планеты.
const LABEL_BG: [f32; 4] = [0.01, 0.03, 0.02, 0.72];

// Палитра эталона B8 `city-command-center-v8.html` (TD-B8-UI-REFERENCE).
// Поверхность sRGB, шейдер пишет линейные значения: константы хранятся в линейном
// цвете, перевод из hex выполнен по формуле sRGB → linear.
// #5DA9E9 акцент, #8CC7F5 акцент светлый, #101923 панель, #142231 приподнятая,
// #EAF2F8 текст, #8C9CAE приглушённый, #E87878 опасность, линия #D5E8F5 альфа 0.13.
const B8_PANEL: [f32; 4] = [0.005, 0.010, 0.017, 0.92];
const B8_ACCENT: [f32; 4] = [0.109, 0.397, 0.815, 1.0];
const B8_ACCENT_STRONG: [f32; 4] = [0.262, 0.571, 0.913, 1.0];
const B8_INK: [f32; 4] = [0.823, 0.888, 0.939, 1.0];
const B8_MUTED: [f32; 4] = [0.262, 0.332, 0.423, 1.0];
const B8_LINE: [f32; 4] = [0.665, 0.807, 0.913, 0.13];
/// Затемнение под текстовой колонкой станции: городской фон яркий.
const SCRIM: [f32; 4] = [0.005, 0.010, 0.017, 0.55];

/// Build the model-scene selection panel and its optional screen marker.
///
/// This layer is independent of [`PresentationModel`]: `--model-scene` has no
/// game HUD, but a clicked imported draw still needs readable feedback and a
/// close affordance that wins over 3D picking.
pub fn build_selection_overlay(
    view: &SelectionView,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let mut frame = OverlayFrame::default();
    if let Some(marker) = view.marker {
        push_selection_marker(&mut frame, width, height, marker);
    }

    let panel_width = (width - MARGIN * 2.0).clamp(180.0, 360.0);
    let x0 = (width - MARGIN - panel_width).max(MARGIN);
    let x1 = (x0 + panel_width).min(width - MARGIN);
    let line_height = 20.0;
    let title = if view.title.trim().is_empty() {
        "Selection"
    } else {
        view.title.as_str()
    };
    let mut lines: Vec<String> = view
        .lines
        .iter()
        .filter(|line| !line.trim().is_empty())
        .cloned()
        .collect();
    let max_lines = (((height - 2.0 * MARGIN - 110.0) / line_height).floor() as usize).max(1);
    let dropped = lines.len().saturating_sub(max_lines);
    lines.truncate(max_lines);
    let panel_height = 54.0 + lines.len() as f32 * line_height + 48.0;
    let y0 = MARGIN;
    let y1 = (y0 + panel_height).min(height - MARGIN);
    if y1 - y0 < 80.0 {
        return frame;
    }

    push_panel(
        &mut frame,
        width,
        height,
        [x0, y0, x1, y1],
        B8_PANEL,
        B8_LINE,
    );
    let text_width = (x1 - x0 - 28.0).max(40.0);
    draw_text_at(
        &mut frame,
        atlas,
        &fit_text(atlas, title, text_width, 0.8),
        x0 + 14.0,
        y0 + 12.0,
        0.8,
        B8_INK,
        width,
        height,
    );
    for (index, line) in lines.iter().enumerate() {
        draw_text_at(
            &mut frame,
            atlas,
            &fit_text(atlas, line, text_width, 0.6),
            x0 + 14.0,
            y0 + 42.0 + index as f32 * line_height,
            0.6,
            B8_MUTED,
            width,
            height,
        );
    }
    if dropped > 0 {
        draw_text_at(
            &mut frame,
            atlas,
            &format!("+{dropped} more"),
            x0 + 14.0,
            y0 + 42.0 + lines.len() as f32 * line_height,
            0.55,
            B8_MUTED,
            width,
            height,
        );
        frame.truncated = true;
    }

    let close = [x0 + 12.0, y1 - 30.0, x1 - 12.0, y1 - 8.0];
    frame.regions.push(HitRegion {
        rect: close,
        action: OverlayAction::CloseSelection,
    });
    // Background region is added after the close row: `hit_test` keeps the
    // first match, so the close row wins inside its rectangle.
    frame.regions.push(HitRegion {
        rect: [x0, y0, x1, y1],
        action: OverlayAction::SelectionPanel,
    });
    draw_text_at(
        &mut frame,
        atlas,
        "Close",
        close[0] + 4.0,
        close[1] + 3.0,
        0.6,
        B8_ACCENT_STRONG,
        width,
        height,
    );
    frame
}

fn push_selection_marker(frame: &mut OverlayFrame, width: f32, height: f32, marker: [f32; 4]) {
    let [x0, y0, x1, y1] = marker;
    let length = 14.0f32
        .min((x1 - x0).abs() * 0.45)
        .min((y1 - y0).abs() * 0.45);
    if length <= 0.0 || !marker.iter().all(|value| value.is_finite()) {
        return;
    }
    let thickness = 2.0;
    for rect in [
        [x0, y0, x0 + length, y0 + thickness],
        [x0, y0, x0 + thickness, y0 + length],
        [x1 - length, y0, x1, y0 + thickness],
        [x1 - thickness, y0, x1, y0 + length],
        [x0, y1 - thickness, x0 + length, y1],
        [x0, y1 - length, x0 + thickness, y1],
        [x1 - length, y1 - thickness, x1, y1],
        [x1 - thickness, y1 - length, x1, y1],
    ] {
        push_rect(frame, width, height, rect, B8_ACCENT_STRONG);
    }
}

fn fit_text(atlas: &GlyphAtlas, text: &str, max_width: f32, scale: f32) -> String {
    if atlas.measure(text) * scale <= max_width {
        return text.to_string();
    }
    let mut fitted = String::new();
    for character in text.chars() {
        let mut candidate = fitted.clone();
        candidate.push(character);
        candidate.push_str("..");
        if atlas.measure(&candidate) * scale > max_width {
            break;
        }
        fitted.push(character);
    }
    fitted.push_str("..");
    fitted
}

/// Построить оверлей для кадра.
pub fn build_overlay(
    model: &PresentationModel,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
    if model.market_screen_open {
        return build_market_screen(model, size, atlas);
    }
    if model.ship_screen_open {
        return build_ship_screen(model, size, atlas);
    }
    if model.rpg_hud.is_some() {
        return build_rpg_hud(model, size, atlas);
    }
    if model.iron_yard_hud.is_some() {
        return build_iron_yard_hud(model, size, atlas);
    }
    if model.screen == Screen::Space {
        if model.race_hud.is_some() {
            return build_race_hud(model, size, atlas);
        }
        return build_space_hud(model, size, atlas);
    }
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let fonts = Fonts::new(atlas);
    let max_width = (width - MARGIN * 2.0).max(fonts.measure(Role::Body, "ЖЖЖЖ"));
    let mut frame = OverlayFrame::default();
    if model.screen == Screen::Facility {
        // Плавная тень слева: городской фон яркий, резкая граница выглядит
        // как дефект. Полосы с убывающей альфой дешевле отдельного шейдера.
        const STRIPS: u32 = 24;
        let band = (width * 0.55).min(width);
        for strip in 0..STRIPS {
            let x0 = band * strip as f32 / STRIPS as f32;
            let x1 = band * (strip + 1) as f32 / STRIPS as f32;
            let fade = 1.0 - strip as f32 / (STRIPS - 1) as f32;
            let alpha = SCRIM[3] * fade.powf(1.6);
            push_rect(
                &mut frame,
                width,
                height,
                [x0, 0.0, x1, height],
                [SCRIM[0], SCRIM[1], SCRIM[2], alpha],
            );
        }
    }
    // B8-каркас: левая панель под текстом, верхняя полоса и список станций
    // рисуются отдельно, чтобы текст оставался прежним и кликабельным.
    let panel_top = 62.0;
    let panel_bottom = (height - 70.0).max(panel_top + 40.0);
    push_panel(
        &mut frame,
        width,
        height,
        [MARGIN, panel_top, 700.0, panel_bottom],
        B8_PANEL,
        B8_LINE,
    );
    let mut painter = Painter {
        fonts,
        width,
        height,
        max_width: max_width.min(660.0),
        x: MARGIN + 12.0,
        y: panel_top + 12.0,
        frame,
    };

    painter.heading(&format!("ЭКРАН: {}", screen_label(model.screen)));
    let system = if model.system_id.is_empty() {
        "—"
    } else {
        model.system_id.as_str()
    };
    painter.line(&format!("СИСТЕМА: {system}"), palette::MUTED);
    if let Some(target) = &model.pending_landing {
        painter.line(&format!("ПОСАДКА: {target}"), palette::DANGER);
    }
    if let Some(credits) = model.credits {
        painter.line(&format!("КРЕДИТЫ: {credits}"), palette::MUTED);
    } else {
        painter.line("КРЕДИТЫ: —", palette::MUTED);
    }
    if let Some(cargo) = model.cargo {
        painter.line(
            &format!("ТРЮМ: {}/{}", cargo.used, cargo.capacity),
            palette::MUTED,
        );
    }
    if let Some(name) = &model.player_name {
        painter.line(&format!("ПИЛОТ: {name}"), palette::MUTED);
    }
    match &model.ship {
        Some(ship) => {
            let hull_color = if ship.max_hull_hp > 0
                && i64::from(ship.hull_hp) * 4 <= i64::from(ship.max_hull_hp)
            {
                palette::DANGER
            } else {
                palette::INK
            };
            painter.line(
                &format!("КОРПУС: {}/{}", ship.hull_hp, ship.max_hull_hp),
                hull_color,
            );
            let shield_color = if ship.shield_reduction_percent > 0 {
                palette::ACCENT_STRONG
            } else {
                palette::FAINT
            };
            painter.line(
                &format!("ЩИТ: {}%", ship.shield_reduction_percent),
                shield_color,
            );
        }
        None => {
            // Игрока нет в снапшоте — не подставляем чужие числа.
            painter.line("КОРПУС: —", palette::FAINT);
            painter.line("ЩИТ: —", palette::FAINT);
        }
    }
    if let Some(combat) = &model.combat {
        painter.line(
            &format!(
                "ХОД: {} • ТИКОВ: {}/{}",
                combat.turn_number, combat.tick_remaining, combat.ticks_total
            ),
            palette::DANGER,
        );
        match &combat.target_id {
            Some(target) => painter.line(&format!("ЦЕЛЬ: {target}"), palette::INK),
            None => painter.line("ЦЕЛЬ: —", palette::MUTED),
        }
    }
    // Оружие — только в космосе: на станции экран занят диалогом и рынком.
    if model.screen == Screen::Space && model.ship.is_some() {
        if model.weapons.is_empty() {
            painter.line("ОРУЖИЕ: —", palette::FAINT);
        } else {
            painter.section("ОРУЖИЕ");
            for weapon in &model.weapons {
                let target = weapon.target_id.as_deref().unwrap_or("—");
                let color = if weapon.target_id.is_some() {
                    palette::INK
                } else {
                    palette::MUTED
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
        let title = rich_prefixed("ДИАЛОГ: ", &dialogue.rich_title);
        painter.push_rich_text(Role::Heading, &title, palette::INK, None);
        let separator = RichTextView::plain(": ");
        let speech = rich_concat(&[&dialogue.rich_speaker, &separator, &dialogue.rich_body]);
        painter.push_rich_text(Role::Body, &speech, palette::INK, None);
        for (index, choice) in dialogue.choices.iter().enumerate() {
            let color = if choice.enabled {
                palette::INK
            } else {
                palette::FAINT
            };
            let text = rich_prefixed(&format!("{}. ", index + 1), &choice.rich_text);
            if choice.enabled {
                painter.push_rich_text(
                    Role::Body,
                    &text,
                    color,
                    Some(OverlayAction::ChooseDialogue {
                        choice_id: choice.id.clone(),
                    }),
                );
            } else {
                painter.push_rich_text(Role::Body, &text, color, None);
            }
        }
        if dialogue.terminal {
            painter.hint("ЗАВЕРШЕНИЕ ДИАЛОГА", palette::MUTED);
        }
    }

    if model.empty_activities() {
        painter.line("АКТИВНОСТЕЙ НЕТ", palette::DANGER);
    } else {
        for activity in &model.activities {
            let color = if activity.ready_to_turn_in {
                palette::DANGER
            } else {
                palette::INK
            };
            let suffix = RichTextView::plain(&format!(" — {}", activity_label(activity.status)));
            let text = rich_concat(&[&activity.rich_title, &suffix]);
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
            painter.push_rich_text(Role::Body, &text, color, action);
        }
    }

    if let Some(fuel) = &model.fuel {
        let refuel_active = model.screen == Screen::Facility && model.dialogue.is_none();
        if refuel_active && fuel.can_refuel {
            let affordable = model
                .credits
                .is_none_or(|credits| fuel.refuel_cost <= credits);
            let text = format!(
                "ЗАПРАВИТЬСЯ — {} кр (бак {}/{})",
                fuel.refuel_cost, fuel.amount, fuel.capacity
            );
            if affordable {
                painter.interactive_line(&text, palette::INK, OverlayAction::Refuel);
            } else {
                painter.line(&text, palette::FAINT);
            }
        }
    }

    if let Some(market) = &model.market {
        painter.hint(
            &format!("РЫНОК: {} предложений", market.offers.len()),
            palette::MUTED,
        );
        if market.offers.is_empty() {
            painter.line("ПРЕДЛОЖЕНИЙ НЕТ", palette::DANGER);
        }
        // Рынок интерактивен только на станции и когда его не перекрывает
        // диалог. Подсказка обязательна: Shift-покупка не должна быть
        // скрытым жестом.
        let market_active = model.screen == Screen::Facility && model.dialogue.is_none();
        if market_active && !market.offers.is_empty() {
            painter.hint("Shift+ЛКМ по покупке — до 5 шт.", palette::MUTED);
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
                    palette::INK,
                    OverlayAction::BuyItem {
                        template_id: offer.template_id.clone(),
                    },
                );
            } else {
                painter.line(&buy_text, palette::FAINT);
            }

            if let Some(instance_id) = offer.sellable_instance_ids.first() {
                let sell_text = format!("ПРОДАТЬ {} — {} кр", offer.template_id, offer.sell_price);
                if market_active {
                    painter.interactive_line(
                        &sell_text,
                        palette::INK,
                        OverlayAction::SellItem {
                            instance_id: instance_id.clone(),
                        },
                    );
                } else {
                    painter.line(&sell_text, palette::FAINT);
                }
            }
        }
    }

    if matches!(model.screen, Screen::Facility | Screen::Planet) {
        draw_dock(&mut painter, model, width, height);
    }
    draw_b8_top_bar(&mut painter.frame, model, atlas, width, height);
    if !model.facilities.is_empty() {
        draw_facility_list(&mut painter.frame, model, atlas, width, height);
    }

    painter.frame
}

/// Строка ресурсов B8: кредиты, трюм и ход.
fn resource_line(model: &PresentationModel) -> String {
    let credits = model
        .credits
        .map(|credits| credits.to_string())
        .unwrap_or_else(|| "—".to_string());
    let turn = model
        .combat
        .as_ref()
        .map(|combat| combat.turn_number.to_string())
        .unwrap_or_else(|| "—".to_string());
    let cargo = model
        .cargo
        .map(|cargo| format!("ТРЮМ {}/{}", cargo.used, cargo.capacity))
        .unwrap_or_else(|| "ТРЮМ —".to_string());
    format!("₡ {credits}  ·  {cargo}  ·  ХОД {turn}")
}

/// Верхняя полоса B8 для экранов без космического кокпита.
fn draw_b8_top_bar(
    frame: &mut OverlayFrame,
    model: &PresentationModel,
    atlas: &GlyphAtlas,
    width: f32,
    height: f32,
) {
    const TOP_H: f32 = 52.0;
    let fonts = Fonts::new(atlas);
    let mut ui = Paint::on_frame(&fonts, width, height, std::mem::take(frame));
    let margin = 18.0;
    let system = if model.system_id.is_empty() {
        "—".to_string()
    } else {
        model.system_id.to_uppercase()
    };
    ui.rect([0.0, 0.0, width, TOP_H], palette::PANEL);
    ui.hairline(0.0, TOP_H - 1.0, width, palette::LINE);
    ui.text(
        Role::Eyebrow,
        &format!("СИСТЕМА {system}"),
        margin,
        10.0,
        palette::MUTED,
    );
    ui.text(
        Role::Small,
        screen_label(model.screen),
        margin,
        25.0,
        palette::INK,
    );
    let resources = resource_line(model);
    ui.text_right(Role::Small, &resources, width - margin, 20.0, palette::INK);
    *frame = ui.frame;
}

/// Правая панель станций: список вкладок с кликом.
fn draw_facility_list(
    frame: &mut OverlayFrame,
    model: &PresentationModel,
    atlas: &GlyphAtlas,
    width: f32,
    height: f32,
) {
    let x0 = width - 320.0;
    let x1 = width - MARGIN;
    let y0 = 62.0;
    let y1 = (height - 70.0).max(y0 + 60.0);
    push_panel(frame, width, height, [x0, y0, x1, y1], B8_PANEL, B8_LINE);
    draw_text_at(
        frame,
        atlas,
        "СТАНЦИИ",
        x0 + 12.0,
        y0 + 10.0,
        0.4,
        B8_MUTED,
        width,
        height,
    );
    let mut row_y = y0 + 34.0;
    for (index, facility) in model.facilities.iter().enumerate() {
        let active = model.current_facility_id.as_deref() == Some(facility.id.as_str());
        let color = if active { B8_ACCENT } else { B8_INK };
        draw_text_at(
            frame,
            atlas,
            &format!("{}. {}", index + 1, facility.name),
            x0 + 12.0,
            row_y,
            0.42,
            color,
            width,
            height,
        );
        draw_text_at(
            frame,
            atlas,
            &facility.kind.to_lowercase(),
            x0 + 12.0,
            row_y + 16.0,
            0.32,
            B8_MUTED,
            width,
            height,
        );
        frame.regions.insert(
            0,
            HitRegion {
                rect: [x0, row_y - 4.0, x1, row_y + 30.0],
                action: OverlayAction::EnterFacility {
                    facility_id: facility.id.clone(),
                },
            },
        );
        row_y += 38.0;
    }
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
    build_body_labels_in_space(bodies, camera, None, size, atlas)
}

/// Body labels for a camera-relative space scene.
///
/// `None` keeps the legacy [`CameraView`] projection and `MAP_TO_WORLD`
/// label height; `Some(scene)` subtracts the render origin in `f64` and uses
/// the active metres-per-map-unit scale.
pub fn build_body_labels_in_space(
    bodies: &[PreparedBody],
    camera: &CameraView,
    space: Option<&SpaceScene>,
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
        let label_height = match space {
            Some(scene) => {
                body.radius * scene.world_units_per_map_unit() as f32
                    + LABEL_GAP * scene.scale_from_legacy() as f32
            }
            None => body.radius * MAP_TO_WORLD + LABEL_GAP,
        };
        let projected = match space {
            Some(scene) => {
                scene.project_map_point_world(camera, body.x, body.y, label_height, width, height)
            }
            None => camera.project_map_point(body.x, body.y, label_height, width, height),
        };
        let Some((screen_x, screen_y)) = projected else {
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

/// Предупреждение мерцает: прозрачность от 55% до 100% по фазе пульса.
fn pulse_alpha(color: [f32; 4], pulse: f32) -> [f32; 4] {
    [
        color[0],
        color[1],
        color[2],
        color[3] * (0.55 + 0.45 * pulse),
    ]
}

fn hull_color(ship: &oncraft_client_core::ShipStatusView) -> [f32; 4] {
    if ship.max_hull_hp > 0 && i64::from(ship.hull_hp) * 4 <= i64::from(ship.max_hull_hp) {
        palette::DANGER
    } else {
        palette::ACCENT
    }
}

fn shield_color(ship: &oncraft_client_core::ShipStatusView) -> [f32; 4] {
    if ship.shield_reduction_percent > 0 {
        palette::ACCENT_STRONG
    } else {
        palette::MUTED
    }
}

/// First-person RPG HUD over the scene: vitals, compass strip with the
/// objective marker, quest tracker, interaction prompt, event banner and
/// phase states. Every value comes from `rpgHud`; there are no mock numbers.
pub fn build_rpg_hud(
    model: &PresentationModel,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
    const HEALTH: [f32; 4] = [0.86, 0.30, 0.28, 1.0];
    const MAGICKA: [f32; 4] = [0.25, 0.62, 0.96, 1.0];
    const STAMINA: [f32; 4] = [0.38, 0.78, 0.42, 1.0];
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let margin = 18.0;
    let fonts = Fonts::new(atlas);
    let mut ui = Paint::new(&fonts, width, height);
    let Some(hud) = model.rpg_hud.as_ref() else {
        return ui.frame;
    };

    // Crosshair: small 4-dir reticle in the middle of the screen.
    let cx = width * 0.5;
    let cy = height * 0.5;
    let reticle = [0.92, 0.95, 0.97, 0.72];
    ui.rect([cx - 7.0, cy - 0.75, cx - 2.0, cy + 0.75], reticle);
    ui.rect([cx + 2.0, cy - 0.75, cx + 7.0, cy + 0.75], reticle);
    ui.rect([cx - 0.75, cy - 7.0, cx + 0.75, cy - 2.0], reticle);
    ui.rect([cx - 0.75, cy + 2.0, cx + 0.75, cy + 7.0], reticle);

    // Top-left: current location and phase.
    let location = if hud.location_name.is_empty() {
        "—"
    } else {
        hud.location_name.as_str()
    };
    let loc_w = (fonts.measure(Role::Heading, location) + 28.0).clamp(170.0, 320.0);
    let loc = [margin, margin, margin + loc_w, margin + 58.0];
    ui.cut_panel(loc, palette::PANEL, palette::LINE);
    ui.text(
        Role::Eyebrow,
        "ЛОКАЦИЯ",
        loc[0] + 12.0,
        loc[1] + 12.0,
        palette::MUTED,
    );
    let phase_label = match hud.phase {
        RpgPhaseView::Exploring => "ИССЛЕДОВАНИЕ",
        RpgPhaseView::Combat => "БОЙ",
        RpgPhaseView::Complete => "ЗАВЕРШЕНО",
        RpgPhaseView::Defeated => "ПОРАЖЕНИЕ",
    };
    let phase_color = match hud.phase {
        RpgPhaseView::Combat | RpgPhaseView::Defeated => palette::DANGER,
        RpgPhaseView::Complete => palette::RICH_REPUTATION,
        RpgPhaseView::Exploring => palette::ACCENT,
    };
    ui.text_right(
        Role::Eyebrow,
        phase_label,
        loc[2] - 12.0,
        loc[1] + 12.0,
        phase_color,
    );
    let location_fit = ui.fit(Role::Heading, location, loc_w - 24.0);
    ui.text(
        Role::Heading,
        &location_fit,
        loc[0] + 12.0,
        loc[1] + 30.0,
        palette::INK,
    );

    // Top-center: compass strip. Heading 0 = +Z, clockwise; the objective
    // bearing is relative to facing with 0 ahead.
    let compass_w = 420.0_f32.min(width - margin * 2.0 - 2.0);
    let half = compass_w * 0.5;
    let compass = [cx - half, margin, cx + half, margin + 54.0];
    ui.cut_panel(compass, palette::PANEL, palette::ACCENT);
    let inner = half - 14.0;
    ui.rect(
        [cx - 0.75, compass[1] + 6.0, cx + 0.75, compass[3] - 6.0],
        palette::ACCENT_STRONG,
    );
    let normalized_heading = hud.compass_heading.rem_euclid(360.0);
    for step in 0..8 {
        let tick_heading = step as f64 * 45.0;
        let delta = ((tick_heading - normalized_heading + 540.0).rem_euclid(360.0)) - 180.0;
        if delta.abs() > 90.0 {
            continue;
        }
        let x = cx + (delta / 90.0) as f32 * inner;
        let cardinal = match step {
            0 => Some("N"),
            2 => Some("E"),
            4 => Some("S"),
            6 => Some("W"),
            _ => None,
        };
        if let Some(label) = cardinal {
            ui.text_center(Role::Small, label, x, compass[1] + 14.0, palette::INK);
        } else {
            ui.rect(
                [x - 0.5, compass[1] + 18.0, x + 0.5, compass[1] + 28.0],
                palette::MUTED,
            );
        }
    }
    let bearing = hud.objective_bearing.clamp(-180.0, 180.0);
    let marker_x = cx + (bearing / 90.0).clamp(-1.0, 1.0) as f32 * inner;
    let marker = [0.98, 0.82, 0.36, 1.0];
    ui.rect(
        [
            marker_x - 2.0,
            compass[1] + 4.0,
            marker_x + 2.0,
            compass[1] + 34.0,
        ],
        marker,
    );
    ui.text_center(
        Role::Eyebrow,
        &format!("{:.0} М", hud.objective_distance.max(0.0)),
        marker_x.clamp(compass[0] + 28.0, compass[2] - 28.0),
        compass[1] + 36.0,
        marker,
    );

    // Top-right: quest tracker.
    let quest_w = 300.0_f32.min(width - margin * 2.0 - 2.0);
    let quest = [
        width - margin - quest_w,
        margin,
        width - margin,
        margin + 92.0,
    ];
    ui.cut_panel(quest, palette::PANEL, palette::LINE);
    ui.text(
        Role::Eyebrow,
        &format!(
            "ЗАДАНИЕ {} / {}",
            hud.quest_step.max(1),
            hud.quest_step_count.max(1)
        ),
        quest[0] + 12.0,
        quest[1] + 10.0,
        palette::ACCENT_STRONG,
    );
    let title = if hud.quest_title.is_empty() {
        "—".to_string()
    } else {
        ui.fit(Role::Body, &hud.quest_title, quest_w - 24.0)
    };
    ui.text(
        Role::Body,
        &title,
        quest[0] + 12.0,
        quest[1] + 30.0,
        palette::INK,
    );
    ui.hairline(
        quest[0] + 12.0,
        quest[1] + 52.0,
        quest_w - 24.0,
        palette::LINE,
    );
    let objective = if hud.quest_objective.is_empty() {
        "—".to_string()
    } else {
        ui.fit(Role::Small, &hud.quest_objective, quest_w - 24.0)
    };
    ui.text(
        Role::Small,
        &objective,
        quest[0] + 12.0,
        quest[1] + 60.0,
        palette::SOFT,
    );
    let progress = if hud.quest_step_count > 1 {
        (hud.quest_step.clamp(0, hud.quest_step_count) as f32) / hud.quest_step_count as f32
    } else {
        0.0
    };
    ui.bar(
        quest[0] + 12.0,
        quest[3] - 8.0,
        quest_w - 24.0,
        2.0,
        progress,
        palette::ACCENT,
    );

    // Bottom-left: vitals with numeric readouts.
    let vit_w = 276.0;
    let vit_h = 108.0;
    let vitals = [
        margin,
        height - margin - vit_h,
        margin + vit_w,
        height - margin,
    ];
    ui.cut_panel(vitals, palette::PANEL, palette::LINE);
    let rows = [
        ("ЗДОРОВЬЕ", hud.health, hud.max_health, HEALTH),
        ("МАГИЯ", hud.magicka, hud.max_magicka, MAGICKA),
        ("ВЫНОСЛИВОСТЬ", hud.stamina, hud.max_stamina, STAMINA),
    ];
    for (index, (label, value, maximum, color)) in rows.iter().enumerate() {
        let top = vitals[1] + 8.0 + index as f32 * 32.0;
        ui.text(Role::Eyebrow, label, vitals[0] + 12.0, top, palette::MUTED);
        ui.text_right(
            Role::Small,
            &format!("{}/{}", (*value).max(0), (*maximum).max(1)),
            vitals[2] - 12.0,
            top,
            palette::INK,
        );
        let fraction = if *maximum > 0 {
            *value as f32 / *maximum as f32
        } else {
            0.0
        };
        ui.bar(
            vitals[0] + 12.0,
            top + 18.0,
            vit_w - 24.0,
            6.0,
            fraction,
            *color,
        );
    }

    // Center-bottom: interaction prompt.
    if let Some(prompt) = hud.interaction_prompt.as_deref() {
        if !prompt.is_empty() {
            let prompt_line = format!("[E] {prompt}");
            let prompt_w = (fonts.measure(Role::Body, &prompt_line) + 40.0).clamp(220.0, 560.0);
            let rect = [
                cx - prompt_w * 0.5,
                height - margin - 150.0,
                cx + prompt_w * 0.5,
                height - margin - 114.0,
            ];
            ui.cut_panel(rect, palette::PANEL_RAISED, palette::ACCENT);
            let fitted = ui.fit(Role::Body, &prompt_line, prompt_w - 28.0);
            ui.text_center(Role::Body, &fitted, cx, rect[1] + 11.0, palette::INK);
        }
    }

    // Top-center under compass: timed event banner.
    if hud.banner_ticks_remaining > 0 {
        if let Some(title) = hud.banner_title.as_deref() {
            if !title.is_empty() {
                let banner_w = 440.0_f32.min(width - margin * 2.0 - 2.0);
                let (top, bottom) = if hud
                    .banner_subtitle
                    .as_deref()
                    .is_some_and(|s| !s.is_empty())
                {
                    (compass[3] + 16.0, compass[3] + 94.0)
                } else {
                    (compass[3] + 16.0, compass[3] + 66.0)
                };
                let banner = [cx - banner_w * 0.5, top, cx + banner_w * 0.5, bottom];
                ui.cut_panel(banner, palette::PANEL, marker);
                let fitted_title = ui.fit(Role::Heading, title, banner_w - 32.0);
                ui.text_center(
                    Role::Heading,
                    &fitted_title,
                    cx,
                    banner[1] + 14.0,
                    palette::INK,
                );
                if let Some(subtitle) = hud.banner_subtitle.as_deref() {
                    if !subtitle.is_empty() {
                        let fitted = ui.fit(Role::Small, subtitle, banner_w - 32.0);
                        ui.text_center(Role::Small, &fitted, cx, banner[1] + 44.0, palette::SOFT);
                    }
                }
            }
        }
    }

    // Completion / defeat overlay banner.
    match hud.phase {
        RpgPhaseView::Complete => {
            let rect = [cx - 180.0, height * 0.30, cx + 180.0, height * 0.30 + 74.0];
            ui.cut_panel(rect, palette::PANEL, palette::RICH_REPUTATION);
            ui.text_center(
                Role::Display,
                "АЛЬДЕРВОТЧ",
                cx,
                rect[1] + 10.0,
                palette::INK,
            );
            ui.text_center(
                Role::Small,
                "Город за стенами достигнут",
                cx,
                rect[1] + 48.0,
                palette::SOFT,
            );
        }
        RpgPhaseView::Defeated => {
            let rect = [cx - 180.0, height * 0.30, cx + 180.0, height * 0.30 + 74.0];
            ui.cut_panel(rect, palette::PANEL, palette::DANGER);
            ui.text_center(
                Role::Display,
                "ПОРАЖЕНИЕ",
                cx,
                rect[1] + 10.0,
                palette::DANGER,
            );
            ui.text_center(
                Role::Small,
                "Нажмите R, чтобы начать заново",
                cx,
                rect[1] + 48.0,
                palette::SOFT,
            );
        }
        RpgPhaseView::Exploring | RpgPhaseView::Combat => {}
    }

    ui.frame
}

/// Компактный гоночный HUD поверх сцены: круг и позиция, чекпоинт, времена
/// кругов, спидометр и баннер обратного отсчёта/финиша. Все значения — из
/// `raceHud` снапшота, без космических панелей и макетных чисел.
pub fn build_race_hud(
    model: &PresentationModel,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let margin = 18.0;
    let fonts = Fonts::new(atlas);
    let mut ui = Paint::new(&fonts, width, height);
    let Some(hud) = model.race_hud.as_ref() else {
        return ui.frame;
    };

    // Верхний левый блок: круг, позиция, следующий чекпоинт.
    let info_w = 252.0;
    let info_h = 84.0;
    let info = [margin, margin, margin + info_w, margin + info_h];
    ui.panel(info, palette::PANEL);
    let lap_count = hud.lap_count.max(1);
    let current_lap = if hud.player_finished || hud.phase == RacePhaseView::Finished {
        lap_count
    } else {
        (hud.laps_completed + 1).clamp(1, lap_count)
    };
    ui.text(
        Role::Eyebrow,
        "КРУГ",
        info[0] + 12.0,
        info[1] + 10.0,
        palette::MUTED,
    );
    ui.text_right(
        Role::Body,
        &format!("{current_lap}/{lap_count}"),
        info[2] - 12.0,
        info[1] + 8.0,
        palette::INK,
    );
    ui.text(
        Role::Eyebrow,
        "ПОЗИЦИЯ",
        info[0] + 12.0,
        info[1] + 34.0,
        palette::MUTED,
    );
    ui.text_right(
        Role::Body,
        &format!("{}/{}", hud.position.max(1), hud.total_cars.max(1)),
        info[2] - 12.0,
        info[1] + 32.0,
        palette::ACCENT_STRONG,
    );
    ui.text(
        Role::Eyebrow,
        "ЧЕКПОИНТ",
        info[0] + 12.0,
        info[1] + 58.0,
        palette::MUTED,
    );
    let checkpoint = hud.next_checkpoint_id.as_deref().unwrap_or("—");
    let checkpoint = ui.fit(Role::Small, checkpoint, info_w - 96.0);
    ui.text_right(
        Role::Small,
        &checkpoint,
        info[2] - 12.0,
        info[1] + 58.0,
        palette::INK,
    );

    // Верхний правый блок: времена кругов.
    let time_w = 236.0;
    let time_h = 66.0;
    let times = [
        width - margin - time_w,
        margin,
        width - margin,
        margin + time_h,
    ];
    ui.panel(times, palette::PANEL);
    ui.text(
        Role::Eyebrow,
        "ЛУЧШИЙ КРУГ",
        times[0] + 12.0,
        times[1] + 10.0,
        palette::MUTED,
    );
    ui.text_right(
        Role::Body,
        &format_lap_ticks(hud.best_lap_ticks),
        times[2] - 12.0,
        times[1] + 8.0,
        palette::INK,
    );
    ui.text(
        Role::Eyebrow,
        "ПОСЛЕДНИЙ КРУГ",
        times[0] + 12.0,
        times[1] + 36.0,
        palette::MUTED,
    );
    ui.text_right(
        Role::Body,
        &format_lap_ticks(hud.last_lap_ticks),
        times[2] - 12.0,
        times[1] + 34.0,
        palette::INK,
    );

    // Нижний правый блок: спидометр.
    let speed_w = 196.0;
    let speed_h = 94.0;
    let speed = [
        width - margin - speed_w,
        height - margin - speed_h,
        width - margin,
        height - margin,
    ];
    ui.cut_panel(speed, palette::PANEL_RAISED, palette::LINE);
    ui.text(
        Role::Eyebrow,
        "СКОРОСТЬ",
        speed[0] + 14.0,
        speed[1] + 10.0,
        palette::MUTED,
    );
    ui.text(
        Role::Display,
        &format!("{:.0}", hud.speed_kmh()),
        speed[0] + 14.0,
        speed[1] + 30.0,
        palette::INK,
    );
    ui.text_right(
        Role::Small,
        "КМ/Ч",
        speed[2] - 14.0,
        speed[1] + 58.0,
        palette::ACCENT,
    );

    // Центральный баннер: обратный отсчёт или финиш.
    let center_x = width * 0.5;
    if hud.phase == RacePhaseView::Countdown {
        let seconds = ((hud.countdown_remaining_ticks + 59) / 60).max(0);
        let banner = [center_x - 90.0, 120.0, center_x + 90.0, 220.0];
        ui.cut_panel(banner, palette::PANEL, palette::ACCENT);
        ui.text_center(
            Role::Eyebrow,
            "СТАРТ ЧЕРЕЗ",
            center_x,
            banner[1] + 18.0,
            palette::MUTED,
        );
        ui.text_center(
            Role::Display,
            &seconds.to_string(),
            center_x,
            banner[1] + 48.0,
            palette::ACCENT_STRONG,
        );
    } else if hud.player_finished || hud.phase == RacePhaseView::Finished {
        let banner = [center_x - 130.0, 132.0, center_x + 130.0, 196.0];
        ui.cut_panel(banner, palette::PANEL, palette::ACCENT);
        ui.text_center(
            Role::Display,
            "ФИНИШ",
            center_x,
            banner[1] + 24.0,
            palette::ACCENT_STRONG,
        );
    }

    ui.frame
}

/// Время круга в секундах (тики 60 Гц) с тремя знаками, `—` без результата.
fn format_lap_ticks(ticks: Option<i64>) -> String {
    match ticks {
        Some(ticks) => format!("{:.3}", ticks as f64 / 60.0),
        None => "—".to_string(),
    }
}

/// Short labels for the 19 tuning categories (`IronYardData.cat` order).
const IRON_YARD_CATEGORIES: [&str; 19] = [
    "Эмаль",
    "Бампер П",
    "Бампер З",
    "Фары",
    "Фонари",
    "Решётка",
    "Капот",
    "Антикрыло",
    "Диски",
    "Крыша",
    "Пороги",
    "Выхлоп",
    "Тонировка",
    "Крыша цв.",
    "Капот цв.",
    "Подвеска",
    "Коробка",
    "Нитро",
    "Шины",
];

/// HSL (`h` in degrees `0..360`, `s`/`l` in `0..1`) to `#rrggbb` hex.
fn hsl_to_hex(h: f32, s: f32, l: f32) -> String {
    let h = ((h % 360.0) + 360.0) % 360.0;
    let c = (1.0 - (2.0 * l - 1.0).abs()) * s;
    let hp = h / 60.0;
    let x = c * (1.0 - (hp.rem_euclid(2.0) - 1.0).abs());
    let (r1, g1, b1) = if hp < 1.0 {
        (c, x, 0.0)
    } else if hp < 2.0 {
        (x, c, 0.0)
    } else if hp < 3.0 {
        (0.0, c, x)
    } else if hp < 4.0 {
        (0.0, x, c)
    } else if hp < 5.0 {
        (x, 0.0, c)
    } else {
        (c, 0.0, x)
    };
    let m = l - c * 0.5;
    let to_u8 = |v: f32| -> u32 { ((v + m) * 255.0).round().clamp(0.0, 255.0) as u32 };
    format!("#{:02x}{:02x}{:02x}", to_u8(r1), to_u8(g1), to_u8(b1))
}

/// 24 deterministic paint shades: 12 hues x (bright, deep) rows.
fn paint_swatch_palette() -> Vec<String> {
    let mut out = Vec::with_capacity(24);
    for (l, s) in [(0.52_f32, 0.74_f32), (0.30_f32, 0.68_f32)] {
        for i in 0..12 {
            out.push(hsl_to_hex((i as f32) * 30.0, s, l));
        }
    }
    out
}

fn iy_swatch(
    ui: &mut Paint,
    size: [u32; 2],
    rect: [f32; 4],
    hex: &str,
    chosen: bool,
    action: &str,
) {
    if rect[2] <= rect[0] || rect[3] <= rect[1] {
        return;
    }
    if chosen {
        push_rect(
            &mut ui.frame,
            size[0] as f32,
            size[1] as f32,
            rect,
            palette::ACCENT_STRONG,
        );
        push_rect(
            &mut ui.frame,
            size[0] as f32,
            size[1] as f32,
            [rect[0] + 2.0, rect[1] + 2.0, rect[2] - 2.0, rect[3] - 2.0],
            hex_overlay_color(hex).unwrap_or([0.5, 0.5, 0.5, 1.0]),
        );
    } else if let Some(color) = hex_overlay_color(hex) {
        push_rect(&mut ui.frame, size[0] as f32, size[1] as f32, rect, color);
    }
    ui.frame.regions.push(HitRegion {
        rect,
        action: iy_action(action),
    });
}

fn iy_action(payload: &str) -> OverlayAction {
    OverlayAction::UiAction {
        id: "iron_yard".to_string(),
        payload: Some(payload.to_string()),
    }
}

fn iy_button(
    ui: &mut Paint,
    size: [u32; 2],
    rect: [f32; 4],
    label: &str,
    chosen: bool,
    enabled: bool,
    action: &str,
) {
    if rect[2] <= rect[0] || rect[3] <= rect[1] {
        return;
    }
    let bg = if chosen {
        palette::TRACK
    } else {
        palette::PANEL
    };
    push_rect(&mut ui.frame, size[0] as f32, size[1] as f32, rect, bg);
    let text = ui.fit(Role::Small, label, (rect[2] - rect[0] - 10.0).max(1.0));
    let color = if !enabled {
        palette::FAINT
    } else if chosen {
        palette::ACCENT_STRONG
    } else {
        palette::SOFT
    };
    ui.text(Role::Small, &text, rect[0] + 5.0, rect[1] + 5.0, color);
    if enabled && !action.is_empty() {
        ui.frame.regions.push(HitRegion {
            rect,
            action: iy_action(action),
        });
    }
}

/// Split `a · b · c` lab readouts into width-bounded lines on separator
/// boundaries so mount/crush details are not lost to an ellipsis.
fn wrap_lab_lines(text: &str, role: Role, max_width: f32, fonts: &Fonts<'_>) -> Vec<String> {
    let parts: Vec<&str> = text
        .split(" · ")
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .collect();
    if parts.is_empty() {
        return Vec::new();
    }
    let sep_w = fonts.measure(role, " · ");
    let mut lines: Vec<String> = Vec::new();
    let mut cur = String::new();
    for part in parts {
        if cur.is_empty() {
            cur = part.to_string();
        } else if fonts.measure(role, &cur) + sep_w + fonts.measure(role, part) <= max_width {
            cur.push_str(" · ");
            cur.push_str(part);
        } else {
            lines.push(cur);
            cur = part.to_string();
        }
    }
    if !cur.is_empty() {
        lines.push(cur);
    }
    lines
}

fn hex_overlay_color(text: &str) -> Option<[f32; 4]> {
    let hex = text.trim().strip_prefix('#')?;
    if hex.len() != 6 || !hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    let r = u8::from_str_radix(&hex[0..2], 16).ok()? as f32 / 255.0;
    let g = u8::from_str_radix(&hex[2..4], 16).ok()? as f32 / 255.0;
    let b = u8::from_str_radix(&hex[4..6], 16).ok()? as f32 / 255.0;
    Some([r, g, b, 1.0])
}

/// IRON YARD • Derby Six: garage, crash-lab telemetry, race gauges, radar and
/// standings built from the additive `ironYardHud` channel. The overlay only
/// lays out snapshot values; no derby rules or demo constants live here.
pub fn build_iron_yard_hud(
    model: &PresentationModel,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let margin: f32 = 16.0;
    let fonts = Fonts::new(atlas);
    let mut ui = Paint::new(&fonts, width, height);
    let Some(hud) = model.iron_yard_hud.as_ref() else {
        return ui.frame;
    };
    let cx = width * 0.5;

    if hud.state == "menu" && hud.mode == "shop" {
        // Compact corner cards with clickable controls leave the 3D car visible
        // in the center. Every HitRegion rectangle is disjoint from the others.
        let left_w = 336.0_f32.min(width - 2.0 * margin);
        let left_end = {
            let mut py = margin + 14.0 + 72.0 + hud.spec_bars.len() as f32 * 26.0;
            py += 32.0; // car picker row
            py += 28.0; // preset buttons row
            if hud.paint_visible {
                py += 62.0;
            }
            if !hud.hint.is_empty() {
                py += 20.0;
            }
            if !hud.note.is_empty() {
                py += 20.0;
            }
            py += 30.0; // utility buttons row
            py += 38.0; // CTA buttons row
            (py + 30.0).min(height - margin)
        };
        let panel = [
            margin,
            margin,
            (margin + left_w).min(width - margin),
            left_end,
        ];
        ui.cut_panel(panel, palette::PANEL, palette::LINE);
        let left = panel[0] + 14.0;
        let right = panel[2] - 14.0;
        let inner = (right - left).max(1.0);
        let mut y = panel[1] + 14.0;
        ui.text(
            Role::Eyebrow,
            "IRON YARD  /  ГАРАЖ",
            left,
            y,
            palette::ACCENT_STRONG,
        );
        y += 22.0;
        let status = ui.fit(Role::Heading, &hud.status, inner);
        ui.text(Role::Heading, &status, left, y, palette::INK);
        y += 26.0;
        let spec = ui.fit(Role::Small, &hud.spec_text, inner);
        ui.text(Role::Small, &spec, left, y, palette::MUTED);
        y += 24.0;
        for bar in &hud.spec_bars {
            let label = ui.fit(Role::Small, &bar.label, inner - 78.0);
            ui.text(Role::Small, &label, left, y, palette::SOFT);
            ui.text_right(Role::Small, &bar.value, right, y, palette::INK);
            let frac = bar.fraction.clamp(0.0, 1.0) as f32;
            let bar_y = y + 15.0;
            push_rect(
                &mut ui.frame,
                width,
                height,
                [left, bar_y, left + inner, bar_y + 3.0],
                palette::TRACK,
            );
            if frac > 0.0 {
                push_rect(
                    &mut ui.frame,
                    width,
                    height,
                    [left, bar_y, left + inner * frac, bar_y + 3.0],
                    palette::ACCENT,
                );
            }
            y += 26.0;
        }
        y += 4.0;
        // Car picker: 9 buttons mapping to `pick:<0..8>`.
        let car_gap = 2.0;
        let car_w = ((inner - 8.0 * car_gap) / 9.0).max(8.0);
        for car in 0..9 {
            let bx = left + car as f32 * (car_w + car_gap);
            let label = format!("{}", car + 1);
            iy_button(
                &mut ui,
                size,
                [bx, y, bx + car_w, y + 24.0],
                &label,
                hud.selected_car == car,
                true,
                &format!("pick:{car}"),
            );
        }
        y += 32.0;
        // Presets row (`preset:0..2`).
        let pre_gap = 6.0;
        let pre_w = ((inner - 2.0 * pre_gap) / 3.0).max(12.0);
        for p_idx in 0..3 {
            let bx = left + p_idx as f32 * (pre_w + pre_gap);
            let active = hud.preset_active.get(p_idx).copied().unwrap_or(false);
            iy_button(
                &mut ui,
                size,
                [bx, y, bx + pre_w, y + 24.0],
                &format!("Пресет {}", p_idx + 1),
                active,
                true,
                &format!("preset:{p_idx}"),
            );
        }
        y += 28.0;
        if hud.paint_visible {
            let text = ui.fit(Role::Small, &format!("Цвет: {}", hud.paint_value), inner);
            ui.text(Role::Small, &text, left, y, palette::SOFT);
            y += 18.0;
            for (idx, hex) in paint_swatch_palette().iter().enumerate() {
                let col = (idx % 12) as f32;
                let row = (idx / 12) as f32;
                let gap = 3.0;
                let sw = ((inner - 11.0 * gap) / 12.0).max(6.0);
                let bx = left + col * (sw + gap);
                let by = y + row * 22.0;
                iy_swatch(
                    &mut ui,
                    size,
                    [bx, by, bx + sw, by + 19.0],
                    hex,
                    hud.paint_value.eq_ignore_ascii_case(hex),
                    &format!("paint:{hex}"),
                );
            }
            y += 44.0;
        }
        if !hud.hint.is_empty() {
            let hint = ui.fit(Role::Small, &hud.hint, inner);
            ui.text(Role::Small, &hint, left, y, palette::MUTED);
            y += 20.0;
        }
        if !hud.note.is_empty() {
            let note = ui.fit(Role::Small, &hud.note, inner);
            ui.text(Role::Small, &note, left, y, palette::ACCENT_STRONG);
            y += 20.0;
        }
        // Utility buttons (`stock`, `factory`, `shuffle`).
        let u_gap = 6.0;
        let u_w = ((inner - 2.0 * u_gap) / 3.0).max(12.0);
        for (idx, (label, verb)) in [
            ("Сток", "stock"),
            ("Завод", "factory"),
            ("Случ.", "shuffle"),
        ]
        .iter()
        .enumerate()
        {
            let bx = left + idx as f32 * (u_w + u_gap);
            iy_button(
                &mut ui,
                size,
                [bx, y, bx + u_w, y + 24.0],
                label,
                false,
                true,
                verb,
            );
        }
        y += 30.0;
        // Main CTAs: crash-test (`test`) and race (`go`).
        let go_w = inner * 0.44;
        iy_button(
            &mut ui,
            size,
            [left, y, left + (inner - 8.0) * 0.52, y + 28.0],
            if hud.test_label.is_empty() {
                "Краш-тест"
            } else {
                hud.test_label.as_str()
            },
            false,
            true,
            "test",
        );
        iy_button(
            &mut ui,
            size,
            [right - go_w, y, right, y + 28.0],
            "В БОЙ (Enter)",
            true,
            true,
            "go",
        );
        y += 38.0;
        // Sound and camera-shake toggles.
        let half_w = (inner - 8.0) * 0.5;
        iy_button(
            &mut ui,
            size,
            [left, y, left + half_w, y + 24.0],
            &hud.sound_label,
            !hud.muted,
            true,
            "sound",
        );
        iy_button(
            &mut ui,
            size,
            [right - half_w, y, right, y + 24.0],
            &hud.kick_label,
            hud.recoil,
            true,
            "kick",
        );

        // Right panel: category grid (3 columns) + options (`tune:cat:opt`).
        let opt_w = 300.0_f32.min(width - margin);
        let opt_bottom_est = margin + 14.0 + 24.0 + 7.0 * 22.0 + 8.0 + 10.0 * 25.0 + 12.0;
        let opt_panel = [
            (width - margin - opt_w).max(margin),
            margin,
            width - margin,
            opt_bottom_est.min(height - margin),
        ];
        if opt_panel[0] > panel[2] {
            ui.cut_panel(opt_panel, palette::PANEL, palette::LINE);
            let ox = opt_panel[0] + 14.0;
            let oright = opt_panel[2] - 14.0;
            let oinner = (oright - ox).max(1.0);
            let mut oy = opt_panel[1] + 14.0;
            ui.text(Role::Eyebrow, "КАТЕГОРИЯ", ox, oy, palette::ACCENT_STRONG);
            if !hud.option_index.is_empty() {
                ui.text_right(Role::Small, &hud.option_index, oright, oy, palette::INK);
            }
            oy += 24.0;
            let c_w = oinner / 3.0;
            for (cat_idx, cat_label) in IRON_YARD_CATEGORIES.iter().enumerate() {
                let col = (cat_idx % 3) as f32;
                let row = (cat_idx / 3) as f32;
                let bx = ox + col * c_w;
                let by = oy + row * 22.0;
                iy_button(
                    &mut ui,
                    size,
                    [bx, by, bx + c_w - 3.0, by + 20.0],
                    cat_label,
                    hud.category == cat_idx as i32,
                    true,
                    &format!("category:{cat_idx}"),
                );
            }
            oy += 7.0 * 22.0 + 8.0;
            for option in hud.options.iter().take(10) {
                let rect = [ox, oy, oright, oy + 23.0];
                let opt_label = if option.chosen {
                    format!("* {}", option.label)
                } else {
                    option.label.clone()
                };
                iy_button(
                    &mut ui,
                    size,
                    rect,
                    &opt_label,
                    option.chosen,
                    true,
                    &format!("tune:{}:{}", hud.category, option.index),
                );
                if let Some(swatch) = option.swatch.as_deref().and_then(hex_overlay_color) {
                    push_rect(
                        &mut ui.frame,
                        width,
                        height,
                        [oright - 20.0, oy + 5.0, oright - 6.0, oy + 18.0],
                        swatch,
                    );
                }
                oy += 25.0;
            }
        }
        return ui.frame;
    }

    if hud.state == "over" {
        let board_rows = if !hud.board.is_empty() {
            hud.board.len()
        } else {
            hud.board_text.lines().count()
        } as f32;
        let over_bottom_est = margin
            + 20.0
            + 18.0
            + 42.0
            + if hud.message.is_empty() { 0.0 } else { 28.0 }
            + if hud.summary.is_empty() { 0.0 } else { 26.0 }
            + board_rows * 20.0
            // Always reserve the bottom button row: "В гараж" is shown even if
            // `againLabel` is empty.
            + 54.0;
        let panel = [
            (cx - 290.0).max(margin),
            (margin + 20.0).min(height - 120.0),
            (cx + 290.0).min(width - margin),
            over_bottom_est.min(height - margin - 10.0),
        ];
        ui.cut_panel(panel, palette::PANEL, palette::ACCENT);
        let inner = (panel[2] - panel[0] - 44.0).max(1.0);
        let mut y = panel[1] + 18.0;
        ui.text_center(
            Role::Display,
            "IRON YARD  /  РЕЗУЛЬТАТ",
            cx,
            y,
            palette::ACCENT_STRONG,
        );
        y += 42.0;
        if !hud.message.is_empty() {
            let message = ui.fit(Role::Heading, &hud.message, inner);
            ui.text_center(Role::Heading, &message, cx, y, palette::INK);
            y += 28.0;
        }
        if !hud.summary.is_empty() {
            let summary = ui.fit(Role::Small, &hud.summary, inner);
            ui.text_center(Role::Small, &summary, cx, y, palette::MUTED);
            y += 26.0;
        }
        if !hud.board.is_empty() {
            for row in &hud.board {
                let mine = if row.player { ">" } else { " " };
                let wrecked = if row.wrecked { " x" } else { "" };
                let total = format_score(row.total);
                let raw = format!(
                    "{mine} {}. {}  +{}  всего {total}{wrecked}",
                    row.place, row.name, row.score
                );
                let line = ui.fit(Role::Small, &raw, inner);
                let color = if row.player {
                    palette::ACCENT_STRONG
                } else {
                    palette::SOFT
                };
                ui.text(Role::Small, &line, panel[0] + 22.0, y, color);
                y += 20.0;
            }
        } else {
            for line in hud.board_text.lines() {
                let fitted = ui.fit(Role::Small, line, inner);
                ui.text(Role::Small, &fitted, panel[0] + 22.0, y, palette::SOFT);
                y += 20.0;
            }
        }
        // Two disjoint CTA buttons: back to garage on the left, next round / new
        // series on the right, so a finished player can retune between rounds.
        let left_x0 = panel[0] + 22.0;
        let right_x1 = panel[2] - 22.0;
        let gap = 10.0;
        let total_w = (right_x1 - left_x0 - gap).max(40.0);
        let back_w = total_w * 0.42;
        iy_button(
            &mut ui,
            size,
            [
                left_x0,
                panel[3] - 38.0,
                (left_x0 + back_w).min(right_x1),
                panel[3] - 10.0,
            ],
            "В гараж",
            false,
            true,
            "back",
        );
        let again_x0 = (left_x0 + back_w + gap).min(right_x1);
        if again_x0 < right_x1 {
            iy_button(
                &mut ui,
                size,
                [again_x0, panel[3] - 38.0, right_x1, panel[3] - 10.0],
                if hud.again_label.is_empty() {
                    "Ещё раз"
                } else {
                    &hud.again_label
                },
                true,
                true,
                "again",
            );
        }
        return ui.frame;
    }

    let menu = hud.state == "menu";
    let playing = hud.state == "playing";
    let paused = hud.state == "paused";

    // Верхний левый блок: статус в меню / статистика заезда.
    // In race `damage` prepends the last hit label ("Скользящий · Переднее Л -1 / ..."),
    // which overflowed 370 px and ellipsized "Потери"; 428 px fits the full line.
    let top_w = if menu { 370.0 } else { 428.0 };
    let top_h = if menu { 84.0 } else { 92.0 };
    let top = [
        margin,
        margin,
        (margin + top_w).min(width - margin),
        margin + top_h,
    ];
    ui.panel(top, palette::PANEL);
    let left = top[0] + 12.0;
    let inner = (top[2] - left - 12.0).max(1.0);
    if menu {
        let title = if hud.mode == "inspect" {
            "IRON YARD  /  ЛАБОРАТОРИЯ"
        } else {
            "IRON YARD  /  КРАШ-ТЕСТ"
        };
        ui.text(
            Role::Eyebrow,
            title,
            left,
            top[1] + 10.0,
            palette::ACCENT_STRONG,
        );
        let status = ui.fit(Role::Body, &hud.status, inner);
        ui.text(Role::Body, &status, left, top[1] + 32.0, palette::INK);
        if !hud.spec_text.is_empty() {
            let spec = ui.fit(Role::Small, &hud.spec_text, inner);
            ui.text(Role::Small, &spec, left, top[1] + 54.0, palette::MUTED);
        }
    } else {
        ui.text(
            Role::Eyebrow,
            "IRON YARD  /  ЗАЕЗД",
            left,
            top[1] + 10.0,
            palette::ACCENT_STRONG,
        );
        let stats = ui.fit(Role::Body, &hud.stats, inner);
        ui.text(Role::Body, &stats, left, top[1] + 30.0, palette::INK);
        if !hud.damage.is_empty() {
            let damage = ui.fit(Role::Small, &hud.damage, inner);
            ui.text(Role::Small, &damage, left, top[1] + 52.0, palette::SOFT);
        }
        if !hud.tire_warn.is_empty() {
            let warn = ui.fit(Role::Small, &hud.tire_warn, inner);
            ui.text(Role::Small, &warn, left, top[1] + 68.0, palette::DANGER);
        }
    }

    if !menu {
        // Height 82 (not 70): gives a dedicated N2O/gear row below the 30px Display
        // speed digits instead of overlapping them or squeezing into the digits'
        // horizontal band. Nothing else occupies the top-right area below it.
        let right_panel = [
            width - margin - 230.0,
            margin,
            width - margin,
            margin + 82.0,
        ];
        ui.panel(right_panel, palette::PANEL);
        let rx = right_panel[0] + 12.0;
        let rr = right_panel[2] - 12.0;
        ui.text(
            Role::Eyebrow,
            &hud.heat_label,
            rx,
            right_panel[1] + 8.0,
            palette::MUTED,
        );
        ui.text_right(
            Role::Body,
            &hud.timer,
            rr,
            right_panel[1] + 6.0,
            palette::INK,
        );
        ui.text(
            Role::Display,
            &hud.speed_kmh.to_string(),
            rx,
            right_panel[1] + 24.0,
            palette::INK,
        );
        ui.text_right(
            Role::Small,
            "КМ/Ч",
            rr,
            right_panel[1] + 40.0,
            palette::ACCENT,
        );
        let nos_text = if hud.boosting {
            format!("N2O {:.0}%  ///", hud.nos)
        } else {
            format!("N2O {:.0}%", hud.nos)
        };
        let nos_color = if hud.boosting {
            palette::ACCENT_STRONG
        } else {
            palette::MUTED
        };
        // Inner width is rr - rx = 206; two 98px budgets leave a >=10px gap, and
        // y = top+64 sits below the Display line (y = top+24).
        let nos_fit = ui.fit(Role::Small, &nos_text, 98.0);
        ui.text(Role::Small, &nos_fit, rx, right_panel[1] + 64.0, nos_color);
        let gear_text = ui.fit(Role::Small, &format!("ПЕРЕДАЧА {}", hud.gear), 98.0);
        ui.text_right(
            Role::Small,
            &gear_text,
            rr,
            right_panel[1] + 64.0,
            palette::MUTED,
        );
    } else {
        // Crash-test / lab keeps heat_label (contract-tested) but on a dark legible panel
        // instead of faint gray text directly over the bright sky.
        let heat_w = 124.0_f32.min(width - 2.0 * margin);
        let heat_panel = [
            width - margin - heat_w,
            margin,
            width - margin,
            margin + 26.0,
        ];
        ui.panel(heat_panel, palette::PANEL);
        let fit = ui.fit(Role::Small, &hud.heat_label, heat_w - 18.0);
        ui.text_middle(
            Role::Small,
            &fit,
            heat_panel[0] + 9.0,
            heat_panel[1],
            heat_panel[3],
            palette::MUTED,
        );
    }

    // Центральный сигнал: обратный отсчёт, СТАРТ или тост заезда.
    if !hud.signal.is_empty() {
        ui.text_center(
            Role::Display,
            &hud.signal,
            cx,
            height * 0.30,
            palette::ACCENT_STRONG,
        );
        if !hud.signal_sub.is_empty() {
            ui.text_center(
                Role::Body,
                &hud.signal_sub,
                cx,
                height * 0.30 + 34.0,
                palette::SOFT,
            );
        }
    }
    if paused {
        let modal = [
            (cx - 170.0).max(margin),
            (height * 0.2 - 40.0).max(margin),
            (cx + 170.0).min(width - margin),
            (height * 0.2 + 122.0).min(height - margin),
        ];
        ui.cut_panel(modal, palette::PANEL, palette::ACCENT);
        ui.text_center(Role::Heading, "Пауза", cx, modal[1] + 18.0, palette::DANGER);
        // Host sets message="Пауза" on pause; avoid printing "Пауза" twice and show
        // the round label (or any distinct message) as subtitle instead.
        let subtitle = if !hud.message.is_empty() && hud.message != "Пауза" {
            hud.message.as_str()
        } else {
            hud.heat_label.as_str()
        };
        if !subtitle.is_empty() {
            let msg = ui.fit(Role::Small, subtitle, modal[2] - modal[0] - 30.0);
            ui.text_center(Role::Small, &msg, cx, modal[1] + 42.0, palette::SOFT);
        }
        iy_button(
            &mut ui,
            size,
            [
                modal[0] + 16.0,
                modal[1] + 66.0,
                modal[2] - 16.0,
                modal[1] + 92.0,
            ],
            "Продолжить",
            true,
            true,
            "again",
        );
        iy_button(
            &mut ui,
            size,
            [
                modal[0] + 16.0,
                modal[1] + 98.0,
                modal[2] - 16.0,
                modal[1] + 122.0,
            ],
            "В гараж",
            false,
            true,
            "back",
        );
    }

    // Clickable crash-test / lab controls (velocity, angle, strike, back).
    if menu {
        let panel = [
            margin,
            top[3] + 8.0,
            (margin + 360.0).min(width - margin),
            (top[3] + 190.0).min(height - margin),
        ];
        ui.panel(panel, palette::PANEL);
        let lx = panel[0] + 12.0;
        let lr = panel[2] - 12.0;
        let linner = (lr - lx).max(1.0);
        let mut ly = panel[1] + 10.0;
        ui.text(Role::Eyebrow, "СКОРОСТЬ, КМ/Ч", lx, ly, palette::MUTED);
        ly += 18.0;
        let v_gap = 5.0;
        let v_w = ((linner - 3.0 * v_gap) / 4.0).max(12.0);
        for (idx, v) in [25, 45, 65, 90].iter().enumerate() {
            let bx = lx + idx as f32 * (v_w + v_gap);
            iy_button(
                &mut ui,
                size,
                [bx, ly, bx + v_w, ly + 22.0],
                &format!("{v}"),
                hud.velocity_kmh == *v,
                true,
                &format!("velocity:{v}"),
            );
        }
        ly += 28.0;
        ui.text(Role::Eyebrow, "УГОЛ УДАРА", lx, ly, palette::MUTED);
        ly += 18.0;
        let a_w = ((linner - 8.0 * 2.0) / 9.0).max(10.0);
        for idx in 0..9 {
            let bx = lx + idx as f32 * (a_w + 2.0);
            iy_button(
                &mut ui,
                size,
                [bx, ly, bx + a_w, ly + 22.0],
                &format!("{}", idx + 1),
                hud.angle_test == idx,
                true,
                &format!("angleTest:{idx}"),
            );
        }
        ly += 28.0;
        let s_w = ((linner - 12.0) / 3.0).max(12.0);
        for (idx, (label, verb, enabled)) in [
            ("Удар (Enter)", "strike", hud.strike_enabled),
            ("Повтор", "fresh", true),
            ("Мастерская", "back", true),
        ]
        .iter()
        .enumerate()
        {
            let bx = lx + idx as f32 * (s_w + 6.0);
            iy_button(
                &mut ui,
                size,
                [bx, ly, bx + s_w, ly + 24.0],
                label,
                *verb == "strike" && *enabled,
                *enabled,
                verb,
            );
        }
    }

    if hud.lab_visible && !paused {
        let lab_w = 540.0_f32.min(width - 2.0 * margin);
        let lab = [margin, height - 214.0, margin + lab_w, height - margin];
        ui.cut_panel(lab, palette::PANEL, palette::LINE);
        let lx = lab[0] + 14.0;
        let lr = lab[2] - 14.0;
        let linner = (lr - lx).max(1.0);
        let mut ly = lab[1] + 10.0;
        let info = ui.fit(Role::Body, &hud.lab_info, linner);
        ui.text(Role::Body, &info, lx, ly, palette::ACCENT_STRONG);
        ly += 22.0;
        let mut lab_lines = wrap_lab_lines(&hud.lab_text, Role::Small, linner, &fonts);
        if lab_lines.len() > 4 {
            lab_lines.truncate(4);
        }
        for line in &lab_lines {
            let fitted = ui.fit(Role::Small, line, linner);
            ui.text(Role::Small, &fitted, lx, ly, palette::SOFT);
            ly += 18.0;
        }
        ly += 2.0;
        let tile_w = linner / 3.0;
        for (idx, zone) in hud.lab_zones.iter().take(9).enumerate() {
            let col = (idx % 3) as f32;
            let row = (idx / 3) as f32;
            let color = if zone.key.is_empty() {
                palette::FAINT
            } else if zone.damage > 1.6 {
                palette::DANGER
            } else if zone.damage > 0.8 {
                palette::ACCENT_STRONG
            } else if zone.damage > 0.0 {
                palette::SOFT
            } else {
                palette::MUTED
            };
            ui.text(
                Role::Small,
                &zone.text,
                lx + col * tile_w,
                ly + row * 20.0,
                color,
            );
        }
        ly += 3.0 * 20.0 + 4.0;
        if !hud.rubber.is_empty() {
            let rubber = hud
                .rubber
                .iter()
                .map(|tire| format!("{}: {}", tire.label, tire.text))
                .collect::<Vec<_>>()
                .join("   ");
            let fitted = ui.fit(Role::Small, &rubber, (linner - 190.0).max(1.0));
            ui.text(Role::Small, &fitted, lx, ly, palette::SOFT);
        }
        let strike = if hud.strike_enabled {
            "Удар доступен"
        } else {
            "Удар недоступен"
        };
        let strike_color = if hud.strike_enabled {
            palette::ACCENT_STRONG
        } else {
            palette::MUTED
        };
        ui.text_right(Role::Small, strike, lr, ly, strike_color);
        let controls = format!("{}   {}", hud.sound_label, hud.kick_label);
        ui.text(Role::Eyebrow, &controls, lx, lab[3] - 16.0, palette::FAINT);
    }

    // Радар и общий зачёт — только во время заезда.
    if playing && !hud.radar.is_empty() {
        let radar = [
            margin,
            height - margin - 166.0,
            margin + 166.0,
            height - margin,
        ];
        ui.cut_panel(radar, palette::PANEL, palette::LINE);
        ui.text(
            Role::Eyebrow,
            "РАДАР",
            radar[0] + 10.0,
            radar[1] + 8.0,
            palette::MUTED,
        );
        let square = [
            radar[0] + 10.0,
            radar[1] + 26.0,
            radar[2] - 10.0,
            radar[3] - 10.0,
        ];
        push_rect(&mut ui.frame, width, height, square, palette::TRACK);
        let sq_w = (square[2] - square[0]).max(1.0);
        let sq_h = (square[3] - square[1]).max(1.0);
        for dot in hud.radar.iter().filter(|dot| dot.visible) {
            let dx = square[0] + sq_w * (dot.x / 100.0) as f32;
            let dy = square[1] + sq_h * (dot.y / 100.0) as f32;
            let color = if dot.player {
                palette::ACCENT_STRONG
            } else if dot.danger {
                palette::DANGER
            } else {
                palette::MUTED
            };
            let half = if dot.player { 4.0 } else { 3.0 };
            push_rect(
                &mut ui.frame,
                width,
                height,
                [dx - half, dy - half, dx + half, dy + half],
                color,
            );
        }
    }
    if playing && (!hud.rank_rows.is_empty() || !hud.board.is_empty()) {
        let rows: &[oncraft_protocol::RenderIronYardRankRow] = if hud.rank_rows.is_empty() {
            &hud.board
        } else {
            &hud.rank_rows
        };
        let shown = rows.len().min(9);
        let panel_h = 34.0 + shown as f32 * 18.0;
        let panel = [
            width - margin - 260.0,
            height - margin - panel_h,
            width - margin,
            height - margin,
        ];
        ui.cut_panel(panel, palette::PANEL, palette::LINE);
        let title = if hud.rank_title.is_empty() {
            "ОБЩИЙ ЗАЧЁТ"
        } else {
            hud.rank_title.as_str()
        };
        ui.text(
            Role::Eyebrow,
            title,
            panel[0] + 12.0,
            panel[1] + 8.0,
            palette::ACCENT_STRONG,
        );
        let mut ry = panel[1] + 26.0;
        for row in rows.iter().take(shown) {
            let mine = if row.player { ">" } else { " " };
            let wrecked = if row.wrecked { " x" } else { "" };
            let total = format_score(row.total);
            let raw = format!("{mine}{}. {}  {total}{wrecked}", row.place, row.name);
            let line = ui.fit(Role::Small, &raw, panel[2] - panel[0] - 24.0);
            let color = if row.player {
                palette::ACCENT_STRONG
            } else {
                palette::SOFT
            };
            ui.text(Role::Small, &line, panel[0] + 12.0, ry, color);
            ry += 18.0;
        }
    }
    if !menu && !paused && !hud.lab_visible {
        let controls = format!("{}   {}", hud.sound_label, hud.kick_label);
        let strip = [
            (cx - 130.0).max(margin),
            height - margin - 28.0,
            (cx + 130.0).min(width - margin),
            height - margin,
        ];
        ui.panel(strip, palette::PANEL);
        let label = ui.fit(Role::Eyebrow, &controls, strip[2] - strip[0] - 20.0);
        ui.text_middle(
            Role::Eyebrow,
            &label,
            strip[0] + 10.0,
            strip[1],
            strip[3],
            palette::MUTED,
        );
    }
    ui.frame
}

/// Standings total: integers print without a fractional part, otherwise one digit.
fn format_score(total: f64) -> String {
    if total.fract() == 0.0 {
        format!("{total:.0}")
    } else {
        format!("{total:.1}")
    }
}

/// B8-кокпит космоса: верхняя строка, корпус/щит, активности, цель,
/// оружие. Все числа — из снапшота, без макетных значений.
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
    let fonts = Fonts::new(atlas);
    let mut ui = Paint::new(&fonts, width, height);

    // Верхняя строка: система слева, кредиты и ход справа.
    ui.rect([0.0, 0.0, width, TOP_H], palette::PANEL);
    ui.rect([0.0, TOP_H - 2.0, width, TOP_H], palette::ACCENT);
    let system = if model.system_id.is_empty() {
        "—".to_string()
    } else {
        model.system_id.to_uppercase()
    };
    ui.text(
        Role::Eyebrow,
        &format!("СИСТЕМА {system}"),
        margin,
        10.0,
        palette::MUTED,
    );
    ui.text(Role::Small, "СВОБОДНЫЙ ПОЛЁТ", margin, 25.0, palette::INK);
    let credits = model
        .credits
        .map(|credits| credits.to_string())
        .unwrap_or_else(|| "—".to_string());
    let turn = model
        .combat
        .as_ref()
        .map(|combat| combat.turn_number.to_string())
        .unwrap_or_else(|| "—".to_string());
    let cargo = model
        .cargo
        .map(|cargo| format!("ТРЮМ {}/{}", cargo.used, cargo.capacity))
        .unwrap_or_else(|| "ТРЮМ —".to_string());
    // Ресурсная строка B8: кредиты, трюм и ход в одну линию.
    ui.text_right(
        Role::Small,
        &format!("₡ {credits}  ·  {cargo}  ·  ХОД {turn}"),
        width - margin,
        20.0,
        palette::INK,
    );

    // Корпус и щит.
    let vx = margin;
    let vy = TOP_H + 10.0;
    let vw = 300.0;
    let vh = 130.0;
    ui.panel([vx, vy, vx + vw, vy + vh], palette::PANEL);
    match &model.ship {
        Some(ship) => {
            let hull = if hull_color(ship) == palette::DANGER {
                pulse_alpha(palette::DANGER, model.motion.pulse)
            } else {
                hull_color(ship)
            };
            ui.text(
                Role::Eyebrow,
                "КОРПУС",
                vx + 12.0,
                vy + 10.0,
                palette::MUTED,
            );
            ui.text_right(
                Role::Small,
                &format!("{}/{}", ship.hull_hp, ship.max_hull_hp),
                vx + vw - 12.0,
                vy + 10.0,
                hull,
            );
            let hull_fraction = model.motion.hull.unwrap_or_else(|| {
                if ship.max_hull_hp > 0 {
                    ship.hull_hp as f32 / ship.max_hull_hp as f32
                } else {
                    0.0
                }
            });
            ui.bar(vx + 12.0, vy + 29.0, vw - 24.0, 5.0, hull_fraction, hull);

            let shield = shield_color(ship);
            ui.text(Role::Eyebrow, "ЩИТ", vx + 12.0, vy + 43.0, palette::MUTED);
            ui.text_right(
                Role::Small,
                &format!("{}%", ship.shield_reduction_percent),
                vx + vw - 12.0,
                vy + 43.0,
                shield,
            );
            let shield_fraction = model
                .motion
                .shield
                .unwrap_or_else(|| (ship.shield_reduction_percent as f32 / 100.0).clamp(0.0, 1.0));
            ui.bar(
                vx + 12.0,
                vy + 62.0,
                vw - 24.0,
                5.0,
                shield_fraction,
                shield,
            );
        }
        None => {
            ui.text(
                Role::Small,
                "КОРПУС —",
                vx + 12.0,
                vy + 12.0,
                palette::MUTED,
            );
            ui.text(Role::Small, "ЩИТ —", vx + 12.0, vy + 42.0, palette::MUTED);
        }
    }
    let fuel_y = vy + 76.0;
    match &model.fuel {
        Some(fuel) => {
            let percent = fuel.percent();
            let fuel_color = if percent <= 25 {
                palette::DANGER
            } else {
                palette::ACCENT
            };
            ui.text(Role::Eyebrow, "ТОПЛИВО", vx + 12.0, fuel_y, palette::MUTED);
            ui.text_right(
                Role::Small,
                &format!("{percent}%"),
                vx + vw - 12.0,
                fuel_y,
                fuel_color,
            );
            ui.bar(
                vx + 12.0,
                fuel_y + 19.0,
                vw - 24.0,
                5.0,
                model.motion.fuel.unwrap_or(percent as f32 / 100.0),
                fuel_color,
            );
        }
        None => {
            ui.text(Role::Small, "ТОПЛИВО —", vx + 12.0, fuel_y, palette::MUTED);
        }
    }
    if let Some(target) = &model.pending_landing {
        ui.text(
            Role::Small,
            &format!("ПОСАДКА {target}"),
            vx + 12.0,
            vy + 110.0,
            palette::DANGER,
        );
    }

    // Активности.
    let ay = vy + vh + 10.0;
    let ah = 142.0;
    ui.panel([vx, ay, vx + vw, ay + ah], palette::PANEL);
    ui.text(
        Role::Eyebrow,
        "АКТИВНОСТИ",
        vx + 12.0,
        ay + 8.0,
        palette::ACCENT,
    );
    ui.hairline(vx + 12.0, ay + 23.0, vw - 24.0, palette::LINE);
    if model.activities.is_empty() {
        ui.text(
            Role::Small,
            "НЕТ АКТИВНОСТЕЙ",
            vx + 12.0,
            ay + 32.0,
            palette::MUTED,
        );
    } else {
        for (index, activity) in model.activities.iter().take(5).enumerate() {
            let top = ay + 30.0 + index as f32 * 18.0;
            let color = if activity.ready_to_turn_in {
                palette::DANGER
            } else {
                palette::INK
            };
            ui.rich_text_middle_fit(
                Role::Small,
                &activity.rich_title,
                vx + 12.0,
                top,
                top + 18.0,
                vw - 120.0,
                color,
            );
            ui.text_middle_right(
                Role::Eyebrow,
                activity_label(activity.status),
                vx + vw - 12.0,
                top,
                top + 18.0,
                palette::MUTED,
            );
        }
        if model.activities.len() > 5 {
            ui.text(
                Role::Eyebrow,
                &format!("+{}", model.activities.len() - 5),
                vx + 12.0,
                ay + 120.0,
                palette::MUTED,
            );
        }
    }

    // Карточка цели.
    let tw = 240.0;
    let tx = width - margin - tw;
    let ty = TOP_H + 10.0;
    let th = if model.combat.is_some() { 92.0 } else { 56.0 };
    ui.panel([tx, ty, tx + tw, ty + th], palette::PANEL);
    ui.text(Role::Eyebrow, "ЦЕЛЬ", tx + 12.0, ty + 8.0, palette::ACCENT);
    if let Some(combat) = &model.combat {
        let target = combat.target_id.as_deref().unwrap_or("—");
        let target = ui.fit(Role::Body, target, tw - 24.0);
        ui.text(Role::Body, &target, tx + 12.0, ty + 24.0, palette::INK);
        ui.text(
            Role::Small,
            &format!("ТИКИ {}/{}", combat.tick_remaining, combat.ticks_total),
            tx + 12.0,
            ty + 48.0,
            palette::MUTED,
        );
        let targeted = model
            .weapons
            .iter()
            .filter(|weapon| weapon.target_id.is_some())
            .count();
        ui.text(
            Role::Small,
            &format!("ОРУЖИЕ {}/{}", targeted, model.weapons.len()),
            tx + 12.0,
            ty + 66.0,
            palette::MUTED,
        );
    } else {
        ui.text(
            Role::Small,
            "НЕТ ЦЕЛИ",
            tx + 12.0,
            ty + 28.0,
            palette::MUTED,
        );
    }

    // Док оружия.
    let dock_h = 100.0;
    let dock_w = (width - margin * 2.0).clamp(320.0, 680.0);
    let dx = (width - dock_w) * 0.5;
    let dy = height - BOTTOM_H - 10.0 - dock_h;
    ui.cut_panel(
        [dx, dy, dx + dock_w, dy + dock_h],
        palette::PANEL_RAISED,
        palette::LINE,
    );
    ui.text(
        Role::Eyebrow,
        "ОРУЖИЕ",
        dx + 14.0,
        dy + 8.0,
        palette::ACCENT,
    );
    if model.weapons.len() > 8 {
        ui.text_right(
            Role::Eyebrow,
            &format!("+{}", model.weapons.len() - 8),
            dx + dock_w - 14.0,
            dy + 10.0,
            palette::MUTED,
        );
    }
    if model.weapons.is_empty() {
        ui.text(
            Role::Small,
            "НЕ УСТАНОВЛЕНО",
            dx + 14.0,
            dy + 34.0,
            palette::MUTED,
        );
    } else {
        let columns = 2usize;
        let column_width = (dock_w - 40.0) / columns as f32;
        ui.divider(dx + 14.0 + column_width + 6.0, dy + 28.0, dock_h - 36.0);
        for (index, weapon) in model.weapons.iter().take(8).enumerate() {
            let column = index % columns;
            let row = index / columns;
            let cx = dx + 14.0 + column as f32 * (column_width + 12.0);
            let top = dy + 30.0 + row as f32 * 18.0;
            let label = format!("{}  {}", index + 1, weapon.module_id);
            let label = ui.fit(Role::Small, &label, column_width - 78.0);
            let color = if weapon.target_id.is_some() {
                palette::INK
            } else {
                palette::MUTED
            };
            ui.text_middle(Role::Small, &label, cx, top, top + 18.0, color);
            let target = weapon.target_id.as_deref().unwrap_or("—");
            let target = ui.fit(Role::Small, target, column_width * 0.32);
            ui.text_middle_right(
                Role::Small,
                &target,
                cx + column_width,
                top,
                top + 18.0,
                if weapon.target_id.is_some() {
                    palette::ACCENT
                } else {
                    palette::MUTED
                },
            );
        }
    }

    if let Some(menu) = &model.context_menu {
        draw_context_menu(&mut ui, menu);
    } else if let Some(hover) = &model.hover {
        draw_hover_tooltip(&mut ui, hover);
    }

    ui.frame
}

/// Экран корабля B8: состояние, слоты и карточка выбранного модуля.
///
/// Раскладка — три колонки из дизайн-системы [`crate::b8`]: eyebrow-метки с
/// линейкой, строки «подпись → значение», шкалы и контурные действия. Числа
/// берутся из `PresentationModel`, макетных значений нет.
fn build_ship_screen(
    model: &PresentationModel,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let fonts = Fonts::new(atlas);
    let mut ui = Paint::new(&fonts, width, height);
    let margin = 22.0;
    let pad = 14.0;

    // Затемнение сцены: экран корабля — полноэкранный оверлей.
    ui.rect([0.0, 0.0, width, height], [0.027, 0.063, 0.106, 0.86]);

    // Верхняя строка: хлебная крошка, заголовок, ресурсы и подсказка клавиш.
    const TOP_H: f32 = 58.0;
    ui.panel([0.0, 0.0, width, TOP_H], palette::PANEL);
    ui.text(
        Role::Eyebrow,
        "Флот · Корабль",
        margin,
        10.0,
        palette::MUTED,
    );
    let title_width = ui.text(Role::Page, "Корабль", margin, 21.0, palette::INK);
    ui.accent_tick(margin, TOP_H - 8.0, title_width.max(48.0));
    let resources = resource_line(model);
    ui.text_right(Role::Body, &resources, width - margin, 14.0, palette::INK);
    ui.text_right(
        Role::Small,
        "C / ESC — закрыть",
        width - margin,
        35.0,
        palette::FAINT,
    );

    let top = TOP_H + 14.0;
    let bottom = (height - margin).max(top + 120.0);
    let usable = (width - margin * 2.0 - 24.0).max(0.0);
    let left_w = 340.0f32.min(usable * 0.30);
    let right_w = 300.0f32.min(usable * 0.27);
    let gap = 12.0;
    let middle_x = margin + left_w + gap;
    let right_x = width - margin - right_w;
    let middle_w = (right_x - gap - middle_x).max(160.0);
    let left_right = margin + left_w;
    // Панели занимают кадр целиком, как `.panel` в сетке B8: содержимое
    // прижато к верхнему краю, а не растянуто по высоте.
    let panel_bottom = bottom;

    // Левая панель: корпус, щит, топливо и трюм.
    ui.panel([margin, top, left_right, panel_bottom], palette::PANEL);
    ui.text(
        Role::Eyebrow,
        "Состояние",
        margin + pad,
        top + 14.0,
        palette::MUTED,
    );
    ui.hairline(margin + pad, top + 32.0, left_w - pad * 2.0, palette::LINE);

    let mut y = top + 44.0;
    let row_h = 22.0;
    match &model.ship {
        Some(ship) => {
            let hull = if ship.max_hull_hp > 0
                && i64::from(ship.hull_hp) * 4 <= i64::from(ship.max_hull_hp)
            {
                palette::DANGER
            } else {
                palette::ACCENT_STRONG
            };
            ui.key_value(
                "Корпус",
                &format!("{}/{}", ship.hull_hp, ship.max_hull_hp),
                margin + pad,
                left_right - pad,
                y,
                y + row_h,
                hull,
            );
            y += row_h;
            let hull_fraction = model.motion.hull.unwrap_or_else(|| {
                if ship.max_hull_hp > 0 {
                    ship.hull_hp as f32 / ship.max_hull_hp as f32
                } else {
                    0.0
                }
            });
            ui.bar(
                margin + pad,
                y,
                left_w - pad * 2.0,
                4.0,
                hull_fraction,
                hull,
            );
            y += 18.0;

            let shield = if ship.shield_reduction_percent > 0 {
                palette::ACCENT
            } else {
                palette::MUTED
            };
            ui.key_value(
                "Щит",
                &format!("{}%", ship.shield_reduction_percent),
                margin + pad,
                left_right - pad,
                y,
                y + row_h,
                shield,
            );
            y += row_h;
            let shield_fraction = model
                .motion
                .shield
                .unwrap_or_else(|| (ship.shield_reduction_percent as f32 / 100.0).clamp(0.0, 1.0));
            ui.bar(
                margin + pad,
                y,
                left_w - pad * 2.0,
                4.0,
                shield_fraction,
                shield,
            );
            y += 20.0;
        }
        None => {
            ui.key_value(
                "Корпус",
                "—",
                margin + pad,
                left_right - pad,
                y,
                y + row_h,
                palette::MUTED,
            );
            y += row_h + 6.0;
            ui.key_value(
                "Щит",
                "—",
                margin + pad,
                left_right - pad,
                y,
                y + row_h,
                palette::MUTED,
            );
            y += row_h + 6.0;
        }
    }

    ui.hairline(margin + pad, y, left_w - pad * 2.0, palette::LINE);
    y += 10.0;
    match &model.fuel {
        Some(fuel) => {
            ui.key_value(
                "Топливо",
                &format!("{}%", fuel.percent()),
                margin + pad,
                left_right - pad,
                y,
                y + row_h,
                palette::ACCENT_STRONG,
            );
            y += row_h;
            let fraction = model
                .motion
                .fuel
                .unwrap_or_else(|| (fuel.percent() as f32 / 100.0).clamp(0.0, 1.0));
            ui.bar(
                margin + pad,
                y,
                left_w - pad * 2.0,
                4.0,
                fraction,
                palette::ACCENT_STRONG,
            );
            y += 18.0;
        }
        None => {
            ui.key_value(
                "Топливо",
                "—",
                margin + pad,
                left_right - pad,
                y,
                y + row_h,
                palette::MUTED,
            );
            y += row_h + 8.0;
        }
    }
    match &model.cargo {
        Some(cargo) => {
            ui.key_value(
                "Трюм",
                &format!("{}/{}", cargo.used, cargo.capacity),
                margin + pad,
                left_right - pad,
                y,
                y + row_h,
                palette::INK,
            );
        }
        None => {
            ui.key_value(
                "Трюм",
                "—",
                margin + pad,
                left_right - pad,
                y,
                y + row_h,
                palette::MUTED,
            );
        }
    }
    y += row_h;

    // Вооружение: реальные орудия из снапшота, без макетных чисел.
    if !model.weapons.is_empty() {
        y += 26.0;
        ui.section("Вооружение", margin + pad, left_right - pad, y);
        y += 24.0;
        for weapon in model.weapons.iter().take(6) {
            if y + 34.0 > panel_bottom - 14.0 {
                break;
            }
            // B8 row: name on top, facts underneath in small faint type.
            ui.text(
                Role::Body,
                &format!("{:02}  {}", weapon.slot_index + 1, weapon.module_id),
                margin + pad,
                y + 2.0,
                palette::INK,
            );
            ui.text(
                Role::Small,
                &format!("урон {} · дальность {}", weapon.damage, weapon.range),
                margin + pad,
                y + 17.0,
                palette::MUTED,
            );
            y += 34.0;
        }
    }
    let system = model.system_id.trim();
    let pilot = model
        .player_name
        .as_deref()
        .map(str::trim)
        .filter(|name| !name.is_empty());
    if !system.is_empty() || pilot.is_some() {
        y += 26.0;
        ui.section("Система", margin + pad, left_right - pad, y);
        y += 24.0;
        if !system.is_empty() {
            ui.key_value(
                "Звезда",
                system,
                margin + pad,
                left_right - pad,
                y,
                y + row_h,
                palette::INK,
            );
            y += row_h;
        }
        if let Some(pilot) = pilot {
            ui.key_value(
                "Пилот",
                pilot,
                margin + pad,
                left_right - pad,
                y,
                y + row_h,
                palette::INK,
            );
        }
    }

    // Средняя панель: слоты, выбранный — акцентная рамка и заливка.
    ui.panel(
        [middle_x, top, middle_x + middle_w, panel_bottom],
        palette::PANEL,
    );
    ui.text(
        Role::Eyebrow,
        "Слоты",
        middle_x + pad,
        top + 14.0,
        palette::MUTED,
    );
    ui.text_right(
        Role::Small,
        &format!("{}", model.modules.len()),
        middle_x + middle_w - pad,
        top + 14.0,
        palette::FAINT,
    );
    ui.hairline(
        middle_x + pad,
        top + 32.0,
        middle_w - pad * 2.0,
        palette::LINE,
    );
    if model.modules.is_empty() {
        ui.text(
            Role::Body,
            "Слотов нет",
            middle_x + pad,
            top + 44.0,
            palette::MUTED,
        );
    }
    let mut slot_y = top + 42.0;
    for module in &model.modules {
        if slot_y + 30.0 > panel_bottom - 40.0 {
            break;
        }
        let selected = model.selected_slot == Some(module.slot_index);
        let row = [
            middle_x + 8.0,
            slot_y,
            middle_x + middle_w - 8.0,
            slot_y + 28.0,
        ];
        if selected {
            ui.cut_panel(row, palette::ACCENT_FILL, palette::ACCENT);
            ui.rect(
                [row[0], row[1] + 1.0, row[0] + 2.0, row[3] - 1.0],
                palette::ACCENT,
            );
        }
        ui.text(
            Role::Small,
            &format!("{:02}", module.slot_index + 1),
            row[0] + 10.0,
            slot_y + 8.0,
            palette::FAINT,
        );
        let id_color = if selected {
            palette::ACCENT_STRONG
        } else {
            palette::INK
        };
        ui.text(
            Role::Body,
            &module.module_id,
            row[0] + 40.0,
            slot_y + 5.0,
            id_color,
        );
        let state = if module.broken {
            "сломан"
        } else if !module.enabled {
            "выкл"
        } else {
            ""
        };
        let energy = format!("{}%", module.energy_allocation);
        let value = if state.is_empty() {
            energy
        } else {
            format!("{energy}  {state}")
        };
        let state_color = if module.broken {
            palette::DANGER
        } else if selected {
            palette::ACCENT
        } else {
            palette::MUTED
        };
        ui.text_right(
            Role::Small,
            &value,
            row[2] - 10.0,
            slot_y + 8.0,
            state_color,
        );
        ui.frame.regions.push(HitRegion {
            rect: row,
            action: OverlayAction::SelectSlot {
                slot_index: module.slot_index,
            },
        });
        slot_y += 30.0;
    }
    // Нижняя подсказка в списке: B8 держит действия у нижней кромки панели.
    ui.hairline(
        middle_x + pad,
        panel_bottom - 30.0,
        middle_w - pad * 2.0,
        palette::LINE,
    );
    ui.text(
        Role::Small,
        "ЛКМ — выбрать слот",
        middle_x + pad,
        panel_bottom - 22.0,
        palette::FAINT,
    );

    // Правая панель: карточка выбранного модуля.
    ui.panel(
        [right_x, top, right_x + right_w, panel_bottom],
        palette::PANEL,
    );
    ui.text(
        Role::Eyebrow,
        "Модуль",
        right_x + pad,
        top + 14.0,
        palette::MUTED,
    );
    ui.hairline(
        right_x + pad,
        top + 32.0,
        right_w - pad * 2.0,
        palette::LINE,
    );
    let selected = model.selected_slot.and_then(|slot| {
        model
            .modules
            .iter()
            .find(|module| module.slot_index == slot)
    });
    match selected {
        Some(module) => {
            ui.text(
                Role::Heading,
                &module.module_id,
                right_x + pad,
                top + 44.0,
                palette::INK,
            );
            let mut row = top + 76.0;
            ui.key_value(
                "Слот",
                &format!("{:02}", module.slot_index + 1),
                right_x + pad,
                right_x + right_w - pad,
                row,
                row + row_h,
                palette::INK,
            );
            row += row_h + 2.0;
            ui.key_value(
                "Энергия",
                &format!("{}%", module.energy_allocation),
                right_x + pad,
                right_x + right_w - pad,
                row,
                row + row_h,
                palette::ACCENT_STRONG,
            );
            row += row_h + 10.0;
            ui.hairline(right_x + pad, row, right_w - pad * 2.0, palette::LINE);
            row += 12.0;
            ui.text(
                Role::Eyebrow,
                "Состояние",
                right_x + pad,
                row,
                palette::MUTED,
            );
            let (state, color) = if module.broken {
                ("Сломан", palette::DANGER)
            } else if module.enabled {
                ("Включён", palette::ACCENT)
            } else {
                ("Выключен", palette::MUTED)
            };
            ui.text(Role::Body, state, right_x + pad, row + 16.0, color);
        }
        None => {
            ui.text(
                Role::Body,
                "Выберите слот",
                right_x + pad,
                top + 44.0,
                palette::MUTED,
            );
            ui.text(
                Role::Small,
                "ЛКМ по списку слотов",
                right_x + pad,
                top + 64.0,
                palette::FAINT,
            );
        }
    }
    ui.text_action(
        "Закрыть · C",
        right_x + pad,
        panel_bottom - 34.0,
        palette::MUTED,
        palette::LINE,
    );

    ui.frame
}

/// Экран рынка B8: список товаров, заказ и действия покупки/продажи.
///
/// Как и экран корабля, собран из [`crate::b8`]: eyebrow-заголовки с линейкой,
/// строки «подпись → значение», выбранный товар — акцентная заливка с рамкой.
/// Цены, склад и доступность берутся из `PresentationModel`.
fn build_market_screen(
    model: &PresentationModel,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
    let width = size[0].max(1) as f32;
    let height = size[1].max(1) as f32;
    let fonts = Fonts::new(atlas);
    let mut ui = Paint::new(&fonts, width, height);
    let margin = 22.0;
    let pad = 14.0;

    ui.rect([0.0, 0.0, width, height], [0.027, 0.063, 0.106, 0.86]);

    // Верхняя строка: станция, заголовок, ресурсы и подсказка клавиш.
    const TOP_H: f32 = 58.0;
    ui.panel([0.0, 0.0, width, TOP_H], palette::PANEL);
    ui.text(
        Role::Eyebrow,
        "Станция · Рынок",
        margin,
        10.0,
        palette::MUTED,
    );
    let title_width = ui.text(Role::Page, "Рынок", margin, 21.0, palette::INK);
    ui.accent_tick(margin, TOP_H - 8.0, title_width.max(48.0));
    let resources = resource_line(model);
    ui.text_right(Role::Body, &resources, width - margin, 14.0, palette::INK);
    ui.text_right(
        Role::Small,
        "M / ESC — закрыть",
        width - margin,
        35.0,
        palette::FAINT,
    );

    let top = TOP_H + 14.0;
    let bottom = (height - margin).max(top + 120.0);
    let usable = (width - margin * 2.0 - 12.0).max(0.0);
    let left_w = 600.0f32.min(usable * 0.62);
    let right_x = margin + left_w + 12.0;
    let right_w = (width - margin - right_x).max(220.0);
    let left_right = margin + left_w;

    // Левая панель: предложения станции.
    ui.panel([margin, top, left_right, bottom], palette::PANEL);
    ui.text(
        Role::Eyebrow,
        "Товары",
        margin + pad,
        top + 14.0,
        palette::MUTED,
    );
    let Some(market) = &model.market else {
        ui.text(
            Role::Body,
            "Рынок недоступен",
            margin + pad,
            top + 44.0,
            palette::MUTED,
        );
        return ui.frame;
    };
    ui.text_right(
        Role::Small,
        &market.offers.len().to_string(),
        left_right - pad,
        top + 14.0,
        palette::FAINT,
    );
    ui.hairline(margin + pad, top + 32.0, left_w - pad * 2.0, palette::LINE);
    if market.offers.is_empty() {
        ui.text(
            Role::Body,
            "Предложений нет",
            margin + pad,
            top + 44.0,
            palette::MUTED,
        );
    }

    let mut row_y = top + 42.0;
    for (index, offer) in market.offers.iter().enumerate() {
        if row_y + 44.0 > bottom - 40.0 {
            break;
        }
        let selected = model.market_selected == index;
        let row = [margin + 8.0, row_y, left_right - 8.0, row_y + 42.0];
        if selected {
            ui.cut_panel(row, palette::ACCENT_FILL, palette::ACCENT);
            ui.rect(
                [row[0], row[1] + 1.0, row[0] + 2.0, row[3] - 1.0],
                palette::ACCENT,
            );
        }
        let name_color = if selected {
            palette::ACCENT_STRONG
        } else {
            palette::INK
        };
        ui.text(
            Role::Body,
            &offer.template_id,
            row[0] + 12.0,
            row_y + 5.0,
            name_color,
        );
        let stock = offer
            .stock
            .map(|stock| stock.to_string())
            .unwrap_or_else(|| "—".to_string());
        ui.text(
            Role::Small,
            &format!(
                "{} · есть {} · склад {}",
                offer.kind, offer.owned_count, stock
            ),
            row[0] + 12.0,
            row_y + 23.0,
            palette::MUTED,
        );
        ui.text_right(
            Role::Body,
            &format!("{} ₡", offer.price),
            row[2] - 12.0,
            row_y + 5.0,
            name_color,
        );
        ui.frame.regions.push(HitRegion {
            rect: row,
            action: OverlayAction::SelectMarketRow { index },
        });
        row_y += 46.0;
    }

    // Правая панель: заказ выбранного товара.
    ui.panel([right_x, top, right_x + right_w, bottom], palette::PANEL);
    ui.text(
        Role::Eyebrow,
        "Заказ",
        right_x + pad,
        top + 14.0,
        palette::MUTED,
    );
    ui.hairline(
        right_x + pad,
        top + 32.0,
        right_w - pad * 2.0,
        palette::LINE,
    );
    let Some(offer) = market.offers.get(model.market_selected) else {
        ui.text(
            Role::Body,
            "Выберите товар",
            right_x + pad,
            top + 44.0,
            palette::MUTED,
        );
        return ui.frame;
    };
    ui.text(
        Role::Heading,
        &offer.template_id,
        right_x + pad,
        top + 44.0,
        palette::INK,
    );
    let row_h = 22.0;
    ui.key_value(
        "Цена",
        &format!("{} ₡", offer.price),
        right_x + pad,
        right_x + right_w - pad,
        top + 72.0,
        top + 72.0 + row_h,
        palette::INK,
    );
    ui.text(
        Role::Eyebrow,
        "Количество",
        right_x + pad,
        top + 106.0,
        palette::MUTED,
    );
    let button_y = top + 124.0;
    let minus_rect = [
        right_x + pad,
        button_y,
        right_x + pad + 32.0,
        button_y + 32.0,
    ];
    ui.cut_panel(minus_rect, palette::PANEL_RAISED, palette::LINE);
    ui.text_center(
        Role::Body,
        "−",
        minus_rect[0] + 16.0,
        button_y + 8.0,
        palette::INK,
    );
    ui.frame.regions.push(HitRegion {
        rect: minus_rect,
        action: OverlayAction::MarketQuantity { delta: -1 },
    });
    ui.text_center(
        Role::Body,
        &model.market_quantity.to_string(),
        right_x + pad + 72.0,
        button_y + 8.0,
        palette::INK,
    );
    let plus_rect = [
        right_x + pad + 112.0,
        button_y,
        right_x + pad + 144.0,
        button_y + 32.0,
    ];
    ui.cut_panel(plus_rect, palette::PANEL_RAISED, palette::LINE);
    ui.text_center(
        Role::Body,
        "+",
        plus_rect[0] + 16.0,
        button_y + 8.0,
        palette::INK,
    );
    ui.frame.regions.push(HitRegion {
        rect: plus_rect,
        action: OverlayAction::MarketQuantity { delta: 1 },
    });

    let quantity = model.market_quantity.max(1);
    let total = offer.price.saturating_mul(i64::from(quantity));
    ui.hairline(
        right_x + pad,
        top + 174.0,
        right_w - pad * 2.0,
        palette::LINE,
    );
    ui.key_value(
        "Итого",
        &format!("{total} ₡"),
        right_x + pad,
        right_x + right_w - pad,
        top + 182.0,
        top + 182.0 + row_h,
        palette::INK,
    );

    let in_stock = offer.stock.is_none_or(|stock| stock >= quantity);
    let affordable = model.credits.is_none_or(|credits| credits >= total);
    let can_buy = offer.can_buy && in_stock && affordable;
    let buy_y = top + 214.0;
    let buy_rect = [right_x + pad, buy_y, right_x + right_w - pad, buy_y + 34.0];
    ui.cut_panel(
        buy_rect,
        if can_buy {
            palette::ACCENT_FILL
        } else {
            palette::PANEL
        },
        if can_buy {
            palette::ACCENT
        } else {
            palette::LINE
        },
    );
    ui.text_center(
        Role::Small,
        &format!("Купить · {total} ₡"),
        (buy_rect[0] + buy_rect[2]) * 0.5,
        buy_y + 9.0,
        if can_buy {
            palette::ACCENT_STRONG
        } else {
            palette::MUTED
        },
    );
    if can_buy {
        ui.frame.regions.push(HitRegion {
            rect: buy_rect,
            action: OverlayAction::BuyItem {
                template_id: offer.template_id.clone(),
            },
        });
    }
    if let Some(instance_id) = offer.sellable_instance_ids.first() {
        let sell_y = buy_y + 44.0;
        let sell_rect = [
            right_x + pad,
            sell_y,
            right_x + right_w - pad,
            sell_y + 34.0,
        ];
        ui.cut_panel(sell_rect, palette::PANEL_RAISED, palette::LINE);
        ui.text_center(
            Role::Small,
            &format!("Продать · {} ₡", offer.sell_price),
            (sell_rect[0] + sell_rect[2]) * 0.5,
            sell_y + 9.0,
            palette::INK,
        );
        ui.frame.regions.push(HitRegion {
            rect: sell_rect,
            action: OverlayAction::SellItem {
                instance_id: instance_id.clone(),
            },
        });
    }
    if !can_buy {
        let reason = if !in_stock {
            "Недостаточно на складе"
        } else if !affordable {
            "Не хватает кредитов"
        } else {
            "Покупка недоступна"
        };
        ui.text(
            Role::Small,
            reason,
            right_x + pad,
            buy_y + 44.0,
            palette::DANGER,
        );
    }

    ui.frame
}

/// Нижний док B8: вкладки станций текущей локации и выход на орбиту.
fn draw_dock(painter: &mut Painter, model: &PresentationModel, width: f32, height: f32) {
    const DOCK_H: f32 = 58.0;
    let y = height - DOCK_H;
    let fonts = painter.fonts;
    let mut ui = Paint::on_frame(&fonts, width, height, std::mem::take(&mut painter.frame));
    let mut items: Vec<(String, OverlayAction, bool)> = model
        .facilities
        .iter()
        .map(|facility| {
            (
                facility.name.to_uppercase(),
                OverlayAction::EnterFacility {
                    facility_id: facility.id.clone(),
                },
                model.current_facility_id.as_deref() == Some(facility.id.as_str()),
            )
        })
        .collect();
    if model.screen == Screen::Facility {
        items.push(("НА ОРБИТУ ↑".to_string(), OverlayAction::Takeoff, false));
    }
    if items.is_empty() {
        painter.frame = ui.frame;
        return;
    }
    ui.rect([0.0, y, width, height], palette::PANEL);
    ui.hairline(0.0, y, width, palette::LINE);
    let slot = width / items.len() as f32;
    let label_y = y + (DOCK_H - fonts.line_height(Role::Small)) * 0.5;
    let mut regions = Vec::with_capacity(items.len());
    for (index, (label, action, active)) in items.into_iter().enumerate() {
        let x0 = slot * index as f32;
        let x1 = x0 + slot;
        if index > 0 {
            ui.rect([x0, y + 14.0, x0 + 1.0, height - 14.0], palette::LINE);
        }
        let color = if active {
            palette::ACCENT_STRONG
        } else {
            palette::INK
        };
        ui.text_center(Role::Small, &label, (x0 + x1) * 0.5, label_y, color);
        if active {
            let center = (x0 + x1) * 0.5;
            ui.accent_tick(center - 16.0, y, 32.0);
        }
        regions.push(HitRegion {
            rect: [x0, y, x1, height],
            action,
        });
    }
    let mut frame = ui.frame;
    // Док поверх текста: клик по вкладке не должен уходить в строки под ним.
    frame.regions.splice(0..0, regions);
    painter.frame = frame;
}

/// Контекстное меню у курсора. Его области ставятся первыми, чтобы клик по
/// пункту не достался элементу под меню.
fn draw_context_menu(ui: &mut Paint<'_>, menu: &ContextMenuView) {
    const ROW_H: f32 = 24.0;
    const MENU_W: f32 = 240.0;
    const PAD: f32 = 6.0;
    let (width, height) = (ui.width(), ui.height());
    let rows = menu.items.len() as f32;
    let h = PAD * 2.0 + rows * ROW_H;
    let x = menu.x.min(width - MENU_W - 8.0).max(8.0);
    let y = menu.y.min(height - h - 8.0).max(8.0);
    ui.cut_panel([x, y, x + MENU_W, y + h], palette::PANEL, palette::ACCENT);
    let mut regions = Vec::new();
    for (index, item) in menu.items.iter().enumerate() {
        let row_y = y + PAD + index as f32 * ROW_H;
        let color = if item.enabled {
            palette::INK
        } else {
            palette::MUTED
        };
        ui.text_middle(
            Role::Small,
            &item.label,
            x + 12.0,
            row_y,
            row_y + ROW_H,
            color,
        );
        if item.enabled {
            regions.push(HitRegion {
                rect: [x, row_y, x + MENU_W, row_y + ROW_H],
                action: OverlayAction::ContextItem { index },
            });
        }
    }
    ui.frame.regions.splice(0..0, regions);
}

const HOVER_W: f32 = 228.0;
const HOVER_PAD: f32 = 10.0;
const HOVER_HEAD_H: f32 = 12.0;
const HOVER_TITLE_H: f32 = 20.0;
const HOVER_LINE_H: f32 = 15.0;
const HOVER_GAP_X: f32 = 12.0;
const HOVER_GAP_Y: f32 = 14.0;

/// Прямоугольник попапа вокруг `anchor`: справа-снизу от курсора; у края
/// окна переворачивается влево/вверх, затем прижимается с полем 8 px.
fn hover_tooltip_rect(anchor: [f32; 2], lines: usize, width: f32, height: f32) -> [f32; 4] {
    let h = HOVER_PAD * 2.0 + HOVER_HEAD_H + HOVER_TITLE_H + lines as f32 * HOVER_LINE_H;
    let mut x = anchor[0] + HOVER_GAP_X;
    if x + HOVER_W > width - 8.0 {
        x = anchor[0] - HOVER_GAP_X - HOVER_W;
    }
    let x = x.min(width - HOVER_W - 8.0).max(8.0);
    let mut y = anchor[1] + HOVER_GAP_Y;
    if y + h > height - 8.0 {
        y = anchor[1] - HOVER_GAP_Y - h;
    }
    let y = y.min(height - h - 8.0).max(8.0);
    [x, y, x + HOVER_W, y + h]
}

/// Всплывающая карточка цели у курсора. В отличие от контекстного меню она
/// не ловит клики — областей нет.
fn draw_hover_tooltip(ui: &mut Paint<'_>, hover: &HoverTargetView) {
    let (width, height) = (ui.width(), ui.height());
    let [x, y, x1, y1] = hover_tooltip_rect(hover.anchor, hover.lines.len(), width, height);
    ui.panel([x, y, x1, y1], palette::PANEL);
    ui.accent_tick(x + 8.0, y, HOVER_W - 16.0);
    ui.text(
        Role::Eyebrow,
        hover.kind.label(),
        x + HOVER_PAD,
        y + HOVER_PAD,
        palette::ACCENT,
    );
    let title = ui.fit(Role::Heading, &hover.title, HOVER_W - HOVER_PAD * 2.0);
    ui.text(
        Role::Heading,
        &title,
        x + HOVER_PAD,
        y + HOVER_PAD + HOVER_HEAD_H,
        palette::INK,
    );
    for (index, line) in hover.lines.iter().enumerate() {
        let line = ui.fit(Role::Small, line, HOVER_W - HOVER_PAD * 2.0);
        ui.text(
            Role::Small,
            &line,
            x + HOVER_PAD,
            y + HOVER_PAD + HOVER_HEAD_H + HOVER_TITLE_H + index as f32 * HOVER_LINE_H,
            palette::MUTED,
        );
    }
}

fn rich_concat(parts: &[&RichTextView]) -> RichTextView {
    let mut segments: Vec<oncraft_client_core::RichTextSegmentView> = Vec::new();
    for part in parts {
        for segment in &part.segments {
            if segment.text.is_empty() {
                continue;
            }
            if let Some(last) = segments.last_mut() {
                if last.token == segment.token && last.bold == segment.bold {
                    last.text.push_str(&segment.text);
                    continue;
                }
            }
            segments.push(segment.clone());
        }
    }
    RichTextView { segments }
}

fn rich_prefixed(prefix: &str, rich: &RichTextView) -> RichTextView {
    let prefix = RichTextView::plain(prefix);
    rich_concat(&[&prefix, rich])
}

struct Painter<'a> {
    fonts: Fonts<'a>,
    width: f32,
    height: f32,
    max_width: f32,
    x: f32,
    y: f32,
    frame: OverlayFrame,
}

impl Painter<'_> {
    fn atlas(&self) -> &GlyphAtlas {
        self.fonts.atlas()
    }

    fn heading(&mut self, text: &str) {
        self.push_text(Role::Heading, text, palette::INK, None);
    }

    fn section(&mut self, text: &str) {
        self.push_text(Role::Eyebrow, text, palette::ACCENT, None);
    }

    fn line(&mut self, text: &str, color: [f32; 4]) {
        self.push_text(Role::Body, text, color, None);
    }

    fn hint(&mut self, text: &str, color: [f32; 4]) {
        self.push_text(Role::Small, text, color, None);
    }

    fn interactive_line(&mut self, text: &str, color: [f32; 4], action: OverlayAction) {
        self.push_text(Role::Body, text, color, Some(action));
    }

    fn push_rich_text(
        &mut self,
        role: Role,
        rich: &RichTextView,
        base: [f32; 4],
        action: Option<OverlayAction>,
    ) {
        for line in crate::b8::wrap_rich(&self.fonts, role, rich, self.max_width) {
            if line.is_empty() {
                continue;
            }
            self.push_rich_line_action(role, &line, base, action.as_ref());
        }
    }

    fn push_rich_line_action(
        &mut self,
        role: Role,
        line: &[RichRun],
        base: [f32; 4],
        action: Option<&OverlayAction>,
    ) {
        let line_height = self.fonts.line_height(role);
        if self.y + line_height > self.height - MARGIN {
            self.frame.truncated = true;
            return;
        }
        if let Some(action) = action {
            self.frame.regions.push(HitRegion {
                rect: [self.x, self.y, self.width - MARGIN, self.y + line_height],
                action: action.clone(),
            });
        }
        crate::b8::append_rich_line(
            &mut self.frame,
            &self.fonts,
            role,
            line,
            [self.x, self.y],
            base,
            self.width,
            self.height,
        );
        let gap = match role {
            Role::Heading => 10.0,
            _ => 6.0,
        };
        self.y += line_height + gap;
    }

    fn push_text(
        &mut self,
        role: Role,
        text: &str,
        color: [f32; 4],
        action: Option<OverlayAction>,
    ) {
        for line in text::wrap_at(
            self.atlas(),
            text,
            self.max_width,
            role.px(),
            self.fonts.tracking(role),
        ) {
            if line.is_empty() {
                continue;
            }
            self.push_line_action(role, &line, color, action.as_ref());
        }
    }

    fn push_line_action(
        &mut self,
        role: Role,
        line: &str,
        color: [f32; 4],
        action: Option<&OverlayAction>,
    ) {
        let value = if role.uppercase() {
            line.to_uppercase()
        } else {
            line.to_string()
        };
        let line_height = self.fonts.line_height(role);
        if self.y + line_height > self.height - MARGIN {
            self.frame.truncated = true;
            return;
        }
        for missing in self.atlas().missing_glyphs_at(&value, role.px()) {
            if !self.frame.missing_glyphs.contains(&missing) {
                self.frame.missing_glyphs.push(missing);
            }
        }
        self.frame.lines.push(value.clone());
        if let Some(action) = action {
            // Строка целиком: клик по любому месту строки, а не только по
            // глифам. Так попадание не зависит от пробелов и кириллицы.
            self.frame.regions.push(HitRegion {
                rect: [self.x, self.y, self.width - MARGIN, self.y + line_height],
                action: action.clone(),
            });
        }

        let color = crate::b8::linear(color);
        for quad in text::layout_at(
            self.atlas(),
            &value,
            [self.x, self.y],
            role.px(),
            self.fonts.tracking(role),
        ) {
            push_quad(
                &mut self.frame.vertices,
                quad,
                color,
                self.width,
                self.height,
            );
        }
        let gap = match role {
            Role::Heading => 10.0,
            _ => 6.0,
        };
        self.y += line_height + gap;
    }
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

    #[test]
    fn selection_panel_has_close_and_background_regions() {
        let atlas = atlas();
        let view = SelectionView {
            title: "hero".to_string(),
            lines: vec![
                "mesh 0 · material 1".to_string(),
                "clip wave 0.42s".to_string(),
            ],
            marker: Some([100.0, 120.0, 300.0, 260.0]),
        };
        let frame = build_selection_overlay(&view, [1280, 720], &atlas);
        assert!(frame.lines.iter().any(|line| line == "hero"));
        assert!(frame.lines.iter().any(|line| line == "mesh 0 · material 1"));
        assert!(!frame.solid.is_empty(), "panel and marker are solid");
        assert_eq!(2, frame.regions.len());
        let close = frame
            .regions
            .iter()
            .find(|region| region.action == OverlayAction::CloseSelection)
            .expect("close region");
        assert_eq!(
            Some(&OverlayAction::CloseSelection),
            hit_test(&frame, close.rect[0] + 1.0, close.rect[1] + 1.0)
        );
        let panel = frame
            .regions
            .iter()
            .find(|region| region.action == OverlayAction::SelectionPanel)
            .expect("panel region");
        assert_eq!(
            Some(&OverlayAction::SelectionPanel),
            hit_test(&frame, panel.rect[0] + 2.0, panel.rect[1] + 2.0)
        );
        assert!(hit_test(&frame, 10.0, 700.0).is_none());
    }

    #[test]
    fn selection_panel_truncates_long_lines() {
        let atlas = atlas();
        let view = SelectionView {
            title: "a very long selection title that cannot fit".to_string(),
            lines: vec!["x".repeat(200)],
            marker: None,
        };
        let frame = build_selection_overlay(&view, [800, 600], &atlas);
        assert!(frame.lines.iter().any(|line| line.ends_with("..")));
        assert!(frame
            .regions
            .iter()
            .any(|region| { region.action == OverlayAction::SelectionPanel }));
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

    const RACE_HUD: &str = r#"{
        "type":"SNAPSHOT","sequence":5,"tick":120,"systemId":"race-demo",
        "worldPhase":"RESOLVING","ships":[],"bodies":[],
        "raceHud":{"speed":10.0,"nextCheckpointId":"cp-2","lapsCompleted":1,
            "lapCount":3,"phase":"RACING","countdownRemainingTicks":0,
            "lastLapTicks":5400,"bestLapTicks":5100,"playerFinished":false,
            "position":2,"totalCars":3}
    }"#;

    #[test]
    fn race_hud_replaces_the_space_cockpit_and_shows_snapshot_values() {
        let frame = build_overlay(&model(RACE_HUD), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "КРУГ"));
        assert!(frame.lines.iter().any(|line| line == "ПОЗИЦИЯ"));
        assert_eq!(
            2,
            frame.lines.iter().filter(|line| *line == "2/3").count(),
            "lap 2/3 and position 2/3 are both shown: {:?}",
            frame.lines
        );
        assert!(frame.lines.iter().any(|line| line == "ЧЕКПОИНТ"));
        assert!(frame.lines.iter().any(|line| line == "cp-2"));
        assert!(frame.lines.iter().any(|line| line == "36"));
        assert!(frame.lines.iter().any(|line| line == "КМ/Ч"));
        assert!(frame.lines.iter().any(|line| line == "85.000"));
        assert!(frame.lines.iter().any(|line| line == "90.000"));
        assert!(frame.regions.is_empty());
        for legacy in ["КОРПУС", "ОРУЖИЕ", "АКТИВНОСТИ", "ТОПЛИВО"] {
            assert!(
                !frame.lines.iter().any(|line| line == legacy),
                "space cockpit leaked into race HUD: {legacy}: {:?}",
                frame.lines
            );
        }
    }

    #[test]
    fn race_hud_shows_countdown_and_finish_banners() {
        let countdown = RACE_HUD
            .replace("\"phase\":\"RACING\"", "\"phase\":\"COUNTDOWN\"")
            .replace(
                "\"countdownRemainingTicks\":0",
                "\"countdownRemainingTicks\":125",
            );
        let frame = build_overlay(&model(&countdown), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "СТАРТ ЧЕРЕЗ"));
        assert!(frame.lines.iter().any(|line| line == "3"));

        let finished = RACE_HUD
            .replace("\"phase\":\"RACING\"", "\"phase\":\"FINISHED\"")
            .replace("\"playerFinished\":false", "\"playerFinished\":true");
        let frame = build_overlay(&model(&finished), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "ФИНИШ"));
    }

    const RPG_HUD: &str = r#"{
        "type":"SNAPSHOT","sequence":8,"tick":240,"systemId":"rpg-demo",
        "worldPhase":"RESOLVING","ships":[],"bodies":[],
        "rpgHud":{"phase":"COMBAT","health":82,"maxHealth":100,"magicka":42,
            "maxMagicka":60,"stamina":76,"maxStamina":100,"compassHeading":12.5,
            "objectiveBearing":-35.0,"objectiveDistance":48.25,
            "locationName":"Thornvale","questTitle":"The Road to Alderwatch",
            "questObjective":"Defeat the Gloamfang raiders",
            "questStep":3,"questStepCount":5,
            "interactionPrompt":"Open the rusted postern",
            "bannerTitle":"Ambush on the King's Road",
            "bannerSubtitle":"Gloamfang raiders block the way",
            "bannerTicksRemaining":120,"viewmodelSwing":0.5,"spellFlash":0.25}
    }"#;

    #[test]
    fn rpg_hud_replaces_the_space_cockpit_and_shows_snapshot_values() {
        let frame = build_overlay(&model(RPG_HUD), [1280, 720], &atlas());
        for expected in [
            "Thornvale",
            "БОЙ",
            "ЗАДАНИЕ 3 / 5",
            "The Road to Alderwatch",
            "Defeat the Gloamfang raiders",
            "ЗДОРОВЬЕ",
            "82/100",
            "МАГИЯ",
            "42/60",
            "ВЫНОСЛИВОСТЬ",
            "76/100",
            "48 М",
            "[E] Open the rusted postern",
            "Ambush on the King's Road",
            "Gloamfang raiders block the way",
            "N",
            "E",
        ] {
            assert!(
                frame.lines.iter().any(|line| line == expected),
                "missing {expected:?}: {:?}",
                frame.lines
            );
        }
        assert!(frame.regions.is_empty());
        for legacy in ["КОРПУС", "ОРУЖИЕ", "АКТИВНОСТИ", "ТОПЛИВО", "КРУГ"]
        {
            assert!(
                !frame.lines.iter().any(|line| line == legacy),
                "legacy HUD leaked into RPG HUD: {legacy}: {:?}",
                frame.lines
            );
        }
    }

    #[test]
    fn rpg_hud_shows_complete_and_defeated_banners() {
        let complete = RPG_HUD.replace("\"phase\":\"COMBAT\"", "\"phase\":\"COMPLETE\"");
        let frame = build_overlay(&model(&complete), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "АЛЬДЕРВОТЧ"));
        assert!(frame.lines.iter().any(|line| line == "ЗАВЕРШЕНО"));

        let defeated = RPG_HUD.replace("\"phase\":\"COMBAT\"", "\"phase\":\"DEFEATED\"");
        let frame = build_overlay(&model(&defeated), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "ПОРАЖЕНИЕ"));
    }

    const IRON_YARD_PLAYING: &str = r##"{
        "type":"SNAPSHOT","sequence":9,"tick":300,"systemId":"iron-yard",
        "worldPhase":"RESOLVING","ships":[],"bodies":[],
        "ironYardHud":{
            "state":"playing","mode":"test","selectedCar":7,"category":3,
            "angleDegrees":-42.5,"status":"#76  /  REDLINE",
            "specText":"Дрэг · V8   /   1380 кг   /   212 км/ч",
            "speedKmh":128,"gear":"D4","nos":43.0,"boosting":true,
            "timer":"1:12","heatLabel":"РАУНД 2 / 3",
            "signal":"","signalSub":"","signalCountdown":0,
            "stats":"#76  /  5 из 9   •   74%",
            "damage":"Мотор 92% · Подвеска 88% · Потери 26",
            "tireWarn":"Переднее Л: 42%","hpFraction":0.74,
            "rankTitle":"ОБЩИЙ ЗАЧЁТ",
            "rankRows":[
                {"place":1,"car":3,"name":"HEARSE","hp":80.0,"wrecked":false,
                    "score":120,"total":420.0,"player":false},
                {"place":2,"car":7,"name":"REDLINE","hp":74.0,"wrecked":false,
                    "score":90,"total":370.5,"player":true}
            ],
            "radar":[
                {"car":7,"x":50.0,"y":50.0,"player":true,"danger":false,"visible":true},
                {"car":4,"x":62.5,"y":40.0,"player":false,"danger":true,"visible":true}
            ],
            "soundLabel":"Звук: вкл","kickLabel":"Тряска: вкл","recoil":true,
            "velocityKmh":45,"angleTest":0,"againLabel":"Ещё раз"
        }
    }"##;

    #[test]
    fn iron_yard_playing_hud_replaces_the_space_cockpit_and_shows_snapshot_values() {
        let frame = build_overlay(&model(IRON_YARD_PLAYING), [1280, 720], &atlas());
        for expected in [
            "IRON YARD  /  ЗАЕЗД",
            "#76  /  5 из 9   •   74%",
            "Мотор 92% · Подвеска 88% · Потери 26",
            "Переднее Л: 42%",
            "РАУНД 2 / 3",
            "1:12",
            "128",
            "КМ/Ч",
            "ПЕРЕДАЧА D4",
            "N2O 43%  ///",
            "РАДАР",
            "ОБЩИЙ ЗАЧЁТ",
            " 1. HEARSE  420",
            ">2. REDLINE  370.5",
        ] {
            assert!(
                frame.lines.iter().any(|line| line == expected),
                "missing {expected:?}: {:?}",
                frame.lines
            );
        }
        assert!(frame.regions.is_empty());
        assert!(!frame.solid.is_empty());
        for legacy in ["КОРПУС", "ОРУЖИЕ", "АКТИВНОСТИ", "ТОПЛИВО", "КРУГ"]
        {
            assert!(
                !frame.lines.iter().any(|line| line == legacy),
                "space cockpit leaked into IRON YARD HUD: {legacy}: {:?}",
                frame.lines
            );
        }

        let countdown = IRON_YARD_PLAYING
            .replace("\"signal\":\"\"", "\"signal\":\"3\"")
            .replace("\"signalCountdown\":0", "\"signalCountdown\":3");
        let frame = build_overlay(&model(&countdown), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "3"));

        let paused = IRON_YARD_PLAYING
            .replace("\"state\":\"playing\"", "\"state\":\"paused\"")
            .replace(
                "\"againLabel\":\"Ещё раз\"",
                "\"againLabel\":\"Продолжить\"",
            )
            .replace(
                "\"velocityKmh\":45",
                "\"velocityKmh\":45,\"message\":\"Пауза\"",
            );
        let frame = build_overlay(&model(&paused), [1280, 720], &atlas());
        assert_eq!(
            frame
                .lines
                .iter()
                .filter(|line| line.as_str() == "Пауза")
                .count(),
            1,
            "pause title must not be duplicated by message subtitle: {:?}",
            frame.lines
        );
        assert!(frame.lines.iter().any(|line| line == "РАУНД 2 / 3"));
        let boosting = IRON_YARD_PLAYING
            .replace(
                "\"nos\":43.0,\"boosting\":true",
                "\"nos\":100.0,\"boosting\":true",
            )
            .replace("\"gear\":\"D4\"", "\"gear\":\"D6\"");
        let bframe = build_overlay(&model(&boosting), [1280, 720], &atlas());
        assert!(
            bframe.lines.iter().any(|line| line == "N2O 100%  ///"),
            "full N2O boost indicator must fit without ellipsis: {:?}",
            bframe.lines
        );
        assert!(bframe.lines.iter().any(|line| line == "ПЕРЕДАЧА D6"));
        let atlas_val = atlas();
        let fonts = Fonts::new(&atlas_val);
        let nw = fonts.measure(Role::Small, "N2O 100%  ///");
        let gw = fonts.measure(Role::Small, "ПЕРЕДАЧА D6");
        assert!(
            nw <= 98.0 && gw <= 98.0,
            "labels must fit 98px budgets: {nw} {gw}"
        );
        // Inner width rr - rx = 206; measured sum must leave >10px gap.
        assert!(
            nw + gw < 196.0,
            "measured N2O+gear width leaves too little gap: {nw} {gw}"
        );
        let lh_display = fonts.line_height(Role::Display);
        assert!(
            24.0 + lh_display <= 64.0,
            "N2O row must sit below Display speed line: lh={lh_display}"
        );

        assert!(frame.lines.iter().any(|line| line == "Продолжить"));
        assert!(frame.regions.iter().any(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id == "iron_yard" && payload.as_deref() == Some("back"))));
    }

    const IRON_YARD_SHOP: &str = r##"{
        "type":"SNAPSHOT","sequence":2,"tick":0,"systemId":"iron-yard",
        "worldPhase":"RESOLVING","ships":[],"bodies":[],
        "ironYardHud":{
            "state":"menu","mode":"shop","selectedCar":7,"category":0,
            "angleDegrees":42.0,"status":"#76  /  REDLINE",
            "specText":"Дрэг · V8   /   1380 кг   /   212 км/ч",
            "hint":"W/S — выбор","note":"Потяни за машину, чтобы повернуть",
            "optionIndex":"03 / 10","paintVisible":true,"paintValue":"#c43421",
            "testLabel":"Краш-тест","againLabel":"Ещё раз",
            "specBars":[
                {"label":"Мощность","fraction":0.75,"value":"212 км/ч"},
                {"label":"Сцепление","fraction":0.5,"value":"0.88"}
            ],
            "presetActive":[false,true,false],
            "options":[
                {"index":0,"label":"Эмаль кузова","swatch":"#f0442b","chosen":true},
                {"index":1,"label":"Золотой","swatch":"#ffc128","chosen":false}
            ],
            "soundLabel":"Звук: вкл","kickLabel":"Тряска: вкл"
        }
    }"##;

    #[test]
    fn iron_yard_shop_overlay_shows_garage_options_and_stats() {
        let frame = build_overlay(&model(IRON_YARD_SHOP), [1280, 720], &atlas());
        for expected in [
            "IRON YARD  /  ГАРАЖ",
            "#76  /  REDLINE",
            "Дрэг · V8   /   1380 кг   /   212 км/ч",
            "Мощность",
            "212 км/ч",
            "Сцепление",
            "0.88",
            "03 / 10",
            "Цвет: #c43421",
            "Потяни за машину, чтобы повернуть",
            "W/S — выбор",
            "* Эмаль кузова",
            "Золотой",
            "Звук: вкл",
        ] {
            let found = frame
                .lines
                .iter()
                .any(|line| line == expected || line.contains(expected.trim()));
            assert!(found, "missing {expected:?}: {:?}", frame.lines);
        }
        assert!(frame.lines.iter().any(|line| line.contains("Краш-тест")));
        assert!(
            frame.lines.iter().any(|line| line.contains("Пресет 2")),
            "preset buttons missing"
        );
        assert!(!frame.regions.is_empty());
        let tune_region = frame
            .regions
            .iter()
            .find(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id == "iron_yard" && payload.as_deref() == Some("tune:0:1")))
            .expect("tune option region");
        let cxr = (tune_region.rect[0] + tune_region.rect[2]) * 0.5;
        let cyr = (tune_region.rect[1] + tune_region.rect[3]) * 0.5;
        assert!(
            matches!(hit_test(&frame, cxr, cyr), Some(OverlayAction::UiAction { payload, .. }) if payload.as_deref() == Some("tune:0:1"))
        );
        for legacy in ["КОРПУС", "ОРУЖИЕ", "АКТИВНОСТИ", "ТОПЛИВО", "КРУГ"]
        {
            assert!(!frame.lines.iter().any(|line| line == legacy));
        }
    }

    const IRON_YARD_LAB: &str = r##"{
        "type":"SNAPSHOT","sequence":3,"tick":220,"systemId":"iron-yard",
        "worldPhase":"RESOLVING","ships":[],"bodies":[],
        "ironYardHud":{
            "state":"menu","mode":"inspect","selectedCar":7,"category":0,
            "angleDegrees":-137.5,"status":"ЛОБ · Потери: 12 · Осталось 88%",
            "specText":"Дрэг · V8   /   1380 кг   /   212 км/ч",
            "testLabel":"Мастерская","againLabel":"Ещё раз",
            "heatLabel":"РАУНД 1 / 3","hpFraction":0.88,
            "labVisible":true,
            "labInfo":"№ 1 · Передок · 45 км/ч по нормали",
            "labText":"Зоны: нагрузка в баллах · Мощность 89% · Отрыв: Заднее Л · Узлов на петлях: 4 · Крепления Л / П: Перед 75% / 100% · Зад 100% / 70% · Смятие нос / корма: 8 / 6 см",
            "labZones":[
                {"key":"FL","label":"ПЛ","damage":0.5,"text":"ПЛ 5"},
                {"key":"F","label":"НОС","damage":1.2,"text":"НОС 12"},
                {"key":"","label":"ЦЕНТР","damage":0.0,"text":"ЦЕНТР"}
            ],
            "rubber":[
                {"key":"FL","label":"ПЛ","pressure":0.0,"text":"ОТРЫВ","flat":true},
                {"key":"FR","label":"ПП","pressure":0.42,"text":"42%","flat":true}
            ],
            "strikeEnabled":true,
            "soundLabel":"Звук: вкл","kickLabel":"Тряска: вкл"
        }
    }"##;

    #[test]
    fn iron_yard_lab_overlay_shows_damage_zones_rubber_and_strike_state() {
        let frame = build_overlay(&model(IRON_YARD_LAB), [1280, 720], &atlas());
        for expected in [
            "IRON YARD  /  ЛАБОРАТОРИЯ",
            "ЛОБ · Потери: 12 · Осталось 88%",
            "Дрэг · V8   /   1380 кг   /   212 км/ч",
            "№ 1 · Передок · 45 км/ч по нормали",
            "ПЛ 5",
            "НОС 12",
            "ЦЕНТР",
            "ПЛ: ОТРЫВ   ПП: 42%",
            "Удар доступен",
            "ЗВУК: ВКЛ   ТРЯСКА: ВКЛ",
        ] {
            let found = frame.lines.iter().any(|line| line == expected);
            assert!(found, "missing {expected:?}: {:?}", frame.lines);
        }
        assert!(frame
            .lines
            .iter()
            .any(|line| line.starts_with("Зоны: нагрузка в баллах")));
        assert!(frame.lines.iter().any(|line| line == "РАУНД 1 / 3"));
        assert!(
            frame
                .lines
                .iter()
                .any(|line| line.contains("Крепления Л / П") && !line.ends_with('…')),
            "mount text must not be truncated: {:?}",
            frame.lines
        );
        assert!(
            frame
                .lines
                .iter()
                .any(|line| line.contains("Смятие нос / корма: 8 / 6 см")),
            "crush text tail must be visible without ellipsis: {:?}",
            frame.lines
        );

        let disabled = IRON_YARD_LAB.replace("\"strikeEnabled\":true", "\"strikeEnabled\":false");
        let frame = build_overlay(&model(&disabled), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "Удар недоступен"));
    }

    const IRON_YARD_OVER: &str = r##"{
        "type":"SNAPSHOT","sequence":4,"tick":7200,"systemId":"iron-yard",
        "worldPhase":"RESOLVING","ships":[],"bodies":[],
        "ironYardHud":{
            "state":"over","mode":"test","selectedCar":7,"category":0,
            "message":"Раунд 1 / 3 · Победа",
            "summary":"Выбивания: 2 · Очки: +510 · Всего: 870.5",
            "againLabel":"Следующий раунд →",
            "board":[
                {"place":1,"car":7,"name":"REDLINE","hp":74.0,"wrecked":false,
                    "score":510,"total":870.5,"player":true},
                {"place":2,"car":2,"name":"BISON","hp":0.0,"wrecked":true,
                    "score":300,"total":500.0,"player":false}
            ],
            "boardText":"1 | REDLINE | +510 | 870.5 | mine",
            "soundLabel":"Звук: вкл","kickLabel":"Тряска: вкл"
        }
    }"##;

    #[test]
    fn iron_yard_result_overlay_shows_message_board_and_again_label() {
        let frame = build_overlay(&model(IRON_YARD_OVER), [1280, 720], &atlas());
        for expected in [
            "IRON YARD  /  РЕЗУЛЬТАТ",
            "Раунд 1 / 3 · Победа",
            "Выбивания: 2 · Очки: +510 · Всего: 870.5",
            "> 1. REDLINE  +510  всего 870.5",
            "  2. BISON  +300  всего 500 x",
        ] {
            assert!(
                frame.lines.iter().any(|line| line == expected),
                "missing {expected:?}: {:?}",
                frame.lines
            );
        }
        assert!(frame
            .lines
            .iter()
            .any(|line| line.contains("Следующий раунд")));
        assert!(frame.lines.iter().any(|line| line == "В гараж"));
        assert!(frame.regions.iter().any(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id == "iron_yard" && payload.as_deref() == Some("again"))));
        let back = frame
            .regions
            .iter()
            .find(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id == "iron_yard" && payload.as_deref() == Some("back")))
            .expect("back hit region");
        let again = frame
            .regions
            .iter()
            .find(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id == "iron_yard" && payload.as_deref() == Some("again")))
            .expect("again hit region");
        assert!(
            back.rect[2] <= again.rect[0],
            "back and again hit rects must not overlap: {:?} {:?}",
            back.rect,
            again.rect
        );
        let bcx = (back.rect[0] + back.rect[2]) * 0.5;
        let bcy = (back.rect[1] + back.rect[3]) * 0.5;
        let acx = (again.rect[0] + again.rect[2]) * 0.5;
        let acy = (again.rect[1] + again.rect[3]) * 0.5;
        assert!(
            matches!(hit_test(&frame, bcx, bcy), Some(OverlayAction::UiAction { id, payload }) if id == "iron_yard" && payload.as_deref() == Some("back"))
        );
        assert!(
            matches!(hit_test(&frame, acx, acy), Some(OverlayAction::UiAction { id, payload }) if id == "iron_yard" && payload.as_deref() == Some("again"))
        );
    }

    #[test]
    fn iron_yard_result_overlay_without_again_label_still_offers_garage() {
        let json = IRON_YARD_OVER.replace(
            "\"againLabel\":\"Следующий раунд →\"",
            "\"againLabel\":\"\"",
        );
        let frame = build_overlay(&model(&json), [1280, 720], &atlas());
        let back = frame
            .regions
            .iter()
            .find(|r| matches!(&r.action, OverlayAction::UiAction { id, payload } if id == "iron_yard" && payload.as_deref() == Some("back")))
            .expect("back hit region must exist even with empty againLabel");
        assert!(back.rect[3] <= 720.0 - 16.0 - 10.0);
        let panel_bottom = back.rect[3] + 10.0;
        assert!(
            panel_bottom <= 720.0 - 16.0,
            "panel bottom must stay inside screen: {panel_bottom}"
        );
    }

    #[test]
    fn snapshot_without_race_hud_keeps_the_space_cockpit() {
        let frame = build_overlay(&fixture(), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "КОРПУС"));
        assert!(!frame.lines.iter().any(|line| line == "СКОРОСТЬ"));
    }

    #[test]
    fn fixture_overlay_shows_system_vitals_weapons_and_activity() {
        let frame = build_overlay(&fixture(), [1280, 720], &atlas());
        assert!(frame.lines[0].starts_with("СИСТЕМА "));
        assert!(frame.lines.iter().any(|line| line == "СИСТЕМА SOL"));
        assert!(frame.lines.iter().any(|line| line.starts_with("₡ 1000")));
        assert!(frame.lines.iter().any(|line| line.contains("ТРЮМ")));
        assert!(frame.lines.iter().any(|line| line == "КОРПУС"));
        assert!(frame.lines.iter().any(|line| line == "200/200"));
        assert!(frame.lines.iter().any(|line| line == "ЩИТ"));
        assert!(frame.lines.iter().any(|line| line == "10%"));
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
    fn hover_tooltip_sits_by_the_cursor_without_stealing_clicks() {
        let rect = hover_tooltip_rect([400.0, 300.0], 2, 900.0, 600.0);
        assert_eq!([412.0, 314.0, 640.0, 396.0], rect);

        // У правого нижнего края попап переворачивается влево и вверх.
        let flipped = hover_tooltip_rect([880.0, 580.0], 2, 900.0, 600.0);
        assert_eq!([640.0, 484.0, 868.0, 566.0], flipped);

        let mut model = model(FUEL_IN_SPACE);
        model.hover = Some(oncraft_client_core::HoverTargetView {
            anchor: [400.0, 300.0],
            kind: oncraft_client_core::HoverKind::Ship,
            title: "raider".to_string(),
            lines: vec!["КОРПУС 80/100".to_string(), "ЩИТ 40/60 · 25%".to_string()],
        });
        let frame = build_space_hud(&model, [900, 600], &atlas());
        assert!(frame.lines.iter().any(|line| line == "КОРАБЛЬ"));
        assert!(frame.lines.iter().any(|line| line == "raider"));
        assert!(frame.lines.iter().any(|line| line == "КОРПУС 80/100"));
        assert!(
            frame.regions.is_empty(),
            "попап не должен перехватывать клики: {:?}",
            frame.regions
        );
    }

    #[test]
    fn context_menu_replaces_the_hover_tooltip() {
        let mut model = model(FUEL_IN_SPACE);
        model.hover = Some(oncraft_client_core::HoverTargetView {
            anchor: [400.0, 300.0],
            kind: oncraft_client_core::HoverKind::Body,
            title: "haven".to_string(),
            lines: vec!["ПЛАНЕТА".to_string(), "ПОСАДКА ДОСТУПНА".to_string()],
        });
        model.context_menu = Some(oncraft_client_core::ContextMenuView {
            x: 400.0,
            y: 300.0,
            items: vec![oncraft_client_core::ContextItemView {
                label: "Курс".to_string(),
                enabled: true,
            }],
        });
        let frame = build_space_hud(&model, [900, 600], &atlas());
        assert!(
            !frame.lines.iter().any(|line| line == "ПОСАДКА ДОСТУПНА"),
            "под открытым меню попап скрыт: {:?}",
            frame.lines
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

    const FUEL_IN_SPACE: &str = r#"{
        "type":"SNAPSHOT","sequence":11,"tick":110,"systemId":"sol",
        "worldPhase":"PLANNING","ships":[],"bodies":[],
        "location":{"kind":"SPACE","systemId":"sol"},
        "interaction":{"credits":200,
            "fuel":{"amount":4,"capacity":20,"refuelCost":144,"canRefuel":false}}
    }"#;

    const FUEL_AT_SPACEPORT: &str = r#"{
        "type":"SNAPSHOT","sequence":12,"tick":120,"systemId":"sol",
        "worldPhase":"PLANNING","ships":[],"bodies":[],
        "location":{"kind":"FACILITY","systemId":"sol","planetId":"earth",
            "facilityId":"spaceport"},
        "interaction":{"credits":CREDITS,
            "fuel":{"amount":4,"capacity":20,"refuelCost":144,"canRefuel":true}}
    }"#;

    #[test]
    fn fuel_is_a_percent_in_the_cockpit() {
        let frame = build_overlay(&model(FUEL_IN_SPACE), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line == "ТОПЛИВО"));
        assert!(frame.lines.iter().any(|line| line == "20%"));
    }

    #[test]
    fn refuel_is_a_click_at_a_spaceport_when_affordable() {
        let json = FUEL_AT_SPACEPORT.replace("CREDITS", "200");
        let frame = build_overlay(&model(&json), [1280, 720], &atlas());
        assert!(frame
            .regions
            .iter()
            .any(|region| region.action == OverlayAction::Refuel));
    }

    #[test]
    fn refuel_is_not_clickable_without_credits() {
        let json = FUEL_AT_SPACEPORT.replace("CREDITS", "100");
        let frame = build_overlay(&model(&json), [1280, 720], &atlas());
        assert!(!frame
            .regions
            .iter()
            .any(|region| region.action == OverlayAction::Refuel));
        assert!(frame
            .lines
            .iter()
            .any(|line| line.starts_with("ЗАПРАВИТЬСЯ")));
    }

    const FACILITY_DOCK: &str = r#"{
        "type":"SNAPSHOT","sequence":13,"tick":130,"systemId":"sol",
        "worldPhase":"PLANNING","ships":[],"bodies":[],
        "location":{"kind":"FACILITY","systemId":"sol","planetId":"earth",
            "facilityId":"market",
            "facilities":[
                {"id":"spaceport","name":"Космопорт","kind":"SPACEPORT"},
                {"id":"market","name":"Рынок","kind":"MARKET"}
            ]},
        "interaction":{"credits":500}
    }"#;

    const SHIP_SCREEN: &str = r#"{
        "type":"SNAPSHOT","sequence":14,"tick":140,"systemId":"sol",
        "worldPhase":"PLANNING","bodies":[],
        "ships":[{"id":"player","player":true,"position":{"x":0.0,"y":0.0},
            "heading":0.0,"speed":0.0,"hullHp":150,"maxHullHp":200,
            "shieldHp":0,"maxShieldHp":0,"modelId":"mk1",
            "modules":[
                {"slotIndex":0,"moduleId":"laser_mk1","enabled":true,"energyAllocation":100},
                {"slotIndex":1,"moduleId":"shield_mk1","enabled":false,"energyAllocation":50,"broken":true}
            ]}],
        "location":{"kind":"SPACE","systemId":"sol"}
    }"#;

    #[test]
    fn ship_screen_lists_slots_and_shows_the_selected_module() {
        let mut model = model(SHIP_SCREEN);
        model.ship_screen_open = true;
        model.selected_slot = Some(1);
        let frame = build_overlay(&model, [1280, 720], &atlas());

        assert!(frame.lines.iter().any(|line| line == "СЛОТЫ"));
        assert!(frame.lines.iter().any(|line| line == "laser_mk1"));
        assert!(frame.lines.iter().any(|line| line == "shield_mk1"));
        assert!(
            frame.lines.iter().any(|line| line.contains("сломан")),
            "{:?}",
            frame.lines
        );
        assert_eq!(
            vec![0, 1],
            frame
                .regions
                .iter()
                .filter_map(|region| match region.action {
                    OverlayAction::SelectSlot { slot_index } => Some(slot_index),
                    _ => None,
                })
                .collect::<Vec<_>>()
        );
    }

    const MARKET_SCREEN: &str = r#"{
        "type":"SNAPSHOT","sequence":15,"tick":150,"systemId":"sol",
        "worldPhase":"PLANNING","ships":[],"bodies":[],
        "location":{"kind":"FACILITY","systemId":"sol","facilityId":"market"},
        "interaction":{"credits":200,"market":{"offers":[
            {"templateId":"laser_mk1","kind":"module","price":50,"ownedCount":1,
             "canBuy":true,"stock":4,"sellPrice":25,"sellableInstanceIds":["inst-1"]}
        ]}}
    }"#;

    #[test]
    fn market_screen_shows_offers_total_and_actions() {
        let mut model = model(MARKET_SCREEN);
        model.market_screen_open = true;
        model.market_selected = 0;
        model.market_quantity = 2;
        let frame = build_overlay(&model, [1280, 720], &atlas());

        assert!(frame.lines.iter().any(|line| line == "ТОВАРЫ"));
        assert!(frame.lines.iter().any(|line| line == "laser_mk1"));
        assert!(frame.lines.iter().any(|line| line == "Итого"));
        assert!(frame.lines.iter().any(|line| line == "100 ₡"));
        assert!(frame
            .regions
            .iter()
            .any(|region| region.action == OverlayAction::SelectMarketRow { index: 0 }));
        assert!(frame.regions.iter().any(|region| matches!(
            region.action,
            OverlayAction::MarketQuantity { delta } if delta == 1
        )));
        assert!(frame
            .regions
            .iter()
            .any(|region| matches!(region.action, OverlayAction::BuyItem { .. })));
    }

    #[test]
    fn facility_dock_has_a_tab_per_facility_and_takeoff() {
        let frame = build_overlay(&model(FACILITY_DOCK), [1280, 720], &atlas());
        // Станции есть и в правом списке, и в нижнем доке: проверяем набор.
        let tabs: std::collections::BTreeSet<&str> = frame
            .regions
            .iter()
            .filter_map(|region| match &region.action {
                OverlayAction::EnterFacility { facility_id } => Some(facility_id.as_str()),
                _ => None,
            })
            .collect();
        assert_eq!(
            vec!["market", "spaceport"],
            tabs.into_iter().collect::<Vec<_>>()
        );
        assert!(frame
            .regions
            .iter()
            .any(|region| region.action == OverlayAction::Takeoff));
    }

    #[test]
    fn context_menu_items_are_clickable_only_when_enabled_and_win_the_hit_test() {
        let mut model = model(FUEL_IN_SPACE);
        model.context_menu = Some(oncraft_client_core::ContextMenuView {
            x: 300.0,
            y: 300.0,
            items: vec![
                oncraft_client_core::ContextItemView {
                    label: "Атаковать".into(),
                    enabled: true,
                },
                oncraft_client_core::ContextItemView {
                    label: "Посадка".into(),
                    enabled: false,
                },
            ],
        });
        let frame = build_overlay(&model, [1280, 720], &atlas());

        assert!(frame.lines.iter().any(|line| line == "Атаковать"));
        let clickable: Vec<usize> = frame
            .regions
            .iter()
            .filter_map(|region| match region.action {
                OverlayAction::ContextItem { index } => Some(index),
                _ => None,
            })
            .collect();
        assert_eq!(vec![0], clickable);
        assert_eq!(
            Some(&OverlayAction::ContextItem { index: 0 }),
            hit_test(&frame, 310.0, 315.0)
        );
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
        assert!(frame.lines.iter().any(|line| line.contains("ХОД 12")));
        assert!(frame.lines.iter().any(|line| line == "ЦЕЛЬ"));
        assert!(frame.lines.iter().any(|line| line == "npc-1"));
        assert!(frame.lines.iter().any(|line| line == "ТИКИ 4/10"));
        assert!(frame.lines.iter().any(|line| line == "ОРУЖИЕ 1/1"));
    }

    #[test]
    fn planning_has_no_combat_lines() {
        let frame = build_overlay(&fixture(), [1280, 720], &atlas());
        assert!(frame.lines.iter().any(|line| line.contains("ХОД —")));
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
            frame
                .vertices
                .iter()
                .any(|vertex| vertex.color == crate::b8::linear(palette::FAINT)),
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
            rich_title: oncraft_client_core::RichTextView::plain(id),
            rich_body: oncraft_client_core::RichTextView::default(),
            rich_objective: None,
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

    #[test]
    fn iron_yard_hit_regions_stay_in_bounds_and_never_overlap() {
        let playing_json =
            IRON_YARD_PLAYING.replace("\"state\":\"playing\"", "\"state\":\"paused\"");
        let playing_race = model(IRON_YARD_PLAYING);
        let playing_paused = model(&playing_json);
        for frame in [
            build_overlay(&model(IRON_YARD_SHOP), [1280, 720], &atlas()),
            build_overlay(&model(IRON_YARD_LAB), [1280, 720], &atlas()),
            build_overlay(&model(IRON_YARD_OVER), [1280, 720], &atlas()),
            build_overlay(&playing_race, [1280, 720], &atlas()),
            build_overlay(&playing_paused, [1280, 720], &atlas()),
        ] {
            for (i, r1) in frame.regions.iter().enumerate() {
                assert!(
                    r1.rect[0] >= 0.0
                        && r1.rect[1] >= 0.0
                        && r1.rect[2] <= 1280.0
                        && r1.rect[3] <= 720.0,
                    "out of bounds: {:?}",
                    r1.rect
                );
                assert!(r1.rect[2] > r1.rect[0] && r1.rect[3] > r1.rect[1]);
                for r2 in frame.regions.iter().skip(i + 1) {
                    let overlap_x =
                        (r1.rect[2].min(r2.rect[2]) - r1.rect[0].max(r2.rect[0])).max(0.0);
                    let overlap_y =
                        (r1.rect[3].min(r2.rect[3]) - r1.rect[1].max(r2.rect[1])).max(0.0);
                    assert!(
                        overlap_x <= 0.0 || overlap_y <= 0.0,
                        "overlapping regions: {:?} vs {:?}",
                        r1.rect,
                        r2.rect
                    );
                }
            }
        }
    }

    #[test]
    fn iron_yard_custom_paint_palette_has_24_valid_clickable_actions() {
        let palette = paint_swatch_palette();
        assert_eq!(24, palette.len());
        let unique: std::collections::BTreeSet<&String> = palette.iter().collect();
        assert_eq!(
            24,
            unique.len(),
            "all 24 swatch hex colors must be distinct"
        );
        for hex in &palette {
            assert_eq!(7, hex.len());
            assert!(hex.starts_with('#'));
            assert!(hex[1..].bytes().all(|b| b.is_ascii_hexdigit()));
            assert!(hex_overlay_color(hex).is_some());
        }

        let frame = build_overlay(&model(IRON_YARD_SHOP), [1280, 720], &atlas());
        let paint_regions: Vec<_> = frame.regions.iter().filter(|r| {
            matches!(&r.action, OverlayAction::UiAction { id, payload } if id == "iron_yard" && payload.as_deref().is_some_and(|p| p.starts_with("paint:#")))
        }).collect();
        assert_eq!(24, paint_regions.len());
        for region in paint_regions {
            let x = (region.rect[0] + region.rect[2]) * 0.5;
            let y = (region.rect[1] + region.rect[3]) * 0.5;
            assert_eq!(Some(&region.action), hit_test(&frame, x, y));
        }
    }
}
