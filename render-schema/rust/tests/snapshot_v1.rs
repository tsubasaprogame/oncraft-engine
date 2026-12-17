//! Round-trip checks for the prototype v2 protobuf schema.
//!
//! The fixture is the real v1 snapshot already used by the Rust client. It
//! must parse unchanged through the generated v2 types.

use oncraft_render_schema::choice_enabled_or_default;
use oncraft_render_schema::message_type;
use oncraft_render_schema::oncraft::render::v2::*;
use oncraft_render_schema::schema_version_or_default;

const SNAPSHOT_V1: &str = include_str!("../../../render-client-rs/fixtures/snapshot-v1.json");
const SKINNED_SNAPSHOT_V1: &str =
    include_str!("../../../render-client-rs/fixtures/skinned-snapshot-v1.json");
const MODEL_INSTANCES_V1: &str =
    include_str!("../../../render-client-rs/fixtures/model-instances-snapshot-v1.json");
const MODEL_ANIMATION_V1: &str =
    include_str!("../../../render-client-rs/fixtures/model-animation-snapshot-v1.json");

#[test]
fn skinned_entities_parse_with_generated_types() {
    let snapshot: RenderSnapshot =
        serde_json::from_str(SKINNED_SNAPSHOT_V1).expect("skinned fixture parses");

    assert_eq!(2, snapshot.skinned_entities.len());
    let bar = &snapshot.skinned_entities[0];
    assert_eq!("skinned-bar", bar.id);
    assert_eq!(RenderSkinnedMeshKind::Bar as i32, bar.mesh);
    assert_eq!(32, bar.palette.len());
    assert_eq!(0.25, bar.rotation.as_ref().expect("rotation").y);
    assert_eq!(0.15, bar.metallic);

    let capsule = &snapshot.skinned_entities[1];
    assert_eq!("skinned-capsule", capsule.id);
    assert_eq!(RenderSkinnedMeshKind::Capsule as i32, capsule.mesh);
    assert_eq!(32, capsule.palette.len());
    assert_eq!(0.5, capsule.palette[29]);
    assert_eq!(0.35, capsule.metallic);
    assert_eq!(0.25, capsule.roughness);
    assert_eq!(0.15, capsule.base_color.as_ref().expect("baseColor").r);

    let json = serde_json::to_string(&snapshot).expect("skinned snapshot serializes");
    let reparsed: RenderSnapshot = serde_json::from_str(&json).expect("skinned snapshot reparses");
    assert_eq!(snapshot.skinned_entities, reparsed.skinned_entities);
}

#[test]
fn model_instances_parse_and_round_trip_with_generated_types() {
    let snapshot: RenderSnapshot =
        serde_json::from_str(MODEL_INSTANCES_V1).expect("model-instance fixture parses");

    assert_eq!(3, snapshot.model_instances.len());
    let first = &snapshot.model_instances[0];
    assert_eq!("ship-a", first.id);
    assert_eq!("ship", first.model_id);
    assert_eq!(-3.0, first.position.as_ref().expect("position").x);
    assert_eq!(0.35, first.rotation.as_ref().expect("rotation").y);
    assert_eq!(1.0, first.scale.as_ref().expect("scale").x);
    let tint = first.tint.as_ref().expect("tint");
    assert_eq!(0.8, tint.r);
    assert_eq!(first.layer.as_deref(), Some("ships"));
    assert!(first.emissive.is_none());

    let second = &snapshot.model_instances[1];
    assert!(second.tint.is_none());
    let emissive = second.emissive.as_ref().expect("emissive");
    assert_eq!(0.2, emissive.g);

    let station = &snapshot.model_instances[2];
    assert_eq!("station", station.model_id);
    assert_eq!(2.0, station.scale.as_ref().expect("scale").x);

    let json = serde_json::to_string(&snapshot).expect("model-instance snapshot serializes");
    let reparsed: RenderSnapshot = serde_json::from_str(&json).expect("reparses");
    assert_eq!(snapshot.model_instances, reparsed.model_instances);
}

#[test]
fn model_instance_animation_and_attachments_round_trip_with_generated_types() {
    let snapshot: RenderSnapshot =
        serde_json::from_str(MODEL_ANIMATION_V1).expect("model-animation fixture parses");

    assert_eq!(3, snapshot.model_instances.len());
    let animated = &snapshot.model_instances[0];
    assert_eq!(animated.clip.as_deref(), Some("idle"));
    assert_eq!(animated.clip_time, Some(0.25));
    assert_eq!(animated.next_clip.as_deref(), Some("wave"));
    assert_eq!(animated.next_clip_time, Some(0.1));
    assert_eq!(animated.blend_weight, Some(0.4));
    let torch = &animated.attachments[0];
    assert_eq!(torch.bone, "hand_r");
    assert_eq!(torch.model_id, "torch");
    assert_eq!(torch.position.as_ref().expect("position").x, 0.1);
    assert_eq!(torch.rotation.as_ref().expect("rotation").y, 0.5);
    assert_eq!(torch.scale.as_ref().expect("scale").x, 1.0);
    assert_eq!(torch.clip.as_deref(), Some("glow"));
    assert_eq!(torch.clip_time, Some(0.5));
    assert_eq!(torch.next_clip.as_deref(), Some("flare"));
    assert_eq!(torch.next_clip_time, Some(0.05));
    assert_eq!(torch.blend_weight, Some(0.25));
    assert!(snapshot.model_instances[1].next_clip.is_none());
    assert!(snapshot.model_instances[1].attachments[0].clip.is_none());
    assert!(snapshot.model_instances[2].clip.is_none());
    assert!(snapshot.model_instances[2].attachments.is_empty());

    let json = serde_json::to_string(&snapshot).expect("model-animation snapshot serializes");
    let reparsed: RenderSnapshot = serde_json::from_str(&json).expect("reparses");
    assert_eq!(snapshot.model_instances, reparsed.model_instances);
}

#[test]
fn snapshot_v1_parses_with_generated_types() {
    let snapshot: RenderSnapshot = serde_json::from_str(SNAPSHOT_V1).expect("v1 fixture parses");

    assert_eq!(snapshot.schema_version, 1);
    assert_eq!(snapshot.sequence, 1);
    assert_eq!(snapshot.tick, 0);
    assert_eq!(snapshot.system_id, "sol");
    assert_eq!(snapshot.world_phase, RenderWorldPhase::Planning as i32);
    assert_eq!(
        message_type::snapshot(&snapshot),
        RenderMessageType::Snapshot
    );

    assert_eq!(snapshot.ships.len(), 1);
    let ship = &snapshot.ships[0];
    assert_eq!(ship.id, "219bcf81-0113-4b73-9ffd-52d1bf36eecc");
    assert!(ship.player);
    let position = ship.position.as_ref().expect("ship position");
    assert_eq!(position.x, 0.0);
    assert_eq!(position.y, 0.0);
    assert_eq!(ship.heading, 0.0);
    assert_eq!(ship.speed, 0.0);
    assert_eq!(ship.hull_hp, 200);
    assert_eq!(ship.max_hull_hp, 200);
    assert_eq!(ship.shield_hp, 100);
    assert_eq!(ship.max_shield_hp, 100);
    assert_eq!(ship.model_id, "starter_ship");
    assert_eq!(ship.modules.len(), 11);
    assert_eq!(ship.modules[0].module_id, "laser_mk1");
    assert_eq!(ship.modules[0].energy_allocation, 100);
    assert_eq!(ship.weapons.len(), 4);
    assert_eq!(ship.weapons[2].damage_type, "EXPLOSIVE");
    assert_eq!(ship.shield_reduction_percent, 10);
    assert!(ship.autopilot_target.is_none());

    assert_eq!(snapshot.bodies.len(), 11);
    assert_eq!(snapshot.bodies[0].id, "earth");
    assert_eq!(snapshot.bodies[0].kind, render_body::Kind::Planet as i32);
    assert_eq!(snapshot.bodies[1].kind, render_body::Kind::Moon as i32);
    assert!(snapshot.bodies[0].orbit_radius.is_none());

    assert!(snapshot.combat.is_none());
    assert!(snapshot.star.is_none());
    assert_eq!(snapshot.jump_points.len(), 3);
    assert_eq!(snapshot.jump_points[0].target_system_id, "alpha_centauri");

    let location = snapshot.location.as_ref().expect("location");
    assert_eq!(location.kind, render_location::Kind::Space as i32);
    assert_eq!(location.system_id, "sol");
    assert!(location.planet_id.is_none());
    assert!(location.facilities.is_empty());
    assert!(location.pending_landing.is_none());

    let interaction = snapshot.interaction.as_ref().expect("interaction");
    assert_eq!(interaction.credits, 1000);
    let player = interaction.player.as_ref().expect("player");
    assert_eq!(player.player_id, "local_player");
    assert_eq!(player.name, "Ranger");
    assert_eq!(player.reputation.get("traders"), Some(&-1));
    assert_eq!(interaction.activities.len(), 1);
    let activity = &interaction.activities[0];
    assert_eq!(activity.activity_id, "mechanics_showcase");
    assert_eq!(activity.status, RenderActivityStatus::Active as i32);
    assert_eq!(activity.current_step_id.as_deref(), Some("patrol_sync"));
    assert_eq!(activity.reward.as_ref().expect("reward").credits, 300);
    assert!(interaction.market.is_none());
    assert!(interaction.fuel.is_none());
    assert!(interaction.cargo.is_none());
}

#[test]
fn snapshot_v1_round_trips_through_json() {
    let snapshot: RenderSnapshot = serde_json::from_str(SNAPSHOT_V1).expect("v1 fixture parses");
    let encoded = serde_json::to_string(&snapshot).expect("serialize v2 types");
    let reparsed: RenderSnapshot = serde_json::from_str(&encoded).expect("reparse emitted JSON");

    assert_eq!(reparsed.schema_version, 1);
    assert_eq!(reparsed.sequence, snapshot.sequence);
    assert_eq!(reparsed.tick, snapshot.tick);
    assert_eq!(reparsed.ships.len(), snapshot.ships.len());
    assert_eq!(reparsed.bodies.len(), snapshot.bodies.len());
    assert_eq!(reparsed.jump_points.len(), snapshot.jump_points.len());
    assert_eq!(
        reparsed
            .interaction
            .as_ref()
            .unwrap()
            .player
            .as_ref()
            .unwrap()
            .reputation,
        snapshot
            .interaction
            .as_ref()
            .unwrap()
            .player
            .as_ref()
            .unwrap()
            .reputation
    );
    assert_eq!(
        message_type::snapshot(&reparsed),
        RenderMessageType::Snapshot
    );
}

#[test]
fn unknown_json_fields_are_ignored_like_v1() {
    let with_future_field = SNAPSHOT_V1.replacen('{', "{\"futureField\":123,", 1);
    let snapshot: RenderSnapshot =
        serde_json::from_str(&with_future_field).expect("unknown field is skipped");
    assert_eq!(snapshot.schema_version, 1);
    assert_eq!(snapshot.ships.len(), 1);
}

#[test]
fn delta_command_ack_and_error_shapes_match_v1() {
    let delta: RenderSnapshotDelta = serde_json::from_str(
        r#"{
            "schemaVersion": 2,
            "sequence": 5,
            "baseSequence": 4,
            "tick": 10,
            "ships": [{"id": "s1", "hullHp": 50, "clearsAutopilot": true}],
            "addedShips": [],
            "removedShipIds": ["gone"],
            "clearsCombat": true,
            "type": "SNAPSHOT_DELTA"
        }"#,
    )
    .expect("delta parses");
    assert_eq!(delta.base_sequence, 4);
    assert_eq!(delta.ships[0].hull_hp, Some(50));
    assert!(delta.ships[0].position.is_none());
    assert!(delta.ships[0].clears_autopilot);
    assert_eq!(delta.removed_ship_ids, vec!["gone"]);
    assert!(delta.clears_combat);
    assert_eq!(
        message_type::snapshot_delta(&delta),
        RenderMessageType::SnapshotDelta
    );

    let command: RenderCommand = serde_json::from_str(
        r#"{
            "schemaVersion": 2,
            "commandId": "c1",
            "kind": "SET_AUTOPILOT",
            "x": 10,
            "y": 20,
            "targetId": "t1",
            "type": "COMMAND"
        }"#,
    )
    .expect("command parses");
    assert_eq!(command.kind, RenderCommandKind::SetAutopilot as i32);
    assert_eq!(command.x, Some(10));
    assert_eq!(command.target_id.as_deref(), Some("t1"));
    assert_eq!(message_type::command(&command), RenderMessageType::Command);

    let ack: CommandAck = serde_json::from_str(
        r#"{"schemaVersion":2,"commandId":"c1","accepted":true,"type":"COMMAND_ACK"}"#,
    )
    .expect("ack parses");
    assert!(ack.accepted);
    assert_eq!(
        message_type::command_ack(&ack),
        RenderMessageType::CommandAck
    );

    let error: RenderProtocolError = serde_json::from_str(
        r#"{"schemaVersion":2,"code":"INCOMPATIBLE_SCHEMA","message":"bad","type":"PROTOCOL_ERROR"}"#,
    )
    .expect("protocol error parses");
    assert_eq!(error.code, "INCOMPATIBLE_SCHEMA");
    assert_eq!(
        message_type::protocol_error(&error),
        RenderMessageType::ProtocolError
    );
}

#[test]
fn v2_defaults_are_explicit_helpers() {
    assert_eq!(schema_version_or_default(0), 2);
    assert_eq!(schema_version_or_default(1), 1);

    let choice: RenderChoice = serde_json::from_str(r#"{"id":"a","text":"b"}"#).unwrap();
    assert_eq!(choice.enabled, None);
    assert!(choice_enabled_or_default(choice.enabled));

    let disabled: RenderChoice =
        serde_json::from_str(r#"{"id":"a","text":"b","enabled":false}"#).unwrap();
    assert_eq!(disabled.enabled, Some(false));
    assert!(!choice_enabled_or_default(disabled.enabled));
}
