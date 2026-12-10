//! Safe, cook-time wrapper around `basis-universal` for BC7 KTX2 cooking.
//!
//! The upstream Rust bindings expose `Compressor::init`/`process` as `unsafe`
//! because the vendored C++ library does not validate every parameter. This
//! crate keeps those calls in one place, validates the input up front, and
//! exposes only safe functions. It always uses a single job-pool thread so the
//! output is reproducible for the same input, options and binary.
//!
//! The encoder itself produces a `.basis` intermediate (UASTC 4×4). The
//! intermediate is not written to disk: every mip level is transcoded to BC7
//! blocks, which the KTX2 muxer in `oncraft-render-import` stores as a standard
//! `VK_FORMAT_BC7_UNORM/SRGB_BLOCK` container. This path is deliberately
//! storage-format based: the renderer already uploads BC7 KTX2 as-is and does
//! not ship a BasisLZ/UASTC transcoder.

#![deny(unsafe_op_in_unsafe_fn)]

use basis_universal::{
    BasisTextureFormat, ColorSpace, Compressor, CompressorParams, TranscodeParameters, Transcoder,
    TranscoderTextureFormat, UserData, UASTC_QUALITY_MAX, UASTC_QUALITY_MIN,
};
use thiserror::Error;

/// Human-readable encoder name recorded in cooked metadata.
pub const ENCODER_NAME: &str = "basis-universal";
/// Encoder crate version recorded in cooked metadata. Keep in sync with the
/// `basis-universal` dependency in `Cargo.toml`; the crate does not export its
/// own version at runtime.
pub const ENCODER_VERSION: &str = "0.3.1";
/// Highest texture dimension accepted by the vendored encoder.
pub const MAX_DIMENSION: u32 = basis_universal::TEXTURE_DIMENSION_MAX;
/// One BC7 mip level with its exact pixel dimensions.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Bc7Level {
    pub width: u32,
    pub height: u32,
    /// Tightly packed 4×4 BC7 blocks, `ceil(width/4) * ceil(height/4) * 16`
    /// bytes.
    pub blocks: Vec<u8>,
}

/// Encoder/transcoder failure. Messages are stable enough for cook logs and
/// CLI output; they never contain absolute paths or timestamps.
#[derive(Debug, Error)]
pub enum EncodeError {
    #[error("invalid texture encode input: {0}")]
    InvalidInput(String),
    #[error("basis-universal encoder rejected the request: {0}")]
    Encoder(String),
    #[error("basis-universal transcode failed: {0}")]
    Transcode(String),
}

/// Encode tightly packed RGBA8 pixels to a BC7 mip chain.
///
/// `quality` is the UASTC pack level (`0..=4`, where `2` is the upstream
/// default). `srgb` selects sRGB colour metrics and mip filtering; normal maps
/// must use `normal_map = true` with `srgb = false`. When `mipmaps` is true the
/// chain stops at `min_mip_dimension` (BC7 uploads require 4×4-aligned levels,
/// so callers normally pass `4`).
#[allow(clippy::too_many_arguments)]
pub fn encode_bc7(
    rgba: &[u8],
    width: u32,
    height: u32,
    quality: u8,
    srgb: bool,
    normal_map: bool,
    mipmaps: bool,
    min_mip_dimension: u32,
) -> Result<Vec<Bc7Level>, EncodeError> {
    validate_input(
        rgba,
        width,
        height,
        quality,
        srgb,
        normal_map,
        min_mip_dimension,
    )?;

    let mut params = CompressorParams::new();
    params.set_print_status_to_stdout(false);
    params.set_basis_format(BasisTextureFormat::UASTC4x4);
    params.set_uastc_quality_level(u32::from(quality));
    params.set_generate_mipmaps(mipmaps);
    if mipmaps {
        params.set_mipmap_smallest_dimension(min_mip_dimension);
    }
    params.set_color_space(if srgb {
        ColorSpace::Srgb
    } else {
        ColorSpace::Linear
    });
    params.set_rdo_uastc(None);
    if normal_map {
        params.tune_for_normal_maps();
    }
    params.set_userdata(UserData {
        userdata0: 0,
        userdata1: 0,
    });

    {
        let mut image = params.source_image_mut(0);
        image.init(rgba, width, height, 4);
    }

    // The unsafe calls are the only interface to the vendored C++ codec. All
    // scalar parameters and the source buffer were validated above.
    let mut compressor = Compressor::new(1);
    let initialized = unsafe { compressor.init(&params) };
    if !initialized {
        return Err(EncodeError::Encoder(
            "compressor rejected the validated parameters".to_owned(),
        ));
    }
    unsafe { compressor.process() }.map_err(|code| {
        EncodeError::Encoder(format!("compression failed with error code {code:?}"))
    })?;

    let basis = compressor.basis_file();
    if basis.is_empty() {
        return Err(EncodeError::Encoder(
            "compressor produced an empty .basis payload".to_owned(),
        ));
    }

    let mut transcoder = Transcoder::new();
    if !transcoder.validate_header(basis) {
        return Err(EncodeError::Encoder(
            "compressor produced a .basis payload with an invalid header".to_owned(),
        ));
    }
    let basis_format = transcoder.basis_texture_format(basis);
    if !basis_format.can_transcode_to_format(TranscoderTextureFormat::BC7_RGBA) {
        return Err(EncodeError::Transcode(
            "this basis-universal build cannot transcode UASTC to BC7".to_owned(),
        ));
    }
    if transcoder.image_count(basis) != 1 {
        return Err(EncodeError::Transcode(format!(
            "expected one image, encoder produced {}",
            transcoder.image_count(basis)
        )));
    }

    transcoder
        .prepare_transcoding(basis)
        .map_err(|()| EncodeError::Transcode("failed to prepare transcoding".to_owned()))?;

    let level_count = transcoder.image_level_count(basis, 0);
    if level_count == 0 {
        return Err(EncodeError::Transcode(
            "encoder produced no mip levels".to_owned(),
        ));
    }

    let mut levels = Vec::with_capacity(level_count as usize);
    for level in 0..level_count {
        let description = transcoder
            .image_level_description(basis, 0, level)
            .ok_or_else(|| {
                EncodeError::Transcode(format!("mip level {level} has no description"))
            })?;
        let expected_width = (width >> level).max(1);
        let expected_height = (height >> level).max(1);
        // Stop before a non-base level that would be smaller than the requested
        // minimum in either axis. BC7 uploads need both axes block-aligned, so
        // a 4x2 tail level is not usable even though its encoded size is valid.
        if level > 0 && (expected_width < min_mip_dimension || expected_height < min_mip_dimension)
        {
            break;
        }
        if description.original_width != expected_width
            || description.original_height != expected_height
        {
            return Err(EncodeError::Transcode(format!(
                "mip level {level} is {}x{}, expected {expected_width}x{expected_height}",
                description.original_width, description.original_height
            )));
        }
        let expected_bytes =
            expected_width.div_ceil(4) as usize * expected_height.div_ceil(4) as usize * 16;
        let blocks = transcoder
            .transcode_image_level(
                basis,
                TranscoderTextureFormat::BC7_RGBA,
                TranscodeParameters {
                    image_index: 0,
                    level_index: level,
                    ..TranscodeParameters::default()
                },
            )
            .map_err(|error| {
                EncodeError::Transcode(format!("mip level {level} failed: {error:?}"))
            })?;
        if blocks.len() != expected_bytes {
            return Err(EncodeError::Transcode(format!(
                "mip level {level} produced {} bytes, expected {expected_bytes}",
                blocks.len()
            )));
        }
        levels.push(Bc7Level {
            width: expected_width,
            height: expected_height,
            blocks,
        });
    }

    transcoder.end_transcoding();
    Ok(levels)
}

fn validate_input(
    rgba: &[u8],
    width: u32,
    height: u32,
    quality: u8,
    srgb: bool,
    normal_map: bool,
    min_mip_dimension: u32,
) -> Result<(), EncodeError> {
    if width == 0 || height == 0 {
        return Err(EncodeError::InvalidInput(format!(
            "dimensions must be non-zero, got {width}x{height}"
        )));
    }
    if width > MAX_DIMENSION || height > MAX_DIMENSION {
        return Err(EncodeError::InvalidInput(format!(
            "dimensions {width}x{height} exceed the encoder maximum {MAX_DIMENSION}"
        )));
    }
    let expected = (width as usize)
        .checked_mul(height as usize)
        .and_then(|pixels| pixels.checked_mul(4))
        .ok_or_else(|| EncodeError::InvalidInput("pixel count overflows usize".to_owned()))?;
    if rgba.len() != expected {
        return Err(EncodeError::InvalidInput(format!(
            "RGBA8 payload has {} bytes, expected {expected}",
            rgba.len()
        )));
    }
    if !(UASTC_QUALITY_MIN..=UASTC_QUALITY_MAX).contains(&u32::from(quality)) {
        return Err(EncodeError::InvalidInput(format!(
            "quality {quality} is outside {UASTC_QUALITY_MIN}..={UASTC_QUALITY_MAX}"
        )));
    }
    if normal_map && srgb {
        return Err(EncodeError::InvalidInput(
            "normal maps must be linear, not sRGB".to_owned(),
        ));
    }
    if min_mip_dimension == 0 {
        return Err(EncodeError::InvalidInput(
            "minimum mip dimension must be at least 1".to_owned(),
        ));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn gradient(width: u32, height: u32) -> Vec<u8> {
        let mut pixels = Vec::with_capacity(width as usize * height as usize * 4);
        for y in 0..height {
            for x in 0..width {
                pixels.extend_from_slice(&[
                    (x * 255 / width.max(1)) as u8,
                    (y * 255 / height.max(1)) as u8,
                    128,
                    255,
                ]);
            }
        }
        pixels
    }

    #[test]
    fn encodes_eight_by_eight_to_two_bc7_levels() {
        let levels = encode_bc7(&gradient(8, 8), 8, 8, 2, false, false, true, 4).unwrap();
        assert_eq!(2, levels.len());
        assert_eq!((8, 8), (levels[0].width, levels[0].height));
        assert_eq!(64, levels[0].blocks.len());
        assert_eq!((4, 4), (levels[1].width, levels[1].height));
        assert_eq!(16, levels[1].blocks.len());
    }

    #[test]
    fn stops_before_a_mip_tail_narrower_than_four_texels() {
        // basis-universal stops by max dimension; the wrapper must drop a 4x2
        // tail because BC7 uploads need both axes block-aligned.
        let levels = encode_bc7(&gradient(8, 5), 8, 5, 2, false, false, true, 4).unwrap();
        assert_eq!(1, levels.len());
        assert_eq!((8, 5), (levels[0].width, levels[0].height));
    }

    #[test]
    fn is_deterministic_for_the_same_input_and_options() {
        let pixels = gradient(8, 8);
        let first = encode_bc7(&pixels, 8, 8, 1, true, false, true, 4).unwrap();
        let second = encode_bc7(&pixels, 8, 8, 1, true, false, true, 4).unwrap();
        assert_eq!(first, second);
    }

    #[test]
    fn rejects_invalid_parameters_before_calling_cpp() {
        let error = encode_bc7(&[0; 16], 4, 4, 9, false, false, false, 1).unwrap_err();
        assert!(matches!(error, EncodeError::InvalidInput(_)));
        let error = encode_bc7(&[0; 15], 2, 2, 2, false, false, false, 1).unwrap_err();
        assert!(matches!(error, EncodeError::InvalidInput(_)));
        let error = encode_bc7(&[0; 16], 2, 2, 2, true, true, false, 1).unwrap_err();
        assert!(matches!(error, EncodeError::InvalidInput(_)));
    }
}
