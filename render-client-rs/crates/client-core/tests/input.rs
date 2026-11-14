//! Контракт ввода: каждое намерение даёт валидную команду или понятный отказ.
//!
//! Тесты гоняют все 20 `RenderCommandKind` и опасные случаи: устаревший id,
//! отключённая реплика, нехватка кредитов, чужой экран. Это дешевле, чем
//! ловить отказы `CommandGate` на живом мосту.

use oncraft_client_core::{command_for, Action, InputError};
use oncraft_protocol::{
    decode_server_line, RenderCommand, RenderServerMessage, RenderSnapshot, RenderWorldPhase,
};

const SPACE: &str = r#"{
    "type":"SNAPSHOT","sequence":1,"tick":0,"systemId":"sol","worldPhase":"PLANNING",
    "ships":[
        {"id":"player","player":true,"position":{"x":0.0,"y":0.0},"heading":0.0,"speed":0.0,
         "hullHp":100,"maxHullHp":100,"shieldHp":0,"maxShieldHp":0,"modelId":"mk1",
         "weapons":[{"slotIndex":0,"moduleId":"laser","damage":5,"range":100,
                     "initiative":1,"damageType":"energy"}]},
        {"id":"npc","player":false,"position":{"x":10.0,"y":0.0},"heading":0.0,"speed":0.0,
         "hullHp":50,"maxHullHp":50,"shieldHp":0,"maxShieldHp":0,"modelId":"pirate"}
    ],
    "bodies":[],
    "jumpPoints":[{"id":"jp1","targetSystemId":"alpha","position":{"x":5.0,"y":5.0},"radius":2.0}],
    "location":{"kind":"SPACE","systemId":"sol","landableTargetIds":["earth"]}
}"#;

const SPACE_RESOLVING: &str = r#"{
    "type":"SNAPSHOT","sequence":2,"tick":5,"systemId":"sol","worldPhase":"RESOLVING",
    "ships":[],"bodies":[],
    "location":{"kind":"SPACE","systemId":"sol"}
}"#;

const SPACE_PENDING: &str = r#"{
    "type":"SNAPSHOT","sequence":3,"tick":6,"systemId":"sol","worldPhase":"PLANNING",
    "ships":[],"bodies":[],
    "location":{"kind":"SPACE","systemId":"sol","landableTargetIds":["earth"],
                "pendingLanding":{"targetId":"earth","requestTick":6}}
}"#;

const COMBAT: &str = r#"{
    "type":"SNAPSHOT","sequence":4,"tick":7,"systemId":"sol","worldPhase":"PLANNING",
    "ships":[
        {"id":"player","player":true,"position":{"x":0.0,"y":0.0},"heading":0.0,"speed":0.0,
         "hullHp":100,"maxHullHp":100,"shieldHp":0,"maxShieldHp":0,"modelId":"mk1",
         "weapons":[{"slotIndex":0,"moduleId":"laser","damage":5,"range":100,
                     "initiative":1,"damageType":"energy"}]},
        {"id":"npc","player":false,"position":{"x":10.0,"y":0.0},"heading":0.0,"speed":0.0,
         "hullHp":50,"maxHullHp":50,"shieldHp":0,"maxShieldHp":0,"modelId":"pirate"}
    ],
    "bodies":[],
    "combat":{"turnNumber":1,"resolutionTicksTotal":90,"tickRemaining":90,"sharedTargetId":null},
    "location":{"kind":"SPACE","systemId":"sol"}
}"#;

const PLANET: &str = r#"{
    "type":"SNAPSHOT","sequence":5,"tick":8,"systemId":"sol","worldPhase":"PLANNING",
    "ships":[],"bodies":[],
    "location":{"kind":"PLANET","systemId":"sol","planetId":"earth",
        "pendingLanding":{"targetId":"earth","requestTick":8},
        "facilities":[{"id":"earth_spaceport","name":"Earth Spaceport","kind":"spaceport",
                       "hubDialogueId":"hub1","hubNpcId":"npc1"}]}
}"#;

const FACILITY: &str = r#"{
    "type":"SNAPSHOT","sequence":6,"tick":9,"systemId":"sol","worldPhase":"PLANNING",
    "ships":[],"bodies":[],
    "location":{"kind":"FACILITY","systemId":"sol","planetId":"earth",
        "facilityId":"earth_spaceport",
        "facilities":[{"id":"earth_spaceport","name":"Earth Spaceport","kind":"spaceport",
                       "hubDialogueId":"hub1","hubNpcId":"npc1"}]},
    "interaction":{"credits":100,
        "dialogue":{"sessionId":"s1","dialogueId":"d1","npcId":"npc1",
                    "title":"Диспетчер","speaker":"Диспетчер","body":"Привет",
                    "choices":[{"id":"ok","text":"Принять","enabled":true},
                               {"id":"off","text":"Позже","enabled":false}]},
        "activities":[
            {"activityId":"accept-me","title":"A","status":"AVAILABLE","canAccept":true},
            {"activityId":"choose-me","title":"B","status":"ACTIVE",
             "choices":[{"id":"c1","text":"Выбрать"}]},
            {"activityId":"turn-in-me","title":"C","status":"READY_TO_TURN_IN","canTurnIn":true}
        ],
        "market":{"offers":[
            {"templateId":"laser","kind":"module","price":50,"ownedCount":1,
             "canBuy":true,"stock":2,"sellPrice":10,"sellableInstanceIds":["inst-1"]},
            {"templateId":"expensive","kind":"module","price":200,"ownedCount":0,
             "canBuy":true},
            {"templateId":"blocked","kind":"module","price":10,"ownedCount":0,"canBuy":false}
        ]}}
}"#;

fn snapshot(json: &str) -> RenderSnapshot {
    match decode_server_line(json).unwrap() {
        RenderServerMessage::Snapshot(snapshot) => snapshot,
        other => panic!("expected snapshot, got {other:?}"),
    }
}

fn build(action: Action, snapshot: &RenderSnapshot) -> RenderCommand {
    command_for(&action, snapshot, "test-1".to_string()).unwrap()
}

fn failure(action: Action, snapshot: &RenderSnapshot) -> InputError {
    command_for(&action, snapshot, "test-1".to_string()).unwrap_err()
}

#[test]
fn every_command_kind_is_reachable_from_an_action() {
    let space = snapshot(SPACE);
    let combat = snapshot(COMBAT);
    let planet = snapshot(PLANET);
    let facility = snapshot(FACILITY);

    let cases = [
        (Action::StartTurn, &space),
        (Action::SetAutopilot { x: 1, y: 2 }, &space),
        (
            Action::Hyperjump {
                jump_point_id: "jp1".to_string(),
            },
            &space,
        ),
        (
            Action::StartCombat {
                target_id: "npc".to_string(),
            },
            &space,
        ),
        (Action::EndCombat, &combat),
        (
            Action::SetWeaponTarget {
                slot_index: 0,
                target_id: "npc".to_string(),
            },
            &combat,
        ),
        (Action::ClearWeaponTarget { slot_index: 0 }, &combat),
        (
            Action::RequestLanding {
                target_id: "earth".to_string(),
            },
            &space,
        ),
        (
            Action::CompleteLanding {
                target_id: "earth".to_string(),
            },
            &planet,
        ),
        (Action::Takeoff, &planet),
        (
            Action::EnterFacility {
                facility_id: "earth_spaceport".to_string(),
            },
            &planet,
        ),
        (Action::LeaveFacility, &facility),
        (Action::StartHubDialogue, &facility),
        (
            Action::ChooseDialogue {
                choice_id: "ok".to_string(),
            },
            &facility,
        ),
        (Action::CloseDialogue, &facility),
        (
            Action::AcceptActivity {
                activity_id: "accept-me".to_string(),
            },
            &facility,
        ),
        (
            Action::ChooseActivity {
                activity_id: "choose-me".to_string(),
                choice_id: "c1".to_string(),
            },
            &facility,
        ),
        (
            Action::TurnInActivity {
                activity_id: "turn-in-me".to_string(),
            },
            &facility,
        ),
        (
            Action::BuyItem {
                template_id: "laser".to_string(),
                quantity: 1,
            },
            &facility,
        ),
        (
            Action::SellItem {
                instance_id: "inst-1".to_string(),
                quantity: 1,
            },
            &facility,
        ),
    ];

    let mut kinds = Vec::new();
    for (action, state) in cases {
        let kind = build(action, state).kind;
        assert!(
            !kinds.contains(&kind),
            "{kind:?} was produced twice; some action is misrouted"
        );
        kinds.push(kind);
    }
    assert_eq!(
        20,
        kinds.len(),
        "all RenderCommandKind values must be covered"
    );
}

#[test]
fn payload_fields_match_what_the_bridge_reads() {
    let space = snapshot(SPACE);
    let facility = snapshot(FACILITY);

    let autopilot = build(Action::SetAutopilot { x: 40, y: -7 }, &space);
    assert_eq!(Some(40), autopilot.x);
    assert_eq!(Some(-7), autopilot.y);

    let jump = build(
        Action::Hyperjump {
            jump_point_id: "jp1".to_string(),
        },
        &space,
    );
    assert_eq!(Some("jp1".to_string()), jump.target_id);

    let choose = build(
        Action::ChooseDialogue {
            choice_id: "ok".to_string(),
        },
        &facility,
    );
    assert_eq!(Some("s1".to_string()), choose.session_id);
    assert_eq!(Some("ok".to_string()), choose.choice_id);

    let buy = build(
        Action::BuyItem {
            template_id: "laser".to_string(),
            quantity: 2,
        },
        &facility,
    );
    assert_eq!(Some("laser".to_string()), buy.target_id);
    assert_eq!(Some(2), buy.quantity);

    let sell = build(
        Action::SellItem {
            instance_id: "inst-1".to_string(),
            quantity: 1,
        },
        &facility,
    );
    assert_eq!(Some("inst-1".to_string()), sell.target_id);
    assert_eq!(Some(1), sell.quantity);
}

#[test]
fn phase_and_screen_guards_reject_stale_frames() {
    let resolving = snapshot(SPACE_RESOLVING);
    assert_eq!(
        InputError::WrongPhase {
            actual: RenderWorldPhase::Resolving
        },
        failure(Action::StartTurn, &resolving)
    );

    let space = snapshot(SPACE);
    assert_eq!(
        InputError::WrongLocation {
            actual: oncraft_protocol::RenderLocationKind::Space,
            expected: "PLANET"
        },
        failure(
            Action::EnterFacility {
                facility_id: "earth_spaceport".to_string()
            },
            &space
        )
    );
    assert_eq!(
        InputError::Unavailable("combat"),
        failure(Action::EndCombat, &space)
    );
}

#[test]
fn takeoff_works_from_the_planet_and_from_the_hangar() {
    for state in [snapshot(PLANET), snapshot(FACILITY)] {
        assert_eq!(
            oncraft_protocol::RenderCommandKind::Takeoff,
            build(Action::Takeoff, &state).kind
        );
    }
    assert_eq!(
        InputError::WrongLocation {
            actual: oncraft_protocol::RenderLocationKind::Space,
            expected: "PLANET or FACILITY"
        },
        failure(Action::Takeoff, &snapshot(SPACE))
    );
}

#[test]
fn unknown_ids_never_become_commands() {
    let space = snapshot(SPACE);
    let combat = snapshot(COMBAT);
    let facility = snapshot(FACILITY);

    assert!(matches!(
        failure(
            Action::Hyperjump {
                jump_point_id: "missing".to_string()
            },
            &space
        ),
        InputError::Unknown {
            kind: "jump point",
            ..
        }
    ));
    assert!(matches!(
        failure(
            Action::SetWeaponTarget {
                slot_index: 9,
                target_id: "npc".to_string()
            },
            &combat
        ),
        InputError::Unknown {
            kind: "weapon slot",
            ..
        }
    ));
    assert!(matches!(
        failure(
            Action::ChooseDialogue {
                choice_id: "invented".to_string()
            },
            &facility
        ),
        InputError::Unknown {
            kind: "dialogue choice",
            ..
        }
    ));
    assert!(matches!(
        failure(
            Action::AcceptActivity {
                activity_id: "missing".to_string()
            },
            &facility
        ),
        InputError::Unknown {
            kind: "activity",
            ..
        }
    ));
    assert!(matches!(
        failure(
            Action::SellItem {
                instance_id: "not-owned".to_string(),
                quantity: 1
            },
            &facility
        ),
        InputError::Unknown {
            kind: "sellable instance",
            ..
        }
    ));
}

#[test]
fn disabled_and_impossible_actions_are_rejected_before_sending() {
    let facility = snapshot(FACILITY);
    let space = snapshot(SPACE);

    assert_eq!(
        InputError::Disabled("dialogue choice is disabled"),
        failure(
            Action::ChooseDialogue {
                choice_id: "off".to_string()
            },
            &facility
        )
    );
    assert_eq!(
        InputError::Disabled("activity cannot be accepted"),
        failure(
            Action::AcceptActivity {
                activity_id: "choose-me".to_string()
            },
            &facility
        )
    );
    assert_eq!(
        InputError::Disabled("activity cannot be turned in"),
        failure(
            Action::TurnInActivity {
                activity_id: "accept-me".to_string()
            },
            &facility
        )
    );
    assert_eq!(
        InputError::Disabled("offer cannot be bought"),
        failure(
            Action::BuyItem {
                template_id: "blocked".to_string(),
                quantity: 1
            },
            &facility
        )
    );
    assert_eq!(
        InputError::Disabled("not enough stock"),
        failure(
            Action::BuyItem {
                template_id: "laser".to_string(),
                quantity: 3
            },
            &facility
        )
    );
    assert_eq!(
        InputError::InsufficientCredits {
            needed: 200,
            available: 100
        },
        failure(
            Action::BuyItem {
                template_id: "expensive".to_string(),
                quantity: 1
            },
            &facility
        )
    );
    assert_eq!(
        InputError::InvalidQuantity(0),
        failure(
            Action::BuyItem {
                template_id: "laser".to_string(),
                quantity: 0
            },
            &facility
        )
    );
    assert_eq!(
        InputError::Disabled("landing is already pending"),
        failure(
            Action::RequestLanding {
                target_id: "earth".to_string()
            },
            &snapshot(SPACE_PENDING)
        )
    );
    assert_eq!(
        InputError::Unavailable("pending landing"),
        failure(
            Action::CompleteLanding {
                target_id: "earth".to_string()
            },
            &space
        )
    );
    assert_eq!(
        InputError::Disabled("target must not be the player ship"),
        failure(
            Action::StartCombat {
                target_id: "player".to_string()
            },
            &space
        )
    );
}
