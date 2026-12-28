//! Schema v2 binary codec, envelope conversion and cross-language fixture.

use oncraft_protocol::messages::{
    RenderCamera, RenderCameraMode, RenderColor, RenderCommandKind, RenderEntity, RenderMeshKind,
    RenderMessageType, RenderOrigin, RenderServerMessage, RenderShipDelta, RenderSkinnedMeshKind,
    RenderSnapshot, RenderSnapshotDelta, RenderVector3,
};
use oncraft_protocol::v2;
use oncraft_protocol::{
    decode_command_line, decode_frame, decode_server_line, encode_envelope_frame,
    envelope_from_command, envelope_from_hello, envelope_from_server_message,
    payload_from_envelope, BinaryFrameDecoder, EnvelopePayload, ProtocolError, FRAME_MAGIC,
    MAX_RENDER_FRAME_PAYLOAD,
};
use std::path::PathBuf;

fn fixture(name: &str) -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../fixtures")
        .join(name)
}

fn fixture_text(name: &str) -> String {
    std::fs::read_to_string(fixture(name))
        .unwrap()
        .trim_end_matches(['\r', '\n'])
        .to_string()
}

fn fixture_snapshot() -> RenderSnapshot {
    match decode_server_line(&fixture_text("snapshot-v1.json")).unwrap() {
        RenderServerMessage::Snapshot(snapshot) => snapshot,
        other => panic!("fixture is not a snapshot: {other:?}"),
    }
}

fn snapshot_from(envelope: &v2::RenderEnvelope) -> RenderSnapshot {
    match payload_from_envelope(envelope).unwrap() {
        EnvelopePayload::Snapshot(snapshot) => snapshot,
        other => panic!("expected snapshot, got {other:?}"),
    }
}

#[test]
fn binary_v2_drops_entities_and_camera_until_the_proto_schema_learns_them() {
    let mut snapshot = fixture_snapshot();
    snapshot.entities = vec![RenderEntity {
        id: "car".to_string(),
        mesh: RenderMeshKind::Box,
        position: RenderVector3 {
            x: 16_000.0,
            y: 0.5,
            z: -80.0,
        },
        rotation: RenderVector3 {
            x: 0.0,
            y: 0.5,
            z: 0.0,
        },
        scale: RenderVector3 {
            x: 3.0,
            y: 1.2,
            z: 6.0,
        },
        base_color: RenderColor {
            r: 0.8,
            g: 0.1,
            b: 0.05,
            a: 1.0,
        },
        metallic: 0.55,
        roughness: 0.28,
        emissive: None,
        layer: Some("cars".to_string()),
    }];
    snapshot.camera = Some(RenderCamera {
        mode: RenderCameraMode::Chase,
        target_id: Some("car".to_string()),
        distance: Some(12.0),
        height: Some(4.0),
        yaw_offset: 0.0,
        pitch_offset: 0.0,
        fov: None,
        ..Default::default()
    });

    let envelope = envelope_from_server_message(&RenderServerMessage::Snapshot(snapshot.clone()))
        .expect("v1 snapshot converts to v2");
    let restored = snapshot_from(&envelope);

    // The v1 JSON channel carries the fields...
    assert_eq!(1, snapshot.entities.len());
    assert!(snapshot.camera.is_some());
    // ...but the committed protobuf message does not; the round-trip is lossy
    // by design until a separate v2 schema change adds the channel.
    assert!(restored.entities.is_empty());
    assert!(restored.camera.is_none());
    assert_eq!(snapshot.schema_version, restored.schema_version);
}

#[test]
fn golden_kotlin_fixture_decodes_and_agrees_on_key_fields() {
    let bytes = std::fs::read(fixture("envelope-v2.bin")).unwrap();
    let envelope = decode_frame(&bytes).unwrap();
    assert_eq!(2, envelope.schema_version);

    let snapshot = snapshot_from(&envelope);
    assert_eq!("sol", snapshot.system_id);
    assert_eq!(1, snapshot.sequence);
    assert_eq!(0, snapshot.tick);
    assert_eq!(11, snapshot.bodies.len());
    assert_eq!(1, snapshot.ships.len());
    assert_eq!(200, snapshot.ships[0].max_hull_hp);
    assert_eq!("starter_ship", snapshot.ships[0].model_id);
    let interaction = snapshot.interaction.as_ref().expect("interaction");
    assert_eq!(
        Some("Ranger"),
        interaction.player.as_ref().map(|p| p.name.as_str())
    );
    assert_eq!(
        Some(&-1),
        interaction
            .player
            .as_ref()
            .unwrap()
            .reputation
            .get("traders")
    );
    assert_eq!(
        Some(RenderOrigin {
            x: 1024.0,
            y: -512.0,
            z: 0.125,
        }),
        snapshot.render_origin
    );
    assert_eq!(Some(1000.0), snapshot.space_unit);

    // The committed JSON source is the canonical protobuf JSON of the same
    // envelope.
    let json = std::fs::read_to_string(fixture("envelope-v2.json")).unwrap();
    let from_json: v2::RenderEnvelope = serde_json::from_str(&json).unwrap();
    assert_eq!(envelope, from_json);
    let snapshot_json = snapshot_from(&from_json);
    assert_eq!(snapshot.system_id, snapshot_json.system_id);
    assert_eq!(snapshot.bodies.len(), snapshot_json.bodies.len());
    assert_eq!(snapshot.render_origin, snapshot_json.render_origin);
    assert_eq!(snapshot.space_unit, snapshot_json.space_unit);
}

#[test]
fn snapshot_round_trips_through_envelope() {
    let original = fixture_snapshot();
    let envelope =
        envelope_from_server_message(&RenderServerMessage::Snapshot(original.clone())).unwrap();
    assert_eq!(2, envelope.schema_version);

    let frame = encode_envelope_frame(&envelope).unwrap();
    let decoded = decode_frame(&frame).unwrap();
    let snapshot = snapshot_from(&decoded);

    assert_eq!(original, snapshot);
    // The fixture has no floating origin: absent stays absent, not zero.
    assert_eq!(None, snapshot.render_origin);
    assert_eq!(None, snapshot.space_unit);
    // The nested v1 DTO value is preserved; only the envelope is schema 2.
    assert_eq!(1, snapshot.schema_version);
}

#[test]
fn snapshot_render_origin_and_space_unit_survive_binary_transport() {
    let mut original = fixture_snapshot();
    original.render_origin = Some(RenderOrigin {
        x: 1024.0,
        y: -512.0,
        z: 0.125,
    });
    original.space_unit = Some(1000.0);

    let envelope =
        envelope_from_server_message(&RenderServerMessage::Snapshot(original.clone())).unwrap();
    let decoded = decode_frame(&encode_envelope_frame(&envelope).unwrap()).unwrap();
    let snapshot = snapshot_from(&decoded);

    assert_eq!(original, snapshot);
    assert_eq!(Some(1000.0), snapshot.space_unit);
    let origin = snapshot.render_origin.expect("render origin");
    assert_eq!(1024.0, origin.x);
    assert_eq!(-512.0, origin.y);
    assert_eq!(0.125, origin.z);
}

#[test]
fn delta_command_ack_error_and_hello_round_trip() {
    let delta = RenderSnapshotDelta {
        schema_version: 1,
        sequence: 9,
        base_sequence: 8,
        tick: 90,
        ships: vec![RenderShipDelta {
            id: "player".to_string(),
            position: Some(oncraft_protocol::RenderPoint { x: 12.0, y: 34.0 }),
            heading: Some(1.5),
            speed: Some(4.0),
            hull_hp: Some(90),
            shield_hp: None,
            autopilot_target: None,
            clears_autopilot: true,
        }],
        added_ships: vec![],
        removed_ship_ids: vec!["gone".to_string()],
        combat: None,
        clears_combat: true,
        location: None,
        interaction: None,
        clears_interaction: false,
        r#type: RenderMessageType::SnapshotDelta,
    };
    let decoded = decode_frame(
        &encode_envelope_frame(
            &envelope_from_server_message(&RenderServerMessage::SnapshotDelta(delta.clone()))
                .unwrap(),
        )
        .unwrap(),
    )
    .unwrap();
    assert_eq!(
        EnvelopePayload::Delta(delta),
        payload_from_envelope(&decoded).unwrap()
    );

    let command = decode_command_line(&fixture_text("command-v1.json")).unwrap();
    let decoded =
        decode_frame(&encode_envelope_frame(&envelope_from_command(&command).unwrap()).unwrap())
            .unwrap();
    match payload_from_envelope(&decoded).unwrap() {
        EnvelopePayload::Command(decoded) => {
            assert_eq!(command, decoded);
            assert_eq!(RenderCommandKind::SetAutopilot, decoded.kind);
        }
        other => panic!("expected command, got {other:?}"),
    }

    let ack = match decode_server_line(&fixture_text("command-ack-v1.json")).unwrap() {
        RenderServerMessage::CommandAck(ack) => ack,
        other => panic!("expected ack, got {other:?}"),
    };
    let decoded = decode_frame(
        &encode_envelope_frame(
            &envelope_from_server_message(&RenderServerMessage::CommandAck(ack.clone())).unwrap(),
        )
        .unwrap(),
    )
    .unwrap();
    match payload_from_envelope(&decoded).unwrap() {
        EnvelopePayload::Ack(decoded) => {
            assert_eq!(ack, decoded);
            assert!(decoded.accepted);
        }
        other => panic!("expected ack, got {other:?}"),
    }

    let error = match decode_server_line(&fixture_text("protocol-error-v1.json")).unwrap() {
        RenderServerMessage::ProtocolError(error) => error,
        other => panic!("expected error, got {other:?}"),
    };
    let decoded = decode_frame(
        &encode_envelope_frame(
            &envelope_from_server_message(&RenderServerMessage::ProtocolError(error.clone()))
                .unwrap(),
        )
        .unwrap(),
    )
    .unwrap();
    match payload_from_envelope(&decoded).unwrap() {
        EnvelopePayload::Error(decoded) => assert_eq!(error, decoded),
        other => panic!("expected error, got {other:?}"),
    }

    let hello = v2::RenderClientHello {
        protocol_version: 2,
        capabilities: vec!["binary".to_string(), "snapshot-delta".to_string()],
        client: "oncraft-native/test".to_string(),
    };
    let decoded =
        decode_frame(&encode_envelope_frame(&envelope_from_hello(&hello)).unwrap()).unwrap();
    assert_eq!(
        EnvelopePayload::Hello(hello),
        payload_from_envelope(&decoded).unwrap()
    );
}

#[test]
fn skinned_bar_and_capsule_match_between_json_and_binary() {
    let json_line = fixture_text("skinned-snapshot-v1.json");
    let RenderServerMessage::Snapshot(from_json) = decode_server_line(&json_line).unwrap() else {
        panic!("skinned JSON fixture must decode as SNAPSHOT");
    };
    assert_eq!(2, from_json.skinned_entities.len());
    assert_eq!(
        RenderSkinnedMeshKind::Bar,
        from_json.skinned_entities[0].mesh
    );
    assert_eq!(
        RenderSkinnedMeshKind::Capsule,
        from_json.skinned_entities[1].mesh
    );
    assert_eq!(32, from_json.skinned_entities[0].palette.len());
    assert_eq!(32, from_json.skinned_entities[1].palette.len());
    assert_eq!(0.35, from_json.skinned_entities[1].metallic);
    assert_eq!(0.25, from_json.skinned_entities[1].roughness);

    // The same DTO round-trips through the v2 protobuf envelope.
    let envelope =
        envelope_from_server_message(&RenderServerMessage::Snapshot(from_json.clone())).unwrap();
    let restored = snapshot_from(&envelope);
    assert_eq!(from_json, restored);
    assert_eq!(from_json.skinned_entities, restored.skinned_entities);

    // The committed binary and canonical-JSON fixtures decode to the same
    // skinned values as the v1 JSON fixture.
    let bytes = std::fs::read(fixture("skinned-envelope-v2.bin")).unwrap();
    let envelope = decode_frame(&bytes).unwrap();
    let from_binary = snapshot_from(&envelope);
    assert_eq!(from_json.skinned_entities, from_binary.skinned_entities);

    let canonical_json = std::fs::read_to_string(fixture("skinned-envelope-v2.json")).unwrap();
    let from_canonical: v2::RenderEnvelope = serde_json::from_str(&canonical_json).unwrap();
    let from_canonical_snapshot = snapshot_from(&from_canonical);
    assert_eq!(
        from_json.skinned_entities,
        from_canonical_snapshot.skinned_entities
    );
}

#[test]
fn model_instances_match_between_json_and_binary() {
    let json_line = fixture_text("model-instances-snapshot-v1.json");
    let RenderServerMessage::Snapshot(from_json) = decode_server_line(&json_line).unwrap() else {
        panic!("model-instance JSON fixture must decode as SNAPSHOT");
    };
    assert_eq!(3, from_json.model_instances.len());
    assert_eq!("ship", from_json.model_instances[0].model_id);
    assert_eq!("station", from_json.model_instances[2].model_id);
    assert_eq!(Some("ships"), from_json.model_instances[0].layer.as_deref());
    assert!(from_json.model_instances[0].tint.is_some());
    assert!(from_json.model_instances[1].emissive.is_some());

    let envelope =
        envelope_from_server_message(&RenderServerMessage::Snapshot(from_json.clone())).unwrap();
    let restored = snapshot_from(&envelope);
    assert_eq!(from_json.model_instances, restored.model_instances);
    // Generic entities/camera are still JSON-v1 only; the model-instance
    // channel is expected to survive binary v2.
    assert!(restored.entities.is_empty());
    assert!(restored.camera.is_none());

    // An empty channel stays absent, so old v2 payloads re-encode identically.
    let bytes = std::fs::read(fixture("envelope-v2.bin")).unwrap();
    let old = decode_frame(&bytes).unwrap();
    let old_snapshot = snapshot_from(&old);
    assert!(old_snapshot.model_instances.is_empty());
    let reencoded =
        envelope_from_server_message(&RenderServerMessage::Snapshot(old_snapshot)).unwrap();
    assert_eq!(bytes, encode_envelope_frame(&reencoded).unwrap());
}

#[test]
fn model_instance_animation_and_attachments_survive_binary_v2() {
    let json_line = fixture_text("model-animation-snapshot-v1.json");
    let RenderServerMessage::Snapshot(from_json) = decode_server_line(&json_line).unwrap() else {
        panic!("model-animation JSON fixture must decode as SNAPSHOT");
    };
    assert_eq!(3, from_json.model_instances.len());
    assert_eq!(Some(0.25), from_json.model_instances[0].clip_time);
    assert_eq!(1, from_json.model_instances[0].attachments.len());
    assert!(from_json.model_instances[2].clip.is_none());

    let envelope =
        envelope_from_server_message(&RenderServerMessage::Snapshot(from_json.clone())).unwrap();
    let encoded = encode_envelope_frame(&envelope).unwrap();
    let decoded = decode_frame(&encoded).unwrap();
    let restored = snapshot_from(&decoded);
    assert_eq!(from_json.model_instances, restored.model_instances);

    // Presence and absence both survive the proto wire: the requested clip
    // time stays present, and the station has no clip/attachment channel.
    let Some(v2::render_envelope::Message::Snapshot(proto)) = decoded.message else {
        panic!("expected snapshot envelope");
    };
    assert_eq!(Some(0.25), proto.model_instances[0].clip_time);
    assert_eq!(Some(0.4), proto.model_instances[0].blend_weight);
    assert_eq!("hand_r", proto.model_instances[0].attachments[0].bone);
    assert_eq!(Some(0.5), proto.model_instances[0].attachments[0].clip_time);
    assert!(proto.model_instances[2].clip.is_none());
    assert!(proto.model_instances[2].attachments.is_empty());

    // Legacy model instances without animation still survive binary v2, and
    // empty channels/attachments add no fields to old payloads.
    let legacy_line = fixture_text("model-instances-snapshot-v1.json");
    let RenderServerMessage::Snapshot(legacy_from_json) = decode_server_line(&legacy_line).unwrap()
    else {
        panic!("model-instance JSON fixture must decode as SNAPSHOT");
    };
    let legacy_envelope =
        envelope_from_server_message(&RenderServerMessage::Snapshot(legacy_from_json.clone()))
            .unwrap();
    let legacy_restored = snapshot_from(&legacy_envelope);
    assert_eq!(
        legacy_from_json.model_instances,
        legacy_restored.model_instances
    );
    let Some(v2::render_envelope::Message::Snapshot(legacy_proto)) = legacy_envelope.message else {
        panic!("expected snapshot envelope");
    };
    assert!(legacy_proto.model_instances[0].clip.is_none());
    assert!(legacy_proto.model_instances[0].attachments.is_empty());
}

#[test]
fn old_v2_payload_without_skinned_field_reencodes_byte_identically() {
    let bytes = std::fs::read(fixture("envelope-v2.bin")).unwrap();
    let envelope = decode_frame(&bytes).unwrap();
    let snapshot = snapshot_from(&envelope);
    assert!(snapshot.skinned_entities.is_empty());

    let reencoded = envelope_from_server_message(&RenderServerMessage::Snapshot(snapshot)).unwrap();
    assert_eq!(bytes, encode_envelope_frame(&reencoded).unwrap());
}

#[test]
fn rich_text_round_trips_through_binary_v2() {
    let line = r#"{
        "type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
        "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],
        "interaction":{
            "credits":0,
            "dialogue":{
                "sessionId":"s","dialogueId":"d","npcId":"n",
                "title":"Title","speaker":"Speaker","body":"Body {day}",
                "choices":[{
                    "id":"c1","text":"Pay 100 credits",
                    "richText":{"segments":[
                        {"text":"Pay "},
                        {"text":"100 credits","token":"credits","bold":true}
                    ]}
                }],
                "richBody":{"segments":[
                    {"text":"Body "},
                    {"text":"3","token":"day"}
                ]}
            },
            "activities":[{
                "activityId":"a1","title":"T","status":"ACTIVE",
                "richObjective":{"segments":[{"text":"Bring 2","token":"stat"}]}
            }]
        }
    }"#;
    let RenderServerMessage::Snapshot(snapshot) = decode_server_line(line).unwrap() else {
        panic!("rich snapshot must decode");
    };
    let envelope =
        envelope_from_server_message(&RenderServerMessage::Snapshot(snapshot.clone())).unwrap();
    let encoded = encode_envelope_frame(&envelope).unwrap();
    let decoded = decode_frame(&encoded).unwrap();
    assert_eq!(
        EnvelopePayload::Snapshot(snapshot),
        payload_from_envelope(&decoded).unwrap()
    );
    let Some(v2::render_envelope::Message::Snapshot(proto)) = decoded.message else {
        panic!("expected snapshot envelope");
    };
    let interaction = proto.interaction.expect("interaction");
    let dialogue = interaction.dialogue.expect("dialogue");
    let rich_body = dialogue.rich_body.expect("rich body");
    assert_eq!(2, rich_body.segments.len());
    assert_eq!(Some("day".to_string()), rich_body.segments[1].token);
    assert!(!rich_body.segments[1].bold);
    let rich_choice = dialogue.choices[0].rich_text.as_ref().expect("rich choice");
    assert!(rich_choice.segments[1].bold);
    assert_eq!(
        Some("stat".to_string()),
        interaction.activities[0]
            .rich_objective
            .as_ref()
            .unwrap()
            .segments[0]
            .token
    );
    assert!(interaction.activities[0].rich_body.is_none());

    // Old payloads stay byte-identical without rich text.
    let old_bytes = std::fs::read(fixture("envelope-v2.bin")).unwrap();
    let old = decode_frame(&old_bytes).unwrap();
    let old_snapshot = snapshot_from(&old);
    assert!(old_snapshot
        .interaction
        .as_ref()
        .and_then(|interaction| interaction.dialogue.as_ref())
        .is_none());
    let reencoded =
        envelope_from_server_message(&RenderServerMessage::Snapshot(old_snapshot)).unwrap();
    assert_eq!(old_bytes, encode_envelope_frame(&reencoded).unwrap());
}

#[test]
fn particle_emitters_round_trip_through_binary_v2() {
    use oncraft_protocol::RenderParticleEmitter;

    let mut original = fixture_snapshot();
    original.particle_emitters = vec![
        RenderParticleEmitter {
            id: "engine".to_string(),
            preset_id: "thruster".to_string(),
            seed: -9_007_199_254_740_991,
            age_seconds: 12.5,
            position: RenderVector3 {
                x: 16_000.5,
                y: 2.0,
                z: -80.25,
            },
            rotation: RenderVector3 {
                x: 0.1,
                y: 0.2,
                z: 0.3,
            },
            attach_id: Some("ship-a".to_string()),
            attach_bone: Some("Nozzle".to_string()),
            scale: Some(1.5),
            tint: Some(RenderColor {
                r: 1.0,
                g: 0.5,
                b: 0.25,
                a: 0.75,
            }),
        },
        RenderParticleEmitter {
            id: "world".to_string(),
            preset_id: "sparks".to_string(),
            seed: 9_007_199_254_740_991,
            age_seconds: 0.25,
            position: RenderVector3::default(),
            rotation: RenderVector3::default(),
            attach_id: None,
            attach_bone: None,
            scale: None,
            tint: None,
        },
    ];

    let envelope =
        envelope_from_server_message(&RenderServerMessage::Snapshot(original.clone())).unwrap();
    let encoded = encode_envelope_frame(&envelope).unwrap();
    let decoded = decode_frame(&encoded).unwrap();
    let Some(v2::render_envelope::Message::Snapshot(proto)) = &decoded.message else {
        panic!("expected snapshot envelope");
    };
    assert_eq!(2, proto.particle_emitters.len());
    assert_eq!("thruster", proto.particle_emitters[0].preset_id);
    assert_eq!(
        Some("ship-a".to_string()),
        proto.particle_emitters[0].attach_id
    );
    assert_eq!(
        Some("Nozzle".to_string()),
        proto.particle_emitters[0].attach_bone
    );
    assert_eq!(Some(1.5), proto.particle_emitters[0].scale);
    assert!(proto.particle_emitters[0].tint.is_some());
    assert!(proto.particle_emitters[1].attach_id.is_none());
    assert!(proto.particle_emitters[1].attach_bone.is_none());
    assert!(proto.particle_emitters[1].scale.is_none());
    assert!(proto.particle_emitters[1].tint.is_none());

    let restored = snapshot_from(&decoded);
    assert_eq!(original.particle_emitters, restored.particle_emitters);
    assert_eq!(-9_007_199_254_740_991, restored.particle_emitters[0].seed);
    assert!(restored.particle_emitters[1].attach_id.is_none());
    assert!(restored.particle_emitters[1].scale.is_none());
    assert!(restored.particle_emitters[1].tint.is_none());

    // An empty channel stays absent, so old v2 payloads re-encode identically.
    let bytes = std::fs::read(fixture("envelope-v2.bin")).unwrap();
    let old = decode_frame(&bytes).unwrap();
    let old_snapshot = snapshot_from(&old);
    assert!(old_snapshot.particle_emitters.is_empty());
    let reencoded =
        envelope_from_server_message(&RenderServerMessage::Snapshot(old_snapshot)).unwrap();
    assert_eq!(bytes, encode_envelope_frame(&reencoded).unwrap());
}

#[test]
fn absent_schema_version_decodes_as_two_and_choice_defaults_true() {
    let hello = v2::RenderClientHello::default();
    let envelope = v2::RenderEnvelope {
        schema_version: 0,
        message: Some(v2::render_envelope::Message::Hello(hello)),
    };
    let _ = envelope; // envelope schema is not validated by the codec.

    let snapshot = v2::RenderSnapshot {
        sequence: 3,
        tick: 4,
        system_id: "sol".to_string(),
        interaction: Some(v2::RenderInteraction {
            dialogue: Some(v2::RenderDialogue {
                session_id: "s".to_string(),
                dialogue_id: "d".to_string(),
                npc_id: "n".to_string(),
                title: "t".to_string(),
                speaker: "sp".to_string(),
                body: "b".to_string(),
                choices: vec![v2::RenderChoice {
                    id: "ok".to_string(),
                    text: "yes".to_string(),
                    enabled: None,
                    rich_text: None,
                }],
                ..Default::default()
            }),
            ..Default::default()
        }),
        ..Default::default()
    };
    let envelope = v2::RenderEnvelope {
        schema_version: 0,
        message: Some(v2::render_envelope::Message::Snapshot(snapshot)),
    };
    let decoded = snapshot_from(&envelope);
    assert_eq!(2, decoded.schema_version);
    let mut choices = decoded.interaction.unwrap().dialogue.unwrap().choices;
    let choice = choices.remove(0);
    assert!(choice.enabled);
    assert_eq!(RenderMessageType::Snapshot, decoded.r#type);
}

#[test]
fn frame_validation_rejects_bad_magic_zero_length_oversize_and_truncation() {
    assert_eq!(
        ProtocolError::BadFrameMagic([0x58, 0x58, 0x58, 0x58]),
        decode_frame(&[0x58, 0x58, 0x58, 0x58, 0, 0, 0, 1, 9]).unwrap_err()
    );
    assert_eq!(
        ProtocolError::ZeroLengthFrame,
        decode_frame(&[FRAME_MAGIC, [0, 0, 0, 0]].concat()).unwrap_err()
    );

    let oversized = MAX_RENDER_FRAME_PAYLOAD as u32 + 1;
    let header = [FRAME_MAGIC, oversized.to_be_bytes()].concat();
    assert_eq!(
        ProtocolError::FrameTooLarge {
            bytes: oversized as u64
        },
        decode_frame(&header).unwrap_err()
    );
    assert_eq!(
        ProtocolError::TruncatedFrame,
        decode_frame(&FRAME_MAGIC).unwrap_err()
    );

    let mut too_short = Vec::new();
    too_short.extend_from_slice(&FRAME_MAGIC);
    too_short.extend_from_slice(&4u32.to_be_bytes());
    too_short.extend_from_slice(&[1, 2]);
    assert_eq!(
        ProtocolError::TruncatedFrame,
        decode_frame(&too_short).unwrap_err()
    );
}

#[test]
fn incremental_decoder_handles_split_frames_and_truncated_tail() {
    let frame = std::fs::read(fixture("envelope-v2.bin")).unwrap();
    let mut decoder = BinaryFrameDecoder::new();
    let mut decoded = Vec::new();
    for byte in &frame {
        decoded.extend(decoder.push(&[*byte]).unwrap());
    }
    assert_eq!(1, decoded.len());
    assert_eq!(0, decoder.pending_bytes());
    decoder.finish().unwrap();

    let mut decoder = BinaryFrameDecoder::new();
    let split = frame.len() - 3;
    assert!(decoder.push(&frame[..split]).unwrap().is_empty());
    assert!(decoder.pending_bytes() > 0);
    assert_eq!(ProtocolError::TruncatedFrame, decoder.finish().unwrap_err());

    let mut decoder = BinaryFrameDecoder::new();
    assert_eq!(
        ProtocolError::BadFrameMagic([0x4F, 0x58, 0x00, 0x00]),
        decoder.push(&[0x4F, 0x58]).unwrap_err()
    );
}

#[test]
fn shader_material_id_json_and_binary_round_trip() {
    let absent = fixture_text("shader-material-id-absent.json");
    let set_a = fixture_text("shader-material-id-set-a.json");
    let set_b = fixture_text("shader-material-id-set-b.json");
    let invalid = fixture_text("shader-material-id-invalid.json");

    for (json, expected) in [
        (&absent, None),
        (&set_a, Some("mat_a")),
        (&set_b, Some("mat_b")),
        (&absent, None),
    ] {
        let snapshot = match decode_server_line(json).expect("json decodes") {
            RenderServerMessage::Snapshot(snapshot) => snapshot,
            other => panic!("expected snapshot: {other:?}"),
        };
        assert_eq!(
            snapshot.model_instances[0].shader_material_id.as_deref(),
            expected
        );
        let envelope =
            envelope_from_server_message(&RenderServerMessage::Snapshot(snapshot.clone()))
                .expect("envelope");
        let bytes = encode_envelope_frame(&envelope).expect("encode frame");
        let decoded = decode_frame(&bytes).expect("decode frame");
        let round_trip = snapshot_from(&decoded);
        assert_eq!(
            round_trip.model_instances[0].shader_material_id.as_deref(),
            expected
        );
    }

    let err = decode_server_line(&invalid).expect_err("invalid shaderMaterialId rejected");
    assert!(err.to_string().contains("shaderMaterialId"));

    // Invalid value inside a real binary/proto envelope must be rejected at typed decode.
    let valid = match decode_server_line(&set_a).expect("valid json") {
        RenderServerMessage::Snapshot(snapshot) => snapshot,
        other => panic!("expected snapshot: {other:?}"),
    };
    for bad in ["bad id", ""] {
        let mut envelope =
            envelope_from_server_message(&RenderServerMessage::Snapshot(valid.clone()))
                .expect("envelope");
        if let Some(v2::render_envelope::Message::Snapshot(snapshot)) = envelope.message.as_mut() {
            snapshot.model_instances[0].shader_material_id = Some(bad.to_string());
        } else {
            panic!("snapshot payload");
        }
        let bytes = encode_envelope_frame(&envelope).expect("encode frame");
        let decoded = decode_frame(&bytes).expect("decode frame");
        let err = payload_from_envelope(&decoded)
            .expect_err("typed decode must reject invalid shaderMaterialId");
        let msg = err.to_string();
        assert!(
            msg.contains("shaderMaterialId") || msg.to_lowercase().contains("ascii"),
            "{msg}"
        );
    }
}
