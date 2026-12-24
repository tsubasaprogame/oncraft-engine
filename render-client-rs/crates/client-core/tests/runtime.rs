//! Рантайм: дельты, поколения соединений и очередь подтверждений.
//!
//! ## Что здесь защищается
//!
//! Рантайм — единственное место, где решается «применять это сообщение
//! или нет». Ошибка здесь не даёт исключения: картинка просто перестаёт
//! соответствовать миру. Поэтому проверяются ровно опасные случаи:
//! дельта на чужую базу, дельта после переподключения и переполнение
//! очереди ожиданий.

use oncraft_client_core::runtime::{ClientRuntime, RuntimeEvent, MAX_PENDING_ACKS};
use oncraft_client_core::{Action, ActionError, InputError};
use oncraft_protocol::{
    CommandAck, RenderCommand, RenderCommandKind, RenderMessageType, RenderPoint,
    RenderProtocolError, RenderServerMessage, RenderShip, RenderShipDelta, RenderSnapshot,
    RenderSnapshotDelta, RenderWorldPhase,
};

fn ship(id: &str, x: f32) -> RenderShip {
    RenderShip {
        id: id.to_string(),
        player: false,
        position: RenderPoint { x, y: 0.0 },
        heading: 0.0,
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

fn ship_delta(id: &str) -> RenderShipDelta {
    RenderShipDelta {
        id: id.to_string(),
        position: None,
        heading: None,
        speed: None,
        hull_hp: None,
        shield_hp: None,
        autopilot_target: None,
        clears_autopilot: false,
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

fn delta(base: i64, sequence: i64) -> RenderSnapshotDelta {
    RenderSnapshotDelta {
        schema_version: 1,
        sequence,
        base_sequence: base,
        tick: sequence * 10,
        ships: vec![],
        added_ships: vec![],
        removed_ship_ids: vec![],
        combat: None,
        clears_combat: false,
        location: None,
        interaction: None,
        clears_interaction: false,
        r#type: RenderMessageType::SnapshotDelta,
    }
}

#[test]
fn snapshot_replaces_state_and_becomes_previous_base() {
    let mut runtime = ClientRuntime::new();

    runtime.accept(RenderServerMessage::Snapshot(snapshot(
        1,
        vec![ship("a", 0.0)],
    )));
    let event = runtime.accept(RenderServerMessage::Snapshot(snapshot(
        2,
        vec![ship("a", 5.0)],
    )));

    assert_eq!(
        RuntimeEvent::Snapshot {
            sequence: 2,
            tick: 20
        },
        event
    );
    assert_eq!(2, runtime.state().unwrap().sequence);
    assert_eq!(1, runtime.previous().unwrap().sequence);
}

#[test]
fn delta_on_matching_base_is_applied() {
    let mut runtime = ClientRuntime::new();
    runtime.accept(RenderServerMessage::Snapshot(snapshot(
        1,
        vec![ship("a", 0.0)],
    )));

    let mut move_delta = delta(1, 2);
    let mut change = ship_delta("a");
    change.position = Some(RenderPoint { x: 9.0, y: 0.0 });
    move_delta.ships = vec![change];

    let event = runtime.accept(RenderServerMessage::SnapshotDelta(move_delta));

    assert_eq!(RuntimeEvent::DeltaApplied { sequence: 2 }, event);
    assert_eq!(9.0, runtime.state().unwrap().snapshot.ships[0].position.x);
}

#[test]
fn delta_on_foreign_base_is_rejected_and_state_untouched() {
    let mut runtime = ClientRuntime::new();
    runtime.accept(RenderServerMessage::Snapshot(snapshot(
        5,
        vec![ship("a", 1.0)],
    )));

    let event = runtime.accept(RenderServerMessage::SnapshotDelta(delta(3, 6)));

    assert_eq!(
        RuntimeEvent::DeltaRejected {
            base: 3,
            expected: 5
        },
        event,
        "дельта на чужую базу должна быть отвергнута с указанием обеих сторон"
    );
    assert_eq!(1.0, runtime.state().unwrap().snapshot.ships[0].position.x);
}

#[test]
fn delta_without_a_base_is_rejected_not_panicking() {
    let mut runtime = ClientRuntime::new();

    let event = runtime.accept(RenderServerMessage::SnapshotDelta(delta(1, 2)));

    assert!(matches!(event, RuntimeEvent::DeltaRejected { .. }));
    assert!(runtime.state().is_none());
}

#[test]
fn delta_removes_and_adds_ships() {
    let mut runtime = ClientRuntime::new();
    runtime.accept(RenderServerMessage::Snapshot(snapshot(
        1,
        vec![ship("old", 0.0), ship("keep", 1.0)],
    )));

    let mut change = delta(1, 2);
    change.removed_ship_ids = vec!["old".to_string()];
    change.added_ships = vec![ship("new", 7.0)];

    runtime.accept(RenderServerMessage::SnapshotDelta(change));

    let ids: Vec<&str> = runtime
        .state()
        .unwrap()
        .snapshot
        .ships
        .iter()
        .map(|s| s.id.as_str())
        .collect();
    assert!(ids.contains(&"new"), "добавленный корабль должен появиться");
    assert!(ids.contains(&"keep"), "остальные корабли не трогаются");
    assert!(!ids.contains(&"old"), "удалённый корабль должен исчезнуть");
}

#[test]
fn reconnect_starts_a_new_generation_and_drops_pending() {
    let mut runtime = ClientRuntime::new();
    runtime.accept(RenderServerMessage::Snapshot(snapshot(1, vec![])));
    runtime
        .register_command(&RenderCommand::new("c1", RenderCommandKind::StartTurn), 0)
        .unwrap();
    assert_eq!(1, runtime.pending_count());

    runtime.begin_connection();

    assert_eq!(1, runtime.generation());
    assert_eq!(
        0,
        runtime.pending_count(),
        "подтверждения старого соединения к новому не относятся"
    );
}

#[test]
fn issued_commands_are_unique_and_generation_prefixed() {
    let mut runtime = ClientRuntime::new();
    runtime.begin_connection();
    let first = runtime
        .issue_command(RenderCommandKind::StartTurn, 100)
        .unwrap();
    let second = runtime
        .issue_command(RenderCommandKind::EndCombat, 100)
        .unwrap();
    assert_eq!("1-0", first.command_id);
    assert_eq!("1-1", second.command_id);
    assert_eq!(2, runtime.pending_count());
}

#[test]
fn ack_removes_the_command_from_pending() {
    let mut runtime = ClientRuntime::new();
    runtime
        .register_command(&RenderCommand::new("c1", RenderCommandKind::StartTurn), 0)
        .unwrap();
    runtime
        .register_command(&RenderCommand::new("c2", RenderCommandKind::StartTurn), 0)
        .unwrap();

    let event = runtime.accept(RenderServerMessage::CommandAck(CommandAck {
        schema_version: 1,
        command_id: "c1".to_string(),
        accepted: true,
        code: None,
        message: None,
        r#type: RenderMessageType::CommandAck,
    }));

    assert_eq!(
        RuntimeEvent::Acknowledged {
            command_id: "c1".to_string(),
            accepted: true
        },
        event
    );
    assert_eq!(1, runtime.pending_count());
}

#[test]
fn ack_for_an_unknown_command_is_not_a_confirmation() {
    let mut runtime = ClientRuntime::new();

    let event = runtime.accept(RenderServerMessage::CommandAck(CommandAck {
        schema_version: 1,
        command_id: "never-sent".to_string(),
        accepted: true,
        code: None,
        message: None,
        r#type: RenderMessageType::CommandAck,
    }));

    assert_eq!(
        RuntimeEvent::AckUnknown {
            command_id: "never-sent".to_string()
        },
        event,
        "ACK на неизвестную команду не должен выглядеть как успех"
    );
    assert_eq!(0, runtime.pending_count());
}

#[test]
fn expired_commands_are_reported_and_removed() {
    let mut runtime = ClientRuntime::new();
    let command = runtime
        .issue_command(RenderCommandKind::StartTurn, 1_000)
        .unwrap();

    assert!(runtime.expire_commands(1_500, 1_000).is_empty());
    assert_eq!(
        vec![command.command_id],
        runtime.expire_commands(2_000, 1_000)
    );
    assert_eq!(0, runtime.pending_count());
}

#[test]
fn issue_action_requires_a_snapshot_and_validates_it() {
    let mut runtime = ClientRuntime::new();
    assert_eq!(
        Err(ActionError::Input(InputError::NoSnapshot)),
        runtime.issue_action(&Action::StartTurn, 0),
        "without a snapshot the client has nothing to validate against"
    );

    runtime.accept(RenderServerMessage::Snapshot(snapshot(
        1,
        vec![ship("a", 0.0)],
    )));
    let command = runtime.issue_action(&Action::StartTurn, 0).unwrap();
    assert_eq!("0-0", command.command_id);
    assert_eq!(RenderCommandKind::StartTurn, command.kind);
    assert_eq!(1, runtime.pending_count());
}

#[test]
fn pending_queue_is_bounded() {
    let mut runtime = ClientRuntime::new();

    for index in 0..MAX_PENDING_ACKS {
        assert!(
            runtime
                .register_command(
                    &RenderCommand::new(format!("c{index}"), RenderCommandKind::StartTurn),
                    0
                )
                .is_ok(),
            "команда {index} должна поместиться"
        );
    }

    assert!(
        runtime
            .register_command(
                &RenderCommand::new("overflow".to_string(), RenderCommandKind::StartTurn),
                0
            )
            .is_err(),
        "сверх предела команда не регистрируется: её подтверждение некуда положить"
    );
    assert_eq!(MAX_PENDING_ACKS, runtime.pending_count());
}

#[test]
fn protocol_error_is_surfaced_as_an_event() {
    let mut runtime = ClientRuntime::new();

    let event = runtime.accept(RenderServerMessage::ProtocolError(RenderProtocolError {
        schema_version: 1,
        code: "INVALID_MESSAGE".to_string(),
        message: "bad".to_string(),
        r#type: RenderMessageType::ProtocolError,
    }));

    match event {
        RuntimeEvent::ProtocolError { code, message } => {
            assert_eq!("INVALID_MESSAGE", code);
            assert_eq!("bad", message);
        }
        other => panic!("ожидалась ошибка протокола, получено {other:?}"),
    }
}
