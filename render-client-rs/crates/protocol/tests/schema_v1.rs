//! Fixture-контракт schema v1: тесты читают реальные байты с провода
//! (`render-client-rs/fixtures/`) и фиксируют каждое значение, которое
//! использует Rust-клиент. Молчаливое изменение контракта должно ронять
//! эти тесты, а не всплывать в рендере.

use oncraft_protocol::{
    decode_command_line, decode_server_line, encode_command_line, ProtocolError, RenderCommand,
    RenderCommandKind, RenderLocationKind, RenderMessageType, RenderServerMessage,
    RenderWorldPhase, RENDER_SCHEMA_VERSION,
};
use serde_json::Value;
use std::path::PathBuf;

fn fixture(name: &str) -> String {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../fixtures")
        .join(name);
    std::fs::read_to_string(&path)
        .unwrap_or_else(|error| panic!("cannot read fixture {}: {error}", path.display()))
        .trim_end()
        .to_string()
}

#[test]
fn snapshot_fixture_is_the_real_wire_contract() {
    let line = fixture("snapshot-v1.json");
    let message = decode_server_line(&line).unwrap();
    let RenderServerMessage::Snapshot(snapshot) = message else {
        panic!("fixture must decode as SNAPSHOT");
    };
    assert_eq!(snapshot.schema_version, RENDER_SCHEMA_VERSION);
    assert_eq!(snapshot.r#type, RenderMessageType::Snapshot);
    assert_eq!(snapshot.system_id, "sol");
    assert_eq!(snapshot.sequence, 1);
    assert_eq!(snapshot.tick, 0);
    assert_eq!(snapshot.world_phase, RenderWorldPhase::Planning);
    assert_eq!(snapshot.bodies.len(), 11);
    assert_eq!(snapshot.ships.len(), 1);
    let player = snapshot.ships.iter().find(|ship| ship.player).unwrap();
    assert!(player
        .modules
        .iter()
        .any(|module| module.module_id == "laser_mk1"));
    assert_eq!(snapshot.location.kind, RenderLocationKind::Space);
    // Одна строка без переводов: framing JSON Lines — часть контракта.
    assert!(!line.contains('\n'));
    // Additive world-unit fields are absent in the v1 fixture.
    assert!(snapshot.render_origin.is_none());
    assert!(snapshot.space_unit.is_none());
}

/// Убирает ключи со значением `null`: Kotlin-энкодер моста пишет
/// null-поля явно, наш serde их опускает; для Jackson-декодера моста
/// missing и null эквивалентны (спека §3.2).
fn drop_null_keys(value: Value) -> Value {
    match value {
        Value::Object(map) => Value::Object(
            map.into_iter()
                .filter(|(_, v)| !v.is_null())
                .map(|(k, v)| (k, drop_null_keys(v)))
                .collect(),
        ),
        other => other,
    }
}

#[test]
fn generic_entities_and_camera_are_additive_schema_one_fields() {
    let line = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":31,"tick":7,
        "systemId":"race","worldPhase":"PLANNING","ships":[],"bodies":[],
        "entities":[
            {"id":"car-2","mesh":"BOX","position":{"x":16000.0015,"y":0.75,"z":-80.0},
             "rotation":{"x":0.0,"y":0.5,"z":0.0},"scale":{"x":3.0,"y":1.2,"z":6.0},
             "baseColor":{"r":0.8,"g":0.1,"b":0.05,"a":1.0},
             "metallic":0.55,"roughness":0.28,"layer":"cars","futureField":42},
            {"id":"prop-1","mesh":"CAPSULE","position":{"x":0.0,"y":8.0,"z":4.0},
             "emissive":{"r":0.1,"g":0.8,"b":1.0,"a":1.0}}
        ],
        "camera":{"mode":"CHASE","targetId":"car-2","distance":12.0,"height":4.0,
                  "yawOffset":0.1,"pitchOffset":-0.15,"fov":1.0,"futureLens":1.4}
    }"#;
    let message = decode_server_line(line).unwrap();
    let RenderServerMessage::Snapshot(snapshot) = message else {
        panic!("fixture must decode as SNAPSHOT");
    };

    assert_eq!(snapshot.entities.len(), 2);
    let car = &snapshot.entities[0];
    assert_eq!("car-2", car.id);
    assert_eq!(car.mesh, oncraft_protocol::RenderMeshKind::Box);
    assert_eq!(car.position.x, 16_000.001_5);
    assert_eq!(car.scale.z, 6.0);
    assert_eq!(car.base_color.r, 0.8);
    assert_eq!(car.layer.as_deref(), Some("cars"));
    assert!(car.emissive.is_none());
    assert_eq!(
        snapshot.entities[1].mesh,
        oncraft_protocol::RenderMeshKind::Capsule
    );

    let camera = snapshot.camera.as_ref().expect("camera");
    assert_eq!(camera.mode, oncraft_protocol::RenderCameraMode::Chase);
    assert_eq!(camera.target_id.as_deref(), Some("car-2"));
    assert_eq!(camera.distance, Some(12.0));
    assert_eq!(camera.fov, Some(1.0));

    // The fixture has no entities/camera and must keep decoding as empty/None.
    let plain = fixture("snapshot-v1.json");
    let RenderServerMessage::Snapshot(plain) = decode_server_line(&plain).unwrap() else {
        panic!("fixture must decode as SNAPSHOT");
    };
    assert!(plain.entities.is_empty());
    assert!(plain.camera.is_none());

    // The additive channel never appears when empty.
    let encoded = serde_json::to_string(&plain).unwrap();
    assert!(!encoded.contains("\"entities\""));
    assert!(!encoded.contains("\"camera\""));
}

#[test]
fn camera_projection_is_additive_and_ortho_round_trips() {
    let legacy = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":32,"tick":7,
        "systemId":"race","worldPhase":"PLANNING","ships":[],"bodies":[],
        "camera":{"mode":"CHASE","targetId":"car"}
    }"#;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(legacy).unwrap() else {
        panic!("fixture must decode as SNAPSHOT");
    };
    let camera = snapshot.camera.as_ref().expect("camera");
    assert_eq!(
        camera.projection,
        oncraft_protocol::RenderCameraProjection::Perspective
    );
    assert_eq!(camera.ortho_half_height, None);
    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(
        !encoded.contains("projection"),
        "default projection leaked into {encoded}"
    );
    assert!(
        !encoded.contains("orthoHalfHeight"),
        "missing half-height leaked into {encoded}"
    );

    let ortho = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":33,"tick":7,
        "systemId":"race","worldPhase":"PLANNING","ships":[],"bodies":[],
        "camera":{"mode":"CHASE","targetId":"car","projection":"ORTHOGRAPHIC",
                  "orthoHalfHeight":12.5}
    }"#;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(ortho).unwrap() else {
        panic!("fixture must decode as SNAPSHOT");
    };
    let camera = snapshot.camera.as_ref().expect("camera");
    assert_eq!(
        camera.projection,
        oncraft_protocol::RenderCameraProjection::Orthographic
    );
    assert_eq!(camera.ortho_half_height, Some(12.5));
    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(
        encoded.contains(r#""projection":"ORTHOGRAPHIC""#),
        "{encoded}"
    );
    assert!(encoded.contains(r#""orthoHalfHeight":12.5"#), "{encoded}");
    let decoded = decode_server_line(&encoded).unwrap();
    assert_eq!(decoded, RenderServerMessage::Snapshot(snapshot));
}

#[test]
fn command_fixture_round_trips() {
    let line = fixture("command-v1.json");
    let command = decode_command_line(&line).unwrap();
    assert_eq!(command.r#type, RenderMessageType::Command);
    assert_eq!(command.schema_version, RENDER_SCHEMA_VERSION);
    assert_eq!(command.kind, RenderCommandKind::SetAutopilot);
    // Фикстура команды семантически совпадает с тем, что кодирует наш
    // энкодер для той же команды, с точностью до явных null-полей.
    let encoded = encode_command_line(&command).unwrap();
    let fixture_value: Value = serde_json::from_str(&line).unwrap();
    let encoded_value: Value = serde_json::from_str(&encoded).unwrap();
    assert_eq!(drop_null_keys(fixture_value), drop_null_keys(encoded_value));
}

#[test]
fn command_ack_fixture_matches_command_id() {
    let command = decode_command_line(&fixture("command-v1.json")).unwrap();
    let message = decode_server_line(&fixture("command-ack-v1.json")).unwrap();
    let RenderServerMessage::CommandAck(ack) = message else {
        panic!("fixture must decode as COMMAND_ACK");
    };
    assert_eq!(ack.r#type, RenderMessageType::CommandAck);
    assert!(ack.accepted);
    assert_eq!(ack.command_id, command.command_id);
}

#[test]
fn protocol_error_fixture_is_a_real_bridge_error() {
    let message = decode_server_line(&fixture("protocol-error-v1.json")).unwrap();
    let RenderServerMessage::ProtocolError(error) = message else {
        panic!("fixture must decode as PROTOCOL_ERROR");
    };
    assert_eq!(error.r#type, RenderMessageType::ProtocolError);
    assert_eq!(error.schema_version, RENDER_SCHEMA_VERSION);
    assert!(!error.code.is_empty());
    assert!(!error.message.is_empty());
}

#[test]
fn every_command_kind_round_trips() {
    let kinds = [
        RenderCommandKind::StartTurn,
        RenderCommandKind::SetAutopilot,
        RenderCommandKind::Hyperjump,
        RenderCommandKind::StartCombat,
        RenderCommandKind::EndCombat,
        RenderCommandKind::SetWeaponTarget,
        RenderCommandKind::ClearWeaponTarget,
        RenderCommandKind::RequestLanding,
        RenderCommandKind::CompleteLanding,
        RenderCommandKind::Takeoff,
        RenderCommandKind::EnterFacility,
        RenderCommandKind::LeaveFacility,
        RenderCommandKind::StartHubDialogue,
        RenderCommandKind::ChooseDialogue,
        RenderCommandKind::CloseDialogue,
        RenderCommandKind::AcceptActivity,
        RenderCommandKind::ChooseActivity,
        RenderCommandKind::TurnInActivity,
        RenderCommandKind::BuyMarketItem,
        RenderCommandKind::SellMarketItem,
        RenderCommandKind::Refuel,
        RenderCommandKind::SetVehicleInput,
        RenderCommandKind::SetFpsInput,
        RenderCommandKind::SetRpgInput,
        RenderCommandKind::SetIronYardInput,
    ];
    assert_eq!(kinds.len(), 25);
    for kind in kinds {
        let mut command = RenderCommand::new("round-trip", kind);
        command.x = Some(1);
        command.y = Some(-2);
        command.slot_index = Some(0);
        command.target_id = Some("target".into());
        command.session_id = Some("session".into());
        command.choice_id = Some("choice".into());
        command.quantity = Some(3);
        let line = encode_command_line(&command).unwrap();
        assert_eq!(decode_command_line(&line).unwrap(), command);
    }
}

#[test]
fn enum_wire_names_are_screaming_snake_case() {
    let cases: [(RenderCommandKind, &str); 4] = [
        (RenderCommandKind::StartTurn, "START_TURN"),
        (RenderCommandKind::SetWeaponTarget, "SET_WEAPON_TARGET"),
        (RenderCommandKind::BuyMarketItem, "BUY_MARKET_ITEM"),
        (RenderCommandKind::Refuel, "REFUEL"),
    ];
    for (value, expected) in cases {
        assert_eq!(serde_json::to_value(value).unwrap(), expected);
    }
    assert_eq!(
        serde_json::to_value(RenderMessageType::SnapshotDelta).unwrap(),
        "SNAPSHOT_DELTA"
    );
}

#[test]
fn vehicle_input_command_round_trips_and_uses_additive_fields() {
    let mut command = RenderCommand::new("race-input", RenderCommandKind::SetVehicleInput);
    command.throttle = Some(1.0);
    command.steer = Some(-0.5);
    command.brake = Some(0.25);
    command.handbrake = Some(true);
    command.reset = Some(true);

    let line = encode_command_line(&command).unwrap();
    assert!(line.contains(r#""kind":"SET_VEHICLE_INPUT""#), "{line}");
    assert!(line.contains(r#""throttle":1.0"#), "{line}");
    assert!(line.contains(r#""steer":-0.5"#), "{line}");
    assert!(line.contains(r#""handbrake":true"#), "{line}");
    assert_eq!(decode_command_line(&line).unwrap(), command);

    // A command without race fields stays byte-compatible with the old shape:
    // no null throttle/steer/brake keys are emitted.
    let plain = RenderCommand::new("space", RenderCommandKind::StartTurn);
    let plain_line = encode_command_line(&plain).unwrap();
    for key in ["throttle", "steer", "brake", "handbrake", "reset"] {
        assert!(!plain_line.contains(key), "{key} leaked into {plain_line}");
    }
}

#[test]
fn activity_status_wire_names() {
    use oncraft_protocol::RenderActivityStatus;
    assert_eq!(
        serde_json::to_value(RenderActivityStatus::ReadyToTurnIn).unwrap(),
        "READY_TO_TURN_IN"
    );
    assert_eq!(
        serde_json::to_value(RenderActivityStatus::Available).unwrap(),
        "AVAILABLE"
    );
    assert_eq!(
        serde_json::to_value(RenderActivityStatus::Active).unwrap(),
        "ACTIVE"
    );
}

#[test]
fn unknown_additive_fields_do_not_break_decode() {
    let mut value: Value = serde_json::from_str(&fixture("snapshot-v1.json")).unwrap();
    let object = value.as_object_mut().unwrap();
    object.insert(
        "futureField".into(),
        serde_json::json!({"nested": [1, 2, 3], "flag": true}),
    );
    object.get_mut("ships").unwrap().as_array_mut().unwrap()[0]
        .as_object_mut()
        .unwrap()
        .insert("anotherFutureField".into(), Value::String("x".into()));
    let line = serde_json::to_string(&value).unwrap();
    assert!(decode_server_line(&line).is_ok());
}

#[test]
fn defaults_match_kotlin_data_class_defaults() {
    let line = r#"{
        "type":"SNAPSHOT",
        "sequence":5,"tick":7,"systemId":"sol",
        "worldPhase":"RESOLVING",
        "ships":[{"id":"s1","player":false,"position":{"x":1.5,"y":-2.5},
                  "heading":0.25,"speed":10.0,"hullHp":50,"maxHullHp":100,
                  "shieldHp":0,"maxShieldHp":10,"modelId":"m"}],
        "bodies":[]
    }"#;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(line).unwrap() else {
        panic!("expected snapshot");
    };
    // schemaVersion отсутствует — дефолт 1, как в Kotlin.
    assert_eq!(snapshot.schema_version, 1);
    // location отсутствует — дефолт SPACE/пустая система.
    assert_eq!(snapshot.location.kind, RenderLocationKind::Space);
    assert_eq!(snapshot.location.system_id, "");
    assert!(snapshot.jump_points.is_empty());
    assert!(snapshot.interaction.is_none());
    assert!(snapshot.combat.is_none());
    let ship = &snapshot.ships[0];
    assert!(ship.modules.is_empty());
    assert!(ship.weapons.is_empty());
    assert_eq!(ship.shield_reduction_percent, 0);
    assert!(ship.autopilot_target.is_none());
    assert!(snapshot.render_origin.is_none());
    assert!(snapshot.space_unit.is_none());
}

#[test]
fn render_origin_and_space_unit_round_trip_additively() {
    // Without the new fields: old v1 snapshots decode with defaults.
    let without = r#"{
        "type":"SNAPSHOT","schemaVersion":1,
        "sequence":1,"tick":0,"systemId":"sol",
        "worldPhase":"PLANNING","ships":[],"bodies":[]
    }"#;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(without).unwrap() else {
        panic!("expected snapshot");
    };
    assert_eq!(1, snapshot.schema_version);
    assert!(snapshot.render_origin.is_none());
    assert!(snapshot.space_unit.is_none());

    // With the fields: decode without bumping schemaVersion.
    let with = r#"{
        "type":"SNAPSHOT","schemaVersion":1,
        "sequence":1,"tick":0,"systemId":"sol",
        "worldPhase":"PLANNING","ships":[],"bodies":[],
        "renderOrigin":{"x":15900.0,"y":4.0,"z":-8.0},
        "spaceUnit":10.0
    }"#;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(with).unwrap() else {
        panic!("expected snapshot");
    };
    assert_eq!(1, snapshot.schema_version);
    let origin = snapshot.render_origin.expect("renderOrigin decoded");
    assert_eq!((15_900.0, 4.0, -8.0), (origin.x, origin.y, origin.z));
    assert_eq!(Some(10.0), snapshot.space_unit);

    // Re-encoding keeps the same wire names; consumers that ignore unknown
    // fields still see a schema-v1 snapshot.
    let encoded = serde_json::to_string(&snapshot).unwrap();
    let value: Value = serde_json::from_str(&encoded).unwrap();
    assert_eq!(1, value["schemaVersion"]);
    assert_eq!(15_900.0, value["renderOrigin"]["x"]);
    assert_eq!(10.0, value["spaceUnit"]);
}

#[test]
fn skinned_entities_round_trip_and_stay_additive() {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../../render-api/src/test/resources/skinned-snapshot-v1.json");
    let line = std::fs::read_to_string(&path)
        .unwrap_or_else(|error| panic!("cannot read {}: {error}", path.display()))
        .trim_end()
        .to_string();
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(&line).unwrap() else {
        panic!("skinned fixture must decode as SNAPSHOT");
    };
    assert_eq!(1, snapshot.schema_version);
    assert_eq!(1, snapshot.skinned_entities.len());
    let entity = &snapshot.skinned_entities[0];
    assert_eq!("skinned-bar", entity.id);
    assert_eq!(entity.mesh, oncraft_protocol::RenderSkinnedMeshKind::Bar);
    assert_eq!(32, entity.palette.len());
    assert!(entity.palette.iter().all(|value| value.is_finite()));
    assert_eq!(0.15, entity.metallic);
    assert_eq!(0.4, entity.roughness);
    assert_eq!(0.25, entity.rotation.y);

    // Re-encoding keeps the wire name and survives another decode.
    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(encoded.contains(r#""skinnedEntities""#), "{encoded}");
    let RenderServerMessage::Snapshot(again) = decode_server_line(&encoded).unwrap() else {
        panic!("re-encoded skinned fixture must stay a SNAPSHOT");
    };
    assert_eq!(snapshot, again);

    // An empty channel is omitted, so old snapshots stay byte-compatible.
    let RenderServerMessage::Snapshot(plain) =
        decode_server_line(&fixture("snapshot-v1.json")).unwrap()
    else {
        panic!("v1 fixture must decode as SNAPSHOT");
    };
    assert!(plain.skinned_entities.is_empty());
    let plain_json = serde_json::to_string(&plain).unwrap();
    assert!(!plain_json.contains("skinnedEntities"), "{plain_json}");
}

#[test]
fn model_instances_round_trip_and_stay_additive() {
    let line = fixture("model-instances-snapshot-v1.json");
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(&line).unwrap() else {
        panic!("model-instance fixture must decode as SNAPSHOT");
    };
    assert_eq!(1, snapshot.schema_version);
    assert_eq!(3, snapshot.model_instances.len());
    let ship = &snapshot.model_instances[0];
    assert_eq!("ship-a", ship.id);
    assert_eq!("ship", ship.model_id);
    assert_eq!(-3.0, ship.position.x);
    assert_eq!(0.35, ship.rotation.y);
    assert_eq!(1.0, ship.scale.x);
    assert_eq!(0.8, ship.tint.expect("tint").r);
    assert_eq!(Some("ships"), ship.layer.as_deref());
    assert!(ship.emissive.is_none());
    assert_eq!("station", snapshot.model_instances[2].model_id);

    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(encoded.contains(r#""modelInstances""#), "{encoded}");
    let RenderServerMessage::Snapshot(again) = decode_server_line(&encoded).unwrap() else {
        panic!("re-encoded model-instance fixture must stay a SNAPSHOT");
    };
    assert_eq!(snapshot, again);

    // An empty channel is omitted, so old snapshots stay byte-compatible.
    let RenderServerMessage::Snapshot(plain) =
        decode_server_line(&fixture("snapshot-v1.json")).unwrap()
    else {
        panic!("v1 fixture must decode as SNAPSHOT");
    };
    assert!(plain.model_instances.is_empty());
    let plain_json = serde_json::to_string(&plain).unwrap();
    assert!(!plain_json.contains("modelInstances"), "{plain_json}");

    // A minimal instance relies on the documented defaults.
    let minimal = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
        "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],
        "modelInstances":[{"id":"m1","modelId":"rock","futureField":42}]
    }"#;
    let RenderServerMessage::Snapshot(minimal) = decode_server_line(minimal).unwrap() else {
        panic!("minimal model-instance snapshot must decode");
    };
    let instance = &minimal.model_instances[0];
    assert_eq!(
        oncraft_protocol::RenderVector3::default(),
        instance.position
    );
    assert_eq!(1.0, instance.scale.x);
    assert!(instance.tint.is_none());
    assert!(instance.clip.is_none());
    assert!(instance.clip_time.is_none());
    assert!(instance.next_clip.is_none());
    assert!(instance.next_clip_time.is_none());
    assert!(instance.blend_weight.is_none());
    assert!(instance.attachments.is_empty());
}

#[test]
fn model_instance_animation_and_attachments_round_trip_additively() {
    let line = fixture("model-animation-snapshot-v1.json");
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(&line).unwrap() else {
        panic!("model-animation fixture must decode as SNAPSHOT");
    };
    assert_eq!(3, snapshot.model_instances.len());
    let animated = &snapshot.model_instances[0];
    assert_eq!("ship-a", animated.id);
    assert_eq!(Some("idle"), animated.clip.as_deref());
    assert_eq!(Some(0.25), animated.clip_time);
    assert_eq!(Some("wave"), animated.next_clip.as_deref());
    assert_eq!(Some(0.1), animated.next_clip_time);
    assert_eq!(Some(0.4), animated.blend_weight);
    let torch = &animated.attachments[0];
    assert_eq!("hand_r", torch.bone);
    assert_eq!("torch", torch.model_id);
    assert_eq!(0.1, torch.position.x);
    assert_eq!(0.2, torch.position.y);
    assert_eq!(0.3, torch.position.z);
    assert_eq!(0.5, torch.rotation.y);
    assert_eq!(1.0, torch.scale.x);
    assert_eq!(Some("glow"), torch.clip.as_deref());
    assert_eq!(Some(0.5), torch.clip_time);
    assert_eq!(Some("flare"), torch.next_clip.as_deref());
    assert_eq!(Some(0.05), torch.next_clip_time);
    assert_eq!(Some(0.25), torch.blend_weight);

    let second = &snapshot.model_instances[1];
    assert_eq!(Some("wave"), second.clip.as_deref());
    assert_eq!(Some(1.25), second.clip_time);
    assert!(second.next_clip.is_none());
    let shield = &second.attachments[0];
    assert_eq!("hand_l", shield.bone);
    assert_eq!("shield", shield.model_id);
    assert_eq!(oncraft_protocol::RenderVector3::default(), shield.position);
    assert_eq!(0.0, shield.rotation.x);
    assert_eq!(1.0, shield.scale.y);
    assert!(shield.clip.is_none());
    assert!(shield.clip_time.is_none());

    let station = &snapshot.model_instances[2];
    assert!(station.clip.is_none());
    assert!(station.attachments.is_empty());

    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(encoded.contains(r#""clip":"idle""#), "{encoded}");
    assert!(encoded.contains(r#""clipTime":0.25"#), "{encoded}");
    assert!(encoded.contains(r#""nextClip":"wave""#), "{encoded}");
    assert!(encoded.contains(r#""blendWeight":0.4"#), "{encoded}");
    assert!(encoded.contains(r#""attachments""#), "{encoded}");
    let RenderServerMessage::Snapshot(again) = decode_server_line(&encoded).unwrap() else {
        panic!("re-encoded model-animation fixture must stay a SNAPSHOT");
    };
    assert_eq!(snapshot, again);

    // Instances without animation or attachments omit the new keys entirely.
    let RenderServerMessage::Snapshot(legacy) =
        decode_server_line(&fixture("model-instances-snapshot-v1.json")).unwrap()
    else {
        panic!("legacy model-instance fixture must decode as SNAPSHOT");
    };
    let legacy_json = serde_json::to_string(&legacy).unwrap();
    for key in [
        "\"clip\"",
        "\"clipTime\"",
        "\"nextClip\"",
        "\"nextClipTime\"",
        "\"blendWeight\"",
        "\"attachments\"",
    ] {
        assert!(
            !legacy_json.contains(key),
            "{key} leaked into {legacy_json}"
        );
    }

    // A minimal attachment relies on the documented transform defaults.
    let minimal = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
        "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],
        "modelInstances":[{"id":"m1","modelId":"ship","attachments":[{"bone":"root","modelId":"prop"}]}]
    }"#;
    let RenderServerMessage::Snapshot(minimal) = decode_server_line(minimal).unwrap() else {
        panic!("minimal attachment snapshot must decode");
    };
    let attachment = &minimal.model_instances[0].attachments[0];
    assert_eq!(
        oncraft_protocol::RenderVector3::default(),
        attachment.position
    );
    assert_eq!(1.0, attachment.scale.z);
    assert!(attachment.clip.is_none());
}

#[test]
fn race_hud_round_trips_and_stays_additive() {
    let line = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":5,"tick":120,
        "systemId":"race-demo","worldPhase":"RESOLVING","ships":[],"bodies":[],
        "raceHud":{
            "speed":23.5,"nextCheckpointId":"cp-2","lapsCompleted":1,"lapCount":3,
            "phase":"RACING","countdownRemainingTicks":0,"lastLapTicks":5400,
            "bestLapTicks":5100,"playerFinished":false,"position":2,"totalCars":3
        }
    }"#;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(line).unwrap() else {
        panic!("race-hud snapshot must decode as SNAPSHOT");
    };
    let hud = snapshot.race_hud.as_ref().expect("race hud");
    assert_eq!(23.5, hud.speed);
    assert_eq!(Some("cp-2"), hud.next_checkpoint_id.as_deref());
    assert_eq!(1, hud.laps_completed);
    assert_eq!(3, hud.lap_count);
    assert_eq!(oncraft_protocol::RenderRacePhase::Racing, hud.phase);
    assert_eq!(0, hud.countdown_remaining_ticks);
    assert_eq!(Some(5400), hud.last_lap_ticks);
    assert_eq!(Some(5100), hud.best_lap_ticks);
    assert!(!hud.player_finished);
    assert_eq!(2, hud.position);
    assert_eq!(3, hud.total_cars);

    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(encoded.contains(r#""raceHud""#), "{encoded}");
    let RenderServerMessage::Snapshot(again) = decode_server_line(&encoded).unwrap() else {
        panic!("re-encoded race-hud snapshot must stay a SNAPSHOT");
    };
    assert_eq!(snapshot, again);

    // Absent channel decodes as None and stays omitted on encode.
    let RenderServerMessage::Snapshot(plain) =
        decode_server_line(&fixture("snapshot-v1.json")).unwrap()
    else {
        panic!("v1 fixture must decode as SNAPSHOT");
    };
    assert!(plain.race_hud.is_none());
    assert!(!serde_json::to_string(&plain).unwrap().contains("raceHud"));

    // Minimal payload relies on defaults and ignores unknown future fields.
    let minimal = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
        "systemId":"race-demo","worldPhase":"RESOLVING","ships":[],"bodies":[],
        "raceHud":{"speed":1.5,"futureField":42}
    }"#;
    let RenderServerMessage::Snapshot(minimal) = decode_server_line(minimal).unwrap() else {
        panic!("minimal race-hud snapshot must decode");
    };
    let hud = minimal.race_hud.as_ref().expect("race hud");
    assert_eq!(1.5, hud.speed);
    assert_eq!(oncraft_protocol::RenderRacePhase::Countdown, hud.phase);
    assert_eq!(0, hud.lap_count);
    assert!(hud.next_checkpoint_id.is_none());
    assert!(hud.last_lap_ticks.is_none());
    assert!(hud.best_lap_ticks.is_none());
}

#[test]
fn rpg_hud_and_input_round_trip_and_stay_additive() {
    let line = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":8,"tick":240,
        "systemId":"rpg-demo","worldPhase":"RESOLVING","ships":[],"bodies":[],
        "rpgHud":{
            "phase":"COMBAT","health":82,"maxHealth":100,"magicka":42,
            "maxMagicka":60,"stamina":76,"maxStamina":100,"compassHeading":12.5,
            "objectiveBearing":-35.0,"objectiveDistance":48.25,
            "locationName":"Thornvale","questTitle":"The Road to Alderwatch",
            "questObjective":"Defeat the Gloamfang raiders (3 remaining)",
            "questStep":3,"questStepCount":5,
            "interactionPrompt":"Open the rusted postern",
            "bannerTitle":"Ambush on the King's Road",
            "bannerSubtitle":"Gloamfang raiders block the way",
            "bannerTicksRemaining":120,"viewmodelSwing":0.5,"spellFlash":0.25
        }
    }"#;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(line).unwrap() else {
        panic!("rpg-hud snapshot must decode as SNAPSHOT");
    };
    let hud = snapshot.rpg_hud.as_ref().expect("rpg hud");
    assert_eq!(oncraft_protocol::RenderRpgPhase::Combat, hud.phase);
    assert_eq!(82, hud.health);
    assert_eq!(42, hud.magicka);
    assert_eq!(76, hud.stamina);
    assert_eq!(12.5, hud.compass_heading);
    assert_eq!(-35.0, hud.objective_bearing);
    assert_eq!(48.25, hud.objective_distance);
    assert_eq!("Thornvale", hud.location_name);
    assert_eq!("The Road to Alderwatch", hud.quest_title);
    assert_eq!(3, hud.quest_step);
    assert_eq!(5, hud.quest_step_count);
    assert_eq!(
        Some("Open the rusted postern"),
        hud.interaction_prompt.as_deref()
    );
    assert_eq!(
        Some("Ambush on the King's Road"),
        hud.banner_title.as_deref()
    );
    assert_eq!(120, hud.banner_ticks_remaining);
    assert_eq!(0.5, hud.viewmodel_swing);
    assert_eq!(0.25, hud.spell_flash);

    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(encoded.contains(r#""rpgHud""#), "{encoded}");
    let RenderServerMessage::Snapshot(again) = decode_server_line(&encoded).unwrap() else {
        panic!("re-encoded rpg-hud snapshot must stay a SNAPSHOT");
    };
    assert_eq!(snapshot, again);

    // Absent channel decodes as None and stays omitted on encode.
    let RenderServerMessage::Snapshot(plain) =
        decode_server_line(&fixture("snapshot-v1.json")).unwrap()
    else {
        panic!("v1 fixture must decode as SNAPSHOT");
    };
    assert!(plain.rpg_hud.is_none());
    assert!(!serde_json::to_string(&plain).unwrap().contains("rpgHud"));

    // Minimal payload relies on defaults and ignores unknown future fields.
    let minimal = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
        "systemId":"rpg-demo","worldPhase":"RESOLVING","ships":[],"bodies":[],
        "rpgHud":{"locationName":"Thornvale","futureField":42}
    }"#;
    let RenderServerMessage::Snapshot(minimal) = decode_server_line(minimal).unwrap() else {
        panic!("minimal rpg-hud snapshot must decode");
    };
    let hud = minimal.rpg_hud.as_ref().expect("rpg hud");
    assert_eq!(oncraft_protocol::RenderRpgPhase::Exploring, hud.phase);
    assert_eq!(100, hud.health);
    assert_eq!(60, hud.magicka);
    assert_eq!(100, hud.stamina);
    assert_eq!(1, hud.quest_step);
    assert_eq!(1, hud.quest_step_count);
    assert!(hud.interaction_prompt.is_none());
    assert!(hud.banner_title.is_none());

    // RPG input command carries attack/cast/interact additively.
    let command_line = r#"{
        "type":"COMMAND","schemaVersion":1,"commandId":"rpg-1","kind":"SET_RPG_INPUT",
        "moveX":-0.5,"moveZ":1.0,"jump":true,"sprint":false,
        "lookYawDelta":12.0,"lookPitchDelta":-4.0,
        "attack":true,"cast":false,"interact":true
    }"#;
    let command = decode_command_line(command_line).unwrap();
    assert_eq!(RenderCommandKind::SetRpgInput, command.kind);
    assert_eq!(Some(true), command.attack);
    assert_eq!(Some(false), command.cast);
    assert_eq!(Some(true), command.interact);
    let encoded_command = encode_command_line(&command).unwrap();
    assert_eq!(command, decode_command_line(&encoded_command).unwrap());

    let legacy = decode_command_line(
        r#"{"type":"COMMAND","schemaVersion":1,"commandId":"c","kind":"SET_RPG_INPUT"}"#,
    )
    .unwrap();
    assert!(legacy.attack.is_none());
    assert!(legacy.cast.is_none());
    assert!(legacy.interact.is_none());
}

#[test]
fn iron_yard_hud_and_input_round_trip_and_stay_additive() {
    let line = r##"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":21,"tick":420,
        "systemId":"iron-yard","worldPhase":"RESOLVING","ships":[],"bodies":[],
        "ironYardHud":{
            "state":"playing","mode":"test","selectedCar":4,"category":7,
            "angleDegrees":-90.5,"status":"ИСПЫТАНИЕ  /  Левый бок",
            "specText":"Turbo   /   1380 кг   /   212 км/ч","hint":"WASD",
            "note":"ok","optionIndex":"3 / 10","paintVisible":true,
            "paintValue":"#ff5535","testLabel":"Испытание",
            "againLabel":"Ещё раз","message":"Контакт","summary":"1-е место",
            "boardText":"Турнир",
            "board":[{"place":1,"car":4,"name":"Apex","hp":74.5,
                      "wrecked":false,"score":18,"total":320.5,"player":true}],
            "specBars":[{"label":"Мощность","fraction":0.75,"value":"212 км/ч"}],
            "presetActive":[true,false,false],
            "options":[
                {"index":10,"label":"Карбон","swatch":"#20242a","chosen":true},
                {"index":-1,"label":"Сток","chosen":false}
            ],
            "speedKmh":135,"gear":"4","nos":42.5,"boosting":true,
            "timer":"1:12","heatLabel":"Серия 2","signal":"Жёлтый",
            "signalSub":"+120","signalCountdown":3,"stats":"12 ударов",
            "damage":"FL 4%","tireWarn":"BL 0.72","hpFraction":0.74,
            "rankTitle":"Турнир",
            "rankRows":[{"place":1,"car":4,"name":"Apex","hp":74.5,
                         "wrecked":false,"score":18,"total":320.5,"player":true}],
            "labVisible":true,"labInfo":"90 км/ч","labText":"BL 12%",
            "labZones":[{"key":"BL","label":"Зад","damage":12.0,"text":"Зад"}],
            "rubber":[{"key":"BL","label":"Зад лев.","pressure":0.72,
                       "text":"0.72","flat":false}],
            "strikeEnabled":false,
            "radar":[{"car":4,"x":62.0,"y":31.0,"player":true,
                      "danger":true,"visible":true}],
            "muted":true,"soundLabel":"Звук: выкл","recoil":false,
            "kickLabel":"Тряска: выкл","velocityKmh":90,"angleTest":6,
            "carNames":["Club","Outlaw"]
        }
    }"##;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(line).unwrap() else {
        panic!("iron-yard snapshot must decode as SNAPSHOT");
    };
    let hud = snapshot.iron_yard_hud.as_ref().expect("iron yard hud");
    assert_eq!("playing", hud.state);
    assert_eq!("test", hud.mode);
    assert_eq!(4, hud.selected_car);
    assert_eq!(7, hud.category);
    assert_eq!(-90.5, hud.angle_degrees);
    assert_eq!("ИСПЫТАНИЕ  /  Левый бок", hud.status);
    assert_eq!(135, hud.speed_kmh);
    assert_eq!("4", hud.gear);
    assert_eq!(42.5, hud.nos);
    assert!(hud.boosting);
    assert_eq!("1:12", hud.timer);
    assert_eq!(0.74, hud.hp_fraction);
    assert!(hud.lab_visible);
    assert_eq!(1, hud.board.len());
    assert_eq!("Apex", hud.board[0].name);
    assert_eq!(1, hud.rank_rows.len());
    assert_eq!(1, hud.spec_bars.len());
    assert_eq!(vec![true, false, false], hud.preset_active);
    assert_eq!(2, hud.options.len());
    assert_eq!(Some("#20242a"), hud.options[0].swatch.as_deref());
    assert!(hud.options[0].chosen);
    assert_eq!(None, hud.options[1].swatch);
    assert_eq!(1, hud.lab_zones.len());
    assert_eq!(1, hud.rubber.len());
    assert_eq!(1, hud.radar.len());
    assert!(!hud.strike_enabled);
    assert!(hud.muted);
    assert!(!hud.recoil);
    assert_eq!(90, hud.velocity_kmh);
    assert_eq!(6, hud.angle_test);
    assert_eq!(vec!["Club", "Outlaw"], hud.car_names);

    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(encoded.contains(r#""ironYardHud""#), "{encoded}");
    assert!(!encoded.contains(r#""swatch":null"#), "{encoded}");
    let RenderServerMessage::Snapshot(again) = decode_server_line(&encoded).unwrap() else {
        panic!("re-encoded iron-yard snapshot must stay a SNAPSHOT");
    };
    assert_eq!(snapshot, again);

    // Absent channel decodes as None and stays omitted on encode.
    let RenderServerMessage::Snapshot(plain) =
        decode_server_line(&fixture("snapshot-v1.json")).unwrap()
    else {
        panic!("v1 fixture must decode as SNAPSHOT");
    };
    assert!(plain.iron_yard_hud.is_none());
    assert!(!serde_json::to_string(&plain)
        .unwrap()
        .contains("ironYardHud"));

    // Minimal payload relies on Kotlin data-class defaults and ignores
    // unknown future fields.
    let minimal = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
        "systemId":"iron-yard","worldPhase":"RESOLVING","ships":[],"bodies":[],
        "ironYardHud":{"status":"Гараж","futureField":42}
    }"#;
    let RenderServerMessage::Snapshot(minimal_snapshot) = decode_server_line(minimal).unwrap()
    else {
        panic!("minimal iron-yard hud must decode");
    };
    let minimal_hud = minimal_snapshot.iron_yard_hud.expect("minimal hud");
    assert_eq!("menu", minimal_hud.state);
    assert_eq!("shop", minimal_hud.mode);
    assert_eq!("#000000", minimal_hud.paint_value);
    assert_eq!("N", minimal_hud.gear);
    assert_eq!("2:00", minimal_hud.timer);
    assert_eq!(1.0, minimal_hud.hp_fraction);
    assert!(minimal_hud.strike_enabled);
    assert_eq!("Звук: вкл", minimal_hud.sound_label);
    assert!(minimal_hud.recoil);
    assert_eq!("Тряска: вкл", minimal_hud.kick_label);
    assert_eq!(45, minimal_hud.velocity_kmh);
    assert_eq!(50.0, oncraft_protocol::RenderIronYardRadarDot::default().x);
    assert!(oncraft_protocol::RenderIronYardRadarDot::default().visible);

    // IRON YARD input command carries keys/action/value additively.
    let command_line = r#"{
        "type":"COMMAND","schemaVersion":1,"commandId":"iy-1",
        "kind":"SET_IRON_YARD_INPUT","ironYardKeys":["KeyW","ShiftLeft"],
        "ironYardAction":"tune:3:7","ironYardValue":0.5
    }"#;
    let command = decode_command_line(command_line).unwrap();
    assert_eq!(RenderCommandKind::SetIronYardInput, command.kind);
    assert_eq!(
        Some(vec!["KeyW".to_string(), "ShiftLeft".to_string()]),
        command.iron_yard_keys
    );
    assert_eq!(Some("tune:3:7"), command.iron_yard_action.as_deref());
    assert_eq!(Some(0.5), command.iron_yard_value);
    let encoded_command = encode_command_line(&command).unwrap();
    assert_eq!(command, decode_command_line(&encoded_command).unwrap());

    let legacy = decode_command_line(
        r#"{"type":"COMMAND","schemaVersion":1,"commandId":"c","kind":"SET_IRON_YARD_INPUT"}"#,
    )
    .unwrap();
    assert!(legacy.iron_yard_keys.is_none());
    assert!(legacy.iron_yard_action.is_none());
    assert!(legacy.iron_yard_value.is_none());
}

#[test]
fn iron_yard_scene_round_trips_and_stays_additive() {
    let line = r##"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":22,"tick":440,
        "systemId":"iron-yard","worldPhase":"RESOLVING","ships":[],"bodies":[],
        "ironYardScene":{
            "objects":[
                {"index":42,"position":{"x":12.5,"y":0.0,"z":-3.25},
                 "rotation":{"x":0.0,"y":1.5,"z":0.0},
                 "color":"#ff5535","emissive":0.4,"alpha":0.8,"blend":true},
                {"index":7}
            ],
            "meshes":[
                {"id":3,"objectIndex":42,
                 "positions":[0.0,0.0,0.0,1.0,0.0,0.0,0.0,1.0,0.0],
                 "normals":[0.0,1.0,0.0,0.0,1.0,0.0,0.0,1.0,0.0],
                 "indices":[0,1,2],"color":"#20242a"}
            ],
            "marks":[0.0,0.0833,0.1667],
            "marksChanged":true
        }
    }"##;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(line).unwrap() else {
        panic!("iron-yard scene snapshot must decode as SNAPSHOT");
    };
    let scene = snapshot.iron_yard_scene.as_ref().expect("iron yard scene");
    assert_eq!(2, scene.objects.len());
    assert_eq!(42, scene.objects[0].index);
    assert_eq!(12.5, scene.objects[0].position.x);
    assert_eq!(1.5, scene.objects[0].rotation.y);
    assert_eq!("#ff5535", scene.objects[0].color);
    assert_eq!(0.4, scene.objects[0].emissive);
    assert_eq!(0.8, scene.objects[0].alpha);
    assert!(scene.objects[0].blend);
    assert_eq!(7, scene.objects[1].index);
    assert_eq!(
        oncraft_protocol::RenderVector3::default(),
        scene.objects[1].position
    );
    assert!(scene.objects[1].visible);
    assert_eq!(1.0, scene.objects[1].scale.x);
    assert_eq!(1, scene.meshes.len());
    let mesh = &scene.meshes[0];
    assert_eq!(3, mesh.id);
    assert_eq!(42, mesh.object_index);
    assert_eq!(9, mesh.positions.len());
    assert_eq!(9, mesh.normals.len());
    assert_eq!(vec![0, 1, 2], mesh.indices);
    assert_eq!("#20242a", mesh.color);
    assert_eq!(3, scene.marks.len());
    assert!(scene.marks_changed);

    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(encoded.contains(r#""ironYardScene""#), "{encoded}");
    let RenderServerMessage::Snapshot(again) = decode_server_line(&encoded).unwrap() else {
        panic!("re-encoded iron-yard scene snapshot must stay a SNAPSHOT");
    };
    assert_eq!(snapshot, again);

    // Absent channel decodes as None and stays omitted on encode.
    let RenderServerMessage::Snapshot(plain) =
        decode_server_line(&fixture("snapshot-v1.json")).unwrap()
    else {
        panic!("v1 fixture must decode as SNAPSHOT");
    };
    assert!(plain.iron_yard_scene.is_none());
    assert!(!serde_json::to_string(&plain)
        .unwrap()
        .contains("ironYardScene"));

    // Minimal payload relies on documented defaults and ignores unknown fields.
    let minimal = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
        "systemId":"iron-yard","worldPhase":"RESOLVING","ships":[],"bodies":[],
        "ironYardScene":{"objects":[{"index":0,"futureField":42}],"meshes":[{"id":1}]}
    }"#;
    let RenderServerMessage::Snapshot(minimal_snapshot) = decode_server_line(minimal).unwrap()
    else {
        panic!("minimal iron-yard scene must decode");
    };
    let minimal_scene = minimal_snapshot.iron_yard_scene.expect("minimal scene");
    assert_eq!(1, minimal_scene.objects.len());
    let object = &minimal_scene.objects[0];
    assert_eq!(0, object.index);
    assert_eq!(oncraft_protocol::RenderVector3::default(), object.position);
    assert_eq!(oncraft_protocol::RenderVector3::default(), object.rotation);
    assert_eq!(1.0, object.scale.x);
    assert_eq!(1.0, object.scale.y);
    assert_eq!(1.0, object.scale.z);
    assert!(object.visible);
    assert!(object.color.is_empty());
    assert_eq!(0.0, object.emissive);
    assert_eq!(1.0, object.alpha);
    assert!(!object.blend);
    assert_eq!(1, minimal_scene.meshes.len());
    let mesh = &minimal_scene.meshes[0];
    assert_eq!(1, mesh.id);
    assert_eq!(-1, mesh.object_index);
    assert!(mesh.positions.is_empty());
    assert!(mesh.normals.is_empty());
    assert!(mesh.indices.is_empty());
    assert!(mesh.visible);
    assert_eq!(1.0, mesh.scale.x);
    assert_eq!(1.0, mesh.alpha);
    assert!(minimal_scene.marks.is_empty());
    assert!(!minimal_scene.marks_changed);
}

#[test]
fn rich_text_round_trips_and_stays_additive() {
    let line = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
        "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],
        "interaction":{
            "credits":125,
            "dialogue":{
                "sessionId":"s","dialogueId":"d","npcId":"n",
                "title":"Title","speaker":"Speaker","body":"Body",
                "choices":[{
                    "id":"c1","text":"Pay 100 credits",
                    "richText":{"segments":[
                        {"text":"Pay "},
                        {"text":"100 credits","token":"credits","bold":true},
                        {"text":" now","token":"future_token"}
                    ]}
                }],
                "richBody":{"segments":[{"text":"Body"},{"text":" +2","token":"reputation"}]}
            },
            "activities":[{
                "activityId":"a1","title":"T","status":"ACTIVE",
                "richObjective":{"segments":[{"text":"Bring 2"},{"text":" ore","token":"item"}]}
            }]
        }
    }"#;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(line).unwrap() else {
        panic!("rich-text snapshot must decode");
    };
    let interaction = snapshot.interaction.as_ref().unwrap();
    let dialogue = interaction.dialogue.as_ref().unwrap();
    assert_eq!("Body", dialogue.body);
    let rich_body = dialogue.rich_body.as_ref().unwrap();
    assert_eq!("Body", rich_body.segments[0].text);
    assert!(rich_body.segments[0].token.is_none());
    assert!(!rich_body.segments[0].bold);
    assert_eq!(Some("reputation"), rich_body.segments[1].token.as_deref());
    let choice = &dialogue.choices[0];
    let rich_choice = choice.rich_text.as_ref().unwrap();
    assert_eq!(3, rich_choice.segments.len());
    assert_eq!(Some("credits"), rich_choice.segments[1].token.as_deref());
    assert!(rich_choice.segments[1].bold);
    // Unknown semantic tokens stay on the wire; clients degrade them.
    assert_eq!(
        Some("future_token"),
        rich_choice.segments[2].token.as_deref()
    );
    let activity = &interaction.activities[0];
    assert!(activity.rich_title.is_none());
    assert!(activity.rich_body.is_none());
    assert_eq!(
        Some("item"),
        activity.rich_objective.as_ref().unwrap().segments[1]
            .token
            .as_deref()
    );

    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(encoded.contains(r#""richText""#), "{encoded}");
    assert!(encoded.contains(r#""richBody""#), "{encoded}");
    assert!(encoded.contains(r#""richObjective""#), "{encoded}");
    assert!(!encoded.contains(r#""token":null"#), "{encoded}");
    assert!(!encoded.contains(r#""bold":false"#), "{encoded}");
    let RenderServerMessage::Snapshot(again) = decode_server_line(&encoded).unwrap() else {
        panic!("re-encoded rich snapshot must stay a SNAPSHOT");
    };
    assert_eq!(snapshot, again);

    // Old payloads without rich fields stay free of rich keys when re-encoded.
    let old = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
        "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],
        "interaction":{
            "credits":0,
            "dialogue":{
                "sessionId":"s","dialogueId":"d","npcId":"n",
                "title":"Title","speaker":"Speaker","body":"Body",
                "choices":[{"id":"c1","text":"Plain"}]
            },
            "activities":[{"activityId":"a1","title":"T","status":"AVAILABLE"}]
        }
    }"#;
    let RenderServerMessage::Snapshot(old) = decode_server_line(old).unwrap() else {
        panic!("plain interaction must decode");
    };
    let old_json = serde_json::to_string(&old).unwrap();
    assert!(!old_json.contains("rich"), "{old_json}");
}

#[test]
fn particle_emitters_round_trip_and_stay_additive() {
    let line = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":6,"tick":42,
        "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],
        "particleEmitters":[
            {"id":"engine","presetId":"thruster","seed":9007199254740991,
             "ageSeconds":12.5,
             "position":{"x":16000.5,"y":2.0,"z":-80.25},
             "rotation":{"x":0.1,"y":0.2,"z":0.3},
             "attachId":"ship-a","attachBone":"Nozzle","scale":1.5,
             "tint":{"r":1.0,"g":0.5,"b":0.25,"a":0.75}},
            {"id":"smoke","presetId":"smoke","seed":-7,"ageSeconds":0.25,
             "attachId":null,"attachBone":null,"scale":null,"tint":null,
             "futureField":42},
            {"id":"minimal","presetId":"sparks"}
        ]
    }"#;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(line).unwrap() else {
        panic!("particle-emitter snapshot must decode as SNAPSHOT");
    };
    assert_eq!(1, snapshot.schema_version);
    assert_eq!(3, snapshot.particle_emitters.len());
    let engine = &snapshot.particle_emitters[0];
    assert_eq!("engine", engine.id);
    assert_eq!("thruster", engine.preset_id);
    assert_eq!(9_007_199_254_740_991, engine.seed);
    assert_eq!(12.5, engine.age_seconds);
    assert_eq!(16_000.5, engine.position.x);
    assert_eq!(2.0, engine.position.y);
    assert_eq!(-80.25, engine.position.z);
    assert_eq!(0.1, engine.rotation.x);
    assert_eq!(0.3, engine.rotation.z);
    assert_eq!(Some("ship-a"), engine.attach_id.as_deref());
    assert_eq!(Some("Nozzle"), engine.attach_bone.as_deref());
    assert_eq!(Some(1.5), engine.scale);
    let tint = engine.tint.expect("tint");
    assert_eq!((1.0, 0.5, 0.25, 0.75), (tint.r, tint.g, tint.b, tint.a));

    let smoke = &snapshot.particle_emitters[1];
    assert_eq!(-7, smoke.seed);
    assert_eq!(0.25, smoke.age_seconds);
    assert_eq!(oncraft_protocol::RenderVector3::default(), smoke.position);
    assert_eq!(oncraft_protocol::RenderVector3::default(), smoke.rotation);
    assert!(smoke.attach_id.is_none());
    assert!(smoke.attach_bone.is_none());
    assert!(smoke.scale.is_none());
    assert!(smoke.tint.is_none());

    let minimal = &snapshot.particle_emitters[2];
    assert_eq!("minimal", minimal.id);
    assert_eq!("sparks", minimal.preset_id);
    assert_eq!(0, minimal.seed);
    assert_eq!(0.0, minimal.age_seconds);
    assert_eq!(oncraft_protocol::RenderVector3::default(), minimal.position);
    assert_eq!(oncraft_protocol::RenderVector3::default(), minimal.rotation);
    assert!(minimal.scale.is_none());
    assert!(minimal.tint.is_none());

    let encoded = serde_json::to_string(&snapshot).unwrap();
    assert!(encoded.contains(r#""particleEmitters""#), "{encoded}");
    assert!(encoded.contains(r#""presetId":"thruster""#), "{encoded}");
    assert!(encoded.contains(r#""attachBone":"Nozzle""#), "{encoded}");
    assert!(!encoded.contains("futureField"), "{encoded}");
    // Optional emitter fields are omitted when absent, not serialized as null.
    assert!(
        !encoded.contains(r#""attachId":null"#),
        "null attachId leaked into {encoded}"
    );
    let RenderServerMessage::Snapshot(again) = decode_server_line(&encoded).unwrap() else {
        panic!("re-encoded particle-emitter snapshot must stay a SNAPSHOT");
    };
    assert_eq!(snapshot, again);

    // An empty channel is omitted, so old snapshots stay byte-compatible.
    let RenderServerMessage::Snapshot(plain) =
        decode_server_line(&fixture("snapshot-v1.json")).unwrap()
    else {
        panic!("v1 fixture must decode as SNAPSHOT");
    };
    assert!(plain.particle_emitters.is_empty());
    let plain_json = serde_json::to_string(&plain).unwrap();
    assert!(!plain_json.contains("particleEmitters"), "{plain_json}");
}

#[test]
fn malformed_json_is_rejected() {
    let error = decode_server_line("{ not json").unwrap_err();
    assert!(matches!(error, ProtocolError::MalformedJson(_)));
}

#[test]
fn malformed_snapshot_body_is_rejected() {
    // type есть, но обязательное поле systemId отсутствует.
    let line = r#"{"type":"SNAPSHOT","sequence":1,"tick":0,"worldPhase":"PLANNING","ships":[],"bodies":[]}"#;
    assert!(matches!(
        decode_server_line(line).unwrap_err(),
        ProtocolError::MalformedJson(_)
    ));
}
