//! Кадр из состояния клиента: снапшот → `PreparedFrame`.
//!
//! Между `SnapshotState` и рендерером стоит один чистый шаг: собрать
//! визуальные корабли, поставить камеру на игрока и отсечь невидимое.
//! Шаг не знает ни про wgpu, ни про окно, поэтому проверяется на fixture
//! без устройства.
//!
//! ## Почему камера следует за игроком здесь, а не в рендерере
//!
//! Рендерер получает готовый `ViewDescription`; решение «на кого смотреть»
//! — свойство клиента, а не графического API. Так же оно окажется в одном
//! месте, когда появятся свободная камера и зум.

use oncraft_client_core::{
    prepare_frame, BodyKind, CameraView, FrameInput, PreparedFrame, SnapshotState, VisualBody,
    VisualShip,
};
use oncraft_protocol::RenderBodyKind;

/// Визуальные корабли из авторитетного состояния.
pub fn visual_ships(state: &SnapshotState) -> Vec<VisualShip> {
    state
        .snapshot
        .ships
        .iter()
        .map(|ship| VisualShip {
            id: ship.id.clone(),
            position_x: ship.position.x,
            position_y: ship.position.y,
            heading: ship.heading,
            speed: ship.speed,
            player: ship.player,
            model_id: ship.model_id.clone(),
        })
        .collect()
}

/// Тела, станции и jump points из авторитетного состояния.
pub fn visual_bodies(state: &SnapshotState) -> Vec<VisualBody> {
    let bodies = state.snapshot.bodies.iter().map(|body| VisualBody {
        id: body.id.clone(),
        position_x: body.position.x,
        position_y: body.position.y,
        radius: body.radius,
        kind: match body.kind {
            RenderBodyKind::Planet => BodyKind::Planet,
            RenderBodyKind::Moon => BodyKind::Moon,
            RenderBodyKind::Station => BodyKind::Station,
        },
        model_id: body.model_id.clone(),
        orbit_radius: body.orbit_radius,
        orbit_parent_id: body.orbit_parent_id.clone(),
        orbit_center: body
            .orbit_center
            .as_ref()
            .map(|center| (center.x, center.y)),
    });
    // Звезда системы: эмиссивная сфера в центре карты.
    let star = state.snapshot.star.iter().map(|star| VisualBody {
        id: "star".to_string(),
        position_x: star.position.x,
        position_y: star.position.y,
        radius: star.radius,
        kind: BodyKind::Star,
        model_id: star.star_class.clone(),
        orbit_radius: None,
        orbit_parent_id: None,
        orbit_center: None,
    });
    let jumps = state.snapshot.jump_points.iter().map(|jump| VisualBody {
        id: jump.id.clone(),
        position_x: jump.position.x,
        position_y: jump.position.y,
        radius: jump.radius,
        kind: BodyKind::JumpPoint,
        model_id: "jump-point".to_string(),
        orbit_radius: None,
        orbit_parent_id: None,
        orbit_center: None,
    });
    bodies.chain(star).chain(jumps).collect()
}

/// Камера, сфокусированная на корабле игрока.
///
/// Если игрока в снапшоте нет, камера остаётся в начале координат: пустой
/// кадр лучше, чем паника на переходном состоянии.
pub fn camera_following_player(
    state: &SnapshotState,
    view_width: f32,
    view_height: f32,
) -> CameraView {
    let focus = state
        .snapshot
        .ships
        .iter()
        .find(|ship| ship.player)
        .map(|ship| (ship.position.x, ship.position.y))
        .unwrap_or((0.0, 0.0));
    CameraView {
        focus_x: focus.0,
        focus_y: focus.1,
        view_width,
        view_height,
        ..CameraView::default()
    }
}

/// Собрать кадр для рендерера.
pub fn frame_for(state: &SnapshotState, camera: &CameraView) -> PreparedFrame {
    prepare_frame(
        &FrameInput {
            ships: visual_ships(state),
            bodies: visual_bodies(state),
        },
        camera,
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_protocol::{decode_server_line, RenderJumpPoint, RenderPoint, RenderServerMessage};

    fn fixture_state() -> SnapshotState {
        let path = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/snapshot-v1.json");
        let line = std::fs::read_to_string(path).unwrap();
        match decode_server_line(line.trim_end()).unwrap() {
            RenderServerMessage::Snapshot(snapshot) => SnapshotState::from_full(snapshot),
            other => panic!("fixture must be a snapshot, got {other:?}"),
        }
    }

    #[test]
    fn camera_follows_the_player_ship() {
        let state = fixture_state();
        let camera = camera_following_player(&state, 1920.0, 1080.0);
        assert_eq!(0.0, camera.focus_x);
        assert_eq!(0.0, camera.focus_y);
        assert_eq!(1920.0, camera.view_width);
    }

    #[test]
    fn player_is_visible_and_keeps_its_identity() {
        let state = fixture_state();
        let camera = camera_following_player(&state, 1920.0, 1080.0);
        let frame = frame_for(&state, &camera);
        assert_eq!(15, frame.input_count());
        assert_eq!(1, frame.visible.len());
        let ship = &frame.visible[0];
        assert!(ship.player);
        assert_eq!("starter_ship", ship.model_id);
        assert_eq!("219bcf81-0113-4b73-9ffd-52d1bf36eecc", ship.id);
    }

    #[test]
    fn a_far_ship_is_culled_not_dropped_silently() {
        let mut state = fixture_state();
        let mut extra = state.snapshot.ships[0].clone();
        extra.id = "far-away".to_string();
        extra.player = false;
        extra.position.x = 50_000.0;
        state.snapshot.ships.push(extra);

        let mut camera = camera_following_player(&state, 1920.0, 1080.0);
        // Отсечение проверяем на обзорной камере: при рабочем зуме часть
        // системы заведомо за кадром, и «дальний корабль» не отличить от
        // планет на краю.
        camera.zoom = 0.3;
        let frame = frame_for(&state, &camera);
        assert_eq!(16, frame.input_count(), "visible + culled == input");
        assert_eq!(1, frame.visible.len());
        // Дальний корабль за пределами круга отсечения; тела системы видны.
        assert_eq!(1, frame.culled);
    }

    #[test]
    fn bodies_are_prepared_with_kinds_and_culled_by_camera() {
        let state = fixture_state();
        assert_eq!(14, visual_bodies(&state).len());

        let mut camera = camera_following_player(&state, 1920.0, 1080.0);
        camera.zoom = 0.3;
        let frame = frame_for(&state, &camera);

        // 1 корабль + 11 тел + 3 jump points.
        assert_eq!(15, frame.input_count());
        assert_eq!(14, frame.bodies.len());
        assert_eq!(0, frame.culled);
        assert_eq!(
            vec![
                "earth",
                "jupiter",
                "mars",
                "callisto",
                "deimos",
                "europa",
                "ganymede",
                "io",
                "luna",
                "phobos",
                "earth_station",
                "jp_ac",
                "jp_ironhold",
                "jp_sirius"
            ],
            frame
                .bodies
                .iter()
                .map(|body| body.id.as_str())
                .collect::<Vec<_>>(),
            "планеты, луны, станция, затем jump points"
        );
        assert_eq!(BodyKind::Planet, frame.bodies[0].kind);
        assert_eq!(BodyKind::Moon, frame.bodies[3].kind);
        assert_eq!(BodyKind::Station, frame.bodies[10].kind);
        assert_eq!(BodyKind::JumpPoint, frame.bodies[11].kind);
    }

    #[test]
    fn jump_points_are_rendered_as_the_last_body_kind() {
        let mut state = fixture_state();
        state.snapshot.jump_points.push(RenderJumpPoint {
            id: "sol-gate".to_string(),
            target_system_id: "alpha-centauri".to_string(),
            position: RenderPoint { x: 100.0, y: 0.0 },
            radius: 25.0,
        });

        let camera = camera_following_player(&state, 1920.0, 1080.0);
        let frame = frame_for(&state, &camera);

        let gate = frame
            .bodies
            .iter()
            .find(|body| body.id == "sol-gate")
            .expect("jump point in frame");
        assert_eq!(BodyKind::JumpPoint, gate.kind);
        assert_eq!(25.0, gate.radius);
        assert_eq!("sol-gate", frame.bodies.last().unwrap().id);
    }

    #[test]
    fn an_empty_snapshot_yields_an_empty_frame_without_panicking() {
        let mut state = fixture_state();
        state.snapshot.ships.clear();
        state.snapshot.bodies.clear();
        state.snapshot.jump_points.clear();
        let camera = camera_following_player(&state, 800.0, 600.0);
        let frame = frame_for(&state, &camera);
        assert!(frame.visible.is_empty());
        assert_eq!(0, frame.culled);
    }
}
