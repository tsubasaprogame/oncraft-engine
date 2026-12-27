//! Инкрементальный декодер JSON Lines серверного направления.
//!
//! Границы (симметрично `LimitedLineReader` моста):
//! - лимит считается по **байтам** строки, не по символам: кириллица в
//!   `title`/`body` занимает больше одного байта;
//! - строка сверх [`MAX_RENDER_MESSAGE_BYTES`] — `MessageTooLarge`, буфер
//!   сбрасывается, соединение считается непригодным (владелец соединения —
//!   Task 4 — обязан его закрыть);
//! - пустые и пробельные строки пропускаются;
//! - разрыв UTF-8 codepoint и `\n` между read-ами переживается;
//! - мост пишет `\n`; хвостовой `\r` (CRLF-пир) декодируется нормально —
//!   это JSON-whitespace и для serde_json, и для Jackson моста. Поведение
//!   зафиксировано тестом, чтобы не быть сюрпризом в обе стороны.
//!
//! Память ограничена лимитом плюс размер одного чанка `push`: вызвавшая сторона
//! читает сокет ограниченными порциями (Task 4).

use crate::messages::{RenderServerMessage, MAX_RENDER_MESSAGE_BYTES};
use crate::{decode_server_line, ProtocolError};

#[derive(Debug, Default)]
pub struct JsonLinesDecoder {
    buffer: Vec<u8>,
}

impl JsonLinesDecoder {
    pub fn new() -> Self {
        Self::default()
    }

    /// Прогоняет порцию байтов и возвращает все завершённые сообщения.
    ///
    /// При ошибке весь `push` считается отменённым: уже декодированные из этой
    /// порции сообщения не возвращаются, буфер сбрасывается.
    pub fn push(&mut self, bytes: &[u8]) -> Result<Vec<RenderServerMessage>, ProtocolError> {
        let old_len = self.buffer.len();
        self.buffer.extend_from_slice(bytes);
        let mut messages = Vec::new();
        let mut search_from = old_len;
        while let Some(rel) = self.buffer[search_from..].iter().position(|&b| b == b'\n') {
            let newline = search_from + rel;
            let mut line: Vec<u8> = self.buffer.drain(..=newline).collect();
            line.pop(); // '\n' is not part of the line
            search_from = 0;
            if line.iter().all(|&b| b.is_ascii_whitespace()) {
                continue;
            }
            if line.len() > MAX_RENDER_MESSAGE_BYTES {
                self.buffer.clear();
                return Err(ProtocolError::MessageTooLarge { bytes: line.len() });
            }
            let line = match std::str::from_utf8(&line) {
                Ok(line) => line,
                Err(_) => {
                    self.buffer.clear();
                    return Err(ProtocolError::InvalidUtf8);
                }
            };
            match decode_server_line(line) {
                Ok(message) => messages.push(message),
                Err(error) => {
                    // Drop buffered bytes after a decode error so the next push
                    // cannot skip a previously received newline.
                    self.buffer.clear();
                    return Err(error);
                }
            }
        }
        if self.buffer.len() > MAX_RENDER_MESSAGE_BYTES {
            let bytes = self.buffer.len();
            self.buffer.clear();
            return Err(ProtocolError::MessageTooLarge { bytes });
        }
        Ok(messages)
    }

    pub fn pending_bytes(&self) -> usize {
        self.buffer.len()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn error_line(code: &str) -> String {
        format!(r#"{{"type":"PROTOCOL_ERROR","schemaVersion":1,"code":"{code}","message":"тест"}}"#)
    }

    #[test]
    fn splits_utf8_codepoint_across_pushes() {
        let payload = format!("{}\n", error_line("X"));
        // Режем внутри многобайтного символа «т» (0xD1 0x82): голова кончается
        // ведущим байтом без продолжения — это и есть разрыв codepoint.
        let lead = payload.as_bytes().iter().position(|&b| b == 0xD1).unwrap();
        let split = lead + 1;
        assert!(!payload.is_char_boundary(split));
        let (head, tail) = payload.as_bytes().split_at(split);
        let mut decoder = JsonLinesDecoder::new();
        assert!(decoder.push(head).unwrap().is_empty());
        let messages = decoder.push(tail).unwrap();
        assert_eq!(messages.len(), 1);
    }

    #[test]
    fn multiple_messages_in_one_push() {
        let payload = format!("{}\n{}\n", error_line("A"), error_line("B"));
        let messages = JsonLinesDecoder::new().push(payload.as_bytes()).unwrap();
        assert_eq!(messages.len(), 2);
    }

    #[test]
    fn skips_empty_and_whitespace_lines() {
        let payload = format!("\n   \n{}\n\t\n", error_line("A"));
        let messages = JsonLinesDecoder::new().push(payload.as_bytes()).unwrap();
        assert_eq!(messages.len(), 1);
    }

    #[test]
    fn exactly_limit_bytes_is_accepted() {
        let mut line = error_line("A");
        // Добиваем длину строки до лимита пробелами внутри JSON — пробелы
        // между токенами валидны.
        while line.len() < MAX_RENDER_MESSAGE_BYTES {
            line.push(' ');
        }
        assert_eq!(line.len(), MAX_RENDER_MESSAGE_BYTES);
        let messages = JsonLinesDecoder::new()
            .push(format!("{line}\n").as_bytes())
            .unwrap();
        assert_eq!(messages.len(), 1);
    }

    #[test]
    fn over_limit_line_is_rejected_and_buffer_cleared() {
        let mut line = error_line("A");
        while line.len() <= MAX_RENDER_MESSAGE_BYTES {
            line.push(' ');
        }
        let mut decoder = JsonLinesDecoder::new();
        let payload = format!("{}\ngarbage\n", line);
        let error = decoder.push(payload.as_bytes()).unwrap_err();
        assert_eq!(error, ProtocolError::MessageTooLarge { bytes: line.len() });
        assert_eq!(decoder.pending_bytes(), 0);
        // Буфер сброшен: после ошибки декодер продолжит с чистого состояния.
        let messages = decoder
            .push(format!("{}\n", error_line("B")).as_bytes())
            .unwrap();
        assert_eq!(messages.len(), 1);
    }

    #[test]
    fn unterminated_tail_is_retained() {
        let mut decoder = JsonLinesDecoder::new();
        assert!(decoder.push(error_line("A").as_bytes()).unwrap().is_empty());
        assert_eq!(decoder.pending_bytes(), error_line("A").len());
        let messages = decoder.push(b"\n").unwrap();
        assert_eq!(messages.len(), 1);
        assert_eq!(decoder.pending_bytes(), 0);
    }

    #[test]
    fn crlf_line_is_tolerated() {
        // Мост пишет \n, но хвостовой \r — валидный JSON-whitespace для
        // serde_json, как и для Jackson моста. Поведение зафиксировано,
        // чтобы CRLF-пир не был сюрпризом в обе стороны.
        let line = format!("{}\r\n", error_line("A"));
        let messages = JsonLinesDecoder::new().push(line.as_bytes()).unwrap();
        assert_eq!(messages.len(), 1);
    }

    #[test]
    fn invalid_utf8_line_is_rejected() {
        let mut payload = error_line("A").into_bytes();
        // Портим многобайтный символ кириллицы: 0xD1 без продолжающего байта.
        let position = payload.iter().position(|&b| b == 0xD1).unwrap();
        payload.insert(position + 1, b'\n');
        let error = JsonLinesDecoder::new().push(&payload).unwrap_err();
        assert_eq!(error, ProtocolError::InvalidUtf8);
    }

    #[test]
    fn chunked_over_limit_without_newline_is_rejected_and_clears_buffer() {
        let mut decoder = JsonLinesDecoder::new();
        let chunk = vec![b'x'; 64 * 1024];
        let total = MAX_RENDER_MESSAGE_BYTES + 1;
        let mut sent = 0usize;
        while sent < total {
            let remaining = total - sent;
            let n = remaining.min(chunk.len());
            let result = decoder.push(&chunk[..n]);
            sent += n;
            if sent > MAX_RENDER_MESSAGE_BYTES {
                let error = result.unwrap_err();
                assert_eq!(error, ProtocolError::MessageTooLarge { bytes: total });
                assert_eq!(decoder.pending_bytes(), 0);
                // Decoder remains usable after the overflow.
                let messages = decoder
                    .push(format!("{}\n", error_line("B")).as_bytes())
                    .unwrap();
                assert_eq!(messages.len(), 1);
                return;
            } else {
                assert!(result.unwrap().is_empty());
            }
        }
        panic!("expected over-limit error");
    }

    #[test]
    fn decode_error_clears_buffer_and_next_push_starts_clean() {
        let mut decoder = JsonLinesDecoder::new();
        let payload = format!("{{not json}}\n{}\n{{\"partial\"", error_line("A"));
        let error = decoder.push(payload.as_bytes()).unwrap_err();
        assert!(matches!(error, ProtocolError::MalformedJson(_)));
        assert_eq!(decoder.pending_bytes(), 0);

        let messages = decoder
            .push(format!("{}\n", error_line("B")).as_bytes())
            .unwrap();
        assert_eq!(messages.len(), 1);
    }
}
