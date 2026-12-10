//! Headless-скриншот: снапшот → один offscreen-кадр → PNG.
//!
//! Это инструмент приёмки и публикации: он не зависит от окна, DWM и
//! захвата экрана, поэтому кадр всегда соответствует тому, что нарисовал
//! рендерер. Работает с `--scene <FILE>` или со встроенной demo-сценой.
//!
//! ```text
//! oncraft-native --screenshot shot.png --backend vulkan \
//!     --scene target/live-snapshot.json --camera-distance 220 --camera-yaw 2.6
//! ```

use std::path::Path;

use oncraft_client_core::camera::{MAX_ZOOM, MIN_ZOOM};
use oncraft_client_core::{ViewDescription, BASE_CAMERA_DISTANCE};
use oncraft_wgpu_renderer::{RendererOptions, WgpuRenderer};

use crate::cli::{AdapterPreference, Args};

/// Отрисовать один кадр без окна и сохранить его в PNG.
pub fn render(args: &Args, path: &Path) -> Result<(), String> {
    let state =
        crate::window::load_demo_state(args.scene.as_deref()).map_err(|error| error.to_string())?;
    let width = args.width.max(1);
    let height = args.height.max(1);

    // Камера повторяет оконный клиент: фокус на корабле игрока, те же
    // ограничения зума. Иначе скриншот и окно показывали бы разный кадр.
    let mut camera =
        crate::render_loop::camera_following_player(&state, width as f32, height as f32);
    if let Some(yaw) = args.camera_yaw {
        camera.yaw = yaw;
    }
    if let Some(distance) = args.camera_distance {
        camera.zoom = (BASE_CAMERA_DISTANCE / distance).clamp(MIN_ZOOM, MAX_ZOOM);
    }

    let mut renderer = WgpuRenderer::new_headless(
        RendererOptions {
            requested_backend: args.backend,
            force_fallback_adapter: args.adapter == AdapterPreference::Warp,
            model_dir: oncraft_wgpu_renderer::default_models_dir(),
            sky_dir: oncraft_wgpu_renderer::default_layered_sky_dir(),
            ..RendererOptions::default()
        },
        width,
        height,
    )
    .map_err(|error| format!("renderer: {error}"))?;

    let frame = crate::render_loop::frame_for(&state, &camera);
    let mut view = ViewDescription::new(camera, width, height);
    view.elapsed_seconds = 0.0;
    renderer
        .render(&frame, &view)
        .map_err(|error| format!("render: {error}"))?;

    let (width, height, rgba) = renderer
        .read_offscreen_rgba()
        .map_err(|error| format!("readback: {error}"))?;
    write_png(path, width, height, &rgba)?;
    println!("screenshot: {width}x{height} -> {}", path.display());
    Ok(())
}

/// Закодировать RGBA8-кадр в PNG. Вынесено из записи файла, чтобы формат
/// проверялся в памяти без доступа к временным каталогам.
fn encode_png(width: u32, height: u32, rgba: &[u8]) -> Result<Vec<u8>, String> {
    if width == 0 || height == 0 {
        return Err("screenshot has zero size".to_string());
    }
    let expected = width as usize * height as usize * 4;
    if rgba.len() != expected {
        return Err(format!(
            "screenshot buffer is {} bytes, expected {expected}",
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
            .map_err(|error| format!("png header: {error}"))?;
        writer
            .write_image_data(rgba)
            .map_err(|error| format!("png data: {error}"))?;
    }
    Ok(bytes)
}

/// Записать RGBA8-кадр в PNG. Родительские каталоги создаются: путь вида
/// `target/parity/shot.png` не должен требовать ручного `mkdir`.
fn write_png(path: &Path, width: u32, height: u32, rgba: &[u8]) -> Result<(), String> {
    let bytes = encode_png(width, height, rgba)?;
    if let Some(parent) = path.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)
                .map_err(|error| format!("{}: {error}", parent.display()))?;
        }
    }
    std::fs::write(path, bytes).map_err(|error| format!("{}: {error}", path.display()))?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn encodes_a_valid_rgba_png() {
        let pixels = [255, 0, 0, 255, 0, 255, 0, 255];
        let bytes = encode_png(2, 1, &pixels).expect("encode screenshot");

        let decoder = png::Decoder::new(std::io::Cursor::new(bytes));
        let mut reader = decoder.read_info().expect("png header");
        let mut buffer = vec![0; reader.output_buffer_size()];
        let info = reader.next_frame(&mut buffer).expect("png data");
        assert_eq!(2, info.width);
        assert_eq!(1, info.height);
        assert_eq!(png::ColorType::Rgba, info.color_type);
        assert_eq!(&pixels, &buffer[..pixels.len()]);
    }

    #[test]
    fn rejects_a_mismatched_buffer() {
        let error = encode_png(2, 2, &[0, 0, 0, 255]).expect_err("size mismatch");
        assert!(error.contains("expected"));
    }
}
