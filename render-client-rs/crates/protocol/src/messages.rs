//! DTO-слой: байтово-совместимое зеркало `RenderContract.kt`.
//!
//! Правило совместимости (см. docs/superpowers/specs/2026-11-10-rust-wgpu-client-design.md):
//! имена полей и default-значения — 1:1 из Kotlin-контракта. Jackson моста
//! работает с `FAIL_ON_UNKNOWN_PROPERTIES = false`, поэтому serde здесь тоже
//! игнорирует неизвестные поля (никаких `deny_unknown_fields`), а отсутствующий
//! ключ опционального поля — норма, а не ошибка.

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

pub const RENDER_SCHEMA_VERSION: u32 = 1;
pub const MAX_RENDER_MESSAGE_BYTES: usize = 8 * 1024 * 1024;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderMessageType {
    Snapshot,
    Command,
    CommandAck,
    ProtocolError,
    SnapshotDelta,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderWorldPhase {
    Planning,
    Resolving,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderBodyKind {
    Planet,
    Moon,
    Station,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderLocationKind {
    #[default]
    Space,
    Planet,
    Facility,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderCommandKind {
    StartTurn,
    SetAutopilot,
    Hyperjump,
    StartCombat,
    EndCombat,
    SetWeaponTarget,
    ClearWeaponTarget,
    RequestLanding,
    CompleteLanding,
    Takeoff,
    EnterFacility,
    LeaveFacility,
    StartHubDialogue,
    ChooseDialogue,
    CloseDialogue,
    AcceptActivity,
    ChooseActivity,
    TurnInActivity,
    BuyMarketItem,
    SellMarketItem,
    Refuel,
    SetVehicleInput,
    SetFpsInput,
    SetRpgInput,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderActivityStatus {
    Available,
    Active,
    ReadyToTurnIn,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderPoint {
    pub x: f32,
    pub y: f32,
}

/// Optional floating render origin in `f64` world units.
///
/// Additive schema-v1 field: old snapshots omit it and decode as `None`.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderOrigin {
    pub x: f64,
    pub y: f64,
    pub z: f64,
}

/// 3D vector in world/render units. `f64` for positions keeps a 16 km scene
/// exact until the floating origin has been subtracted.
#[derive(Debug, Clone, Copy, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderVector3 {
    #[serde(default)]
    pub x: f64,
    #[serde(default)]
    pub y: f64,
    #[serde(default)]
    pub z: f64,
}

/// sRGB colour, channels in `0..1`. Alpha is kept but the baseline PBR path is
/// opaque.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderColor {
    pub r: f32,
    pub g: f32,
    pub b: f32,
    pub a: f32,
}

impl Default for RenderColor {
    fn default() -> Self {
        Self {
            r: 1.0,
            g: 1.0,
            b: 1.0,
            a: 1.0,
        }
    }
}

/// Primitive used by the client to draw a generic entity.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderMeshKind {
    #[default]
    Box,
    Sphere,
    Capsule,
}

/// Generic non-space entity: car, track piece or prop.
///
/// `position` is world metres (`y` up); `rotation` is Euler radians. Every
/// field except `id` has a safe default, and unknown JSON fields are ignored
/// like the rest of the v1 contract.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderEntity {
    pub id: String,
    #[serde(default)]
    pub mesh: RenderMeshKind,
    #[serde(default)]
    pub position: RenderVector3,
    #[serde(default)]
    pub rotation: RenderVector3,
    #[serde(default = "default_entity_scale")]
    pub scale: RenderVector3,
    #[serde(default)]
    pub base_color: RenderColor,
    #[serde(default)]
    pub metallic: f32,
    #[serde(default = "default_roughness")]
    pub roughness: f32,
    #[serde(default)]
    pub emissive: Option<RenderColor>,
    #[serde(default)]
    pub layer: Option<String>,
}

fn default_entity_scale() -> RenderVector3 {
    RenderVector3 {
        x: 1.0,
        y: 1.0,
        z: 1.0,
    }
}

fn default_roughness() -> f32 {
    0.5
}

/// Primitive used by the client to draw a skinned entity. `BAR` and `CAPSULE`
/// are both deterministic two-bone meshes built into the renderer.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderSkinnedMeshKind {
    #[default]
    Bar,
    Capsule,
}

/// GPU-skinned entity decoded from the additive `skinnedEntities` channel.
///
/// `palette` is flat column-major 4x4 data: 16 `f64` per bone, 1..=128 bones.
/// Model fields use the same world-metre / Euler-YXZ convention as
/// [`RenderEntity`].
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderSkinnedEntity {
    pub id: String,
    #[serde(default)]
    pub mesh: RenderSkinnedMeshKind,
    #[serde(default)]
    pub position: RenderVector3,
    #[serde(default)]
    pub rotation: RenderVector3,
    #[serde(default = "default_entity_scale")]
    pub scale: RenderVector3,
    #[serde(default)]
    pub base_color: RenderColor,
    #[serde(default)]
    pub metallic: f32,
    #[serde(default = "default_roughness")]
    pub roughness: f32,
    #[serde(default)]
    pub palette: Vec<f64>,
}

/// Child model attached to one bone of a parent [`RenderModelInstance`].
///
/// The world transform is `parent_instance_world * bone_world * local_offset`.
/// `position`/`rotation`/`scale` are the local offset relative to the bone
/// (metres, Euler YXZ radians, scale multiplier). Optional animation fields let
/// the child play its own clip/phase/crossfade independently of the parent.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderBoneAttachment {
    pub bone: String,
    pub model_id: String,
    #[serde(default)]
    pub position: RenderVector3,
    #[serde(default)]
    pub rotation: RenderVector3,
    #[serde(default = "default_entity_scale")]
    pub scale: RenderVector3,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub clip: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub clip_time: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub next_clip: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub next_clip_time: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub blend_weight: Option<f64>,
}

/// One dynamic instance of a named imported model.
///
/// `model_id` names a client-side registered asset (`--model <id>=<path>`).
/// `position` is world metres (`f64`, subtracted from the render origin before
/// the `f32` cast), `rotation` is Euler YXZ radians and `scale` multiplies the
/// model's local size. `tint` multiplies the material base colour and
/// `emissive` adds to the material emissive. Unknown model ids are skipped by
/// the renderer with one log per id.
///
/// Per-instance animation is additive: `clip`/`clip_time` select the active
/// clip and phase in seconds, `next_clip`/`next_clip_time`/`blend_weight`
/// describe an optional crossfade (weight `0..1` for `next_clip`), and
/// `attachments` attach child models to bones. Absent fields keep the legacy
/// shared/default playback and are omitted from JSON.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderModelInstance {
    pub id: String,
    pub model_id: String,
    #[serde(default)]
    pub position: RenderVector3,
    #[serde(default)]
    pub rotation: RenderVector3,
    #[serde(default = "default_entity_scale")]
    pub scale: RenderVector3,
    #[serde(default)]
    pub tint: Option<RenderColor>,
    #[serde(default)]
    pub emissive: Option<RenderColor>,
    #[serde(default)]
    pub layer: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub clip: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub clip_time: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub next_clip: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub next_clip_time: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub blend_weight: Option<f64>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub attachments: Vec<RenderBoneAttachment>,
}

/// One scene-configured deterministic particle emitter.
///
/// `preset_id` names a client-side loaded `oncraft.particle-preset` document
/// (`--particle-presets`). `position` is world metres (`f64`, subtracted from
/// the render origin before the `f32` cast), `rotation` is Euler YXZ radians.
/// `seed` and `age_seconds` drive stateless evaluation. When `attach_id` is
/// present the emitter transform is resolved relative to a model-instance,
/// skinned entity or entity bone instead of the world position; `attach_bone`
/// names an optional bone/node on that attachment target. `scale` multiplies
/// particle size and speed; `tint` multiplies the output colour.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderParticleEmitter {
    pub id: String,
    pub preset_id: String,
    #[serde(default)]
    pub seed: i64,
    #[serde(default)]
    pub age_seconds: f64,
    #[serde(default)]
    pub position: RenderVector3,
    #[serde(default)]
    pub rotation: RenderVector3,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub attach_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub attach_bone: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub scale: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub tint: Option<RenderColor>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderCameraMode {
    #[default]
    Orbit,
    Chase,
    FirstPerson,
}

/// Projection model requested for a frame. Additive schema-v1 field.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderCameraProjection {
    #[default]
    Perspective,
    Orthographic,
}

fn is_default_projection(projection: &RenderCameraProjection) -> bool {
    *projection == RenderCameraProjection::Perspective
}

/// Optional per-frame camera. `ORBIT` keeps the existing space behaviour;
/// `CHASE` follows `target_id` with the supplied lens and offsets.
/// `FIRST_PERSON` places the eye at `target_id + eye_height` and looks along
/// `yaw`/`pitch` (radians, positive pitch looks up). `projection` selects
/// perspective or orthographic; `ortho_half_height` is the vertical half-extent
/// in world metres for orthographic frames.
#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderCamera {
    #[serde(default)]
    pub mode: RenderCameraMode,
    #[serde(default)]
    pub target_id: Option<String>,
    #[serde(default)]
    pub distance: Option<f64>,
    #[serde(default)]
    pub height: Option<f64>,
    #[serde(default)]
    pub yaw_offset: f32,
    #[serde(default)]
    pub pitch_offset: f32,
    #[serde(default)]
    pub fov: Option<f32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub eye_position: Option<RenderVector3>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub yaw: Option<f32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub pitch: Option<f32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub eye_height: Option<f64>,
    #[serde(default, skip_serializing_if = "is_default_projection")]
    pub projection: RenderCameraProjection,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ortho_half_height: Option<f32>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderModuleState {
    pub slot_index: i32,
    pub module_id: String,
    pub enabled: bool,
    pub energy_allocation: i32,
    #[serde(default)]
    pub broken: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderWeapon {
    pub slot_index: i32,
    pub module_id: String,
    pub damage: i32,
    pub range: i32,
    pub initiative: i32,
    pub damage_type: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderWeaponTarget {
    pub slot_index: i32,
    pub target_id: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderShot {
    pub shooter_id: String,
    pub target_id: String,
    pub from: RenderPoint,
    pub to: RenderPoint,
    pub damage: i32,
    pub module_id: String,
    pub slot_index: i32,
    pub damage_type: String,
    pub volley_index: i32,
    pub delay_ticks: i32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderCombat {
    pub turn_number: i32,
    pub resolution_ticks_total: i32,
    pub tick_remaining: i32,
    pub shared_target_id: Option<String>,
    #[serde(default)]
    pub weapon_targets: Vec<RenderWeaponTarget>,
    #[serde(default)]
    pub last_shots: Vec<RenderShot>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderShip {
    pub id: String,
    pub player: bool,
    pub position: RenderPoint,
    pub heading: f64,
    pub speed: f64,
    pub hull_hp: i32,
    pub max_hull_hp: i32,
    pub shield_hp: i32,
    pub max_shield_hp: i32,
    pub model_id: String,
    #[serde(default)]
    pub modules: Vec<RenderModuleState>,
    #[serde(default)]
    pub weapons: Vec<RenderWeapon>,
    #[serde(default)]
    pub shield_reduction_percent: i32,
    #[serde(default)]
    pub autopilot_target: Option<RenderPoint>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderBody {
    pub id: String,
    pub kind: RenderBodyKind,
    pub position: RenderPoint,
    pub radius: f32,
    pub model_id: String,
    /// Радиус круговой орбиты в единицах карты; `None` — орбиты нет.
    #[serde(default)]
    pub orbit_radius: Option<f32>,
    /// Для луны — id планеты-родителя; `None` у планеты: центр — звезда.
    #[serde(default)]
    pub orbit_parent_id: Option<String>,
    /// Центр круга орбиты в координатах карты. Для барицентрической пары
    /// это общий центр масс, который может лежать вне планеты.
    #[serde(default)]
    pub orbit_center: Option<RenderPoint>,
}

/// Звезда в центре системы: класс и радиус для отрисовки источника света.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderStar {
    pub star_class: String,
    pub position: RenderPoint,
    pub radius: f32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderJumpPoint {
    pub id: String,
    pub target_system_id: String,
    pub position: RenderPoint,
    pub radius: f32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderFacility {
    pub id: String,
    pub name: String,
    pub kind: String,
    #[serde(default)]
    pub hub_dialogue_id: Option<String>,
    #[serde(default)]
    pub hub_npc_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderLanding {
    pub target_id: String,
    pub request_tick: i64,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderLocation {
    #[serde(default)]
    pub kind: RenderLocationKind,
    #[serde(default)]
    pub system_id: String,
    #[serde(default)]
    pub planet_id: Option<String>,
    #[serde(default)]
    pub facility_id: Option<String>,
    #[serde(default)]
    pub facilities: Vec<RenderFacility>,
    #[serde(default)]
    pub landable_target_ids: Vec<String>,
    #[serde(default)]
    pub pending_landing: Option<RenderLanding>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderPlayer {
    pub player_id: String,
    pub name: String,
    #[serde(default)]
    pub reputation: BTreeMap<String, i32>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderInteraction {
    pub credits: i64,
    #[serde(default)]
    pub player: Option<RenderPlayer>,
    #[serde(default)]
    pub dialogue: Option<RenderDialogue>,
    #[serde(default)]
    pub activities: Vec<RenderActivitySummary>,
    #[serde(default)]
    pub market: Option<RenderMarket>,
    #[serde(default)]
    pub fuel: Option<RenderFuel>,
    #[serde(default)]
    pub cargo: Option<RenderCargo>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderCargo {
    pub used: i32,
    pub capacity: i32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderFuel {
    pub amount: i32,
    pub capacity: i32,
    #[serde(default)]
    pub refuel_cost: i64,
    #[serde(default)]
    pub can_refuel: bool,
}

#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderMarket {
    #[serde(default)]
    pub offers: Vec<RenderMarketOffer>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderMarketOffer {
    pub template_id: String,
    pub kind: String,
    pub price: i64,
    pub owned_count: i32,
    pub can_buy: bool,
    #[serde(default)]
    pub stock: Option<i32>,
    #[serde(default)]
    pub sell_price: i64,
    #[serde(default)]
    pub sellable_instance_ids: Vec<String>,
}

/// Semantic token on the wire; clients map it to their own palette and fall
/// back to plain text for unknown tokens.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderTextSegment {
    #[serde(default)]
    pub text: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub token: Option<String>,
    #[serde(default, skip_serializing_if = "is_false")]
    pub bold: bool,
}

/// Resolved rich text in drawing order. Additive: absent on old payloads.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderRichText {
    #[serde(default)]
    pub segments: Vec<RenderTextSegment>,
}

fn is_false(value: &bool) -> bool {
    !*value
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderDialogue {
    pub session_id: String,
    pub dialogue_id: String,
    pub npc_id: String,
    pub title: String,
    pub speaker: String,
    pub body: String,
    #[serde(default)]
    pub image_id: Option<String>,
    #[serde(default)]
    pub choices: Vec<RenderChoice>,
    #[serde(default)]
    pub terminal: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rich_title: Option<RenderRichText>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rich_speaker: Option<RenderRichText>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rich_body: Option<RenderRichText>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderChoice {
    pub id: String,
    pub text: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rich_text: Option<RenderRichText>,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderActivitySummary {
    pub activity_id: String,
    pub title: String,
    #[serde(default)]
    pub body: String,
    #[serde(default)]
    pub objective: Option<String>,
    pub status: RenderActivityStatus,
    #[serde(default)]
    pub ready_to_turn_in: bool,
    #[serde(default)]
    pub can_accept: bool,
    #[serde(default)]
    pub can_turn_in: bool,
    #[serde(default)]
    pub current_step_id: Option<String>,
    #[serde(default)]
    pub progress: i32,
    #[serde(default)]
    pub image_id: Option<String>,
    #[serde(default)]
    pub choices: Vec<RenderChoice>,
    #[serde(default)]
    pub reward: RenderReward,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rich_title: Option<RenderRichText>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rich_body: Option<RenderRichText>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rich_objective: Option<RenderRichText>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderReward {
    #[serde(default)]
    pub credits: i64,
    #[serde(default)]
    pub items: Vec<RenderItemReward>,
    #[serde(default)]
    pub reputation: BTreeMap<String, i32>,
    #[serde(default)]
    pub unlocks: Vec<String>,
    #[serde(default)]
    pub next_activity_ids: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderItemReward {
    pub item_id: String,
    pub count: i32,
}

/// Race phase of the optional [`RenderRaceHud`] channel.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderRacePhase {
    #[default]
    Countdown,
    Racing,
    Finished,
}

/// Optional race HUD payload: speed, lap, position, checkpoint and lap times.
///
/// Additive schema-v1 JSON field of [`RenderSnapshot`]: absent decodes as
/// `None` and `None` serializes without the key. Times are simulation ticks at
/// 60 Hz; `None` means the lap has not been completed yet. Binary schema v2
/// does not carry this channel yet.
#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderRaceHud {
    /// Player speed in metres per second.
    #[serde(default)]
    pub speed: f64,
    #[serde(default)]
    pub next_checkpoint_id: Option<String>,
    #[serde(default)]
    pub laps_completed: i32,
    #[serde(default)]
    pub lap_count: i32,
    #[serde(default)]
    pub phase: RenderRacePhase,
    #[serde(default)]
    pub countdown_remaining_ticks: i64,
    #[serde(default)]
    pub last_lap_ticks: Option<i64>,
    #[serde(default)]
    pub best_lap_ticks: Option<i64>,
    #[serde(default)]
    pub player_finished: bool,
    /// One-based position of the player in the classification.
    #[serde(default)]
    pub position: i32,
    #[serde(default)]
    pub total_cars: i32,
}

/// High-level state of the optional [`RenderRpgHud`] channel.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RenderRpgPhase {
    #[default]
    Exploring,
    Combat,
    Complete,
    Defeated,
}

/// Optional RPG HUD payload: vitals, compass, quest tracker, interaction
/// prompt and banner.
///
/// Additive schema-v1 JSON field of [`RenderSnapshot`]: absent decodes as
/// `None` and `None` serializes without the key. Binary schema v2 does not
/// carry this channel yet.
#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderRpgHud {
    #[serde(default)]
    pub phase: RenderRpgPhase,
    #[serde(default = "default_rpg_health")]
    pub health: i32,
    #[serde(default = "default_rpg_health")]
    pub max_health: i32,
    #[serde(default = "default_rpg_magicka")]
    pub magicka: i32,
    #[serde(default = "default_rpg_magicka")]
    pub max_magicka: i32,
    #[serde(default = "default_rpg_health")]
    pub stamina: i32,
    #[serde(default = "default_rpg_health")]
    pub max_stamina: i32,
    /// Player heading in degrees, 0 = +Z, clockwise (compass bearing).
    #[serde(default)]
    pub compass_heading: f64,
    /// Objective bearing in degrees relative to facing (-180..180, 0 ahead).
    #[serde(default)]
    pub objective_bearing: f64,
    #[serde(default)]
    pub objective_distance: f64,
    #[serde(default)]
    pub location_name: String,
    #[serde(default)]
    pub quest_title: String,
    #[serde(default)]
    pub quest_objective: String,
    #[serde(default = "default_rpg_step")]
    pub quest_step: i32,
    #[serde(default = "default_rpg_step")]
    pub quest_step_count: i32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub interaction_prompt: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub banner_title: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub banner_subtitle: Option<String>,
    #[serde(default)]
    pub banner_ticks_remaining: i64,
    /// 0..1 sword swing progress for the native first-person viewmodel.
    #[serde(default)]
    pub viewmodel_swing: f64,
    /// 0..1 spell cast flash for the native first-person viewmodel.
    #[serde(default)]
    pub spell_flash: f64,
}

/// Defaults to match the Kotlin `RenderRpgHud` data-class defaults.
impl RenderRpgHud {
    pub fn with_defaults() -> Self {
        Self {
            health: 100,
            max_health: 100,
            magicka: 60,
            max_magicka: 60,
            stamina: 100,
            max_stamina: 100,
            quest_step: 1,
            quest_step_count: 1,
            ..Self::default()
        }
    }
}

fn default_rpg_health() -> i32 {
    100
}

fn default_rpg_magicka() -> i32 {
    60
}

fn default_rpg_step() -> i32 {
    1
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderSnapshot {
    #[serde(default = "default_schema_version")]
    pub schema_version: u32,
    pub sequence: i64,
    pub tick: i64,
    pub system_id: String,
    pub world_phase: RenderWorldPhase,
    pub ships: Vec<RenderShip>,
    pub bodies: Vec<RenderBody>,
    #[serde(default)]
    pub combat: Option<RenderCombat>,
    #[serde(default)]
    pub location: RenderLocation,
    #[serde(default)]
    pub interaction: Option<RenderInteraction>,
    #[serde(default)]
    pub jump_points: Vec<RenderJumpPoint>,
    /// Звезда системы; старые снапшоты её не содержат.
    #[serde(default)]
    pub star: Option<RenderStar>,
    #[serde(default = "snapshot_type")]
    pub r#type: RenderMessageType,
    /// Optional floating origin for camera-relative space rendering.
    /// Absent in old v1 snapshots; the client then uses `(0, 0, 0)`.
    #[serde(default)]
    pub render_origin: Option<RenderOrigin>,
    /// Optional fixed metres-per-map-unit factor for the space scene.
    /// Absent in old v1 snapshots; the client then keeps legacy units.
    #[serde(default)]
    pub space_unit: Option<f64>,
    /// Generic non-space entities (cars, tracks, props).
    ///
    /// Additive schema-v1 field: absent decodes as an empty list, and an empty
    /// list serializes without the key. Binary schema v2 (protobuf) does not
    /// know this channel yet, so a v2 round-trip drops it; JSON Lines keeps it.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub entities: Vec<RenderEntity>,
    /// Optional per-frame camera. `None` is the existing ORBIT space camera.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub camera: Option<RenderCamera>,
    /// GPU-skinned entities. Additive schema-v1 field: absent decodes as an
    /// empty list and an empty list serializes without the key. Binary schema
    /// v2 carries the same entities through `RenderSkinnedEntity`.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub skinned_entities: Vec<RenderSkinnedEntity>,
    /// Dynamic instances of named imported models. Additive schema-v1 field:
    /// absent decodes as an empty list and an empty list serializes without the
    /// key. Binary schema v2 carries the same channel through
    /// `RenderModelInstance`.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub model_instances: Vec<RenderModelInstance>,
    /// Scene-configured particle emitters. Additive schema-v1 field: absent
    /// decodes as an empty list and an empty list serializes without the key.
    /// Binary schema v2 carries the same channel through
    /// `RenderParticleEmitter`.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub particle_emitters: Vec<RenderParticleEmitter>,
    /// Optional race HUD. Additive schema-v1 field: absent decodes as `None`
    /// and `None` serializes without the key. Binary schema v2 does not know
    /// this channel yet, so a v2 round-trip drops it; JSON Lines keeps it.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub race_hud: Option<RenderRaceHud>,
    /// Optional RPG HUD. Additive schema-v1 field: absent decodes as `None`
    /// and `None` serializes without the key. Binary schema v2 does not carry
    /// this channel yet; JSON Lines keeps it.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rpg_hud: Option<RenderRpgHud>,
}

fn default_schema_version() -> u32 {
    RENDER_SCHEMA_VERSION
}

fn snapshot_type() -> RenderMessageType {
    RenderMessageType::Snapshot
}

fn command_type() -> RenderMessageType {
    RenderMessageType::Command
}

fn command_ack_type() -> RenderMessageType {
    RenderMessageType::CommandAck
}

fn protocol_error_type() -> RenderMessageType {
    RenderMessageType::ProtocolError
}

fn snapshot_delta_type() -> RenderMessageType {
    RenderMessageType::SnapshotDelta
}

/// Сообщение сервер → клиент. Дискриминатор `type` разбирается в
/// [`crate::decode_server_line`], поэтому варианты не несут serde-тега.
///
/// Variants stay inline to mirror the wire DTOs; boxing the snapshot would
/// change every caller without helping this short-lived message.
#[allow(clippy::large_enum_variant)]
#[derive(Debug, Clone, PartialEq)]
pub enum RenderServerMessage {
    Snapshot(RenderSnapshot),
    SnapshotDelta(RenderSnapshotDelta),
    CommandAck(CommandAck),
    ProtocolError(RenderProtocolError),
}

impl RenderServerMessage {
    pub fn schema_version(&self) -> u32 {
        match self {
            Self::Snapshot(m) => m.schema_version,
            Self::SnapshotDelta(m) => m.schema_version,
            Self::CommandAck(m) => m.schema_version,
            Self::ProtocolError(m) => m.schema_version,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderCommand {
    #[serde(default = "default_schema_version")]
    pub schema_version: u32,
    pub command_id: String,
    pub kind: RenderCommandKind,
    #[serde(default)]
    pub x: Option<i32>,
    #[serde(default)]
    pub y: Option<i32>,
    #[serde(default)]
    pub slot_index: Option<i32>,
    #[serde(default)]
    pub target_id: Option<String>,
    #[serde(default)]
    pub session_id: Option<String>,
    #[serde(default)]
    pub choice_id: Option<String>,
    #[serde(default)]
    pub quantity: Option<i32>,
    /// Race-demo vehicle input, additive schema-v1 payload for
    /// `SET_VEHICLE_INPUT`. Omitted fields keep the previous value.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub throttle: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub steer: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub brake: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub handbrake: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reset: Option<bool>,
    /// First-person demo input, additive schema-v1 payload for `SET_FPS_INPUT`.
    /// Omitted fields keep the previous value; axes are clamped to `-1..1`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub move_x: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub move_z: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub jump: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sprint: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub crouch: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub look_yaw_delta: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub look_pitch_delta: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fire: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reload: Option<bool>,
    /// RPG demo buttons, additive payload for `SET_RPG_INPUT`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub attack: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub cast: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub interact: Option<bool>,
    #[serde(default = "command_type")]
    pub r#type: RenderMessageType,
}

impl RenderCommand {
    pub fn new(command_id: impl Into<String>, kind: RenderCommandKind) -> Self {
        Self {
            schema_version: RENDER_SCHEMA_VERSION,
            command_id: command_id.into(),
            kind,
            x: None,
            y: None,
            slot_index: None,
            target_id: None,
            session_id: None,
            choice_id: None,
            quantity: None,
            throttle: None,
            steer: None,
            brake: None,
            handbrake: None,
            reset: None,
            move_x: None,
            move_z: None,
            jump: None,
            sprint: None,
            crouch: None,
            look_yaw_delta: None,
            look_pitch_delta: None,
            fire: None,
            reload: None,
            attack: None,
            cast: None,
            interact: None,
            r#type: RenderMessageType::Command,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommandAck {
    #[serde(default = "default_schema_version")]
    pub schema_version: u32,
    pub command_id: String,
    pub accepted: bool,
    #[serde(default)]
    pub code: Option<String>,
    #[serde(default)]
    pub message: Option<String>,
    #[serde(default = "command_ack_type")]
    pub r#type: RenderMessageType,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderProtocolError {
    #[serde(default = "default_schema_version")]
    pub schema_version: u32,
    pub code: String,
    pub message: String,
    #[serde(default = "protocol_error_type")]
    pub r#type: RenderMessageType,
}

/// Изменение одного корабля внутри дельты: передаются только поля, которые
/// могут меняться на тике. Паспорт корабля (id, modelId, maxHullHp, modules,
/// weapons) в дельту не входит — он приходит полным снапшотом.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderShipDelta {
    pub id: String,
    #[serde(default)]
    pub position: Option<RenderPoint>,
    #[serde(default)]
    pub heading: Option<f64>,
    #[serde(default)]
    pub speed: Option<f64>,
    #[serde(default)]
    pub hull_hp: Option<i32>,
    #[serde(default)]
    pub shield_hp: Option<i32>,
    #[serde(default)]
    pub autopilot_target: Option<RenderPoint>,
    /// `true` — поле `autopilotTarget` в этой дельте задано и его надо заменить.
    #[serde(default)]
    pub clears_autopilot: bool,
}

/// Дельта полного снапшота (`SNAPSHOT_DELTA`).
///
/// Клиент обязан держать последний полный снапшот по `baseSequence`; дельта на
/// неизвестную базу не применяется. Само правило применения живёт в Task 4
/// (`client-core`), здесь только декодирование.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderSnapshotDelta {
    #[serde(default = "default_schema_version")]
    pub schema_version: u32,
    pub sequence: i64,
    pub base_sequence: i64,
    pub tick: i64,
    #[serde(default)]
    pub ships: Vec<RenderShipDelta>,
    #[serde(default)]
    pub added_ships: Vec<RenderShip>,
    #[serde(default)]
    pub removed_ship_ids: Vec<String>,
    #[serde(default)]
    pub combat: Option<RenderCombat>,
    #[serde(default)]
    pub clears_combat: bool,
    #[serde(default)]
    pub location: Option<RenderLocation>,
    #[serde(default)]
    pub interaction: Option<RenderInteraction>,
    #[serde(default)]
    pub clears_interaction: bool,
    #[serde(default = "snapshot_delta_type")]
    pub r#type: RenderMessageType,
}
