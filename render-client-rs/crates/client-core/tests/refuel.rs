//! Дозаправка: клиент отправляет `REFUEL` только когда ядро разрешило её в снапшоте,
//! и показывает проценты бака, а не сырые единицы.

use oncraft_client_core::{command_for, Action, FuelView, InputError};
use oncraft_protocol::{
    decode_server_line, RenderCommandKind, RenderServerMessage, RenderSnapshot,
};

fn snapshot(interaction: &str) -> RenderSnapshot {
    let json = format!(
        r#"{{"type":"SNAPSHOT","sequence":1,"tick":1,"systemId":"sol","worldPhase":"PLANNING",
        "ships":[],"bodies":[],
        "location":{{"kind":"FACILITY","systemId":"sol","facilityId":"spaceport"}},
        "interaction":{interaction}}}"#
    );
    match decode_server_line(&json).unwrap() {
        RenderServerMessage::Snapshot(snapshot) => snapshot,
        other => panic!("expected snapshot, got {other:?}"),
    }
}

#[test]
fn refuel_is_sent_when_the_core_allows_it_and_credits_cover_it() {
    let snapshot = snapshot(
        r#"{"credits":200,"fuel":{"amount":4,"capacity":20,"refuelCost":144,"canRefuel":true}}"#,
    );

    let command = command_for(&Action::Refuel, &snapshot, "cmd-1".into()).unwrap();

    assert_eq!(RenderCommandKind::Refuel, command.kind);
    assert_eq!(None, command.target_id);
}

#[test]
fn refuel_is_refused_when_the_core_disables_it() {
    let snapshot = snapshot(
        r#"{"credits":200,"fuel":{"amount":20,"capacity":20,"refuelCost":0,"canRefuel":false}}"#,
    );

    let error = command_for(&Action::Refuel, &snapshot, "cmd-2".into()).unwrap_err();

    assert!(matches!(error, InputError::Disabled(_)), "{error:?}");
}

#[test]
fn refuel_is_refused_without_enough_credits() {
    let snapshot = snapshot(
        r#"{"credits":100,"fuel":{"amount":4,"capacity":20,"refuelCost":144,"canRefuel":true}}"#,
    );

    let error = command_for(&Action::Refuel, &snapshot, "cmd-3".into()).unwrap_err();

    assert_eq!(
        InputError::InsufficientCredits {
            needed: 144,
            available: 100,
        },
        error
    );
}

#[test]
fn refuel_is_unavailable_when_the_snapshot_has_no_fuel_section() {
    let snapshot = snapshot(r#"{"credits":200}"#);

    let error = command_for(&Action::Refuel, &snapshot, "cmd-4".into()).unwrap_err();

    assert_eq!(InputError::Unavailable("fuel"), error);
}

#[test]
fn fuel_percent_is_clamped_and_safe_for_an_empty_capacity() {
    let fuel = |amount, capacity| FuelView {
        amount,
        capacity,
        refuel_cost: 0,
        can_refuel: false,
    };

    assert_eq!(20, fuel(4, 20).percent());
    assert_eq!(100, fuel(25, 20).percent());
    assert_eq!(0, fuel(-3, 20).percent());
    assert_eq!(0, fuel(4, 0).percent());
}
