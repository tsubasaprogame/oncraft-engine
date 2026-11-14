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
use oncraft_client_core::{PresentationModel, Screen};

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

/// Готовый кадр оверлея.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct OverlayFrame {
    pub vertices: Vec<OverlayVertex>,
    /// Строки в порядке отрисовки — для тестов и диагностики.
    pub lines: Vec<String>,
    /// Символы, для которых в атласе не нашлось глифа.
    pub missing_glyphs: Vec<char>,
    /// Текст не поместился по высоте и не был нарисован.
    pub truncated: bool,
}

const MARGIN: f32 = 24.0;
const LINE_GAP: f32 = 4.0;

const PRIMARY: [f32; 4] = [0.95, 0.97, 1.0, 1.0];
const MUTED: [f32; 4] = [0.68, 0.74, 0.84, 0.9];
const WARNING: [f32; 4] = [1.0, 0.78, 0.42, 1.0];
const DISABLED: [f32; 4] = [0.52, 0.56, 0.63, 0.75];

/// Построить оверлей для кадра.
pub fn build_overlay(
    model: &PresentationModel,
    size: [u32; 2],
    atlas: &GlyphAtlas,
) -> OverlayFrame {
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
    if let Some(credits) = model.credits {
        painter.line(&format!("КРЕДИТЫ: {credits}"), MUTED);
    } else {
        painter.line("КРЕДИТЫ: —", MUTED);
    }
    if let Some(name) = &model.player_name {
        painter.line(&format!("ПИЛОТ: {name}"), MUTED);
    }

    if let Some(dialogue) = &model.dialogue {
        painter.heading(&format!("ДИАЛОГ: {}", dialogue.title));
        painter.line(&format!("{}: {}", dialogue.speaker, dialogue.body), PRIMARY);
        for (index, choice) in dialogue.choices.iter().enumerate() {
            let color = if choice.enabled { PRIMARY } else { DISABLED };
            painter.line(&format!("{}. {}", index + 1, choice.text), color);
        }
        if dialogue.terminal {
            painter.line("ЗАВЕРШЕНИЕ ДИАЛОГА", MUTED);
        }
    }

    if model.empty_activities() {
        painter.line("АКТИВНОСТЕЙ НЕТ", WARNING);
    } else {
        for activity in &model.activities {
            painter.line(
                &format!("{} — {}", activity.title, activity_label(activity.status)),
                if activity.ready_to_turn_in {
                    WARNING
                } else {
                    PRIMARY
                },
            );
        }
    }

    if let Some(market) = &model.market {
        painter.line(
            &format!("РЫНОК: {} предложений", market.offers.len()),
            MUTED,
        );
    }

    painter.frame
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
        self.push_text(text, color);
    }

    fn push_text(&mut self, text: &str, color: [f32; 4]) {
        for line in text::wrap(self.atlas, text, self.max_width) {
            if line.is_empty() {
                continue;
            }
            self.push_line(&line, color);
        }
    }

    fn push_line(&mut self, line: &str, color: [f32; 4]) {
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
    use oncraft_protocol::{decode_server_line, RenderServerMessage};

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
    fn fixture_overlay_shows_screen_credits_pilot_and_activity() {
        let frame = build_overlay(&fixture(), [1280, 720], &atlas());
        assert!(frame.lines[0].starts_with("ЭКРАН: "));
        assert!(frame.lines.iter().any(|line| line == "КРЕДИТЫ: 1000"));
        assert!(frame.lines.iter().any(|line| line == "ПИЛОТ: Ranger"));
        assert!(
            frame
                .lines
                .iter()
                .any(|line| line.contains("Стенд механик") && line.contains("АКТИВНА")),
            "activity line missing: {:?}",
            frame.lines
        );
        assert!(
            frame.missing_glyphs.is_empty(),
            "{:?}",
            frame.missing_glyphs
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
}
