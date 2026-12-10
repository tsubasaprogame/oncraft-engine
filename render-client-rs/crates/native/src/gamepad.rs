//! Gamepad adapter for the native input map.
//!
//! ## Scope
//!
//! This module owns two things:
//!
//! 1. A **pure** canonical snapshot ([`GamepadSnapshot`]) plus the mapping from
//!    Input Map device names (`gamepadButton`, `gamepadAxis`, `gamepadStick`)
//!    onto canonical controls. Everything here is deterministic and testable
//!    without a device.
//! 2. An optional [`GamepadAdapter`] that polls `gilrs` once per frame and
//!    converts the first connected gamepad into that snapshot.
//!
//! The resolver in [`crate::input_map`] consumes snapshots; it never talks to
//! `gilrs` and never simulates anything.
//!
//! ## Canonical names
//!
//! | Input Map device | Name | Canonical control |
//! |---|---|---|
//! | `gamepadButton` | `South`, `East`, `West`, `North` | face buttons |
//! | `gamepadButton` | `LeftBumper`, `RightBumper` | shoulder buttons |
//! | `gamepadButton` | `Back`, `Start` | select/start |
//! | `gamepadButton` | `LeftStick`, `RightStick` | stick clicks |
//! | `gamepadButton` | `DPadUp`, `DPadDown`, `DPadLeft`, `DPadRight` | D-pad |
//! | `gamepadAxis` | `LeftTrigger`, `RightTrigger` | analog triggers |
//! | `gamepadAxis` | `LeftX`, `LeftY`, `RightX`, `RightY` | raw stick axes |
//! | `gamepadStick` | `Left`/`Right` + `axis` `X`/`Y` | stick axes |
//!
//! ## gilrs mapping
//!
//! `gilrs` exposes a unified Xbox-style layout. The native adapter maps:
//!
//! - `South/East/North/West` → `South/East/North/West`
//! - `LeftTrigger` (LB) → `LeftBumper`, `RightTrigger` (RB) → `RightBumper`
//! - `Select` → `Back`, `Start` → `Start`
//! - `LeftThumb` → `LeftStick`, `RightThumb` → `RightStick`
//! - `DPadUp/Down/Left/Right` → `DPadUp/Down/Left/Right`
//! - `LeftStickX/Y` → `LeftX/LeftY`, `RightStickX/Y` → `RightX/RightY`
//! - `LeftZ` → `LeftTrigger`, `RightZ` → `RightTrigger`
//!
//! `LeftTrigger2`/`RightTrigger2` (digital trigger buttons) and `C`, `Z`,
//! `Mode` stay unmapped. gilrs normalizes stick Y so up is negative on the
//! supported backends; the shared map already uses `invert: true` for forward
//! movement, so `LeftY` keeps that convention.
//!
//! ## Limitations
//!
//! - One gamepad: the first connected device in gilrs order. Multiple pads are
//!   not merged and device names are OS-dependent.
//! - No rumble/force feedback and no gamepad rebinding capture yet.
//! - If gilrs cannot start, the adapter logs once and the client stays
//!   keyboard-only.

use std::collections::{BTreeMap, BTreeSet};

use gilrs::{Axis as GilrsAxis, Button as GilrsButton, Gilrs};

/// Canonical digital gamepad buttons.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum GamepadButton {
    South,
    East,
    West,
    North,
    LeftBumper,
    RightBumper,
    Back,
    Start,
    LeftStick,
    RightStick,
    DPadUp,
    DPadDown,
    DPadLeft,
    DPadRight,
}

impl GamepadButton {
    /// Stable order used for diagnostics and snapshot summaries.
    pub const ALL: [GamepadButton; 14] = [
        Self::South,
        Self::East,
        Self::West,
        Self::North,
        Self::LeftBumper,
        Self::RightBumper,
        Self::Back,
        Self::Start,
        Self::LeftStick,
        Self::RightStick,
        Self::DPadUp,
        Self::DPadDown,
        Self::DPadLeft,
        Self::DPadRight,
    ];

    /// Canonical Input Map name.
    pub fn name(self) -> &'static str {
        match self {
            Self::South => "South",
            Self::East => "East",
            Self::West => "West",
            Self::North => "North",
            Self::LeftBumper => "LeftBumper",
            Self::RightBumper => "RightBumper",
            Self::Back => "Back",
            Self::Start => "Start",
            Self::LeftStick => "LeftStick",
            Self::RightStick => "RightStick",
            Self::DPadUp => "DPadUp",
            Self::DPadDown => "DPadDown",
            Self::DPadLeft => "DPadLeft",
            Self::DPadRight => "DPadRight",
        }
    }

    /// Resolve an Input Map name. ASCII case is ignored and a few common
    /// spellings (`DpadUp`, `Up`, `LB`, `A`) are accepted for hand-edited
    /// files; serialization still uses [`Self::name`].
    pub fn from_name(raw: &str) -> Option<Self> {
        let name = raw.trim();
        let lower = name.to_ascii_lowercase();
        match lower.as_str() {
            "south" | "a" => Some(Self::South),
            "east" | "b" => Some(Self::East),
            "west" | "x" => Some(Self::West),
            "north" | "y" => Some(Self::North),
            "leftbumper" | "lb" | "l1" => Some(Self::LeftBumper),
            "rightbumper" | "rb" | "r1" => Some(Self::RightBumper),
            "back" | "select" | "view" => Some(Self::Back),
            "start" | "menu" => Some(Self::Start),
            "leftstick" | "l3" | "leftthumb" => Some(Self::LeftStick),
            "rightstick" | "r3" | "rightthumb" => Some(Self::RightStick),
            "dpadup" | "dpup" | "up" => Some(Self::DPadUp),
            "dpaddown" | "dpdown" | "down" => Some(Self::DPadDown),
            "dpadleft" | "dpleft" | "left" => Some(Self::DPadLeft),
            "dpadright" | "dpright" | "right" => Some(Self::DPadRight),
            _ => Self::ALL
                .iter()
                .copied()
                .find(|button| button.name().eq_ignore_ascii_case(name)),
        }
    }
}

/// Canonical analog gamepad axes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum GamepadAxis {
    LeftX,
    LeftY,
    RightX,
    RightY,
    LeftTrigger,
    RightTrigger,
}

impl GamepadAxis {
    /// Stable order used for diagnostics and snapshot summaries.
    pub const ALL: [GamepadAxis; 6] = [
        Self::LeftX,
        Self::LeftY,
        Self::RightX,
        Self::RightY,
        Self::LeftTrigger,
        Self::RightTrigger,
    ];

    /// Canonical Input Map name.
    pub fn name(self) -> &'static str {
        match self {
            Self::LeftX => "LeftX",
            Self::LeftY => "LeftY",
            Self::RightX => "RightX",
            Self::RightY => "RightY",
            Self::LeftTrigger => "LeftTrigger",
            Self::RightTrigger => "RightTrigger",
        }
    }

    /// Resolve an Input Map axis name (`gamepadAxis`).
    pub fn from_name(raw: &str) -> Option<Self> {
        let name = raw.trim();
        let lower = name.to_ascii_lowercase();
        match lower.as_str() {
            "leftx" | "leftstickx" => Some(Self::LeftX),
            "lefty" | "leftsticky" => Some(Self::LeftY),
            "rightx" | "rightstickx" => Some(Self::RightX),
            "righty" | "rightsticky" => Some(Self::RightY),
            "lefttrigger" | "leftz" | "lt" | "l2" => Some(Self::LeftTrigger),
            "righttrigger" | "rightz" | "rt" | "r2" => Some(Self::RightTrigger),
            _ => Self::ALL
                .iter()
                .copied()
                .find(|axis| axis.name().eq_ignore_ascii_case(name)),
        }
    }
}

/// Resolve `gamepadStick` `name`/`stick` + `axis`.
pub fn stick_axis(stick: &str, axis: &str) -> Option<GamepadAxis> {
    let stick = stick.trim().to_ascii_lowercase();
    let axis = axis.trim().to_ascii_lowercase();
    match (stick.as_str(), axis.as_str()) {
        ("left", "x") => Some(GamepadAxis::LeftX),
        ("left", "y") => Some(GamepadAxis::LeftY),
        ("right", "x") => Some(GamepadAxis::RightX),
        ("right", "y") => Some(GamepadAxis::RightY),
        _ => None,
    }
}

/// Complete, immutable sample of every canonical control for one frame.
///
/// Missing buttons are released and missing axes are zero, so a snapshot is
/// always a full state, not a delta.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct GamepadSnapshot {
    buttons: BTreeSet<GamepadButton>,
    axes: BTreeMap<GamepadAxis, f32>,
}

impl GamepadSnapshot {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn with_button(mut self, button: GamepadButton) -> Self {
        self.set_button(button);
        self
    }

    pub fn with_axis(mut self, axis: GamepadAxis, value: f32) -> Self {
        self.set_axis(axis, value);
        self
    }

    pub fn set_button(&mut self, button: GamepadButton) {
        self.buttons.insert(button);
    }

    pub fn clear_button(&mut self, button: GamepadButton) {
        self.buttons.remove(&button);
    }

    pub fn is_button_down(&self, button: GamepadButton) -> bool {
        self.buttons.contains(&button)
    }

    pub fn set_axis(&mut self, axis: GamepadAxis, value: f32) {
        if value.is_finite() {
            self.axes.insert(axis, clamp_unit(value));
        }
    }

    pub fn axis(&self, axis: GamepadAxis) -> f32 {
        self.axes.get(&axis).copied().unwrap_or(0.0)
    }

    pub fn buttons(&self) -> impl Iterator<Item = GamepadButton> + '_ {
        self.buttons.iter().copied()
    }

    pub fn is_neutral(&self) -> bool {
        self.buttons.is_empty() && self.axes.values().all(|value| *value == 0.0)
    }

    /// Human-readable held/non-zero controls in stable order. Used by the
    /// debug inspector only.
    pub fn summary(&self) -> Vec<String> {
        let mut controls: Vec<String> = self
            .buttons
            .iter()
            .map(|button| button.name().to_string())
            .collect();
        controls.extend(
            self.axes
                .iter()
                .filter(|(_, value)| **value != 0.0)
                .map(|(axis, value)| format!("{}={value:+.2}", axis.name())),
        );
        controls
    }
}

/// Connection status plus the current complete snapshot.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct GamepadState {
    pub connected: bool,
    pub name: Option<String>,
    pub snapshot: GamepadSnapshot,
}

impl GamepadState {
    pub fn disconnected() -> Self {
        Self::default()
    }

    pub fn connected(name: impl Into<String>, snapshot: GamepadSnapshot) -> Self {
        Self {
            connected: true,
            name: Some(name.into()),
            snapshot,
        }
    }

    pub fn controls(&self) -> Vec<String> {
        self.snapshot.summary()
    }
}

/// Apply the documented [`ActionBinding`] axis semantics:
/// clamp, dead zone with rescale, invert, scale, clamp again.
pub(crate) fn axis_contribution(raw: f32, dead_zone: f32, invert: bool, scale: f32) -> f32 {
    let dead = apply_dead_zone(clamp_unit(raw), dead_zone);
    clamp_unit((if invert { -dead } else { dead }) * scale)
}

pub(crate) fn button_contribution(invert: bool, scale: f32) -> f32 {
    clamp_unit(if invert { -scale } else { scale })
}

fn apply_dead_zone(value: f32, dead_zone: f32) -> f32 {
    if dead_zone <= 0.0 {
        return clamp_unit(value);
    }
    let magnitude = value.abs();
    if magnitude <= dead_zone {
        return 0.0;
    }
    let rescaled = (magnitude - dead_zone) / (1.0 - dead_zone);
    clamp_unit(if value < 0.0 { -rescaled } else { rescaled })
}

fn clamp_unit(value: f32) -> f32 {
    if !value.is_finite() {
        return 0.0;
    }
    let clamped = value.clamp(-1.0, 1.0);
    if clamped == 0.0 {
        0.0
    } else {
        clamped
    }
}

fn gilrs_button(button: GamepadButton) -> Option<GilrsButton> {
    Some(match button {
        GamepadButton::South => GilrsButton::South,
        GamepadButton::East => GilrsButton::East,
        GamepadButton::West => GilrsButton::West,
        GamepadButton::North => GilrsButton::North,
        GamepadButton::LeftBumper => GilrsButton::LeftTrigger,
        GamepadButton::RightBumper => GilrsButton::RightTrigger,
        GamepadButton::Back => GilrsButton::Select,
        GamepadButton::Start => GilrsButton::Start,
        GamepadButton::LeftStick => GilrsButton::LeftThumb,
        GamepadButton::RightStick => GilrsButton::RightThumb,
        GamepadButton::DPadUp => GilrsButton::DPadUp,
        GamepadButton::DPadDown => GilrsButton::DPadDown,
        GamepadButton::DPadLeft => GilrsButton::DPadLeft,
        GamepadButton::DPadRight => GilrsButton::DPadRight,
    })
}

fn gilrs_axis(axis: GamepadAxis) -> GilrsAxis {
    match axis {
        GamepadAxis::LeftX => GilrsAxis::LeftStickX,
        GamepadAxis::LeftY => GilrsAxis::LeftStickY,
        GamepadAxis::RightX => GilrsAxis::RightStickX,
        GamepadAxis::RightY => GilrsAxis::RightStickY,
        GamepadAxis::LeftTrigger => GilrsAxis::LeftZ,
        GamepadAxis::RightTrigger => GilrsAxis::RightZ,
    }
}

/// Optional live adapter. Construction never fails the client: without a
/// backend it stays disabled and [`Self::poll`] returns a disconnected neutral
/// state, so keyboard input keeps working.
pub struct GamepadAdapter {
    gilrs: Option<Gilrs>,
    state: GamepadState,
    logged_no_device: bool,
}

impl GamepadAdapter {
    pub fn new() -> Self {
        match Gilrs::new() {
            Ok(gilrs) => Self {
                gilrs: Some(gilrs),
                state: GamepadState::disconnected(),
                logged_no_device: false,
            },
            Err(error) => {
                eprintln!("gamepad: backend unavailable ({error}); keyboard-only");
                Self {
                    gilrs: None,
                    state: GamepadState::disconnected(),
                    logged_no_device: true,
                }
            }
        }
    }

    pub fn is_available(&self) -> bool {
        self.gilrs.is_some()
    }

    pub fn state(&self) -> &GamepadState {
        &self.state
    }

    /// Non-blocking per-frame poll. Drains pending gilrs events, reads the
    /// first connected gamepad and returns a complete snapshot.
    pub fn poll(&mut self) -> GamepadState {
        let Some(gilrs) = self.gilrs.as_mut() else {
            return self.state.clone();
        };
        while gilrs.next_event().is_some() {}

        let next = match gilrs.gamepads().next() {
            Some((_, gamepad)) => {
                let mut snapshot = GamepadSnapshot::new();
                for button in GamepadButton::ALL {
                    if let Some(gilrs_button) = gilrs_button(button) {
                        if gamepad.is_pressed(gilrs_button) {
                            snapshot.set_button(button);
                        }
                    }
                }
                for axis in GamepadAxis::ALL {
                    snapshot.set_axis(axis, gamepad.value(gilrs_axis(axis)));
                }
                GamepadState::connected(gamepad.name(), snapshot)
            }
            None => {
                if !self.logged_no_device {
                    eprintln!("gamepad: no device connected; keyboard-only until one appears");
                    self.logged_no_device = true;
                }
                GamepadState::disconnected()
            }
        };

        if next.connected && !self.state.connected {
            if let Some(name) = &next.name {
                eprintln!("gamepad: connected: {name}");
            }
        } else if !next.connected && self.state.connected {
            eprintln!("gamepad: disconnected; keyboard-only");
        }
        self.state = next.clone();
        next
    }
}

impl Default for GamepadAdapter {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn close(actual: f32, expected: f32) {
        assert!(
            (actual - expected).abs() < 1e-6,
            "expected {expected}, got {actual}"
        );
    }

    #[test]
    fn canonical_names_round_trip_and_accept_aliases() {
        for button in GamepadButton::ALL {
            assert_eq!(Some(button), GamepadButton::from_name(button.name()));
        }
        for axis in GamepadAxis::ALL {
            assert_eq!(Some(axis), GamepadAxis::from_name(axis.name()));
        }
        assert_eq!(
            Some(GamepadButton::DPadUp),
            GamepadButton::from_name("DpadUp")
        );
        assert_eq!(Some(GamepadButton::South), GamepadButton::from_name("  a "));
        assert_eq!(Some(GamepadAxis::LeftTrigger), GamepadAxis::from_name("LT"));
        assert_eq!(None, GamepadButton::from_name("not-a-button"));
        assert_eq!(None, GamepadAxis::from_name("LeftW"));
        assert_eq!(Some(GamepadAxis::LeftY), stick_axis("Left", "Y"));
        assert_eq!(Some(GamepadAxis::RightX), stick_axis("right", "x"));
        assert_eq!(None, stick_axis("Left", "Z"));
    }

    #[test]
    fn snapshot_is_a_complete_neutral_state() {
        let snapshot = GamepadSnapshot::new();
        assert!(snapshot.is_neutral());
        assert_eq!(0.0, snapshot.axis(GamepadAxis::LeftX));
        assert!(snapshot.summary().is_empty());

        let snapshot = GamepadSnapshot::new()
            .with_button(GamepadButton::South)
            .with_axis(GamepadAxis::LeftX, 2.0)
            .with_axis(GamepadAxis::LeftY, f32::NAN);
        assert!(!snapshot.is_neutral());
        assert!(snapshot.is_button_down(GamepadButton::South));
        assert_eq!(1.0, snapshot.axis(GamepadAxis::LeftX));
        assert_eq!(0.0, snapshot.axis(GamepadAxis::LeftY));
        assert_eq!(
            vec!["South".to_string(), "LeftX=+1.00".to_string()],
            snapshot.summary()
        );
    }

    #[test]
    fn dead_zone_rescales_and_inverts_before_scale() {
        close(axis_contribution(0.0, 0.2, false, 1.0), 0.0);
        close(axis_contribution(0.2, 0.2, false, 1.0), 0.0);
        close(axis_contribution(0.6, 0.2, false, 1.0), 0.5);
        close(axis_contribution(-0.6, 0.2, false, 1.0), -0.5);
        close(axis_contribution(-0.6, 0.2, true, 1.0), 0.5);
        close(axis_contribution(0.6, 0.2, false, 0.5), 0.25);
        close(axis_contribution(0.6, 0.2, false, 4.0), 1.0);
        close(axis_contribution(f32::NAN, 0.2, false, 1.0), 0.0);
    }

    #[test]
    fn button_contribution_ignores_dead_zone_and_clamps() {
        close(button_contribution(false, 1.0), 1.0);
        close(button_contribution(true, 1.0), -1.0);
        close(button_contribution(false, 3.0), 1.0);
    }
}
