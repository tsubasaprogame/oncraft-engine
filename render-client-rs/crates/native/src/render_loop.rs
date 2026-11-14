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
    prepare_frame, CameraView, FrameInput, PreparedFrame, SnapshotState, VisualShip,
};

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
        },
        camera,
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_protocol::{decode_server_line, RenderServerMessage};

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
        assert_eq!(1, frame.input_count());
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

        let camera = camera_following_player(&state, 1920.0, 1080.0);
        let frame = frame_for(&state, &camera);
        assert_eq!(2, frame.input_count(), "visible + culled == input");
        assert_eq!(1, frame.visible.len());
        assert_eq!(1, frame.culled);
    }

    #[test]
    fn an_empty_snapshot_yields_an_empty_frame_without_panicking() {
        let mut state = fixture_state();
        state.snapshot.ships.clear();
        let camera = camera_following_player(&state, 800.0, 600.0);
        let frame = frame_for(&state, &camera);
        assert!(frame.visible.is_empty());
        assert_eq!(0, frame.culled);
    }
}
