//! Deterministic animation state-machine documents and runtime.
//!
//! Mirrors the `animation-format` `AnimationStateMachineDocument` JSON schema
//! and the `animation-core` `AnimationStateMachine` evaluation semantics:
//!
//! * the document is v1, uses canonical `metres`/`seconds`/`radians` units and
//!   references clips by name; clip channels are not embedded;
//! * parameter declarations, states and transitions are validated strictly
//!   while unknown fields are ignored for additive evolution;
//! * transitions are evaluated on every `update`, including `update(0.0)`;
//!   the highest priority wins and ties keep the earliest transition in
//!   document order; transitions are not evaluated during a crossfade;
//! * a zero-duration transition switches in the same update and applies that
//!   update's delta to the newly entered state; a positive crossfade advances
//!   both players and promotes the incoming state when the fade completes.
//!
//! No wall clock, RNG or hash-order iteration is involved. All state is owned
//! by [`StateMachine`]; output is an [`AnimationSample`] that feeds the native
//! skinning sampler.

use std::collections::BTreeMap;
use std::path::Path;

use oncraft_client_core::animation::AnimationSample;
use serde_json::{Map, Value};

use crate::model_animation::ModelAnimation;

/// Only supported state-machine document schema version.
pub const STATE_MACHINE_SCHEMA_VERSION: u32 = 1;

const NON_FINITE_TEXT: [&str; 3] = ["NaN", "Infinity", "-Infinity"];
const DOCUMENT_CONTEXT: &str = "Animation state machine document";

/// Typed animation parameter kind.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ParameterType {
    Float,
    Bool,
    String,
}

impl ParameterType {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Float => "FLOAT",
            Self::Bool => "BOOL",
            Self::String => "STRING",
        }
    }
}

/// A typed parameter value. Float values must be finite.
#[derive(Debug, Clone, PartialEq)]
pub enum ParameterValue {
    Float(f32),
    Bool(bool),
    String(String),
}

impl ParameterValue {
    pub fn value_type(&self) -> ParameterType {
        match self {
            Self::Float(_) => ParameterType::Float,
            Self::Bool(_) => ParameterType::Bool,
            Self::String(_) => ParameterType::String,
        }
    }
}

/// One typed parameter declaration with its default value.
#[derive(Debug, Clone, PartialEq)]
pub struct ParameterDeclaration {
    pub name: String,
    pub parameter_type: ParameterType,
    pub default: ParameterValue,
}

/// Condition kind in a state-machine document.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConditionType {
    Numeric,
    Bool,
    String,
}

impl ConditionType {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Numeric => "NUMERIC",
            Self::Bool => "BOOL",
            Self::String => "STRING",
        }
    }
}

/// Comparison operator for a numeric condition.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NumericComparison {
    Equals,
    NotEquals,
    Greater,
    GreaterOrEqual,
    Less,
    LessOrEqual,
}

impl NumericComparison {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Equals => "EQUALS",
            Self::NotEquals => "NOT_EQUALS",
            Self::Greater => "GREATER",
            Self::GreaterOrEqual => "GREATER_OR_EQUAL",
            Self::Less => "LESS",
            Self::LessOrEqual => "LESS_OR_EQUAL",
        }
    }
}

/// Canonical units declared by a document.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AnimationUnits {
    pub length: String,
    pub time: String,
    pub angle: String,
}

impl AnimationUnits {
    pub fn canonical() -> Self {
        Self {
            length: "metres".to_string(),
            time: "seconds".to_string(),
            angle: "radians".to_string(),
        }
    }

    pub fn is_canonical(&self) -> bool {
        self.length == "metres" && self.time == "seconds" && self.angle == "radians"
    }
}

/// One condition inside a transition document.
#[derive(Debug, Clone, PartialEq)]
pub struct ConditionDocument {
    pub condition_type: ConditionType,
    pub parameter: String,
    pub comparison: Option<NumericComparison>,
    pub value: ParameterValue,
}

/// One directed transition document. Order is preserved.
#[derive(Debug, Clone, PartialEq)]
pub struct TransitionDocument {
    pub from: String,
    pub to: String,
    pub conditions: Vec<ConditionDocument>,
    pub duration_seconds: f32,
    pub priority: i32,
}

/// One state document; `clip` is the referenced clip name.
#[derive(Debug, Clone, PartialEq)]
pub struct StateDocument {
    pub name: String,
    pub clip: String,
    pub looping: bool,
    pub speed: f32,
    pub start_time_seconds: f32,
}

/// Versioned JSON state-machine document.
#[derive(Debug, Clone, PartialEq)]
pub struct StateMachineDocument {
    pub schema_version: u32,
    pub name: String,
    pub units: AnimationUnits,
    pub initial_state: String,
    pub parameters: Vec<ParameterDeclaration>,
    pub states: Vec<StateDocument>,
    pub transitions: Vec<TransitionDocument>,
}

impl StateMachineDocument {
    /// Parse a v1 state-machine document, validating schema version, strict
    /// required fields/types, finite numbers and canonical units.
    pub fn parse_json(json: &str) -> Result<Self, String> {
        let root = parse_object(json, "Animation state machine")?;
        let version = required_int(&root, "schemaVersion", DOCUMENT_CONTEXT)?;
        validate_version(i64::from(version))?;
        let document = parse_state_machine_document(&root)?;
        validate_units(&document.units, DOCUMENT_CONTEXT)?;
        Ok(document)
    }

    /// Resolve clip names against `clips`, construct runtime states/conditions
    /// and validate the machine exactly like the Kotlin core constructor.
    pub fn to_state_machine(&self, clips: &[(&str, f32)]) -> Result<StateMachine, String> {
        validate_version(i64::from(self.schema_version))?;
        validate_units(&self.units, DOCUMENT_CONTEXT)?;
        if self.name.trim().is_empty() {
            return Err("Animation state machine document name must not be blank".to_string());
        }
        if self.initial_state.trim().is_empty() {
            return Err("Animation state machine initialState must not be blank".to_string());
        }

        let mut declarations = Vec::with_capacity(self.parameters.len());
        for parameter in &self.parameters {
            declarations.push(validate_parameter_declaration(parameter)?);
        }

        let mut states = Vec::with_capacity(self.states.len());
        for state in &self.states {
            if state.clip.trim().is_empty() {
                return Err(format!(
                    "Animation state '{}' clip reference must not be blank",
                    state.name
                ));
            }
            let Some((_, duration)) = clips.iter().find(|(name, _)| *name == state.clip) else {
                return Err(format!(
                    "Animation state '{}' references unknown clip '{}'",
                    state.name, state.clip
                ));
            };
            let clip_index = clips
                .iter()
                .position(|(name, _)| *name == state.clip)
                .unwrap_or(0);
            states.push(AnimationState::new(
                state.name.clone(),
                state.clip.clone(),
                clip_index,
                *duration,
                state.looping,
                state.speed,
                state.start_time_seconds,
            )?);
        }

        let mut transitions = Vec::with_capacity(self.transitions.len());
        for transition in &self.transitions {
            let mut conditions = Vec::with_capacity(transition.conditions.len());
            for condition in &transition.conditions {
                conditions.push(condition_from_document(condition)?);
            }
            transitions.push(Transition::new(
                transition.from.clone(),
                transition.to.clone(),
                conditions,
                transition.duration_seconds,
                transition.priority,
            )?);
        }

        let parameters = ParameterSet::new(declarations)?;
        StateMachine::new(
            self.name.clone(),
            self.initial_state.clone(),
            states,
            transitions,
            parameters,
        )
    }
}

/// Runtime state resolved against the model's clip library.
#[derive(Debug, Clone, PartialEq)]
pub struct AnimationState {
    pub name: String,
    pub clip: String,
    pub clip_index: usize,
    pub duration: f32,
    pub looping: bool,
    pub speed: f32,
    pub start_time_seconds: f32,
}

impl AnimationState {
    #[allow(clippy::too_many_arguments)]
    fn new(
        name: String,
        clip: String,
        clip_index: usize,
        duration: f32,
        looping: bool,
        speed: f32,
        start_time_seconds: f32,
    ) -> Result<Self, String> {
        if name.trim().is_empty() {
            return Err("Animation state name must not be blank".to_string());
        }
        if !speed.is_finite() || speed < 0.0 {
            return Err(format!(
                "Animation state '{name}' speed must be finite and >= 0, got {speed}"
            ));
        }
        if !start_time_seconds.is_finite() || start_time_seconds < 0.0 {
            return Err(format!(
                "Animation state '{name}' start time must be finite and >= 0, got {start_time_seconds}"
            ));
        }
        Ok(Self {
            name,
            clip,
            clip_index,
            duration,
            looping,
            speed,
            start_time_seconds,
        })
    }
}

/// Runtime transition condition.
#[derive(Debug, Clone, PartialEq)]
pub enum Condition {
    Numeric {
        parameter: String,
        comparison: NumericComparison,
        value: f32,
    },
    BoolEquals {
        parameter: String,
        value: bool,
    },
    StringEquals {
        parameter: String,
        value: String,
    },
}

impl Condition {
    pub fn parameter(&self) -> &str {
        match self {
            Self::Numeric { parameter, .. }
            | Self::BoolEquals { parameter, .. }
            | Self::StringEquals { parameter, .. } => parameter,
        }
    }

    pub fn is_satisfied_by(&self, parameters: &ParameterSet) -> bool {
        match self {
            Self::Numeric {
                parameter,
                comparison,
                value,
            } => {
                let Some(actual) = parameters.float_or_null(parameter) else {
                    return false;
                };
                match comparison {
                    NumericComparison::Equals => actual == *value,
                    NumericComparison::NotEquals => actual != *value,
                    NumericComparison::Greater => actual > *value,
                    NumericComparison::GreaterOrEqual => actual >= *value,
                    NumericComparison::Less => actual < *value,
                    NumericComparison::LessOrEqual => actual <= *value,
                }
            }
            Self::BoolEquals { parameter, value } => {
                parameters.bool_or_null(parameter) == Some(*value)
            }
            Self::StringEquals { parameter, value } => parameters
                .string_or_null(parameter)
                .is_some_and(|actual| actual == value),
        }
    }
}

/// Runtime directed transition.
#[derive(Debug, Clone, PartialEq)]
pub struct Transition {
    pub from: String,
    pub to: String,
    pub conditions: Vec<Condition>,
    pub duration_seconds: f32,
    pub priority: i32,
}

impl Transition {
    fn new(
        from: String,
        to: String,
        conditions: Vec<Condition>,
        duration_seconds: f32,
        priority: i32,
    ) -> Result<Self, String> {
        if from.trim().is_empty() {
            return Err("Animation transition source state name must not be blank".to_string());
        }
        if to.trim().is_empty() {
            return Err("Animation transition target state name must not be blank".to_string());
        }
        if from == to {
            return Err(format!(
                "Animation transition must connect two different states, got '{from}' -> '{to}'"
            ));
        }
        if !duration_seconds.is_finite() || duration_seconds < 0.0 {
            return Err(format!(
                "Animation transition '{from}' -> '{to}' duration must be finite and >= 0, got {duration_seconds}"
            ));
        }
        Ok(Self {
            from,
            to,
            conditions,
            duration_seconds,
            priority,
        })
    }
}

/// A deterministic set of typed parameters with declaration order preserved.
#[derive(Debug, Clone, PartialEq)]
pub struct ParameterSet {
    declarations: Vec<ParameterDeclaration>,
    values: Vec<ParameterValue>,
}

impl ParameterSet {
    pub fn new(declarations: Vec<ParameterDeclaration>) -> Result<Self, String> {
        let mut seen = BTreeMap::new();
        for declaration in &declarations {
            if seen.insert(declaration.name.clone(), ()).is_some() {
                return Err(format!(
                    "Duplicate animation parameter name '{}'",
                    declaration.name
                ));
            }
            if declaration.name.trim().is_empty() {
                return Err("Animation parameter name must not be blank".to_string());
            }
            if declaration.default.value_type() != declaration.parameter_type {
                return Err(format!(
                    "Animation parameter '{}' is declared {} but its default is {}",
                    declaration.name,
                    declaration.parameter_type.as_str(),
                    declaration.default.value_type().as_str()
                ));
            }
            if let ParameterValue::Float(value) = &declaration.default {
                if !value.is_finite() {
                    return Err(format!(
                        "Float animation parameter value must be finite, got {value}"
                    ));
                }
            }
        }
        let values = declarations
            .iter()
            .map(|declaration| declaration.default.clone())
            .collect();
        Ok(Self {
            declarations,
            values,
        })
    }

    pub fn declarations(&self) -> &[ParameterDeclaration] {
        &self.declarations
    }

    pub fn names(&self) -> Vec<&str> {
        self.declarations
            .iter()
            .map(|declaration| declaration.name.as_str())
            .collect()
    }

    pub fn contains(&self, name: &str) -> bool {
        self.declarations
            .iter()
            .any(|declaration| declaration.name == name)
    }

    pub fn type_of(&self, name: &str) -> Option<ParameterType> {
        self.declarations
            .iter()
            .find(|declaration| declaration.name == name)
            .map(|declaration| declaration.parameter_type)
    }

    pub fn set_float(&mut self, name: &str, value: f32) -> Result<(), String> {
        if !value.is_finite() {
            return Err(format!(
                "Float animation parameter value must be finite, got {value}"
            ));
        }
        self.set_value(name, ParameterValue::Float(value), ParameterType::Float)
    }

    pub fn set_bool(&mut self, name: &str, value: bool) -> Result<(), String> {
        self.set_value(name, ParameterValue::Bool(value), ParameterType::Bool)
    }

    pub fn set_string(&mut self, name: &str, value: impl Into<String>) -> Result<(), String> {
        self.set_value(
            name,
            ParameterValue::String(value.into()),
            ParameterType::String,
        )
    }

    pub fn get_float(&self, name: &str) -> Result<f32, String> {
        match self.value_of(name, ParameterType::Float)? {
            ParameterValue::Float(value) => Ok(*value),
            _ => unreachable!("value_of enforces the declared type"),
        }
    }

    pub fn get_bool(&self, name: &str) -> Result<bool, String> {
        match self.value_of(name, ParameterType::Bool)? {
            ParameterValue::Bool(value) => Ok(*value),
            _ => unreachable!("value_of enforces the declared type"),
        }
    }

    pub fn get_string(&self, name: &str) -> Result<String, String> {
        match self.value_of(name, ParameterType::String)? {
            ParameterValue::String(value) => Ok(value.clone()),
            _ => unreachable!("value_of enforces the declared type"),
        }
    }

    pub fn float_or_null(&self, name: &str) -> Option<f32> {
        match self.value_for(name) {
            Some(ParameterValue::Float(value)) => Some(*value),
            _ => None,
        }
    }

    pub fn bool_or_null(&self, name: &str) -> Option<bool> {
        match self.value_for(name) {
            Some(ParameterValue::Bool(value)) => Some(*value),
            _ => None,
        }
    }

    pub fn string_or_null(&self, name: &str) -> Option<&str> {
        match self.value_for(name) {
            Some(ParameterValue::String(value)) => Some(value.as_str()),
            _ => None,
        }
    }

    pub fn reset(&mut self) {
        for (value, declaration) in self.values.iter_mut().zip(&self.declarations) {
            *value = declaration.default.clone();
        }
    }

    fn set_value(
        &mut self,
        name: &str,
        value: ParameterValue,
        expected: ParameterType,
    ) -> Result<(), String> {
        let Some(index) = self
            .declarations
            .iter()
            .position(|declaration| declaration.name == name)
        else {
            return Err(format!(
                "Animation parameter set has no parameter named '{name}'"
            ));
        };
        let declared = self.declarations[index].parameter_type;
        if declared != expected {
            return Err(format!(
                "Animation parameter '{name}' is declared {} and cannot be set from a {} value",
                declared.as_str(),
                expected.as_str()
            ));
        }
        self.values[index] = value;
        Ok(())
    }

    fn value_of(&self, name: &str, expected: ParameterType) -> Result<&ParameterValue, String> {
        let Some(index) = self
            .declarations
            .iter()
            .position(|declaration| declaration.name == name)
        else {
            return Err(format!(
                "Animation parameter set has no parameter named '{name}'"
            ));
        };
        let value = &self.values[index];
        let actual = value.value_type();
        if actual != expected {
            return Err(format!(
                "Animation parameter '{name}' has type {}, not {}",
                actual.as_str(),
                expected.as_str()
            ));
        }
        Ok(value)
    }

    fn value_for(&self, name: &str) -> Option<&ParameterValue> {
        let index = self
            .declarations
            .iter()
            .position(|declaration| declaration.name == name)?;
        self.values.get(index)
    }
}

/// Per-state clip playback state. Times are resolved like the Kotlin
/// `AnimationPlayer`: looping wraps into `[0, duration)`, non-looping clamps.
#[derive(Debug, Clone, PartialEq)]
struct ClipPlayer {
    clip_index: usize,
    duration: f32,
    looping: bool,
    speed: f32,
    time: f32,
}

impl ClipPlayer {
    fn new(state: &AnimationState) -> Result<Self, String> {
        let duration = if state.duration.is_finite() && state.duration > 0.0 {
            state.duration
        } else {
            0.0
        };
        let mut player = Self {
            clip_index: state.clip_index,
            duration,
            looping: state.looping,
            speed: state.speed,
            time: 0.0,
        };
        player.time = player.resolve_time(state.start_time_seconds)?;
        Ok(player)
    }

    fn advance(&mut self, delta_seconds: f32) -> Result<(), String> {
        if !delta_seconds.is_finite() || delta_seconds < 0.0 {
            return Err(format!(
                "Animation advance delta must be finite and >= 0, got {delta_seconds}"
            ));
        }
        let next = self.time + delta_seconds * self.speed;
        if !next.is_finite() {
            return Err("Animation advance produced a non-finite time".to_string());
        }
        self.time = self.resolve_time(next)?;
        Ok(())
    }

    fn resolve_time(&self, value: f32) -> Result<f32, String> {
        if !value.is_finite() {
            return Err(format!("Animation player time must be finite, got {value}"));
        }
        if self.duration <= 0.0 {
            return Ok(0.0);
        }
        if self.looping {
            let mut wrapped = value % self.duration;
            if wrapped < 0.0 {
                wrapped += self.duration;
            }
            Ok(if wrapped >= self.duration {
                0.0
            } else {
                wrapped
            })
        } else {
            Ok(value.clamp(0.0, self.duration))
        }
    }
}

/// Deterministic runtime animation state machine.
#[derive(Debug, Clone, PartialEq)]
pub struct StateMachine {
    name: String,
    initial_state: String,
    initial_index: usize,
    states: Vec<AnimationState>,
    transitions: Vec<Transition>,
    parameters: ParameterSet,
    current_state: usize,
    next_state: Option<usize>,
    current_player: ClipPlayer,
    next_player: Option<ClipPlayer>,
    crossfade_elapsed_seconds: f32,
    crossfade_duration_seconds: f32,
}

impl StateMachine {
    /// Construct and validate a machine from resolved states and transitions.
    pub fn new(
        name: impl Into<String>,
        initial_state: impl Into<String>,
        states: Vec<AnimationState>,
        transitions: Vec<Transition>,
        parameters: ParameterSet,
    ) -> Result<Self, String> {
        if states.is_empty() {
            return Err("Animation state machine must contain at least one state".to_string());
        }
        let initial_state = initial_state.into();
        let mut state_index_by_name = BTreeMap::new();
        for (index, state) in states.iter().enumerate() {
            if state_index_by_name
                .insert(state.name.clone(), index)
                .is_some()
            {
                return Err(format!("Duplicate animation state name '{}'", state.name));
            }
        }
        let Some(&initial_index) = state_index_by_name.get(&initial_state) else {
            return Err(format!(
                "Animation state machine initial state '{initial_state}' does not exist"
            ));
        };
        for transition in &transitions {
            if !state_index_by_name.contains_key(&transition.from) {
                return Err(format!(
                    "Animation transition source state '{}' does not exist",
                    transition.from
                ));
            }
            if !state_index_by_name.contains_key(&transition.to) {
                return Err(format!(
                    "Animation transition target state '{}' does not exist",
                    transition.to
                ));
            }
        }
        let current_player = ClipPlayer::new(&states[initial_index])?;
        Ok(Self {
            name: name.into(),
            initial_state,
            initial_index,
            states,
            transitions,
            parameters,
            current_state: initial_index,
            next_state: None,
            current_player,
            next_player: None,
            crossfade_elapsed_seconds: 0.0,
            crossfade_duration_seconds: 0.0,
        })
    }

    /// Load a document from JSON and compile it against `clips`.
    pub fn from_json(json: &str, clips: &[(&str, f32)]) -> Result<Self, String> {
        StateMachineDocument::parse_json(json)?.to_state_machine(clips)
    }

    /// Load a document from JSON and resolve clips from a loaded model.
    pub fn from_model_json(json: &str, animation: &ModelAnimation) -> Result<Self, String> {
        let clips: Vec<(&str, f32)> = animation
            .clips()
            .iter()
            .map(|clip| (clip.name.as_str(), clip.duration))
            .collect();
        Self::from_json(json, &clips)
    }

    /// Read a state-machine JSON document and compile it against a loaded
    /// model's clips.
    pub fn load_file(path: &Path, animation: Option<&ModelAnimation>) -> Result<Self, String> {
        let animation = animation.ok_or_else(|| "model has no skinned animation".to_string())?;
        let text = std::fs::read_to_string(path)
            .map_err(|error| format!("{}: {error}", path.display()))?;
        Self::from_model_json(&text, animation)
    }

    pub fn name(&self) -> &str {
        &self.name
    }

    pub fn initial_state(&self) -> &str {
        &self.initial_state
    }

    pub fn states(&self) -> &[AnimationState] {
        &self.states
    }

    pub fn transitions(&self) -> &[Transition] {
        &self.transitions
    }

    pub fn parameters(&self) -> &ParameterSet {
        &self.parameters
    }

    pub fn current_state(&self) -> &AnimationState {
        &self.states[self.current_state]
    }

    pub fn next_state(&self) -> Option<&AnimationState> {
        self.next_state.map(|index| &self.states[index])
    }

    /// Weight of the incoming state in `0..1`; `0` when not transitioning.
    pub fn crossfade_weight(&self) -> f32 {
        if self.next_state.is_none() || self.crossfade_duration_seconds <= 0.0 {
            0.0
        } else {
            (self.crossfade_elapsed_seconds / self.crossfade_duration_seconds).clamp(0.0, 1.0)
        }
    }

    pub fn is_transitioning(&self) -> bool {
        self.next_state.is_some()
    }

    pub fn current_time_seconds(&self) -> f32 {
        self.current_player.time
    }

    pub fn next_time_seconds(&self) -> Option<f32> {
        self.next_player.as_ref().map(|player| player.time)
    }

    pub fn set_parameter_float(&mut self, name: &str, value: f32) -> Result<(), String> {
        self.parameters.set_float(name, value)
    }

    pub fn set_parameter_bool(&mut self, name: &str, value: bool) -> Result<(), String> {
        self.parameters.set_bool(name, value)
    }

    pub fn set_parameter_string(
        &mut self,
        name: &str,
        value: impl Into<String>,
    ) -> Result<(), String> {
        self.parameters.set_string(name, value)
    }

    /// Advance the machine by `delta_seconds` (finite and non-negative).
    pub fn update(&mut self, delta_seconds: f32) -> Result<(), String> {
        if !delta_seconds.is_finite() || delta_seconds < 0.0 {
            return Err(format!(
                "Animation state machine delta must be finite and >= 0, got {delta_seconds}"
            ));
        }
        if self.next_state.is_some() {
            return self.advance_crossfade(delta_seconds);
        }
        let from = self.states[self.current_state].name.clone();
        let Some(transition_index) = self.select_transition(&from) else {
            return self.current_player.advance(delta_seconds);
        };
        let transition = &self.transitions[transition_index];
        let target_name = transition.to.clone();
        let duration = transition.duration_seconds;
        let target_index = self
            .states
            .iter()
            .position(|state| state.name == target_name)
            .expect("validated transition target");
        if duration == 0.0 {
            return self.enter_instant(target_index, delta_seconds);
        }
        let target = self.states[target_index].clone();
        self.next_state = Some(target_index);
        self.next_player = Some(ClipPlayer::new(&target)?);
        self.crossfade_elapsed_seconds = 0.0;
        self.crossfade_duration_seconds = duration;
        self.advance_crossfade(delta_seconds)
    }

    /// Sample for the native skinning path. State times are already resolved
    /// with each state's own loop mode, so callers sample these times with
    /// clamp semantics (no additional wrap).
    pub fn sample(&self) -> AnimationSample {
        let current = &self.states[self.current_state];
        if let (Some(next_index), Some(next_player)) = (self.next_state, &self.next_player) {
            let next = &self.states[next_index];
            let weight = self.crossfade_weight();
            AnimationSample {
                clip: Some(current.clip_index),
                time: self.current_player.time,
                next_clip: Some(next.clip_index),
                next_time: next_player.time,
                weight: (1.0 - weight).clamp(0.0, 1.0),
                next_weight: weight,
            }
        } else {
            AnimationSample {
                clip: Some(current.clip_index),
                time: self.current_player.time,
                next_clip: None,
                next_time: self.current_player.time,
                weight: 1.0,
                next_weight: 0.0,
            }
        }
    }

    /// Return to the initial state at its start time and clear any crossfade.
    /// Parameter values are inputs and stay unchanged.
    pub fn reset(&mut self) {
        self.current_state = self.initial_index;
        self.current_player =
            ClipPlayer::new(&self.states[self.initial_index]).expect("validated initial state");
        self.next_state = None;
        self.next_player = None;
        self.crossfade_elapsed_seconds = 0.0;
        self.crossfade_duration_seconds = 0.0;
    }

    fn advance_crossfade(&mut self, delta_seconds: f32) -> Result<(), String> {
        self.current_player.advance(delta_seconds)?;
        let Some(incoming) = self.next_player.as_mut() else {
            return Ok(());
        };
        incoming.advance(delta_seconds)?;
        self.crossfade_elapsed_seconds += delta_seconds;
        if self.crossfade_elapsed_seconds >= self.crossfade_duration_seconds {
            self.current_state = self.next_state.expect("crossfade has an incoming state");
            self.current_player = self
                .next_player
                .take()
                .expect("crossfade has an incoming player");
            self.next_state = None;
            self.crossfade_elapsed_seconds = 0.0;
            self.crossfade_duration_seconds = 0.0;
        }
        Ok(())
    }

    fn enter_instant(&mut self, target_index: usize, delta_seconds: f32) -> Result<(), String> {
        self.current_state = target_index;
        self.current_player = ClipPlayer::new(&self.states[target_index])?;
        self.current_player.advance(delta_seconds)?;
        self.next_state = None;
        self.next_player = None;
        self.crossfade_elapsed_seconds = 0.0;
        self.crossfade_duration_seconds = 0.0;
        Ok(())
    }

    fn select_transition(&self, from: &str) -> Option<usize> {
        let mut selected: Option<usize> = None;
        let mut selected_priority = i32::MIN;
        for (index, transition) in self.transitions.iter().enumerate() {
            if transition.from != from {
                continue;
            }
            if !transition
                .conditions
                .iter()
                .all(|condition| condition.is_satisfied_by(&self.parameters))
            {
                continue;
            }
            if selected.is_none() || transition.priority > selected_priority {
                selected = Some(index);
                selected_priority = transition.priority;
            }
        }
        selected
    }
}

fn validate_version(version: i64) -> Result<(), String> {
    if version != i64::from(STATE_MACHINE_SCHEMA_VERSION) {
        return Err(format!(
            "Unsupported animation schema version {version} (supported: {STATE_MACHINE_SCHEMA_VERSION})"
        ));
    }
    Ok(())
}

fn validate_units(units: &AnimationUnits, context: &str) -> Result<(), String> {
    if !units.is_canonical() {
        return Err(format!(
            "{context} declares unsupported units: length='{}', time='{}', angle='{}' (supported: 'metres', 'seconds', 'radians')",
            units.length, units.time, units.angle
        ));
    }
    Ok(())
}

fn validate_parameter_declaration(
    parameter: &ParameterDeclaration,
) -> Result<ParameterDeclaration, String> {
    let value = match parameter.parameter_type {
        ParameterType::Float => match &parameter.default {
            ParameterValue::Float(number) => {
                if !number.is_finite() {
                    return Err(format!(
                        "Animation parameter '{}' default value must be finite, got {number}",
                        parameter.name
                    ));
                }
                ParameterValue::Float(*number)
            }
            _ => {
                return Err(format!(
                    "Animation parameter '{}' default value must be a number",
                    parameter.name
                ));
            }
        },
        ParameterType::Bool => match &parameter.default {
            ParameterValue::Bool(value) => ParameterValue::Bool(*value),
            _ => {
                return Err(format!(
                    "Animation parameter '{}' default value must be a boolean",
                    parameter.name
                ));
            }
        },
        ParameterType::String => match &parameter.default {
            ParameterValue::String(value) => ParameterValue::String(value.clone()),
            _ => {
                return Err(format!(
                    "Animation parameter '{}' default value must be a string",
                    parameter.name
                ));
            }
        },
    };
    if parameter.name.trim().is_empty() {
        return Err("Animation parameter name must not be blank".to_string());
    }
    if value.value_type() != parameter.parameter_type {
        return Err(format!(
            "Animation parameter '{}' is declared {} but its default is {}",
            parameter.name,
            parameter.parameter_type.as_str(),
            value.value_type().as_str()
        ));
    }
    Ok(ParameterDeclaration {
        name: parameter.name.clone(),
        parameter_type: parameter.parameter_type,
        default: value,
    })
}

fn condition_from_document(document: &ConditionDocument) -> Result<Condition, String> {
    match document.condition_type {
        ConditionType::Numeric => {
            let comparison = document.comparison.ok_or_else(|| {
                format!(
                    "Animation NUMERIC condition for '{}' must declare a comparison",
                    document.parameter
                )
            })?;
            let threshold = match &document.value {
                ParameterValue::Float(value) => *value,
                _ => {
                    return Err(format!(
                        "Animation NUMERIC condition for '{}' must compare against a number",
                        document.parameter
                    ));
                }
            };
            if !threshold.is_finite() {
                return Err(format!(
                    "Animation NUMERIC condition for '{}' must compare against a finite value, got {threshold}",
                    document.parameter
                ));
            }
            if document.parameter.trim().is_empty() {
                return Err("Animation condition parameter name must not be blank".to_string());
            }
            Ok(Condition::Numeric {
                parameter: document.parameter.clone(),
                comparison,
                value: threshold,
            })
        }
        ConditionType::Bool => {
            if document.comparison.is_some() {
                return Err(format!(
                    "Animation BOOL condition for '{}' must not declare a comparison",
                    document.parameter
                ));
            }
            let value = match &document.value {
                ParameterValue::Bool(value) => *value,
                _ => {
                    return Err(format!(
                        "Animation BOOL condition for '{}' must compare against a boolean",
                        document.parameter
                    ));
                }
            };
            if document.parameter.trim().is_empty() {
                return Err("Animation condition parameter name must not be blank".to_string());
            }
            Ok(Condition::BoolEquals {
                parameter: document.parameter.clone(),
                value,
            })
        }
        ConditionType::String => {
            if document.comparison.is_some() {
                return Err(format!(
                    "Animation STRING condition for '{}' must not declare a comparison",
                    document.parameter
                ));
            }
            let value = match &document.value {
                ParameterValue::String(value) => value.clone(),
                _ => {
                    return Err(format!(
                        "Animation STRING condition for '{}' must compare against a string",
                        document.parameter
                    ));
                }
            };
            if document.parameter.trim().is_empty() {
                return Err("Animation condition parameter name must not be blank".to_string());
            }
            Ok(Condition::StringEquals {
                parameter: document.parameter.clone(),
                value,
            })
        }
    }
}

fn parse_object(json: &str, kind: &str) -> Result<Map<String, Value>, String> {
    if json.trim().is_empty() {
        return Err(format!("{kind} JSON is empty"));
    }
    let value: Value =
        serde_json::from_str(json).map_err(|error| format!("{kind} JSON is invalid: {error}"))?;
    match value {
        Value::Object(object) => Ok(object),
        _ => Err(format!("{kind} JSON root must be an object")),
    }
}

fn parse_state_machine_document(root: &Map<String, Value>) -> Result<StateMachineDocument, String> {
    let context = DOCUMENT_CONTEXT;
    let schema_version = required_int(root, "schemaVersion", context)?;
    let name = required_text(root, "name", context)?;
    let units_object = required_object(root, "units", context)?;
    let units = parse_units(units_object, &format!("{context} units"))?;
    let initial_state = required_text(root, "initialState", context)?;
    let parameters = required_array(root, "parameters", context)?
        .iter()
        .enumerate()
        .map(|(index, node)| parse_parameter(node, index))
        .collect::<Result<Vec<_>, _>>()?;
    let states = required_array(root, "states", context)?
        .iter()
        .enumerate()
        .map(|(index, node)| parse_state(node, index))
        .collect::<Result<Vec<_>, _>>()?;
    let transitions = required_array(root, "transitions", context)?
        .iter()
        .enumerate()
        .map(|(index, node)| parse_transition(node, index))
        .collect::<Result<Vec<_>, _>>()?;
    let schema_version = u32::try_from(schema_version)
        .map_err(|_| "Unsupported animation schema version (supported: 1)".to_string())?;
    Ok(StateMachineDocument {
        schema_version,
        name,
        units,
        initial_state,
        parameters,
        states,
        transitions,
    })
}

fn parse_units(object: &Map<String, Value>, context: &str) -> Result<AnimationUnits, String> {
    Ok(AnimationUnits {
        length: required_text(object, "length", context)?,
        time: required_text(object, "time", context)?,
        angle: required_text(object, "angle", context)?,
    })
}

fn parse_parameter(node: &Value, index: usize) -> Result<ParameterDeclaration, String> {
    let context = format!("Animation state machine parameter[{index}]");
    let object = require_object(node, &context)?;
    let type_text = required_text(object, "type", &context)?;
    let parameter_type = parse_parameter_type(&type_text, &format!("{context} type"))?;
    let default = match parameter_type {
        ParameterType::Float => {
            ParameterValue::Float(required_finite_float(object, "defaultValue", &context)?)
        }
        ParameterType::Bool => {
            ParameterValue::Bool(required_boolean(object, "defaultValue", &context)?)
        }
        ParameterType::String => {
            ParameterValue::String(required_text(object, "defaultValue", &context)?)
        }
    };
    let name = required_text(object, "name", &context)?;
    Ok(ParameterDeclaration {
        name,
        parameter_type,
        default,
    })
}

fn parse_state(node: &Value, index: usize) -> Result<StateDocument, String> {
    let context = format!("Animation state machine state[{index}]");
    let object = require_object(node, &context)?;
    Ok(StateDocument {
        name: required_text(object, "name", &context)?,
        clip: required_text(object, "clip", &context)?,
        looping: required_boolean(object, "loop", &context)?,
        speed: required_finite_float(object, "speed", &context)?,
        start_time_seconds: required_finite_float(object, "startTimeSeconds", &context)?,
    })
}

fn parse_transition(node: &Value, index: usize) -> Result<TransitionDocument, String> {
    let context = format!("Animation state machine transition[{index}]");
    let object = require_object(node, &context)?;
    let from = required_text(object, "from", &context)?;
    let to = required_text(object, "to", &context)?;
    let conditions = required_array(object, "conditions", &context)?
        .iter()
        .enumerate()
        .map(|(condition_index, condition_node)| {
            parse_condition(
                condition_node,
                &format!("{context}.conditions[{condition_index}]"),
            )
        })
        .collect::<Result<Vec<_>, _>>()?;
    let duration_seconds = required_finite_float(object, "durationSeconds", &context)?;
    let priority = required_int(object, "priority", &context)?;
    Ok(TransitionDocument {
        from,
        to,
        conditions,
        duration_seconds,
        priority,
    })
}

fn parse_condition(node: &Value, context: &str) -> Result<ConditionDocument, String> {
    let object = require_object(node, context)?;
    let type_text = required_text(object, "type", context)?;
    let condition_type = parse_condition_type(&type_text, &format!("{context} field 'type'"))?;
    let parameter = required_text(object, "parameter", context)?;
    match condition_type {
        ConditionType::Numeric => {
            let comparison_text = required_text(object, "comparison", context)?;
            let comparison = parse_numeric_comparison(
                &comparison_text,
                &format!("{context} field 'comparison'"),
            )?;
            let value = required_finite_float(object, "value", context)?;
            Ok(ConditionDocument {
                condition_type,
                parameter,
                comparison: Some(comparison),
                value: ParameterValue::Float(value),
            })
        }
        ConditionType::Bool => {
            reject_comparison(object, condition_type, context)?;
            let value = required_boolean(object, "value", context)?;
            Ok(ConditionDocument {
                condition_type,
                parameter,
                comparison: None,
                value: ParameterValue::Bool(value),
            })
        }
        ConditionType::String => {
            reject_comparison(object, condition_type, context)?;
            let value = required_text(object, "value", context)?;
            Ok(ConditionDocument {
                condition_type,
                parameter,
                comparison: None,
                value: ParameterValue::String(value),
            })
        }
    }
}

fn reject_comparison(
    object: &Map<String, Value>,
    condition_type: ConditionType,
    context: &str,
) -> Result<(), String> {
    if let Some(comparison) = object.get("comparison") {
        if !comparison.is_null() {
            return Err(format!(
                "{context} of type {} must not declare field 'comparison'",
                condition_type.as_str()
            ));
        }
    }
    Ok(())
}

fn parse_parameter_type(text: &str, context: &str) -> Result<ParameterType, String> {
    match text {
        "FLOAT" => Ok(ParameterType::Float),
        "BOOL" => Ok(ParameterType::Bool),
        "STRING" => Ok(ParameterType::String),
        _ => Err(format!(
            "{context} has unsupported parameter type '{text}' (supported: FLOAT, BOOL, STRING)"
        )),
    }
}

fn parse_condition_type(text: &str, context: &str) -> Result<ConditionType, String> {
    match text {
        "NUMERIC" => Ok(ConditionType::Numeric),
        "BOOL" => Ok(ConditionType::Bool),
        "STRING" => Ok(ConditionType::String),
        _ => Err(format!(
            "{context} has unsupported condition type '{text}' (supported: NUMERIC, BOOL, STRING)"
        )),
    }
}

fn parse_numeric_comparison(text: &str, context: &str) -> Result<NumericComparison, String> {
    match text {
        "EQUALS" => Ok(NumericComparison::Equals),
        "NOT_EQUALS" => Ok(NumericComparison::NotEquals),
        "GREATER" => Ok(NumericComparison::Greater),
        "GREATER_OR_EQUAL" => Ok(NumericComparison::GreaterOrEqual),
        "LESS" => Ok(NumericComparison::Less),
        "LESS_OR_EQUAL" => Ok(NumericComparison::LessOrEqual),
        _ => Err(format!(
            "{context} has unsupported numeric comparison '{text}' (supported: EQUALS, NOT_EQUALS, GREATER, GREATER_OR_EQUAL, LESS, LESS_OR_EQUAL)"
        )),
    }
}

fn required_node<'a>(
    object: &'a Map<String, Value>,
    field: &str,
    context: &str,
) -> Result<&'a Value, String> {
    match object.get(field) {
        Some(value) if !value.is_null() => Ok(value),
        _ => Err(format!("{context} is missing required field '{field}'")),
    }
}

fn require_object<'a>(node: &'a Value, context: &str) -> Result<&'a Map<String, Value>, String> {
    node.as_object()
        .ok_or_else(|| format!("{context} must be an object"))
}

fn required_object<'a>(
    object: &'a Map<String, Value>,
    field: &str,
    context: &str,
) -> Result<&'a Map<String, Value>, String> {
    require_object(
        required_node(object, field, context)?,
        &format!("{context} field '{field}'"),
    )
}

fn required_array<'a>(
    object: &'a Map<String, Value>,
    field: &str,
    context: &str,
) -> Result<&'a Vec<Value>, String> {
    let node = required_node(object, field, context)?;
    node.as_array()
        .ok_or_else(|| format!("{context} field '{field}' must be an array"))
}

fn required_text(
    object: &Map<String, Value>,
    field: &str,
    context: &str,
) -> Result<String, String> {
    let node = required_node(object, field, context)?;
    node.as_str()
        .map(str::to_string)
        .ok_or_else(|| format!("{context} field '{field}' must be a string"))
}

fn required_int(object: &Map<String, Value>, field: &str, context: &str) -> Result<i32, String> {
    let node = required_node(object, field, context)?;
    let invalid = || format!("{context} field '{field}' must be an integer");
    match node {
        Value::Number(number) if number.is_i64() || number.is_u64() => {
            let value = number.as_i64().ok_or_else(invalid)?;
            i32::try_from(value).map_err(|_| invalid())
        }
        _ => Err(invalid()),
    }
}

fn required_boolean(
    object: &Map<String, Value>,
    field: &str,
    context: &str,
) -> Result<bool, String> {
    let node = required_node(object, field, context)?;
    node.as_bool()
        .ok_or_else(|| format!("{context} field '{field}' must be a boolean"))
}

fn required_finite_float(
    object: &Map<String, Value>,
    field: &str,
    context: &str,
) -> Result<f32, String> {
    let node = required_node(object, field, context)?;
    finite_float(node, &format!("{context} field '{field}'"))
}

fn finite_float(node: &Value, context: &str) -> Result<f32, String> {
    match node {
        Value::Number(number) => {
            let value = number.as_f64().map_or(f32::NAN, |value| value as f32);
            if !value.is_finite() {
                return Err(format!("{context} must be finite, got {number}"));
            }
            Ok(value)
        }
        Value::String(text) if NON_FINITE_TEXT.contains(&text.as_str()) => {
            Err(format!("{context} must be finite, got '{text}'"))
        }
        _ => Err(format!("{context} must be a number")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn clip_table() -> Vec<(&'static str, f32)> {
        vec![("idle", 2.0), ("wave", 1.0), ("jump", 0.5), ("spin", 0.75)]
    }

    fn locomotion_json() -> &'static str {
        include_str!(
            "../../../../animation-format/src/test/resources/fixtures/locomotion.state-machine.json"
        )
    }

    fn fixture_json(idle_clip: &str, wave_clip: &str) -> String {
        format!(
            r#"{{
              "schemaVersion": 1,
              "name": "locomotion",
              "units": {{ "length": "metres", "time": "seconds", "angle": "radians" }},
              "initialState": "idle",
              "parameters": [
                {{ "name": "speed", "type": "FLOAT", "defaultValue": 0.0 }},
                {{ "name": "grounded", "type": "BOOL", "defaultValue": true }},
                {{ "name": "mode", "type": "STRING", "defaultValue": "idle" }}
              ],
              "states": [
                {{ "name": "idle", "clip": "{idle_clip}", "loop": true, "speed": 1.5, "startTimeSeconds": 0.25 }},
                {{ "name": "wave", "clip": "{wave_clip}", "loop": false, "speed": 0.5, "startTimeSeconds": 0.0 }}
              ],
              "transitions": [
                {{
                  "from": "idle", "to": "wave",
                  "conditions": [
                    {{ "type": "NUMERIC", "parameter": "speed", "comparison": "GREATER", "value": 0.5 }},
                    {{ "type": "BOOL", "parameter": "grounded", "value": true }}
                  ],
                  "durationSeconds": 0.25, "priority": 2
                }},
                {{
                  "from": "wave", "to": "idle",
                  "conditions": [
                    {{ "type": "STRING", "parameter": "mode", "value": "idle" }},
                    {{ "type": "NUMERIC", "parameter": "speed", "comparison": "LESS_OR_EQUAL", "value": 0.1 }}
                  ],
                  "durationSeconds": 0.0, "priority": 0
                }}
              ]
            }}"#
        )
    }

    #[test]
    fn parses_kotlin_fixture_schema_and_ignores_unknown_fields() {
        let json = locomotion_json().replace(
            "\"initialState\" : \"idle\",",
            "\"initialState\" : \"idle\", \"futureField\": {\"ignored\": true},",
        );
        let document = StateMachineDocument::parse_json(&json).expect("fixture parses");
        assert_eq!(document.schema_version, 1);
        assert_eq!(document.name, "locomotion");
        assert_eq!(document.units, AnimationUnits::canonical());
        assert_eq!(document.initial_state, "idle");
        assert_eq!(document.parameters.len(), 3);
        assert_eq!(document.states.len(), 2);
        assert_eq!(document.transitions.len(), 2);
        assert_eq!(document.states[0].speed, 1.5);
        assert_eq!(document.states[0].start_time_seconds, 0.25);
        assert!(!document.states[1].looping);
        assert_eq!(document.transitions[0].priority, 2);
        assert_eq!(document.transitions[1].duration_seconds, 0.0);
        assert_eq!(
            document.transitions[0].conditions[0].comparison,
            Some(NumericComparison::Greater)
        );
        assert_eq!(
            document.transitions[1].conditions[1].comparison,
            Some(NumericComparison::LessOrEqual)
        );
        assert!(document.transitions[0].conditions[1].comparison.is_none());
    }

    #[test]
    fn rejects_malformed_documents_and_schema_violations() {
        assert_eq!(
            StateMachineDocument::parse_json("  \n ").unwrap_err(),
            "Animation state machine JSON is empty"
        );
        assert!(StateMachineDocument::parse_json("{")
            .unwrap_err()
            .starts_with("Animation state machine JSON is invalid: "));
        assert_eq!(
            StateMachineDocument::parse_json("[]").unwrap_err(),
            "Animation state machine JSON root must be an object"
        );
        let mut json: Value = serde_json::from_str(&fixture_json("idle", "wave")).unwrap();
        json["schemaVersion"] = Value::from(2);
        assert!(StateMachineDocument::parse_json(&json.to_string())
            .unwrap_err()
            .contains("Unsupported animation schema version 2 (supported: 1)"));
        json["schemaVersion"] = Value::from(1);
        json["units"]["length"] = Value::from("centimetres");
        assert!(StateMachineDocument::parse_json(&json.to_string())
            .unwrap_err()
            .contains("declares unsupported units: length='centimetres'"));
        json["units"]["length"] = Value::from("metres");
        json["parameters"][0]["defaultValue"] = Value::from("NaN");
        assert_eq!(
            StateMachineDocument::parse_json(&json.to_string()).unwrap_err(),
            "Animation state machine parameter[0] field 'defaultValue' must be finite, got 'NaN'"
        );
        json["parameters"][0]["defaultValue"] = Value::from(0.0);
        json["parameters"][0]["name"] = Value::from(7);
        assert_eq!(
            StateMachineDocument::parse_json(&json.to_string()).unwrap_err(),
            "Animation state machine parameter[0] field 'name' must be a string"
        );
        json["parameters"][0]["name"] = Value::from("speed");
        json["parameters"][0]["type"] = Value::from("INT");
        assert_eq!(
            StateMachineDocument::parse_json(&json.to_string()).unwrap_err(),
            "Animation state machine parameter[0] type has unsupported parameter type 'INT' (supported: FLOAT, BOOL, STRING)"
        );
        json["parameters"][0]["type"] = Value::from("FLOAT");
        json["transitions"][0]["conditions"][1]["comparison"] = Value::from("EQUALS");
        assert_eq!(
            StateMachineDocument::parse_json(&json.to_string()).unwrap_err(),
            "Animation state machine transition[0].conditions[1] of type BOOL must not declare field 'comparison'"
        );
        json["transitions"][0]["conditions"][1]
            .as_object_mut()
            .unwrap()
            .remove("comparison");
        json["transitions"][0]["durationSeconds"] = Value::from("Infinity");
        assert_eq!(
            StateMachineDocument::parse_json(&json.to_string()).unwrap_err(),
            "Animation state machine transition[0] field 'durationSeconds' must be finite, got 'Infinity'"
        );
        json["transitions"][0]["durationSeconds"] = Value::from(0.25);
        json["transitions"][0]["priority"] = Value::from(1.5);
        assert_eq!(
            StateMachineDocument::parse_json(&json.to_string()).unwrap_err(),
            "Animation state machine transition[0] field 'priority' must be an integer"
        );
        json["transitions"][0]["priority"] = Value::from(2);
        json.as_object_mut().unwrap().remove("states");
        assert_eq!(
            StateMachineDocument::parse_json(&json.to_string()).unwrap_err(),
            "Animation state machine document is missing required field 'states'"
        );
    }

    #[test]
    fn rejects_invalid_core_graph_and_clip_references() {
        let clips = clip_table();
        let document = StateMachineDocument::parse_json(&fixture_json("idle", "missing")).unwrap();
        assert_eq!(
            document.to_state_machine(&clips).unwrap_err(),
            "Animation state 'wave' references unknown clip 'missing'"
        );
        let mut document = StateMachineDocument::parse_json(&fixture_json("idle", "wave")).unwrap();
        document.initial_state = "missing".to_string();
        assert_eq!(
            document.to_state_machine(&clips).unwrap_err(),
            "Animation state machine initial state 'missing' does not exist"
        );
        let mut document = StateMachineDocument::parse_json(&fixture_json("idle", "wave")).unwrap();
        document.states[1].name = "idle".to_string();
        assert_eq!(
            document.to_state_machine(&clips).unwrap_err(),
            "Duplicate animation state name 'idle'"
        );
        let mut document = StateMachineDocument::parse_json(&fixture_json("idle", "wave")).unwrap();
        document.transitions[0].to = "idle".to_string();
        assert_eq!(
            document.to_state_machine(&clips).unwrap_err(),
            "Animation transition must connect two different states, got 'idle' -> 'idle'"
        );
        let mut document = StateMachineDocument::parse_json(&fixture_json("idle", "wave")).unwrap();
        document.transitions[0].to = "missing".to_string();
        assert_eq!(
            document.to_state_machine(&clips).unwrap_err(),
            "Animation transition target state 'missing' does not exist"
        );
        let mut document = StateMachineDocument::parse_json(&fixture_json("idle", "wave")).unwrap();
        document.states[0].speed = -1.0;
        assert_eq!(
            document.to_state_machine(&clips).unwrap_err(),
            "Animation state 'idle' speed must be finite and >= 0, got -1"
        );
        let mut document = StateMachineDocument::parse_json(&fixture_json("idle", "wave")).unwrap();
        document.transitions[0].duration_seconds = -0.1;
        assert!(document
            .to_state_machine(&clips)
            .unwrap_err()
            .contains("duration must be finite and >= 0"));
        let mut document = StateMachineDocument::parse_json(&fixture_json("idle", "wave")).unwrap();
        document.parameters.push(document.parameters[0].clone());
        assert_eq!(
            document.to_state_machine(&clips).unwrap_err(),
            "Duplicate animation parameter name 'speed'"
        );
        let mut document = StateMachineDocument::parse_json(&fixture_json("idle", "wave")).unwrap();
        document.parameters[0].default = ParameterValue::Bool(true);
        assert_eq!(
            document.to_state_machine(&clips).unwrap_err(),
            "Animation parameter 'speed' default value must be a number"
        );
    }

    #[test]
    fn parameter_set_tracks_types_and_rejects_mismatches() {
        let declarations = vec![
            ParameterDeclaration {
                name: "speed".to_string(),
                parameter_type: ParameterType::Float,
                default: ParameterValue::Float(1.5),
            },
            ParameterDeclaration {
                name: "grounded".to_string(),
                parameter_type: ParameterType::Bool,
                default: ParameterValue::Bool(true),
            },
            ParameterDeclaration {
                name: "mode".to_string(),
                parameter_type: ParameterType::String,
                default: ParameterValue::String("idle".to_string()),
            },
        ];
        let mut parameters = ParameterSet::new(declarations.clone()).unwrap();
        assert_eq!(parameters.names(), vec!["speed", "grounded", "mode"]);
        assert_eq!(parameters.type_of("speed"), Some(ParameterType::Float));
        assert_eq!(parameters.get_float("speed").unwrap(), 1.5);
        assert!(parameters.get_bool("speed").is_err());
        assert_eq!(
            parameters.set_bool("speed", true).unwrap_err(),
            "Animation parameter 'speed' is declared FLOAT and cannot be set from a BOOL value"
        );
        assert_eq!(
            parameters.set_float("missing", 1.0).unwrap_err(),
            "Animation parameter set has no parameter named 'missing'"
        );
        assert_eq!(
            parameters.set_float("speed", f32::NAN).unwrap_err(),
            "Float animation parameter value must be finite, got NaN"
        );
        parameters.set_float("speed", 2.0).unwrap();
        parameters.set_bool("grounded", false).unwrap();
        parameters.set_string("mode", "wave").unwrap();
        parameters.reset();
        assert_eq!(parameters.get_float("speed").unwrap(), 1.5);
        assert!(parameters.get_bool("grounded").unwrap());
        assert_eq!(parameters.get_string("mode").unwrap(), "idle");
        assert_eq!(
            ParameterSet::new(vec![declarations[0].clone(), declarations[0].clone()]).unwrap_err(),
            "Duplicate animation parameter name 'speed'"
        );
    }

    #[test]
    fn evaluates_locomotion_fixture_crossfade_and_instant_transition() {
        let clips = clip_table();
        let mut machine = StateMachineDocument::parse_json(&fixture_json("idle", "wave"))
            .unwrap()
            .to_state_machine(&clips)
            .unwrap();
        assert_eq!(machine.name(), "locomotion");
        assert_eq!(machine.initial_state(), "idle");
        assert_eq!(machine.current_state().name, "idle");
        assert_eq!(machine.current_state().clip_index, 0);
        assert!((machine.current_time_seconds() - 0.25).abs() < 1e-6);
        assert!(!machine.is_transitioning());
        assert_eq!(machine.crossfade_weight(), 0.0);

        // Default speed 0.0 does not satisfy GREATER 0.5.
        machine.update(0.2).unwrap();
        assert!((machine.current_time_seconds() - 0.55).abs() < 1e-6);

        // Parameter change is observed on update(0.0); transition starts a fade.
        machine.set_parameter_float("speed", 1.0).unwrap();
        machine.update(0.0).unwrap();
        assert!(machine.is_transitioning());
        assert_eq!(machine.current_state().name, "idle");
        assert_eq!(machine.next_state().unwrap().name, "wave");
        assert_eq!(machine.crossfade_weight(), 0.0);
        assert!((machine.current_time_seconds() - 0.55).abs() < 1e-6);
        assert_eq!(machine.next_time_seconds(), Some(0.0));
        let sample = machine.sample();
        assert_eq!(sample.clip, Some(0));
        assert_eq!(sample.next_clip, Some(1));
        assert!((sample.weight - 1.0).abs() < 1e-6);
        assert!((sample.next_weight).abs() < 1e-6);

        // Both clips advance during the crossfade.
        machine.update(0.1).unwrap();
        assert!((machine.current_time_seconds() - 0.70).abs() < 1e-6);
        assert!((machine.next_time_seconds().unwrap() - 0.05).abs() < 1e-6);
        assert!((machine.crossfade_weight() - 0.4).abs() < 1e-6);
        let sample = machine.sample();
        assert!((sample.weight - 0.6).abs() < 1e-6);
        assert!((sample.next_weight - 0.4).abs() < 1e-6);
        assert!((sample.next_time - 0.05).abs() < 1e-6);

        // Crossfade ignores other transitions and promotes after the duration.
        machine.set_parameter_string("mode", "idle").unwrap();
        machine.set_parameter_float("speed", 0.0).unwrap();
        machine.update(0.15).unwrap();
        assert!(!machine.is_transitioning());
        assert!(machine.next_state().is_none());
        assert_eq!(machine.current_state().name, "wave");
        assert!((machine.current_time_seconds() - 0.125).abs() < 1e-6);
        assert!((machine.crossfade_weight()).abs() < 1e-6);

        // Non-looping wave clamps at the clip duration (1.0s at 0.5x). Keep
        // the return condition false so the state stays on wave.
        machine.set_parameter_string("mode", "wave").unwrap();
        machine.update(10.0).unwrap();
        assert_eq!(machine.current_time_seconds(), 1.0);

        // wave -> idle is instant: applies this update's delta to idle only.
        machine.set_parameter_string("mode", "idle").unwrap();
        machine.set_parameter_float("speed", 0.0).unwrap();
        machine.update(0.1).unwrap();
        assert!(!machine.is_transitioning());
        assert_eq!(machine.current_state().name, "idle");
        // idle restarts at 0.25 and advances 0.1 * 1.5.
        assert!((machine.current_time_seconds() - 0.40).abs() < 1e-6);
        assert_eq!(machine.current_state().clip_index, 0);
    }

    #[test]
    fn selects_highest_priority_then_earliest_transition() {
        let json = r#"{
          "schemaVersion": 1, "name": "priority",
          "units": {"length":"metres","time":"seconds","angle":"radians"},
          "initialState": "a",
          "parameters": [{"name":"go","type":"BOOL","defaultValue": true}],
          "states": [
            {"name":"a","clip":"wave","loop":true,"speed":1.0,"startTimeSeconds":0.0},
            {"name":"b","clip":"jump","loop":true,"speed":1.0,"startTimeSeconds":0.0},
            {"name":"c","clip":"spin","loop":true,"speed":1.0,"startTimeSeconds":0.0}
          ],
          "transitions": [
            {"from":"a","to":"c","conditions":[],"durationSeconds":0.0,"priority":1},
            {"from":"a","to":"b","conditions":[],"durationSeconds":0.0,"priority":3},
            {"from":"a","to":"c","conditions":[{"type":"BOOL","parameter":"go","value":true}],"durationSeconds":0.0,"priority":3}
          ]
        }"#;
        let mut machine = StateMachineDocument::parse_json(json)
            .unwrap()
            .to_state_machine(&clip_table())
            .unwrap();
        machine.update(0.0).unwrap();
        assert_eq!(machine.current_state().name, "b");
        assert_eq!(machine.current_state().clip_index, 2);
    }

    #[test]
    fn missing_or_mistyped_parameters_make_conditions_false_and_reset_preserves_values() {
        let mistyped = r#"{
          "schemaVersion": 1, "name": "conditions",
          "units": {"length":"metres","time":"seconds","angle":"radians"},
          "initialState": "a",
          "parameters": [
            {"name":"flag","type":"BOOL","defaultValue": false},
            {"name":"label","type":"STRING","defaultValue": "a"}
          ],
          "states": [
            {"name":"a","clip":"wave","loop":true,"speed":1.0,"startTimeSeconds":0.0},
            {"name":"b","clip":"jump","loop":true,"speed":1.0,"startTimeSeconds":0.0}
          ],
          "transitions": [
            {"from":"a","to":"b","conditions":[
              {"type":"NUMERIC","parameter":"flag","comparison":"EQUALS","value":2.0},
              {"type":"BOOL","parameter":"label","value":false},
              {"type":"STRING","parameter":"missing","value":"a"}
            ],"durationSeconds":0.0,"priority":0}
          ]
        }"#;
        let mut machine = StateMachineDocument::parse_json(mistyped)
            .unwrap()
            .to_state_machine(&clip_table())
            .unwrap();
        machine.update(0.0).unwrap();
        assert_eq!(machine.current_state().name, "a");

        let typed = r#"{
          "schemaVersion": 1, "name": "conditions",
          "units": {"length":"metres","time":"seconds","angle":"radians"},
          "initialState": "a",
          "parameters": [
            {"name":"number","type":"FLOAT","defaultValue": 2.0},
            {"name":"flag","type":"BOOL","defaultValue": false},
            {"name":"label","type":"STRING","defaultValue": "a"}
          ],
          "states": [
            {"name":"a","clip":"wave","loop":true,"speed":1.0,"startTimeSeconds":0.0},
            {"name":"b","clip":"jump","loop":true,"speed":1.0,"startTimeSeconds":0.0}
          ],
          "transitions": [
            {"from":"a","to":"b","conditions":[
              {"type":"NUMERIC","parameter":"number","comparison":"NOT_EQUALS","value":3.0},
              {"type":"BOOL","parameter":"flag","value":false},
              {"type":"STRING","parameter":"label","value":"a"}
            ],"durationSeconds":0.0,"priority":0}
          ]
        }"#;
        let mut machine = StateMachineDocument::parse_json(typed)
            .unwrap()
            .to_state_machine(&clip_table())
            .unwrap();
        machine.set_parameter_float("number", 5.0).unwrap();
        machine.set_parameter_bool("flag", true).unwrap();
        machine.set_parameter_string("label", "b").unwrap();
        machine.update(0.0).unwrap();
        assert_eq!(machine.current_state().name, "a");
        machine.set_parameter_float("number", 2.0).unwrap();
        machine.set_parameter_bool("flag", false).unwrap();
        machine.set_parameter_string("label", "a").unwrap();
        machine.update(0.0).unwrap();
        assert_eq!(machine.current_state().name, "b");
        machine.update(0.25).unwrap();
        assert!((machine.current_time_seconds() - 0.25).abs() < 1e-6);
        machine.reset();
        assert_eq!(machine.current_state().name, "a");
        assert!(!machine.is_transitioning());
        assert_eq!(machine.current_time_seconds(), 0.0);
        assert_eq!(machine.parameters().get_float("number").unwrap(), 2.0);
        assert!(!machine.parameters().get_bool("flag").unwrap());
        assert_eq!(machine.parameters().get_string("label").unwrap(), "a");
        assert_eq!(
            machine.update(-0.1).unwrap_err(),
            "Animation state machine delta must be finite and >= 0, got -0.1"
        );
        assert_eq!(
            machine.update(f32::NAN).unwrap_err(),
            "Animation state machine delta must be finite and >= 0, got NaN"
        );
    }

    #[test]
    fn reset_keeps_non_default_parameter_values() {
        let mut machine = StateMachineDocument::parse_json(&fixture_json("idle", "wave"))
            .unwrap()
            .to_state_machine(&clip_table())
            .unwrap();
        machine.set_parameter_float("speed", 3.0).unwrap();
        machine.update(0.0).unwrap();
        assert!(machine.is_transitioning());
        machine.reset();
        assert!(!machine.is_transitioning());
        assert_eq!(machine.current_state().name, "idle");
        assert_eq!(machine.parameters().get_float("speed").unwrap(), 3.0);
    }
}
