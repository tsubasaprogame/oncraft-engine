//! Интеграционный контракт фрейминга поверх публичного API crate-а.
//! Юнит-тесты `json_lines` покрывают внутренности; здесь — сценарии
//! «читатель сокета» из Task 4: рваные чтения, пачки, переполнение.

use oncraft_protocol::{
    JsonLinesDecoder, ProtocolError, RenderServerMessage, MAX_RENDER_MESSAGE_BYTES,
};

fn error_line(code: &str) -> String {
    format!(r#"{{"type":"PROTOCOL_ERROR","schemaVersion":1,"code":"{code}","message":"m"}}"#)
}

fn ack_line(id: &str) -> String {
    format!(r#"{{"type":"COMMAND_ACK","schemaVersion":1,"commandId":"{id}","accepted":true}}"#)
}

#[test]
fn byte_by_byte_reads_assemble_messages() {
    let payload = format!("{}\n{}\n", ack_line("a"), error_line("b"));
    let mut decoder = JsonLinesDecoder::new();
    let mut total = 0;
    for byte in payload.as_bytes() {
        total += decoder.push(std::slice::from_ref(byte)).unwrap().len();
    }
    assert_eq!(total, 2);
    assert_eq!(decoder.pending_bytes(), 0);
}

#[test]
fn mixed_stream_keeps_message_order() {
    let payload = format!(
        "{}\n{}\n{}\n",
        ack_line("1"),
        error_line("2"),
        ack_line("3")
    );
    let messages = JsonLinesDecoder::new().push(payload.as_bytes()).unwrap();
    let kinds: Vec<_> = messages
        .iter()
        .map(|m| match m {
            RenderServerMessage::CommandAck(ack) => ack.command_id.clone(),
            RenderServerMessage::ProtocolError(error) => error.code.clone(),
            _ => panic!("unexpected message kind"),
        })
        .collect();
    assert_eq!(kinds, vec!["1", "2", "3"]);
}

#[test]
fn error_aborts_batch_but_decoder_recovers_after_reset_by_caller() {
    let mut decoder = JsonLinesDecoder::new();
    // Хвост без \n сверх лимита: ошибка переполнения ещё до строки.
    let tail = vec![b'x'; MAX_RENDER_MESSAGE_BYTES + 1];
    let error = decoder.push(&tail).unwrap_err();
    assert!(matches!(error, ProtocolError::MessageTooLarge { .. }));
    // Владелец соединения после MessageTooLarge обязан закрыть его;
    // декодер при этом остаётся пригодным для нового соединения.
    let messages = decoder
        .push(format!("{}\n", ack_line("fresh")).as_bytes())
        .unwrap();
    assert_eq!(messages.len(), 1);
}

#[test]
fn malformed_line_inside_batch_fails_the_whole_push() {
    let payload = format!("{}\n{{broken\n", ack_line("ok"));
    let mut decoder = JsonLinesDecoder::new();
    let error = decoder.push(payload.as_bytes()).unwrap_err();
    assert!(matches!(error, ProtocolError::MalformedJson(_)));
}

#[test]
fn crlf_only_stream_yields_nothing_instead_of_hanging() {
    // Только \n без содержимого: пустые строки пропускаются.
    let messages = JsonLinesDecoder::new()
        .push(b"\n\n\n".to_vec().as_slice())
        .unwrap();
    assert!(messages.is_empty());
}
