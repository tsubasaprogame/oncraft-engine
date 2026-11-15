//! Common benchmark report v1 for the Rust client.
//!
//! The contract is `render-config/benchmark-report-v1.json`; the same fields
//! are written by LWJGL and DX12. Frame intervals are measured on the present
//! path, not around `Renderer::render`, so the numbers describe what the user
//! sees. Unavailable metrics stay `null` and are listed in `limitations`: a
//! fabricated zero would be indistinguishable from a real measurement.

use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use oncraft_client_core::BackendCapabilities;
use serde_json::{json, Value};

use oncraft_wgpu_renderer::NativeBackend;

/// Conditions of one benchmark run.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BenchmarkOptions {
    pub report: PathBuf,
    pub scene: String,
    pub seed: i64,
    pub warmup: Duration,
    pub duration: Duration,
}

/// Instance counts of the last measured frame.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct FrameCounts {
    pub submitted: u64,
    pub visible: u64,
    pub culled: u64,
}

/// Measured samples handed to the report writer.
#[derive(Debug, Clone, PartialEq)]
pub struct BenchmarkSnapshot {
    pub frame_times_ms: Vec<f64>,
    pub gpu_times_ms: Vec<f64>,
    pub duration_ms: u64,
    pub frames: u64,
    pub counts: FrameCounts,
}

/// Collect frame intervals after warmup and stop after the requested window.
pub struct BenchmarkRecorder {
    options: BenchmarkOptions,
    created: Instant,
    measuring_since: Option<Instant>,
    previous_frame: Option<Instant>,
    frame_times_ms: Vec<f64>,
    gpu_times_ms: Vec<f64>,
    counts: FrameCounts,
}

impl BenchmarkRecorder {
    pub fn new(options: BenchmarkOptions, now: Instant) -> Self {
        Self {
            options,
            created: now,
            measuring_since: None,
            previous_frame: None,
            frame_times_ms: Vec::new(),
            gpu_times_ms: Vec::new(),
            counts: FrameCounts::default(),
        }
    }

    /// Record a presented frame. Returns a snapshot once the window is over.
    pub fn on_frame(
        &mut self,
        now: Instant,
        gpu_ms: Option<f64>,
        counts: FrameCounts,
    ) -> Option<BenchmarkSnapshot> {
        let Some(measuring_since) = self.measuring_since else {
            if now.duration_since(self.created) < self.options.warmup {
                return None;
            }
            // The first measured frame is the baseline: an interval needs two
            // presented frames, exactly as in the Kotlin and C++ recorders.
            self.measuring_since = Some(now);
            self.previous_frame = Some(now);
            self.counts = counts;
            return None;
        };

        if let Some(previous) = self.previous_frame {
            let interval = now.duration_since(previous).as_secs_f64() * 1000.0;
            if interval.is_finite() && interval >= 0.0 {
                self.frame_times_ms.push(interval);
                if let Some(gpu_ms) = gpu_ms {
                    if gpu_ms.is_finite() && gpu_ms >= 0.0 {
                        self.gpu_times_ms.push(gpu_ms);
                    }
                }
                self.counts = counts;
            }
        }
        self.previous_frame = Some(now);

        let elapsed = now.duration_since(measuring_since);
        if elapsed < self.options.duration {
            return None;
        }
        let frames = self.frame_times_ms.len() as u64;
        Some(BenchmarkSnapshot {
            frame_times_ms: std::mem::take(&mut self.frame_times_ms),
            gpu_times_ms: std::mem::take(&mut self.gpu_times_ms),
            duration_ms: elapsed.as_millis().max(1) as u64,
            frames,
            counts: self.counts,
        })
    }

    pub fn options(&self) -> &BenchmarkOptions {
        &self.options
    }
}

/// Metadata that is known before the first frame.
#[derive(Debug, Clone)]
pub struct BenchmarkMetadata<'a> {
    pub backend: &'a str,
    pub requested_backend: NativeBackend,
    pub scene: &'a str,
    pub seed: i64,
    pub commit: &'a str,
    pub os: &'a str,
    pub gpu: &'a str,
    pub driver: Option<&'a str>,
    pub device_uuid: Option<&'a str>,
    pub client_width: u32,
    pub client_height: u32,
    pub render_width: u32,
    pub render_height: u32,
    pub vsync: bool,
    pub warmup_ms: u64,
    pub capabilities: &'a BackendCapabilities,
    pub fallback_used: bool,
}

/// Nearest-rank percentile, matching `tools/render_benchmark.py` and Kotlin.
pub fn percentile(values: &[f64], fraction: f64) -> Option<f64> {
    if values.is_empty() || !(fraction > 0.0 && fraction <= 1.0) || !fraction.is_finite() {
        return None;
    }
    let mut ordered = values.to_vec();
    ordered.sort_by(|left, right| left.total_cmp(right));
    let index = (ordered.len() as f64 * fraction).ceil().max(1.0) as usize - 1;
    ordered.get(index.min(ordered.len() - 1)).copied()
}

fn capability_map(capabilities: &BackendCapabilities) -> Value {
    let mut map = serde_json::Map::new();
    map.insert(
        "instancing".to_string(),
        Value::Bool(capabilities.instancing),
    );
    map.insert(
        "computeCulling".to_string(),
        Value::Bool(capabilities.compute_culling),
    );
    map.insert(
        "indirectDrawing".to_string(),
        Value::Bool(capabilities.indirect_drawing),
    );
    map.insert(
        "gpuTimestamps".to_string(),
        Value::Bool(capabilities.gpu_timestamps),
    );
    map.insert("occlusion".to_string(), Value::Bool(capabilities.occlusion));
    for (name, enabled) in &capabilities.features {
        map.entry(name.clone()).or_insert(Value::Bool(*enabled));
    }
    Value::Object(map)
}

pub fn build_report(meta: &BenchmarkMetadata<'_>, snapshot: &BenchmarkSnapshot) -> Value {
    let p50 = percentile(&snapshot.frame_times_ms, 0.50);
    let p95 = percentile(&snapshot.frame_times_ms, 0.95);
    let p99 = percentile(&snapshot.frame_times_ms, 0.99);
    let gpu_p50 = percentile(&snapshot.gpu_times_ms, 0.50);
    let gpu_p95 = percentile(&snapshot.gpu_times_ms, 0.95);
    let duration_ms = snapshot.duration_ms.max(1);
    let rendered_fps = if snapshot.frames > 0 {
        Some(snapshot.frames as f64 * 1000.0 / duration_ms as f64)
    } else {
        None
    };
    let one_percent_low = p99.map(|value| if value > 0.0 { 1000.0 / value } else { 0.0 });

    let mut limitations = Vec::new();
    if meta.scene.is_empty() || meta.scene == "unknown" {
        limitations.push("scene: имя сцены не передано, отчёт несравним");
    }
    if meta.seed == 0 {
        limitations.push("seed: сид не передан, отчёт несравним");
    }
    if meta.commit.is_empty() || meta.commit == "unknown" {
        limitations.push("commit: SHA не передан");
    }
    if meta.gpu.is_empty() || meta.gpu == "unknown" {
        limitations.push("gpu: адаптер не определён");
    }
    if meta.driver.is_none() {
        limitations.push("driver: wgpu не сообщает версию драйвера");
    }
    if meta.device_uuid.is_none() {
        limitations.push("deviceUuid: wgpu не сообщает стабильный UUID устройства");
    }
    if snapshot.gpu_times_ms.is_empty() {
        limitations.push("gpuSamples: GPU timestamps недоступны");
    }
    if meta.capabilities.gpu_timestamps && snapshot.gpu_times_ms.is_empty() {
        limitations.push("gpuSamples: capability заявлена, но таймеры не собраны");
    }
    limitations.push("presentedAverageFps: клиент не отделяет present от отрисовки");
    limitations.push("inputLatencyMs: задержка ввода не измеряется");
    limitations.push("drawCalls: wgpu не сообщает число draw-call'ов");
    limitations
        .push("snapshotBytesMax/ramBytesMax/vramBytesMax: клиент не собирает счётчики памяти");
    limitations
        .push("assetManifestHash/resolvedQualityHash: у Rust-клиента нет манифеста качества");
    if meta.gpu.contains("Basic Render") {
        limitations.push("gpu: программный WARP-адаптер, отчёт не является GPU-приёмкой");
    }
    if meta.fallback_used {
        limitations.push("backend: запрошенный backend недоступен, клиент использовал fallback");
    }
    if snapshot.frames < 2 {
        limitations.push("frame percentiles: нужно минимум два интервала");
    }

    json!({
        "renderBenchmarkVersion": 1,
        "client": "rust-wgpu-native",
        "backend": meta.backend,
        "scene": meta.scene,
        "seed": meta.seed,
        "commit": meta.commit,
        "os": meta.os,
        "gpu": meta.gpu,
        "deviceUuid": meta.device_uuid,
        "driver": meta.driver,
        "runtime": "native",
        "assetManifestHash": Value::Null,
        "resolvedQualityProfile": Value::Null,
        "resolvedQualityHash": Value::Null,
        "clientWidth": meta.client_width,
        "clientHeight": meta.client_height,
        "renderWidth": meta.render_width,
        "renderHeight": meta.render_height,
        "displayWidth": Value::Null,
        "displayHeight": Value::Null,
        "vsync": meta.vsync,
        "presentMode": if meta.vsync { "fifo" } else { "immediate" },
        "frameLimit": Value::Null,
        "warmupMs": meta.warmup_ms,
        "durationMs": duration_ms,
        "frames": snapshot.frames,
        "stopReason": "DURATION",
        "renderedAverageFps": rendered_fps,
        "presentedAverageFps": rendered_fps,
        "frameP50Ms": p50,
        "frameP95Ms": p95,
        "frameP99Ms": p99,
        "onePercentLowFps": one_percent_low,
        "inputLatencyMs": Value::Null,
        "gpuSamples": snapshot.gpu_times_ms.len(),
        "gpuP50Ms": gpu_p50,
        "gpuP95Ms": gpu_p95,
        "passGpuMs": Value::Object(serde_json::Map::new()),
        "drawCalls": Value::Null,
        "submittedInstances": snapshot.counts.submitted,
        "visibleInstances": snapshot.counts.visible,
        "culledInstances": snapshot.counts.culled,
        "submittedPlusCulled": snapshot.counts.submitted,
        "snapshotBytesMax": Value::Null,
        "ramBytesMax": Value::Null,
        "vramBytesMax": Value::Null,
        "residentCells": Value::Null,
        "streamingQueueMax": Value::Null,
        "uploadBytesMax": Value::Null,
        "staleAssetsRejected": Value::Null,
        "evictedBytes": Value::Null,
        "technologies": [{
            "id": "wgpu",
            "version": Value::Null,
            "backendAdapter": meta.backend,
            "resolvedCapabilities": capability_map(meta.capabilities),
            "fallbackUsed": meta.fallback_used,
        }],
        "sdkVersions": [],
        "coldCache": Value::Null,
        "firstUseHitchMs": Value::Null,
        "limitations": limitations,
    })
}

pub fn write_report(
    path: &Path,
    meta: &BenchmarkMetadata<'_>,
    snapshot: &BenchmarkSnapshot,
) -> Result<(), String> {
    let value = build_report(meta, snapshot);
    let text = serde_json::to_string_pretty(&value)
        .map_err(|error| format!("cannot encode benchmark report: {error}"))?;
    if let Some(parent) = path.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)
                .map_err(|error| format!("cannot create {}: {error}", parent.display()))?;
        }
    }
    std::fs::write(path, text + "\n")
        .map_err(|error| format!("cannot write {}: {error}", path.display()))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn options(warmup_ms: u64, duration_ms: u64) -> BenchmarkOptions {
        BenchmarkOptions {
            report: PathBuf::from("unused.json"),
            scene: "stress-2000".to_string(),
            seed: 0,
            warmup: Duration::from_millis(warmup_ms),
            duration: Duration::from_millis(duration_ms),
        }
    }

    #[test]
    fn percentiles_use_nearest_rank() {
        let values = [1.0, 2.0, 3.0, 4.0, 5.0];
        assert_eq!(Some(3.0), percentile(&values, 0.50));
        assert_eq!(Some(5.0), percentile(&values, 0.95));
        assert_eq!(None, percentile(&[], 0.5));
        assert_eq!(None, percentile(&values, 0.0));
    }

    #[test]
    fn warmup_frames_are_not_measured() {
        let start = Instant::now();
        let mut recorder = BenchmarkRecorder::new(options(1_000, 300), start);
        let counts = FrameCounts {
            submitted: 10,
            visible: 5,
            culled: 5,
        };
        // Frames before 1000 ms are warmup. The frame at 1000 ms is the
        // baseline; intervals start at 1100 ms and the 300 ms window ends at
        // 1300 ms with three measured intervals.
        let mut result = None;
        for index in 1..=14 {
            result = recorder.on_frame(
                start + Duration::from_millis(index * 100),
                Some(2.0),
                counts,
            );
            if result.is_some() {
                break;
            }
        }
        let snapshot = result.expect("duration must end the run");
        assert_eq!(3, snapshot.frames);
        assert_eq!(3, snapshot.gpu_times_ms.len());
        assert_eq!(counts, snapshot.counts);
        assert!(snapshot
            .frame_times_ms
            .iter()
            .all(|ms| (*ms - 100.0).abs() < 1.0));
    }

    #[test]
    fn report_keeps_unavailable_metrics_null() {
        let capabilities = BackendCapabilities::minimal();
        let meta = BenchmarkMetadata {
            backend: "dx12",
            requested_backend: NativeBackend::Dx12,
            scene: "stress-2000",
            seed: 7,
            commit: "0123456",
            os: "Windows",
            gpu: "Microsoft Basic Render Driver",
            driver: None,
            device_uuid: None,
            client_width: 1280,
            client_height: 720,
            render_width: 1280,
            render_height: 720,
            vsync: false,
            warmup_ms: 1_000,
            capabilities: &capabilities,
            fallback_used: false,
        };
        let snapshot = BenchmarkSnapshot {
            frame_times_ms: vec![10.0, 20.0, 30.0],
            gpu_times_ms: Vec::new(),
            duration_ms: 60_000,
            frames: 3,
            counts: FrameCounts {
                submitted: 10,
                visible: 6,
                culled: 4,
            },
        };
        let report = build_report(&meta, &snapshot);
        assert_eq!(Value::Null, report["gpuP50Ms"]);
        assert_eq!(0, report["gpuSamples"]);
        assert_eq!(json!(1), report["renderBenchmarkVersion"]);
        assert_eq!(json!(10), report["submittedPlusCulled"]);
        assert_eq!(json!(6), report["visibleInstances"]);
        let limitations = report["limitations"].as_array().unwrap();
        assert!(limitations
            .iter()
            .any(|line| line.as_str().unwrap().contains("gpuSamples")));
        assert!(limitations
            .iter()
            .any(|line| line.as_str().unwrap().contains("WARP")));
        // extra fields would violate additionalProperties:false
        let allowed: std::collections::BTreeSet<&str> = [
            "renderBenchmarkVersion",
            "client",
            "backend",
            "scene",
            "seed",
            "commit",
            "os",
            "gpu",
            "deviceUuid",
            "driver",
            "runtime",
            "assetManifestHash",
            "resolvedQualityProfile",
            "resolvedQualityHash",
            "clientWidth",
            "clientHeight",
            "renderWidth",
            "renderHeight",
            "displayWidth",
            "displayHeight",
            "vsync",
            "presentMode",
            "frameLimit",
            "warmupMs",
            "durationMs",
            "frames",
            "stopReason",
            "renderedAverageFps",
            "presentedAverageFps",
            "frameP50Ms",
            "frameP95Ms",
            "frameP99Ms",
            "onePercentLowFps",
            "inputLatencyMs",
            "gpuSamples",
            "gpuP50Ms",
            "gpuP95Ms",
            "passGpuMs",
            "drawCalls",
            "submittedInstances",
            "visibleInstances",
            "culledInstances",
            "submittedPlusCulled",
            "snapshotBytesMax",
            "ramBytesMax",
            "vramBytesMax",
            "residentCells",
            "streamingQueueMax",
            "uploadBytesMax",
            "staleAssetsRejected",
            "evictedBytes",
            "technologies",
            "sdkVersions",
            "coldCache",
            "firstUseHitchMs",
            "limitations",
        ]
        .into_iter()
        .collect();
        for key in report.as_object().unwrap().keys() {
            assert!(
                allowed.contains(key.as_str()),
                "field outside schema: {key}"
            );
        }
    }

    #[test]
    fn report_is_written_and_replaces_the_previous_file() {
        let path = std::env::current_dir()
            .unwrap()
            .join("benchmark-report-test.json");
        let capabilities = BackendCapabilities::minimal();
        let meta = BenchmarkMetadata {
            backend: "dx12",
            requested_backend: NativeBackend::Auto,
            scene: "scene",
            seed: 1,
            commit: "0123456",
            os: "Windows",
            gpu: "GPU",
            driver: Some("1.0"),
            device_uuid: Some("uuid"),
            client_width: 1,
            client_height: 1,
            render_width: 1,
            render_height: 1,
            vsync: false,
            warmup_ms: 0,
            capabilities: &capabilities,
            fallback_used: false,
        };
        let snapshot = BenchmarkSnapshot {
            frame_times_ms: vec![1.0, 2.0],
            gpu_times_ms: vec![1.0, 2.0],
            duration_ms: 1,
            frames: 2,
            counts: FrameCounts::default(),
        };
        write_report(&path, &meta, &snapshot).unwrap();
        let text = std::fs::read_to_string(&path).unwrap();
        std::fs::remove_file(&path).unwrap();
        assert!(text.contains("\"renderBenchmarkVersion\": 1"));
        assert!(text.contains("\"limitations\": ["));
    }
}
