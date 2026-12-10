//! Permissive MP3/FLAC decoders exposed to the JVM audio backend via JNI.
//!
//! MP3 uses minimp3 (MIT); FLAC uses claxon (Apache-2.0). Both decoders are
//! memory-only: the JVM reads the file and passes the bytes in, and this crate
//! returns one contiguous payload:
//!
//! ```text
//! offset  size  meaning
//! 0       4     sample rate, little-endian u32
//! 4       2     channel count, little-endian u16 (1 or 2)
//! 6       2     reserved, zero
//! 8       ..    interleaved signed 16-bit little-endian PCM
//! ```
//!
//! The JNI entry points translate every error into `java/io/IOException` and
//! catch Rust panics at the FFI boundary. Missing native libraries are a JVM
//! concern: the Kotlin loader reports them as an unsupported codec instead of
//! calling into this crate.

use std::io::Cursor;
use std::panic::{catch_unwind, AssertUnwindSafe};

use jni::objects::{JByteArray, JObject};
use jni::sys::{jbyteArray, jstring};
use jni::JNIEnv;

pub const VERSION: &str = env!("CARGO_PKG_VERSION");
const PCM_HEADER_BYTES: usize = 8;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DecodeError {
    EmptyInput,
    Unsupported(String),
    Malformed(String),
}

impl std::fmt::Display for DecodeError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            DecodeError::EmptyInput => formatter.write_str("audio input is empty"),
            DecodeError::Unsupported(message) => write!(formatter, "unsupported audio: {message}"),
            DecodeError::Malformed(message) => write!(formatter, "malformed audio: {message}"),
        }
    }
}

impl std::error::Error for DecodeError {}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DecodedPcm {
    pub sample_rate: u32,
    pub channels: u16,
    pub samples: Vec<i16>,
}

impl DecodedPcm {
    /// Serializes metadata and interleaved PCM into the JNI payload format.
    pub fn to_payload(&self) -> Vec<u8> {
        let mut payload = Vec::with_capacity(PCM_HEADER_BYTES + self.samples.len() * 2);
        payload.extend_from_slice(&self.sample_rate.to_le_bytes());
        payload.extend_from_slice(&self.channels.to_le_bytes());
        payload.extend_from_slice(&[0, 0]);
        for sample in &self.samples {
            payload.extend_from_slice(&sample.to_le_bytes());
        }
        payload
    }
}

/// Decodes an entire MP3 file held in memory.
///
/// Uses the raw minimp3 0.6.x C bindings directly (`minimp3-sys`). The safe
/// `minimp3` wrapper is intentionally not used: 0.6.1 pulls the vulnerable
/// `slice-ring-buffer` crate (RUSTSEC-2025-0044). Raw decoding needs no ring
/// buffer because the whole input is already in memory.
pub fn decode_mp3(data: &[u8]) -> Result<DecodedPcm, DecodeError> {
    if data.is_empty() {
        return Err(DecodeError::EmptyInput);
    }

    let mut decoder = std::mem::MaybeUninit::<minimp3_sys::mp3dec_t>::uninit();
    // SAFETY: `mp3dec_init` initialises all fields of the uninitialised struct.
    unsafe { minimp3_sys::mp3dec_init(decoder.as_mut_ptr()) };
    // SAFETY: the struct is fully initialised by `mp3dec_init`.
    let mut decoder = unsafe { decoder.assume_init() };

    let mut sample_rate = 0u32;
    let mut channels = 0usize;
    let mut samples = Vec::new();
    let mut pcm = vec![0i16; minimp3_sys::MINIMP3_MAX_SAMPLES_PER_FRAME as usize * 2];
    let mut offset = 0usize;

    while offset < data.len() {
        let mut info = std::mem::MaybeUninit::<minimp3_sys::mp3dec_frame_info_t>::zeroed();
        let available = (data.len() - offset).min(i32::MAX as usize) as i32;
        // SAFETY: `data`/`pcm`/`info` are valid for the given lengths and the
        // decoder was initialised above. `available` is clamped to i32.
        let decoded = unsafe {
            minimp3_sys::mp3dec_decode_frame(
                &mut decoder,
                data.as_ptr().add(offset),
                available,
                pcm.as_mut_ptr(),
                info.as_mut_ptr(),
            )
        };
        // SAFETY: `mp3dec_decode_frame` writes the frame info even on failure.
        let info = unsafe { info.assume_init() };
        let consumed = info.frame_bytes.max(0) as usize;

        if decoded > 0 {
            let frame_channels = info.channels;
            if !(1..=2).contains(&frame_channels) || info.hz <= 0 {
                return Err(DecodeError::Unsupported(format!(
                    "MP3 frame has sample rate {} and {} channels",
                    info.hz, frame_channels
                )));
            }
            if samples.is_empty() {
                sample_rate = info.hz as u32;
                channels = frame_channels as usize;
            } else if info.hz as u32 != sample_rate || frame_channels as usize != channels {
                return Err(DecodeError::Malformed(
                    "MP3 stream changes sample rate or channel count".to_string(),
                ));
            }
            let frame_samples = decoded as usize * channels;
            if frame_samples > pcm.len() {
                return Err(DecodeError::Malformed(format!(
                    "MP3 frame produced {frame_samples} samples, buffer holds {}",
                    pcm.len()
                )));
            }
            samples.extend_from_slice(&pcm[..frame_samples]);
        }

        if consumed == 0 {
            // No complete frame at this offset: advance one byte and resync.
            offset += 1;
        } else {
            offset += consumed;
        }
    }

    finish(sample_rate, channels, samples, "MP3")
}

/// Decodes an entire FLAC file held in memory.
pub fn decode_flac(data: &[u8]) -> Result<DecodedPcm, DecodeError> {
    if data.is_empty() {
        return Err(DecodeError::EmptyInput);
    }

    let mut reader = claxon::FlacReader::new(Cursor::new(data)).map_err(|error| {
        DecodeError::Malformed(format!("FLAC header could not be read: {error}"))
    })?;
    let info = reader.streaminfo();
    if !(1..=2).contains(&info.channels) {
        return Err(DecodeError::Unsupported(format!(
            "FLAC has {} channels; only mono and stereo are supported",
            info.channels
        )));
    }
    if info.sample_rate == 0 || info.bits_per_sample == 0 || info.bits_per_sample > 32 {
        return Err(DecodeError::Unsupported(format!(
            "FLAC has sample rate {} and {} bits per sample",
            info.sample_rate, info.bits_per_sample
        )));
    }

    let mut samples = Vec::new();
    for sample in reader.samples() {
        let sample = sample
            .map_err(|error| DecodeError::Malformed(format!("FLAC decode failed: {error}")))?;
        samples.push(to_i16(sample, info.bits_per_sample));
    }

    finish(info.sample_rate, info.channels as usize, samples, "FLAC")
}

fn finish(
    sample_rate: u32,
    channels: usize,
    samples: Vec<i16>,
    codec: &str,
) -> Result<DecodedPcm, DecodeError> {
    if sample_rate == 0 {
        return Err(DecodeError::Malformed(format!(
            "{codec} has no sample rate"
        )));
    }
    if !(1..=2).contains(&channels) {
        return Err(DecodeError::Unsupported(format!(
            "{codec} has {channels} channels; only mono and stereo are supported"
        )));
    }
    if samples.is_empty() {
        return Err(DecodeError::Malformed(format!(
            "{codec} contains no decodable frames"
        )));
    }
    if !samples.len().is_multiple_of(channels) {
        return Err(DecodeError::Malformed(format!(
            "{codec} produced {} samples, not a multiple of {channels} channels",
            samples.len()
        )));
    }
    Ok(DecodedPcm {
        sample_rate,
        channels: channels as u16,
        samples,
    })
}

fn to_i16(sample: i32, bits: u32) -> i16 {
    if bits >= 16 {
        (sample >> (bits.min(32) - 16)) as i16
    } else {
        (sample << (16 - bits)) as i16
    }
}

fn throw(env: &mut JNIEnv<'_>, message: impl AsRef<str>) -> jbyteArray {
    let _ = env.throw_new("java/io/IOException", message.as_ref());
    unsafe { JByteArray::from_raw(std::ptr::null_mut()) }.into_raw()
}

fn decode_to_jni(
    mut env: JNIEnv<'_>,
    input: JByteArray<'_>,
    codec: fn(&[u8]) -> Result<DecodedPcm, DecodeError>,
) -> jbyteArray {
    let bytes = match env.convert_byte_array(&input) {
        Ok(bytes) => bytes,
        Err(error) => return throw(&mut env, format!("could not read JNI byte array: {error}")),
    };

    let result = catch_unwind(AssertUnwindSafe(|| codec(&bytes)));
    match result {
        Ok(Ok(pcm)) => match env.byte_array_from_slice(&pcm.to_payload()) {
            Ok(array) => array.into_raw(),
            Err(error) => throw(
                &mut env,
                format!("could not create JNI byte array: {error}"),
            ),
        },
        Ok(Err(error)) => throw(&mut env, error.to_string()),
        Err(_) => throw(&mut env, "native audio decoder panicked"),
    }
}

#[no_mangle]
pub extern "system" fn Java_org_oncraft_audio_openal_decode_NativeAudioCodecs_nativeVersion(
    env: JNIEnv<'_>,
    _this: JObject<'_>,
) -> jstring {
    match env.new_string(VERSION) {
        Ok(version) => version.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_org_oncraft_audio_openal_decode_NativeAudioCodecs_decodeMp3Native(
    env: JNIEnv<'_>,
    _this: JObject<'_>,
    input: JByteArray<'_>,
) -> jbyteArray {
    decode_to_jni(env, input, decode_mp3)
}

#[no_mangle]
pub extern "system" fn Java_org_oncraft_audio_openal_decode_NativeAudioCodecs_decodeFlacNative(
    env: JNIEnv<'_>,
    _this: JObject<'_>,
    input: JByteArray<'_>,
) -> jbyteArray {
    decode_to_jni(env, input, decode_flac)
}

#[cfg(test)]
mod tests {
    use super::*;
    use flacenc::component::BitRepr;
    use flacenc::error::Verify;

    const SAMPLE_RATE: usize = 44_100;
    const CHANNELS: usize = 2;

    fn generated_flac(bit_depth: usize) -> Vec<u8> {
        let frames = 4096usize;
        let max = (1i32 << (bit_depth - 1)) - 1;
        let samples: Vec<i32> = (0..frames)
            .flat_map(|index| {
                let phase = index as f64 / 32.0;
                let value = (phase.sin() * (max as f64 * 0.5)) as i32;
                [value, -value]
            })
            .collect();

        let config = flacenc::config::Encoder::default()
            .into_verified()
            .expect("valid encoder config");
        let source =
            flacenc::source::MemSource::from_samples(&samples, CHANNELS, bit_depth, SAMPLE_RATE);
        let stream = flacenc::encode_with_fixed_block_size(&config, source, config.block_size)
            .expect("FLAC encoding must succeed");
        let mut sink = flacenc::bitsink::ByteSink::new();
        stream
            .write(&mut sink)
            .expect("FLAC serialization must succeed");
        sink.as_slice().to_vec()
    }

    fn silent_mp3_frames(frame_count: usize) -> Vec<u8> {
        // MPEG-1 Layer III, 128 kbps, 44.1 kHz, stereo, no CRC.
        const HEADER: [u8; 4] = [0xFF, 0xFB, 0x90, 0x00];
        const FRAME_BYTES: usize = 417;
        let mut bytes = Vec::with_capacity(frame_count * FRAME_BYTES);
        for _ in 0..frame_count {
            bytes.extend_from_slice(&HEADER);
            bytes.resize(bytes.len() + FRAME_BYTES - HEADER.len(), 0);
        }
        bytes
    }

    #[test]
    fn decodes_generated_flac_16_bit() {
        let flac = generated_flac(16);
        let pcm = decode_flac(&flac).expect("generated FLAC must decode");

        assert_eq!(pcm.sample_rate as usize, SAMPLE_RATE);
        assert_eq!(pcm.channels as usize, CHANNELS);
        assert_eq!(pcm.samples.len(), 4096 * CHANNELS);
        assert!(pcm.samples.iter().any(|sample| *sample != 0));
    }

    #[test]
    fn decodes_generated_flac_24_bit_to_pcm16() {
        let flac = generated_flac(24);
        let pcm = decode_flac(&flac).expect("24-bit FLAC must decode");

        assert_eq!(pcm.channels as usize, CHANNELS);
        assert_eq!(pcm.samples.len(), 4096 * CHANNELS);
        assert!(pcm.samples.iter().any(|sample| *sample != 0));
    }

    #[test]
    fn decodes_minimal_silent_mp3() {
        let mp3 = silent_mp3_frames(8);
        let pcm = decode_mp3(&mp3).expect("silent MP3 frames must decode");

        assert_eq!(pcm.sample_rate, 44_100);
        assert_eq!(pcm.channels, 2);
        assert!(!pcm.samples.is_empty());
        assert!(pcm.samples.iter().all(|sample| *sample == 0));
    }

    #[test]
    fn rejects_empty_and_malformed_input_without_panicking() {
        assert!(matches!(decode_mp3(&[]), Err(DecodeError::EmptyInput)));
        assert!(matches!(decode_flac(&[]), Err(DecodeError::EmptyInput)));
        assert!(decode_mp3(&[0u8; 128]).is_err());
        assert!(decode_mp3(b"not an mp3 file at all").is_err());
        assert!(decode_flac(b"not a flac file at all").is_err());
        assert!(decode_flac(b"fLaC").is_err());
    }

    #[test]
    fn rejects_truncated_streams() {
        let flac = generated_flac(16);
        assert!(decode_flac(&flac[..flac.len() / 2]).is_err());

        let mp3 = silent_mp3_frames(4);
        assert!(decode_mp3(&mp3[..6]).is_err());
    }

    #[test]
    fn payload_has_metadata_header_and_interleaved_pcm() {
        let pcm = DecodedPcm {
            sample_rate: 48_000,
            channels: 2,
            samples: vec![1, -1, 256, -256],
        };
        let payload = pcm.to_payload();

        assert_eq!(payload.len(), PCM_HEADER_BYTES + 8);
        assert_eq!(
            u32::from_le_bytes(payload[0..4].try_into().unwrap()),
            48_000
        );
        assert_eq!(u16::from_le_bytes(payload[4..6].try_into().unwrap()), 2);
        assert_eq!(&payload[6..8], &[0, 0]);
        assert_eq!(i16::from_le_bytes(payload[8..10].try_into().unwrap()), 1);
        assert_eq!(i16::from_le_bytes(payload[10..12].try_into().unwrap()), -1);
    }

    #[test]
    fn downshifts_high_bit_depth_samples() {
        assert_eq!(to_i16(0x7F_FFFF, 24), 0x7FFF);
        assert_eq!(to_i16(-0x80_0000, 24), -0x8000);
        assert_eq!(to_i16(12, 16), 12);
        assert_eq!(to_i16(0x7F, 8), 0x7F00);
    }
}
