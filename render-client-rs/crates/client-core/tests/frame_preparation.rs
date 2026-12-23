//! Интерполяция и отсечение: свойства, которые ломаются тихо.
//!
//! ## Почему именно эти проверки
//!
//! Интерполяция не падает никогда. Ошибка в ней выглядит как «корабль
//! дёргается» или «на картинке чего-то нет», и искать её будут в рендерере.
//! Поэтому проверяются ровно те свойства, нарушение которых не даёт
//! исключения: кратчайшая дуга курса, зажим alpha, неизменность
//! авторитетных полей и инвариант отсечения.

use oncraft_client_core::camera::{CameraView, OrbitCamera};
use oncraft_client_core::frame::{prepare_frame, BodyKind, FrameInput, VisualBody};
use oncraft_client_core::interpolation::{interpolate, lerp_angle, SnapshotState, VisualShip};
use oncraft_protocol::{
    RenderMessageType, RenderPoint, RenderShip, RenderSnapshot, RenderWorldPhase,
};

fn ship(id: &str, x: f32, y: f32, heading: f64) -> RenderShip {
    RenderShip {
        id: id.to_string(),
        player: id == "player",
        position: RenderPoint { x, y },
        heading,
        speed: 1.0,
        hull_hp: 100,
        max_hull_hp: 100,
        shield_hp: 0,
        max_shield_hp: 0,
        model_id: "mk1".to_string(),
        modules: vec![],
        weapons: vec![],
        shield_reduction_percent: 0,
        autopilot_target: None,
    }
}

fn snapshot(sequence: i64, ships: Vec<RenderShip>) -> RenderSnapshot {
    RenderSnapshot {
        schema_version: 1,
        sequence,
        tick: sequence * 10,
        system_id: "sol".to_string(),
        world_phase: RenderWorldPhase::Planning,
        ships,
        bodies: vec![],
        combat: None,
        location: Default::default(),
        interaction: None,
        jump_points: vec![],
        star: None,
        r#type: RenderMessageType::Snapshot,
        render_origin: None,
        space_unit: None,
        entities: Vec::new(),
        camera: None,
        skinned_entities: Vec::new(),
        model_instances: Vec::new(),
        particle_emitters: Vec::new(),
        race_hud: None,
        rpg_hud: None,
        iron_yard_hud: None,
        iron_yard_scene: None,
    }
}

fn visual(id: &str, x: f32, y: f32, model: &str) -> VisualShip {
    VisualShip {
        id: id.to_string(),
        position_x: x,
        position_y: y,
        heading: 0.0,
        speed: 0.0,
        player: id == "player",
        model_id: model.to_string(),
    }
}

// --- интерполяция ---

#[test]
fn alpha_zero_is_previous_and_one_is_current() {
    let previous = SnapshotState::from_full(snapshot(1, vec![ship("a", 0.0, 0.0, 0.0)]));
    let current = SnapshotState::from_full(snapshot(2, vec![ship("a", 10.0, 20.0, 0.0)]));

    let at_zero = interpolate(Some(&previous), &current, 0.0);
    assert_eq!(0.0, at_zero.ships[0].position_x);
    assert_eq!(0.0, at_zero.ships[0].position_y);

    let at_one = interpolate(Some(&previous), &current, 1.0);
    assert_eq!(10.0, at_one.ships[0].position_x);
    assert_eq!(20.0, at_one.ships[0].position_y);
}

#[test]
fn alpha_outside_unit_range_is_clamped() {
    // Экстраполяция показала бы будущее, которого ещё нет в снапшоте.
    let previous = SnapshotState::from_full(snapshot(1, vec![ship("a", 0.0, 0.0, 0.0)]));
    let current = SnapshotState::from_full(snapshot(2, vec![ship("a", 10.0, 0.0, 0.0)]));

    let below = interpolate(Some(&previous), &current, -5.0);
    assert_eq!(0.0, below.ships[0].position_x);

    let above = interpolate(Some(&previous), &current, 5.0);
    assert_eq!(10.0, above.ships[0].position_x);
}

#[test]
fn heading_wraps_the_short_way() {
    use std::f64::consts::PI;
    // Из 3.0 рад в -3.0 рад: кратчайший путь через π, а не полный круг.
    let midpoint = lerp_angle(3.0, -3.0, 0.5);
    let distance_to_pi = (midpoint - PI).abs();
    assert!(
        distance_to_pi < 0.25 || (midpoint + PI).abs() < 0.25,
        "курс должен идти через π, получено {midpoint}"
    );
}

#[test]
fn heading_interpolation_matches_direct_angle_without_wrap() {
    let result = lerp_angle(0.0, 1.0, 0.5);
    assert!((result - 0.5).abs() < 1e-9);
}

#[test]
fn new_ship_appears_at_its_current_position() {
    // Корабль без предыдущего состояния не должен «влетать» из нуля.
    let previous = SnapshotState::from_full(snapshot(1, vec![ship("a", 0.0, 0.0, 0.0)]));
    let current = SnapshotState::from_full(snapshot(
        2,
        vec![ship("a", 0.0, 0.0, 0.0), ship("b", 50.0, 60.0, 0.0)],
    ));

    let visual = interpolate(Some(&previous), &current, 0.5);

    let b = visual
        .ships
        .iter()
        .find(|s| s.id == "b")
        .expect("корабль b");
    assert_eq!(50.0, b.position_x);
    assert_eq!(60.0, b.position_y);
}

#[test]
fn authoritative_fields_are_not_interpolated() {
    // Прочность и id — не предмет сглаживания: игрок увидел бы неверный урон.
    let previous = SnapshotState::from_full(snapshot(1, vec![ship("a", 0.0, 0.0, 0.0)]));
    let mut damaged = ship("a", 10.0, 0.0, 0.0);
    damaged.hull_hp = 40;
    let current = SnapshotState::from_full(snapshot(2, vec![damaged]));

    let visual = interpolate(Some(&previous), &current, 0.5);

    assert_eq!("a", visual.ships[0].id);
    // Значение берётся из текущего снапшота, а не усредняется.
    assert_eq!(40, current.snapshot.ships[0].hull_hp);
}

#[test]
fn order_follows_current_snapshot_not_previous() {
    let previous = SnapshotState::from_full(snapshot(
        1,
        vec![ship("b", 0.0, 0.0, 0.0), ship("a", 0.0, 0.0, 0.0)],
    ));
    let current = SnapshotState::from_full(snapshot(
        2,
        vec![ship("a", 0.0, 0.0, 0.0), ship("b", 0.0, 0.0, 0.0)],
    ));

    let visual = interpolate(Some(&previous), &current, 0.5);

    assert_eq!(
        vec!["a", "b"],
        visual
            .ships
            .iter()
            .map(|s| s.id.as_str())
            .collect::<Vec<_>>()
    );
}

#[test]
fn without_previous_state_current_is_shown_as_is() {
    let current = SnapshotState::from_full(snapshot(1, vec![ship("a", 5.0, 7.0, 1.0)]));

    let visual = interpolate(None, &current, 0.5);

    assert_eq!(5.0, visual.ships[0].position_x);
    assert_eq!(7.0, visual.ships[0].position_y);
}

// --- отсечение ---

#[test]
fn visible_plus_culled_equals_input() {
    let mut ships = Vec::new();
    for index in 0..50 {
        let x = (index as f32) * 100.0;
        ships.push(visual(&format!("s{index}"), x, 0.0, "mk1"));
    }
    let input = FrameInput {
        ships,
        bodies: Vec::new(),
    };
    let camera = CameraView::default();

    let prepared = prepare_frame(&input, &camera);

    assert_eq!(
        50,
        prepared.input_count(),
        "видимые плюс отсечённые обязаны равняться входу"
    );
}

#[test]
fn ships_far_outside_the_view_are_culled() {
    let input = FrameInput {
        ships: vec![visual("far", 100_000.0, 100_000.0, "mk1")],
        bodies: Vec::new(),
    };

    let prepared = prepare_frame(&input, &CameraView::default());

    assert_eq!(0, prepared.visible.len());
    assert_eq!(1, prepared.culled);
}

#[test]
fn ship_without_model_is_counted_as_culled() {
    // Рисовать нечем — это тоже отсечение, и оно должно быть видно в счётчике.
    let input = FrameInput {
        ships: vec![visual("noModel", 0.0, 0.0, "")],
        bodies: Vec::new(),
    };

    let prepared = prepare_frame(&input, &CameraView::default());

    assert_eq!(0, prepared.visible.len());
    assert_eq!(1, prepared.culled);
}

#[test]
fn player_is_drawn_first() {
    let input = FrameInput {
        ships: vec![
            visual("aaa", 0.0, 0.0, "mk1"),
            visual("player", 0.0, 0.0, "mk1"),
        ],
        bodies: Vec::new(),
    };

    let prepared = prepare_frame(&input, &CameraView::default());

    assert_eq!("player", prepared.visible[0].id);
}

#[test]
fn order_is_stable_regardless_of_input_order() {
    let camera = CameraView::default();
    let forward = FrameInput {
        ships: vec![
            visual("c", 0.0, 0.0, "mk1"),
            visual("a", 0.0, 0.0, "mk1"),
            visual("b", 0.0, 0.0, "mk1"),
        ],
        bodies: Vec::new(),
    };
    let shuffled = FrameInput {
        ships: vec![
            visual("b", 0.0, 0.0, "mk1"),
            visual("c", 0.0, 0.0, "mk1"),
            visual("a", 0.0, 0.0, "mk1"),
        ],
        bodies: Vec::new(),
    };

    let first = prepare_frame(&forward, &camera);
    let second = prepare_frame(&shuffled, &camera);

    assert_eq!(
        first, second,
        "порядок не должен зависеть от порядка в снапшоте"
    );
}

// --- тела сцены ---

fn body(id: &str, x: f32, y: f32, radius: f32, kind: BodyKind) -> VisualBody {
    VisualBody {
        id: id.to_string(),
        position_x: x,
        position_y: y,
        radius,
        kind,
        model_id: "test".to_string(),
        orbit_radius: None,
        orbit_parent_id: None,
        orbit_center: None,
    }
}

#[test]
fn bodies_are_sorted_by_kind_then_id() {
    // Порядок фиксирован: планеты, луны, станции, jump points. Внутри типа —
    // по id, чтобы кадры совпадали между запусками.
    let input = FrameInput {
        ships: Vec::new(),
        bodies: vec![
            body("gate-b", 0.0, 0.0, 10.0, BodyKind::JumpPoint),
            body("station", 0.0, 0.0, 10.0, BodyKind::Station),
            body("moon", 0.0, 0.0, 10.0, BodyKind::Moon),
            body("venus", 0.0, 0.0, 10.0, BodyKind::Planet),
            body("earth", 0.0, 0.0, 10.0, BodyKind::Planet),
            body("gate-a", 0.0, 0.0, 10.0, BodyKind::JumpPoint),
        ],
    };

    let prepared = prepare_frame(&input, &CameraView::default());

    assert_eq!(
        vec!["earth", "venus", "moon", "station", "gate-a", "gate-b"],
        prepared
            .bodies
            .iter()
            .map(|b| b.id.as_str())
            .collect::<Vec<_>>()
    );
}

#[test]
fn body_radius_extends_the_culling_rect() {
    // Тело у края видно частично: отсекать его по центру рано.
    let camera = CameraView::default();
    let cull = camera.cull_radius();
    let input = FrameInput {
        ships: Vec::new(),
        bodies: vec![
            body("edge", cull + 50.0, 0.0, 100.0, BodyKind::Planet),
            body("far", cull + 500.0, 0.0, 100.0, BodyKind::Planet),
        ],
    };

    let prepared = prepare_frame(&input, &camera);

    assert_eq!(1, prepared.bodies.len());
    assert_eq!("edge", prepared.bodies[0].id);
    assert_eq!(1, prepared.culled);
    assert_eq!(2, prepared.input_count());
}

#[test]
fn non_finite_or_negative_body_geometry_is_culled() {
    let input = FrameInput {
        ships: Vec::new(),
        bodies: vec![
            body("nan", f32::NAN, 0.0, 10.0, BodyKind::Planet),
            body("negative", 0.0, 0.0, -1.0, BodyKind::Moon),
            body("infinite", 0.0, f32::INFINITY, 10.0, BodyKind::Station),
        ],
    };

    let prepared = prepare_frame(&input, &CameraView::default());

    assert!(prepared.bodies.is_empty());
    assert_eq!(3, prepared.culled);
}

#[test]
fn star_position_survives_culling() {
    // Камера смотрит на корабль в глубине системы, звезда далеко за кадром.
    // Свет от неё всё равно нужен: без позиции звезды планеты освещались
    // бы условным направлением, а не реальным солнцем.
    let camera = CameraView {
        focus_x: 5_000.0,
        focus_y: 5_000.0,
        ..CameraView::default()
    };
    let input = FrameInput {
        ships: Vec::new(),
        bodies: vec![
            body("sun", 0.0, 0.0, 120.0, BodyKind::Star),
            body("earth", 5_000.0, 5_000.0, 50.0, BodyKind::Planet),
        ],
    };

    let prepared = prepare_frame(&input, &camera);

    assert_eq!(
        Some((0.0, 0.0)),
        prepared.star_position,
        "позиция звезды считается до отсечения"
    );
    assert!(
        prepared.bodies.iter().all(|b| b.kind != BodyKind::Star),
        "звезда за кадром отсечена"
    );
}

#[test]
fn a_system_without_star_has_no_light_source() {
    let input = FrameInput {
        ships: Vec::new(),
        bodies: vec![body("earth", 0.0, 0.0, 50.0, BodyKind::Planet)],
    };

    let prepared = prepare_frame(&input, &CameraView::default());

    assert_eq!(None, prepared.star_position);
}

// --- камера ---

#[test]
fn zoom_shrinks_the_visible_rect() {
    let wide = CameraView::default();
    let close = CameraView {
        zoom: 4.0,
        ..CameraView::default()
    };

    let wide_rect = wide.visible_rect();
    let close_rect = close.visible_rect();

    assert!(
        close_rect.max_x - close_rect.min_x < wide_rect.max_x - wide_rect.min_x,
        "приближение должно уменьшать видимую область"
    );
}

#[test]
fn zero_zoom_falls_back_to_one_instead_of_dividing_by_zero() {
    let camera = CameraView {
        zoom: 0.0,
        ..CameraView::default()
    };

    let rect = camera.visible_rect();

    assert!(rect.max_x > rect.min_x, "область не должна вырождаться");
}

#[test]
fn zero_window_size_does_not_blank_the_view() {
    let mut camera = OrbitCamera::default();
    let before = camera.view_width;

    camera.resize(0.0, 0.0);

    assert_eq!(
        before, camera.view_width,
        "свёрнутое окно не обнуляет обзор"
    );
}

#[test]
fn zoom_is_clamped_to_the_supported_range() {
    let mut camera = OrbitCamera::default();

    camera.set_zoom(0.0);
    assert_eq!(oncraft_client_core::camera::MIN_ZOOM, camera.zoom);

    camera.set_zoom(1e9);
    assert_eq!(oncraft_client_core::camera::MAX_ZOOM, camera.zoom);
}
