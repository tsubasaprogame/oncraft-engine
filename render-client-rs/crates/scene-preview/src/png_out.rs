//! PNG encoding and atomic output.

use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};

/// Encode tightly packed RGBA8 pixels as a PNG byte string.
pub fn encode_rgba_png(width: u32, height: u32, rgba: &[u8]) -> Result<Vec<u8>, String> {
    let expected = (width as usize)
        .checked_mul(height as usize)
        .and_then(|pixels| pixels.checked_mul(4))
        .ok_or_else(|| "image dimensions overflow".to_string())?;
    if rgba.len() != expected {
        return Err(format!(
            "expected {expected} RGBA bytes for {width}x{height}, got {}",
            rgba.len()
        ));
    }

    let mut bytes = Vec::new();
    {
        let mut encoder = png::Encoder::new(&mut bytes, width, height);
        encoder.set_color(png::ColorType::Rgba);
        encoder.set_depth(png::BitDepth::Eight);
        let mut writer = encoder
            .write_header()
            .map_err(|error| format!("PNG header failed: {error}"))?;
        writer
            .write_image_data(rgba)
            .map_err(|error| format!("PNG encoding failed: {error}"))?;
    }
    Ok(bytes)
}

/// Write bytes to `path` through a sibling temporary file, then rename it.
///
/// The temporary file is removed on every failure path. Replacing an existing
/// file on Windows is not atomic, so the destination is removed first and the
/// rename still keeps readers from seeing a partially written PNG.
pub fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), String> {
    let parent = path
        .parent()
        .filter(|parent| !parent.as_os_str().is_empty());
    if let Some(parent) = parent {
        fs::create_dir_all(parent)
            .map_err(|error| format!("cannot create output directory: {error}"))?;
    }
    let file_name = path
        .file_name()
        .and_then(|name| name.to_str())
        .ok_or_else(|| "output path has no file name".to_string())?;
    let temporary = temporary_path(path, file_name);

    let write_result = (|| -> Result<(), String> {
        let mut file = fs::File::create(&temporary).map_err(|error| {
            format!(
                "cannot create temporary output '{}': {error}",
                temporary.display()
            )
        })?;
        file.write_all(bytes)
            .map_err(|error| format!("cannot write temporary output: {error}"))?;
        file.sync_all()
            .map_err(|error| format!("cannot flush temporary output: {error}"))?;
        drop(file);
        if path.exists() {
            fs::remove_file(path).map_err(|error| format!("cannot replace output: {error}"))?;
        }
        fs::rename(&temporary, path)
            .map_err(|error| format!("cannot move output into place: {error}"))
    })();

    if write_result.is_err() {
        let _ = fs::remove_file(&temporary);
    }
    write_result
}

fn temporary_path(path: &Path, file_name: &str) -> PathBuf {
    // Keep the temporary name non-hidden and non-dot: some Windows
    // controlled-folder configurations reject dot-prefixed files in %TEMP%.
    let suffix = format!("oncraft-preview-{}-{file_name}.tmp", std::process::id());
    path.with_file_name(suffix)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn png_round_trips_through_the_decoder() {
        let pixels = vec![
            255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 255, 255,
        ];
        let bytes = encode_rgba_png(2, 2, &pixels).expect("encodes");
        let decoder = png::Decoder::new(std::io::Cursor::new(bytes));
        let mut reader = decoder.read_info().expect("header");
        let mut buffer = vec![0; reader.output_buffer_size()];
        let info = reader.next_frame(&mut buffer).expect("frame");
        assert_eq!(2, info.width);
        assert_eq!(2, info.height);
        assert_eq!(pixels, &buffer[..info.buffer_size()]);
    }

    #[test]
    fn wrong_pixel_count_is_rejected() {
        assert!(encode_rgba_png(2, 2, &[0, 0, 0]).is_err());
    }

    #[test]
    fn temporary_name_is_not_dot_prefixed() {
        let temporary = temporary_path(Path::new("C:/tmp/scene.png"), "scene.png");
        let name = temporary
            .file_name()
            .and_then(|name| name.to_str())
            .expect("name");
        assert!(name.starts_with("oncraft-preview-"));
        assert!(!name.starts_with('.'));
    }
}
