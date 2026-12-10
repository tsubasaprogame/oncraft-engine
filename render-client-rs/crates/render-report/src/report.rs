//! Stable render-report schema v1.
//!
//! Only deterministic fields live here. Adapter/backend strings are recorded as
//! environment metadata and never participate in pass/fail decisions, and no
//! wall-clock timestamp is part of the schema.

use std::collections::BTreeMap;

use oncraft_client_core::FrameTimings;
use oncraft_wgpu_renderer::{
    backend_name, TimingSummary, WgpuRenderer, FRAME_BUDGET_MS, GPU_BUDGET_MS,
};
use serde::{Deserialize, Serialize};

/// Version of the JSON report and golden manifest schemas.
pub const REPORT_SCHEMA_VERSION: u32 = 1;

/// Adapter metadata recorded with a report. It is diagnostic only: budget
/// results must not change when the adapter name changes.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Environment {
    pub backend: String,
    pub adapter: String,
    pub gpu_timestamps: bool,
}

impl Environment {
    pub fn from_renderer(renderer: &WgpuRenderer) -> Self {
        let adapter = renderer.adapter_choice();
        Self {
            backend: backend_name(adapter.backend).to_string(),
            adapter: adapter.name.clone(),
            gpu_timestamps: renderer.gpu_timers_available(),
        }
    }
}

/// p50/p95/max/mean of one metric. Missing metrics are `null`, never zero.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TimingStats {
    pub samples: usize,
    pub p50_ms: Option<f64>,
    pub p95_ms: Option<f64>,
    pub max_ms: Option<f64>,
    pub mean_ms: Option<f64>,
}

impl TimingStats {
    pub fn from_samples(samples: &[f64]) -> Self {
        let summary = TimingSummary::from_samples(samples);
        Self {
            samples: summary.samples,
            p50_ms: summary.p50_ms,
            p95_ms: summary.p95_ms,
            max_ms: summary.max_ms,
            mean_ms: summary.mean_ms,
        }
    }
}

/// One GPU pass summary, ordered by pass name through the source `BTreeMap`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PassReport {
    pub pass: String,
    pub timing: TimingStats,
}

/// GPU timing block. `available = false` means the adapter did not expose both
/// timestamp features; `total` is then `null` and `passes` is empty.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GpuReport {
    pub available: bool,
    pub total: Option<TimingStats>,
    pub passes: Vec<PassReport>,
}

/// Casters encoded into the shared cascaded shadow map, in the renderer's
/// documented `[pbr, terrain, vegetation]` order.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ShadowCasters {
    pub pbr: usize,
    pub terrain: usize,
    pub vegetation: usize,
}

/// Draw/instance/pass counters of the last rendered frame of a scene.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SceneCounts {
    pub pbr_draws: usize,
    pub terrain_draws: usize,
    pub vegetation_instances: usize,
    pub water_vertices: usize,
    pub shadow_cascades: u32,
    pub shared_shadow_casters: ShadowCasters,
    /// Number of GPU pass summaries recorded. `0` when timestamps are absent.
    pub pass_count: usize,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum BudgetStatus {
    Pass,
    Fail,
    Unavailable,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BudgetCheck {
    pub metric: String,
    pub budget_ms: f64,
    pub observed_p95_ms: Option<f64>,
    pub status: BudgetStatus,
}

impl BudgetCheck {
    pub fn new(metric: &str, budget_ms: f64, observed_p95_ms: Option<f64>) -> Self {
        let status = match observed_p95_ms {
            None => BudgetStatus::Unavailable,
            Some(value) if value <= budget_ms => BudgetStatus::Pass,
            Some(_) => BudgetStatus::Fail,
        };
        Self {
            metric: metric.to_string(),
            budget_ms,
            observed_p95_ms,
            status,
        }
    }
}

/// Frame and GPU budget checks. `passed` is false only when a metric that was
/// actually measured exceeds its budget; an unavailable GPU metric never fails.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BudgetReport {
    pub frame: BudgetCheck,
    pub gpu: BudgetCheck,
}

impl BudgetReport {
    pub fn new(cpu: &TimingStats, gpu: &GpuReport) -> Self {
        let gpu_p95 = gpu.total.as_ref().and_then(|total| total.p95_ms);
        Self {
            frame: BudgetCheck::new("cpuSubmitP95", FRAME_BUDGET_MS, cpu.p95_ms),
            gpu: BudgetCheck::new("gpuTotalP95", GPU_BUDGET_MS, gpu_p95),
        }
    }

    /// True when every measured budget passes. Unavailable metrics are ignored.
    pub fn passed(&self) -> bool {
        self.frame.status != BudgetStatus::Fail && self.gpu.status != BudgetStatus::Fail
    }

    pub fn measured(&self) -> bool {
        self.frame.status != BudgetStatus::Unavailable
            || self.gpu.status != BudgetStatus::Unavailable
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SceneReport {
    pub scene: String,
    pub width: u32,
    pub height: u32,
    /// Measured frames requested; `cpu_submit.samples` is the number actually
    /// recorded after warm-up.
    pub frames: usize,
    pub warmup: usize,
    pub environment: Environment,
    pub cpu_submit: TimingStats,
    pub gpu: GpuReport,
    pub counts: SceneCounts,
    pub budgets: BudgetReport,
}

impl SceneReport {
    #[allow(clippy::too_many_arguments)]
    pub fn from_measurement(
        scene: &str,
        width: u32,
        height: u32,
        frames: usize,
        warmup: usize,
        environment: Environment,
        mut counts: SceneCounts,
        measurement: &SceneMeasurement,
    ) -> Self {
        let cpu_submit = TimingStats::from_samples(&measurement.cpu_submit_ms);
        let gpu_available = !measurement.gpu_total_ms.is_empty();
        let gpu_total = gpu_available.then(|| TimingStats::from_samples(&measurement.gpu_total_ms));
        let passes: Vec<PassReport> = if gpu_available {
            measurement
                .gpu_pass_ms
                .iter()
                .map(|(pass, samples)| PassReport {
                    pass: pass.clone(),
                    timing: TimingStats::from_samples(samples),
                })
                .collect()
        } else {
            Vec::new()
        };
        counts.pass_count = passes.len();
        let gpu = GpuReport {
            available: gpu_available,
            total: gpu_total,
            passes,
        };
        let budgets = BudgetReport::new(&cpu_submit, &gpu);
        Self {
            scene: scene.to_string(),
            width,
            height,
            frames,
            warmup,
            environment,
            cpu_submit,
            gpu,
            counts,
            budgets,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderReport {
    pub schema_version: u32,
    pub scenes: Vec<SceneReport>,
}

impl RenderReport {
    pub fn new(scenes: Vec<SceneReport>) -> Self {
        Self {
            schema_version: REPORT_SCHEMA_VERSION,
            scenes,
        }
    }

    /// True when every scene passes every measured budget.
    pub fn budgets_passed(&self) -> bool {
        self.scenes.iter().all(|scene| scene.budgets.passed())
    }

    pub fn to_pretty_json(&self) -> Result<String, serde_json::Error> {
        let mut json = serde_json::to_string_pretty(self)?;
        json.push('\n');
        Ok(json)
    }
}

/// Raw samples collected across measured frames of one scene.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct SceneMeasurement {
    pub cpu_submit_ms: Vec<f64>,
    pub gpu_total_ms: Vec<f64>,
    pub gpu_pass_ms: BTreeMap<String, Vec<f64>>,
}

impl SceneMeasurement {
    pub fn record(&mut self, timings: &FrameTimings) {
        self.cpu_submit_ms.push(timings.cpu_submit_ms);
        if let Some(total) = timings.gpu_total_ms {
            self.gpu_total_ms.push(total);
        }
        for (name, value) in &timings.gpu_pass_ms {
            self.gpu_pass_ms
                .entry(name.clone())
                .or_default()
                .push(*value);
        }
    }

    pub fn gpu_samples(&self) -> usize {
        self.gpu_total_ms.len()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn environment() -> Environment {
        Environment {
            backend: "vulkan".to_string(),
            adapter: "Test Adapter".to_string(),
            gpu_timestamps: true,
        }
    }

    fn measurement(cpu: Vec<f64>, gpu: Vec<f64>) -> SceneMeasurement {
        let mut measurement = SceneMeasurement::default();
        for value in cpu {
            measurement.cpu_submit_ms.push(value);
        }
        for value in gpu {
            measurement.gpu_total_ms.push(value);
        }
        measurement
            .gpu_pass_ms
            .insert("sky".to_string(), vec![1.0, 1.5]);
        measurement
            .gpu_pass_ms
            .insert("pbr".to_string(), vec![2.0, 2.5]);
        measurement
    }

    fn scene(measurement: &SceneMeasurement) -> SceneReport {
        SceneReport::from_measurement(
            "terrain",
            1280,
            720,
            1,
            0,
            environment(),
            SceneCounts::default(),
            measurement,
        )
    }

    #[test]
    fn cpu_budget_passes_and_fails() {
        let pass = scene(&measurement(vec![8.0; 20], vec![]));
        assert_eq!(BudgetStatus::Pass, pass.budgets.frame.status);
        assert_eq!(BudgetStatus::Unavailable, pass.budgets.gpu.status);
        assert!(pass.budgets.passed());

        let fail = scene(&measurement(vec![20.0; 20], vec![]));
        assert_eq!(BudgetStatus::Fail, fail.budgets.frame.status);
        assert!(!fail.budgets.passed());
        assert!(fail.budgets.measured());
    }

    #[test]
    fn gpu_budget_passes_fails_and_is_unavailable_without_samples() {
        let pass = scene(&measurement(vec![8.0; 20], vec![5.0; 20]));
        assert!(pass.gpu.available);
        assert_eq!(BudgetStatus::Pass, pass.budgets.gpu.status);
        assert!(pass.budgets.passed());

        let fail = scene(&measurement(vec![8.0; 20], vec![20.0; 20]));
        assert_eq!(BudgetStatus::Fail, fail.budgets.gpu.status);
        assert!(!fail.budgets.passed());

        let unavailable = scene(&measurement(vec![8.0; 20], vec![]));
        assert!(!unavailable.gpu.available);
        assert!(unavailable.gpu.total.is_none());
        assert!(unavailable.gpu.passes.is_empty());
        assert_eq!(0, unavailable.counts.pass_count);
        assert_eq!(BudgetStatus::Unavailable, unavailable.budgets.gpu.status);
    }

    #[test]
    fn gpu_passes_are_sorted_by_name() {
        let report = scene(&measurement(vec![8.0; 20], vec![5.0; 20]));
        let names: Vec<&str> = report
            .gpu
            .passes
            .iter()
            .map(|pass| pass.pass.as_str())
            .collect();
        assert_eq!(vec!["pbr", "sky"], names);
        assert_eq!(2, report.counts.pass_count);
    }

    #[test]
    fn json_round_trips_and_has_no_wall_clock_fields() {
        let report = RenderReport::new(vec![scene(&measurement(vec![8.0; 20], vec![5.0; 20]))]);
        let json = report.to_pretty_json().expect("serialize");
        assert!(!json.contains("generatedAt"));
        assert!(!json.contains("createdAt"));
        assert!(!json.contains("wallClock"));
        assert!(!json.contains("elapsedMs"));
        assert!(!json.contains("date"));

        let restored: RenderReport = serde_json::from_str(&json).expect("deserialize");
        assert_eq!(report, restored);
        assert_eq!(REPORT_SCHEMA_VERSION, restored.schema_version);
    }

    #[test]
    fn field_order_is_stable() {
        let report = RenderReport::new(vec![scene(&measurement(vec![8.0; 20], vec![]))]);
        let json = report.to_pretty_json().expect("serialize");
        let ordered = [
            "\"schemaVersion\"",
            "\"scenes\"",
            "\"scene\"",
            "\"width\"",
            "\"height\"",
            "\"frames\"",
            "\"warmup\"",
            "\"environment\"",
            "\"cpuSubmit\"",
            "\"gpu\"",
            "\"passes\"",
            "\"counts\"",
            "\"budgets\"",
            "\"budgetMs\"",
        ];
        let mut previous = 0;
        for needle in ordered {
            let position = json
                .find(needle)
                .unwrap_or_else(|| panic!("missing {needle}"));
            assert!(
                position >= previous,
                "{needle} is out of order at {position} (previous {previous})"
            );
            previous = position;
        }
    }

    #[test]
    fn missing_percentiles_stay_null() {
        let stats = TimingStats::from_samples(&[]);
        assert_eq!(0, stats.samples);
        assert!(stats.p50_ms.is_none() && stats.p95_ms.is_none());
        let json = serde_json::to_value(&stats).expect("serialize");
        assert!(json["p50Ms"].is_null());
        assert!(json["p95Ms"].is_null());
    }

    #[test]
    fn adapter_metadata_does_not_change_budget_results() {
        let measurement = measurement(vec![8.0; 20], vec![5.0; 20]);
        let mut first = scene(&measurement);
        let mut second = scene(&measurement);
        first.environment.adapter = "Adapter A".to_string();
        second.environment.adapter = "Adapter B".to_string();
        second.environment.backend = "dx12".to_string();
        assert_eq!(first.budgets, second.budgets);
        assert!(first.budgets.passed() && second.budgets.passed());
    }
}
