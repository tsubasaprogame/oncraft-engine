//! Что показать у курсора в космосе: корабль, тело или точка прыжка.
//!
//! Курсор и якорь попапа — логические HUD-пиксели (см. `b8::layout_point`),
//! размер тоже логический. Проекция берёт ту же сцену, что и подписи тел:
//! [`SpaceScene`] с плавающим началом и активной единицей карты; без сцены
//! остаётся легаси-проекция [`CameraView`].
//!
//! Выбор детерминирован: сначала неигровые корабли, затем тела и точки
//! прыжка; при равном расстоянии побеждает меньший id. Свой корабль не
//! показывается — с ним нельзя взаимодействовать.

use oncraft_protocol::{RenderBody, RenderBodyKind, RenderJumpPoint, RenderShip, RenderSnapshot};

use crate::camera::{CameraView, SHIP_WORLD_Y};
use crate::world::SpaceScene;

/// Радиус попадания в логических HUD-пикселях.
pub const HOVER_RADIUS_PX: f32 = 24.0;

/// Что под курсором.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum HoverKind {
    #[default]
    Ship,
    Body,
    JumpPoint,
}

impl HoverKind {
    pub fn label(self) -> &'static str {
        match self {
            Self::Ship => "КОРАБЛЬ",
            Self::Body => "ТЕЛО",
            Self::JumpPoint => "ТОЧКА ПРЫЖКА",
        }
    }
}

/// Готовый к показу попап: якорь, заголовок и строки с числами из снапшота.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct HoverTargetView {
    /// Логические HUD-пиксели; попап ставится рядом с курсором.
    pub anchor: [f32; 2],
    pub kind: HoverKind,
    pub title: String,
    pub lines: Vec<String>,
}

/// Ближайшая цель под курсором, если она есть в радиусе [`HOVER_RADIUS_PX`].
pub fn hover_target_at(
    snapshot: &RenderSnapshot,
    camera: &CameraView,
    scene: Option<&SpaceScene>,
    size: [u32; 2],
    cursor: (f32, f32),
) -> Option<HoverTargetView> {
    let width = size[0] as f32;
    let height = size[1] as f32;
    if width <= 0.0
        || height <= 0.0
        || !cursor.0.is_finite()
        || !cursor.1.is_finite()
        || cursor.0 < 0.0
        || cursor.1 < 0.0
        || cursor.0 > width
        || cursor.1 > height
    {
        return None;
    }
    let anchor = [cursor.0, cursor.1];
    let limit = HOVER_RADIUS_PX * HOVER_RADIUS_PX;
    let distance_to = |x: f32, y: f32| {
        let (sx, sy) = project(camera, scene, x, y, width, height)?;
        let distance = (sx - cursor.0).powi(2) + (sy - cursor.1).powi(2);
        (distance <= limit).then_some(distance)
    };

    // Корабли непобеждаемы: если курсор задел чужой корабль, тело под ним не
    // перехватывает попап.
    let mut ship: Option<(f32, &RenderShip)> = None;
    for candidate in snapshot.ships.iter().filter(|ship| !ship.player) {
        let Some(distance) = distance_to(candidate.position.x, candidate.position.y) else {
            continue;
        };
        if better(
            ship.as_ref()
                .map(|(distance, ship)| (*distance, ship.id.as_str())),
            distance,
            &candidate.id,
        ) {
            ship = Some((distance, candidate));
        }
    }
    if let Some((_, ship)) = ship {
        let mut lines = vec![format!("КОРПУС {}/{}", ship.hull_hp, ship.max_hull_hp)];
        if ship.max_shield_hp > 0 {
            lines.push(format!(
                "ЩИТ {}/{} · {}%",
                ship.shield_hp, ship.max_shield_hp, ship.shield_reduction_percent
            ));
        }
        return Some(HoverTargetView {
            anchor,
            kind: HoverKind::Ship,
            title: ship.id.clone(),
            lines,
        });
    }

    // Тела и точки прыжка равноправны, ничья решается id.
    let mut best: Option<(f32, Candidate<'_>)> = None;
    for body in &snapshot.bodies {
        let Some(distance) = distance_to(body.position.x, body.position.y) else {
            continue;
        };
        let candidate = Candidate::Body(body);
        if better(
            best.as_ref()
                .map(|(distance, candidate)| (*distance, candidate.id())),
            distance,
            candidate.id(),
        ) {
            best = Some((distance, candidate));
        }
    }
    for jump in &snapshot.jump_points {
        let Some(distance) = distance_to(jump.position.x, jump.position.y) else {
            continue;
        };
        let candidate = Candidate::Jump(jump);
        if better(
            best.as_ref()
                .map(|(distance, candidate)| (*distance, candidate.id())),
            distance,
            candidate.id(),
        ) {
            best = Some((distance, candidate));
        }
    }
    best.map(|(_, candidate)| candidate.view(snapshot, anchor))
}

fn better(best: Option<(f32, &str)>, distance: f32, id: &str) -> bool {
    match best {
        None => true,
        Some((best_distance, best_id)) => {
            distance < best_distance || (distance == best_distance && id < best_id)
        }
    }
}

fn project(
    camera: &CameraView,
    scene: Option<&SpaceScene>,
    x: f32,
    y: f32,
    width: f32,
    height: f32,
) -> Option<(f32, f32)> {
    match scene {
        Some(scene) => scene.project_map_point_world(
            camera,
            x,
            y,
            SHIP_WORLD_Y * scene.scale_from_legacy() as f32,
            width,
            height,
        ),
        None => camera.project_map_point(x, y, SHIP_WORLD_Y, width, height),
    }
}

enum Candidate<'a> {
    Body(&'a RenderBody),
    Jump(&'a RenderJumpPoint),
}

impl<'a> Candidate<'a> {
    fn id(&self) -> &'a str {
        match self {
            Self::Body(body) => &body.id,
            Self::Jump(jump) => &jump.id,
        }
    }

    fn view(&self, snapshot: &RenderSnapshot, anchor: [f32; 2]) -> HoverTargetView {
        match self {
            Self::Body(body) => {
                let pending = snapshot
                    .location
                    .pending_landing
                    .as_ref()
                    .is_some_and(|landing| landing.target_id == body.id);
                let landable = snapshot
                    .location
                    .landable_target_ids
                    .iter()
                    .any(|id| id == &body.id);
                let landing = if pending {
                    "ПОСАДКА ЗАПРОШЕНА"
                } else if landable {
                    "ПОСАДКА ДОСТУПНА"
                } else {
                    "ПОСАДКА НЕДОСТУПНА"
                };
                HoverTargetView {
                    anchor,
                    kind: HoverKind::Body,
                    title: body.id.clone(),
                    lines: vec![body_kind_label(body.kind).to_string(), landing.to_string()],
                }
            }
            Self::Jump(jump) => HoverTargetView {
                anchor,
                kind: HoverKind::JumpPoint,
                title: jump.id.clone(),
                lines: vec![format!("ПРЫЖОК → {}", jump.target_system_id)],
            },
        }
    }
}

fn body_kind_label(kind: RenderBodyKind) -> &'static str {
    match kind {
        RenderBodyKind::Planet => "ПЛАНЕТА",
        RenderBodyKind::Moon => "ЛУНА",
        RenderBodyKind::Station => "СТАНЦИЯ",
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_protocol::{decode_server_line, RenderServerMessage};

    fn snapshot(ships: &str, bodies: &str, jump_points: &str, location: &str) -> RenderSnapshot {
        let json = format!(
            r#"{{"type":"SNAPSHOT","sequence":1,"tick":10,"systemId":"sol",
                "worldPhase":"PLANNING","ships":[{ships}],"bodies":[{bodies}],
                "jumpPoints":[{jump_points}],"location":{location}}}"#
        );
        match decode_server_line(&json).expect("fixture decodes") {
            RenderServerMessage::Snapshot(snapshot) => snapshot,
            other => panic!("expected snapshot, got {other:?}"),
        }
    }

    fn ship(id: &str, player: bool, x: f32, y: f32) -> String {
        format!(
            r#"{{"id":"{id}","player":{player},"position":{{"x":{x},"y":{y}}},
                "heading":0.0,"speed":0.0,"hullHp":80,"maxHullHp":100,
                "shieldHp":40,"maxShieldHp":60,"shieldReductionPercent":25,
                "modelId":"ship"}}"#
        )
    }

    fn body(id: &str, kind: &str, x: f32, y: f32) -> String {
        format!(
            r#"{{"id":"{id}","kind":"{kind}","position":{{"x":{x},"y":{y}}},
                "radius":4.0,"modelId":"body"}}"#
        )
    }

    fn jump(id: &str, target: &str, x: f32, y: f32) -> String {
        format!(
            r#"{{"id":"{id}","targetSystemId":"{target}",
                "position":{{"x":{x},"y":{y}}},"radius":2.0}}"#
        )
    }

    fn camera() -> CameraView {
        CameraView {
            view_width: 800.0,
            view_height: 600.0,
            ..CameraView::default()
        }
    }

    fn screen_of(camera: &CameraView, x: f32, y: f32) -> (f32, f32) {
        camera
            .project_map_point(x, y, SHIP_WORLD_Y, 800.0, 600.0)
            .expect("point is visible")
    }

    #[test]
    fn picks_enemy_ship_before_the_body_under_it() {
        let snapshot = snapshot(
            &format!(
                "{},{}",
                ship("player", true, 0.0, 0.0),
                ship("raider", false, 40.0, 0.0)
            ),
            &body("strip-mined", "PLANET", 40.0, 0.0),
            "",
            r#"{"kind":"SPACE","systemId":"sol"}"#,
        );
        let camera = camera();
        let cursor = screen_of(&camera, 40.0, 0.0);
        let hover = hover_target_at(&snapshot, &camera, None, [800, 600], cursor).expect("hover");
        assert_eq!(HoverKind::Ship, hover.kind);
        assert_eq!("raider", hover.title);
        assert_eq!([cursor.0, cursor.1], hover.anchor);
        assert_eq!(
            vec!["КОРПУС 80/100".to_string(), "ЩИТ 40/60 · 25%".to_string()],
            hover.lines
        );
    }

    #[test]
    fn ignores_the_player_ship() {
        let snapshot = snapshot(
            &ship("player", true, 0.0, 0.0),
            "",
            "",
            r#"{"kind":"SPACE","systemId":"sol"}"#,
        );
        let camera = camera();
        let cursor = screen_of(&camera, 0.0, 0.0);
        assert_eq!(
            None,
            hover_target_at(&snapshot, &camera, None, [800, 600], cursor)
        );
    }

    #[test]
    fn ties_between_bodies_break_by_id() {
        let snapshot = snapshot(
            "",
            &format!(
                "{},{}",
                body("z-body", "MOON", 0.0, 20.0),
                body("a-body", "STATION", 0.0, 20.0)
            ),
            "",
            r#"{"kind":"SPACE","systemId":"sol"}"#,
        );
        let camera = camera();
        let cursor = screen_of(&camera, 0.0, 20.0);
        let hover = hover_target_at(&snapshot, &camera, None, [800, 600], cursor).expect("hover");
        assert_eq!("a-body", hover.title);
        assert_eq!(HoverKind::Body, hover.kind);
        assert_eq!(
            vec!["СТАНЦИЯ".to_string(), "ПОСАДКА НЕДОСТУПНА".to_string()],
            hover.lines
        );
    }

    #[test]
    fn reports_landing_state_and_jump_target() {
        let snapshot = snapshot(
            "",
            &body("haven", "PLANET", 60.0, 0.0),
            &jump("gate", "tau-ceti", 0.0, 60.0),
            r#"{"kind":"SPACE","systemId":"sol","landableTargetIds":["haven"],
                "pendingLanding":{"targetId":"haven","requestTick":9}}"#,
        );
        let camera = camera();
        let haven = screen_of(&camera, 60.0, 0.0);
        let planet = hover_target_at(&snapshot, &camera, None, [800, 600], haven).unwrap();
        assert_eq!(HoverKind::Body, planet.kind);
        assert_eq!(
            vec!["ПЛАНЕТА".to_string(), "ПОСАДКА ЗАПРОШЕНА".to_string()],
            planet.lines
        );

        let gate = screen_of(&camera, 0.0, 60.0);
        let jump = hover_target_at(&snapshot, &camera, None, [800, 600], gate).unwrap();
        assert_eq!(HoverKind::JumpPoint, jump.kind);
        assert_eq!("gate", jump.title);
        assert_eq!(vec!["ПРЫЖОК → tau-ceti".to_string()], jump.lines);
    }

    #[test]
    fn nothing_is_shown_outside_the_radius_or_the_window() {
        let snapshot = snapshot(
            &ship("raider", false, 40.0, 0.0),
            "",
            "",
            r#"{"kind":"SPACE","systemId":"sol"}"#,
        );
        let camera = camera();
        let (x, y) = screen_of(&camera, 40.0, 0.0);
        assert_eq!(
            None,
            hover_target_at(&snapshot, &camera, None, [800, 600], (x + 40.0, y))
        );
        assert_eq!(
            None,
            hover_target_at(&snapshot, &camera, None, [800, 600], (-1.0, y))
        );
        assert_eq!(
            None,
            hover_target_at(&snapshot, &camera, None, [0, 0], (x, y))
        );
    }

    #[test]
    fn scene_projection_matches_the_legacy_camera_at_the_default_unit() {
        let snapshot = snapshot(
            "",
            &body("haven", "PLANET", 60.0, 0.0),
            "",
            r#"{"kind":"SPACE","systemId":"sol"}"#,
        );
        let camera = camera();
        let scene = SpaceScene::new(crate::world::RenderOrigin::ZERO, 0.0).expect("scene");
        let cursor = screen_of(&camera, 60.0, 0.0);
        assert_eq!(
            hover_target_at(&snapshot, &camera, None, [800, 600], cursor),
            hover_target_at(&snapshot, &camera, Some(&scene), [800, 600], cursor),
            "the renderer path and the legacy camera agree at the default unit"
        );
    }

    #[test]
    fn every_body_kind_has_a_label() {
        assert_eq!("ПЛАНЕТА", body_kind_label(RenderBodyKind::Planet));
        assert_eq!("ЛУНА", body_kind_label(RenderBodyKind::Moon));
        assert_eq!("СТАНЦИЯ", body_kind_label(RenderBodyKind::Station));
        assert_eq!("КОРАБЛЬ", HoverKind::Ship.label());
        assert_eq!("ТЕЛО", HoverKind::Body.label());
        assert_eq!("ТОЧКА ПРЫЖКА", HoverKind::JumpPoint.label());
    }
}
