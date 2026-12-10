//! Deterministic headless render report and golden-frame capture.
//!
//! The tool renders the acceptance scenes from
//! [`crate::scene`] through the public `oncraft-wgpu-renderer` API and emits a
//! stable JSON schema v1 report. It is an acceptance/diagnostic tool, not part
//! of the runtime render path: it never changes the render contract and does not
//! feed anything back into gameplay.

pub mod cli;
pub mod golden;
pub mod report;
pub mod scene;
pub mod sha256;

use std::io::{self, Write};
use std::path::Path;

use oncraft_wgpu_renderer::{Ibl, IblSettings, RendererOptions, WgpuRenderer};
use serde::Serialize;

pub use cli::{CliArgs, UsageError, USAGE};
pub use golden::{
    CompareStatus, GoldenCheckReport, GoldenComparison, GoldenFrame, GoldenManifest, GoldenStatus,
    GOLDEN_MANIFEST_FILE,
};
pub use report::{
    BudgetCheck, BudgetReport, BudgetStatus, Environment, GpuReport, PassReport, RenderReport,
    SceneCounts, SceneMeasurement, SceneReport, ShadowCasters, TimingStats, REPORT_SCHEMA_VERSION,
};
pub use scene::{SceneKind, SceneRunner};

/// At least one measured budget exceeded its limit.
pub const EXIT_BUDGET: i32 = 1;
/// Invalid command line.
pub const EXIT_USAGE: i32 = 2;
/// Device, render or output I/O failure.
pub const EXIT_RENDER: i32 = 3;
/// Golden manifest mismatch or unreadable golden data.
pub const EXIT_GOLDEN: i32 = 4;

/// Parse the process arguments and run the report.
pub fn run_from_args<I, S>(args: I) -> i32
where
    I: IntoIterator<Item = S>,
    S: Into<String>,
{
    let mut stdout = io::stdout().lock();
    let mut stderr = io::stderr().lock();
    run(args, &mut stdout, &mut stderr)
}

/// Testable entry point. Returns one of the documented exit codes.
pub fn run<I, S>(args: I, stdout: &mut dyn Write, stderr: &mut dyn Write) -> i32
where
    I: IntoIterator<Item = S>,
    S: Into<String>,
{
    let args = match CliArgs::parse(args) {
        Ok(args) => args,
        Err(error) => {
            let _ = writeln!(stderr, "oncraft-render-report: {error}");
            let _ = writeln!(stderr, "{USAGE}");
            return EXIT_USAGE;
        }
    };

    let options = RendererOptions {
        requested_backend: args.backend,
        model_dir: None,
        sky_dir: None,
        ..RendererOptions::default()
    };
    let mut renderer = match WgpuRenderer::new_headless(options, args.width, args.height) {
        Ok(renderer) => renderer,
        Err(error) => {
            let _ = writeln!(stderr, "oncraft-render-report: renderer error: {error}");
            return EXIT_RENDER;
        }
    };
    let environment = Environment::from_renderer(&renderer);
    let _ = writeln!(
        stderr,
        "[render-report] backend={} adapter={} gpu_timestamps={}",
        environment.backend, environment.adapter, environment.gpu_timestamps
    );

    if args.check_golden {
        return run_golden_check(&mut renderer, &environment, &args, stdout, stderr);
    }

    let ibl = Ibl::generate(ibl_settings());
    let mut scenes = Vec::with_capacity(args.scenes.len());
    let mut goldens = Vec::new();

    for kind in &args.scenes {
        let _ = writeln!(
            stderr,
            "[render-report] scene={} frames={} warmup={} size={}x{}",
            kind.name(),
            args.frames,
            args.warmup,
            args.width,
            args.height
        );
        renderer.clear_terrain_cache();
        let runner = SceneRunner::new(*kind, args.width, args.height, &ibl);
        let mut measurement = SceneMeasurement::default();
        let total = args.warmup.saturating_add(args.frames);
        for frame in 0..total {
            let timings = match runner.render(&mut renderer, frame) {
                Ok(timings) => timings,
                Err(error) => {
                    let _ = writeln!(
                        stderr,
                        "oncraft-render-report: scene '{}' frame {frame} failed: {error}",
                        kind.name()
                    );
                    return EXIT_RENDER;
                }
            };
            if frame >= args.warmup {
                measurement.record(&timings);
            }
        }
        let counts = runner.counts(&renderer);
        let _ = writeln!(
            stderr,
            "[render-report]   cpu_samples={} gpu_samples={} terrain_draws={} pbr_draws={}",
            measurement.cpu_submit_ms.len(),
            measurement.gpu_samples(),
            counts.terrain_draws,
            counts.pbr_draws
        );
        let scene_report = SceneReport::from_measurement(
            kind.name(),
            args.width,
            args.height,
            args.frames,
            args.warmup,
            environment.clone(),
            counts,
            &measurement,
        );
        let _ = writeln!(
            stderr,
            "[render-report]   frame_p95={} gpu_p95={} frame={:?} gpu={:?}",
            format_optional(scene_report.cpu_submit.p95_ms),
            format_optional(
                scene_report
                    .gpu
                    .total
                    .as_ref()
                    .and_then(|total| total.p95_ms)
            ),
            scene_report.budgets.frame.status,
            scene_report.budgets.gpu.status
        );
        scenes.push(scene_report);

        if let Some(dir) = &args.golden_dir {
            match capture_golden(&mut renderer, &runner, dir, args.width, args.height) {
                Ok(frame) => {
                    let _ = writeln!(
                        stderr,
                        "[render-report]   golden '{}/{}' sha256={}",
                        dir.display(),
                        frame.file,
                        frame.sha256
                    );
                    goldens.push(frame);
                }
                Err(error) => {
                    let _ = writeln!(stderr, "oncraft-render-report: golden error: {error}");
                    return EXIT_RENDER;
                }
            }
        }
    }

    if let Some(dir) = &args.golden_dir {
        let manifest = GoldenManifest::new(&environment, args.width, args.height, goldens);
        if let Err(error) = golden::write_manifest(dir, &manifest) {
            let _ = writeln!(
                stderr,
                "oncraft-render-report: golden manifest error: {error}"
            );
            return EXIT_RENDER;
        }
        let _ = writeln!(
            stderr,
            "[render-report] golden manifest -> {}",
            golden::manifest_path(dir).display()
        );
    }

    let report = RenderReport::new(scenes);
    if let Err(error) = emit_json(&report, args.out.as_deref(), stdout) {
        let _ = writeln!(stderr, "oncraft-render-report: output error: {error}");
        return EXIT_RENDER;
    }

    let passed = report.budgets_passed();
    let _ = writeln!(
        stderr,
        "[render-report] budgets {}",
        if passed { "PASS" } else { "FAIL" }
    );
    if passed {
        0
    } else {
        EXIT_BUDGET
    }
}

fn capture_golden(
    renderer: &mut WgpuRenderer,
    runner: &SceneRunner,
    dir: &Path,
    width: u32,
    height: u32,
) -> Result<GoldenFrame, String> {
    // Frame index 0 is the fixed scene time used for goldens, independent of
    // the measured frame count and of any earlier frame in the run.
    runner
        .render(renderer, 0)
        .map_err(|error| format!("golden render failed: {error}"))?;
    let (actual_width, actual_height, rgba) = renderer
        .read_offscreen_rgba()
        .map_err(|error| format!("golden readback failed: {error}"))?;
    if actual_width != width || actual_height != height {
        return Err(format!(
            "golden readback is {actual_width}x{actual_height}, expected {width}x{height}"
        ));
    }
    golden::write_golden_frame(
        dir,
        runner.kind().name(),
        actual_width,
        actual_height,
        &rgba,
    )
}

fn run_golden_check(
    renderer: &mut WgpuRenderer,
    environment: &Environment,
    args: &CliArgs,
    stdout: &mut dyn Write,
    stderr: &mut dyn Write,
) -> i32 {
    let dir = args
        .golden_dir
        .as_deref()
        .expect("--check-golden requires --golden-dir");
    let manifest = match golden::load_manifest(dir) {
        Ok(manifest) => manifest,
        Err(error) => {
            let _ = writeln!(stderr, "oncraft-render-report: {error}");
            return EXIT_GOLDEN;
        }
    };

    if let Some(reason) = golden::compatibility_reason(&manifest, environment) {
        let _ = writeln!(stderr, "[render-report] golden check skipped: {reason}");
        let report = GoldenCheckReport::skipped(reason);
        return match emit_json(&report, args.out.as_deref(), stdout) {
            Ok(()) => 0,
            Err(error) => {
                let _ = writeln!(stderr, "oncraft-render-report: output error: {error}");
                EXIT_RENDER
            }
        };
    }

    let ibl = Ibl::generate(ibl_settings());
    let mut results = Vec::new();
    for frame in &manifest.frames {
        let Some(kind) = SceneKind::parse(&frame.scene) else {
            results.push(GoldenComparison {
                scene: frame.scene.clone(),
                file: frame.file.clone(),
                expected_sha256: frame.sha256.clone(),
                actual_sha256: None,
                status: CompareStatus::Missing,
                detail: Some("manifest scene has no renderer scene definition".to_string()),
            });
            continue;
        };
        if !args.selects(kind) {
            continue;
        }

        renderer.clear_terrain_cache();
        let runner = SceneRunner::new(kind, args.width, args.height, &ibl);
        let comparison = match render_golden_digest(renderer, &runner, args.width, args.height) {
            Ok((actual_width, actual_height, actual_sha256)) => {
                let dimensions_match = actual_width == frame.width && actual_height == frame.height;
                let status = if dimensions_match {
                    golden::compare_sha256(&frame.sha256, &actual_sha256)
                } else {
                    CompareStatus::Mismatch
                };
                GoldenComparison {
                    scene: frame.scene.clone(),
                    file: frame.file.clone(),
                    expected_sha256: frame.sha256.clone(),
                    actual_sha256: Some(actual_sha256),
                    status,
                    detail: (!dimensions_match).then(|| {
                        format!(
                            "manifest is {}x{}, rendered {actual_width}x{actual_height}",
                            frame.width, frame.height
                        )
                    }),
                }
            }
            Err(error) => GoldenComparison {
                scene: frame.scene.clone(),
                file: frame.file.clone(),
                expected_sha256: frame.sha256.clone(),
                actual_sha256: None,
                status: CompareStatus::Missing,
                detail: Some(error),
            },
        };
        let _ = writeln!(
            stderr,
            "[render-report] golden {} {} ({})",
            comparison.scene,
            match comparison.status {
                CompareStatus::Match => "match",
                CompareStatus::Mismatch => "MISMATCH",
                CompareStatus::Missing => "missing",
            },
            comparison.file
        );
        results.push(comparison);
    }

    if results.is_empty() {
        let reason = "manifest has no frames for the selected scenes".to_string();
        let _ = writeln!(stderr, "[render-report] golden check skipped: {reason}");
        let report = GoldenCheckReport::skipped(reason);
        return match emit_json(&report, args.out.as_deref(), stdout) {
            Ok(()) => 0,
            Err(error) => {
                let _ = writeln!(stderr, "oncraft-render-report: output error: {error}");
                EXIT_RENDER
            }
        };
    }

    let report = GoldenCheckReport::from_results(results);
    if let Err(error) = emit_json(&report, args.out.as_deref(), stdout) {
        let _ = writeln!(stderr, "oncraft-render-report: output error: {error}");
        return EXIT_RENDER;
    }
    match report.status {
        GoldenStatus::Match => 0,
        GoldenStatus::Skipped => 0,
        GoldenStatus::Mismatch => EXIT_GOLDEN,
    }
}

fn render_golden_digest(
    renderer: &mut WgpuRenderer,
    runner: &SceneRunner,
    width: u32,
    height: u32,
) -> Result<(u32, u32, String), String> {
    runner
        .render(renderer, 0)
        .map_err(|error| format!("golden render failed: {error}"))?;
    let (actual_width, actual_height, rgba) = renderer
        .read_offscreen_rgba()
        .map_err(|error| format!("golden readback failed: {error}"))?;
    if actual_width != width || actual_height != height {
        return Err(format!(
            "golden readback is {actual_width}x{actual_height}, expected {width}x{height}"
        ));
    }
    let png = golden::encode_rgba_png(actual_width, actual_height, &rgba)?;
    Ok((actual_width, actual_height, sha256::sha256_hex(&png)))
}

fn emit_json<T: Serialize>(
    value: &T,
    out: Option<&Path>,
    stdout: &mut dyn Write,
) -> Result<(), String> {
    let mut json = serde_json::to_string_pretty(value)
        .map_err(|error| format!("serialization failed: {error}"))?;
    json.push('\n');
    match out {
        Some(path) if path.as_os_str() != "-" => golden::write_atomic(path, json.as_bytes()),
        _ => stdout
            .write_all(json.as_bytes())
            .map_err(|error| format!("cannot write stdout: {error}")),
    }
}

fn format_optional(value: Option<f64>) -> String {
    value
        .map(|value| format!("{value:.3}"))
        .unwrap_or_else(|| "n/a".to_string())
}

fn ibl_settings() -> IblSettings {
    IblSettings {
        enabled: true,
        sky_color: [0.08, 0.20, 0.52],
        horizon_color: [0.56, 0.68, 0.86],
        ground_color: [0.09, 0.08, 0.05],
        sun_color: [1.0, 0.90, 0.72],
        sun_direction: [0.52, 0.62, 0.36],
        sun_intensity: 10.0,
        intensity: 0.85,
        cubemap_size: 16,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn usage_errors_return_two() {
        let mut stdout = Vec::new();
        let mut stderr = Vec::new();
        let code = run(["--scene", "moon"], &mut stdout, &mut stderr);
        assert_eq!(EXIT_USAGE, code);
        assert!(stdout.is_empty());
        let text = String::from_utf8(stderr).expect("utf8");
        assert!(text.contains("unknown scene"), "{text}");
        assert!(text.contains(USAGE), "{text}");
    }

    #[test]
    fn golden_check_without_a_directory_is_a_usage_error() {
        let mut stdout = Vec::new();
        let mut stderr = Vec::new();
        let code = run(["--check-golden"], &mut stdout, &mut stderr);
        assert_eq!(EXIT_USAGE, code);
        assert!(stdout.is_empty());
    }
}
