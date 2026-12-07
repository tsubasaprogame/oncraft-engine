//! Намерения интерфейса → проверенные команды.
//!
//! ## Зачем слой между UI и `CommandRuntime`
//!
//! Кнопка может быть нажата на устаревшем кадре: активность уже сдали,
//! диалог закрылся, корабль-цель улетел. Отправлять такую команду — значит
//! получать отказ на каждое второе нажатие и путать игрока. Здесь намерение
//! сверяется со снапшотом до отправки: команда либо построена с валидными
//! id, либо возвращена понятная ошибка.
//!
//! ## Чего здесь нет
//!
//! Игровых правил. «Можно ли принять активность» уже посчитано ядром и лежит
//! в `canAccept`/`canTurnIn`; здесь только проверка, что UI не отправит то,
//! чего в снапшоте нет. Поля команд повторяют то, что читает `CommandGate`
//! моста: market — `targetId` + `quantity`, activity — `targetId`,
//! dialogue — `sessionId` + `choiceId`.

use std::fmt;

use oncraft_protocol::{
    RenderCommand, RenderCommandKind, RenderLocationKind, RenderSnapshot, RenderWorldPhase,
};

/// Что хочет сделать игрок. Payload-ы — id из последнего снапшота.
#[derive(Debug, Clone, PartialEq)]
pub enum Action {
    StartTurn,
    SetAutopilot {
        x: i32,
        y: i32,
    },
    Hyperjump {
        jump_point_id: String,
    },
    StartCombat {
        target_id: String,
    },
    EndCombat,
    SetWeaponTarget {
        slot_index: i32,
        target_id: String,
    },
    ClearWeaponTarget {
        slot_index: i32,
    },
    RequestLanding {
        target_id: String,
    },
    CompleteLanding {
        target_id: String,
    },
    Takeoff,
    EnterFacility {
        facility_id: String,
    },
    LeaveFacility,
    StartHubDialogue,
    ChooseDialogue {
        choice_id: String,
    },
    CloseDialogue,
    AcceptActivity {
        activity_id: String,
    },
    ChooseActivity {
        activity_id: String,
        choice_id: String,
    },
    TurnInActivity {
        activity_id: String,
    },
    BuyItem {
        template_id: String,
        quantity: i32,
    },
    SellItem {
        instance_id: String,
        quantity: i32,
    },
    Refuel,
}

/// Почему намерение нельзя превратить в команду.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum InputError {
    /// Состояние ещё не пришло: отправлять нечего.
    NoSnapshot,
    /// Действие допустимо только в `PLANNING`.
    WrongPhase { actual: RenderWorldPhase },
    /// Действие допустимо только на другом экране.
    WrongLocation {
        actual: RenderLocationKind,
        expected: &'static str,
    },
    /// В снапшоте нет нужной секции (диалог, бой, рынок).
    Unavailable(&'static str),
    /// Id, которого нет в снапшоте.
    Unknown { kind: &'static str, id: String },
    /// Ядро пометило действие недоступным.
    Disabled(&'static str),
    /// Количество должно быть положительным.
    InvalidQuantity(i32),
    /// Не хватает кредитов на покупку.
    InsufficientCredits { needed: i64, available: i64 },
}

impl fmt::Display for InputError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::NoSnapshot => write!(f, "no snapshot received yet"),
            Self::WrongPhase { actual } => {
                write!(f, "action requires PLANNING, state is {actual:?}")
            }
            Self::WrongLocation { actual, expected } => {
                write!(f, "action requires {expected}, state is {actual:?}")
            }
            Self::Unavailable(section) => write!(f, "{section} is not available"),
            Self::Unknown { kind, id } => write!(f, "unknown {kind}: {id}"),
            Self::Disabled(reason) => write!(f, "{reason}"),
            Self::InvalidQuantity(quantity) => {
                write!(f, "quantity must be positive, got {quantity}")
            }
            Self::InsufficientCredits { needed, available } => {
                write!(f, "needs {needed} credits, available {available}")
            }
        }
    }
}

impl std::error::Error for InputError {}

/// Построить команду с уже выданным id.
pub fn command_for(
    action: &Action,
    snapshot: &RenderSnapshot,
    command_id: String,
) -> Result<RenderCommand, InputError> {
    match action {
        Action::StartTurn => {
            require_planning(snapshot)?;
            Ok(RenderCommand::new(command_id, RenderCommandKind::StartTurn))
        }
        Action::SetAutopilot { x, y } => {
            require_location(snapshot, RenderLocationKind::Space, "SPACE")?;
            let mut command = RenderCommand::new(command_id, RenderCommandKind::SetAutopilot);
            command.x = Some(*x);
            command.y = Some(*y);
            Ok(command)
        }
        Action::Hyperjump { jump_point_id } => {
            require_location(snapshot, RenderLocationKind::Space, "SPACE")?;
            if !snapshot
                .jump_points
                .iter()
                .any(|jump| &jump.id == jump_point_id)
            {
                return Err(InputError::Unknown {
                    kind: "jump point",
                    id: jump_point_id.clone(),
                });
            }
            let mut command = RenderCommand::new(command_id, RenderCommandKind::Hyperjump);
            command.target_id = Some(jump_point_id.clone());
            Ok(command)
        }
        Action::StartCombat { target_id } => {
            require_planning(snapshot)?;
            require_other_ship(snapshot, target_id, "combat target")?;
            let mut command = RenderCommand::new(command_id, RenderCommandKind::StartCombat);
            command.target_id = Some(target_id.clone());
            Ok(command)
        }
        Action::EndCombat => {
            if snapshot.combat.is_none() {
                return Err(InputError::Unavailable("combat"));
            }
            Ok(RenderCommand::new(command_id, RenderCommandKind::EndCombat))
        }
        Action::SetWeaponTarget {
            slot_index,
            target_id,
        } => {
            if snapshot.combat.is_none() {
                return Err(InputError::Unavailable("combat"));
            }
            require_weapon_slot(snapshot, *slot_index)?;
            require_other_ship(snapshot, target_id, "weapon target")?;
            let mut command = RenderCommand::new(command_id, RenderCommandKind::SetWeaponTarget);
            command.slot_index = Some(*slot_index);
            command.target_id = Some(target_id.clone());
            Ok(command)
        }
        Action::ClearWeaponTarget { slot_index } => {
            if snapshot.combat.is_none() {
                return Err(InputError::Unavailable("combat"));
            }
            require_weapon_slot(snapshot, *slot_index)?;
            let mut command = RenderCommand::new(command_id, RenderCommandKind::ClearWeaponTarget);
            command.slot_index = Some(*slot_index);
            Ok(command)
        }
        Action::RequestLanding { target_id } => {
            require_planning(snapshot)?;
            require_location(snapshot, RenderLocationKind::Space, "SPACE")?;
            if snapshot.location.pending_landing.is_some() {
                return Err(InputError::Disabled("landing is already pending"));
            }
            if !snapshot
                .location
                .landable_target_ids
                .iter()
                .any(|candidate| candidate == target_id)
            {
                return Err(InputError::Unknown {
                    kind: "landing target",
                    id: target_id.clone(),
                });
            }
            let mut command = RenderCommand::new(command_id, RenderCommandKind::RequestLanding);
            command.target_id = Some(target_id.clone());
            Ok(command)
        }
        Action::CompleteLanding { target_id } => {
            require_planning(snapshot)?;
            let Some(pending) = &snapshot.location.pending_landing else {
                return Err(InputError::Unavailable("pending landing"));
            };
            if &pending.target_id != target_id {
                return Err(InputError::Unknown {
                    kind: "pending landing target",
                    id: target_id.clone(),
                });
            }
            let mut command = RenderCommand::new(command_id, RenderCommandKind::CompleteLanding);
            command.target_id = Some(target_id.clone());
            Ok(command)
        }
        Action::Takeoff => {
            // LWJGL отправляет TAKEOFF и из ангара: мост принимает взлёт с
            // PLANET и FACILITY. Клиент не должен быть строже эталона.
            if !matches!(
                snapshot.location.kind,
                RenderLocationKind::Planet | RenderLocationKind::Facility
            ) {
                return Err(InputError::WrongLocation {
                    actual: snapshot.location.kind,
                    expected: "PLANET or FACILITY",
                });
            }
            Ok(RenderCommand::new(command_id, RenderCommandKind::Takeoff))
        }
        Action::EnterFacility { facility_id } => {
            require_location(snapshot, RenderLocationKind::Planet, "PLANET")?;
            if !snapshot
                .location
                .facilities
                .iter()
                .any(|facility| &facility.id == facility_id)
            {
                return Err(InputError::Unknown {
                    kind: "facility",
                    id: facility_id.clone(),
                });
            }
            let mut command = RenderCommand::new(command_id, RenderCommandKind::EnterFacility);
            command.target_id = Some(facility_id.clone());
            Ok(command)
        }
        Action::LeaveFacility => {
            require_location(snapshot, RenderLocationKind::Facility, "FACILITY")?;
            Ok(RenderCommand::new(
                command_id,
                RenderCommandKind::LeaveFacility,
            ))
        }
        Action::StartHubDialogue => {
            require_location(snapshot, RenderLocationKind::Facility, "FACILITY")?;
            let current = snapshot
                .location
                .facility_id
                .as_deref()
                .ok_or(InputError::Unavailable("current facility"))?;
            let facility = snapshot
                .location
                .facilities
                .iter()
                .find(|facility| facility.id == current)
                .ok_or_else(|| InputError::Unknown {
                    kind: "facility",
                    id: current.to_string(),
                })?;
            if facility.hub_dialogue_id.is_none() {
                return Err(InputError::Disabled("facility has no hub dialogue"));
            }
            Ok(RenderCommand::new(
                command_id,
                RenderCommandKind::StartHubDialogue,
            ))
        }
        Action::ChooseDialogue { choice_id } => {
            let dialogue = snapshot
                .interaction
                .as_ref()
                .and_then(|interaction| interaction.dialogue.as_ref())
                .ok_or(InputError::Unavailable("dialogue"))?;
            let choice = dialogue
                .choices
                .iter()
                .find(|choice| &choice.id == choice_id)
                .ok_or_else(|| InputError::Unknown {
                    kind: "dialogue choice",
                    id: choice_id.clone(),
                })?;
            if !choice.enabled {
                return Err(InputError::Disabled("dialogue choice is disabled"));
            }
            let mut command = RenderCommand::new(command_id, RenderCommandKind::ChooseDialogue);
            command.session_id = Some(dialogue.session_id.clone());
            command.choice_id = Some(choice_id.clone());
            Ok(command)
        }
        Action::CloseDialogue => {
            let dialogue = snapshot
                .interaction
                .as_ref()
                .and_then(|interaction| interaction.dialogue.as_ref())
                .ok_or(InputError::Unavailable("dialogue"))?;
            let mut command = RenderCommand::new(command_id, RenderCommandKind::CloseDialogue);
            command.session_id = Some(dialogue.session_id.clone());
            Ok(command)
        }
        Action::AcceptActivity { activity_id } => {
            let activity = require_activity(snapshot, activity_id)?;
            if !activity.can_accept {
                return Err(InputError::Disabled("activity cannot be accepted"));
            }
            let mut command = RenderCommand::new(command_id, RenderCommandKind::AcceptActivity);
            command.target_id = Some(activity_id.clone());
            Ok(command)
        }
        Action::ChooseActivity {
            activity_id,
            choice_id,
        } => {
            let activity = require_activity(snapshot, activity_id)?;
            let choice = activity
                .choices
                .iter()
                .find(|choice| &choice.id == choice_id)
                .ok_or_else(|| InputError::Unknown {
                    kind: "activity choice",
                    id: choice_id.clone(),
                })?;
            if !choice.enabled {
                return Err(InputError::Disabled("activity choice is disabled"));
            }
            let mut command = RenderCommand::new(command_id, RenderCommandKind::ChooseActivity);
            command.target_id = Some(activity_id.clone());
            command.choice_id = Some(choice_id.clone());
            Ok(command)
        }
        Action::TurnInActivity { activity_id } => {
            let activity = require_activity(snapshot, activity_id)?;
            if !activity.can_turn_in {
                return Err(InputError::Disabled("activity cannot be turned in"));
            }
            let mut command = RenderCommand::new(command_id, RenderCommandKind::TurnInActivity);
            command.target_id = Some(activity_id.clone());
            Ok(command)
        }
        Action::BuyItem {
            template_id,
            quantity,
        } => {
            require_positive(*quantity)?;
            let interaction = require_interaction(snapshot)?;
            let market = interaction
                .market
                .as_ref()
                .ok_or(InputError::Unavailable("market"))?;
            let offer = market
                .offers
                .iter()
                .find(|offer| &offer.template_id == template_id)
                .ok_or_else(|| InputError::Unknown {
                    kind: "market offer",
                    id: template_id.clone(),
                })?;
            if !offer.can_buy {
                return Err(InputError::Disabled("offer cannot be bought"));
            }
            if let Some(stock) = offer.stock {
                if *quantity > stock {
                    return Err(InputError::Disabled("not enough stock"));
                }
            }
            let needed = offer.price.saturating_mul(i64::from(*quantity));
            if needed > interaction.credits {
                return Err(InputError::InsufficientCredits {
                    needed,
                    available: interaction.credits,
                });
            }
            let mut command = RenderCommand::new(command_id, RenderCommandKind::BuyMarketItem);
            command.target_id = Some(template_id.clone());
            command.quantity = Some(*quantity);
            Ok(command)
        }
        Action::SellItem {
            instance_id,
            quantity,
        } => {
            require_positive(*quantity)?;
            let interaction = require_interaction(snapshot)?;
            let market = interaction
                .market
                .as_ref()
                .ok_or(InputError::Unavailable("market"))?;
            if !market
                .offers
                .iter()
                .any(|offer| offer.sellable_instance_ids.contains(instance_id))
            {
                return Err(InputError::Unknown {
                    kind: "sellable instance",
                    id: instance_id.clone(),
                });
            }
            let mut command = RenderCommand::new(command_id, RenderCommandKind::SellMarketItem);
            command.target_id = Some(instance_id.clone());
            command.quantity = Some(*quantity);
            Ok(command)
        }
        Action::Refuel => {
            let interaction = require_interaction(snapshot)?;
            let fuel = interaction.fuel.ok_or(InputError::Unavailable("fuel"))?;
            if !fuel.can_refuel {
                return Err(InputError::Disabled(
                    "refuel needs a spaceport and a tank that is not full",
                ));
            }
            if fuel.refuel_cost > interaction.credits {
                return Err(InputError::InsufficientCredits {
                    needed: fuel.refuel_cost,
                    available: interaction.credits,
                });
            }
            Ok(RenderCommand::new(command_id, RenderCommandKind::Refuel))
        }
    }
}

fn require_planning(snapshot: &RenderSnapshot) -> Result<(), InputError> {
    if snapshot.world_phase != RenderWorldPhase::Planning {
        return Err(InputError::WrongPhase {
            actual: snapshot.world_phase,
        });
    }
    Ok(())
}

fn require_location(
    snapshot: &RenderSnapshot,
    expected: RenderLocationKind,
    name: &'static str,
) -> Result<(), InputError> {
    if snapshot.location.kind != expected {
        return Err(InputError::WrongLocation {
            actual: snapshot.location.kind,
            expected: name,
        });
    }
    Ok(())
}

fn require_interaction(
    snapshot: &RenderSnapshot,
) -> Result<&oncraft_protocol::RenderInteraction, InputError> {
    snapshot
        .interaction
        .as_ref()
        .ok_or(InputError::Unavailable("interaction"))
}

fn require_activity<'a>(
    snapshot: &'a RenderSnapshot,
    activity_id: &str,
) -> Result<&'a oncraft_protocol::RenderActivitySummary, InputError> {
    let interaction = require_interaction(snapshot)?;
    interaction
        .activities
        .iter()
        .find(|activity| activity.activity_id == activity_id)
        .ok_or_else(|| InputError::Unknown {
            kind: "activity",
            id: activity_id.to_string(),
        })
}

fn player_ship(snapshot: &RenderSnapshot) -> Result<&oncraft_protocol::RenderShip, InputError> {
    snapshot
        .ships
        .iter()
        .find(|ship| ship.player)
        .ok_or(InputError::Unavailable("player ship"))
}

fn require_weapon_slot(snapshot: &RenderSnapshot, slot_index: i32) -> Result<(), InputError> {
    let player = player_ship(snapshot)?;
    if !player
        .weapons
        .iter()
        .any(|weapon| weapon.slot_index == slot_index)
    {
        return Err(InputError::Unknown {
            kind: "weapon slot",
            id: slot_index.to_string(),
        });
    }
    Ok(())
}

fn require_other_ship(
    snapshot: &RenderSnapshot,
    target_id: &str,
    kind: &'static str,
) -> Result<(), InputError> {
    let target = snapshot
        .ships
        .iter()
        .find(|ship| ship.id == target_id)
        .ok_or_else(|| InputError::Unknown {
            kind,
            id: target_id.to_string(),
        })?;
    if target.player {
        return Err(InputError::Disabled("target must not be the player ship"));
    }
    Ok(())
}

fn require_positive(quantity: i32) -> Result<(), InputError> {
    if quantity <= 0 {
        return Err(InputError::InvalidQuantity(quantity));
    }
    Ok(())
}
