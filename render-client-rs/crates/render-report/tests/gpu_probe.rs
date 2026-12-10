//! GPU probe: one small headless frame, one PNG, or a clean skip.
//!
//! This test is not `#[ignore]`: CI without a usable adapter must pass by
//! skipping. It only creates a 64x64 offscreen renderer and reads the default
//! sRGB space frame back, so it does not depend on any scene asset.

use std::path::PathBuf;

use oncraft_client_core::{CameraView, PreparedFrame, ViewDescription};
use oncraft_render_report::golden::{encode_rgba_png, write_atomic};
use oncraft_wgpu_renderer::{NativeBackend, RendererOptions, WgpuRenderer};

const SIZE: u32 = 64;

fn probe() {
    let options = RendererOptions {
        requested_backend: NativeBackend::Auto,
        model_dir: None,
        sky_dir: None,
        ..RendererOptions::default()
    };
    let mut renderer = match WgpuRenderer::new_headless(options, SIZE, SIZE) {
        Ok(renderer) => renderer,
        Err(error) => {
            eprintln!("[render-report] GPU probe skipped: no usable adapter ({error})");
            return;
        }
    };

    let prepared = PreparedFrame::default();
    let camera = CameraView {
        view_width: SIZE as f32,
        view_height: SIZE as f32,
        ..CameraView::default()
    };
    let mut view = ViewDescription::new(camera, SIZE, SIZE);
    view.elapsed_seconds = 1.0;
    renderer.render(&prepared, &view).expect("default frame");
    let (width, height, rgba) = renderer.read_offscreen_rgba().expect("readback");
    assert_eq!((SIZE, SIZE), (width, height));
    assert_eq!((SIZE * SIZE * 4) as usize, rgba.len());
    assert!(
        rgba.as_chunks::<4>()
            .0
            .iter()
            .any(|pixel| pixel[..3].iter().any(|channel| *channel > 0)),
        "probe frame is fully black"
    );

    let png = encode_rgba_png(width, height, &rgba).expect("encode PNG");
    let dir = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/render-report-probe");
    let path = dir.join("probe.png");
    write_atomic(&path, &png).expect("write probe PNG");
    assert!(path.is_file(), "probe PNG was not written");

    eprintln!(
        "[render-report] GPU probe wrote {} ({} bytes)",
        path.display(),
        png.len()
    );
}

#[test]
fn headless_probe_writes_a_png_or_skips() {
    // wgpu pipeline compilation in a debug build needs a larger stack than the
    // default test thread on Windows.
    let handle = std::thread::Builder::new()
        .name("render-report-gpu-probe".to_string())
        .stack_size(32 * 1024 * 1024)
        .spawn(probe)
        .expect("spawn probe thread");
    if let Err(panic) = handle.join() {
        std::panic::resume_unwind(panic);
    }
}
