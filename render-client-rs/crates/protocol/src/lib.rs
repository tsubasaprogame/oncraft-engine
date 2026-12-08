//! `oncraft-protocol` — wire-совместимое зеркало рендер-контракта OnCraft.
//!
//! Область: DTO schema v1, JSON Lines framing, проверка `type`/`schemaVersion`,
//! общий лимит сообщения 8 MiB. Ни TCP, ни wgpu, ни winit: транспорт — Task 4
//! (`oncraft-native`), GPU — Task 5 (`oncraft-wgpu-renderer`).
//!
//! Источник истины полей — `render-api/.../RenderContract.kt`. Направление
//! совместимости одно: Rust подстраивается под Kotlin, не наоборот.

pub mod binary;
pub mod envelope;
pub mod error;
pub mod json_lines;
pub mod messages;
pub mod v2;

pub use binary::{
    decode_frame, encode_envelope, encode_frame, BinaryFrameDecoder, FRAME_HEADER_BYTES,
    FRAME_MAGIC, MAX_RENDER_FRAME_PAYLOAD,
};
pub use envelope::{
    encode_envelope_frame, envelope_from_command, envelope_from_hello,
    envelope_from_server_message, payload_from_envelope, EnvelopePayload,
};
pub use error::ProtocolError;
pub use json_lines::JsonLinesDecoder;
pub use messages::*;
pub use v2::{
    RENDER_BINARY_PROTOCOL_VERSION, RENDER_BINARY_SCHEMA_VERSION, RENDER_V2_CAPABILITIES,
};

use serde::Deserialize;

/// Зонд дискриминатора: читает только `type`, игнорируя остальное тело.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Envelope {
    #[serde(default)]
    r#type: Option<String>,
}

/// Декодирует одну строку JSON Lines сервер → клиент.
///
/// Порядок проверок зеркалит `RenderJson.decodeServerMessage`: сначала `type`
/// (отсутствие — `MissingType`, `COMMAND` — `NotAServerMessage`, незнакомое
/// значение — `UnknownType`), затем разбор тела, затем `schemaVersion`.
pub fn decode_server_line(line: &str) -> Result<RenderServerMessage, ProtocolError> {
    let envelope: Envelope = serde_json::from_str(line)?;
    let message_type = envelope.r#type.ok_or(ProtocolError::MissingType)?;
    let message = match message_type.as_str() {
        "SNAPSHOT" => RenderServerMessage::Snapshot(serde_json::from_str(line)?),
        "SNAPSHOT_DELTA" => RenderServerMessage::SnapshotDelta(serde_json::from_str(line)?),
        "COMMAND_ACK" => RenderServerMessage::CommandAck(serde_json::from_str(line)?),
        "PROTOCOL_ERROR" => RenderServerMessage::ProtocolError(serde_json::from_str(line)?),
        "COMMAND" => return Err(ProtocolError::NotAServerMessage),
        other => return Err(ProtocolError::UnknownType(other.to_string())),
    };
    let schema_version = message.schema_version();
    if schema_version != RENDER_SCHEMA_VERSION {
        return Err(ProtocolError::IncompatibleSchema {
            found: schema_version,
        });
    }
    Ok(message)
}

/// Декодирует строку команды клиент → сервер (зеркало `RenderJson.decodeCommand`).
pub fn decode_command_line(line: &str) -> Result<RenderCommand, ProtocolError> {
    let command: RenderCommand = serde_json::from_str(line)?;
    if command.r#type != RenderMessageType::Command {
        return Err(ProtocolError::NotACommand);
    }
    if command.schema_version != RENDER_SCHEMA_VERSION {
        return Err(ProtocolError::IncompatibleSchema {
            found: command.schema_version,
        });
    }
    Ok(command)
}

/// Кодирует команду в одну строку JSON Lines **без** завершающего `\n`
/// (как `RenderJson.encode` в Kotlin); терминатор добавляет транспорт.
pub fn encode_command_line(command: &RenderCommand) -> Result<String, ProtocolError> {
    if command.r#type != RenderMessageType::Command {
        return Err(ProtocolError::NotACommand);
    }
    if command.schema_version != RENDER_SCHEMA_VERSION {
        return Err(ProtocolError::IncompatibleSchema {
            found: command.schema_version,
        });
    }
    serde_json::to_string(command).map_err(|error| ProtocolError::Encoding(error.to_string()))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn command_type_is_not_a_server_message() {
        let line = r#"{"schemaVersion":1,"commandId":"c1","kind":"START_TURN","type":"COMMAND"}"#;
        assert_eq!(
            decode_server_line(line).unwrap_err(),
            ProtocolError::NotAServerMessage
        );
    }

    #[test]
    fn missing_type_is_rejected() {
        assert_eq!(
            decode_server_line(r#"{"schemaVersion":1}"#).unwrap_err(),
            ProtocolError::MissingType
        );
    }

    #[test]
    fn unknown_type_is_rejected() {
        let line = r#"{"type":"FUTURE_MESSAGE","schemaVersion":1}"#;
        assert_eq!(
            decode_server_line(line).unwrap_err(),
            ProtocolError::UnknownType("FUTURE_MESSAGE".to_string())
        );
    }

    #[test]
    fn wrong_schema_version_is_rejected() {
        let line = r#"{"type":"PROTOCOL_ERROR","schemaVersion":2,"code":"X","message":"y"}"#;
        assert_eq!(
            decode_server_line(line).unwrap_err(),
            ProtocolError::IncompatibleSchema { found: 2 }
        );
    }

    #[test]
    fn command_round_trip() {
        let mut command = RenderCommand::new("cmd-1", RenderCommandKind::SetAutopilot);
        command.x = Some(100);
        let line = encode_command_line(&command).unwrap();
        assert!(line.contains(r#""type":"COMMAND""#));
        let decoded = decode_command_line(&line).unwrap();
        assert_eq!(decoded, command);
    }
}
