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
//! отбрасывается.

use std::collections::VecDeque;

use oncraft_protocol::{RenderCommand, RenderServerMessage, RenderSnapshotDelta};

use crate::interpolation::SnapshotState;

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
    /// Сервер сообщил об ошибке протокола.
    ProtocolError { code: String, message: String },
}

/// Предел ожидающих подтверждения команд.
///
/// То же значение, что у `CommandGate` в мосте: очередь не должна расти
/// бесконечно, если сервер перестал отвечать.
pub const MAX_PENDING_ACKS: usize = 1024;

/// Состояние клиента, не зависящее от транспорта.
#[derive(Debug)]
pub struct ClientRuntime {
    state: Option<SnapshotState>,
    previous: Option<SnapshotState>,
    generation: u64,
    pending: VecDeque<String>,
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
            generation: 0,
            pending: VecDeque::new(),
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
        self.generation
    }

    /// Сколько команд ждёт подтверждения.
    pub fn pending_count(&self) -> usize {
        self.pending.len()
    }

    /// Начать новое соединение.
    ///
    /// Состояние не сбрасывается: мир остаётся на экране, пока не придёт
    /// первый снапшот нового соединения. Сбрасывается только ожидание
    /// подтверждений — старые команды к новому соединению не относятся.
    pub fn begin_connection(&mut self) {
        self.generation += 1;
        self.pending.clear();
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
            RenderServerMessage::CommandAck(ack) => {
                self.pending.retain(|id| id != &ack.command_id);
                RuntimeEvent::Acknowledged {
                    command_id: ack.command_id,
                    accepted: ack.accepted,
                }
            }
            RenderServerMessage::ProtocolError(error) => RuntimeEvent::ProtocolError {
                // Код уже строка на проводе: `Debug` добавил бы кавычки
                // и превратил бы `INVALID_MESSAGE` в `"INVALID_MESSAGE"`.
                code: error.code,
                message: error.message,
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

    /// Зарегистрировать отправляемую команду.
    ///
    /// Возвращает `false`, если очередь уже заполнена: команду нельзя
    /// отправлять, иначе её подтверждение никогда не поместится в очередь.
    pub fn register_command(&mut self, command: &RenderCommand) -> bool {
        if self.pending.len() >= MAX_PENDING_ACKS {
            return false;
        }
        self.pending.push_back(command.command_id.clone());
        true
    }
}
