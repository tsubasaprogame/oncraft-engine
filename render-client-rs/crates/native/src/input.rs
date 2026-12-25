//! Раскладка окна: клавиши и мышь превращаются в [`Action`].
//!
//! ## Границы
//!
//! Здесь нет ни `winit`, ни GPU: [`Key`] и [`PointerButton`] — собственные
//! типы, поэтому раскладку и hit-testing можно проверить обычными тестами.
//! Оконный слой (`window`) только переводит события winit в эти типы.
//!
//! Раскладка повторяет `:render-lwjgl`: `Space` — ход, `A` — взять все
//! орудия, `X` — снять цели, цифры — оружие/реплики/объекты, `L` — посадка,
//! `T` — взлёт, `J` — диалог в ангаре, `Tab`/`←`/`→` — активности,
//! `Esc` — закрыть/выйти. Мышь: ЛКМ — выбрать цель или назначить оружие,
//! ПКМ — автопилот в точку под курсором, колесо — масштаб.
//!
//! ## Почему назначение оружия отложено
//!
//! Если боя ещё нет, клик по врагу должен сначала отправить `START_COMBAT`,
//! а `SET_WEAPON_TARGET` — только когда следующий снапшот принесёт бой.
//! `command_for` сверяет действие с последним снапшотом, поэтому отправить
//! обе команды сразу нельзя: вторая не пройдёт проверку по устаревшему
//! состоянию. Очередь намерения живёт в [`InputState`] и разбирается в
//! [`pending_assignments`] на следующем кадре.

use std::collections::BTreeSet;

use oncraft_client_core::{
    context_options, Action, CameraView, ContextCommand, ContextOption, ContextTarget,
    PresentationModel, Screen, SnapshotState, SHIP_WORLD_Y,
};
use oncraft_protocol::{RenderBodyKind, RenderCommand, RenderCommandKind, RenderWorldPhase};

/// Радиус попадания по кораблю в пикселях.
pub const PICK_RADIUS_PX: f32 = 24.0;

/// Клавиша, независимая от оконной библиотеки.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Key {
    Space,
    A,
    C,
    X,
    L,
    T,
    J,
    Escape,
    Enter,
    M,
    Tab,
    Up,
    Down,
    Left,
    Right,
    /// Race throttle up.
    W,
    /// Race throttle down / reverse.
    S,
    /// Race steer right.
    D,
    /// Race reset.
    R,
    /// FPS sprint / FPS reload / RPG spell and interact.
    Shift,
    Control,
    F,
    Q,
    E,
    /// Цифры 1..=9.
    Digit(u8),
}

/// Кнопка мыши.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PointerButton {
    Left,
    Right,
}

/// Continuous race-demo input sent to the Kotlin Jolt simulation.
///
/// `throttle` and `steer` are in `-1..1`; `brake` is in `0..1`. This is the
/// native-side intent, not authoritative physics: the bridge clamps and applies
/// it on its own fixed 60 Hz tick.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct RaceInput {
    pub throttle: f64,
    pub steer: f64,
    pub brake: f64,
    pub handbrake: bool,
}

/// Held-key state for race mode. R is an edge action handled by the window.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RaceKeyState {
    w: bool,
    s: bool,
    a: bool,
    d: bool,
    space: bool,
}

impl RaceKeyState {
    /// True for keys that race mode consumes and space gameplay must ignore.
    pub fn is_race_key(key: Key) -> bool {
        matches!(key, Key::W | Key::S | Key::A | Key::D | Key::Space | Key::R)
    }

    /// Update a held key. Returns true when [key] belongs to race mode.
    pub fn set_key(&mut self, key: Key, pressed: bool) -> bool {
        match key {
            Key::W => self.w = pressed,
            Key::S => self.s = pressed,
            Key::A => self.a = pressed,
            Key::D => self.d = pressed,
            Key::Space => self.space = pressed,
            Key::R => return true,
            _ => return false,
        }
        true
    }

    /// Current axis values. Opposite keys cancel out so the car never sees both.
    pub fn input(&self) -> RaceInput {
        RaceInput {
            throttle: axis(self.w, self.s),
            steer: axis(self.d, self.a),
            brake: 0.0,
            handbrake: self.space,
        }
    }
}

fn axis(positive: bool, negative: bool) -> f64 {
    match (positive, negative) {
        (true, false) => 1.0,
        (false, true) => -1.0,
        _ => 0.0,
    }
}

/// Build the additive `SET_VEHICLE_INPUT` command. Only an explicit reset sets
/// the `reset` flag; heartbeats must not teleport the car.
pub fn vehicle_input_command(
    command_id: impl Into<String>,
    input: &RaceInput,
    reset: bool,
) -> RenderCommand {
    let mut command = RenderCommand::new(command_id, RenderCommandKind::SetVehicleInput);
    command.throttle = Some(input.throttle);
    command.steer = Some(input.steer);
    command.brake = Some(input.brake);
    command.handbrake = Some(input.handbrake);
    if reset {
        command.reset = Some(true);
    }
    command
}

/// Continuous first-person input sent to the FPS demo.
///
/// `move_x`/`move_z` are in `-1..1`, look deltas are raw mouse counts. The
/// server owns sensitivity, clamping and the fixed-step simulation.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct FpsInput {
    pub move_x: f64,
    pub move_z: f64,
    pub jump: bool,
    pub sprint: bool,
    pub crouch: bool,
    pub fire: bool,
    pub reload: bool,
    pub look_yaw_delta: f64,
    pub look_pitch_delta: f64,
}

/// Held-key state for FPS mode. R is an edge action handled by the window.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct FpsKeyState {
    w: bool,
    s: bool,
    a: bool,
    d: bool,
    space: bool,
    shift: bool,
    ctrl: bool,
    fire: bool,
    reload: bool,
    reset: bool,
}

impl FpsKeyState {
    /// Update a held key. Returns true when [key] belongs to FPS mode.
    pub fn set_key(&mut self, key: Key, pressed: bool) -> bool {
        match key {
            Key::W => self.w = pressed,
            Key::S => self.s = pressed,
            Key::A => self.a = pressed,
            Key::D => self.d = pressed,
            Key::Space => self.space = pressed,
            Key::Shift => self.shift = pressed,
            Key::Control => self.ctrl = pressed,
            Key::F => self.reload = pressed,
            Key::R => {
                // Latch the one-shot reset on press, matching the input-map
                // resolver: a release before the next send must not cancel a
                // command that has not been acknowledged yet.
                if pressed {
                    self.reset = true;
                }
                return true;
            }
            _ => return false,
        }
        true
    }

    /// Update the mouse fire button. Returns true when the value changed.
    pub fn set_fire(&mut self, fire: bool) -> bool {
        if self.fire == fire {
            return false;
        }
        self.fire = fire;
        true
    }

    /// Forget every held key/button on focus loss. The latched reset edge is
    /// kept until it is consumed after a successful send.
    pub fn clear_held(&mut self) {
        self.w = false;
        self.s = false;
        self.a = false;
        self.d = false;
        self.space = false;
        self.shift = false;
        self.ctrl = false;
        self.fire = false;
        self.reload = false;
    }

    /// Whether a reset press is still waiting to be sent.
    pub fn reset_pending(&self) -> bool {
        self.reset
    }

    pub fn take_reset(&mut self) -> bool {
        let reset = self.reset;
        self.reset = false;
        reset
    }

    pub fn input(&self, look_yaw_delta: f64, look_pitch_delta: f64) -> FpsInput {
        FpsInput {
            move_x: axis(self.d, self.a),
            move_z: axis(self.w, self.s),
            jump: self.space,
            sprint: self.shift,
            crouch: self.ctrl,
            fire: self.fire,
            reload: self.reload,
            look_yaw_delta,
            look_pitch_delta,
        }
    }
}

/// Build the additive `SET_FPS_INPUT` command.
pub fn fps_input_command(
    command_id: impl Into<String>,
    input: &FpsInput,
    reset: bool,
) -> RenderCommand {
    let mut command = RenderCommand::new(command_id, RenderCommandKind::SetFpsInput);
    command.move_x = Some(input.move_x);
    command.move_z = Some(input.move_z);
    command.jump = Some(input.jump);
    command.sprint = Some(input.sprint);
    command.crouch = Some(input.crouch);
    command.fire = Some(input.fire);
    command.reload = Some(input.reload);
    command.look_yaw_delta = Some(input.look_yaw_delta);
    command.look_pitch_delta = Some(input.look_pitch_delta);
    if reset {
        command.reset = Some(true);
    }
    command
}

/// First-person RPG input sent to the RPG demo as `SET_RPG_INPUT`.
///
/// `move_x`/`move_z` are in `-1..1`, look deltas are raw mouse counts. Attack,
/// cast and interact are level booleans; the server owns edge latching and
/// cooldowns, while reset is a one-shot edge flag.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct RpgInput {
    pub move_x: f64,
    pub move_z: f64,
    pub jump: bool,
    pub sprint: bool,
    pub look_yaw_delta: f64,
    pub look_pitch_delta: f64,
    pub attack: bool,
    pub cast: bool,
    pub interact: bool,
}

/// Held-key state for RPG mode. R is an edge action handled by the window.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct RpgKeyState {
    w: bool,
    s: bool,
    a: bool,
    d: bool,
    space: bool,
    shift: bool,
    q: bool,
    e: bool,
    lmb: bool,
    rmb: bool,
    reset: bool,
}

impl RpgKeyState {
    /// Update a held key. Returns true when [key] belongs to RPG mode.
    pub fn set_key(&mut self, key: Key, pressed: bool) -> bool {
        match key {
            Key::W => self.w = pressed,
            Key::S => self.s = pressed,
            Key::A => self.a = pressed,
            Key::D => self.d = pressed,
            Key::Space => self.space = pressed,
            Key::Shift => self.shift = pressed,
            Key::Q => self.q = pressed,
            Key::E => self.e = pressed,
            Key::R => {
                self.reset = pressed;
                return true;
            }
            _ => return false,
        }
        true
    }

    /// Update a mouse button. Left attacks, right casts. Returns true when
    /// the button belongs to RPG mode.
    pub fn set_mouse(&mut self, button: PointerButton, pressed: bool) -> bool {
        match button {
            PointerButton::Left => self.lmb = pressed,
            PointerButton::Right => self.rmb = pressed,
        }
        true
    }

    pub fn take_reset(&mut self) -> bool {
        let reset = self.reset;
        self.reset = false;
        reset
    }

    pub fn input(&self, look_yaw_delta: f64, look_pitch_delta: f64) -> RpgInput {
        RpgInput {
            move_x: axis(self.d, self.a),
            move_z: axis(self.w, self.s),
            jump: self.space,
            sprint: self.shift,
            look_yaw_delta,
            look_pitch_delta,
            attack: self.lmb,
            cast: self.q || self.rmb,
            interact: self.e,
        }
    }
}

/// Build the additive `SET_RPG_INPUT` command.
pub fn rpg_input_command(
    command_id: impl Into<String>,
    input: &RpgInput,
    reset: bool,
) -> RenderCommand {
    let mut command = RenderCommand::new(command_id, RenderCommandKind::SetRpgInput);
    command.move_x = Some(input.move_x);
    command.move_z = Some(input.move_z);
    command.jump = Some(input.jump);
    command.sprint = Some(input.sprint);
    command.look_yaw_delta = Some(input.look_yaw_delta);
    command.look_pitch_delta = Some(input.look_pitch_delta);
    command.attack = Some(input.attack);
    command.cast = Some(input.cast);
    command.interact = Some(input.interact);
    if reset {
        command.reset = Some(true);
    }
    command
}

/// Held-key set for IRON YARD. Keys are the JS `code` names (`KeyW`,
/// `ArrowLeft`, `ShiftLeft`, `Space`, ...) in stable sorted order; the server
/// receives the complete set, never deltas.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct IronYardKeyState {
    keys: BTreeSet<String>,
}

impl IronYardKeyState {
    /// Update a held key. Returns true when the held set changed.
    pub fn set_key(&mut self, code: &str, pressed: bool) -> bool {
        if pressed {
            self.keys.insert(code.to_string())
        } else {
            self.keys.remove(code)
        }
    }

    pub fn clear(&mut self) {
        self.keys.clear();
    }

    pub fn keys(&self) -> Vec<String> {
        self.keys.iter().cloned().collect()
    }
}

/// Discrete IRON YARD UI action (`test`, `strike`, `go`, `pick`, `angleTest`,
/// `sound`, ...), optionally with its numeric value.
#[derive(Debug, Clone, PartialEq)]
pub struct IronYardAction {
    pub verb: String,
    pub value: Option<f64>,
}

impl IronYardAction {
    pub fn new(verb: impl Into<String>, value: Option<f64>) -> Self {
        Self {
            verb: verb.into(),
            value,
        }
    }
}

/// Build the additive `SET_IRON_YARD_INPUT` command. `keys` is the complete
/// held-key set; `action` is one discrete UI verb. At least one must be present.
pub fn iron_yard_input_command(
    command_id: impl Into<String>,
    keys: Option<&[String]>,
    action: Option<&IronYardAction>,
) -> RenderCommand {
    let mut command = RenderCommand::new(command_id, RenderCommandKind::SetIronYardInput);
    if let Some(keys) = keys {
        command.iron_yard_keys = Some(keys.to_vec());
    }
    if let Some(action) = action {
        command.iron_yard_action = Some(action.verb.clone());
        command.iron_yard_value = action.value;
    }
    command
}

/// Build a generic `UI_ACTION` command forwarded from a UI-document button.
pub fn ui_action_command(
    command_id: impl Into<String>,
    action_id: impl Into<String>,
    payload: Option<String>,
) -> RenderCommand {
    let mut command = RenderCommand::new(command_id, RenderCommandKind::UiAction);
    command.ui_action_id = Some(action_id.into());
    command.ui_action_payload = payload;
    command
}

/// Локальное состояние интерфейса, которое не приходит от ядра.
///
/// Здесь только выбор игрока: какие орудия он «взял», какой корабль выбрал,
/// какая активность в фокусе. Игровые правила сюда не попадают.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct InputState {
    armed_slots: BTreeSet<i32>,
    pub selected_ship: Option<String>,
    pub activity_index: usize,
    pub dialogue_focus: usize,
    pending_assignment: Option<PendingAssignment>,
    /// Контекстное меню, открытое ПКМ; `None` — меню закрыто.
    pub context_menu: Option<OpenContextMenu>,
    /// Клиентский экран корабля.
    pub ship_screen: bool,
    /// Выбранный слот на экране корабля.
    pub selected_slot: Option<i32>,
    /// Клиентский экран рынка.
    pub market_screen: bool,
    /// Выбранное предложение рынка.
    pub market_selected: usize,
    /// Количество для покупки.
    pub market_quantity: i32,
}

/// Открытое меню: место на экране и пункты, которые ядро уже разрешило.
#[derive(Debug, Clone, PartialEq)]
pub struct OpenContextMenu {
    pub x: f32,
    pub y: f32,
    pub options: Vec<ContextOption>,
}

#[derive(Debug, Clone, PartialEq)]
struct PendingAssignment {
    target_id: String,
    slots: BTreeSet<i32>,
}

impl InputState {
    /// Взятые орудия в порядке слотов.
    pub fn armed_slots(&self) -> &BTreeSet<i32> {
        &self.armed_slots
    }

    /// Убрать локальный выбор, который исчез из нового снапшота.
    ///
    /// Устаревший id не должен пережить смену системы или лоадаута: иначе
    /// клик отправит команду по кораблю, которого уже нет.
    pub fn reconcile(&mut self, state: &SnapshotState, presentation: &PresentationModel) {
        let player = state.snapshot.ships.iter().find(|ship| ship.player);
        let weapon_slots: BTreeSet<i32> = player
            .map(|ship| {
                ship.weapons
                    .iter()
                    .map(|weapon| weapon.slot_index)
                    .collect()
            })
            .unwrap_or_default();
        self.armed_slots.retain(|slot| weapon_slots.contains(slot));

        if let Some(selected) = &self.selected_ship {
            if !state.snapshot.ships.iter().any(|ship| &ship.id == selected) {
                self.selected_ship = None;
            }
        }

        if let Some(pending) = &self.pending_assignment {
            let exists = state
                .snapshot
                .ships
                .iter()
                .any(|ship| ship.id == pending.target_id && !ship.player);
            if !exists {
                self.pending_assignment = None;
            }
        }

        if presentation.activities.is_empty() {
            self.activity_index = 0;
        } else {
            self.activity_index = self
                .activity_index
                .min(presentation.activities.len().saturating_sub(1));
        }

        let choices = presentation
            .dialogue
            .as_ref()
            .map(|dialogue| dialogue.choices.len())
            .unwrap_or(0);
        if choices == 0 {
            self.dialogue_focus = 0;
        } else {
            self.dialogue_focus = self.dialogue_focus.min(choices - 1);
        }
    }

    fn clear_local(&mut self) {
        self.armed_slots.clear();
        self.selected_ship = None;
        self.pending_assignment = None;
        self.context_menu = None;
        self.ship_screen = false;
        self.selected_slot = None;
        self.market_screen = false;
    }
}

/// Клавиша → команды. Пустой вектор означает, что клавиша либо меняет
/// только локальное состояние, либо в этом экране ничего не делает.
pub fn actions_for_key(
    key: Key,
    state: &SnapshotState,
    presentation: &PresentationModel,
    input: &mut InputState,
) -> Vec<Action> {
    input.reconcile(state, presentation);

    if presentation.dialogue.is_some() {
        return dialogue_actions(key, presentation, input);
    }

    match presentation.screen {
        Screen::Space => space_actions(key, state, input),
        Screen::Planet => planet_actions(key, state),
        Screen::Facility => facility_actions(key, state, presentation, input),
    }
}

fn dialogue_actions(
    key: Key,
    presentation: &PresentationModel,
    input: &mut InputState,
) -> Vec<Action> {
    let Some(dialogue) = &presentation.dialogue else {
        return Vec::new();
    };
    let len = dialogue.choices.len();
    match key {
        Key::Escape => vec![Action::CloseDialogue],
        Key::Up if len > 0 => {
            input.dialogue_focus = (input.dialogue_focus + len - 1) % len;
            Vec::new()
        }
        Key::Down if len > 0 => {
            input.dialogue_focus = (input.dialogue_focus + 1) % len;
            Vec::new()
        }
        Key::Enter => {
            let choice = dialogue.choices.get(input.dialogue_focus);
            match choice {
                Some(choice) if choice.enabled => vec![Action::ChooseDialogue {
                    choice_id: choice.id.clone(),
                }],
                _ => Vec::new(),
            }
        }
        Key::Digit(digit) => dialogue
            .choices
            .get(usize::from(digit) - 1)
            .filter(|choice| choice.enabled)
            .map(|choice| {
                vec![Action::ChooseDialogue {
                    choice_id: choice.id.clone(),
                }]
            })
            .unwrap_or_default(),
        _ => Vec::new(),
    }
}

fn space_actions(key: Key, state: &SnapshotState, input: &mut InputState) -> Vec<Action> {
    match key {
        Key::Escape => {
            if input.market_screen {
                input.market_screen = false;
            } else if input.ship_screen {
                input.ship_screen = false;
                input.selected_slot = None;
            } else {
                input.clear_local();
            }
            Vec::new()
        }
        Key::C => {
            input.ship_screen = !input.ship_screen;
            input.selected_slot = None;
            Vec::new()
        }
        Key::Tab => {
            input.selected_ship = next_target(state, input.selected_ship.as_deref());
            Vec::new()
        }
        Key::Space => {
            if state.snapshot.world_phase == RenderWorldPhase::Planning {
                vec![Action::StartTurn]
            } else {
                Vec::new()
            }
        }
        Key::A => {
            if let Some(player) = state.snapshot.ships.iter().find(|ship| ship.player) {
                for weapon in &player.weapons {
                    input.armed_slots.insert(weapon.slot_index);
                }
            }
            Vec::new()
        }
        Key::X => {
            let actions = state
                .snapshot
                .combat
                .as_ref()
                .map(|combat| {
                    let mut slots: Vec<i32> = combat
                        .weapon_targets
                        .iter()
                        .map(|target| target.slot_index)
                        .collect();
                    slots.sort_unstable();
                    slots
                        .into_iter()
                        .map(|slot_index| Action::ClearWeaponTarget { slot_index })
                        .collect()
                })
                .unwrap_or_default();
            input.clear_local();
            actions
        }
        Key::Digit(digit) => {
            let Some(player) = state.snapshot.ships.iter().find(|ship| ship.player) else {
                return Vec::new();
            };
            let mut slots: Vec<i32> = player
                .weapons
                .iter()
                .map(|weapon| weapon.slot_index)
                .collect();
            slots.sort_unstable();
            if let Some(slot_index) = slots.get(usize::from(digit) - 1).copied() {
                if !input.armed_slots.remove(&slot_index) {
                    input.armed_slots.insert(slot_index);
                }
            }
            Vec::new()
        }
        Key::L => {
            if state.snapshot.world_phase != RenderWorldPhase::Planning {
                return Vec::new();
            }
            if let Some(pending) = &state.snapshot.location.pending_landing {
                return vec![Action::CompleteLanding {
                    target_id: pending.target_id.clone(),
                }];
            }
            nearest_landable(state)
                .map(|target_id| vec![Action::RequestLanding { target_id }])
                .unwrap_or_default()
        }
        _ => Vec::new(),
    }
}

fn planet_actions(key: Key, state: &SnapshotState) -> Vec<Action> {
    match key {
        Key::T => vec![Action::Takeoff],
        Key::Digit(digit) => state
            .snapshot
            .location
            .facilities
            .get(usize::from(digit) - 1)
            .map(|facility| {
                vec![Action::EnterFacility {
                    facility_id: facility.id.clone(),
                }]
            })
            .unwrap_or_default(),
        _ => Vec::new(),
    }
}

fn facility_actions(
    key: Key,
    state: &SnapshotState,
    presentation: &PresentationModel,
    input: &mut InputState,
) -> Vec<Action> {
    let activities = &presentation.activities;
    match key {
        Key::Escape => {
            if input.market_screen {
                input.market_screen = false;
                Vec::new()
            } else if input.ship_screen {
                input.ship_screen = false;
                input.selected_slot = None;
                Vec::new()
            } else {
                vec![Action::LeaveFacility]
            }
        }
        Key::C => {
            input.ship_screen = !input.ship_screen;
            input.selected_slot = None;
            input.market_screen = false;
            Vec::new()
        }
        Key::M => {
            if presentation.market.is_some() {
                input.market_screen = !input.market_screen;
                input.ship_screen = false;
            }
            Vec::new()
        }
        Key::Up if input.market_screen => {
            input.market_selected = input.market_selected.saturating_sub(1);
            Vec::new()
        }
        Key::Down if input.market_screen => {
            let count = presentation
                .market
                .as_ref()
                .map(|market| market.offers.len())
                .unwrap_or(0);
            if input.market_selected + 1 < count {
                input.market_selected += 1;
            }
            Vec::new()
        }
        Key::T => vec![Action::Takeoff],
        Key::J => {
            let available = state
                .snapshot
                .location
                .facility_id
                .as_deref()
                .and_then(|current| {
                    state
                        .snapshot
                        .location
                        .facilities
                        .iter()
                        .find(|facility| facility.id == current)
                })
                .is_some_and(|facility| facility.hub_dialogue_id.is_some());
            if available {
                vec![Action::StartHubDialogue]
            } else {
                Vec::new()
            }
        }
        Key::Tab | Key::Down if !activities.is_empty() => {
            input.activity_index = (input.activity_index + 1) % activities.len();
            Vec::new()
        }
        Key::Up if !activities.is_empty() => {
            input.activity_index = (input.activity_index + activities.len() - 1) % activities.len();
            Vec::new()
        }
        Key::Right if !activities.is_empty() => {
            input.activity_index = (input.activity_index + 1) % activities.len();
            Vec::new()
        }
        Key::Left if !activities.is_empty() => {
            input.activity_index = (input.activity_index + activities.len() - 1) % activities.len();
            Vec::new()
        }
        Key::Enter => activities
            .get(input.activity_index)
            .and_then(|activity| {
                if activity.can_accept {
                    Some(Action::AcceptActivity {
                        activity_id: activity.id.clone(),
                    })
                } else if activity.can_turn_in {
                    Some(Action::TurnInActivity {
                        activity_id: activity.id.clone(),
                    })
                } else {
                    None
                }
            })
            .map(|action| vec![action])
            .unwrap_or_default(),
        Key::Digit(digit) => {
            let Some(activity) = activities.get(input.activity_index) else {
                return Vec::new();
            };
            activity
                .choices
                .get(usize::from(digit) - 1)
                .filter(|choice| choice.enabled)
                .map(|choice| {
                    vec![Action::ChooseActivity {
                        activity_id: activity.id.clone(),
                        choice_id: choice.id.clone(),
                    }]
                })
                .unwrap_or_default()
        }
        _ => Vec::new(),
    }
}

/// Клик мыши в физических пикселях окна.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Click {
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub height: f32,
}

impl Click {
    pub fn new(x: f32, y: f32, width: f32, height: f32) -> Self {
        Self {
            x,
            y,
            width,
            height,
        }
    }
}

/// Клик мышью → команды. Экранные координаты — физические пиксели окна.
pub fn actions_for_click(
    button: PointerButton,
    state: &SnapshotState,
    presentation: &PresentationModel,
    camera: &CameraView,
    click: Click,
    input: &mut InputState,
) -> Vec<Action> {
    if presentation.screen != Screen::Space || presentation.dialogue.is_some() {
        return Vec::new();
    }

    match button {
        PointerButton::Left => {
            input.context_menu = None;
            let Some(target_id) =
                pick_ship(state, camera, click.width, click.height, click.x, click.y)
            else {
                // Как в Space Rangers 2: клик по пустому месту — курс на точку.
                input.selected_ship = None;
                return fly_to(camera, click);
            };
            let is_player = state
                .snapshot
                .ships
                .iter()
                .any(|ship| ship.id == target_id && ship.player);
            input.selected_ship = Some(target_id.clone());
            if is_player || input.armed_slots.is_empty() {
                return Vec::new();
            }

            let slots = input.armed_slots.clone();
            if state.snapshot.combat.is_some() {
                input.armed_slots.clear();
                return slots
                    .into_iter()
                    .map(|slot_index| Action::SetWeaponTarget {
                        slot_index,
                        target_id: target_id.clone(),
                    })
                    .collect();
            }

            if state.snapshot.world_phase != RenderWorldPhase::Planning {
                return Vec::new();
            }
            input.armed_slots.clear();
            input.pending_assignment = Some(PendingAssignment {
                target_id: target_id.clone(),
                slots,
            });
            vec![Action::StartCombat { target_id }]
        }
        PointerButton::Right => {
            if let Some(target) = context_target_at(state, camera, click) {
                let options = context_options(&state.snapshot, &target);
                if !options.is_empty() {
                    input.context_menu = Some(OpenContextMenu {
                        x: click.x,
                        y: click.y,
                        options,
                    });
                    return Vec::new();
                }
            }
            input.context_menu = None;
            fly_to(camera, click)
        }
    }
}

/// Цель под курсором для контекстного меню: чужой корабль, тело или точка перехода.
///
/// Тела и точки перехода выбираются по той же проекции, что и корабли, с радиусом
/// [`PICK_RADIUS_PX`]. Это приближение: крупные тела выбираются по центру.
pub fn context_target_at(
    state: &SnapshotState,
    camera: &CameraView,
    click: Click,
) -> Option<ContextTarget> {
    if let Some(id) = pick_ship(state, camera, click.width, click.height, click.x, click.y) {
        let is_player = state
            .snapshot
            .ships
            .iter()
            .any(|ship| ship.id == id && ship.player);
        return (!is_player).then_some(ContextTarget::Ship(id));
    }
    let candidates = state
        .snapshot
        .bodies
        .iter()
        .map(|body| {
            (
                body.position.x,
                body.position.y,
                ContextTarget::Body(body.id.clone()),
            )
        })
        .chain(state.snapshot.jump_points.iter().map(|jump| {
            (
                jump.position.x,
                jump.position.y,
                ContextTarget::JumpPoint(jump.id.clone()),
            )
        }));
    let mut best: Option<(f32, ContextTarget)> = None;
    for (world_x, world_y, target) in candidates {
        let Some((sx, sy)) =
            camera.project_map_point(world_x, world_y, SHIP_WORLD_Y, click.width, click.height)
        else {
            continue;
        };
        let distance = (sx - click.x).powi(2) + (sy - click.y).powi(2);
        if distance > PICK_RADIUS_PX * PICK_RADIUS_PX {
            continue;
        }
        if best
            .as_ref()
            .is_none_or(|(best_distance, _)| distance < *best_distance)
        {
            best = Some((distance, target));
        }
    }
    best.map(|(_, target)| target)
}

/// Выбрать пункт открытого меню. Закрывает меню; возвращает действие для отправки.
pub fn choose_context_item(input: &mut InputState, index: usize) -> Option<Action> {
    let menu = input.context_menu.take()?;
    let option = menu.options.get(index)?;
    if !option.enabled {
        return None;
    }
    match option.command.clone() {
        ContextCommand::Send(action) => Some(action),
        ContextCommand::Select(id) => {
            input.selected_ship = Some(id);
            None
        }
    }
}

/// Курс на точку под курсором. Общий для ЛКМ по пустому месту и запасного ПКМ.
fn fly_to(camera: &CameraView, click: Click) -> Vec<Action> {
    camera
        .ground_from_screen(click.x, click.y, click.width, click.height)
        .map(|(world_x, world_y)| {
            vec![Action::SetAutopilot {
                x: world_x.round() as i32,
                y: world_y.round() as i32,
            }]
        })
        .unwrap_or_default()
}

/// Следующая цель для Tab: чужие корабли по порядку id, по кругу.
pub fn next_target(state: &SnapshotState, current: Option<&str>) -> Option<String> {
    let mut targets: Vec<&str> = state
        .snapshot
        .ships
        .iter()
        .filter(|ship| !ship.player)
        .map(|ship| ship.id.as_str())
        .collect();
    targets.sort_unstable();
    if targets.is_empty() {
        return None;
    }
    let next = match current.and_then(|id| targets.iter().position(|target| *target == id)) {
        Some(index) => (index + 1) % targets.len(),
        None => 0,
    };
    Some(targets[next].to_string())
}

/// Дозавершить назначение оружия, когда бой появился в снапшоте.
///
/// Вызывать раз в кадр после [`InputState::reconcile`]. Пока боя нет,
/// намерение остаётся в очереди; если цель исчезла, оно отбрасывается.
pub fn pending_assignments(state: &SnapshotState, input: &mut InputState) -> Vec<Action> {
    let Some(pending) = input.pending_assignment.clone() else {
        return Vec::new();
    };
    if state.snapshot.combat.is_none() {
        return Vec::new();
    }
    input.pending_assignment = None;
    pending
        .slots
        .into_iter()
        .map(|slot_index| Action::SetWeaponTarget {
            slot_index,
            target_id: pending.target_id.clone(),
        })
        .collect()
}

/// Ближайший корабль под курсором в радиусе [`PICK_RADIUS_PX`].
pub fn pick_ship(
    state: &SnapshotState,
    camera: &CameraView,
    width: f32,
    height: f32,
    x: f32,
    y: f32,
) -> Option<String> {
    let mut best: Option<(f32, &str)> = None;
    for ship in &state.snapshot.ships {
        let (sx, sy) = camera.project_map_point(
            ship.position.x,
            ship.position.y,
            SHIP_WORLD_Y,
            width,
            height,
        )?;
        let distance = (sx - x).powi(2) + (sy - y).powi(2);
        if distance > PICK_RADIUS_PX * PICK_RADIUS_PX {
            continue;
        }
        let better = match best {
            None => true,
            Some((best_distance, best_id)) => {
                distance < best_distance
                    || (distance == best_distance && ship.id.as_str() < best_id)
            }
        };
        if better {
            best = Some((distance, ship.id.as_str()));
        }
    }
    best.map(|(_, id)| id.to_string())
}

/// Ближайшая планета или луна к кораблю игрока.
///
/// Повторяет `LandingTargetSelector` из LWJGL, включая детерминированный
/// выбор по id при равном расстоянии.
pub fn nearest_landable(state: &SnapshotState) -> Option<String> {
    let player = state.snapshot.ships.iter().find(|ship| ship.player)?;
    let allowed = &state.snapshot.location.landable_target_ids;
    let mut best: Option<(f32, &str)> = None;
    for body in &state.snapshot.bodies {
        // The bridge names the real landing targets; a gas giant can have
        // kind PLANET but still be unlandable. The kind filter is only a
        // fallback for old snapshots without the list.
        if !allowed.is_empty() {
            if !allowed.iter().any(|id| id == &body.id) {
                continue;
            }
        } else if !matches!(
            body.kind,
            RenderBodyKind::Planet | RenderBodyKind::Moon | RenderBodyKind::Station
        ) {
            continue;
        }
        let dx = body.position.x - player.position.x;
        let dy = body.position.y - player.position.y;
        let distance = dx * dx + dy * dy;
        let better = match best {
            None => true,
            Some((best_distance, best_id)) => {
                distance < best_distance
                    || (distance == best_distance && body.id.as_str() < best_id)
            }
        };
        if better {
            best = Some((distance, body.id.as_str()));
        }
    }
    best.map(|(_, id)| id.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;
    use oncraft_client_core::{
        ActivityView, ChoiceView, DialogueView, MarketView, OfferView, PresentationModel,
        RichTextView, Screen,
    };
    use oncraft_protocol::{
        decode_server_line, RenderCombat, RenderLocationKind, RenderServerMessage,
    };
    fn fixture() -> SnapshotState {
        let path = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/snapshot-v1.json");
        let line = std::fs::read_to_string(path).unwrap();
        match decode_server_line(line.trim_end()).unwrap() {
            RenderServerMessage::Snapshot(snapshot) => SnapshotState::from_full(snapshot),
            other => panic!("fixture must be a snapshot, got {other:?}"),
        }
    }

    fn presentation(screen: Screen) -> PresentationModel {
        PresentationModel {
            screen,
            ..PresentationModel::default()
        }
    }

    fn add_enemy(state: &mut SnapshotState) {
        let mut enemy = state.snapshot.ships[0].clone();
        enemy.id = "npc".to_string();
        enemy.player = false;
        enemy.position.x = 40.0;
        enemy.position.y = 0.0;
        state.snapshot.ships.push(enemy);
    }

    fn player_slots(state: &SnapshotState) -> Vec<i32> {
        let player = state
            .snapshot
            .ships
            .iter()
            .find(|ship| ship.player)
            .unwrap();
        let mut slots: Vec<i32> = player
            .weapons
            .iter()
            .map(|weapon| weapon.slot_index)
            .collect();
        slots.sort_unstable();
        slots
    }

    fn camera() -> CameraView {
        CameraView {
            focus_x: 0.0,
            focus_y: 0.0,
            zoom: 1.0,
            yaw: 0.0,
            view_width: 800.0,
            view_height: 600.0,
        }
    }

    fn click_at(world_x: f32, world_y: f32) -> (f32, f32, f32, f32) {
        let camera = camera();
        let (x, y) = camera
            .project_map_point(world_x, world_y, SHIP_WORLD_Y, 800.0, 600.0)
            .unwrap();
        (800.0, 600.0, x, y)
    }

    #[test]
    fn space_starts_the_turn_and_arms_every_weapon() {
        let state = fixture();
        let model = presentation(Screen::Space);
        let mut input = InputState::default();

        assert_eq!(
            vec![Action::StartTurn],
            actions_for_key(Key::Space, &state, &model, &mut input)
        );
        assert!(actions_for_key(Key::A, &state, &model, &mut input).is_empty());
        assert_eq!(
            &player_slots(&state).into_iter().collect::<BTreeSet<_>>(),
            input.armed_slots()
        );

        actions_for_key(Key::Escape, &state, &model, &mut input);
        assert!(input.armed_slots().is_empty());
    }

    #[test]
    fn digit_toggles_a_single_weapon_slot() {
        let state = fixture();
        let model = presentation(Screen::Space);
        let mut input = InputState::default();
        let slot = player_slots(&state)[0];

        actions_for_key(Key::Digit(1), &state, &model, &mut input);
        assert_eq!(
            &[slot].into_iter().collect::<BTreeSet<_>>(),
            input.armed_slots()
        );
        actions_for_key(Key::Digit(1), &state, &model, &mut input);
        assert!(input.armed_slots().is_empty());
    }

    #[test]
    fn clicking_an_enemy_starts_combat_then_assigns_weapons_when_it_arrives() {
        let mut state = fixture();
        add_enemy(&mut state);
        let model = presentation(Screen::Space);
        let mut input = InputState::default();
        actions_for_key(Key::A, &state, &model, &mut input);

        let (width, height, x, y) = click_at(40.0, 0.0);
        let actions = actions_for_click(
            PointerButton::Left,
            &state,
            &model,
            &camera(),
            Click::new(x, y, width, height),
            &mut input,
        );
        assert_eq!(
            vec![Action::StartCombat {
                target_id: "npc".to_string()
            }],
            actions
        );
        assert_eq!(Some("npc".to_string()), input.selected_ship);
        assert!(
            pending_assignments(&state, &mut input).is_empty(),
            "combat has not arrived yet"
        );

        state.snapshot.combat = Some(RenderCombat {
            turn_number: 1,
            resolution_ticks_total: 90,
            tick_remaining: 90,
            shared_target_id: Some("npc".to_string()),
            weapon_targets: Vec::new(),
            last_shots: Vec::new(),
        });
        let actions = pending_assignments(&state, &mut input);
        assert_eq!(player_slots(&state).len(), actions.len());
        for action in actions {
            match action {
                Action::SetWeaponTarget { target_id, .. } => assert_eq!("npc", target_id),
                other => panic!("unexpected action {other:?}"),
            }
        }
        assert!(pending_assignments(&state, &mut input).is_empty());
    }

    #[test]
    fn escape_cancels_a_weapon_assignment_queued_before_combat() {
        let mut state = fixture();
        add_enemy(&mut state);
        let model = presentation(Screen::Space);
        let mut input = InputState::default();
        actions_for_key(Key::A, &state, &model, &mut input);

        let (width, height, x, y) = click_at(40.0, 0.0);
        actions_for_click(
            PointerButton::Left,
            &state,
            &model,
            &camera(),
            Click::new(x, y, width, height),
            &mut input,
        );
        actions_for_key(Key::Escape, &state, &model, &mut input);

        state.snapshot.combat = Some(RenderCombat {
            turn_number: 1,
            resolution_ticks_total: 90,
            tick_remaining: 90,
            shared_target_id: None,
            weapon_targets: Vec::new(),
            last_shots: Vec::new(),
        });
        assert!(pending_assignments(&state, &mut input).is_empty());
    }

    #[test]
    fn clicking_the_empty_void_clears_the_selection_and_flies_there() {
        let state = fixture();
        let model = presentation(Screen::Space);
        let mut input = InputState {
            selected_ship: Some("old".to_string()),
            ..InputState::default()
        };

        let actions = actions_for_click(
            PointerButton::Left,
            &state,
            &model,
            &camera(),
            Click::new(799.0, 599.0, 800.0, 600.0),
            &mut input,
        );
        let (ground_x, ground_y) = camera()
            .ground_from_screen(799.0, 599.0, 800.0, 600.0)
            .unwrap();
        assert_eq!(
            vec![Action::SetAutopilot {
                x: ground_x.round() as i32,
                y: ground_y.round() as i32,
            }],
            actions
        );
        assert_eq!(None, input.selected_ship);

        let actions = actions_for_click(
            PointerButton::Right,
            &state,
            &model,
            &camera(),
            Click::new(0.0, 0.0, 800.0, 600.0),
            &mut input,
        );
        let (ground_x, ground_y) = camera().ground_from_screen(0.0, 0.0, 800.0, 600.0).unwrap();
        assert_eq!(
            vec![Action::SetAutopilot {
                x: ground_x.round() as i32,
                y: ground_y.round() as i32,
            }],
            actions
        );
    }

    #[test]
    fn tab_cycles_through_hostile_ships() {
        let mut state = fixture();
        add_enemy(&mut state);
        let model = presentation(Screen::Space);
        let mut input = InputState::default();

        assert!(actions_for_key(Key::Tab, &state, &model, &mut input).is_empty());
        assert_eq!(Some("npc".to_string()), input.selected_ship);
        actions_for_key(Key::Tab, &state, &model, &mut input);
        assert_eq!(Some("npc".to_string()), input.selected_ship);
    }

    #[test]
    fn c_opens_the_ship_screen_and_escape_closes_it() {
        let state = fixture();
        let model = presentation(Screen::Space);
        let mut input = InputState::default();

        actions_for_key(Key::C, &state, &model, &mut input);
        assert!(input.ship_screen);
        actions_for_key(Key::Escape, &state, &model, &mut input);
        assert!(!input.ship_screen);
        assert_eq!(None, input.selected_slot);
    }

    #[test]
    fn m_opens_the_market_on_a_facility_and_escape_closes_it() {
        let state = fixture();
        let mut model = presentation(Screen::Facility);
        model.market = Some(MarketView {
            offers: vec![OfferView {
                template_id: "laser_mk1".to_string(),
                kind: "module".to_string(),
                price: 50,
                owned_count: 0,
                can_buy: true,
                stock: Some(4),
                sell_price: 25,
                sellable_instance_ids: Vec::new(),
            }],
        });
        let mut input = InputState::default();

        actions_for_key(Key::M, &state, &model, &mut input);
        assert!(input.market_screen);
        actions_for_key(Key::Escape, &state, &model, &mut input);
        assert!(!input.market_screen);
    }

    #[test]
    fn right_click_on_a_hostile_ship_opens_a_menu_and_attack_sends_the_command() {
        let mut state = fixture();
        add_enemy(&mut state);
        state.snapshot.world_phase = RenderWorldPhase::Planning;
        state.snapshot.combat = None;
        let model = presentation(Screen::Space);
        let mut input = InputState::default();
        let (width, height, x, y) = click_at(40.0, 0.0);

        let actions = actions_for_click(
            PointerButton::Right,
            &state,
            &model,
            &camera(),
            Click::new(x, y, width, height),
            &mut input,
        );

        assert!(actions.is_empty());
        let menu = input
            .context_menu
            .clone()
            .expect("the menu opens over a hostile ship");
        let attack = menu
            .options
            .iter()
            .position(|option| option.label == "Атаковать")
            .unwrap();
        assert_eq!(
            Some(Action::StartCombat {
                target_id: "npc".to_string()
            }),
            choose_context_item(&mut input, attack)
        );
        assert!(input.context_menu.is_none());
    }

    #[test]
    fn left_click_elsewhere_closes_the_menu() {
        let state = fixture();
        let model = presentation(Screen::Space);
        let mut input = InputState {
            context_menu: Some(OpenContextMenu {
                x: 0.0,
                y: 0.0,
                options: Vec::new(),
            }),
            ..InputState::default()
        };

        actions_for_click(
            PointerButton::Left,
            &state,
            &model,
            &camera(),
            Click::new(799.0, 599.0, 800.0, 600.0),
            &mut input,
        );

        assert!(input.context_menu.is_none());
    }

    #[test]
    fn landing_uses_nearest_body_then_completes_the_pending_request() {
        let mut state = fixture();
        let model = presentation(Screen::Space);
        let mut input = InputState::default();

        assert_eq!(
            vec![Action::RequestLanding {
                target_id: "jupiter".to_string()
            }],
            actions_for_key(Key::L, &state, &model, &mut input)
        );

        state.snapshot.location.pending_landing = Some(oncraft_protocol::RenderLanding {
            target_id: "jupiter".to_string(),
            request_tick: 5,
        });
        assert_eq!(
            vec![Action::CompleteLanding {
                target_id: "jupiter".to_string()
            }],
            actions_for_key(Key::L, &state, &model, &mut input)
        );
    }

    #[test]
    fn dialogue_keys_choose_only_enabled_core_choices() {
        let state = fixture();
        let mut model = presentation(Screen::Space);
        model.dialogue = Some(DialogueView {
            session_id: "s1".to_string(),
            dialogue_id: "d1".to_string(),
            title: "Диспетчер".to_string(),
            speaker: "Диспетчер".to_string(),
            body: "Привет".to_string(),
            image_id: None,
            choices: vec![
                ChoiceView {
                    id: "one".to_string(),
                    text: "Первый".to_string(),
                    enabled: true,
                    rich_text: RichTextView::plain("Первый"),
                },
                ChoiceView {
                    id: "two".to_string(),
                    text: "Второй".to_string(),
                    enabled: false,
                    rich_text: RichTextView::plain("Второй"),
                },
            ],
            terminal: false,
            rich_title: RichTextView::plain("Диспетчер"),
            rich_speaker: RichTextView::plain("Диспетчер"),
            rich_body: RichTextView::plain("Привет"),
        });
        let mut input = InputState::default();

        assert_eq!(
            vec![Action::ChooseDialogue {
                choice_id: "one".to_string()
            }],
            actions_for_key(Key::Digit(1), &state, &model, &mut input)
        );
        assert!(
            actions_for_key(Key::Digit(2), &state, &model, &mut input).is_empty(),
            "disabled choice must not become a command"
        );
        assert_eq!(
            vec![Action::CloseDialogue],
            actions_for_key(Key::Escape, &state, &model, &mut input)
        );
    }

    #[test]
    fn planet_digits_enter_the_listed_facility_only() {
        let mut state = fixture();
        state.snapshot.location.kind = RenderLocationKind::Planet;
        state.snapshot.location.facilities = vec![oncraft_protocol::RenderFacility {
            id: "port".to_string(),
            name: "Port".to_string(),
            kind: "spaceport".to_string(),
            hub_dialogue_id: Some("hub".to_string()),
            hub_npc_id: None,
        }];
        let model = presentation(Screen::Planet);
        let mut input = InputState::default();

        assert_eq!(
            vec![Action::EnterFacility {
                facility_id: "port".to_string()
            }],
            actions_for_key(Key::Digit(1), &state, &model, &mut input)
        );
        assert!(actions_for_key(Key::Digit(2), &state, &model, &mut input).is_empty());
        assert_eq!(
            vec![Action::Takeoff],
            actions_for_key(Key::T, &state, &model, &mut input)
        );
    }

    fn facility_presentation() -> PresentationModel {
        PresentationModel {
            screen: Screen::Facility,
            activities: vec![
                ActivityView {
                    id: "accept".to_string(),
                    title: "A".to_string(),
                    body: String::new(),
                    objective: None,
                    status: oncraft_protocol::RenderActivityStatus::Available,
                    ready_to_turn_in: false,
                    can_accept: true,
                    can_turn_in: false,
                    current_step_id: None,
                    progress: 0,
                    choices: Vec::new(),
                    reward_credits: 0,
                    rich_title: RichTextView::plain("A"),
                    rich_body: RichTextView::default(),
                    rich_objective: None,
                },
                ActivityView {
                    id: "turn-in".to_string(),
                    title: "B".to_string(),
                    body: String::new(),
                    objective: None,
                    status: oncraft_protocol::RenderActivityStatus::ReadyToTurnIn,
                    ready_to_turn_in: true,
                    can_accept: false,
                    can_turn_in: true,
                    current_step_id: None,
                    progress: 0,
                    choices: Vec::new(),
                    reward_credits: 0,
                    rich_title: RichTextView::plain("B"),
                    rich_body: RichTextView::default(),
                    rich_objective: None,
                },
            ],
            market: Some(MarketView::default()),
            ..PresentationModel::default()
        }
    }

    fn facility_state() -> SnapshotState {
        let mut state = fixture();
        state.snapshot.location.kind = RenderLocationKind::Facility;
        state.snapshot.location.facility_id = Some("port".to_string());
        state.snapshot.location.facilities = vec![oncraft_protocol::RenderFacility {
            id: "port".to_string(),
            name: "Port".to_string(),
            kind: "spaceport".to_string(),
            hub_dialogue_id: Some("hub".to_string()),
            hub_npc_id: None,
        }];
        state
    }

    #[test]
    fn facility_keys_open_dialogue_cycle_activities_and_leave() {
        let state = facility_state();
        let model = facility_presentation();
        let mut input = InputState::default();

        assert_eq!(
            vec![Action::StartHubDialogue],
            actions_for_key(Key::J, &state, &model, &mut input)
        );
        let mut no_hub = facility_state();
        no_hub.snapshot.location.facilities[0].hub_dialogue_id = None;
        assert!(
            actions_for_key(Key::J, &no_hub, &model, &mut input).is_empty(),
            "J must not queue a dialogue the facility does not have"
        );
        assert!(actions_for_key(Key::Tab, &state, &model, &mut input).is_empty());
        assert_eq!(1, input.activity_index);
        assert_eq!(
            vec![Action::TurnInActivity {
                activity_id: "turn-in".to_string()
            }],
            actions_for_key(Key::Enter, &state, &model, &mut input)
        );
        assert_eq!(
            vec![Action::LeaveFacility],
            actions_for_key(Key::Escape, &state, &model, &mut input)
        );
        assert_eq!(
            vec![Action::Takeoff],
            actions_for_key(Key::T, &state, &model, &mut input)
        );
    }

    #[test]
    fn stale_selection_is_dropped_by_reconcile() {
        let state = fixture();
        let model = presentation(Screen::Space);
        let mut input = InputState {
            selected_ship: Some("gone".to_string()),
            activity_index: 9,
            dialogue_focus: 9,
            ..InputState::default()
        };
        input.reconcile(&state, &model);
        assert_eq!(None, input.selected_ship);
        assert_eq!(0, input.activity_index);
        assert_eq!(0, input.dialogue_focus);
    }

    #[test]
    fn pick_prefers_the_nearest_ship_within_radius() {
        let mut state = fixture();
        add_enemy(&mut state);
        let mut second = state.snapshot.ships[1].clone();
        second.id = "npc-far".to_string();
        second.position.x = 400.0;
        state.snapshot.ships.push(second);

        let (width, height, x, y) = click_at(40.0, 0.0);
        assert_eq!(
            Some("npc".to_string()),
            pick_ship(&state, &camera(), width, height, x, y)
        );
        assert_eq!(
            None,
            pick_ship(&state, &camera(), width, height, 790.0, 10.0)
        );
    }

    #[test]
    fn clicks_do_not_reach_other_screens() {
        let state = fixture();
        let model = presentation(Screen::Facility);
        let mut input = InputState::default();
        assert!(actions_for_click(
            PointerButton::Right,
            &state,
            &model,
            &camera(),
            Click::new(100.0, 100.0, 800.0, 600.0),
            &mut input
        )
        .is_empty());
    }
    #[test]
    fn landable_target_list_excludes_unlandable_bodies() {
        let mut state = fixture();
        // Jupiter is kind PLANET but the bridge does not list it as landable.
        state.snapshot.location.landable_target_ids = vec!["earth_station".to_string()];
        assert_eq!(
            Some("earth_station".to_string()),
            nearest_landable(&state),
            "the explicit landing list must win over the nearest planet"
        );
    }

    #[test]
    fn race_keys_map_to_vehicle_input_axes() {
        let mut keys = RaceKeyState::default();
        assert_eq!(RaceInput::default(), keys.input());
        assert!(RaceKeyState::is_race_key(Key::W));
        assert!(RaceKeyState::is_race_key(Key::R));
        assert!(!RaceKeyState::is_race_key(Key::C));

        assert!(keys.set_key(Key::W, true));
        assert_eq!(1.0, keys.input().throttle);
        assert!(keys.set_key(Key::S, true));
        assert_eq!(0.0, keys.input().throttle, "opposite pedals cancel");
        assert!(keys.set_key(Key::S, false));

        assert!(keys.set_key(Key::D, true));
        assert_eq!(1.0, keys.input().steer);
        assert!(keys.set_key(Key::A, true));
        assert_eq!(0.0, keys.input().steer);
        assert!(keys.set_key(Key::A, false));
        assert_eq!(1.0, keys.input().steer);

        assert!(keys.set_key(Key::Space, true));
        assert!(keys.input().handbrake);

        assert!(keys.set_key(Key::W, false));
        assert!(keys.set_key(Key::D, false));
        assert!(keys.set_key(Key::Space, false));
        assert_eq!(RaceInput::default(), keys.input());

        // R is an edge action; the window turns it into `reset = true`.
        assert!(keys.set_key(Key::R, true));
        assert!(
            !keys.set_key(Key::C, true),
            "space HUD keys stay outside race mode"
        );
    }

    #[test]
    fn vehicle_input_command_serializes_additive_fields() {
        let input = RaceInput {
            throttle: 1.0,
            steer: -0.5,
            brake: 0.25,
            handbrake: true,
        };
        let command = vehicle_input_command("1-7", &input, true);
        assert_eq!(
            oncraft_protocol::RenderCommandKind::SetVehicleInput,
            command.kind
        );
        let line = oncraft_protocol::encode_command_line(&command).unwrap();
        assert!(line.contains(r#""kind":"SET_VEHICLE_INPUT""#), "{line}");
        assert!(line.contains(r#""throttle":1.0"#), "{line}");
        assert!(line.contains(r#""steer":-0.5"#), "{line}");
        assert!(line.contains(r#""brake":0.25"#), "{line}");
        assert!(line.contains(r#""handbrake":true"#), "{line}");
        assert!(line.contains(r#""reset":true"#), "{line}");
        assert_eq!(
            command,
            oncraft_protocol::decode_command_line(&line).unwrap()
        );

        let heartbeat = vehicle_input_command("1-8", &input, false);
        let heartbeat_line = oncraft_protocol::encode_command_line(&heartbeat).unwrap();
        assert!(
            !heartbeat_line.contains("\"reset\""),
            "heartbeat must not repeat reset: {heartbeat_line}"
        );
    }

    #[test]
    fn fps_key_state_maps_wasd_and_mouse_look() {
        let mut keys = FpsKeyState::default();
        assert!(keys.set_key(Key::W, true));
        assert!(keys.set_key(Key::D, true));
        assert!(keys.set_key(Key::Space, true));
        assert!(keys.set_key(Key::Shift, true));
        assert!(keys.set_key(Key::Control, true));
        assert!(keys.set_key(Key::F, true));
        assert!(keys.set_key(Key::R, true));
        assert!(keys.set_fire(true));
        assert!(!keys.set_fire(true), "fire is level-triggered");
        assert!(
            !keys.set_key(Key::C, true),
            "space HUD keys stay outside FPS mode"
        );

        let input = keys.input(10.0, -5.0);
        assert_eq!(1.0, input.move_z);
        assert_eq!(1.0, input.move_x);
        assert!(input.jump);
        assert!(input.sprint);
        assert!(input.crouch);
        assert!(input.fire);
        assert!(input.reload);
        assert_eq!(10.0, input.look_yaw_delta);
        assert_eq!(-5.0, input.look_pitch_delta);
        assert!(keys.take_reset());
        assert!(!keys.take_reset());
    }

    #[test]
    fn fps_reset_latches_until_consumed_and_focus_loss_clears_held_input() {
        let mut keys = FpsKeyState::default();
        assert!(keys.set_key(Key::R, true));
        assert!(keys.reset_pending());
        assert!(keys.set_key(Key::R, false));
        assert!(
            keys.reset_pending(),
            "key release must not cancel a pending reset"
        );
        assert!(keys.take_reset());
        assert!(!keys.reset_pending());

        keys.set_key(Key::W, true);
        keys.set_key(Key::D, true);
        keys.set_key(Key::Space, true);
        keys.set_key(Key::Shift, true);
        keys.set_key(Key::Control, true);
        keys.set_key(Key::F, true);
        keys.set_fire(true);
        keys.set_key(Key::R, true);
        keys.clear_held();
        let input = keys.input(0.0, 0.0);
        assert_eq!(0.0, input.move_x);
        assert_eq!(0.0, input.move_z);
        assert!(!input.jump);
        assert!(!input.sprint);
        assert!(!input.crouch);
        assert!(!input.fire);
        assert!(!input.reload);
        assert!(
            keys.reset_pending(),
            "focus loss keeps an unsent reset edge"
        );
    }

    #[test]
    fn fps_input_command_serializes_additive_fields() {
        let input = FpsInput {
            move_x: 0.5,
            move_z: 1.0,
            jump: true,
            sprint: false,
            crouch: true,
            fire: true,
            reload: false,
            look_yaw_delta: 12.0,
            look_pitch_delta: -3.0,
        };
        let command = fps_input_command("1-9", &input, true);
        assert_eq!(
            oncraft_protocol::RenderCommandKind::SetFpsInput,
            command.kind
        );
        let line = oncraft_protocol::encode_command_line(&command).unwrap();
        assert!(line.contains(r#""kind":"SET_FPS_INPUT""#), "{line}");
        assert!(line.contains(r#""moveZ":1.0"#), "{line}");
        assert!(line.contains(r#""lookYawDelta":12.0"#), "{line}");
        assert!(line.contains(r#""fire":true"#), "{line}");
        assert!(line.contains(r#""reset":true"#), "{line}");
        assert_eq!(
            command,
            oncraft_protocol::decode_command_line(&line).unwrap()
        );

        let heartbeat = fps_input_command("1-10", &input, false);
        let heartbeat_line = oncraft_protocol::encode_command_line(&heartbeat).unwrap();
        assert!(
            !heartbeat_line.contains("\"reset\""),
            "heartbeat must not repeat reset: {heartbeat_line}"
        );
    }

    #[test]
    fn iron_yard_key_state_keeps_sorted_complete_held_set() {
        let mut keys = IronYardKeyState::default();
        assert!(keys.set_key("KeyW", true));
        assert!(keys.set_key("ShiftLeft", true));
        assert!(!keys.set_key("KeyW", true));
        assert_eq!(vec!["KeyW", "ShiftLeft"], keys.keys());
        assert!(keys.set_key("KeyW", false));
        assert_eq!(vec!["ShiftLeft"], keys.keys());
        keys.clear();
        assert!(keys.keys().is_empty());
    }

    #[test]
    fn iron_yard_input_command_serializes_keys_and_action() {
        let keys = vec!["KeyW".to_string(), "ShiftLeft".to_string()];
        let command = iron_yard_input_command("iy-1", Some(&keys), None);
        assert_eq!(
            oncraft_protocol::RenderCommandKind::SetIronYardInput,
            command.kind
        );
        let line = oncraft_protocol::encode_command_line(&command).unwrap();
        assert!(line.contains(r#""kind":"SET_IRON_YARD_INPUT""#), "{line}");
        assert!(
            line.contains(r#""ironYardKeys":["KeyW","ShiftLeft"]"#),
            "{line}"
        );
        assert!(!line.contains("ironYardAction"), "{line}");

        let action = IronYardAction::new("pick", Some(3.0));
        let command = iron_yard_input_command("iy-2", None, Some(&action));
        let line = oncraft_protocol::encode_command_line(&command).unwrap();
        assert!(line.contains(r#""ironYardAction":"pick""#), "{line}");
        assert!(line.contains(r#""ironYardValue":3.0"#), "{line}");
        assert!(!line.contains("ironYardKeys"), "{line}");
    }

    #[test]
    fn ui_action_command_serializes_id_and_payload() {
        let command = ui_action_command("ui-1", "open-inventory", Some("slot:3".to_owned()));
        assert_eq!(oncraft_protocol::RenderCommandKind::UiAction, command.kind);
        let line = oncraft_protocol::encode_command_line(&command).unwrap();
        assert!(line.contains(r#""kind":"UI_ACTION""#), "{line}");
        assert!(line.contains(r#""uiActionId":"open-inventory""#), "{line}");
        assert!(line.contains(r#""uiActionPayload":"slot:3""#), "{line}");
    }

    #[test]
    fn rpg_key_state_maps_wasd_mouse_and_actions() {
        let mut keys = RpgKeyState::default();
        assert!(keys.set_key(Key::W, true));
        assert!(keys.set_key(Key::A, true));
        assert!(keys.set_key(Key::Space, true));
        assert!(keys.set_key(Key::Shift, true));
        assert!(keys.set_key(Key::E, true));
        assert!(keys.set_key(Key::Q, true));
        assert!(keys.set_key(Key::R, true));
        assert!(keys.set_mouse(PointerButton::Left, true));
        assert!(
            keys.set_mouse(PointerButton::Left, true),
            "left button belongs to RPG mode"
        );
        assert!(keys.set_mouse(PointerButton::Right, true));
        assert!(
            !keys.set_key(Key::C, true),
            "space HUD keys stay outside RPG mode"
        );

        let input = keys.input(8.0, -4.0);
        assert_eq!(-1.0, input.move_x);
        assert_eq!(1.0, input.move_z);
        assert!(input.jump);
        assert!(input.sprint);
        assert!(input.attack);
        assert!(input.cast);
        assert!(input.interact);
        assert_eq!(8.0, input.look_yaw_delta);
        assert_eq!(-4.0, input.look_pitch_delta);
        assert!(keys.take_reset());
        assert!(!keys.take_reset());

        assert!(keys.set_key(Key::Q, false));
        assert!(keys.input(0.0, 0.0).cast, "RMB still casts");
        assert!(keys.set_mouse(PointerButton::Right, false));
        assert!(!keys.input(0.0, 0.0).cast);
    }

    #[test]
    fn rpg_input_command_serializes_additive_fields() {
        let input = RpgInput {
            move_x: -0.5,
            move_z: 1.0,
            jump: true,
            sprint: false,
            look_yaw_delta: 6.0,
            look_pitch_delta: -2.0,
            attack: true,
            cast: true,
            interact: true,
        };
        let command = rpg_input_command("1-9", &input, true);
        assert_eq!(
            oncraft_protocol::RenderCommandKind::SetRpgInput,
            command.kind
        );
        let line = oncraft_protocol::encode_command_line(&command).unwrap();
        assert!(line.contains(r#""kind":"SET_RPG_INPUT""#), "{line}");
        assert!(line.contains(r#""moveZ":1.0"#), "{line}");
        assert!(line.contains(r#""lookYawDelta":6.0"#), "{line}");
        assert!(line.contains(r#""attack":true"#), "{line}");
        assert!(line.contains(r#""cast":true"#), "{line}");
        assert!(line.contains(r#""interact":true"#), "{line}");
        assert!(line.contains(r#""reset":true"#), "{line}");
        assert_eq!(
            command,
            oncraft_protocol::decode_command_line(&line).unwrap()
        );

        let heartbeat = rpg_input_command("1-10", &input, false);
        let heartbeat_line = oncraft_protocol::encode_command_line(&heartbeat).unwrap();
        assert!(
            !heartbeat_line.contains("\"reset\""),
            "heartbeat must not repeat reset: {heartbeat_line}"
        );
    }
}
