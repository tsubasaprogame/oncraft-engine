//! Исходящие команды клиента: идентификаторы, лимит и подтверждения.
//!
//! ## Почему отдельный тип
//!
//! Команду нельзя отправить дважды и нельзя потерять её подтверждение.
//! Если идентификаторы выдаёт каждый вызывающий, рано или поздно появится
//! повтор после переподключения: сервер начнёт `sequence` заново, а старый
//! ACK подтвердит новую команду. Поэтому идентификатор содержит поколение
//! соединения и монотонный счётчик.
//!
//! ## Почему на входе время, а не `Instant`
//!
//! Таймаут подтверждения проверяется по времени вызывающего, а не по
//! внутренним часам: тест должен уметь проверить «команда истекла» без
//! `sleep`. Игровая симуляция эти часы не использует.

use std::collections::BTreeMap;
use std::fmt;

use oncraft_protocol::{RenderCommand, RenderCommandKind};

/// Предел ожидающих подтверждения команд.
///
/// То же значение, что у `CommandGate` в мосте: очередь не должна расти
/// бесконечно, если сервер перестал отвечать.
pub const MAX_PENDING_COMMANDS: usize = 1024;

/// Почему команду нельзя принять в очередь.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SubmitError {
    /// Очередь заполнена: подтверждение некуда положить.
    QueueFull,
    /// Команда с таким id уже ждёт подтверждения.
    DuplicateId,
}

impl fmt::Display for SubmitError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::QueueFull => write!(f, "pending command queue is full"),
            Self::DuplicateId => write!(f, "command id is already pending"),
        }
    }
}

impl std::error::Error for SubmitError {}

/// Команда, ждущая подтверждения.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PendingCommand {
    pub kind: RenderCommandKind,
    /// Время отправки в миллисекундах монотонных часов вызывающего.
    pub issued_at_ms: u64,
}

/// Единственный источник исходящих команд.
#[derive(Debug, Clone, Default)]
pub struct CommandRuntime {
    generation: u64,
    next_sequence: u64,
    pending: BTreeMap<String, PendingCommand>,
}

impl CommandRuntime {
    pub fn new() -> Self {
        Self::default()
    }

    /// Поколение соединения: входит в id каждой команды.
    pub fn generation(&self) -> u64 {
        self.generation
    }

    /// Начать новое соединение: старые ожидания к нему не относятся.
    pub fn begin_connection(&mut self) -> u64 {
        self.generation += 1;
        self.next_sequence = 0;
        self.pending.clear();
        self.generation
    }

    pub fn pending_count(&self) -> usize {
        self.pending.len()
    }

    /// Идентификаторы в стабильном порядке — для диагностики и тестов.
    pub fn pending_ids(&self) -> Vec<String> {
        self.pending.keys().cloned().collect()
    }

    /// Создать команду с уникальным id и поставить её в ожидание.
    pub fn issue(
        &mut self,
        kind: RenderCommandKind,
        now_ms: u64,
    ) -> Result<RenderCommand, SubmitError> {
        self.issue_with(now_ms, |command_id| RenderCommand::new(command_id, kind))
    }

    /// Создать команду с payload-ом, собранным замыканием.
    ///
    /// Замыкание получает уже выданный уникальный id: вызывающий не может
    /// переиспользовать чужой. Команда регистрируется под этим id, поэтому
    /// подмена id внутри замыкания не пройдёт молча.
    pub fn issue_with<F>(&mut self, now_ms: u64, build: F) -> Result<RenderCommand, SubmitError>
    where
        F: FnOnce(String) -> RenderCommand,
    {
        if self.pending.len() >= MAX_PENDING_COMMANDS {
            return Err(SubmitError::QueueFull);
        }
        let command_id = format!("{}-{}", self.generation, self.next_sequence);
        self.next_sequence += 1;
        let command = build(command_id);
        self.register(&command, now_ms)?;
        Ok(command)
    }

    /// Поставить в ожидание команду, собранную вызывающим.
    ///
    /// Повторный id отклоняется: два одинаковых id делают ACK
    /// неоднозначным, а повторную отправку — неотличимой от первой.
    pub fn register(&mut self, command: &RenderCommand, now_ms: u64) -> Result<(), SubmitError> {
        if self.pending.len() >= MAX_PENDING_COMMANDS {
            return Err(SubmitError::QueueFull);
        }
        if self.pending.contains_key(&command.command_id) {
            return Err(SubmitError::DuplicateId);
        }
        self.pending.insert(
            command.command_id.clone(),
            PendingCommand {
                kind: command.kind,
                issued_at_ms: now_ms,
            },
        );
        Ok(())
    }

    /// Обработать подтверждение. `None` — ACK на неизвестную команду.
    ///
    /// Повторный ACK тоже вернёт `None`: команда уже снята с ожидания,
    /// и повторно «подтверждать» её UI не должен.
    pub fn acknowledge(&mut self, command_id: &str) -> Option<PendingCommand> {
        self.pending.remove(command_id)
    }

    /// Убрать команды, не подтверждённые за `timeout_ms`.
    ///
    /// Возвращает истёкшие команды в порядке id: вызывающий показывает
    /// их как ошибку, а не отправляет повторно автоматически.
    pub fn expire(&mut self, now_ms: u64, timeout_ms: u64) -> Vec<(String, PendingCommand)> {
        let expired_ids: Vec<String> = self
            .pending
            .iter()
            .filter(|(_, pending)| now_ms.saturating_sub(pending.issued_at_ms) >= timeout_ms)
            .map(|(id, _)| id.clone())
            .collect();
        expired_ids
            .into_iter()
            .filter_map(|id| self.pending.remove(&id).map(|pending| (id, pending)))
            .collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn generated_ids_are_unique_and_carry_the_generation() {
        let mut runtime = CommandRuntime::new();
        runtime.begin_connection();
        let first = runtime.issue(RenderCommandKind::StartTurn, 0).unwrap();
        let second = runtime.issue(RenderCommandKind::EndCombat, 0).unwrap();

        assert_eq!("1-0", first.command_id);
        assert_eq!("1-1", second.command_id);
        assert_eq!(2, runtime.pending_count());
    }

    #[test]
    fn reconnect_resets_sequence_and_drops_pending() {
        let mut runtime = CommandRuntime::new();
        runtime.begin_connection();
        runtime.issue(RenderCommandKind::StartTurn, 0).unwrap();
        runtime.begin_connection();

        assert_eq!(2, runtime.generation());
        assert_eq!(0, runtime.pending_count());
        let fresh = runtime.issue(RenderCommandKind::StartTurn, 0).unwrap();
        assert_eq!("2-0", fresh.command_id);
    }

    #[test]
    fn queue_is_bounded() {
        let mut runtime = CommandRuntime::new();
        for _ in 0..MAX_PENDING_COMMANDS {
            runtime.issue(RenderCommandKind::StartTurn, 0).unwrap();
        }
        assert_eq!(
            Err(SubmitError::QueueFull),
            runtime.issue(RenderCommandKind::StartTurn, 0)
        );
    }

    #[test]
    fn duplicate_registration_is_rejected() {
        let mut runtime = CommandRuntime::new();
        let command = RenderCommand::new("same-id", RenderCommandKind::StartTurn);
        runtime.register(&command, 0).unwrap();
        assert_eq!(Err(SubmitError::DuplicateId), runtime.register(&command, 0));
    }

    #[test]
    fn acknowledgement_removes_only_its_command() {
        let mut runtime = CommandRuntime::new();
        let first = runtime.issue(RenderCommandKind::StartTurn, 0).unwrap();
        let second = runtime.issue(RenderCommandKind::EndCombat, 0).unwrap();

        let acknowledged = runtime.acknowledge(&first.command_id).unwrap();
        assert_eq!(RenderCommandKind::StartTurn, acknowledged.kind);
        assert_eq!(vec![second.command_id.clone()], runtime.pending_ids());

        assert!(
            runtime.acknowledge(&first.command_id).is_none(),
            "no replay"
        );
        assert!(runtime.acknowledge("never-sent").is_none());
    }

    #[test]
    fn expiry_is_determined_by_the_supplied_clock() {
        let mut runtime = CommandRuntime::new();
        let old = runtime.issue(RenderCommandKind::StartTurn, 1_000).unwrap();
        let fresh = runtime.issue(RenderCommandKind::EndCombat, 2_000).unwrap();

        let expired = runtime.expire(2_500, 1_000);
        assert_eq!(1, expired.len());
        assert_eq!(old.command_id, expired[0].0);
        assert_eq!(vec![fresh.command_id], runtime.pending_ids());
    }

    #[test]
    fn nothing_expires_before_the_timeout() {
        let mut runtime = CommandRuntime::new();
        runtime.issue(RenderCommandKind::StartTurn, 1_000).unwrap();
        assert!(runtime.expire(1_999, 1_000).is_empty());
        assert_eq!(1, runtime.pending_count());
    }
}
