//! Рантайм клиента: приём сообщений и очередь команд.
//!
//! ## Почему без сокета
//!
//! Сокет — дело `oncraft-native`. Здесь живёт то, что можно проверить
//! без сети: как сообщения превращаются в состояние, как учитываются
//! подтверждения и что делать с дельтой на чужую базу.
//!
//! ## Поколение соединения
//!
//! При переподключении сервер начинает `sequence` заново. Без счётчика
//! поколений старая дельта с тем же номером применилась бы к новому
//! состоянию — и картинка тихо разъехалась бы. Поэтому каждая смена
//! соединения увеличивает `generation`, а сообщение из старой генерации
//! отбрасывается. Поколение и очередь команд живут в [`CommandRuntime`]:
//! это единственное место, где выдаются id и снимаются подтверждения.

use std::fmt;

use oncraft_protocol::{
    CommandAck, RenderCommand, RenderCommandKind, RenderServerMessage, RenderSnapshotDelta,
};

use crate::commands::{CommandRuntime, SubmitError};
use crate::input::{command_for, Action, InputError};
use crate::interpolation::SnapshotState;

/// Совместимый псевдоним: предел очереди тот же, что у `CommandGate` моста.
pub const MAX_PENDING_ACKS: usize = crate::commands::MAX_PENDING_COMMANDS;

/// Почему намерение не превратилось в отправленную команду.
#[derive(Debug, Clone, PartialEq)]
pub enum ActionError {
    /// Намерение не соответствует текущему снапшоту.
    Input(InputError),
    /// Команду нельзя поставить в очередь.
    Queue(SubmitError),
}

impl fmt::Display for ActionError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Input(error) => write!(f, "{error}"),
            Self::Queue(error) => write!(f, "{error}"),
        }
    }
}

impl std::error::Error for ActionError {}

/// Что произошло при разборе сообщения.
#[derive(Debug, Clone, PartialEq)]
pub enum RuntimeEvent {
    /// Пришёл полный снапшот: состояние заменено.
    Snapshot { sequence: i64, tick: i64 },
    /// Пришла дельта и применилась.
    DeltaApplied { sequence: i64 },
    /// Дельта относится к другой базе: состояние не менялось.
    DeltaRejected { base: i64, expected: i64 },
    /// Подтверждение команды.
    Acknowledged { command_id: String, accepted: bool },
    /// ACK на команду, которой нет в ожидании: повтор или чужое соединение.
    AckUnknown { command_id: String },
    /// Сервер сообщил об ошибке протокола.
    ProtocolError { code: String, message: String },
}

/// Состояние клиента, не зависящее от транспорта.
#[derive(Debug)]
pub struct ClientRuntime {
    state: Option<SnapshotState>,
    previous: Option<SnapshotState>,
    commands: CommandRuntime,
}

impl Default for ClientRuntime {
    fn default() -> Self {
        Self::new()
    }
}

impl ClientRuntime {
    pub fn new() -> Self {
        Self {
            state: None,
            previous: None,
            commands: CommandRuntime::new(),
        }
    }

    /// Текущее состояние, если оно уже есть.
    pub fn state(&self) -> Option<&SnapshotState> {
        self.state.as_ref()
    }

    /// Предыдущее состояние — база для интерполяции.
    pub fn previous(&self) -> Option<&SnapshotState> {
        self.previous.as_ref()
    }

    /// Номер поколения соединения.
    pub fn generation(&self) -> u64 {
        self.commands.generation()
    }

    /// Сколько команд ждёт подтверждения.
    pub fn pending_count(&self) -> usize {
        self.commands.pending_count()
    }

    /// Начать новое соединение.
    ///
    /// Состояние не сбрасывается: мир остаётся на экране, пока не придёт
    /// первый снапшот нового соединения. Сбрасывается только ожидание
    /// подтверждений — старые команды к новому соединению не относятся.
    pub fn begin_connection(&mut self) {
        self.commands.begin_connection();
    }

    /// Создать команду с уникальным id и поставить её в ожидание.
    pub fn issue_command(
        &mut self,
        kind: RenderCommandKind,
        now_ms: u64,
    ) -> Result<RenderCommand, SubmitError> {
        self.commands.issue(kind, now_ms)
    }

    /// Создать команду с payload-ом, собранным замыканием.
    ///
    /// Идентификатор выдаёт `CommandRuntime`; замыкание не может подменить id
    /// так, чтобы команда не попала в ожидание подтверждения.
    pub fn issue_with<F>(&mut self, now_ms: u64, build: F) -> Result<RenderCommand, SubmitError>
    where
        F: FnOnce(String) -> RenderCommand,
    {
        self.commands.issue_with(now_ms, build)
    }

    /// Поставить в ожидание уже собранную команду.
    pub fn register_command(
        &mut self,
        command: &RenderCommand,
        now_ms: u64,
    ) -> Result<(), SubmitError> {
        self.commands.register(command, now_ms)
    }

    /// Превратить намерение интерфейса в проверенную команду и поставить её
    /// в ожидание.
    ///
    /// Снапшот не клонируется: проверка читает состояние под тем же
    /// владением, что и очередь команд, но это разные поля `ClientRuntime`.
    pub fn issue_action(
        &mut self,
        action: &Action,
        now_ms: u64,
    ) -> Result<RenderCommand, ActionError> {
        let template = {
            let state = self
                .state
                .as_ref()
                .ok_or(ActionError::Input(InputError::NoSnapshot))?;
            command_for(action, &state.snapshot, String::new()).map_err(ActionError::Input)?
        };
        self.commands
            .issue_with(now_ms, |command_id| {
                let mut command = template.clone();
                command.command_id = command_id;
                command
            })
            .map_err(ActionError::Queue)
    }

    /// Снять истёкшие ожидания. Возвращает id в стабильном порядке.
    pub fn expire_commands(&mut self, now_ms: u64, timeout_ms: u64) -> Vec<String> {
        self.commands
            .expire(now_ms, timeout_ms)
            .into_iter()
            .map(|(id, _)| id)
            .collect()
    }

    /// Разобрать серверное сообщение.
    pub fn accept(&mut self, message: RenderServerMessage) -> RuntimeEvent {
        match message {
            RenderServerMessage::Snapshot(snapshot) => {
                let event = RuntimeEvent::Snapshot {
                    sequence: snapshot.sequence,
                    tick: snapshot.tick,
                };
                self.previous = self.state.take();
                self.state = Some(SnapshotState::from_full(snapshot));
                event
            }
            RenderServerMessage::SnapshotDelta(delta) => self.apply_delta(&delta),
            RenderServerMessage::CommandAck(ack) => self.acknowledge(&ack),
            RenderServerMessage::ProtocolError(error) => RuntimeEvent::ProtocolError {
                // Код уже строка на проводе: `Debug` добавил бы кавычки
                // и превратил бы `INVALID_MESSAGE` в `"INVALID_MESSAGE"`.
                code: error.code,
                message: error.message,
            },
        }
    }

    fn acknowledge(&mut self, ack: &CommandAck) -> RuntimeEvent {
        match self.commands.acknowledge(&ack.command_id) {
            Some(_) => RuntimeEvent::Acknowledged {
                command_id: ack.command_id.clone(),
                accepted: ack.accepted,
            },
            None => RuntimeEvent::AckUnknown {
                command_id: ack.command_id.clone(),
            },
        }
    }

    fn apply_delta(&mut self, delta: &RenderSnapshotDelta) -> RuntimeEvent {
        let Some(state) = self.state.as_mut() else {
            // Дельта без базы: применять не к чему. Ждём полный снапшот.
            return RuntimeEvent::DeltaRejected {
                base: delta.base_sequence,
                expected: -1,
            };
        };
        let expected = state.sequence;
        if state.apply_delta(delta) {
            RuntimeEvent::DeltaApplied {
                sequence: delta.sequence,
            }
        } else {
            RuntimeEvent::DeltaRejected {
                base: delta.base_sequence,
                expected,
            }
        }
    }
}
