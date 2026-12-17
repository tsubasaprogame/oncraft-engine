//! Transitional v1 DTO <-> schema v2 protobuf envelope conversion.
//!
//! Conversion goes through protobuf canonical JSON (pbjson) so the v1 serde
//! DTOs remain the source of truth for field names and defaults. pbjson omits
//! default-valued fields, while several v1 DTO fields are required, so
//! [`proto_to_dto`] fills the v1 defaults after decoding. This mirrors the
//! Kotlin `JsonFormat` path (`includingDefaultValueFields`).

use prost::Message;
use serde::de::DeserializeOwned;
use serde::Serialize;
use serde_json::{Map, Value};

use crate::error::ProtocolError;
use crate::messages::{
    CommandAck, RenderCommand, RenderProtocolError, RenderServerMessage, RenderSnapshot,
    RenderSnapshotDelta,
};
use crate::v2::{self, RenderEnvelope};
use v2::render_envelope::Message as EnvelopeMessage;

/// Decoded envelope payload, regardless of direction.
///
/// The variants intentionally stay inline so they mirror the v1 DTOs one to
/// one; the enum is short-lived and boxing would only change call-site
/// ergonomics.
#[allow(clippy::large_enum_variant)]
#[derive(Debug, Clone, PartialEq)]
pub enum EnvelopePayload {
    Snapshot(RenderSnapshot),
    Delta(RenderSnapshotDelta),
    Ack(CommandAck),
    Error(RenderProtocolError),
    Command(RenderCommand),
    Hello(v2::RenderClientHello),
}

/// Builds a v2 envelope for a server -> client message.
pub fn envelope_from_server_message(
    message: &RenderServerMessage,
) -> Result<RenderEnvelope, ProtocolError> {
    let payload = match message {
        RenderServerMessage::Snapshot(snapshot) => {
            EnvelopeMessage::Snapshot(dto_to_proto(snapshot)?)
        }
        RenderServerMessage::SnapshotDelta(delta) => EnvelopeMessage::Delta(dto_to_proto(delta)?),
        RenderServerMessage::CommandAck(ack) => EnvelopeMessage::Ack(dto_to_proto(ack)?),
        RenderServerMessage::ProtocolError(error) => EnvelopeMessage::Error(dto_to_proto(error)?),
    };
    Ok(RenderEnvelope {
        schema_version: v2::RENDER_BINARY_SCHEMA_VERSION,
        message: Some(payload),
    })
}

/// Builds a v2 envelope for a client -> server command.
pub fn envelope_from_command(command: &RenderCommand) -> Result<RenderEnvelope, ProtocolError> {
    Ok(RenderEnvelope {
        schema_version: v2::RENDER_BINARY_SCHEMA_VERSION,
        message: Some(EnvelopeMessage::Command(dto_to_proto(command)?)),
    })
}

/// Builds a v2 client hello envelope.
pub fn envelope_from_hello(hello: &v2::RenderClientHello) -> RenderEnvelope {
    RenderEnvelope {
        schema_version: v2::RENDER_BINARY_SCHEMA_VERSION,
        message: Some(EnvelopeMessage::Hello(hello.clone())),
    }
}

/// Decodes an envelope, converting its payload into the v1 DTOs.
pub fn payload_from_envelope(envelope: &RenderEnvelope) -> Result<EnvelopePayload, ProtocolError> {
    let message = envelope
        .message
        .as_ref()
        .ok_or_else(|| ProtocolError::EnvelopeConversion("empty render envelope".to_string()))?;
    match message {
        EnvelopeMessage::Snapshot(value) => Ok(EnvelopePayload::Snapshot(proto_to_dto(
            value,
            normalize_snapshot,
        )?)),
        EnvelopeMessage::Delta(value) => Ok(EnvelopePayload::Delta(proto_to_dto(
            value,
            normalize_delta,
        )?)),
        EnvelopeMessage::Ack(value) => {
            Ok(EnvelopePayload::Ack(proto_to_dto(value, normalize_ack)?))
        }
        EnvelopeMessage::Error(value) => Ok(EnvelopePayload::Error(proto_to_dto(
            value,
            normalize_error,
        )?)),
        EnvelopeMessage::Command(value) => Ok(EnvelopePayload::Command(proto_to_dto(
            value,
            normalize_command,
        )?)),
        EnvelopeMessage::Hello(value) => Ok(EnvelopePayload::Hello(value.clone())),
    }
}

/// Encodes an envelope into a complete frame (tests and clients).
pub fn encode_envelope_frame(envelope: &RenderEnvelope) -> Result<Vec<u8>, ProtocolError> {
    crate::binary::encode_frame(&envelope.encode_to_vec())
}

fn dto_to_proto<T: DeserializeOwned>(value: &impl Serialize) -> Result<T, ProtocolError> {
    let json = serde_json::to_value(value)
        .map_err(|error| ProtocolError::EnvelopeConversion(error.to_string()))?;
    serde_json::from_value(json)
        .map_err(|error| ProtocolError::EnvelopeConversion(error.to_string()))
}

fn proto_to_dto<T: DeserializeOwned>(
    value: &impl Serialize,
    normalize: fn(&mut Value),
) -> Result<T, ProtocolError> {
    let mut json = serde_json::to_value(value)
        .map_err(|error| ProtocolError::EnvelopeConversion(error.to_string()))?;
    normalize(&mut json);
    serde_json::from_value(json)
        .map_err(|error| ProtocolError::EnvelopeConversion(error.to_string()))
}

// ---- Normalisation helpers -------------------------------------------------

fn object(value: &mut Value) -> &mut Map<String, Value> {
    if !value.is_object() {
        *value = Value::Object(Map::new());
    }
    value.as_object_mut().expect("object was just installed")
}

fn fill_str(map: &mut Map<String, Value>, key: &str, value: &str) {
    map.entry(key.to_string())
        .or_insert_with(|| Value::String(value.to_string()));
}

fn fill_bool(map: &mut Map<String, Value>, key: &str, value: bool) {
    map.entry(key.to_string()).or_insert(Value::Bool(value));
}

fn fill_i32(map: &mut Map<String, Value>, key: &str, value: i32) {
    map.entry(key.to_string())
        .or_insert_with(|| Value::Number(value.into()));
}

fn fill_i64(map: &mut Map<String, Value>, key: &str, value: i64) {
    map.entry(key.to_string())
        .or_insert_with(|| Value::Number(value.into()));
}

fn fill_f64(map: &mut Map<String, Value>, key: &str, value: f64) {
    map.entry(key.to_string()).or_insert_with(|| {
        Value::Number(serde_json::Number::from_f64(value).unwrap_or_else(|| 0.into()))
    });
}

fn fill_array(map: &mut Map<String, Value>, key: &str) {
    map.entry(key.to_string())
        .or_insert_with(|| Value::Array(Vec::new()));
}

fn fill_object(map: &mut Map<String, Value>, key: &str) {
    map.entry(key.to_string())
        .or_insert_with(|| Value::Object(Map::new()));
}

/// Canonical protobuf JSON emits 64-bit integers as strings; the v1 serde DTO
/// expects JSON numbers. Coerce only the known i64 fields.
fn coerce_i64(map: &mut Map<String, Value>, key: &str) {
    let parsed = match map.get(key) {
        Some(Value::String(text)) => text.parse::<i64>().ok(),
        _ => None,
    };
    if let Some(value) = parsed {
        map.insert(key.to_string(), Value::Number(value.into()));
    }
}

fn schema_version_v2(map: &mut Map<String, Value>) {
    map.entry("schemaVersion".to_string())
        .or_insert_with(|| Value::Number(v2::RENDER_BINARY_SCHEMA_VERSION.into()));
}

fn normalize_point(value: &mut Value) {
    let map = object(value);
    fill_f64(map, "x", 0.0);
    fill_f64(map, "y", 0.0);
}

fn normalize_module(value: &mut Value) {
    let map = object(value);
    fill_i32(map, "slotIndex", 0);
    fill_str(map, "moduleId", "");
    fill_bool(map, "enabled", false);
    fill_i32(map, "energyAllocation", 0);
}

fn normalize_weapon(value: &mut Value) {
    let map = object(value);
    fill_i32(map, "slotIndex", 0);
    fill_str(map, "moduleId", "");
    fill_i32(map, "damage", 0);
    fill_i32(map, "range", 0);
    fill_i32(map, "initiative", 0);
    fill_str(map, "damageType", "");
}

fn normalize_weapon_target(value: &mut Value) {
    let map = object(value);
    fill_i32(map, "slotIndex", 0);
    fill_str(map, "targetId", "");
}

fn normalize_shot(value: &mut Value) {
    let map = object(value);
    fill_str(map, "shooterId", "");
    fill_str(map, "targetId", "");
    fill_object(map, "from");
    fill_object(map, "to");
    if let Some(from) = map.get_mut("from") {
        normalize_point(from);
    }
    if let Some(to) = map.get_mut("to") {
        normalize_point(to);
    }
    fill_i32(map, "damage", 0);
    fill_str(map, "moduleId", "");
    fill_i32(map, "slotIndex", 0);
    fill_str(map, "damageType", "");
    fill_i32(map, "volleyIndex", 0);
    fill_i32(map, "delayTicks", 0);
}

fn normalize_combat(value: &mut Value) {
    let map = object(value);
    fill_i32(map, "turnNumber", 0);
    fill_i32(map, "resolutionTicksTotal", 0);
    fill_i32(map, "tickRemaining", 0);
    for key in ["weaponTargets", "lastShots"] {
        fill_array(map, key);
        if let Some(items) = map.get_mut(key).and_then(Value::as_array_mut) {
            for item in items {
                if key == "weaponTargets" {
                    normalize_weapon_target(item);
                } else {
                    normalize_shot(item);
                }
            }
        }
    }
}

fn normalize_ship(value: &mut Value) {
    let map = object(value);
    fill_str(map, "id", "");
    fill_bool(map, "player", false);
    fill_object(map, "position");
    if let Some(position) = map.get_mut("position") {
        normalize_point(position);
    }
    fill_f64(map, "heading", 0.0);
    fill_f64(map, "speed", 0.0);
    fill_i32(map, "hullHp", 0);
    fill_i32(map, "maxHullHp", 0);
    fill_i32(map, "shieldHp", 0);
    fill_i32(map, "maxShieldHp", 0);
    fill_str(map, "modelId", "");
    fill_array(map, "modules");
    fill_array(map, "weapons");
    if let Some(modules) = map.get_mut("modules").and_then(Value::as_array_mut) {
        for module in modules {
            normalize_module(module);
        }
    }
    if let Some(weapons) = map.get_mut("weapons").and_then(Value::as_array_mut) {
        for weapon in weapons {
            normalize_weapon(weapon);
        }
    }
    if let Some(autopilot) = map.get_mut("autopilotTarget") {
        normalize_point(autopilot);
    }
}

fn normalize_body(value: &mut Value) {
    let map = object(value);
    fill_str(map, "id", "");
    fill_str(map, "kind", "PLANET");
    fill_object(map, "position");
    if let Some(position) = map.get_mut("position") {
        normalize_point(position);
    }
    fill_f64(map, "radius", 0.0);
    fill_str(map, "modelId", "");
    if let Some(center) = map.get_mut("orbitCenter") {
        normalize_point(center);
    }
}

fn normalize_star(value: &mut Value) {
    let map = object(value);
    fill_str(map, "starClass", "");
    fill_object(map, "position");
    if let Some(position) = map.get_mut("position") {
        normalize_point(position);
    }
    fill_f64(map, "radius", 0.0);
}

fn normalize_jump_point(value: &mut Value) {
    let map = object(value);
    fill_str(map, "id", "");
    fill_str(map, "targetSystemId", "");
    fill_object(map, "position");
    if let Some(position) = map.get_mut("position") {
        normalize_point(position);
    }
    fill_f64(map, "radius", 0.0);
}

fn normalize_facility(value: &mut Value) {
    let map = object(value);
    fill_str(map, "id", "");
    fill_str(map, "name", "");
    fill_str(map, "kind", "");
}

fn normalize_landing(value: &mut Value) {
    let map = object(value);
    fill_str(map, "targetId", "");
    fill_i64(map, "requestTick", 0);
    coerce_i64(map, "requestTick");
}

fn normalize_location(value: &mut Value) {
    let map = object(value);
    fill_array(map, "facilities");
    if let Some(facilities) = map.get_mut("facilities").and_then(Value::as_array_mut) {
        for facility in facilities {
            normalize_facility(facility);
        }
    }
    fill_array(map, "landableTargetIds");
    if let Some(landing) = map.get_mut("pendingLanding") {
        normalize_landing(landing);
    }
}

fn normalize_rich_text(value: &mut Value) {
    let map = object(value);
    fill_array(map, "segments");
    if let Some(segments) = map.get_mut("segments").and_then(Value::as_array_mut) {
        for segment in segments {
            let segment = object(segment);
            fill_str(segment, "text", "");
            fill_bool(segment, "bold", false);
        }
    }
}

fn normalize_choice(value: &mut Value) {
    let map = object(value);
    fill_str(map, "id", "");
    fill_str(map, "text", "");
    // `enabled` stays absent when the field has no proto presence; the v1 DTO
    // default is true. An explicit false is preserved by pbjson.
    if let Some(rich) = map.get_mut("richText") {
        normalize_rich_text(rich);
    }
}

fn normalize_reward(value: &mut Value) {
    let map = object(value);
    fill_i64(map, "credits", 0);
    coerce_i64(map, "credits");
    fill_array(map, "items");
    if let Some(items) = map.get_mut("items").and_then(Value::as_array_mut) {
        for item in items {
            let item = object(item);
            fill_str(item, "itemId", "");
            fill_i32(item, "count", 0);
        }
    }
    fill_array(map, "unlocks");
    fill_array(map, "nextActivityIds");
}

fn normalize_activity(value: &mut Value) {
    let map = object(value);
    fill_str(map, "activityId", "");
    fill_str(map, "title", "");
    fill_str(map, "status", "AVAILABLE");
    fill_array(map, "choices");
    if let Some(choices) = map.get_mut("choices").and_then(Value::as_array_mut) {
        for choice in choices {
            normalize_choice(choice);
        }
    }
    fill_object(map, "reward");
    if let Some(reward) = map.get_mut("reward") {
        normalize_reward(reward);
    }
    for key in ["richTitle", "richBody", "richObjective"] {
        if let Some(rich) = map.get_mut(key) {
            normalize_rich_text(rich);
        }
    }
}

fn normalize_dialogue(value: &mut Value) {
    let map = object(value);
    fill_str(map, "sessionId", "");
    fill_str(map, "dialogueId", "");
    fill_str(map, "npcId", "");
    fill_str(map, "title", "");
    fill_str(map, "speaker", "");
    fill_str(map, "body", "");
    fill_array(map, "choices");
    if let Some(choices) = map.get_mut("choices").and_then(Value::as_array_mut) {
        for choice in choices {
            normalize_choice(choice);
        }
    }
    for key in ["richTitle", "richSpeaker", "richBody"] {
        if let Some(rich) = map.get_mut(key) {
            normalize_rich_text(rich);
        }
    }
}

fn normalize_player(value: &mut Value) {
    let map = object(value);
    fill_str(map, "playerId", "");
    fill_str(map, "name", "");
}

fn normalize_offer(value: &mut Value) {
    let map = object(value);
    fill_str(map, "templateId", "");
    fill_str(map, "kind", "");
    fill_i64(map, "price", 0);
    coerce_i64(map, "price");
    fill_i32(map, "ownedCount", 0);
    fill_bool(map, "canBuy", false);
    fill_i64(map, "sellPrice", 0);
    coerce_i64(map, "sellPrice");
    fill_array(map, "sellableInstanceIds");
}

fn normalize_fuel(value: &mut Value) {
    let map = object(value);
    fill_i32(map, "amount", 0);
    fill_i32(map, "capacity", 0);
    fill_i64(map, "refuelCost", 0);
    coerce_i64(map, "refuelCost");
}

fn normalize_cargo(value: &mut Value) {
    let map = object(value);
    fill_i32(map, "used", 0);
    fill_i32(map, "capacity", 0);
}

fn normalize_interaction(value: &mut Value) {
    let map = object(value);
    fill_i64(map, "credits", 0);
    coerce_i64(map, "credits");
    if let Some(player) = map.get_mut("player") {
        normalize_player(player);
    }
    if let Some(dialogue) = map.get_mut("dialogue") {
        normalize_dialogue(dialogue);
    }
    fill_array(map, "activities");
    if let Some(activities) = map.get_mut("activities").and_then(Value::as_array_mut) {
        for activity in activities {
            normalize_activity(activity);
        }
    }
    if let Some(market) = map.get_mut("market") {
        let market = object(market);
        fill_array(market, "offers");
        if let Some(offers) = market.get_mut("offers").and_then(Value::as_array_mut) {
            for offer in offers {
                normalize_offer(offer);
            }
        }
    }
    if let Some(fuel) = map.get_mut("fuel") {
        normalize_fuel(fuel);
    }
    if let Some(cargo) = map.get_mut("cargo") {
        normalize_cargo(cargo);
    }
}

fn normalize_model_instance(value: &mut Value) {
    let map = object(value);
    fill_str(map, "id", "");
    fill_str(map, "modelId", "");
    normalize_model_instance_transform(map);
    if let Some(attachments) = map.get_mut("attachments").and_then(Value::as_array_mut) {
        for attachment in attachments {
            let attachment_map = object(attachment);
            fill_str(attachment_map, "bone", "");
            fill_str(attachment_map, "modelId", "");
            normalize_model_instance_transform(attachment_map);
        }
    }
}

fn normalize_model_instance_transform(map: &mut Map<String, Value>) {
    if let Some(position) = map.get_mut("position") {
        let position = object(position);
        fill_f64(position, "x", 0.0);
        fill_f64(position, "y", 0.0);
        fill_f64(position, "z", 0.0);
    }
    if let Some(rotation) = map.get_mut("rotation") {
        let rotation = object(rotation);
        fill_f64(rotation, "x", 0.0);
        fill_f64(rotation, "y", 0.0);
        fill_f64(rotation, "z", 0.0);
    }
    if let Some(scale) = map.get_mut("scale") {
        let scale = object(scale);
        fill_f64(scale, "x", 1.0);
        fill_f64(scale, "y", 1.0);
        fill_f64(scale, "z", 1.0);
    }
}

fn normalize_particle_emitter(value: &mut Value) {
    let map = object(value);
    fill_str(map, "id", "");
    fill_str(map, "presetId", "");
    fill_i64(map, "seed", 0);
    coerce_i64(map, "seed");
    fill_f64(map, "ageSeconds", 0.0);
    if let Some(position) = map.get_mut("position") {
        let position = object(position);
        fill_f64(position, "x", 0.0);
        fill_f64(position, "y", 0.0);
        fill_f64(position, "z", 0.0);
    }
    if let Some(rotation) = map.get_mut("rotation") {
        let rotation = object(rotation);
        fill_f64(rotation, "x", 0.0);
        fill_f64(rotation, "y", 0.0);
        fill_f64(rotation, "z", 0.0);
    }
}

fn normalize_snapshot(value: &mut Value) {
    let map = object(value);
    schema_version_v2(map);
    fill_i64(map, "sequence", 0);
    fill_i64(map, "tick", 0);
    coerce_i64(map, "sequence");
    coerce_i64(map, "tick");
    fill_str(map, "systemId", "");
    fill_str(map, "worldPhase", "PLANNING");
    fill_array(map, "ships");
    fill_array(map, "bodies");
    if let Some(ships) = map.get_mut("ships").and_then(Value::as_array_mut) {
        for ship in ships {
            normalize_ship(ship);
        }
    }
    if let Some(bodies) = map.get_mut("bodies").and_then(Value::as_array_mut) {
        for body in bodies {
            normalize_body(body);
        }
    }
    if let Some(combat) = map.get_mut("combat") {
        normalize_combat(combat);
    }
    if let Some(location) = map.get_mut("location") {
        normalize_location(location);
    }
    if let Some(interaction) = map.get_mut("interaction") {
        normalize_interaction(interaction);
    }
    fill_array(map, "jumpPoints");
    if let Some(jump_points) = map.get_mut("jumpPoints").and_then(Value::as_array_mut) {
        for jump in jump_points {
            normalize_jump_point(jump);
        }
    }
    if let Some(star) = map.get_mut("star") {
        normalize_star(star);
    }
    if let Some(instances) = map.get_mut("modelInstances").and_then(Value::as_array_mut) {
        for instance in instances {
            normalize_model_instance(instance);
        }
    }
    if let Some(emitters) = map
        .get_mut("particleEmitters")
        .and_then(Value::as_array_mut)
    {
        for emitter in emitters {
            normalize_particle_emitter(emitter);
        }
    }
}

fn normalize_delta(value: &mut Value) {
    let map = object(value);
    schema_version_v2(map);
    fill_i64(map, "sequence", 0);
    fill_i64(map, "baseSequence", 0);
    fill_i64(map, "tick", 0);
    coerce_i64(map, "sequence");
    coerce_i64(map, "baseSequence");
    coerce_i64(map, "tick");
    fill_array(map, "ships");
    if let Some(ships) = map.get_mut("ships").and_then(Value::as_array_mut) {
        for ship in ships {
            let ship = object(ship);
            fill_str(ship, "id", "");
            if let Some(position) = ship.get_mut("position") {
                normalize_point(position);
            }
        }
    }
    fill_array(map, "addedShips");
    if let Some(ships) = map.get_mut("addedShips").and_then(Value::as_array_mut) {
        for ship in ships {
            normalize_ship(ship);
        }
    }
    fill_array(map, "removedShipIds");
    if let Some(combat) = map.get_mut("combat") {
        normalize_combat(combat);
    }
    if let Some(location) = map.get_mut("location") {
        normalize_location(location);
    }
    if let Some(interaction) = map.get_mut("interaction") {
        normalize_interaction(interaction);
    }
}

fn normalize_command(value: &mut Value) {
    let map = object(value);
    schema_version_v2(map);
    fill_str(map, "commandId", "");
    fill_str(map, "kind", "START_TURN");
}

fn normalize_ack(value: &mut Value) {
    let map = object(value);
    schema_version_v2(map);
    fill_str(map, "commandId", "");
    fill_bool(map, "accepted", false);
}

fn normalize_error(value: &mut Value) {
    let map = object(value);
    schema_version_v2(map);
    fill_str(map, "code", "");
    fill_str(map, "message", "");
}
