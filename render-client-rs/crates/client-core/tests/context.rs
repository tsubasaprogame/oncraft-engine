//! Контекстное меню: пункты берутся из снапшота и не обещают того, что ядро запретит.

use oncraft_client_core::{context_options, Action, ContextCommand, ContextOption, ContextTarget};
use oncraft_protocol::{decode_server_line, RenderServerMessage, RenderSnapshot};

const SPACE: &str = r#"{
    "type":"SNAPSHOT","sequence":1,"tick":1,"systemId":"sol","worldPhase":"PLANNING",
    "ships":[
        {"id":"player","player":true,"position":{"x":0.0,"y":0.0},"heading":0.0,"speed":0.0,
         "hullHp":100,"maxHullHp":100,"shieldHp":0,"maxShieldHp":0,"modelId":"mk1"},
        {"id":"pirate","player":false,"position":{"x":40.0,"y":0.0},"heading":0.0,"speed":0.0,
         "hullHp":50,"maxHullHp":50,"shieldHp":0,"maxShieldHp":0,"modelId":"pirate"}
    ],
    "bodies":[{"id":"earth","kind":"PLANET","position":{"x":100.0,"y":50.0},
               "radius":10.0,"modelId":"habitable"}],
    "jumpPoints":[{"id":"jp1","targetSystemId":"alpha","position":{"x":5.0,"y":5.0},"radius":2.0}],
    "location":{"kind":"SPACE","systemId":"sol","landableTargetIds":["earth"]}
}"#;

fn parse(json: &str) -> RenderSnapshot {
    match decode_server_line(json).unwrap() {
        RenderServerMessage::Snapshot(snapshot) => snapshot,
        other => panic!("expected snapshot, got {other:?}"),
    }
}

fn labels(options: &[ContextOption]) -> Vec<(&str, bool)> {
    options
        .iter()
        .map(|option| (option.label.as_str(), option.enabled))
        .collect()
}

#[test]
fn hostile_ship_offers_select_attack_and_course() {
    let snapshot = parse(SPACE);
    let options = context_options(&snapshot, &ContextTarget::Ship("pirate".into()));

    assert_eq!(
        vec![
            ("Выбрать", true),
            ("Атаковать", true),
            ("Курс к кораблю", true)
        ],
        labels(&options)
    );
    assert_eq!(ContextCommand::Select("pirate".into()), options[0].command);
    assert_eq!(
        ContextCommand::Send(Action::StartCombat {
            target_id: "pirate".into()
        }),
        options[1].command
    );
    assert_eq!(
        ContextCommand::Send(Action::SetAutopilot { x: 40, y: 0 }),
        options[2].command
    );
}

#[test]
fn attack_is_disabled_outside_planning() {
    let snapshot = parse(&SPACE.replace("PLANNING", "RESOLVING"));
    let options = context_options(&snapshot, &ContextTarget::Ship("pirate".into()));

    assert_eq!(("Атаковать", false), labels(&options)[1]);
}

#[test]
fn own_ship_opens_no_menu() {
    let snapshot = parse(SPACE);

    assert!(context_options(&snapshot, &ContextTarget::Ship("player".into())).is_empty());
}

#[test]
fn landable_body_offers_landing_only_when_the_core_allows_it() {
    let snapshot = parse(SPACE);
    let options = context_options(&snapshot, &ContextTarget::Body("earth".into()));
    assert_eq!(
        vec![("Посадка", true), ("Курс к телу", true)],
        labels(&options)
    );
    assert_eq!(
        ContextCommand::Send(Action::RequestLanding {
            target_id: "earth".into()
        }),
        options[0].command
    );

    let not_landable = parse(&SPACE.replace("[\"earth\"]", "[]"));
    let options = context_options(&not_landable, &ContextTarget::Body("earth".into()));
    assert_eq!(("Посадка", false), labels(&options)[0]);
}

#[test]
fn jump_point_names_the_destination() {
    let snapshot = parse(SPACE);
    let options = context_options(&snapshot, &ContextTarget::JumpPoint("jp1".into()));

    assert_eq!(vec![("Прыжок в alpha", true)], labels(&options));
    assert_eq!(
        ContextCommand::Send(Action::Hyperjump {
            jump_point_id: "jp1".into()
        }),
        options[0].command
    );
}

#[test]
fn empty_space_offers_only_a_course() {
    let snapshot = parse(SPACE);
    let options = context_options(&snapshot, &ContextTarget::Empty { x: 3, y: 4 });

    assert_eq!(vec![("Курс сюда", true)], labels(&options));
    assert_eq!(
        ContextCommand::Send(Action::SetAutopilot { x: 3, y: 4 }),
        options[0].command
    );
}
