//! Schema v2 binary framing and envelope encoding.
//!
//! Frozen wire format:
//!
//! ```text
//! frame   := "OC2\0" | payload_len u32 big-endian | payload[payload_len]
//! payload := protobuf oncraft.render.v2.RenderEnvelope
//! ```
//!
//! No compression and no checksums. Zero-length payloads, payloads above
//! [`MAX_RENDER_FRAME_PAYLOAD`], bad magic and truncated frames are rejected.

use prost::Message;

use crate::error::ProtocolError;
use crate::v2::RenderEnvelope;

pub const FRAME_MAGIC: [u8; 4] = [0x4F, 0x43, 0x32, 0x00];
pub const FRAME_HEADER_BYTES: usize = 8;
pub const MAX_RENDER_FRAME_PAYLOAD: usize = 8 * 1024 * 1024;

/// Encodes one frame. The payload must be non-empty and within the limit.
pub fn encode_frame(payload: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    if payload.is_empty() {
        return Err(ProtocolError::ZeroLengthFrame);
    }
    if payload.len() > MAX_RENDER_FRAME_PAYLOAD {
        return Err(ProtocolError::FrameTooLarge {
            bytes: payload.len() as u64,
        });
    }
    let mut frame = Vec::with_capacity(FRAME_HEADER_BYTES + payload.len());
    frame.extend_from_slice(&FRAME_MAGIC);
    frame.extend_from_slice(&(payload.len() as u32).to_be_bytes());
    frame.extend_from_slice(payload);
    Ok(frame)
}

/// Encodes an envelope into a complete frame.
pub fn encode_envelope(envelope: &RenderEnvelope) -> Result<Vec<u8>, ProtocolError> {
    encode_frame(&envelope.encode_to_vec())
}

/// Decodes one complete frame (`magic | length | payload`).
pub fn decode_frame(frame: &[u8]) -> Result<RenderEnvelope, ProtocolError> {
    if frame.len() < FRAME_HEADER_BYTES {
        return Err(ProtocolError::TruncatedFrame);
    }
    let mut magic = [0u8; 4];
    magic.copy_from_slice(&frame[..4]);
    if magic != FRAME_MAGIC {
        return Err(ProtocolError::BadFrameMagic(magic));
    }
    let declared = u32::from_be_bytes([frame[4], frame[5], frame[6], frame[7]]) as u64;
    if declared == 0 {
        return Err(ProtocolError::ZeroLengthFrame);
    }
    if declared > MAX_RENDER_FRAME_PAYLOAD as u64 {
        return Err(ProtocolError::FrameTooLarge { bytes: declared });
    }
    if frame.len() != FRAME_HEADER_BYTES + declared as usize {
        return Err(ProtocolError::TruncatedFrame);
    }
    RenderEnvelope::decode(&frame[FRAME_HEADER_BYTES..])
        .map_err(|error| ProtocolError::InvalidEnvelope(error.to_string()))
}

/// Incremental frame decoder for a socket read loop.
///
/// A framing error clears the buffer: the byte stream is no longer aligned and
/// the owner must close the connection.
#[derive(Debug, Default)]
pub struct BinaryFrameDecoder {
    buffer: Vec<u8>,
}

impl BinaryFrameDecoder {
    pub fn new() -> Self {
        Self::default()
    }

    /// Feeds bytes and returns every complete envelope decoded from them.
    pub fn push(&mut self, bytes: &[u8]) -> Result<Vec<RenderEnvelope>, ProtocolError> {
        self.buffer.extend_from_slice(bytes);
        let mut messages = Vec::new();
        loop {
            if self.buffer.len() < FRAME_MAGIC.len() {
                if !self.buffer.is_empty() && !FRAME_MAGIC.starts_with(&self.buffer) {
                    let mut found = [0u8; 4];
                    found[..self.buffer.len()].copy_from_slice(&self.buffer);
                    self.buffer.clear();
                    return Err(ProtocolError::BadFrameMagic(found));
                }
                break;
            }
            let mut magic = [0u8; 4];
            magic.copy_from_slice(&self.buffer[..4]);
            if magic != FRAME_MAGIC {
                self.buffer.clear();
                return Err(ProtocolError::BadFrameMagic(magic));
            }
            if self.buffer.len() < FRAME_HEADER_BYTES {
                break;
            }
            let declared = u32::from_be_bytes([
                self.buffer[4],
                self.buffer[5],
                self.buffer[6],
                self.buffer[7],
            ]) as u64;
            if declared == 0 {
                self.buffer.clear();
                return Err(ProtocolError::ZeroLengthFrame);
            }
            if declared > MAX_RENDER_FRAME_PAYLOAD as u64 {
                self.buffer.clear();
                return Err(ProtocolError::FrameTooLarge { bytes: declared });
            }
            let total = FRAME_HEADER_BYTES + declared as usize;
            if self.buffer.len() < total {
                break;
            }
            let envelope = {
                let payload = &self.buffer[FRAME_HEADER_BYTES..total];
                RenderEnvelope::decode(payload)
                    .map_err(|error| ProtocolError::InvalidEnvelope(error.to_string()))?
            };
            messages.push(envelope);
            self.buffer.drain(..total);
        }
        Ok(messages)
    }

    /// Call at end of stream. A non-empty remainder is a truncated frame.
    pub fn finish(&mut self) -> Result<(), ProtocolError> {
        if self.buffer.is_empty() {
            Ok(())
        } else {
            self.buffer.clear();
            Err(ProtocolError::TruncatedFrame)
        }
    }

    /// Bytes waiting for more data (diagnostics and tests).
    pub fn pending_bytes(&self) -> usize {
        self.buffer.len()
    }
}
