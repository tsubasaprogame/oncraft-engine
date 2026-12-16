//! Configurable native input map: shared action/binding JSON (schema v1-v4)
//! and keyboard, mouse and gamepad bindings.
//!
//! ## Scope
//!
//! This is the native (Rust/wgpu) adapter for the shared action/binding JSON:
//! it parses the versioned document, resolves bindings into action state,
//! manages the enabled context set (with stack snapshots) and maps the vehicle
//! actions onto [`RaceInput`] intent. It never simulates physics and never
//! talks to the bridge; the window turns the intent into `SET_VEHICLE_INPUT`.
//!
//! ```json
//! {
//!   "format": "oncraft.input-map",
//!   "version": 4,
//!   "contexts": [{"id": "gameplay", "priority": 100, "enabledByDefault": true}],
//!   "actions": [
//!     {
//!       "id": "move_forward",
//!       "bindings": [
//!         {"context": "gameplay", "device": "key", "code": "W"}
//!       ]
//!     }
//!   ]
//! }
//! ```
//!
//! ## Determinism
//!
//! Actions are stored sorted by id. Active contexts are visited by descending
//! priority, then id; a context owns every control its bindings reference, so
//! lower contexts never see those controls. Bindings keep their file order and
//! a contribution with the largest absolute value wins; equal magnitudes keep
//! the first binding/context, so a hand-edited file always resolves the same
//! way. There is no wall clock, hash-order iteration or thread in the resolver.
//!
//! ## Limitations (this pass)
//!
//! Keyboard, gamepad (`gamepadButton`, `gamepadAxis`, `gamepadStick`) and
//! `mouseButton` bindings resolve into actions; predicates and chords from the
//! Kotlin model are parsed/ignored. Mouse wheel bindings are not part of the
//! schema yet; the window routes wheel events through the input router. See
//! `docs/INPUT-MAP-NATIVE.md`.

use std::collections::{BTreeMap, BTreeSet};
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};
use winit::keyboard::KeyCode;

use crate::gamepad::{
    axis_contribution, button_contribution, stick_axis, GamepadAxis, GamepadButton,
    GamepadSnapshot, GamepadState,
};
use crate::input::RaceInput;

/// Document format tag shared with the Kotlin input map.
pub const FORMAT: &str = "oncraft.input-map";
/// Current schema version written by the native client.
pub const VERSION: u32 = 4;
/// Schema versions accepted by the native parser. The parser reads only the
/// shared core (format, version, contexts, actions[].bindings); optional
/// later metadata fields (`slot`, `kind`, `chords`, `chordSpecs`, `ramp`) are
/// ignored by serde.
pub const SUPPORTED_VERSIONS: &[u32] = &[1, 2, 3, 4];
/// Default map path, relative to the process working directory.
pub const DEFAULT_PATH: &str = "config/input-map.json";

const GAMEPLAY: &str = "gameplay";
const RESET_ACTION: &str = "reset";

fn default_scale() -> f32 {
    1.0
}

fn default_priority() -> i32 {
    100
}

fn default_true() -> bool {
    true
}

/// One physical control bound to an action.
///
/// Keyboard bindings use `code`. Mouse/gamepad bindings in the shared files may
/// use `name` (button/axis) or `stick` + `axis` (stick); those fields are kept
/// verbatim so a native rebind cannot destroy another adapter's bindings.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Binding {
    pub context: String,
    pub device: String,
    #[serde(default, skip_serializing_if = "String::is_empty")]
    pub code: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub stick: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub axis: Option<String>,
    #[serde(default = "default_scale")]
    pub scale: f32,
    #[serde(default)]
    pub dead_zone: f32,
    #[serde(default)]
    pub invert: bool,
    /// Optional per-tick attack rate for button bindings (v4). The native
    /// vehicle resolver applies it only to tick-based inputs; the authoritative
    /// `:input-actions` resolver owns the full semantics.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ramp: Option<f32>,
}

impl Binding {
    pub fn is_key(&self) -> bool {
        self.device == "key"
    }

    /// Short label for the inspector: the code, plus context/device when the
    /// binding is not a plain gameplay key.
    pub fn label(&self) -> String {
        if self.is_key() {
            if self.context == GAMEPLAY {
                self.code.clone()
            } else {
                format!("{} [{}]", self.code, self.context)
            }
        } else if self.device == "gamepadStick" {
            let stick = self
                .stick
                .as_deref()
                .or(self.name.as_deref())
                .unwrap_or("?");
            format!(
                "{stick}/{} [{}]",
                self.axis.as_deref().unwrap_or("?"),
                self.device
            )
        } else {
            let control = if !self.code.is_empty() {
                self.code.clone()
            } else if let Some(name) = &self.name {
                name.clone()
            } else {
                format!(
                    "{}/{}",
                    self.stick.as_deref().unwrap_or("?"),
                    self.axis.as_deref().unwrap_or("?")
                )
            };
            format!("{control} [{}]", self.device)
        }
    }

    fn has_non_key_control(&self) -> bool {
        self.name
            .as_deref()
            .is_some_and(|name| !name.trim().is_empty())
            || self
                .stick
                .as_deref()
                .is_some_and(|stick| !stick.trim().is_empty())
            || !self.code.trim().is_empty()
    }
}

/// One action and its bindings.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Action {
    pub id: String,
    #[serde(default)]
    pub bindings: Vec<Binding>,
}

/// Context declaration from the shared schema.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InputContext {
    pub id: String,
    #[serde(default = "default_priority")]
    pub priority: i32,
    #[serde(default = "default_true")]
    pub enabled_by_default: bool,
}

impl Default for InputContext {
    fn default() -> Self {
        Self {
            id: GAMEPLAY.to_string(),
            priority: default_priority(),
            enabled_by_default: true,
        }
    }
}

/// Immutable snapshot of which input contexts were explicitly enabled.
///
/// Captured by [`ActionResolver::push_contexts`] and restored by
/// [`ActionResolver::pop_contexts`]. It is a value object: later enable/disable
/// calls do not mutate it, and the covered ids are kept in lexicographic order
/// so iteration is deterministic.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ContextSnapshot {
    enabled: BTreeMap<String, bool>,
}

impl ContextSnapshot {
    /// Number of contexts covered by this snapshot.
    pub fn size(&self) -> usize {
        self.enabled.len()
    }

    /// True when no context is covered (only possible for an empty map).
    pub fn is_empty(&self) -> bool {
        self.enabled.is_empty()
    }

    /// Covered context ids in lexicographic order.
    pub fn context_ids(&self) -> impl Iterator<Item = &str> {
        self.enabled.keys().map(String::as_str)
    }

    /// Whether `id` was enabled when the snapshot was taken. Unknown ids are
    /// rejected instead of silently reading as disabled.
    pub fn is_enabled(&self, id: &str) -> Result<bool, String> {
        self.enabled
            .get(id)
            .copied()
            .ok_or_else(|| format!("unknown context \"{id}\" in context snapshot"))
    }
}

/// Raw JSON document. It is validated into [`InputMap`] before use.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
struct InputMapDocument {
    format: String,
    version: u32,
    #[serde(default)]
    contexts: Vec<InputContext>,
    #[serde(default)]
    actions: Vec<Action>,
}

/// Validated, immutable-by-convention input map.
#[derive(Debug, Clone, PartialEq)]
pub struct InputMap {
    contexts: Vec<InputContext>,
    actions: Vec<Action>,
}

impl InputMap {
    pub fn contexts(&self) -> &[InputContext] {
        &self.contexts
    }

    pub fn actions(&self) -> &[Action] {
        &self.actions
    }

    pub fn action(&self, id: &str) -> Option<&Action> {
        self.actions.iter().find(|action| action.id == id)
    }

    /// Action ids in stable (sorted) order.
    pub fn action_ids(&self) -> impl Iterator<Item = &str> {
        self.actions.iter().map(|action| action.id.as_str())
    }

    /// Parse and validate a map document. Warnings (ignored devices,
    /// duplicate bindings) are discarded; use [`Self::parse_with_warnings`]
    /// when the caller wants to log or display them.
    pub fn parse(text: &str) -> Result<Self, String> {
        Self::parse_with_warnings(text).map(|(map, _)| map)
    }

    pub fn parse_with_warnings(text: &str) -> Result<(Self, Vec<String>), String> {
        let document: InputMapDocument = serde_json::from_str(text)
            .map_err(|error| format!("invalid input map JSON: {error}"))?;
        let mut warnings = Vec::new();
        let map = Self::from_document(document, &mut warnings)?;
        Ok((map, warnings))
    }

    /// Embedded defaults used when no file exists or the file is invalid.
    ///
    /// The JSON is parsed through the same validator as a user file; a broken
    /// constant can therefore never bypass validation and never panics.
    pub fn embedded_default() -> Self {
        Self::parse(DEFAULT_MAP_JSON).unwrap_or_else(|error| {
            eprintln!("input-map: embedded defaults are invalid: {error}; using an empty map");
            Self {
                contexts: vec![InputContext::default()],
                actions: Vec::new(),
            }
        })
    }

    /// Serialize the map in the shared v1 layout.
    pub fn to_json_pretty(&self) -> String {
        let document = InputMapDocument {
            format: FORMAT.to_string(),
            version: VERSION,
            contexts: self.contexts.clone(),
            actions: self.actions.clone(),
        };
        serde_json::to_string_pretty(&document)
            .unwrap_or_else(|_error| format!("{{\"format\":\"{FORMAT}\",\"version\":{VERSION}}}"))
    }

    /// Replace the keyboard binding(s) of one action with `key`.
    ///
    /// Non-key bindings (mouse/gamepad) are kept untouched. The new binding
    /// inherits the context of the previous key binding, otherwise the first
    /// enabled-by-default context. Returns false for an unknown action.
    pub fn rebind_key(&mut self, action_id: &str, key: &str) -> bool {
        let fallback_context = self
            .contexts
            .iter()
            .find(|context| context.enabled_by_default)
            .map(|context| context.id.clone())
            .unwrap_or_else(|| GAMEPLAY.to_string());
        let Some(action) = self
            .actions
            .iter_mut()
            .find(|action| action.id == action_id)
        else {
            return false;
        };
        let context = action
            .bindings
            .iter()
            .find(|binding| binding.is_key())
            .map(|binding| binding.context.clone())
            .unwrap_or(fallback_context);
        action.bindings.retain(|binding| !binding.is_key());
        action.bindings.push(Binding {
            context,
            device: "key".to_string(),
            code: key.to_string(),
            name: None,
            stick: None,
            axis: None,
            scale: 1.0,
            dead_zone: 0.0,
            invert: false,
            ramp: None,
        });
        true
    }

    fn from_document(
        mut document: InputMapDocument,
        warnings: &mut Vec<String>,
    ) -> Result<Self, String> {
        if document.format != FORMAT {
            return Err(format!(
                "format must be \"{FORMAT}\", got \"{}\"",
                document.format
            ));
        }
        if !SUPPORTED_VERSIONS.contains(&document.version) {
            return Err(format!(
                "unsupported input map version {} (supported {SUPPORTED_VERSIONS:?})",
                document.version
            ));
        }
        if document.contexts.is_empty() {
            return Err("at least one context is required".to_string());
        }

        let mut context_ids = BTreeSet::new();
        for context in &document.contexts {
            if context.id.trim().is_empty() {
                return Err("context id must not be blank".to_string());
            }
            if !context_ids.insert(context.id.clone()) {
                return Err(format!("duplicate context id \"{}\"", context.id));
            }
        }
        if !document
            .contexts
            .iter()
            .any(|context| context.enabled_by_default)
        {
            return Err("at least one context must have enabledByDefault=true".to_string());
        }
        document
            .contexts
            .sort_by(|left, right| left.id.cmp(&right.id));

        let mut action_ids = BTreeSet::new();
        for action in &document.actions {
            if action.id.trim().is_empty() {
                return Err("action id must not be blank".to_string());
            }
            if !action_ids.insert(action.id.clone()) {
                return Err(format!("duplicate action id \"{}\"", action.id));
            }
        }
        document
            .actions
            .sort_by(|left, right| left.id.cmp(&right.id));

        for action in &mut document.actions {
            let mut seen = BTreeSet::new();
            let mut kept = Vec::with_capacity(action.bindings.len());
            for mut binding in std::mem::take(&mut action.bindings) {
                if binding.context.trim().is_empty() {
                    return Err(format!(
                        "action \"{}\" has a binding without a context",
                        action.id
                    ));
                }
                if !context_ids.contains(&binding.context) {
                    return Err(format!(
                        "action \"{}\" binds unknown context \"{}\"",
                        action.id, binding.context
                    ));
                }
                if !binding.scale.is_finite() || binding.scale == 0.0 {
                    return Err(format!(
                        "action \"{}\" binding has an invalid scale {}",
                        action.id, binding.scale
                    ));
                }
                if !binding.dead_zone.is_finite() || !(0.0..1.0).contains(&binding.dead_zone) {
                    return Err(format!(
                        "action \"{}\" binding has an invalid deadZone {}",
                        action.id, binding.dead_zone
                    ));
                }
                if let Some(ramp) = binding.ramp {
                    if !ramp.is_finite() || ramp <= 0.0 {
                        return Err(format!(
                            "action \"{}\" binding has an invalid ramp {}",
                            action.id, ramp
                        ));
                    }
                }
                if binding.is_key() {
                    if binding.code.trim().is_empty() {
                        return Err(format!(
                            "action \"{}\" has a key binding without a code",
                            action.id
                        ));
                    }
                    binding.code = canonical_key(&binding.code)
                        .ok_or_else(|| {
                            format!(
                                "action \"{}\" has invalid key code \"{}\"",
                                action.id, binding.code
                            )
                        })?
                        .to_string();
                } else if !binding.has_non_key_control() {
                    return Err(format!(
                        "action \"{}\" has a {} binding without code/name/stick",
                        action.id, binding.device
                    ));
                }
                if !binding.is_key() {
                    match binding.device.as_str() {
                        "gamepadButton" => {
                            if binding_gamepad_button(&binding).is_none() {
                                push_warning(
                                    warnings,
                                    format!(
                                        "action \"{}\" gamepadButton \"{}\" is not recognized; binding inactive",
                                        action.id,
                                        binding_control_name(&binding)
                                    ),
                                );
                            }
                        }
                        "gamepadAxis" => {
                            if binding_gamepad_axis(&binding).is_none() {
                                push_warning(
                                    warnings,
                                    format!(
                                        "action \"{}\" gamepadAxis \"{}\" is not recognized; binding inactive",
                                        action.id,
                                        binding_control_name(&binding)
                                    ),
                                );
                            }
                        }
                        "gamepadStick" => {
                            if binding_stick_axis(&binding).is_none() {
                                push_warning(
                                    warnings,
                                    format!(
                                        "action \"{}\" gamepadStick {}/{} is not recognized; binding inactive",
                                        action.id,
                                        binding
                                            .stick
                                            .as_deref()
                                            .or(binding.name.as_deref())
                                            .unwrap_or("?"),
                                        binding.axis.as_deref().unwrap_or("?")
                                    ),
                                );
                            }
                        }
                        "mouseButton" => {
                            if binding_mouse_button(&binding).is_none() {
                                push_warning(
                                    warnings,
                                    format!(
                                        "action \"{}\" mouseButton \"{}\" is not recognized; binding inactive",
                                        action.id,
                                        binding_control_name(&binding)
                                    ),
                                );
                            }
                        }
                        other => push_warning(
                            warnings,
                            format!(
                                "unknown input device \"{other}\"; binding parsed but inactive"
                            ),
                        ),
                    }
                }
                let signature = (
                    binding.context.clone(),
                    binding.device.clone(),
                    binding.code.clone(),
                    binding.name.clone(),
                    binding.stick.clone(),
                    binding.axis.clone(),
                    binding.scale.to_bits(),
                    binding.dead_zone.to_bits(),
                    binding.invert,
                );
                if !seen.insert(signature) {
                    warnings.push(format!(
                        "duplicate binding ignored: action \"{}\" {}",
                        action.id, binding.code
                    ));
                    continue;
                }
                kept.push(binding);
            }
            action.bindings = kept;
        }

        Ok(Self {
            contexts: document.contexts,
            actions: document.actions,
        })
    }
}

/// One physical control a binding can resolve to.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
enum Control {
    Key(String),
    PhysicalKey(String),
    MouseButton(String),
    GamepadButton(GamepadButton),
    GamepadAxis(GamepadAxis),
}

fn push_warning(warnings: &mut Vec<String>, warning: String) {
    if !warnings.contains(&warning) {
        warnings.push(warning);
    }
}

fn binding_control_name(binding: &Binding) -> &str {
    binding
        .name
        .as_deref()
        .filter(|name| !name.trim().is_empty())
        .unwrap_or(binding.code.as_str())
}

fn binding_gamepad_button(binding: &Binding) -> Option<GamepadButton> {
    let name = binding
        .name
        .as_deref()
        .filter(|name| !name.trim().is_empty())
        .unwrap_or(binding.code.as_str());
    GamepadButton::from_name(name)
}

fn binding_gamepad_axis(binding: &Binding) -> Option<GamepadAxis> {
    let name = binding
        .name
        .as_deref()
        .filter(|name| !name.trim().is_empty())
        .unwrap_or(binding.code.as_str());
    GamepadAxis::from_name(name)
}

fn binding_stick_axis(binding: &Binding) -> Option<GamepadAxis> {
    let stick = binding
        .stick
        .as_deref()
        .filter(|stick| !stick.trim().is_empty())
        .or(binding.name.as_deref())?;
    let axis = binding.axis.as_deref()?;
    stick_axis(stick, axis)
}

fn binding_mouse_button(binding: &Binding) -> Option<&'static str> {
    let name = binding
        .name
        .as_deref()
        .filter(|name| !name.trim().is_empty())
        .unwrap_or(binding.code.as_str());
    canonical_mouse_button(name)
}

fn canonical_mouse_button(name: &str) -> Option<&'static str> {
    match name.trim().to_ascii_lowercase().as_str() {
        "left" | "lmb" | "primary" => Some("Left"),
        "right" | "rmb" | "secondary" => Some("Right"),
        "middle" | "mmb" => Some("Middle"),
        "back" | "x1" => Some("Back"),
        "forward" | "x2" => Some("Forward"),
        _ => None,
    }
}

fn binding_control(binding: &Binding) -> Option<Control> {
    match binding.device.as_str() {
        "key" => Some(Control::Key(binding.code.clone())),
        "physicalKey" => Some(Control::PhysicalKey(binding.code.clone())),
        "gamepadButton" => binding_gamepad_button(binding).map(Control::GamepadButton),
        "gamepadAxis" => binding_gamepad_axis(binding).map(Control::GamepadAxis),
        "gamepadStick" => binding_stick_axis(binding).map(Control::GamepadAxis),
        "mouseButton" => {
            binding_mouse_button(binding).map(|name| Control::MouseButton(name.to_string()))
        }
        _ => None,
    }
}

/// Per-action state for one completed update.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct ActionState {
    pub is_down: bool,
    pub was_pressed: bool,
    pub was_released: bool,
    pub value: f32,
    pub pressed_ticks: u32,
    pub released_ticks: u32,
}

/// Vehicle intent derived from actions. It is not simulation state: the
/// bridge clamps and applies it on its own tick.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct VehicleIntent {
    pub throttle: f64,
    pub steer: f64,
    pub brake: f64,
    pub handbrake: bool,
    /// One-shot reset edge; consume it with [`ActionResolver::take_reset`].
    pub reset: bool,
}

impl VehicleIntent {
    pub fn input(self) -> RaceInput {
        RaceInput {
            throttle: self.throttle,
            steer: self.steer,
            brake: self.brake,
            handbrake: self.handbrake,
        }
    }

    pub fn is_neutral(self) -> bool {
        self.throttle == 0.0 && self.steer == 0.0 && self.brake == 0.0 && !self.handbrake
    }
}

#[derive(Debug, Clone, PartialEq)]
struct Contribution {
    /// Index into the resolver's canonical context order.
    context: usize,
    control: Control,
    scale: f32,
    dead_zone: f32,
    invert: bool,
}

#[derive(Debug, Clone, PartialEq)]
struct ResolvedAction {
    id: String,
    contributions: Vec<Contribution>,
}

/// Event-driven action resolver.
///
/// A key press/release, a mouse-button transition or a new gamepad snapshot
/// updates the held state and immediately recomputes every action, so
/// `was_pressed`/`was_released` describe the transition that just happened. No
/// frame clock is read.
///
/// Active contexts are visited by descending priority, then id. A context owns
/// every control referenced by its bindings, so higher-priority contexts hide
/// those controls from lower ones even when their action is not active.
/// Keyboard, mouse and gamepad contributions are combined with the same rules:
/// buttons set `is_down` (logical OR) and the contribution with the largest
/// absolute value wins; ties keep the first binding/context. Bindings are
/// therefore deterministic regardless of which device produced the input.
///
/// Changing the active context set clears action edge history on the next
/// recompute: held controls in a newly active context report a fresh press and
/// actions that are no longer visible report neutral, so nothing stays stuck.
#[derive(Debug, Clone)]
pub struct ActionResolver {
    contexts: Vec<InputContext>,
    context_index: BTreeMap<String, usize>,
    context_enabled: Vec<bool>,
    context_controls: Vec<BTreeSet<Control>>,
    active_signature: Vec<usize>,
    actions: Vec<ResolvedAction>,
    states: Vec<ActionState>,
    index: BTreeMap<String, usize>,
    key_actions: BTreeMap<String, Vec<usize>>,
    physical_key_actions: BTreeMap<String, Vec<usize>>,
    mouse_actions: BTreeMap<String, Vec<usize>>,
    held_keys: BTreeSet<String>,
    held_physical_keys: BTreeSet<String>,
    held_mouse_buttons: BTreeSet<String>,
    gamepad: GamepadSnapshot,
    ticks: u64,
    reset_pending: bool,
}

impl ActionResolver {
    pub fn new(map: &InputMap) -> Self {
        let mut contexts = map.contexts.clone();
        contexts.sort_by(|left, right| {
            right
                .priority
                .cmp(&left.priority)
                .then_with(|| left.id.cmp(&right.id))
        });
        let mut context_index = BTreeMap::new();
        let mut context_enabled = Vec::with_capacity(contexts.len());
        let mut context_controls = vec![BTreeSet::new(); contexts.len()];
        for (index, context) in contexts.iter().enumerate() {
            context_index.insert(context.id.clone(), index);
            context_enabled.push(context.enabled_by_default);
        }
        let mut actions = Vec::with_capacity(map.actions.len());
        let mut index = BTreeMap::new();
        let mut key_actions: BTreeMap<String, Vec<usize>> = BTreeMap::new();
        let mut physical_key_actions: BTreeMap<String, Vec<usize>> = BTreeMap::new();
        let mut mouse_actions: BTreeMap<String, Vec<usize>> = BTreeMap::new();
        for action in &map.actions {
            let action_index = actions.len();
            let mut contributions = Vec::new();
            for binding in &action.bindings {
                let Some(control) = binding_control(binding) else {
                    continue;
                };
                let Some(&context) = context_index.get(&binding.context) else {
                    continue;
                };
                match &control {
                    Control::Key(key) => {
                        key_actions
                            .entry(key.clone())
                            .or_default()
                            .push(action_index);
                    }
                    Control::PhysicalKey(key) => {
                        physical_key_actions
                            .entry(key.clone())
                            .or_default()
                            .push(action_index);
                    }
                    Control::MouseButton(button) => {
                        mouse_actions
                            .entry(button.clone())
                            .or_default()
                            .push(action_index);
                    }
                    _ => {}
                }
                context_controls[context].insert(control.clone());
                contributions.push(Contribution {
                    context,
                    control,
                    scale: binding.scale,
                    dead_zone: binding.dead_zone,
                    invert: binding.invert,
                });
            }
            index.insert(action.id.clone(), action_index);
            actions.push(ResolvedAction {
                id: action.id.clone(),
                contributions,
            });
        }
        let states = vec![ActionState::default(); actions.len()];
        Self {
            contexts,
            context_index,
            context_enabled,
            context_controls,
            active_signature: Vec::new(),
            actions,
            states,
            index,
            key_actions,
            physical_key_actions,
            mouse_actions,
            held_keys: BTreeSet::new(),
            held_physical_keys: BTreeSet::new(),
            held_mouse_buttons: BTreeSet::new(),
            gamepad: GamepadSnapshot::default(),
            ticks: 0,
            reset_pending: false,
        }
    }

    pub fn ticks(&self) -> u64 {
        self.ticks
    }

    pub fn action(&self, id: &str) -> Option<&ActionState> {
        self.index.get(id).map(|index| &self.states[*index])
    }

    /// Actions with their state in stable (sorted) order.
    pub fn actions(&self) -> impl Iterator<Item = (&str, &ActionState)> {
        self.actions
            .iter()
            .zip(self.states.iter())
            .map(|(action, state)| (action.id.as_str(), state))
    }

    /// Enabled contexts in canonical order (descending priority, then id).
    pub fn active_contexts(&self) -> Vec<&InputContext> {
        self.contexts
            .iter()
            .zip(self.context_enabled.iter())
            .filter_map(|(context, enabled)| enabled.then_some(context))
            .collect()
    }

    /// Enable or disable a context. The change is applied on the next update
    /// (or immediately through [`Self::apply_context_changes`]), which also
    /// clears action edge history when the active set changed.
    pub fn set_context_enabled(&mut self, id: &str, enabled: bool) -> Result<(), String> {
        let Some(&index) = self.context_index.get(id) else {
            return Err(format!("unknown context \"{id}\""));
        };
        self.context_enabled[index] = enabled;
        Ok(())
    }

    /// Recompute action state if the enabled context set changed since the
    /// last update. Returns true when the active set changed. Without this the
    /// resolver is lazy and only refreshes on the next input event, which
    /// would leave stale actions visible for one frame after a menu opens.
    pub fn apply_context_changes(&mut self) -> bool {
        let active: Vec<usize> = (0..self.contexts.len())
            .filter(|&index| self.context_enabled[index])
            .collect();
        if active == self.active_signature {
            return false;
        }
        self.update();
        true
    }

    pub fn enable_context(&mut self, id: &str) -> Result<(), String> {
        self.set_context_enabled(id, true)
    }

    pub fn disable_context(&mut self, id: &str) -> Result<(), String> {
        self.set_context_enabled(id, false)
    }

    pub fn is_context_enabled(&self, id: &str) -> Result<bool, String> {
        let Some(&index) = self.context_index.get(id) else {
            return Err(format!("unknown context \"{id}\""));
        };
        Ok(self.context_enabled[index])
    }

    /// Capture the enabled state of every context into an immutable snapshot.
    pub fn push_contexts(&self) -> ContextSnapshot {
        let enabled = self
            .contexts
            .iter()
            .zip(self.context_enabled.iter())
            .map(|(context, enabled)| (context.id.clone(), *enabled))
            .collect();
        ContextSnapshot { enabled }
    }

    /// Restore the enabled state captured by [`Self::push_contexts`].
    ///
    /// Every id in the snapshot is validated before any mutation, so the
    /// resolver is never left partially modified when a snapshot comes from a
    /// map with extra contexts. The change is applied on the next update.
    pub fn pop_contexts(&mut self, snapshot: &ContextSnapshot) -> Result<(), String> {
        for id in snapshot.enabled.keys() {
            if !self.context_index.contains_key(id) {
                return Err(format!("unknown context \"{id}\" in context snapshot"));
            }
        }
        for (id, enabled) in &snapshot.enabled {
            let index = self.context_index[id];
            self.context_enabled[index] = *enabled;
        }
        Ok(())
    }

    /// Preserve runtime enable/disable state when rebuilding the resolver for
    /// the same (or an edited) map. Contexts not present in `previous` keep
    /// their defaults.
    pub fn inherit_context_state_from(&mut self, previous: &ActionResolver) {
        for (id, &index) in &self.context_index {
            if let Some(&previous_index) = previous.context_index.get(id) {
                self.context_enabled[index] = previous.context_enabled[previous_index];
            }
        }
    }

    /// Feed one key transition. Returns false when the control is not bound to
    /// any action in an enabled context (e.g. F1 in the embedded defaults is
    /// bound to `toggle_debug_ui`, not to a vehicle action).
    pub fn on_key(&mut self, key: &str, pressed: bool) -> bool {
        let Some(canonical) = canonical_key(key) else {
            return false;
        };
        if !self.key_actions.contains_key(canonical) {
            return false;
        }
        if pressed {
            self.held_keys.insert(canonical.to_string());
        } else {
            self.held_keys.remove(canonical);
        }
        self.update();
        self.control_bound_in_enabled_context(&Control::Key(canonical.to_string()))
    }

    /// Feed one physical-key transition. `key` is a W3C `KeyboardEvent.code`
    /// value such as `KeyW` or `Space`. Returns false when the control is not
    /// bound to any action in an enabled context.
    pub fn on_physical_key(&mut self, key: &str, pressed: bool) -> bool {
        if !self.physical_key_actions.contains_key(key) {
            return false;
        }
        if pressed {
            self.held_physical_keys.insert(key.to_string());
        } else {
            self.held_physical_keys.remove(key);
        }
        self.update();
        self.control_bound_in_enabled_context(&Control::PhysicalKey(key.to_string()))
    }

    /// Feed one mouse-button transition. Returns false when the button is not
    /// bound to any action in an enabled context.
    pub fn on_mouse_button(&mut self, button: &str, pressed: bool) -> bool {
        let Some(canonical) = canonical_mouse_button(button) else {
            return false;
        };
        if !self.mouse_actions.contains_key(canonical) {
            return false;
        }
        if pressed {
            self.held_mouse_buttons.insert(canonical.to_string());
        } else {
            self.held_mouse_buttons.remove(canonical);
        }
        self.update();
        self.control_bound_in_enabled_context(&Control::MouseButton(canonical.to_string()))
    }

    /// Replace the gamepad sample. Returns true when the snapshot changed and
    /// the resolver recomputed action state.
    pub fn on_gamepad(&mut self, snapshot: &GamepadSnapshot) -> bool {
        if self.gamepad == *snapshot {
            return false;
        }
        self.gamepad = snapshot.clone();
        self.update();
        true
    }

    /// Forget every held control (window focus loss). A release edge is
    /// reported on the next update so no action stays stuck.
    pub fn clear_held(&mut self) {
        if self.held_keys.is_empty()
            && self.held_physical_keys.is_empty()
            && self.held_mouse_buttons.is_empty()
            && self.gamepad.is_neutral()
        {
            return;
        }
        self.held_keys.clear();
        self.held_physical_keys.clear();
        self.held_mouse_buttons.clear();
        self.gamepad = GamepadSnapshot::default();
        self.update();
    }

    /// Current intent. The reset edge is a preview; call [`Self::take_reset`]
    /// only after the command was sent successfully.
    pub fn vehicle_intent(&self) -> VehicleIntent {
        let value = |id: &str| f64::from(self.action(id).map_or(0.0, |state| state.value));
        VehicleIntent {
            throttle: clamp_axis(value("move_forward") - value("move_backward")),
            steer: clamp_axis(value("steer_right") - value("steer_left")),
            brake: value("brake").clamp(0.0, 1.0),
            handbrake: self.action("handbrake").is_some_and(|state| state.is_down),
            reset: self.reset_pending,
        }
    }

    /// Drain the one-shot reset edge.
    pub fn take_reset(&mut self) -> bool {
        let pending = self.reset_pending;
        self.reset_pending = false;
        pending
    }

    fn control_bound_in_enabled_context(&self, control: &Control) -> bool {
        self.context_enabled
            .iter()
            .enumerate()
            .any(|(context, enabled)| {
                *enabled
                    && self.actions.iter().any(|action| {
                        action.contributions.iter().any(|contribution| {
                            contribution.context == context && contribution.control == *control
                        })
                    })
            })
    }

    fn update(&mut self) {
        self.ticks = self.ticks.saturating_add(1);
        let active: Vec<usize> = (0..self.contexts.len())
            .filter(|&index| self.context_enabled[index])
            .collect();
        if active != self.active_signature {
            self.states.fill(ActionState::default());
            self.reset_pending = false;
            self.active_signature = active.clone();
        }
        let action_count = self.actions.len();
        let mut down = vec![false; action_count];
        let mut value = vec![0.0f32; action_count];
        let mut consumed: BTreeSet<Control> = BTreeSet::new();

        for context in active {
            let mut physical_actions = vec![false; action_count];
            for (action_index, action) in self.actions.iter().enumerate() {
                physical_actions[action_index] = action.contributions.iter().any(|contribution| {
                    contribution.context == context
                        && !consumed.contains(&contribution.control)
                        && matches!(
                            &contribution.control,
                            Control::PhysicalKey(key) if self.held_physical_keys.contains(key)
                        )
                });
            }
            for (action_index, action) in self.actions.iter().enumerate() {
                for contribution in &action.contributions {
                    if contribution.context != context {
                        continue;
                    }
                    if consumed.contains(&contribution.control) {
                        continue;
                    }
                    if matches!(&contribution.control, Control::Key(_))
                        && physical_actions[action_index]
                    {
                        continue;
                    }
                    let (is_active, candidate) = match &contribution.control {
                        Control::Key(key) => {
                            if !self.held_keys.contains(key) {
                                continue;
                            }
                            (
                                true,
                                button_contribution(contribution.invert, contribution.scale),
                            )
                        }
                        Control::PhysicalKey(key) => {
                            if !self.held_physical_keys.contains(key) {
                                continue;
                            }
                            (
                                true,
                                button_contribution(contribution.invert, contribution.scale),
                            )
                        }
                        Control::MouseButton(button) => {
                            if !self.held_mouse_buttons.contains(button) {
                                continue;
                            }
                            (
                                true,
                                button_contribution(contribution.invert, contribution.scale),
                            )
                        }
                        Control::GamepadButton(button) => {
                            if !self.gamepad.is_button_down(*button) {
                                continue;
                            }
                            (
                                true,
                                button_contribution(contribution.invert, contribution.scale),
                            )
                        }
                        Control::GamepadAxis(axis) => {
                            let candidate = axis_contribution(
                                self.gamepad.axis(*axis),
                                contribution.dead_zone,
                                contribution.invert,
                                contribution.scale,
                            );
                            if candidate == 0.0 {
                                continue;
                            }
                            (true, candidate)
                        }
                    };
                    if is_active {
                        down[action_index] = true;
                    }
                    if candidate.abs() > value[action_index].abs() {
                        value[action_index] = candidate;
                    }
                }
            }
            for control in &self.context_controls[context] {
                consumed.insert(control.clone());
            }
        }

        for (index, action) in self.actions.iter().enumerate() {
            let previous = self.states[index];
            let is_down = down[index];
            let state = ActionState {
                is_down,
                was_pressed: is_down && !previous.is_down,
                was_released: !is_down && previous.is_down,
                value: if value[index].is_finite() {
                    value[index]
                } else {
                    0.0
                },
                pressed_ticks: if is_down {
                    previous.pressed_ticks.saturating_add(1)
                } else {
                    0
                },
                released_ticks: if is_down {
                    0
                } else {
                    previous.released_ticks.saturating_add(1)
                },
            };
            self.states[index] = state;
            if state.was_pressed && action.id == RESET_ACTION {
                self.reset_pending = true;
            }
        }
    }
}

fn clamp_axis(value: f64) -> f64 {
    if value.is_finite() {
        value.clamp(-1.0, 1.0)
    } else {
        0.0
    }
}

/// Display snapshot for the inspector's Input Map panel.
#[derive(Debug, Clone, PartialEq)]
pub struct InputMapView {
    pub path: String,
    pub source: String,
    pub error: Option<String>,
    pub warnings: Vec<String>,
    pub pending_rebind: Option<String>,
    pub message: Option<String>,
    pub gamepad_connected: bool,
    pub gamepad_name: Option<String>,
    pub gamepad_controls: Vec<String>,
    pub actions: Vec<InputActionView>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct InputActionView {
    pub id: String,
    pub bindings: Vec<String>,
    pub is_down: bool,
    pub value: f32,
}

/// UI intents. The inspector queues them; the window applies them to the
/// store, so the debug UI never mutates the map or the vehicle path directly.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum InputMapCommand {
    BeginRebind(String),
    CancelRebind,
    Reload,
}

/// Owns the active map, its resolver and the file location.
#[derive(Debug)]
pub struct InputMapStore {
    path: PathBuf,
    explicit: bool,
    map: InputMap,
    resolver: ActionResolver,
    loaded_from_file: bool,
    error: Option<String>,
    warnings: Vec<String>,
    pending_rebind: Option<String>,
    message: Option<String>,
    gamepad: GamepadState,
}

impl InputMapStore {
    /// Load `explicit`, or `config/input-map.json` when present. A missing or
    /// invalid file never panics: the embedded defaults stay active and the
    /// reason is logged once and shown in the inspector.
    pub fn new(explicit: Option<PathBuf>) -> Self {
        let path = explicit
            .clone()
            .unwrap_or_else(|| PathBuf::from(DEFAULT_PATH));
        let map = InputMap::embedded_default();
        let resolver = ActionResolver::new(&map);
        let mut store = Self {
            path,
            explicit: explicit.is_some(),
            map,
            resolver,
            loaded_from_file: false,
            error: None,
            warnings: Vec::new(),
            pending_rebind: None,
            message: None,
            gamepad: GamepadState::disconnected(),
        };
        store.load_initial();
        store
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    pub fn map(&self) -> &InputMap {
        &self.map
    }

    pub fn resolver(&self) -> &ActionResolver {
        &self.resolver
    }

    pub fn error(&self) -> Option<&str> {
        self.error.as_deref()
    }

    pub fn warnings(&self) -> &[String] {
        &self.warnings
    }

    pub fn capture_pending(&self) -> bool {
        self.pending_rebind.is_some()
    }

    pub fn pending_rebind(&self) -> Option<&str> {
        self.pending_rebind.as_deref()
    }

    pub fn begin_rebind(&mut self, action_id: &str) -> bool {
        if self.map.action(action_id).is_none() {
            self.message = Some(format!("unknown action \"{action_id}\""));
            return false;
        }
        self.pending_rebind = Some(action_id.to_string());
        self.message = Some(format!("press a key for {action_id}…"));
        true
    }

    pub fn cancel_rebind(&mut self) {
        if self.pending_rebind.take().is_some() {
            self.message = Some("rebind cancelled".to_string());
        }
    }

    /// Capture the next key for the pending action, rebuild the resolver and
    /// save the map atomically. Returns true when the key was consumed.
    pub fn finish_rebind(&mut self, key: &str) -> bool {
        let Some(action_id) = self.pending_rebind.take() else {
            return false;
        };
        let Some(canonical) = canonical_key(key) else {
            self.message = Some(format!("unsupported key \"{key}\"; rebind cancelled"));
            return true;
        };
        if !self.map.rebind_key(&action_id, canonical) {
            self.message = Some(format!("unknown action \"{action_id}\""));
            return true;
        }
        let mut resolver = ActionResolver::new(&self.map);
        resolver.inherit_context_state_from(&self.resolver);
        self.resolver = resolver;
        if self.save() {
            self.message = Some(format!(
                "{action_id} bound to {canonical}; saved {}",
                self.path.display()
            ));
        } else {
            self.message = Some(format!("{action_id} bound to {canonical}; save failed"));
        }
        true
    }

    /// Re-read the file. On error the active map and resolver stay untouched.
    pub fn reload(&mut self) {
        let text = match std::fs::read_to_string(&self.path) {
            Ok(text) => text,
            Err(error) => {
                let detail = format!("{}: {error}", self.path.display());
                eprintln!("input-map: reload failed: {detail}");
                self.error = Some(detail);
                self.message = Some("reload failed; active map unchanged".to_string());
                return;
            }
        };
        match InputMap::parse_with_warnings(&text) {
            Ok((map, warnings)) => {
                let count = map.actions.len();
                self.map = map;
                let mut resolver = ActionResolver::new(&self.map);
                resolver.inherit_context_state_from(&self.resolver);
                self.resolver = resolver;
                self.loaded_from_file = true;
                self.error = None;
                self.warnings = warnings;
                self.message = Some(format!("reloaded {count} actions"));
                log_warnings(&self.warnings);
            }
            Err(error) => {
                let detail = format!("{}: {error}", self.path.display());
                eprintln!("input-map: reload failed: {detail}");
                self.error = Some(detail);
                self.message = Some("reload failed; active map unchanged".to_string());
            }
        }
    }

    /// Write the active map to [`Self::path`] through a temporary file.
    pub fn save(&mut self) -> bool {
        let text = self.map.to_json_pretty();
        match write_atomic(&self.path, &text) {
            Ok(()) => {
                self.loaded_from_file = true;
                self.error = None;
                true
            }
            Err(error) => {
                let detail = format!("{}: {error}", self.path.display());
                eprintln!("input-map: save failed: {detail}");
                self.error = Some(detail);
                false
            }
        }
    }

    pub fn on_key(&mut self, key: &str, pressed: bool) -> bool {
        self.resolver.on_key(key, pressed)
    }

    /// Feed a physical-key transition using a W3C `KeyboardEvent.code` value.
    pub fn on_physical_key(&mut self, key: &str, pressed: bool) -> bool {
        self.resolver.on_physical_key(key, pressed)
    }

    /// Feed a mouse-button transition. Names are `Left`, `Right`, `Middle`,
    /// `Back`, `Forward` (aliases accepted by [`canonical_mouse_button`]).
    pub fn on_mouse_button(&mut self, button: &str, pressed: bool) -> bool {
        self.resolver.on_mouse_button(button, pressed)
    }

    /// Apply a live gamepad sample and return true when it changed action
    /// state. The snapshot is a complete state, so a disconnect simply
    /// releases everything.
    pub fn update_gamepad(&mut self, state: GamepadState) -> bool {
        let changed = self.resolver.on_gamepad(&state.snapshot);
        self.gamepad = state;
        changed
    }

    pub fn gamepad(&self) -> &GamepadState {
        &self.gamepad
    }

    pub fn clear_held(&mut self) {
        self.resolver.clear_held();
        self.gamepad.snapshot = GamepadSnapshot::default();
    }

    pub fn set_context_enabled(&mut self, id: &str, enabled: bool) -> Result<(), String> {
        self.resolver.set_context_enabled(id, enabled)
    }

    pub fn enable_context(&mut self, id: &str) -> Result<(), String> {
        self.resolver.enable_context(id)
    }

    pub fn disable_context(&mut self, id: &str) -> Result<(), String> {
        self.resolver.disable_context(id)
    }

    pub fn is_context_enabled(&self, id: &str) -> Result<bool, String> {
        self.resolver.is_context_enabled(id)
    }

    pub fn active_contexts(&self) -> Vec<&InputContext> {
        self.resolver.active_contexts()
    }

    pub fn push_contexts(&self) -> ContextSnapshot {
        self.resolver.push_contexts()
    }

    pub fn pop_contexts(&mut self, snapshot: &ContextSnapshot) -> Result<(), String> {
        self.resolver.pop_contexts(snapshot)
    }

    pub fn apply_context_changes(&mut self) -> bool {
        self.resolver.apply_context_changes()
    }

    pub fn vehicle_intent(&self) -> VehicleIntent {
        self.resolver.vehicle_intent()
    }

    pub fn take_reset(&mut self) -> bool {
        self.resolver.take_reset()
    }

    pub fn view(&self) -> InputMapView {
        let actions = self
            .map
            .actions
            .iter()
            .map(|action| {
                let state = self
                    .resolver
                    .action(&action.id)
                    .copied()
                    .unwrap_or_default();
                InputActionView {
                    id: action.id.clone(),
                    bindings: action.bindings.iter().map(Binding::label).collect(),
                    is_down: state.is_down,
                    value: state.value,
                }
            })
            .collect();
        InputMapView {
            path: self.path.display().to_string(),
            source: if self.loaded_from_file {
                "file".to_string()
            } else {
                "embedded default".to_string()
            },
            error: self.error.clone(),
            warnings: self.warnings.clone(),
            pending_rebind: self.pending_rebind.clone(),
            message: self.message.clone(),
            gamepad_connected: self.gamepad.connected,
            gamepad_name: self.gamepad.name.clone(),
            gamepad_controls: self.gamepad.controls(),
            actions,
        }
    }

    fn load_initial(&mut self) {
        let text = match std::fs::read_to_string(&self.path) {
            Ok(text) => text,
            Err(error) => {
                if self.explicit {
                    let detail = format!("{}: {error}", self.path.display());
                    eprintln!("input-map: cannot read {detail}; using embedded defaults");
                    self.error = Some(detail);
                } else {
                    eprintln!(
                        "input-map: no file at {}; using embedded defaults",
                        self.path.display()
                    );
                    self.message = Some(format!(
                        "{} not found; using embedded defaults",
                        self.path.display()
                    ));
                }
                return;
            }
        };
        match InputMap::parse_with_warnings(&text) {
            Ok((map, warnings)) => {
                self.map = map;
                self.resolver = ActionResolver::new(&self.map);
                self.loaded_from_file = true;
                self.warnings = warnings;
                log_warnings(&self.warnings);
            }
            Err(error) => {
                let detail = format!("{}: {error}", self.path.display());
                eprintln!("input-map: {detail}; using embedded defaults");
                self.error = Some(detail);
                self.message = Some("invalid input map; using embedded defaults".to_string());
            }
        }
    }
}

fn log_warnings(warnings: &[String]) {
    for warning in warnings {
        eprintln!("input-map: {warning}");
    }
}

/// Atomic-enough write: `path.tmp`, then rename; on platforms (Windows) where
/// renaming over an existing file is refused, fall back to copy + remove.
fn write_atomic(path: &Path, text: &str) -> std::io::Result<()> {
    if let Some(parent) = path.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)?;
        }
    }
    let file_name = path
        .file_name()
        .map(|name| name.to_string_lossy().into_owned())
        .unwrap_or_else(|| "input-map.json".to_string());
    let temporary = path.with_file_name(format!("{file_name}.tmp"));
    std::fs::write(&temporary, text)?;
    if std::fs::rename(&temporary, path).is_ok() {
        return Ok(());
    }
    std::fs::copy(&temporary, path)?;
    let _ = std::fs::remove_file(&temporary);
    Ok(())
}

const NAMED_KEYS: &[(&str, &str)] = &[
    ("space", "Space"),
    ("spacebar", "Space"),
    ("esc", "Escape"),
    ("escape", "Escape"),
    ("enter", "Enter"),
    ("return", "Enter"),
    ("tab", "Tab"),
    ("shift", "Shift"),
    ("control", "Control"),
    ("ctrl", "Control"),
    ("alt", "Alt"),
    ("super", "Super"),
    ("up", "Up"),
    ("arrowup", "Up"),
    ("down", "Down"),
    ("arrowdown", "Down"),
    ("left", "Left"),
    ("arrowleft", "Left"),
    ("right", "Right"),
    ("arrowright", "Right"),
    ("backspace", "Backspace"),
    ("delete", "Delete"),
    ("del", "Delete"),
    ("insert", "Insert"),
    ("home", "Home"),
    ("end", "End"),
    ("pageup", "PageUp"),
    ("pgup", "PageUp"),
    ("pagedown", "PageDown"),
    ("pgdn", "PageDown"),
    ("minus", "Minus"),
    ("equal", "Equal"),
    ("comma", "Comma"),
    ("period", "Period"),
    ("slash", "Slash"),
    ("backslash", "Backslash"),
    ("semicolon", "Semicolon"),
    ("quote", "Quote"),
    ("backquote", "Backquote"),
    ("bracketleft", "BracketLeft"),
    ("bracketright", "BracketRight"),
    ("f1", "F1"),
    ("f2", "F2"),
    ("f3", "F3"),
    ("f4", "F4"),
    ("f5", "F5"),
    ("f6", "F6"),
    ("f7", "F7"),
    ("f8", "F8"),
    ("f9", "F9"),
    ("f10", "F10"),
    ("f11", "F11"),
    ("f12", "F12"),
];

/// Canonicalize a schema key code.
///
/// Single letters and digits are upper-cased; documented aliases
/// (`arrowup`, `esc`, `spacebar`, …) map to their PascalCase canonical name.
/// Unknown names return `None`, which the validator reports as an invalid key.
pub fn canonical_key(raw: &str) -> Option<&'static str> {
    let trimmed = raw.trim();
    let mut chars = trimmed.chars();
    if let (Some(single), None) = (chars.next(), chars.next()) {
        if single.is_ascii_alphabetic() {
            return Some(letter_name(single.to_ascii_uppercase()));
        }
        if single.is_ascii_digit() {
            return Some(digit_name(single));
        }
    }
    NAMED_KEYS
        .iter()
        .find(|(alias, _)| alias.eq_ignore_ascii_case(trimmed))
        .map(|(_, canonical)| *canonical)
}

fn letter_name(uppercase: char) -> &'static str {
    match uppercase {
        'A' => "A",
        'B' => "B",
        'C' => "C",
        'D' => "D",
        'E' => "E",
        'F' => "F",
        'G' => "G",
        'H' => "H",
        'I' => "I",
        'J' => "J",
        'K' => "K",
        'L' => "L",
        'M' => "M",
        'N' => "N",
        'O' => "O",
        'P' => "P",
        'Q' => "Q",
        'R' => "R",
        'S' => "S",
        'T' => "T",
        'U' => "U",
        'V' => "V",
        'W' => "W",
        'X' => "X",
        'Y' => "Y",
        'Z' => "Z",
        _ => "?",
    }
}

fn digit_name(digit: char) -> &'static str {
    match digit {
        '0' => "0",
        '1' => "1",
        '2' => "2",
        '3' => "3",
        '4' => "4",
        '5' => "5",
        '6' => "6",
        '7' => "7",
        '8' => "8",
        '9' => "9",
        _ => "?",
    }
}

/// Translate a winit physical key into the canonical schema name. Used for
/// vehicle action resolution and for rebind capture.
pub fn key_code_name(code: KeyCode) -> Option<&'static str> {
    match code {
        KeyCode::KeyA => Some("A"),
        KeyCode::KeyB => Some("B"),
        KeyCode::KeyC => Some("C"),
        KeyCode::KeyD => Some("D"),
        KeyCode::KeyE => Some("E"),
        KeyCode::KeyF => Some("F"),
        KeyCode::KeyG => Some("G"),
        KeyCode::KeyH => Some("H"),
        KeyCode::KeyI => Some("I"),
        KeyCode::KeyJ => Some("J"),
        KeyCode::KeyK => Some("K"),
        KeyCode::KeyL => Some("L"),
        KeyCode::KeyM => Some("M"),
        KeyCode::KeyN => Some("N"),
        KeyCode::KeyO => Some("O"),
        KeyCode::KeyP => Some("P"),
        KeyCode::KeyQ => Some("Q"),
        KeyCode::KeyR => Some("R"),
        KeyCode::KeyS => Some("S"),
        KeyCode::KeyT => Some("T"),
        KeyCode::KeyU => Some("U"),
        KeyCode::KeyV => Some("V"),
        KeyCode::KeyW => Some("W"),
        KeyCode::KeyX => Some("X"),
        KeyCode::KeyY => Some("Y"),
        KeyCode::KeyZ => Some("Z"),
        KeyCode::Digit0 | KeyCode::Numpad0 => Some("0"),
        KeyCode::Digit1 | KeyCode::Numpad1 => Some("1"),
        KeyCode::Digit2 | KeyCode::Numpad2 => Some("2"),
        KeyCode::Digit3 | KeyCode::Numpad3 => Some("3"),
        KeyCode::Digit4 | KeyCode::Numpad4 => Some("4"),
        KeyCode::Digit5 | KeyCode::Numpad5 => Some("5"),
        KeyCode::Digit6 | KeyCode::Numpad6 => Some("6"),
        KeyCode::Digit7 | KeyCode::Numpad7 => Some("7"),
        KeyCode::Digit8 | KeyCode::Numpad8 => Some("8"),
        KeyCode::Digit9 | KeyCode::Numpad9 => Some("9"),
        KeyCode::Space => Some("Space"),
        KeyCode::Escape => Some("Escape"),
        KeyCode::Enter | KeyCode::NumpadEnter => Some("Enter"),
        KeyCode::Tab => Some("Tab"),
        KeyCode::ShiftLeft | KeyCode::ShiftRight => Some("Shift"),
        KeyCode::ControlLeft | KeyCode::ControlRight => Some("Control"),
        KeyCode::AltLeft | KeyCode::AltRight => Some("Alt"),
        KeyCode::SuperLeft | KeyCode::SuperRight => Some("Super"),
        KeyCode::ArrowUp => Some("Up"),
        KeyCode::ArrowDown => Some("Down"),
        KeyCode::ArrowLeft => Some("Left"),
        KeyCode::ArrowRight => Some("Right"),
        KeyCode::Backspace => Some("Backspace"),
        KeyCode::Delete => Some("Delete"),
        KeyCode::Insert => Some("Insert"),
        KeyCode::Home => Some("Home"),
        KeyCode::End => Some("End"),
        KeyCode::PageUp => Some("PageUp"),
        KeyCode::PageDown => Some("PageDown"),
        KeyCode::Minus => Some("Minus"),
        KeyCode::Equal => Some("Equal"),
        KeyCode::Comma => Some("Comma"),
        KeyCode::Period => Some("Period"),
        KeyCode::Slash => Some("Slash"),
        KeyCode::Backslash => Some("Backslash"),
        KeyCode::Semicolon => Some("Semicolon"),
        KeyCode::Quote => Some("Quote"),
        KeyCode::Backquote => Some("Backquote"),
        KeyCode::BracketLeft => Some("BracketLeft"),
        KeyCode::BracketRight => Some("BracketRight"),
        KeyCode::F1 => Some("F1"),
        KeyCode::F2 => Some("F2"),
        KeyCode::F3 => Some("F3"),
        KeyCode::F4 => Some("F4"),
        KeyCode::F5 => Some("F5"),
        KeyCode::F6 => Some("F6"),
        KeyCode::F7 => Some("F7"),
        KeyCode::F8 => Some("F8"),
        KeyCode::F9 => Some("F9"),
        KeyCode::F10 => Some("F10"),
        KeyCode::F11 => Some("F11"),
        KeyCode::F12 => Some("F12"),
        _ => None,
    }
}

/// W3C `KeyboardEvent.code` name for a winit physical key. The `KeyCode`
/// variants are defined to follow that table; `Debug` is the stable derived
/// spelling already used by the renderer's key table.
pub fn physical_key_name(code: KeyCode) -> String {
    format!("{code:?}")
}

/// Default map. Every entry goes through the validator at load time.
const DEFAULT_MAP_JSON: &str = r#"{
  "format": "oncraft.input-map",
  "version": 4,
  "contexts": [
    {"id": "menu", "priority": 200, "enabledByDefault": false},
    {"id": "gameplay", "priority": 100, "enabledByDefault": true}
  ],
  "actions": [
    {
      "id": "move_forward",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "W", "scale": 1.0, "deadZone": 0.0, "invert": false},
        {"context": "gameplay", "device": "key", "code": "Up", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "move_backward",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "S", "scale": 1.0, "deadZone": 0.0, "invert": false},
        {"context": "gameplay", "device": "key", "code": "Down", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "steer_left",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "A", "scale": 1.0, "deadZone": 0.0, "invert": false},
        {"context": "gameplay", "device": "key", "code": "Left", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "steer_right",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "D", "scale": 1.0, "deadZone": 0.0, "invert": false},
        {"context": "gameplay", "device": "key", "code": "Right", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "handbrake",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "Space", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "brake",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "Shift", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "context_menu",
      "bindings": [
        {"context": "gameplay", "device": "mouseButton", "name": "Right", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "select",
      "bindings": [
        {"context": "gameplay", "device": "mouseButton", "name": "Left", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "reset",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "R", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "interact",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "E", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "ui_accept",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "Enter", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "ui_cancel",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "Escape", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    },
    {
      "id": "toggle_debug_ui",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "F1", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    }
  ]
}
"#;

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicU64, Ordering};

    static TEMP_COUNTER: AtomicU64 = AtomicU64::new(0);

    fn temp_path(name: &str) -> PathBuf {
        let mut path = std::env::temp_dir();
        path.push(format!(
            "oncraft-input-map-{}-{}-{name}.json",
            std::process::id(),
            TEMP_COUNTER.fetch_add(1, Ordering::Relaxed)
        ));
        path
    }

    fn custom_map(actions: &str) -> String {
        format!(
            r#"{{
              "format": "oncraft.input-map",
              "version": 1,
              "contexts": [{{"id": "gameplay", "priority": 100, "enabledByDefault": true}}],
              "actions": [{actions}]
            }}"#
        )
    }

    #[test]
    fn mouse_buttons_resolve_actions_and_release_on_focus_loss() {
        let text = custom_map(
            r#"
            {"id": "select", "bindings": [{"context": "gameplay", "device": "mouseButton", "name": "Left"}]},
            {"id": "context_menu", "bindings": [{"context": "gameplay", "device": "mouseButton", "name": "right"}]}
            "#,
        );
        let (map, warnings) = InputMap::parse_with_warnings(&text).expect("map parses");
        assert!(warnings.is_empty(), "{warnings:?}");
        let mut resolver = ActionResolver::new(&map);

        assert!(resolver.on_mouse_button("lmb", true));
        assert!(resolver.action("select").expect("select").is_down);
        assert!(resolver.action("select").expect("select").was_pressed);
        assert!(resolver.on_mouse_button("Left", false));
        assert!(!resolver.action("select").expect("select").is_down);
        assert!(resolver.action("select").expect("select").was_released);

        assert!(resolver.on_mouse_button("RMB", true));
        assert!(resolver.action("context_menu").expect("menu").is_down);
        resolver.clear_held();
        assert!(!resolver.action("context_menu").expect("menu").is_down);
        assert!(resolver.action("context_menu").expect("menu").was_released);
        assert!(!resolver.on_mouse_button("Middle", true));
    }

    #[test]
    fn unknown_mouse_buttons_warn_instead_of_failing_the_map() {
        let text = custom_map(
            r#"{"id": "select", "bindings": [{"context": "gameplay", "device": "mouseButton", "name": "Side"}]}"#,
        );
        let (map, warnings) = InputMap::parse_with_warnings(&text).expect("map parses");
        assert!(warnings.iter().any(|warning| warning.contains("Side")));
        let mut resolver = ActionResolver::new(&map);
        assert!(!resolver.on_mouse_button("Side", true));
    }

    #[test]
    fn physical_key_bindings_resolve_and_win_over_logical() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "key", "code": "W", "scale": 1.0},
                {"context": "gameplay", "device": "physicalKey", "code": "KeyW", "scale": 0.5}
            ]}"#,
        );
        let map = InputMap::parse(&text).unwrap();
        let mut resolver = ActionResolver::new(&map);

        assert!(resolver.on_key("W", true));
        assert!(resolver.on_physical_key("KeyW", true));
        assert_eq!(
            0.5,
            resolver.action("move_forward").unwrap().value,
            "physical binding wins over the logical key for the same action"
        );

        assert!(resolver.on_physical_key("KeyW", false));
        assert_eq!(1.0, resolver.action("move_forward").unwrap().value);
        assert_eq!("KeyW", physical_key_name(KeyCode::KeyW));
    }

    #[test]
    fn ramp_must_be_finite_and_positive() {
        let text = r#"{
          "format": "oncraft.input-map",
          "version": 4,
          "contexts": [{"id": "gameplay", "priority": 100, "enabledByDefault": true}],
          "actions": [{"id": "move_forward", "bindings": [
            {"context": "gameplay", "device": "key", "code": "W", "ramp": 0.0}
          ]}]
        }"#;
        let error = InputMap::parse(text).expect_err("ramp 0 must be rejected");
        assert!(error.contains("ramp"), "{error}");
    }

    #[test]
    fn embedded_defaults_cover_the_documented_actions_in_stable_order() {
        let map = InputMap::embedded_default();
        let ids: Vec<&str> = map.action_ids().collect();
        let mut sorted = ids.clone();
        sorted.sort_unstable();
        assert_eq!(sorted, ids, "actions must be stored sorted by id");

        for id in [
            "move_forward",
            "move_backward",
            "steer_left",
            "steer_right",
            "handbrake",
            "brake",
            "reset",
            "interact",
            "select",
            "context_menu",
            "ui_accept",
            "ui_cancel",
            "toggle_debug_ui",
        ] {
            assert!(map.action(id).is_some(), "missing default action {id}");
        }

        let codes = |id: &str| -> Vec<String> {
            map.action(id)
                .unwrap()
                .bindings
                .iter()
                .map(|binding| binding.code.clone())
                .collect()
        };
        assert_eq!(
            vec!["W".to_string(), "Up".to_string()],
            codes("move_forward")
        );
        assert_eq!(
            vec!["S".to_string(), "Down".to_string()],
            codes("move_backward")
        );
        assert_eq!(
            vec!["A".to_string(), "Left".to_string()],
            codes("steer_left")
        );
        assert_eq!(
            vec!["D".to_string(), "Right".to_string()],
            codes("steer_right")
        );
        assert_eq!(vec!["Space".to_string()], codes("handbrake"));
        assert_eq!(vec!["Shift".to_string()], codes("brake"));
        assert_eq!(vec!["R".to_string()], codes("reset"));
    }

    #[test]
    fn schema_defaults_apply_to_omitted_binding_fields() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [{"context": "gameplay", "device": "key", "code": "w"}]}"#,
        );
        let (map, warnings) = InputMap::parse_with_warnings(&text).unwrap();
        assert!(warnings.is_empty());
        let binding = &map.action("move_forward").unwrap().bindings[0];
        assert_eq!("W", binding.code, "lower-case key codes are canonicalized");
        assert_eq!(1.0, binding.scale);
        assert_eq!(0.0, binding.dead_zone);
        assert!(!binding.invert);
        assert_eq!(100, map.contexts()[0].priority);
        assert!(map.contexts()[0].enabled_by_default);
    }

    #[test]
    fn wrong_format_and_version_are_rejected() {
        let wrong_format = custom_map("").replace(FORMAT, "other.format");
        assert!(InputMap::parse(&wrong_format)
            .unwrap_err()
            .contains("format must be"));
        let wrong_version = custom_map("").replace(r#""version": 1"#, r#""version": 99"#);
        assert!(InputMap::parse(&wrong_version)
            .unwrap_err()
            .contains("unsupported input map version"));
    }

    #[test]
    fn binding_to_an_unknown_context_is_rejected() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [{"context": "menu", "device": "key", "code": "W"}]}"#,
        );
        assert!(InputMap::parse(&text)
            .unwrap_err()
            .contains("unknown context \"menu\""));
    }

    #[test]
    fn duplicate_action_ids_are_rejected_and_duplicate_bindings_are_deduped() {
        let duplicate_action = custom_map(r#"{"id": "move_forward"}, {"id": "move_forward"}"#);
        assert!(InputMap::parse(&duplicate_action)
            .unwrap_err()
            .contains("duplicate action id"));

        let duplicate_binding = custom_map(
            r#"{"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "key", "code": "W"},
                {"context": "gameplay", "device": "key", "code": "W"}
            ]}"#,
        );
        let (map, warnings) = InputMap::parse_with_warnings(&duplicate_binding).unwrap();
        assert_eq!(1, map.action("move_forward").unwrap().bindings.len());
        assert!(warnings.iter().any(|warning| warning.contains("duplicate")));
    }

    #[test]
    fn invalid_key_codes_are_rejected() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [{"context": "gameplay", "device": "key", "code": "NotAKey"}]}"#,
        );
        assert!(InputMap::parse(&text)
            .unwrap_err()
            .contains("invalid key code \"NotAKey\""));
    }

    #[test]
    fn key_canonicalization_accepts_aliases_and_rejects_noise() {
        assert_eq!(Some("W"), canonical_key("w"));
        assert_eq!(Some("W"), canonical_key(" W "));
        assert_eq!(Some("Up"), canonical_key("arrowup"));
        assert_eq!(Some("Space"), canonical_key("spacebar"));
        assert_eq!(Some("Escape"), canonical_key("ESC"));
        assert_eq!(Some("Enter"), canonical_key("return"));
        assert_eq!(Some("7"), canonical_key("7"));
        assert_eq!(None, canonical_key("not-a-key"));
        assert_eq!(None, canonical_key(""));
    }

    #[test]
    fn winit_key_codes_map_to_canonical_names() {
        assert_eq!(Some("W"), key_code_name(KeyCode::KeyW));
        assert_eq!(Some("F1"), key_code_name(KeyCode::F1));
        assert_eq!(Some("Up"), key_code_name(KeyCode::ArrowUp));
        assert_eq!(Some("Shift"), key_code_name(KeyCode::ShiftLeft));
        assert_eq!(Some("Enter"), key_code_name(KeyCode::NumpadEnter));
        assert_eq!(Some("5"), key_code_name(KeyCode::Numpad5));
        assert_eq!(None, key_code_name(KeyCode::BrowserBack));
    }

    #[test]
    fn gamepad_bindings_are_parsed_without_ignored_warnings_and_drive_actions() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "key", "code": "W"},
                {"context": "gameplay", "device": "gamepadButton", "code": "South"}
            ]}"#,
        );
        let (map, warnings) = InputMap::parse_with_warnings(&text).unwrap();
        assert_eq!(2, map.action("move_forward").unwrap().bindings.len());
        assert!(
            warnings.is_empty(),
            "gamepad bindings must not be reported as ignored: {warnings:?}"
        );

        let mut resolver = ActionResolver::new(&map);
        assert!(
            !resolver.on_key("South", true),
            "gamepad names must not feed the keyboard held set"
        );
        assert!(resolver.on_gamepad(&GamepadSnapshot::new().with_button(GamepadButton::South)));
        assert_eq!(1.0, resolver.vehicle_intent().throttle);
        assert!(resolver.action("move_forward").unwrap().was_pressed);
        assert!(resolver.on_key("W", true));
        assert_eq!(1.0, resolver.vehicle_intent().throttle);
        assert!(resolver.on_key("W", false));
        assert_eq!(1.0, resolver.vehicle_intent().throttle);
        assert!(resolver.on_gamepad(&GamepadSnapshot::new()));
        assert_eq!(0.0, resolver.vehicle_intent().throttle);
    }

    #[test]
    fn press_and_release_drive_axes_brake_handbrake_and_edges() {
        let map = InputMap::embedded_default();
        let mut resolver = ActionResolver::new(&map);
        assert!(resolver.vehicle_intent().is_neutral());

        // Throttle: W is forward, S cancels, releasing S restores W.
        assert!(resolver.on_key("W", true));
        assert_eq!(1.0, resolver.vehicle_intent().throttle);
        assert!(resolver.action("move_forward").unwrap().was_pressed);
        assert!(resolver.on_key("S", true));
        assert_eq!(0.0, resolver.vehicle_intent().throttle);
        assert!(resolver.on_key("S", false));
        assert_eq!(1.0, resolver.vehicle_intent().throttle);
        assert!(resolver.on_key("W", false));
        assert_eq!(0.0, resolver.vehicle_intent().throttle);
        let released = resolver.action("move_forward").unwrap();
        assert!(released.was_released);
        assert_eq!(0, released.pressed_ticks);
        assert!(released.released_ticks > 0);

        // Steering is right - left.
        assert!(resolver.on_key("D", true));
        assert_eq!(1.0, resolver.vehicle_intent().steer);
        assert!(resolver.on_key("A", true));
        assert_eq!(0.0, resolver.vehicle_intent().steer);
        assert!(resolver.on_key("A", false));
        assert_eq!(1.0, resolver.vehicle_intent().steer);
        assert!(resolver.on_key("D", false));

        // Brake and handbrake are separate actions.
        assert!(resolver.on_key("Shift", true));
        assert_eq!(1.0, resolver.vehicle_intent().brake);
        assert!(resolver.on_key("Space", true));
        assert!(resolver.vehicle_intent().handbrake);
        assert!(resolver.on_key("Shift", false));
        assert!(resolver.on_key("Space", false));
        assert!(resolver.vehicle_intent().is_neutral());
    }

    #[test]
    fn reset_is_a_one_shot_edge() {
        let map = InputMap::embedded_default();
        let mut resolver = ActionResolver::new(&map);

        assert!(resolver.on_key("R", true));
        assert!(resolver.vehicle_intent().reset);
        assert!(resolver.take_reset());
        assert!(!resolver.vehicle_intent().reset);
        assert!(!resolver.take_reset());

        // Releasing does not re-arm; a new press does.
        assert!(resolver.on_key("R", false));
        assert!(!resolver.vehicle_intent().reset);
        assert!(resolver.on_key("R", true));
        assert!(resolver.vehicle_intent().reset);
    }

    #[test]
    fn f1_and_unbound_keys_never_feed_vehicle_input() {
        let map = InputMap::embedded_default();
        let mut resolver = ActionResolver::new(&map);

        assert!(resolver.on_key("F1", true));
        assert!(resolver.action("toggle_debug_ui").unwrap().is_down);
        assert!(resolver.vehicle_intent().is_neutral());
        assert!(!resolver.vehicle_intent().reset);

        assert!(
            !resolver.on_key("Q", true),
            "Q is not bound in the embedded defaults"
        );
        assert!(resolver.vehicle_intent().is_neutral());
    }

    #[test]
    fn losing_focus_releases_held_controls() {
        let map = InputMap::embedded_default();
        let mut resolver = ActionResolver::new(&map);
        resolver.on_key("W", true);
        assert_eq!(1.0, resolver.vehicle_intent().throttle);
        resolver.clear_held();
        assert!(resolver.vehicle_intent().is_neutral());
        assert!(resolver.action("move_forward").unwrap().was_released);
    }

    #[test]
    fn duplicate_bindings_with_different_scales_resolve_by_largest_abs() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "key", "code": "W", "scale": 0.25},
                {"context": "gameplay", "device": "key", "code": "W", "scale": -0.75}
            ]}"#,
        );
        let map = InputMap::parse(&text).unwrap();
        let mut resolver = ActionResolver::new(&map);
        assert!(resolver.on_key("W", true));
        assert_eq!(-0.75, resolver.vehicle_intent().throttle);
    }

    #[test]
    fn rebind_replaces_only_key_bindings_and_preserves_gamepad() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "key", "code": "W"},
                {"context": "gameplay", "device": "gamepadButton", "code": "South"}
            ]}"#,
        );
        let mut map = InputMap::parse(&text).unwrap();
        assert!(map.rebind_key("move_forward", "Up"));
        let bindings = &map.action("move_forward").unwrap().bindings;
        assert_eq!(2, bindings.len());
        assert!(bindings
            .iter()
            .any(|binding| binding.is_key() && binding.code == "Up"));
        assert!(bindings
            .iter()
            .any(|binding| binding.device == "gamepadButton"));
        assert!(!map.rebind_key("missing", "Up"));
    }

    #[test]
    fn kotlin_style_gamepad_fields_parse_and_survive_a_rebind_save() {
        // The shared Kotlin map names gamepad buttons/axes with `name` and
        // sticks with `stick` + `axis`; the native side must not reject or
        // destroy those entries.
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "key", "code": "W"},
                {"context": "gameplay", "device": "gamepadButton", "name": "West", "scale": 1.0, "deadZone": 0.0, "invert": false},
                {"context": "gameplay", "device": "gamepadStick", "stick": "Left", "axis": "Y", "scale": 1.0, "deadZone": 0.1, "invert": false}
            ]}"#,
        );
        let (mut map, warnings) = InputMap::parse_with_warnings(&text).unwrap();
        assert!(
            warnings.is_empty(),
            "recognized gamepad bindings must resolve without warnings: {warnings:?}"
        );
        assert_eq!(3, map.action("move_forward").unwrap().bindings.len());

        assert!(map.rebind_key("move_forward", "Up"));
        let saved = map.to_json_pretty();
        assert!(saved.contains(r#""name": "West""#), "{saved}");
        assert!(saved.contains(r#""stick": "Left""#), "{saved}");
        assert!(saved.contains(r#""axis": "Y""#), "{saved}");

        let round_tripped = InputMap::parse(&saved).unwrap();
        let bindings = &round_tripped.action("move_forward").unwrap().bindings;
        assert!(bindings
            .iter()
            .any(|binding| binding.name.as_deref() == Some("West")));
        assert!(bindings.iter().any(|binding| {
            binding.stick.as_deref() == Some("Left") && binding.axis.as_deref() == Some("Y")
        }));
        let keys: Vec<&str> = bindings
            .iter()
            .filter(|binding| binding.is_key())
            .map(|binding| binding.code.as_str())
            .collect();
        assert_eq!(vec!["Up"], keys);
    }

    #[test]
    fn store_rebind_writes_a_round_trippable_file() {
        let path = temp_path("rebind");
        std::fs::write(&path, InputMap::embedded_default().to_json_pretty()).unwrap();
        let mut store = InputMapStore::new(Some(path.clone()));
        assert!(store.error().is_none());

        assert!(store.begin_rebind("move_forward"));
        assert!(store.capture_pending());
        assert!(store.finish_rebind("Up"));
        assert!(!store.capture_pending());

        let text = std::fs::read_to_string(&path).unwrap();
        let parsed = InputMap::parse(&text).unwrap();
        let codes: Vec<&str> = parsed
            .action("move_forward")
            .unwrap()
            .bindings
            .iter()
            .map(|binding| binding.code.as_str())
            .collect();
        assert_eq!(vec!["Up"], codes);

        // The new binding is live without a restart.
        assert!(store.on_key("Up", true));
        assert_eq!(1.0, store.vehicle_intent().throttle);

        let temporary = path.with_file_name(format!(
            "{}.tmp",
            path.file_name().unwrap().to_string_lossy()
        ));
        assert!(!temporary.exists(), "temporary file must be renamed away");
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn invalid_file_falls_back_to_defaults_and_keeps_the_error() {
        let path = temp_path("invalid");
        std::fs::write(&path, "{ not json").unwrap();
        let store = InputMapStore::new(Some(path.clone()));
        assert!(store.error().is_some());
        assert_eq!(InputMap::embedded_default(), *store.map());
        assert_eq!("embedded default", store.view().source);
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn missing_explicit_file_falls_back_without_panicking() {
        let path = temp_path("missing");
        let store = InputMapStore::new(Some(path));
        assert!(store.error().is_some());
        assert_eq!(InputMap::embedded_default(), *store.map());
    }

    #[test]
    fn reload_error_keeps_the_active_map() {
        let path = temp_path("reload");
        std::fs::write(&path, InputMap::embedded_default().to_json_pretty()).unwrap();
        let mut store = InputMapStore::new(Some(path.clone()));
        store.reload();
        assert!(store.error().is_none());
        let active = store.map().clone();

        std::fs::write(&path, "garbage").unwrap();
        store.reload();
        assert!(store.error().is_some());
        assert_eq!(active, *store.map());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn begin_rebind_rejects_unknown_actions() {
        let path = temp_path("unknown-action");
        let mut store = InputMapStore::new(Some(path));
        assert!(!store.begin_rebind("does_not_exist"));
        assert!(!store.capture_pending());
    }

    #[test]
    fn view_lists_actions_bindings_and_state() {
        let path = temp_path("view");
        let mut store = InputMapStore::new(Some(path));
        store.on_key("W", true);
        let view = store.view();
        assert_eq!(13, view.actions.len());
        let forward = view
            .actions
            .iter()
            .find(|action| action.id == "move_forward")
            .unwrap();
        assert_eq!(vec!["W".to_string(), "Up".to_string()], forward.bindings);
        assert!(forward.is_down);
        assert_eq!(1.0, forward.value);
    }

    #[test]
    fn saved_file_contains_the_shared_format_header() {
        let map = InputMap::embedded_default();
        let text = map.to_json_pretty();
        assert!(text.contains(r#""format": "oncraft.input-map""#));
        assert!(text.contains(r#""version": 4"#));
        assert!(text.contains(r#""enabledByDefault": true"#));
        assert!(text.contains(r#""deadZone""#));
    }

    #[test]
    fn gamepad_button_and_keyboard_combine_by_largest_abs_and_or_buttons() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "key", "code": "W", "scale": 0.4},
                {"context": "gameplay", "device": "gamepadButton", "name": "South", "scale": 0.8}
            ]},
            {"id": "handbrake", "bindings": [
                {"context": "gameplay", "device": "gamepadButton", "name": "South"},
                {"context": "gameplay", "device": "gamepadButton", "name": "East"}
            ]}"#,
        );
        let map = InputMap::parse(&text).unwrap();
        let mut resolver = ActionResolver::new(&map);

        assert!(resolver.on_key("W", true));
        assert!((resolver.vehicle_intent().throttle - 0.4).abs() < 1e-6);
        assert!(resolver.on_gamepad(&GamepadSnapshot::new().with_button(GamepadButton::South)));
        assert!(
            (resolver.vehicle_intent().throttle - 0.8).abs() < 1e-6,
            "larger gamepad contribution must win regardless of device"
        );
        assert!(resolver.vehicle_intent().handbrake);

        // Releasing the keyboard leaves the gamepad contribution active.
        assert!(resolver.on_key("W", false));
        assert!((resolver.vehicle_intent().throttle - 0.8).abs() < 1e-6);

        // Both buttons feed `is_down`; releasing one keeps the action down.
        let both = GamepadSnapshot::new()
            .with_button(GamepadButton::South)
            .with_button(GamepadButton::East);
        assert!(resolver.on_gamepad(&both));
        assert!(
            !resolver.on_gamepad(&both),
            "same snapshot is not recomputed"
        );
        assert!(resolver.vehicle_intent().handbrake);
        assert!((resolver.vehicle_intent().throttle - 0.8).abs() < 1e-6);
        assert!(resolver.on_gamepad(&GamepadSnapshot::new().with_button(GamepadButton::East)));
        assert!(resolver.vehicle_intent().handbrake);
    }

    #[test]
    fn gamepad_stick_and_trigger_apply_dead_zone_invert_and_scale() {
        let text = custom_map(
            r#"{"id": "steer_left", "bindings": [
                {"context": "gameplay", "device": "gamepadStick", "name": "Left", "axis": "X", "scale": 1.0, "deadZone": 0.25, "invert": true}
            ]},
            {"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "gamepadAxis", "name": "LeftTrigger", "scale": 1.0, "deadZone": 0.1, "invert": false}
            ]}"#,
        );
        let map = InputMap::parse(&text).unwrap();
        let mut resolver = ActionResolver::new(&map);

        // 0.5 outside a 0.25 dead zone rescales to 1/3, then inverts.
        assert!(resolver.on_gamepad(&GamepadSnapshot::new().with_axis(GamepadAxis::LeftX, 0.5)));
        let steer = resolver.action("steer_left").copied().unwrap();
        assert!(steer.is_down);
        assert!((steer.value + 1.0 / 3.0).abs() < 1e-5, "{steer:?}");

        // Inside the dead zone the axis is neutral even though it is non-zero.
        assert!(resolver.on_gamepad(&GamepadSnapshot::new().with_axis(GamepadAxis::LeftX, 0.2)));
        assert!(!resolver.action("steer_left").unwrap().is_down);
        assert_eq!(0.0, resolver.action("steer_left").unwrap().value);

        // Trigger: 0.55 with deadZone 0.1 -> 0.5.
        assert!(
            resolver.on_gamepad(&GamepadSnapshot::new().with_axis(GamepadAxis::LeftTrigger, 0.55))
        );
        let forward = resolver.action("move_forward").copied().unwrap();
        assert!(forward.is_down);
        assert!((forward.value - 0.5).abs() < 1e-5, "{forward:?}");
        assert!((resolver.vehicle_intent().throttle - 0.5).abs() < 1e-6);
    }

    #[test]
    fn gamepad_disconnect_releases_held_actions() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "key", "code": "W"},
                {"context": "gameplay", "device": "gamepadButton", "name": "South"}
            ]}"#,
        );
        let mut store = InputMapStore::new(Some(temp_path("gamepad-disconnect")));
        store.map = InputMap::parse(&text).unwrap();
        store.resolver = ActionResolver::new(&store.map);

        assert!(
            store.update_gamepad(crate::gamepad::GamepadState::connected(
                "Test Pad",
                GamepadSnapshot::new().with_button(GamepadButton::South),
            ))
        );
        assert_eq!(1.0, store.vehicle_intent().throttle);

        assert!(store.update_gamepad(crate::gamepad::GamepadState::disconnected()));
        assert_eq!(0.0, store.vehicle_intent().throttle);
        assert!(
            store
                .resolver()
                .action("move_forward")
                .unwrap()
                .was_released
        );
        assert!(!store.view().gamepad_connected);
        assert_eq!(None, store.view().gamepad_name);
    }

    #[test]
    fn gamepad_reset_is_a_one_shot_edge() {
        let text = custom_map(
            r#"{"id": "reset", "bindings": [
                {"context": "gameplay", "device": "gamepadButton", "name": "North"}
            ]}"#,
        );
        let map = InputMap::parse(&text).unwrap();
        let mut resolver = ActionResolver::new(&map);

        let pressed = GamepadSnapshot::new().with_button(GamepadButton::North);
        assert!(resolver.on_gamepad(&pressed));
        assert!(resolver.vehicle_intent().reset);
        assert!(resolver.take_reset());
        assert!(!resolver.vehicle_intent().reset);
        assert!(
            !resolver.on_gamepad(&pressed),
            "holding the button must not re-arm the one-shot reset"
        );
        assert!(!resolver.vehicle_intent().reset);

        assert!(resolver.on_gamepad(&GamepadSnapshot::new()));
        assert!(!resolver.vehicle_intent().reset);
        assert!(resolver.on_gamepad(&pressed));
        assert!(resolver.vehicle_intent().reset);
    }

    #[test]
    fn focus_loss_clears_keyboard_and_gamepad_state() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "key", "code": "W"},
                {"context": "gameplay", "device": "gamepadButton", "name": "South"}
            ]}"#,
        );
        let map = InputMap::parse(&text).unwrap();
        let mut resolver = ActionResolver::new(&map);
        assert!(resolver.on_key("W", true));
        assert!(resolver.on_gamepad(&GamepadSnapshot::new().with_button(GamepadButton::South)));
        resolver.clear_held();
        assert_eq!(0.0, resolver.vehicle_intent().throttle);
        assert!(resolver.action("move_forward").unwrap().was_released);
    }

    #[test]
    fn unknown_gamepad_controls_warn_without_breaking_the_map() {
        let text = custom_map(
            r#"{"id": "move_forward", "bindings": [
                {"context": "gameplay", "device": "gamepadButton", "name": "Turbo"},
                {"context": "gameplay", "device": "gamepadStick", "name": "Left", "axis": "Z"},
                {"context": "gameplay", "device": "mouseButton", "name": "Left"}
            ]}"#,
        );
        let (map, warnings) = InputMap::parse_with_warnings(&text).unwrap();
        assert_eq!(3, map.action("move_forward").unwrap().bindings.len());
        assert!(warnings.iter().any(|warning| warning.contains("Turbo")));
        assert!(warnings.iter().any(|warning| warning.contains("Left/Z")));
        assert!(
            !warnings
                .iter()
                .any(|warning| warning.contains("mouseButton")),
            "mouseButton is a resolved device now"
        );

        let mut resolver = ActionResolver::new(&map);
        assert!(resolver.on_gamepad(&GamepadSnapshot::new().with_button(GamepadButton::South)));
        assert!(resolver.vehicle_intent().is_neutral());
        assert!(resolver.on_mouse_button("Left", true));
        assert!(resolver.action("move_forward").unwrap().is_down);
    }

    #[test]
    fn repository_config_parses_without_warnings_and_drives_the_vehicle() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../config/input-map.json");
        let text = std::fs::read_to_string(&path)
            .unwrap_or_else(|error| panic!("cannot read {}: {error}", path.display()));
        let (map, warnings) = InputMap::parse_with_warnings(&text).unwrap();
        assert!(warnings.is_empty(), "{warnings:?}");

        let mut resolver = ActionResolver::new(&map);
        assert!(resolver.on_gamepad(
            &GamepadSnapshot::new()
                .with_button(GamepadButton::West)
                .with_button(GamepadButton::North)
                .with_axis(GamepadAxis::LeftTrigger, 0.55)
        ));
        let intent = resolver.vehicle_intent();
        assert!((intent.throttle - 0.5).abs() < 1e-5, "{intent:?}");
        assert!((intent.brake - 1.0).abs() < 1e-6, "{intent:?}");
        assert!(intent.reset);
        assert!(!intent.handbrake);
    }

    #[test]
    fn view_reports_gamepad_connection_name_and_live_controls() {
        let mut store = InputMapStore::new(Some(temp_path("gamepad-view")));
        assert!(!store.view().gamepad_connected);
        assert!(store.view().gamepad_name.is_none());

        assert!(
            store.update_gamepad(crate::gamepad::GamepadState::connected(
                "Test Pad",
                GamepadSnapshot::new()
                    .with_button(GamepadButton::East)
                    .with_axis(GamepadAxis::LeftX, 0.5),
            ))
        );
        let view = store.view();
        assert!(view.gamepad_connected);
        assert_eq!(Some("Test Pad".to_string()), view.gamepad_name);
        assert_eq!(
            vec!["East".to_string(), "LeftX=+0.50".to_string()],
            view.gamepad_controls
        );
    }

    fn three_context_map() -> InputMap {
        let text = r#"{
          "format": "oncraft.input-map",
          "version": 4,
          "contexts": [
            {"id": "gameplay", "priority": 100, "enabledByDefault": true},
            {"id": "menu", "priority": 200, "enabledByDefault": false},
            {"id": "modal", "priority": 300, "enabledByDefault": false}
          ],
          "actions": [
            {"id": "confirm", "bindings": [{"context": "menu", "device": "key", "code": "Enter"}]},
            {"id": "cancel", "bindings": [{"context": "modal", "device": "key", "code": "Enter"}]},
            {"id": "interact", "bindings": [{"context": "gameplay", "device": "key", "code": "Space"}]}
          ]
        }"#;
        InputMap::parse(text).expect("three-context map parses")
    }

    #[test]
    fn context_push_and_pop_restore_the_enabled_set() {
        let mut resolver = ActionResolver::new(&three_context_map());
        assert!(resolver.is_context_enabled("gameplay").unwrap());
        assert!(!resolver.is_context_enabled("menu").unwrap());
        assert!(!resolver.is_context_enabled("modal").unwrap());

        resolver.enable_context("menu").unwrap();
        let snapshot = resolver.push_contexts();
        assert_eq!(3, snapshot.size());
        assert!(snapshot.is_enabled("menu").unwrap());
        assert!(!snapshot.is_enabled("modal").unwrap());
        assert_eq!(
            vec!["gameplay", "menu", "modal"],
            snapshot.context_ids().collect::<Vec<_>>()
        );

        resolver.disable_context("menu").unwrap();
        resolver.enable_context("modal").unwrap();
        resolver.pop_contexts(&snapshot).unwrap();

        assert!(resolver.is_context_enabled("menu").unwrap());
        assert!(!resolver.is_context_enabled("modal").unwrap());
        assert!(resolver.is_context_enabled("gameplay").unwrap());
    }

    #[test]
    fn context_snapshots_are_independent_and_nest() {
        let mut resolver = ActionResolver::new(&three_context_map());
        let outer = resolver.push_contexts();
        resolver.enable_context("menu").unwrap();

        let inner = resolver.push_contexts();
        assert!(inner.is_enabled("menu").unwrap());
        assert!(!inner.is_enabled("modal").unwrap());
        resolver.enable_context("modal").unwrap();

        resolver.pop_contexts(&inner).unwrap();
        assert!(resolver.is_context_enabled("menu").unwrap());
        assert!(!resolver.is_context_enabled("modal").unwrap());

        resolver.pop_contexts(&outer).unwrap();
        assert!(resolver.is_context_enabled("gameplay").unwrap());
        assert!(!resolver.is_context_enabled("menu").unwrap());
        assert!(!resolver.is_context_enabled("modal").unwrap());
    }

    #[test]
    fn context_pop_validates_before_mutating_and_rejects_unknown_ids() {
        let text = r#"{
          "format": "oncraft.input-map",
          "version": 4,
          "contexts": [
            {"id": "gameplay", "priority": 100, "enabledByDefault": true},
            {"id": "menu", "priority": 200, "enabledByDefault": false},
            {"id": "modal", "priority": 300, "enabledByDefault": false},
            {"id": "extra", "priority": 400, "enabledByDefault": false}
          ],
          "actions": []
        }"#;
        let extra_map = InputMap::parse(text).unwrap();
        let mut extra_resolver = ActionResolver::new(&extra_map);
        extra_resolver.enable_context("menu").unwrap();
        let snapshot = extra_resolver.push_contexts();

        let mut resolver = ActionResolver::new(&three_context_map());
        resolver.enable_context("modal").unwrap();
        let error = resolver.pop_contexts(&snapshot).unwrap_err();
        assert!(error.contains("extra"), "{error}");
        assert!(resolver.is_context_enabled("modal").unwrap());
        assert!(!resolver.is_context_enabled("menu").unwrap());

        assert!(resolver
            .set_context_enabled("missing", true)
            .unwrap_err()
            .contains("unknown context"));
        assert!(resolver.is_context_enabled("missing").is_err());
        assert!(snapshot.is_enabled("missing").is_err());
    }

    #[test]
    fn context_switch_clears_stale_edges_and_reports_fresh_press() {
        let mut resolver = ActionResolver::new(&three_context_map());

        resolver.enable_context("menu").unwrap();
        assert!(resolver.on_key("Enter", true));
        assert!(resolver.action("confirm").unwrap().is_down);
        assert!(resolver.action("confirm").unwrap().was_pressed);

        let snapshot = resolver.push_contexts();
        resolver.disable_context("menu").unwrap();
        resolver.enable_context("modal").unwrap();
        assert!(resolver.on_key("Enter", true));

        let confirm = *resolver.action("confirm").unwrap();
        assert!(!confirm.is_down, "deactivated action must become neutral");
        assert!(!confirm.was_pressed);
        assert!(
            !confirm.was_released,
            "no stale release edge across contexts"
        );
        assert_eq!(0.0, confirm.value);
        let cancel = *resolver.action("cancel").unwrap();
        assert!(cancel.is_down);
        assert!(
            cancel.was_pressed,
            "held control in new context is a fresh press"
        );

        resolver.pop_contexts(&snapshot).unwrap();
        assert!(resolver.on_key("Enter", true));
        let confirm = *resolver.action("confirm").unwrap();
        assert!(confirm.is_down);
        assert!(confirm.was_pressed, "context switch after pop clears edges");
        assert!(!resolver.action("cancel").unwrap().is_down);
    }

    #[test]
    fn higher_priority_context_owns_controls_and_suppresses_lower_actions() {
        let text = r#"{
          "format": "oncraft.input-map",
          "version": 4,
          "contexts": [
            {"id": "gameplay", "priority": 100, "enabledByDefault": true},
            {"id": "menu", "priority": 200, "enabledByDefault": false}
          ],
          "actions": [
            {"id": "pause", "bindings": [{"context": "gameplay", "device": "key", "code": "Escape"}]},
            {"id": "ui_cancel", "bindings": [{"context": "menu", "device": "key", "code": "Escape"}]},
            {"id": "fire", "bindings": [
              {"context": "gameplay", "device": "key", "code": "W", "scale": 0.5},
              {"context": "menu", "device": "key", "code": "W", "scale": 1.0}
            ]}
          ]
        }"#;
        let map = InputMap::parse(text).unwrap();
        let mut resolver = ActionResolver::new(&map);

        resolver.enable_context("menu").unwrap();
        assert!(resolver.on_key("Escape", true));
        assert!(resolver.action("ui_cancel").unwrap().is_down);
        assert!(
            !resolver.action("pause").unwrap().is_down,
            "menu owns Escape while active"
        );

        assert!(resolver.on_key("W", true));
        assert_eq!(1.0, resolver.action("fire").unwrap().value);

        assert!(resolver.on_key("Escape", false));
        assert!(resolver.on_key("W", false));
        resolver.disable_context("menu").unwrap();
        assert!(resolver.on_key("Escape", true));
        assert!(resolver.action("pause").unwrap().is_down);
        assert!(!resolver.action("ui_cancel").unwrap().is_down);
        assert!(resolver.on_key("W", true));
        assert_eq!(0.5, resolver.action("fire").unwrap().value);
    }

    #[test]
    fn active_contexts_follow_priority_then_id_and_winners_follow_that_order() {
        let text = r#"{
          "format": "oncraft.input-map",
          "version": 4,
          "contexts": [
            {"id": "beta", "priority": 200, "enabledByDefault": false},
            {"id": "gameplay", "priority": 100, "enabledByDefault": true},
            {"id": "alpha", "priority": 200, "enabledByDefault": false}
          ],
          "actions": [
            {"id": "fire", "bindings": [
              {"context": "gameplay", "device": "key", "code": "W", "scale": 1.0},
              {"context": "beta", "device": "key", "code": "W", "scale": -0.75},
              {"context": "alpha", "device": "key", "code": "W", "scale": 0.25}
            ]}
          ]
        }"#;
        let map = InputMap::parse(text).unwrap();
        let mut resolver = ActionResolver::new(&map);
        resolver.enable_context("alpha").unwrap();
        resolver.enable_context("beta").unwrap();
        let active: Vec<&str> = resolver
            .active_contexts()
            .iter()
            .map(|context| context.id.as_str())
            .collect();
        assert_eq!(vec!["alpha", "beta", "gameplay"], active);

        assert!(resolver.on_key("W", true));
        assert_eq!(0.25, resolver.action("fire").unwrap().value);

        resolver.disable_context("alpha").unwrap();
        assert!(resolver.on_key("W", true));
        assert_eq!(-0.75, resolver.action("fire").unwrap().value);
    }

    #[test]
    fn disabled_context_records_held_controls_for_later_enable() {
        let mut resolver = ActionResolver::new(&three_context_map());

        assert!(
            !resolver.on_key("Enter", true),
            "menu is disabled, so Enter is not bound in an enabled context"
        );
        assert!(!resolver.action("confirm").unwrap().is_down);

        resolver.enable_context("menu").unwrap();
        assert!(resolver.on_key("Space", true), "gameplay still owns Space");
        let confirm = *resolver.action("confirm").unwrap();
        assert!(
            confirm.is_down,
            "held Enter becomes visible when menu enables"
        );
        assert!(confirm.was_pressed);
        assert!(resolver.action("interact").unwrap().is_down);

        assert!(resolver.on_key("Enter", false));
        assert!(resolver.action("confirm").unwrap().was_released);
        assert!(!resolver.on_key("Escape", true), "Escape is unbound");
    }

    #[test]
    fn store_context_state_survives_rebind_and_reload() {
        let path = temp_path("context-rebind-reload");
        std::fs::write(&path, three_context_map().to_json_pretty()).unwrap();
        let mut store = InputMapStore::new(Some(path.clone()));
        assert!(store.error().is_none());

        store.enable_context("menu").unwrap();
        assert_eq!(
            vec!["menu", "gameplay"],
            store
                .active_contexts()
                .iter()
                .map(|context| context.id.as_str())
                .collect::<Vec<_>>()
        );
        let snapshot = store.push_contexts();
        store.disable_context("menu").unwrap();
        store.enable_context("modal").unwrap();
        store.pop_contexts(&snapshot).unwrap();
        assert!(store.is_context_enabled("menu").unwrap());
        assert!(!store.is_context_enabled("modal").unwrap());

        assert!(store.begin_rebind("interact"));
        assert!(store.finish_rebind("F"));
        assert!(store.is_context_enabled("menu").unwrap());
        assert!(!store.is_context_enabled("modal").unwrap());

        store.reload();
        assert!(store.error().is_none());
        assert!(store.is_context_enabled("menu").unwrap());
        assert!(!store.is_context_enabled("modal").unwrap());
        assert!(store.on_key("F", true));
        assert!(store.resolver().action("interact").unwrap().is_down);
        let _ = std::fs::remove_file(&path);
    }
}
