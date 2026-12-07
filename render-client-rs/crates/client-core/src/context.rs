//! Контекстное меню по ПКМ: какие действия показать над объектом.
//!
//! Доступность берётся из снапшота: фаза мира, бой, посадочные цели, ожидающая
//! посадка. Клиент не решает, разрешено ли действие: он показывает то, что
//! ядро уже разрешило, а отказ приходит обычным ACK.

use oncraft_protocol::{RenderSnapshot, RenderWorldPhase};

use crate::input::Action;

/// Над чем открыли меню.
#[derive(Debug, Clone, PartialEq)]
pub enum ContextTarget {
    /// Пустое пространство: курс в точку (мировые координаты).
    Empty {
        x: i32,
        y: i32,
    },
    Ship(String),
    Body(String),
    JumpPoint(String),
}

/// Что делает пункт: отправить команду или выбрать объект локально.
#[derive(Debug, Clone, PartialEq)]
pub enum ContextCommand {
    Send(Action),
    Select(String),
}

#[derive(Debug, Clone, PartialEq)]
pub struct ContextOption {
    pub label: String,
    pub enabled: bool,
    pub command: ContextCommand,
}

/// Пункт для показа: только текст и доступность.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ContextItemView {
    pub label: String,
    pub enabled: bool,
}

/// Открытое меню в экранных пикселях.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct ContextMenuView {
    pub x: f32,
    pub y: f32,
    pub items: Vec<ContextItemView>,
}

/// Пункты меню для цели. Пусто — меню открывать не нужно (например, свой корабль).
pub fn context_options(snapshot: &RenderSnapshot, target: &ContextTarget) -> Vec<ContextOption> {
    let planning = snapshot.world_phase == RenderWorldPhase::Planning;
    let calm = planning && snapshot.combat.is_none();
    match target {
        ContextTarget::Empty { x, y } => vec![send(
            "Курс сюда",
            true,
            Action::SetAutopilot { x: *x, y: *y },
        )],
        ContextTarget::Ship(id) => {
            let Some(ship) = snapshot
                .ships
                .iter()
                .find(|ship| &ship.id == id && !ship.player)
            else {
                return Vec::new();
            };
            vec![
                option("Выбрать", true, ContextCommand::Select(id.clone())),
                send(
                    "Атаковать",
                    calm,
                    Action::StartCombat {
                        target_id: id.clone(),
                    },
                ),
                send(
                    "Курс к кораблю",
                    true,
                    Action::SetAutopilot {
                        x: ship.position.x.round() as i32,
                        y: ship.position.y.round() as i32,
                    },
                ),
            ]
        }
        ContextTarget::Body(id) => {
            let Some(body) = snapshot.bodies.iter().find(|body| &body.id == id) else {
                return Vec::new();
            };
            let landable = snapshot.location.landable_target_ids.contains(id);
            let landing_free = snapshot.location.pending_landing.is_none();
            vec![
                send(
                    "Посадка",
                    planning && landable && landing_free,
                    Action::RequestLanding {
                        target_id: id.clone(),
                    },
                ),
                send(
                    "Курс к телу",
                    true,
                    Action::SetAutopilot {
                        x: body.position.x.round() as i32,
                        y: body.position.y.round() as i32,
                    },
                ),
            ]
        }
        ContextTarget::JumpPoint(id) => {
            let Some(jump) = snapshot.jump_points.iter().find(|jump| &jump.id == id) else {
                return Vec::new();
            };
            vec![send(
                &format!("Прыжок в {}", jump.target_system_id),
                calm,
                Action::Hyperjump {
                    jump_point_id: id.clone(),
                },
            )]
        }
    }
}

/// Строки для показа из пунктов меню.
pub fn menu_items(options: &[ContextOption]) -> Vec<ContextItemView> {
    options
        .iter()
        .map(|option| ContextItemView {
            label: option.label.clone(),
            enabled: option.enabled,
        })
        .collect()
}

fn option(label: &str, enabled: bool, command: ContextCommand) -> ContextOption {
    ContextOption {
        label: label.to_string(),
        enabled,
        command,
    }
}

fn send(label: &str, enabled: bool, action: Action) -> ContextOption {
    option(label, enabled, ContextCommand::Send(action))
}
