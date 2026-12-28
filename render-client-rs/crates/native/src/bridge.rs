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
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicU8, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use oncraft_client_core::commands::SubmitError;
use oncraft_client_core::runtime::{ActionError, ClientRuntime, RuntimeEvent};
use oncraft_client_core::{Action, SnapshotState};
use oncraft_protocol::{
    decode_server_line, encode_command_line, encode_envelope_frame, envelope_from_command,
    envelope_from_hello, payload_from_envelope, v2, BinaryFrameDecoder, CommandAck,
    EnvelopePayload, JsonLinesDecoder, RenderCameraMode, RenderCommandKind, RenderLocationKind,
    RenderMessageType, RenderServerMessage, RenderSnapshot, RenderWorldPhase, FRAME_MAGIC,
    RENDER_BINARY_PROTOCOL_VERSION, RENDER_V2_CAPABILITIES,
};

use crate::cli::ProtocolMode;
use crate::input::{
    fps_input_command, iron_yard_input_command, rpg_input_command, ui_action_command,
    vehicle_input_command, FpsInput, IronYardAction, RaceInput, RpgInput,
};

/// Размер порции чтения. Лимит сообщения (8 MiB) проверяет декодер;
/// чанк лишь ограничивает память одного `read`.
const READ_CHUNK: usize = 64 * 1024;

/// Сколько ждать TCP-соединения.
pub const CONNECT_TIMEOUT: Duration = Duration::from_secs(3);

const PROTOCOL_JSON: u8 = 0;
const PROTOCOL_BINARY: u8 = 1;
const PROTOCOL_UNDECIDED: u8 = 2;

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
    /// Serialises command writes and the auto-mode hello, so frames cannot
    /// interleave on the wire.
    write_lock: Mutex<()>,
    /// Effective transport: JSON, binary or undecided (auto before first byte).
    protocol: AtomicU8,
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
            write_lock: Mutex::new(()),
            protocol: AtomicU8::new(PROTOCOL_JSON),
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

    /// Подключиться к мосту по JSON Lines (schema v1, default).
    pub fn connect(
        &mut self,
        host: &str,
        port: u16,
        timeout: Duration,
    ) -> io::Result<BridgeClient> {
        self.connect_with_protocol(host, port, timeout, ProtocolMode::Json)
    }

    /// Подключиться к мосту с выбранным транспортом. Каждый вызов — новое
    /// поколение.
    pub fn connect_with_protocol(
        &mut self,
        host: &str,
        port: u16,
        timeout: Duration,
        protocol: ProtocolMode,
    ) -> io::Result<BridgeClient> {
        let address = resolve(host, port)?;
        let stream = TcpStream::connect_timeout(&address, timeout)?;
        stream.set_nodelay(true)?;

        self.generation += 1;
        {
            let mut runtime = lock(&self.shared.runtime);
            runtime.begin_connection();
        }

        let initial = match protocol {
            ProtocolMode::Json => PROTOCOL_JSON,
            ProtocolMode::Binary => PROTOCOL_BINARY,
            ProtocolMode::Auto => PROTOCOL_UNDECIDED,
        };
        self.shared.protocol.store(initial, Ordering::SeqCst);

        let reader_stream = stream.try_clone()?;
        let hello_writer = stream.try_clone()?;
        let shared = Arc::clone(&self.shared);
        shared.closed.store(false, Ordering::SeqCst);
        shared.stop.store(false, Ordering::SeqCst);
        if protocol == ProtocolMode::Binary {
            let mut hello_probe = hello_writer.try_clone()?;
            switch_to_binary(&shared, &mut hello_probe)?;
        }
        let reader = thread::Builder::new()
            .name("oncraft-native-reader".to_string())
            .spawn(move || read_loop(reader_stream, hello_writer, shared, protocol))?;

        Ok(BridgeClient {
            shared: Arc::clone(&self.shared),
            writer: stream,
            reader: Some(reader),
            generation: self.generation,
        })
    }
}

fn hello_frame() -> Result<Vec<u8>, oncraft_protocol::ProtocolError> {
    let hello = v2::RenderClientHello {
        protocol_version: RENDER_BINARY_PROTOCOL_VERSION,
        capabilities: RENDER_V2_CAPABILITIES
            .iter()
            .map(|capability| capability.to_string())
            .collect(),
        client: format!("oncraft-native/{}", env!("CARGO_PKG_VERSION")),
    };
    encode_envelope_frame(&envelope_from_hello(&hello))
}

/// Sends the binary hello and latches the connection to binary. The protocol
/// flag changes under the write lock, so concurrent commands cannot slip a
/// JSON line in after the hello.
fn switch_to_binary(shared: &Shared, writer: &mut TcpStream) -> io::Result<()> {
    let _guard = lock(&shared.write_lock);
    shared.protocol.store(PROTOCOL_BINARY, Ordering::SeqCst);
    let frame = hello_frame().map_err(|error| io::Error::new(io::ErrorKind::InvalidData, error))?;
    writer.write_all(&frame)?;
    writer.flush()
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

    /// Effective transport at this instant (`json`, `binary` or `undecided`).
    pub fn protocol(&self) -> &'static str {
        match self.shared.protocol.load(Ordering::SeqCst) {
            PROTOCOL_BINARY => "binary",
            PROTOCOL_JSON => "json",
            _ => "undecided",
        }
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

    /// Отправить непрерывный ввод машины `SET_VEHICLE_INPUT`.
    ///
    /// Команда не проверяется по снапшоту: гоночная сцена не использует
    /// space-правила. `reset` — одноразовый флаг, его нельзя повторять в
    /// heartbeat-командах.
    pub fn send_vehicle_input(
        &mut self,
        input: &RaceInput,
        reset: bool,
    ) -> Result<String, SendError> {
        let command = lock(&self.shared.runtime)
            .issue_with(now_ms(), |command_id| {
                vehicle_input_command(command_id, input, reset)
            })
            .map_err(queue_error)?;
        self.write_command(&command)
    }

    /// Отправить непрерывный ввод FPS `SET_FPS_INPUT`.
    pub fn send_fps_input(&mut self, input: &FpsInput, reset: bool) -> Result<String, SendError> {
        let command = lock(&self.shared.runtime)
            .issue_with(now_ms(), |command_id| {
                fps_input_command(command_id, input, reset)
            })
            .map_err(queue_error)?;
        self.write_command(&command)
    }

    /// Отправить непрерывный ввод RPG `SET_RPG_INPUT`.
    pub fn send_rpg_input(&mut self, input: &RpgInput, reset: bool) -> Result<String, SendError> {
        let command = lock(&self.shared.runtime)
            .issue_with(now_ms(), |command_id| {
                rpg_input_command(command_id, input, reset)
            })
            .map_err(queue_error)?;
        self.write_command(&command)
    }

    /// Отправить ввод IRON YARD `SET_IRON_YARD_INPUT`: полный набор
    /// удерживаемых клавиш и/или одно дискретное действие интерфейса.
    pub fn send_iron_yard_input(
        &mut self,
        keys: Option<&[String]>,
        action: Option<&IronYardAction>,
    ) -> Result<String, SendError> {
        let command = lock(&self.shared.runtime)
            .issue_with(now_ms(), |command_id| {
                iron_yard_input_command(command_id, keys, action)
            })
            .map_err(queue_error)?;
        self.write_command(&command)
    }

    /// Forward a generic UI-document action to the connected host.
    pub fn send_ui_action(
        &mut self,
        action_id: &str,
        payload: Option<&str>,
    ) -> Result<String, SendError> {
        let command = lock(&self.shared.runtime)
            .issue_with(now_ms(), |command_id| {
                ui_action_command(command_id, action_id, payload.map(str::to_owned))
            })
            .map_err(queue_error)?;
        self.write_command(&command)
    }

    fn write_command(
        &mut self,
        command: &oncraft_protocol::RenderCommand,
    ) -> Result<String, SendError> {
        let _guard = lock(&self.shared.write_lock);
        // Re-read under the lock: auto mode may have switched to binary while
        // this command was being prepared.
        let protocol = self.shared.protocol.load(Ordering::SeqCst);
        if protocol == PROTOCOL_BINARY {
            let frame = encode_envelope_frame(&envelope_from_command(command)?)?;
            self.writer
                .write_all(&frame)
                .and_then(|_| self.writer.flush())
                .map_err(SendError::Io)?;
        } else {
            let line = encode_command_line(command)?;
            self.writer
                .write_all(line.as_bytes())
                .and_then(|_| self.writer.write_all(b"\n"))
                .and_then(|_| self.writer.flush())
                .map_err(SendError::Io)?;
        }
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

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum WireFormat {
    Json,
    Binary,
}

fn read_loop(
    mut stream: TcpStream,
    mut hello_writer: TcpStream,
    shared: Arc<Shared>,
    protocol: ProtocolMode,
) {
    let mut json = JsonLinesDecoder::new();
    let mut binary = BinaryFrameDecoder::new();
    let mut auto_pending: Vec<u8> = Vec::new();
    let mut format = match protocol {
        ProtocolMode::Json => Some(WireFormat::Json),
        ProtocolMode::Binary => Some(WireFormat::Binary),
        ProtocolMode::Auto => None,
    };
    let mut chunk = vec![0u8; READ_CHUNK];

    loop {
        if shared.stop.load(Ordering::SeqCst) {
            break;
        }
        let read = match stream.read(&mut chunk) {
            Ok(0) => {
                match format {
                    Some(WireFormat::Binary) => {
                        if let Err(error) = binary.finish() {
                            record_error(&shared, error.to_string());
                        }
                    }
                    None if !auto_pending.is_empty() => {
                        record_error(
                            &shared,
                            "truncated binary frame before protocol detection".to_string(),
                        );
                    }
                    _ => {}
                }
                break;
            }
            Ok(read) => read,
            Err(error) if error.kind() == io::ErrorKind::Interrupted => continue,
            Err(error) => {
                record_error(&shared, format!("read failed: {error}"));
                break;
            }
        };
        let bytes = &chunk[..read];

        let step = match format {
            Some(WireFormat::Json) => push_json(&shared, &mut json, bytes),
            Some(WireFormat::Binary) => push_binary(&shared, &mut binary, bytes),
            None => {
                auto_pending.extend_from_slice(bytes);
                match auto_pending.first().copied() {
                    None => Ok(()),
                    Some(b'{') => {
                        format = Some(WireFormat::Json);
                        shared.protocol.store(PROTOCOL_JSON, Ordering::SeqCst);
                        let pending = std::mem::take(&mut auto_pending);
                        push_json(&shared, &mut json, &pending)
                    }
                    Some(first) if first == FRAME_MAGIC[0] => {
                        if auto_pending.len() < FRAME_MAGIC.len() {
                            Ok(())
                        } else if auto_pending[..FRAME_MAGIC.len()] != FRAME_MAGIC {
                            let mut found = [0u8; 4];
                            found.copy_from_slice(&auto_pending[..FRAME_MAGIC.len()]);
                            Err(oncraft_protocol::ProtocolError::BadFrameMagic(found))
                        } else {
                            // Auto sends hello only after binary is detected.
                            match switch_to_binary(&shared, &mut hello_writer) {
                                Ok(()) => {
                                    format = Some(WireFormat::Binary);
                                    let pending = std::mem::take(&mut auto_pending);
                                    push_binary(&shared, &mut binary, &pending)
                                }
                                Err(error) => Err(oncraft_protocol::ProtocolError::Encoding(
                                    format!("hello write failed: {error}"),
                                )),
                            }
                        }
                    }
                    Some(first) => Err(oncraft_protocol::ProtocolError::BadFrameMagic([
                        first, 0, 0, 0,
                    ])),
                }
            }
        };
        if let Err(error) = step {
            // Соединение непригодно: частичный снапшот наружу не отдаём.
            record_error(&shared, error.to_string());
            break;
        }
    }

    shared.closed.store(true, Ordering::SeqCst);
}

fn push_json(
    shared: &Shared,
    decoder: &mut JsonLinesDecoder,
    bytes: &[u8],
) -> Result<(), oncraft_protocol::ProtocolError> {
    for message in decoder.push(bytes)? {
        handle_message(shared, message);
        shared.received.fetch_add(1, Ordering::SeqCst);
    }
    Ok(())
}

fn push_binary(
    shared: &Shared,
    decoder: &mut BinaryFrameDecoder,
    bytes: &[u8],
) -> Result<(), oncraft_protocol::ProtocolError> {
    for envelope in decoder.push(bytes)? {
        let message = match payload_from_envelope(&envelope)? {
            EnvelopePayload::Snapshot(snapshot) => RenderServerMessage::Snapshot(snapshot),
            EnvelopePayload::Delta(delta) => RenderServerMessage::SnapshotDelta(delta),
            EnvelopePayload::Ack(ack) => RenderServerMessage::CommandAck(ack),
            EnvelopePayload::Error(error) => RenderServerMessage::ProtocolError(error),
            EnvelopePayload::Command(_) | EnvelopePayload::Hello(_) => {
                return Err(oncraft_protocol::ProtocolError::EnvelopeConversion(
                    "server sent a client message".to_string(),
                ));
            }
        };
        handle_message(shared, message);
        shared.received.fetch_add(1, Ordering::SeqCst);
    }
    Ok(())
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
    /// Generic entities (race cars, track pieces); old snapshots have none.
    pub entities: usize,
    /// GPU-skinned entities; old snapshots have none.
    pub skinned_entities: usize,
    /// Dynamic imported-model instances; old snapshots have none.
    pub model_instances: usize,
    /// Optional snapshot camera mode; `None` is the legacy orbit camera.
    pub camera: Option<RenderCameraMode>,
    pub player: Option<PlayerSummary>,
    /// IRON YARD HUD state (`menu`, `playing`, ...) when `ironYardHud` decoded.
    pub iron_yard_state: Option<String>,
    pub iron_yard_objects: usize,
    pub iron_yard_meshes: usize,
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
            entities: snapshot.entities.len(),
            skinned_entities: snapshot.skinned_entities.len(),
            model_instances: snapshot.model_instances.len(),
            camera: snapshot.camera.as_ref().map(|camera| camera.mode),
            player,
            iron_yard_state: snapshot.iron_yard_hud.as_ref().map(|h| h.state.clone()),
            iron_yard_objects: snapshot
                .iron_yard_scene
                .as_ref()
                .map_or(0, |s| s.objects.len()),
            iron_yard_meshes: snapshot
                .iron_yard_scene
                .as_ref()
                .map_or(0, |s| s.meshes.len()),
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
                // The client may close as soon as it has one snapshot; a
                // POSIX socket reports EPIPE on the remaining writes while
                // Windows buffers them. The test asserts client state, not
                // server write success.
                let _ = stream.write_all(snapshot.as_bytes());
                let _ = stream.write_all(b"\n");
                let _ = stream.flush();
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

    // ---- Schema v2 binary transport ---------------------------------------

    fn snapshot_envelope() -> oncraft_protocol::v2::RenderEnvelope {
        let snapshot =
            match oncraft_protocol::decode_server_line(&fixture("snapshot-v1.json")).unwrap() {
                oncraft_protocol::RenderServerMessage::Snapshot(snapshot) => snapshot,
                other => panic!("fixture is not a snapshot: {other:?}"),
            };
        oncraft_protocol::envelope_from_server_message(
            &oncraft_protocol::RenderServerMessage::Snapshot(snapshot),
        )
        .unwrap()
    }

    fn read_envelope(
        stream: &mut TcpStream,
        decoder: &mut oncraft_protocol::BinaryFrameDecoder,
    ) -> oncraft_protocol::v2::RenderEnvelope {
        let mut buffer = [0u8; 4096];
        loop {
            let read = stream.read(&mut buffer).unwrap();
            assert!(read > 0, "stream ended while waiting for an envelope");
            if let Some(envelope) = decoder.push(&buffer[..read]).unwrap().into_iter().next() {
                return envelope;
            }
        }
    }

    #[test]
    fn send_ui_action_forwards_canonical_wire_json() {
        let (port, server) = spawn_server(|stream| {
            let mut reader = std::io::BufReader::new(stream.try_clone().unwrap());
            let mut line = String::new();
            reader.read_line(&mut line).unwrap();
            let mut actual: serde_json::Value =
                serde_json::from_str(line.trim_end()).expect("command json");
            actual["commandId"] = serde_json::Value::String("<command-id>".to_owned());

            let base = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
                .join("../../fixtures/ui/action-wire-contract.json");
            let raw = std::fs::read_to_string(base).expect("wire contract fixture reads");
            let contract: serde_json::Value =
                serde_json::from_str(&raw).expect("wire contract fixture parses");
            let mut expected = contract["refuel"].clone();
            expected["commandId"] = serde_json::Value::String("<command-id>".to_owned());
            assert_eq!(expected, actual);

            let command = oncraft_protocol::decode_command_line(line.trim_end()).unwrap();
            assert_eq!(RenderCommandKind::UiAction, command.kind);
            let ack = format!(
                "{{\"schemaVersion\":1,\"commandId\":\"{}\",\"accepted\":true,\"type\":\"COMMAND_ACK\"}}\n",
                command.command_id
            );
            let mut writer = stream;
            writer.write_all(ack.as_bytes()).unwrap();
            writer.flush().unwrap();
            thread::sleep(Duration::from_millis(200));
        });

        let mut session = NativeSession::new();
        let mut client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        let id = client.send_ui_action("refuel", None).unwrap();
        assert_eq!("1-0", id);
        assert!(wait_until(Duration::from_secs(2), || client
            .pending_count()
            == 0));
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn send_ui_action_forwards_start_hub_dialogue_canonical_wire_json() {
        let (port, server) = spawn_server(|stream| {
            let mut reader = std::io::BufReader::new(stream.try_clone().unwrap());
            let mut line = String::new();
            reader.read_line(&mut line).unwrap();
            let mut actual: serde_json::Value =
                serde_json::from_str(line.trim_end()).expect("command json");
            actual["commandId"] = serde_json::Value::String("<command-id>".to_owned());

            let base = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
                .join("../../fixtures/ui/action-wire-contract.json");
            let raw = std::fs::read_to_string(base).expect("wire contract fixture reads");
            let contract: serde_json::Value =
                serde_json::from_str(&raw).expect("wire contract fixture parses");
            let mut expected = contract["start-hub-dialogue"].clone();
            expected["commandId"] = serde_json::Value::String("<command-id>".to_owned());
            assert_eq!(expected, actual);

            let command = oncraft_protocol::decode_command_line(line.trim_end()).unwrap();
            assert_eq!(RenderCommandKind::UiAction, command.kind);
            let ack = format!(
                "{{\"schemaVersion\":1,\"commandId\":\"{}\",\"accepted\":true,\"type\":\"COMMAND_ACK\"}}\n",
                command.command_id
            );
            let mut writer = stream;
            writer.write_all(ack.as_bytes()).unwrap();
            writer.flush().unwrap();
            thread::sleep(Duration::from_millis(200));
        });

        let mut session = NativeSession::new();
        let mut client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        let id = client.send_ui_action("start-hub-dialogue", None).unwrap();
        assert_eq!("1-0", id);
        assert!(wait_until(Duration::from_secs(2), || {
            client.pending_count() == 0
        }));
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn send_ui_action_forwards_close_dialogue_canonical_wire_json() {
        let (port, server) = spawn_server(|stream| {
            let mut reader = std::io::BufReader::new(stream.try_clone().unwrap());
            let mut line = String::new();
            reader.read_line(&mut line).unwrap();
            let mut actual: serde_json::Value =
                serde_json::from_str(line.trim_end()).expect("command json");
            actual["commandId"] = serde_json::Value::String("<command-id>".to_owned());

            let base = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
                .join("../../fixtures/ui/action-wire-contract.json");
            let raw = std::fs::read_to_string(base).expect("wire contract fixture reads");
            let contract: serde_json::Value =
                serde_json::from_str(&raw).expect("wire contract fixture parses");
            let mut expected = contract["close-dialogue"].clone();
            expected["commandId"] = serde_json::Value::String("<command-id>".to_owned());
            assert_eq!(expected, actual);

            let command = oncraft_protocol::decode_command_line(line.trim_end()).unwrap();
            assert_eq!(RenderCommandKind::UiAction, command.kind);
            let ack = format!(
                "{{\"schemaVersion\":1,\"commandId\":\"{}\",\"accepted\":true,\"type\":\"COMMAND_ACK\"}}\n",
                command.command_id
            );
            let mut writer = stream;
            writer.write_all(ack.as_bytes()).unwrap();
            writer.flush().unwrap();
            thread::sleep(Duration::from_millis(200));
        });

        let mut session = NativeSession::new();
        let mut client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        let id = client
            .send_ui_action("close-dialogue", Some("session-1"))
            .unwrap();
        assert_eq!("1-0", id);
        assert!(wait_until(Duration::from_secs(2), || {
            client.pending_count() == 0
        }));
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn send_ui_action_forwards_choose_dialogue_canonical_wire_json() {
        let (port, server) = spawn_server(|stream| {
            let mut reader = std::io::BufReader::new(stream.try_clone().unwrap());
            let mut line = String::new();
            reader.read_line(&mut line).unwrap();
            let mut actual: serde_json::Value =
                serde_json::from_str(line.trim_end()).expect("command json");
            actual["commandId"] = serde_json::Value::String("<command-id>".to_owned());

            let base = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
                .join("../../fixtures/ui/action-wire-contract.json");
            let raw = std::fs::read_to_string(base).expect("wire contract fixture reads");
            let contract: serde_json::Value =
                serde_json::from_str(&raw).expect("wire contract fixture parses");
            let mut expected = contract["choose-dialogue"].clone();
            expected["commandId"] = serde_json::Value::String("<command-id>".to_owned());
            assert_eq!(expected, actual);

            let command = oncraft_protocol::decode_command_line(line.trim_end()).unwrap();
            assert_eq!(RenderCommandKind::UiAction, command.kind);
            let ack = format!(
                "{{\"schemaVersion\":1,\"commandId\":\"{}\",\"accepted\":true,\"type\":\"COMMAND_ACK\"}}\n",
                command.command_id
            );
            let mut writer = stream;
            writer.write_all(ack.as_bytes()).unwrap();
            writer.flush().unwrap();
            thread::sleep(Duration::from_millis(200));
        });

        let mut session = NativeSession::new();
        let mut client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        let id = client
            .send_ui_action("choose-dialogue", Some("session-1|advance"))
            .unwrap();
        assert_eq!("1-0", id);
        assert!(wait_until(Duration::from_secs(2), || {
            client.pending_count() == 0
        }));
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn send_ui_action_forwards_buy_and_sell_canonical_wire_json() {
        let (port, server) = spawn_server(|stream| {
            let mut reader = std::io::BufReader::new(stream.try_clone().unwrap());
            let mut writer = stream;
            let base = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
                .join("../../fixtures/ui/action-wire-contract.json");
            let raw = std::fs::read_to_string(base).expect("wire contract fixture reads");
            let contract: serde_json::Value =
                serde_json::from_str(&raw).expect("wire contract fixture parses");

            for name in ["buy", "sell"] {
                let mut line = String::new();
                reader.read_line(&mut line).unwrap();
                let mut actual: serde_json::Value =
                    serde_json::from_str(line.trim_end()).expect("command json");
                actual["commandId"] = serde_json::Value::String("<command-id>".to_owned());
                let mut expected = contract[name].clone();
                expected["commandId"] = serde_json::Value::String("<command-id>".to_owned());
                assert_eq!(expected, actual, "wire contract mismatch for {name}");

                let command = oncraft_protocol::decode_command_line(line.trim_end()).unwrap();
                assert_eq!(RenderCommandKind::UiAction, command.kind);
                let ack = format!(
                    "{{\"schemaVersion\":1,\"commandId\":\"{}\",\"accepted\":true,\"type\":\"COMMAND_ACK\"}}\n",
                    command.command_id
                );
                writer.write_all(ack.as_bytes()).unwrap();
                writer.flush().unwrap();
            }
            thread::sleep(Duration::from_millis(200));
        });

        let mut session = NativeSession::new();
        let mut client = session.connect("127.0.0.1", port, CONNECT_TIMEOUT).unwrap();
        let buy_id = client
            .send_ui_action("buy-market-item", Some("laser_mk1|1"))
            .unwrap();
        assert_eq!("1-0", buy_id);
        assert!(wait_until(Duration::from_secs(2), || {
            client.pending_count() == 0
        }));
        let sell_id = client
            .send_ui_action("sell-market-item", Some("inst-42|1"))
            .unwrap();
        assert_eq!("1-1", sell_id);
        assert!(wait_until(Duration::from_secs(2), || {
            client.pending_count() == 0
        }));
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn binary_protocol_sends_hello_and_reads_frames() {
        let frame = oncraft_protocol::encode_envelope_frame(&snapshot_envelope()).unwrap();
        let (port, server) = spawn_server(move |mut stream| {
            let mut decoder = oncraft_protocol::BinaryFrameDecoder::new();
            let hello = read_envelope(&mut stream, &mut decoder);
            match oncraft_protocol::payload_from_envelope(&hello).unwrap() {
                oncraft_protocol::EnvelopePayload::Hello(hello) => {
                    assert_eq!(2, hello.protocol_version);
                    assert!(hello.capabilities.iter().any(|c| c == "binary"));
                }
                other => panic!("expected hello, got {other:?}"),
            }

            stream.write_all(&frame).unwrap();
            stream.flush().unwrap();

            let command = read_envelope(&mut stream, &mut decoder);
            match oncraft_protocol::payload_from_envelope(&command).unwrap() {
                oncraft_protocol::EnvelopePayload::Command(command) => {
                    assert_eq!(RenderCommandKind::StartTurn, command.kind);
                }
                other => panic!("expected command, got {other:?}"),
            }
            thread::sleep(Duration::from_millis(100));
        });

        let mut session = NativeSession::new();
        let mut client = session
            .connect_with_protocol("127.0.0.1", port, CONNECT_TIMEOUT, ProtocolMode::Binary)
            .unwrap();
        assert_eq!("binary", client.protocol());
        assert!(wait_until(Duration::from_secs(2), || client.received() >= 1));
        let summary = client.summary().expect("snapshot");
        assert_eq!("sol", summary.system_id);
        assert_eq!(11, summary.bodies);
        client.send(RenderCommandKind::StartTurn).unwrap();
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn auto_protocol_detects_binary_and_sends_hello_after_detection() {
        let frame = oncraft_protocol::encode_envelope_frame(&snapshot_envelope()).unwrap();
        let (port, server) = spawn_server(move |mut stream| {
            // Binary server writes first; auto must detect the magic, then
            // send its hello.
            stream.write_all(&frame).unwrap();
            stream.flush().unwrap();
            let mut decoder = oncraft_protocol::BinaryFrameDecoder::new();
            let hello = read_envelope(&mut stream, &mut decoder);
            assert_eq!(
                oncraft_protocol::EnvelopePayload::Hello(oncraft_protocol::v2::RenderClientHello {
                    protocol_version: 2,
                    capabilities: oncraft_protocol::RENDER_V2_CAPABILITIES
                        .iter()
                        .map(|value| value.to_string())
                        .collect(),
                    client: format!("oncraft-native/{}", env!("CARGO_PKG_VERSION")),
                }),
                oncraft_protocol::payload_from_envelope(&hello).unwrap()
            );
        });

        let mut session = NativeSession::new();
        let client = session
            .connect_with_protocol("127.0.0.1", port, CONNECT_TIMEOUT, ProtocolMode::Auto)
            .unwrap();
        assert!(wait_until(Duration::from_secs(2), || client.received() >= 1));
        assert!(wait_until(Duration::from_secs(2), || client.protocol() == "binary"));
        assert_eq!(
            Some("sol"),
            client.summary().map(|s| s.system_id).as_deref()
        );
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn auto_protocol_falls_back_to_json_for_a_v1_server() {
        let snapshot = fixture("snapshot-v1.json");
        let (port, server) = spawn_server(move |mut stream| {
            stream.write_all(snapshot.as_bytes()).unwrap();
            stream.write_all(b"\n").unwrap();
            stream.flush().unwrap();

            let mut reader = std::io::BufReader::new(stream);
            let mut line = String::new();
            reader.read_line(&mut line).unwrap();
            let command = oncraft_protocol::decode_command_line(line.trim_end()).unwrap();
            assert_eq!(RenderCommandKind::StartTurn, command.kind);
            thread::sleep(Duration::from_millis(100));
        });

        let mut session = NativeSession::new();
        let mut client = session
            .connect_with_protocol("127.0.0.1", port, CONNECT_TIMEOUT, ProtocolMode::Auto)
            .unwrap();
        assert!(wait_until(Duration::from_secs(2), || client.received() >= 1));
        assert_eq!("json", client.protocol());
        assert_eq!(11, client.summary().unwrap().bodies);
        client.send(RenderCommandKind::StartTurn).unwrap();
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn summary_reports_iron_yard_hud_and_scene_channel_counts() {
        let json = serde_json::json!({
            "schemaVersion": 1, "sequence": 4, "tick": 4, "systemId": "iron-yard",
            "worldPhase": "RESOLVING", "ships": [], "bodies": [],
            "ironYardHud": {"state": "playing", "mode": "none"},
            "ironYardScene": {
                "objects": [{"index": 10}, {"index": 11}],
                "meshes": [{"id": 1001, "objectIndex": 10}]
            }
        });
        let snapshot: RenderSnapshot = serde_json::from_value(json).expect("iron yard snapshot");
        let summary = BridgeSummary::from_snapshot(&snapshot);
        assert_eq!(summary.iron_yard_state.as_deref(), Some("playing"));
        assert_eq!(summary.iron_yard_objects, 2);
        assert_eq!(summary.iron_yard_meshes, 1);
    }
}
