//! Ошибки протокольного слоя.
//!
//! `RenderProtocolError` (DTO сообщения `PROTOCOL_ERROR`) живёт в
//! [`crate::messages`]; здесь — ошибка самого crate-а.

use std::fmt;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProtocolError {
    /// Строка не является корректным JSON.
    MalformedJson(String),
    /// Ошибка кодирования исходящего сообщения (недостижима для текущих DTO,
    /// но `serde_json::to_string` возвращает `Result`).
    Encoding(String),
    /// В сообщении нет дискриминатора `type`.
    MissingType,
    /// `type` не входит в контракт schema v1.
    UnknownType(String),
    /// `COMMAND` — клиентское сообщение, серверным быть не может.
    NotAServerMessage,
    /// `decode_command_line` получил не-`COMMAND`.
    NotACommand,
    /// `schemaVersion` отличается от [`crate::RENDER_SCHEMA_VERSION`].
    IncompatibleSchema { found: u32 },
    /// Строка сообщения превысила [`crate::MAX_RENDER_MESSAGE_BYTES`].
    /// Соединение после этого непригодно: буфер декодера сброшен,
    /// частичный снапшот наружу не отдаётся.
    MessageTooLarge { bytes: usize },
    /// Строка не является валидным UTF-8.
    InvalidUtf8,
    /// Binary frame does not start with the `OC2\0` magic.
    BadFrameMagic([u8; 4]),
    /// Binary frame declares a zero-length payload.
    ZeroLengthFrame,
    /// Binary frame payload exceeds [`crate::MAX_RENDER_FRAME_PAYLOAD`].
    FrameTooLarge { bytes: u64 },
    /// The connection ended in the middle of a frame.
    TruncatedFrame,
    /// Payload is not a valid `RenderEnvelope` protobuf message.
    InvalidEnvelope(String),
    /// v1 DTO <-> protobuf JSON conversion failed.
    EnvelopeConversion(String),
}

impl fmt::Display for ProtocolError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::MalformedJson(detail) => write!(f, "malformed JSON: {detail}"),
            Self::Encoding(detail) => write!(f, "encoding failure: {detail}"),
            Self::MissingType => write!(f, "missing message type"),
            Self::UnknownType(found) => write!(f, "unknown message type: {found}"),
            Self::NotAServerMessage => write!(f, "COMMAND is not a server message"),
            Self::NotACommand => write!(f, "expected COMMAND message"),
            Self::IncompatibleSchema { found } => {
                write!(f, "incompatible schema version: {found}")
            }
            Self::MessageTooLarge { bytes } => {
                write!(f, "message exceeds {bytes} bytes limit")
            }
            Self::InvalidUtf8 => write!(f, "line is not valid UTF-8"),
            Self::BadFrameMagic(found) => write!(
                f,
                "bad binary frame magic: {:02X} {:02X} {:02X} {:02X}",
                found[0], found[1], found[2], found[3]
            ),
            Self::ZeroLengthFrame => write!(f, "binary frame payload length must not be zero"),
            Self::FrameTooLarge { bytes } => write!(
                f,
                "binary frame payload {bytes} exceeds {} bytes",
                crate::MAX_RENDER_FRAME_PAYLOAD
            ),
            Self::TruncatedFrame => write!(f, "truncated binary frame"),
            Self::InvalidEnvelope(detail) => write!(f, "invalid render envelope: {detail}"),
            Self::EnvelopeConversion(detail) => {
                write!(f, "render envelope conversion failed: {detail}")
            }
        }
    }
}

impl std::error::Error for ProtocolError {}

impl From<serde_json::Error> for ProtocolError {
    fn from(error: serde_json::Error) -> Self {
        Self::MalformedJson(error.to_string())
    }
}
