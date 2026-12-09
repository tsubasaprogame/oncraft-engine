//! Minimal RFC 4648 base64 for the inline preview session response.
//!
//! The preview crate intentionally keeps its dependency set small, so this is a
//! self-contained implementation instead of a new crate dependency. Only the
//! standard alphabet (`A-Z a-z 0-9 + /`) with mandatory `=` padding is
//! supported: the session protocol is internal and both ends live in this
//! repository.

const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

/// Encode `bytes` with the standard RFC 4648 alphabet and `=` padding.
pub fn encode(bytes: &[u8]) -> String {
    let mut encoded = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for chunk in bytes.chunks(3) {
        let first = chunk[0];
        let second = chunk.get(1).copied().unwrap_or(0);
        let third = chunk.get(2).copied().unwrap_or(0);
        encoded.push(char::from(ALPHABET[(first >> 2) as usize]));
        encoded.push(char::from(
            ALPHABET[((first & 0x03) << 4 | second >> 4) as usize],
        ));
        encoded.push(if chunk.len() > 1 {
            char::from(ALPHABET[((second & 0x0f) << 2 | third >> 6) as usize])
        } else {
            '='
        });
        encoded.push(if chunk.len() > 2 {
            char::from(ALPHABET[(third & 0x3f) as usize])
        } else {
            '='
        });
    }
    encoded
}

/// Decode strictly padded standard-alphabet base64.
///
/// Whitespace, line breaks and unpadded input are rejected: the session
/// transport is line-delimited JSON, so a decoder that silently skips bytes
/// would hide protocol corruption.
pub fn decode(text: &str) -> Result<Vec<u8>, String> {
    let bytes = text.as_bytes();
    if !bytes.len().is_multiple_of(4) {
        return Err(format!(
            "base64 length {} is not a multiple of 4",
            bytes.len()
        ));
    }

    let mut decoded = Vec::with_capacity(bytes.len() / 4 * 3);
    let chunk_count = bytes.len() / 4;
    let mut padding = 0usize;
    for (index, chunk) in bytes.chunks(4).enumerate() {
        let last_chunk = index + 1 == chunk_count;
        let mut values = [0u8; 4];
        for (slot, &byte) in chunk.iter().enumerate() {
            if byte == b'=' {
                if !last_chunk || slot < 2 {
                    return Err("base64 padding is only allowed at the end".to_string());
                }
                padding += 1;
                continue;
            }
            if padding > 0 {
                return Err("base64 padding must terminate the input".to_string());
            }
            values[slot] = decode_symbol(byte)?;
        }

        let triple = u32::from(values[0]) << 18
            | u32::from(values[1]) << 12
            | u32::from(values[2]) << 6
            | u32::from(values[3]);
        decoded.push((triple >> 16) as u8);
        if padding < 2 {
            decoded.push((triple >> 8) as u8);
        }
        if padding < 1 {
            decoded.push(triple as u8);
        }
    }
    Ok(decoded)
}

fn decode_symbol(byte: u8) -> Result<u8, String> {
    match byte {
        b'A'..=b'Z' => Ok(byte - b'A'),
        b'a'..=b'z' => Ok(byte - b'a' + 26),
        b'0'..=b'9' => Ok(byte - b'0' + 52),
        b'+' => Ok(62),
        b'/' => Ok(63),
        _ => Err(format!(
            "base64 contains invalid byte 0x{byte:02x} ({:?})",
            char::from(byte)
        )),
    }
}

#[cfg(test)]
mod tests {
    use super::{decode, encode};

    #[test]
    fn matches_the_rfc4648_test_vectors() {
        for (raw, encoded) in [
            ("", ""),
            ("f", "Zg=="),
            ("fo", "Zm8="),
            ("foo", "Zm9v"),
            ("foob", "Zm9vYg=="),
            ("fooba", "Zm9vYmE="),
            ("foobar", "Zm9vYmFy"),
        ] {
            assert_eq!(encoded, encode(raw.as_bytes()), "encode {raw:?}");
            assert_eq!(
                raw.as_bytes(),
                decode(encoded).expect("decode").as_slice(),
                "decode {encoded:?}"
            );
        }
    }

    #[test]
    fn round_trips_every_byte_value_and_alignment() {
        for length in 0..=64usize {
            let raw: Vec<u8> = (0..length).map(|index| (index * 37 % 256) as u8).collect();
            let encoded = encode(&raw);
            assert_eq!(raw, decode(&encoded).expect("round trip"), "len {length}");
        }
        let all_bytes: Vec<u8> = (0..=255).collect();
        assert_eq!(all_bytes, decode(&encode(&all_bytes)).expect("all bytes"));
    }

    #[test]
    fn rejects_malformed_input() {
        for text in [
            "Zm9vYg",   // length not a multiple of 4
            "Zg=",      // truncated padding
            "Zg==Zg==", // padding before the end
            "Z====",    // padding in the first slot
            "====",     // padding only
            "Z!==",     // invalid symbol
            "Zg==\n",   // trailing whitespace
        ] {
            assert!(decode(text).is_err(), "expected {text:?} to be rejected");
        }
    }
}
