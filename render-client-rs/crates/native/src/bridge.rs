//! TCP-транспорт до `:render-bridge`.
//!
//! ## Что здесь, а что в `client-core`
//!
//! Сокет, поток чтения и переподключение живут здесь. Решения о состоянии —
//! «применять ли дельту», «что делать с подтверждением» — принимает
//! [`ClientRuntime`] из `client-core`: транспорт не должен знать правил.
//!
//! ## Почему чтение в отдельном потоке
//!
//! Мост присылает снапшот сам, не по запросу. Если читать в вызывающем
//! потоке, клиент не сможет ни отправить команду, ни отреагировать на
//! нажатие, пока не придёт следующий пакет. Поток-читатель владеет своей
//! половиной соединения; запись идёт из вызывающего потока под отдельной
//! блокировкой.
//!
//! ## Переподключение и поколения
//!
//! При разрыве сервер начинает `sequence` заново. [`NativeSession`] хранит
//! поколение: каждый `connect` увеличивает счётчик и очищает ожидания
//! подтверждений. Команды получают id с префиксом поколения, поэтому ACK
//! старого соединения не может подтвердить команду нового.

use std::collections::VecDeque;
use std::io::{self, Read, Write};
use std::net::{Shutdown, SocketAddr, TcpStream, ToSocketAddrs};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use oncraft_client_core::commands::SubmitError;
use oncraft_client_core::runtime::{ActionError, ClientRuntime, RuntimeEvent};
use oncraft_client_core::{Action, SnapshotState};
use oncraft_protocol::{
    decode_server_line, encode_command_line, CommandAck, JsonLinesDecoder, RenderCommandKind,
    RenderLocationKind, RenderMessageType, RenderServerMessage, RenderSnapshot, RenderWorldPhase,
};

/// Размер порции чтения. Лимит сообщения (8 MiB) проверяет декодер;
/// чанк лишь ограничивает память одного `read`.
const READ_CHUNK: usize = 64 * 1024;

/// Сколько ждать TCP-соединения.
pub const CONNECT_TIMEOUT: Duration = Duration::from_secs(3);

/// Ошибка отправки команды.
#[derive(Debug)]
pub enum SendError {
    /// Очередь подтверждений заполнена: отправлять нельзя.
    PendingQueueFull,
    /// Команда отклонена очередью (например, повтор id).
    Rejected(String),
    /// Команду не удалось сериализовать.
    Encoding(String),
    /// Сокет закрылся.
    Io(io::Error),
}

impl std::fmt::Display for SendError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::PendingQueueFull => write!(f, "pending acknowledgement queue is full"),
            Self::Rejected(detail) => write!(f, "command rejected: {detail}"),
            Self::Encoding(detail) => write!(f, "command encoding failed: {detail}"),
            Self::Io(error) => write!(f, "write failed: {error}"),
        }
    }
}

impl std::error::Error for SendError {}

impl From<oncraft_protocol::ProtocolError> for SendError {
    fn from(error: oncraft_protocol::ProtocolError) -> Self {
        Self::Encoding(error.to_string())
    }
}

/// Состояние, общее для всех соединений сессии и потока чтения.
struct Shared {
    runtime: Mutex<ClientRuntime>,
    last_event: Mutex<Option<RuntimeEvent>>,
    /// ACK queue for the window title/acceptance; `last_event` can be
    /// overwritten by the next snapshot before the frame polls it.
    acks: Mutex<VecDeque<CommandAck>>,
    last_error: Mutex<Option<String>>,
    received: AtomicU64,
    closed: AtomicBool,
    stop: AtomicBool,
}

impl Shared {
    fn new() -> Self {
        Self {
            runtime: Mutex::new(ClientRuntime::new()),
            last_event: Mutex::new(None),
            acks: Mutex::new(VecDeque::new()),
            last_error: Mutex::new(None),
            received: AtomicU64::new(0),
            closed: AtomicBool::new(false),
            stop: AtomicBool::new(false),
        }
    }
}

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    // Отравленный mutex после паники читателя не должен валить вызывающего:
    // состояние остаётся читаемым, а ошибка уже записана в `last_error`.
    mutex
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// Сессия: переживает переподключения, держит поколение и состояние.
pub struct NativeSession {
    shared: Arc<Shared>,
    generation: u64,
}

impl Default for NativeSession {
    fn default() -> Self {
        Self::new()
    }
}

impl NativeSession {
    pub fn new() -> Self {
        Self {
            shared: Arc::new(Shared::new()),
            generation: 0,
        }
    }

    /// Номер текущего поколения соединения.
    pub fn generation(&self) -> u64 {
        self.generation
    }

    pub fn received(&self) -> u64 {
        self.shared.received.load(Ordering::SeqCst)
    }

    /// Последний известный снапшот, если он уже пришёл.
    pub fn snapshot(&self) -> Option<SnapshotState> {
        lock(&self.shared.runtime).state().cloned()
    }

    pub fn summary(&self) -> Option<BridgeSummary> {
        let runtime = lock(&self.shared.runtime);
        runtime
            .state()
            .map(|state| BridgeSummary::from_snapshot(&state.snapshot))
    }

    pub fn last_error(&self) -> Option<String> {
        lock(&self.shared.last_error).clone()
    }

    /// Подключиться к мосту. Каждый вызов — новое поколение.
    pub fn connect(
        &mut self,
        host: &str,
        port: u16,
        timeout: Duration,
    ) -> io::Result<BridgeClient> {
        let address = resolve(host, port)?;
        let stream = TcpStream::connect_timeout(&address, timeout)?;
        stream.set_nodelay(true)?;

        self.generation += 1;
        {
            let mut runtime = lock(&self.shared.runtime);
            runtime.begin_connection();
        }

        let reader_stream = stream.try_clone()?;
        let shared = Arc::clone(&self.shared);
        shared.closed.store(false, Ordering::SeqCst);
        shared.stop.store(false, Ordering::SeqCst);
        let reader = thread::Builder::new()
            .name("oncraft-native-reader".to_string())
            .spawn(move || read_loop(reader_stream, shared))?;

        Ok(BridgeClient {
            shared: Arc::clone(&self.shared),
            writer: stream,
            reader: Some(reader),
            generation: self.generation,
        })
    }
}

fn queue_error(error: SubmitError) -> SendError {
    match error {
        SubmitError::QueueFull => SendError::PendingQueueFull,
        SubmitError::DuplicateId => SendError::Rejected(error.to_string()),
    }
}

fn action_error(error: ActionError) -> SendError {
    match error {
        ActionError::Input(error) => SendError::Rejected(error.to_string()),
        ActionError::Queue(error) => queue_error(error),
    }
}

/// Клиентское время для таймаута ACK.
///
/// Это не игровое время: симуляция и реплей его не видят. Задача одна —
/// отличить «команда ждёт секунду» от «команда ждёт минуту».
fn now_ms() -> u64 {
    use std::time::{SystemTime, UNIX_EPOCH};
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|elapsed| elapsed.as_millis() as u64)
        .unwrap_or(0)
}

fn resolve(host: &str, port: u16) -> io::Result<SocketAddr> {
    (host, port)
        .to_socket_addrs()?
        .next()
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "host resolved to no address"))
}

/// Одно соединение с мостом.
pub struct BridgeClient {
    shared: Arc<Shared>,
    writer: TcpStream,
    reader: Option<JoinHandle<()>>,
    generation: u64,
}

impl BridgeClient {
    pub fn generation(&self) -> u64 {
        self.generation
    }

    pub fn received(&self) -> u64 {
        self.shared.received.load(Ordering::SeqCst)
    }

    pub fn closed(&self) -> bool {
        self.shared.closed.load(Ordering::SeqCst)
    }

    pub fn pending_count(&self) -> usize {
        lock(&self.shared.runtime).pending_count()
    }

    pub fn last_event(&self) -> Option<RuntimeEvent> {
        lock(&self.shared.last_event).clone()
    }

    pub fn last_error(&self) -> Option<String> {
        lock(&self.shared.last_error).clone()
    }

    /// Забрать ACK конкретной команды из очереди соединения.
    ///
    /// `last_event` перезаписывается каждым снапшотом, поэтому подтверждение
    /// нужно читать из очереди, а не из последнего события.
    pub fn take_ack(&self, command_id: &str) -> Option<CommandAck> {
        let mut acks = lock(&self.shared.acks);
        let position = acks.iter().position(|ack| ack.command_id == command_id)?;
        acks.remove(position)
    }

    pub fn summary(&self) -> Option<BridgeSummary> {
        let runtime = lock(&self.shared.runtime);
        runtime
            .state()
            .map(|state| BridgeSummary::from_snapshot(&state.snapshot))
    }

    /// Отправить команду и запомнить её в ожидании подтверждения.
    ///
    /// Идентификатор включает поколение: после переподключения ACK старого
    /// соединения не совпадёт с новой командой.
    pub fn send(&mut self, kind: RenderCommandKind) -> Result<String, SendError> {
        let command = lock(&self.shared.runtime)
            .issue_command(kind, now_ms())
            .map_err(queue_error)?;
        self.write_command(&command)
    }

    /// Отправить намерение интерфейса, сверенное со снапшотом.
    pub fn send_action(&mut self, action: &Action) -> Result<String, SendError> {
        let command = lock(&self.shared.runtime)
            .issue_action(action, now_ms())
            .map_err(action_error)?;
        self.write_command(&command)
    }

    fn write_command(
        &mut self,
        command: &oncraft_protocol::RenderCommand,
    ) -> Result<String, SendError> {
        let line = encode_command_line(command)?;
        self.writer
            .write_all(line.as_bytes())
            .and_then(|_| self.writer.write_all(b"\n"))
            .and_then(|_| self.writer.flush())
            .map_err(SendError::Io)?;
        Ok(command.command_id.clone())
    }

    /// Закрыть соединение и дождаться потока чтения.
    ///
    /// Порядок важен: сначала `shutdown`, иначе `join` будет ждать, пока
    /// мост пришлёт следующий пакет.
    pub fn shutdown(mut self) {
        self.stop_and_join();
    }

    fn stop_and_join(&mut self) {
        self.shared.stop.store(true, Ordering::SeqCst);
        let _ = self.writer.shutdown(Shutdown::Both);
        if let Some(reader) = self.reader.take() {
            let _ = reader.join();
        }
    }
}

impl Drop for BridgeClient {
    fn drop(&mut self) {
        self.stop_and_join();
    }
}

fn read_loop(mut stream: TcpStream, shared: Arc<Shared>) {
    let mut decoder = JsonLinesDecoder::new();
    let mut chunk = vec![0u8; READ_CHUNK];

    loop {
        if shared.stop.load(Ordering::SeqCst) {
            break;
        }
        let read = match stream.read(&mut chunk) {
            Ok(0) => break,
            Ok(read) => read,
            Err(error) if error.kind() == io::ErrorKind::Interrupted => continue,
            Err(error) => {
                record_error(&shared, format!("read failed: {error}"));
                break;
            }
        };
        match decoder.push(&chunk[..read]) {
            Ok(messages) => {
                for message in messages {
                    handle_message(&shared, message);
                    shared.received.fetch_add(1, Ordering::SeqCst);
                }
            }
            Err(error) => {
                // Соединение непригодно: частичный снапшот наружу не отдаём.
                record_error(&shared, error.to_string());
                break;
            }
        }
    }

    shared.closed.store(true, Ordering::SeqCst);
}

fn handle_message(shared: &Shared, message: RenderServerMessage) {
    if let RenderServerMessage::CommandAck(ack) = &message {
        let mut acks = lock(&shared.acks);
        if acks.len() >= 1024 {
            acks.pop_front();
        }
        acks.push_back(ack.clone());
    }
    let event = lock(&shared.runtime).accept(message);
    *lock(&shared.last_event) = Some(event);
}

fn record_error(shared: &Shared, message: String) {
    *lock(&shared.last_error) = Some(message);
}

/// Краткая сводка состояния для CLI и диагностики.
#[derive(Debug, Clone, PartialEq)]
pub struct BridgeSummary {
    pub sequence: i64,
    pub tick: i64,
    pub system_id: String,
    pub world_phase: RenderWorldPhase,
    pub location_kind: RenderLocationKind,
    pub planet_id: Option<String>,
    pub facility_id: Option<String>,
    pub ships: usize,
    pub bodies: usize,
    pub player: Option<PlayerSummary>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct PlayerSummary {
    pub id: String,
    pub name: Option<String>,
    pub position_x: f32,
    pub position_y: f32,
    pub hull_hp: i32,
    pub max_hull_hp: i32,
}

impl BridgeSummary {
    pub fn from_snapshot(snapshot: &RenderSnapshot) -> Self {
        let player = snapshot
            .ships
            .iter()
            .find(|ship| ship.player)
            .map(|ship| PlayerSummary {
                id: ship.id.clone(),
                name: snapshot
                    .interaction
                    .as_ref()
                    .and_then(|interaction| interaction.player.as_ref())
                    .map(|player| player.name.clone()),
                position_x: ship.position.x,
                position_y: ship.position.y,
                hull_hp: ship.hull_hp,
                max_hull_hp: ship.max_hull_hp,
            });
        Self {
            sequence: snapshot.sequence,
            tick: snapshot.tick,
            system_id: snapshot.system_id.clone(),
            world_phase: snapshot.world_phase,
            location_kind: snapshot.location.kind,
            planet_id: snapshot.location.planet_id.clone(),
            facility_id: snapshot.location.facility_id.clone(),
            ships: snapshot.ships.len(),
            bodies: snapshot.bodies.len(),
            player,
        }
    }
}

/// Разобрать сохранённый снапшот в полный контракт (флаг `--snapshot`).
pub fn read_snapshot(path: &std::path::Path) -> Result<RenderSnapshot, String> {
    let text = std::fs::read_to_string(path)
        .map_err(|error| format!("cannot read {}: {error}", path.display()))?;
    let line = text.trim_end_matches(['\r', '\n']);

    // Сначала тип сообщения: «этот файл — команда» полезнее, чем
    // «COMMAND не является серверным сообщением» из декодера.
    let value: serde_json::Value = serde_json::from_str(line)
        .map_err(|error| format!("{} is not valid JSON: {error}", path.display()))?;
    let kind = value
        .get("type")
        .and_then(|kind| kind.as_str())
        .unwrap_or("<missing>");
    if kind != "SNAPSHOT" {
        return Err(format!(
            "{} holds {kind}, expected SNAPSHOT",
            path.display()
        ));
    }

    match decode_server_line(line) {
        Ok(RenderServerMessage::Snapshot(snapshot)) => Ok(snapshot),
        Ok(other) => Err(format!(
            "{} holds {:?}, expected SNAPSHOT",
            path.display(),
            message_kind(&other)
        )),
        Err(error) => Err(format!(
            "{} is not a valid snapshot: {error}",
            path.display()
        )),
    }
}

/// Разобрать сохранённый снапшот в краткую сводку.
pub fn read_snapshot_file(path: &std::path::Path) -> Result<BridgeSummary, String> {
    read_snapshot(path).map(|snapshot| BridgeSummary::from_snapshot(&snapshot))
}

fn message_kind(message: &RenderServerMessage) -> RenderMessageType {
    match message {
        RenderServerMessage::Snapshot(_) => RenderMessageType::Snapshot,
        RenderServerMessage::SnapshotDelta(_) => RenderMessageType::SnapshotDelta,
        RenderServerMessage::CommandAck(_) => RenderMessageType::CommandAck,
        RenderServerMessage::ProtocolError(_) => RenderMessageType::ProtocolError,
    }
}

/// Записать снапшот как JSON-строку.
///
/// Это нормализованный дамп, а не байты с провода: отсутствовавшие поля
/// получают default-значения контракта. Для диагностики и сравнения полей
/// этого достаточно; байтовая точность проверяется fixture-тестами.
pub fn write_snapshot_file(path: &std::path::Path, state: &SnapshotState) -> Result<(), String> {
    write_render_snapshot_file(path, &state.snapshot)
}

/// Записать уже разобранный снапшот (например, из `--snapshot`).
pub fn write_render_snapshot_file(
    path: &std::path::Path,
    snapshot: &RenderSnapshot,
) -> Result<(), String> {
    let mut line = serde_json::to_string(snapshot)
        .map_err(|error| format!("cannot encode snapshot: {error}"))?;
    line.push('\n');
    std::fs::write(path, line).map_err(|error| format!("cannot write {}: {error}", path.display()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::BufRead;
    use std::net::TcpListener;
    use std::time::{Duration, Instant};

    fn fixture(name: &str) -> String {
        let path = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures")
            .join(name);
        std::fs::read_to_string(path)
            .unwrap()
            .trim_end()
            .to_string()
    }

    fn wait_until(timeout: Duration, mut condition: impl FnMut() -> bool) -> bool {
        let deadline = Instant::now() + timeout;
        while Instant::now() < deadline {
            if condition() {
                return true;
            }
            thread::sleep(Duration::from_millis(10));
        }
        condition()
    }

    fn spawn_server<F>(handler: F) -> (u16, JoinHandle<()>)
    where
        F: FnOnce(TcpStream) + Send + 'static,
    {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let handle = thread::spawn(move || {
            let (stream, _) = listener.accept().unwrap();
            handler(stream);
        });
        (port, handle)
    }

    #[test]
    fn receives_snapshot_and_builds_summary() {
        let snapshot = fixture("snapshot-v1.json");
        let (port, server) = spawn_server(move |mut stream| {
            stream.write_all(snapshot.as_bytes()).unwrap();
            stream.write_all(b"\n").unwrap();
            stream.flush().unwrap();
            thread::sleep(Duration::from_millis(300));
        });

        let mut session = NativeSession::new();
        let client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        assert!(
            wait_until(Duration::from_secs(2), || client.received() >= 1),
            "snapshot must arrive"
        );

        let summary = client.summary().expect("summary after snapshot");
        assert_eq!("sol", summary.system_id);
        assert_eq!(1, summary.sequence);
        assert_eq!(0, summary.tick);
        assert_eq!(RenderWorldPhase::Planning, summary.world_phase);
        assert_eq!(RenderLocationKind::Space, summary.location_kind);
        assert_eq!(1, summary.ships);
        assert_eq!(11, summary.bodies);
        let player = summary.player.expect("player ship");
        assert_eq!(200, player.max_hull_hp);
        assert_eq!(1, client.generation());
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn sends_command_with_generation_prefix_and_sees_ack() {
        let (port, server) = spawn_server(|stream| {
            let mut reader = std::io::BufReader::new(stream.try_clone().unwrap());
            let mut line = String::new();
            reader.read_line(&mut line).unwrap();
            let command = oncraft_protocol::decode_command_line(line.trim_end()).unwrap();
            assert_eq!(RenderCommandKind::SetAutopilot, command.kind);
            assert!(command.command_id.starts_with("1-"), "generation prefix");
            let ack = format!(
                "{{\"schemaVersion\":1,\"commandId\":\"{}\",\"accepted\":true,\"type\":\"COMMAND_ACK\"}}\n",
                command.command_id
            );
            let mut writer = stream;
            writer.write_all(ack.as_bytes()).unwrap();
            writer.flush().unwrap();
            thread::sleep(Duration::from_millis(300));
        });

        let mut session = NativeSession::new();
        let mut client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        let id = client.send(RenderCommandKind::SetAutopilot).unwrap();
        assert_eq!("1-0", id);
        assert!(
            wait_until(Duration::from_secs(2), || client.pending_count() == 0),
            "ack must remove the pending command"
        );
        match client.last_event() {
            Some(RuntimeEvent::Acknowledged { accepted, .. }) => assert!(accepted),
            other => panic!("expected acknowledgement, got {other:?}"),
        }
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn send_action_checks_the_snapshot_and_sends_payload() {
        let snapshot = r#"{"type":"SNAPSHOT","sequence":1,"tick":0,"systemId":"sol",
            "worldPhase":"PLANNING","ships":[],"bodies":[],
            "location":{"kind":"FACILITY","systemId":"sol","facilityId":"f1",
                "facilities":[{"id":"f1","name":"F","kind":"spaceport"}]},
            "interaction":{"credits":0,
                "dialogue":{"sessionId":"s1","dialogueId":"d1","npcId":"n","title":"t",
                    "speaker":"s","body":"b",
                    "choices":[{"id":"ok","text":"ok"}]}}}"#;
        let (port, server) = spawn_server(move |stream| {
            // JSON Lines: переводы строк внутри JSON недопустимы.
            let line = snapshot.replace(['\n', '\r'], " ");
            let mut writer = stream.try_clone().unwrap();
            writer.write_all(line.as_bytes()).unwrap();
            writer.write_all(b"\n").unwrap();
            writer.flush().unwrap();

            let mut reader = std::io::BufReader::new(stream);
            let mut line = String::new();
            reader.read_line(&mut line).unwrap();
            let command = oncraft_protocol::decode_command_line(line.trim_end()).unwrap();
            assert_eq!(RenderCommandKind::ChooseDialogue, command.kind);
            assert_eq!(Some("s1"), command.session_id.as_deref());
            assert_eq!(Some("ok"), command.choice_id.as_deref());
            thread::sleep(Duration::from_millis(200));
        });

        let mut session = NativeSession::new();
        let mut client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        assert!(wait_until(Duration::from_secs(2), || client.received() >= 1));
        let id = client
            .send_action(&Action::ChooseDialogue {
                choice_id: "ok".to_string(),
            })
            .unwrap();
        assert!(id.starts_with("1-"), "generation prefix, got {id}");
        assert_eq!(1, client.pending_count());
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn send_action_rejects_an_invented_choice_without_writing() {
        let snapshot = r#"{"type":"SNAPSHOT","sequence":1,"tick":0,"systemId":"sol",
            "worldPhase":"PLANNING","ships":[],"bodies":[],
            "location":{"kind":"FACILITY","systemId":"sol","facilityId":"f1",
                "facilities":[{"id":"f1","name":"F","kind":"spaceport"}]},
            "interaction":{"credits":0,
                "dialogue":{"sessionId":"s1","dialogueId":"d1","npcId":"n","title":"t",
                    "speaker":"s","body":"b","choices":[{"id":"ok","text":"ok"}]}}}"#;
        let (port, server) = spawn_server(move |mut stream| {
            let line = snapshot.replace(['\n', '\r'], " ");
            stream.write_all(line.as_bytes()).unwrap();
            stream.write_all(b"\n").unwrap();
            stream.flush().unwrap();
            thread::sleep(Duration::from_millis(300));
        });

        let mut session = NativeSession::new();
        let mut client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        assert!(wait_until(Duration::from_secs(2), || client.received() >= 1));
        let error = client
            .send_action(&Action::ChooseDialogue {
                choice_id: "invented".to_string(),
            })
            .unwrap_err();
        assert!(matches!(error, SendError::Rejected(_)), "got {error}");
        assert_eq!(0, client.pending_count(), "nothing was queued");
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn over_limit_message_closes_the_connection_with_an_error() {
        let (port, server) = spawn_server(|mut stream| {
            // Строка без '\n' сверх лимита: декодер обязан отказаться,
            // а не копить байты бесконечно.
            let payload = vec![b'x'; oncraft_protocol::MAX_RENDER_MESSAGE_BYTES + 1];
            let _ = stream.write_all(&payload);
            let _ = stream.flush();
            thread::sleep(Duration::from_millis(300));
        });

        let mut session = NativeSession::new();
        let client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        assert!(
            wait_until(Duration::from_secs(5), || client.closed()),
            "connection must close after the limit violation"
        );
        let error = client.last_error().expect("error recorded");
        assert!(error.contains("exceeds"), "unexpected error: {error}");
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn reconnect_starts_a_new_generation_and_clears_pending() {
        let snapshot = fixture("snapshot-v1.json");
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = thread::spawn(move || {
            for _ in 0..2 {
                let (mut stream, _) = listener.accept().unwrap();
                stream.write_all(snapshot.as_bytes()).unwrap();
                stream.write_all(b"\n").unwrap();
                stream.flush().unwrap();
                thread::sleep(Duration::from_millis(100));
            }
        });

        let mut session = NativeSession::new();
        let client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        assert!(wait_until(Duration::from_secs(2), || client.received() >= 1));
        assert_eq!(1, client.generation());
        client.shutdown();

        let second = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        assert!(wait_until(Duration::from_secs(2), || second.received() >= 1));
        assert_eq!(2, session.generation());
        assert_eq!(2, second.generation());
        assert_eq!(0, second.pending_count());
        second.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn reads_a_saved_snapshot_file() {
        let path = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/snapshot-v1.json");
        let summary = read_snapshot_file(&path).unwrap();
        assert_eq!("sol", summary.system_id);
        assert_eq!(11, summary.bodies);
    }

    #[test]
    fn rejects_a_file_that_is_not_a_snapshot() {
        let path = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../fixtures/command-v1.json");
        let error = read_snapshot_file(&path).unwrap_err();
        assert!(error.contains("expected SNAPSHOT"), "unexpected: {error}");
    }
}
