//! GPU timestamp queries and frame-budget statistics.
//!
//! ## What is measured
//!
//! One timestamp pair is written around every enabled render-graph node on the
//! command encoder, plus a frame total derived from the first begin marker and
//! the last end marker. The markers are written with
//! [`wgpu::CommandEncoder::write_timestamp`], so the adapter must expose both
//! [`wgpu::Features::TIMESTAMP_QUERY`] and
//! [`wgpu::Features::TIMESTAMP_QUERY_INSIDE_ENCODERS`]. wgpu requires the
//! second feature for encoder-level timestamps on Vulkan, DX12, Metal and GL
//! (OpenGL needs `GL_ARB_timer_query`). The NOOP backend and the WebGPU target
//! do not expose encoder timestamps in this wgpu version.
//!
//! ## Why the results lag
//!
//! Resolving a query set and copying it into a mappable buffer is GPU work. The
//! renderer must not block the CPU waiting for it, otherwise the measurement
//! changes the thing it measures. Timings therefore go through a small ring:
//! frame N arms a slot, a later frame polls the device, maps the completed slot
//! and returns the sample. A frame whose slot has not completed yet produces no
//! new sample; the missing value is not replaced with zero.
//!
//! ## Fallback
//!
//! When the adapter or the created device lacks the two features the renderer
//! keeps working and [`crate::FrameTimings`] stays empty (`gpu_total_ms = None`
//! and an empty `gpu_pass_ms`). No query set, buffer or pass marker is created.

use std::collections::{BTreeMap, VecDeque};

/// Maximum number of graph nodes that fit into one timing slot.
///
/// The current graphs use at most 15 nodes (`sky`, `scene`, `clouds`, `ships`,
/// `terrain`, `shadow`, `pbr`, `particles`, `ssao`, `ssao-blur`, `bloom`,
/// `tonemap`, `taa`, `fxaa`, `overlay`); 16 leaves room for additions without
/// changing the ring layout.
/// Maximum graph nodes marked in one frame. The largest opt-in plan (HDR +
/// terrain + particles + depth prepass + motion vectors + TAA + FXAA) has 17
/// nodes, so this leaves a little headroom. Frames above the limit skip timing
/// instead of writing past the query set.
pub const MAX_TIMED_PASSES: usize = 20;

/// Completed timing slots kept in flight before a slot can be reused.
///
/// Six slots cover two frames in flight plus several frames of driver mapping
/// latency. The memory cost is tiny (6 × 256 bytes). If the GPU is further
/// behind, the renderer skips a timed frame instead of blocking or writing into
/// a mapped buffer.
pub const TIMING_RING_SLOTS: usize = 6;

/// Timestamp features needed for encoder-level per-pass markers.
pub const REQUIRED_TIMESTAMP_FEATURES: wgpu::Features =
    wgpu::Features::TIMESTAMP_QUERY.union(wgpu::Features::TIMESTAMP_QUERY_INSIDE_ENCODERS);

/// Frame budget from `docs/ENGINE-PROGRAM.md` (60 FPS).
pub const FRAME_BUDGET_MS: f64 = 16.6;

/// GPU budget from `docs/ENGINE-PROGRAM.md`.
pub const GPU_BUDGET_MS: f64 = 14.0;

const QUERIES_PER_PASS: u32 = 2;
const SLOT_QUERY_COUNT: u32 = MAX_TIMED_PASSES as u32 * QUERIES_PER_PASS;
const QUERY_COUNT: u32 = TIMING_RING_SLOTS as u32 * SLOT_QUERY_COUNT;
const SLOT_READBACK_BYTES: u64 =
    MAX_TIMED_PASSES as u64 * QUERIES_PER_PASS as u64 * wgpu::QUERY_SIZE as u64;

/// Adapter/device timestamp support, separated from GPU resource creation so
/// the fallback rules are testable without an adapter.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TimestampSupport {
    /// Features the renderer will request for this adapter.
    pub requested: wgpu::Features,
    /// Whether encoder-level pass timestamps can be used.
    pub available: bool,
}

impl TimestampSupport {
    pub fn from_adapter(features: wgpu::Features) -> Self {
        let available = features.contains(REQUIRED_TIMESTAMP_FEATURES);
        Self {
            requested: timestamp_feature_request(features),
            available,
        }
    }

    /// Human-readable reason when timestamps are unavailable.
    pub fn reason(self) -> Option<&'static str> {
        if self.available {
            return None;
        }
        Some(
            "adapter does not expose TIMESTAMP_QUERY + TIMESTAMP_QUERY_INSIDE_ENCODERS; \
             GPU timings stay empty",
        )
    }
}

/// Features to request from the adapter for this renderer.
///
/// Returns an empty set when either required feature is missing. Requesting a
/// feature the adapter does not advertise would fail device creation, so the
/// fallback is decided before `request_device`.
pub fn timestamp_feature_request(adapter_features: wgpu::Features) -> wgpu::Features {
    if adapter_features.contains(REQUIRED_TIMESTAMP_FEATURES) {
        REQUIRED_TIMESTAMP_FEATURES
    } else {
        wgpu::Features::empty()
    }
}

/// Query index where one ring slot starts.
pub fn query_base_for_slot(slot: usize) -> u32 {
    debug_assert!(slot < TIMING_RING_SLOTS);
    slot as u32 * SLOT_QUERY_COUNT
}

/// One completed frame sample: per-pass milliseconds and the total interval.
#[derive(Debug, Clone, PartialEq)]
pub struct GpuPassTiming {
    /// Time between the first begin marker and the last end marker.
    pub total_ms: f64,
    /// Per graph-node timings keyed by node name, in graph order.
    pub pass_ms: BTreeMap<String, f64>,
}

/// Aggregate raw timestamp ticks into milliseconds.
///
/// Values are begin/end pairs in graph order (`[begin0, end0, begin1, ...]`).
/// A reversed pair or a non-finite period is treated as zero/unavailable
/// instead of producing a negative measurement.
pub fn pass_timings(values: &[u64], labels: &[String], period_ns: f64) -> Option<GpuPassTiming> {
    if labels.is_empty()
        || values.len() != labels.len() * QUERIES_PER_PASS as usize
        || !period_ns.is_finite()
        || period_ns <= 0.0
    {
        return None;
    }

    let to_ms = |ticks: u64| ticks as f64 * period_ns / 1_000_000.0;
    let mut pass_ms = BTreeMap::new();
    for (index, label) in labels.iter().enumerate() {
        let begin = values[index * 2];
        let end = values[index * 2 + 1];
        pass_ms.insert(label.clone(), to_ms(end.saturating_sub(begin)));
    }

    let total_ticks = values[values.len() - 1].saturating_sub(values[0]);
    Some(GpuPassTiming {
        total_ms: to_ms(total_ticks),
        pass_ms,
    })
}

/// Nearest-rank percentile, matching `crates/native/src/benchmark.rs`.
///
/// Returns `None` for an empty sample set and ignores non-positive fractions.
pub fn percentile(values: &[f64], fraction: f64) -> Option<f64> {
    if values.is_empty() || !(fraction > 0.0 && fraction <= 1.0) || !fraction.is_finite() {
        return None;
    }
    let mut ordered = values.to_vec();
    ordered.sort_by(|left, right| left.total_cmp(right));
    let index = (ordered.len() as f64 * fraction).ceil().max(1.0) as usize - 1;
    ordered.get(index.min(ordered.len() - 1)).copied()
}

/// p50/p95/max/mean of one metric.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct TimingSummary {
    pub samples: usize,
    pub p50_ms: Option<f64>,
    pub p95_ms: Option<f64>,
    pub max_ms: Option<f64>,
    pub mean_ms: Option<f64>,
}

impl TimingSummary {
    /// Build a summary from finite, non-negative samples. Invalid values are
    /// dropped rather than silently coerced to zero.
    pub fn from_samples(values: &[f64]) -> Self {
        let samples: Vec<f64> = values
            .iter()
            .copied()
            .filter(|value| value.is_finite() && *value >= 0.0)
            .collect();
        if samples.is_empty() {
            return Self::default();
        }
        let mean = samples.iter().sum::<f64>() / samples.len() as f64;
        let max = samples
            .iter()
            .copied()
            .max_by(|left, right| left.total_cmp(right));
        Self {
            samples: samples.len(),
            p50_ms: percentile(&samples, 0.50),
            p95_ms: percentile(&samples, 0.95),
            max_ms: max,
            mean_ms: Some(mean),
        }
    }
}

/// Encoder-level timestamp ring owned by [`crate::WgpuRenderer`].
#[derive(Debug)]
pub struct GpuTimers {
    query_set: wgpu::QuerySet,
    resolve: Vec<wgpu::Buffer>,
    readback: Vec<wgpu::Buffer>,
    labels: [Vec<String>; TIMING_RING_SLOTS],
    armed: [bool; TIMING_RING_SLOTS],
    completed: VecDeque<GpuPassTiming>,
    period_ns: f64,
    next_slot: usize,
    active: Option<usize>,
}

impl GpuTimers {
    /// Create the query set and ring buffers, or `None` when the device was
    /// created without the required timestamp features.
    pub fn new(device: &wgpu::Device, queue: &wgpu::Queue) -> Option<Self> {
        if !device.features().contains(REQUIRED_TIMESTAMP_FEATURES) {
            return None;
        }
        let query_set = device.create_query_set(&wgpu::QuerySetDescriptor {
            label: Some("oncraft-gpu-timestamps"),
            ty: wgpu::QueryType::Timestamp,
            count: QUERY_COUNT,
        });
        // Resolve and map must be separate buffers: wgpu only allows `MAP_*`
        // with the opposite `COPY` usage, not with `QUERY_RESOLVE`.
        let resolve = (0..TIMING_RING_SLOTS)
            .map(|_slot| {
                device.create_buffer(&wgpu::BufferDescriptor {
                    label: Some("oncraft-gpu-timestamps-resolve"),
                    size: SLOT_READBACK_BYTES,
                    usage: wgpu::BufferUsages::QUERY_RESOLVE | wgpu::BufferUsages::COPY_SRC,
                    mapped_at_creation: false,
                })
            })
            .collect();
        let readback = (0..TIMING_RING_SLOTS)
            .map(|_slot| {
                device.create_buffer(&wgpu::BufferDescriptor {
                    label: Some("oncraft-gpu-timestamps-readback"),
                    size: SLOT_READBACK_BYTES,
                    usage: wgpu::BufferUsages::MAP_READ | wgpu::BufferUsages::COPY_DST,
                    mapped_at_creation: false,
                })
            })
            .collect();
        Some(Self {
            query_set,
            resolve,
            readback,
            labels: std::array::from_fn(|_| Vec::new()),
            armed: [false; TIMING_RING_SLOTS],
            completed: VecDeque::new(),
            period_ns: f64::from(queue.get_timestamp_period()),
            next_slot: 0,
            active: None,
        })
    }

    /// Begin a timed frame. Polls the device, collects any completed slot and
    /// returns the query index for the first begin marker.
    ///
    /// `planned_passes` is the number of graph nodes that will be marked. A
    /// value above [`MAX_TIMED_PASSES`] skips timing for this frame instead of
    /// writing past the query set.
    pub fn begin_frame(&mut self, device: &wgpu::Device, planned_passes: usize) -> Option<u32> {
        self.active = None;
        self.collect_ready(device);
        if planned_passes == 0 || planned_passes > MAX_TIMED_PASSES {
            return None;
        }
        let slot = self.next_slot;
        if self.armed[slot] {
            // The ring has not drained. Skipping one timed frame is cheaper and
            // safer than stalling the CPU or writing into a mapped buffer.
            return None;
        }
        self.active = Some(slot);
        Some(query_base_for_slot(slot))
    }

    /// Resolve the active slot and remember the labels for the frame.
    ///
    /// Must be called after all markers and before `queue.submit`. Returns the
    /// slot that `arm` should map after submission.
    pub fn encode_resolve(
        &mut self,
        encoder: &mut wgpu::CommandEncoder,
        labels: Vec<String>,
    ) -> Option<usize> {
        let slot = self.active.take()?;
        if labels.is_empty() || labels.len() > MAX_TIMED_PASSES {
            return None;
        }
        let count = labels.len() as u32 * QUERIES_PER_PASS;
        let base = query_base_for_slot(slot);
        encoder.resolve_query_set(&self.query_set, base..base + count, &self.resolve[slot], 0);
        encoder.copy_buffer_to_buffer(
            &self.resolve[slot],
            0,
            &self.readback[slot],
            0,
            u64::from(count) * wgpu::QUERY_SIZE as u64,
        );
        self.labels[slot] = labels;
        Some(slot)
    }

    /// Request an asynchronous readback for a resolved slot.
    pub fn arm(&mut self, slot: usize) {
        if slot >= TIMING_RING_SLOTS {
            return;
        }
        self.readback[slot].map_async(wgpu::MapMode::Read, .., |_| {});
        self.armed[slot] = true;
        self.next_slot = (slot + 1) % TIMING_RING_SLOTS;
    }

    /// Take the oldest completed sample, if one is ready.
    pub fn take_latest(&mut self) -> Option<GpuPassTiming> {
        self.completed.pop_front()
    }

    /// Query set used for encoder markers.
    pub fn query_set(&self) -> &wgpu::QuerySet {
        &self.query_set
    }

    fn collect_ready(&mut self, device: &wgpu::Device) {
        // A non-blocking poll drives map callbacks without changing frame time.
        let _ = device.poll(wgpu::PollType::Poll);
        for slot in 0..TIMING_RING_SLOTS {
            if !self.armed[slot] {
                continue;
            }
            let values = {
                let Ok(view) = self.readback[slot].get_mapped_range(..) else {
                    continue;
                };
                let count = self.labels[slot].len() * QUERIES_PER_PASS as usize;
                if count == 0 || view.len() < count * 8 {
                    None
                } else {
                    let mut values = Vec::with_capacity(count);
                    for index in 0..count {
                        let start = index * 8;
                        let bytes: [u8; 8] = view[start..start + 8]
                            .try_into()
                            .expect("timestamp slot is 8-byte aligned");
                        values.push(u64::from_ne_bytes(bytes));
                    }
                    Some(values)
                }
            };
            self.readback[slot].unmap();
            self.armed[slot] = false;
            let Some(values) = values else {
                continue;
            };
            let labels = std::mem::take(&mut self.labels[slot]);
            if let Some(sample) = pass_timings(&values, &labels, self.period_ns) {
                self.completed.push_back(sample);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn labels(names: &[&str]) -> Vec<String> {
        names.iter().map(|name| (*name).to_string()).collect()
    }

    #[test]
    fn timestamp_features_are_requested_only_when_both_are_present() {
        assert_eq!(
            wgpu::Features::empty(),
            timestamp_feature_request(wgpu::Features::empty())
        );
        assert_eq!(
            wgpu::Features::empty(),
            timestamp_feature_request(wgpu::Features::TIMESTAMP_QUERY),
            "encoder markers also need TIMESTAMP_QUERY_INSIDE_ENCODERS"
        );
        assert_eq!(
            wgpu::Features::empty(),
            timestamp_feature_request(wgpu::Features::TIMESTAMP_QUERY_INSIDE_ENCODERS),
            "the base TIMESTAMP_QUERY feature is still required"
        );
        assert_eq!(
            REQUIRED_TIMESTAMP_FEATURES,
            timestamp_feature_request(REQUIRED_TIMESTAMP_FEATURES)
        );
    }

    #[test]
    fn support_reports_a_reason_for_the_fallback_path() {
        let support = TimestampSupport::from_adapter(wgpu::Features::empty());
        assert!(!support.available);
        assert!(support.reason().is_some());
        assert_eq!(wgpu::Features::empty(), support.requested);

        let support = TimestampSupport::from_adapter(REQUIRED_TIMESTAMP_FEATURES);
        assert!(support.available);
        assert_eq!(None, support.reason());
        assert_eq!(REQUIRED_TIMESTAMP_FEATURES, support.requested);
    }

    #[test]
    fn no_feature_device_builds_no_timers() {
        let mut descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
        descriptor.backends = wgpu::Backends::NOOP;
        descriptor.backend_options.noop = wgpu::NoopBackendOptions::enabled();
        descriptor.backend_options.noop.features = Some(wgpu::Features::empty());
        let instance = wgpu::Instance::new(descriptor);
        let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
            power_preference: wgpu::PowerPreference::LowPower,
            force_fallback_adapter: false,
            compatible_surface: None,
            apply_limit_buckets: false,
        }))
        .expect("noop adapter");
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            label: Some("gpu-timing-test"),
            required_features: wgpu::Features::empty(),
            required_limits: wgpu::Limits::default(),
            experimental_features: wgpu::ExperimentalFeatures::disabled(),
            memory_hints: wgpu::MemoryHints::Performance,
            trace: wgpu::Trace::Off,
        }))
        .expect("noop device");

        assert!(
            GpuTimers::new(&device, &queue).is_none(),
            "a device without timestamp features must produce no query set"
        );
    }

    #[test]
    fn ring_slots_use_disjoint_aligned_query_ranges() {
        let mut seen = std::collections::BTreeSet::new();
        for slot in 0..TIMING_RING_SLOTS {
            let base = query_base_for_slot(slot);
            assert!(base.is_multiple_of(QUERIES_PER_PASS));
            assert!(seen.insert(base));
            assert!(base + SLOT_QUERY_COUNT <= QUERY_COUNT);
        }
        assert_eq!(TIMING_RING_SLOTS, seen.len());
    }

    #[test]
    fn timestamp_pairs_become_per_pass_and_total_milliseconds() {
        let names = labels(&["terrain", "shadow", "pbr"]);
        // period 1e6 ns/tick means one tick is one millisecond.
        let values = [100, 300, 320, 420, 500, 900];
        let sample = pass_timings(&values, &names, 1_000_000.0).expect("valid sample");
        assert_eq!(200.0, sample.pass_ms["terrain"]);
        assert_eq!(100.0, sample.pass_ms["shadow"]);
        assert_eq!(400.0, sample.pass_ms["pbr"]);
        assert_eq!(800.0, sample.total_ms, "first begin to last end");
    }

    #[test]
    fn malformed_and_reversed_timestamps_do_not_go_negative() {
        let names = labels(&["one"]);
        assert_eq!(None, pass_timings(&[], &[], 1.0));
        assert_eq!(None, pass_timings(&[1, 2, 3], &names, 1.0));
        assert_eq!(None, pass_timings(&[1, 2], &names, 0.0));

        let reversed = pass_timings(&[300, 100], &names, 1_000_000.0).expect("sample");
        assert_eq!(0.0, reversed.pass_ms["one"]);
        assert_eq!(0.0, reversed.total_ms);
    }

    #[test]
    fn percentile_matches_nearest_rank() {
        assert_eq!(None, percentile(&[], 0.5));
        assert_eq!(None, percentile(&[1.0], 0.0));
        assert_eq!(Some(1.0), percentile(&[1.0], 0.5));
        assert_eq!(Some(1.0), percentile(&[1.0, 2.0], 0.5));
        assert_eq!(Some(4.0), percentile(&[1.0, 2.0, 3.0, 4.0], 0.95));
    }

    #[test]
    fn summary_computes_p50_p95_and_drops_invalid_samples() {
        let summary = TimingSummary::from_samples(&[1.0, 2.0, 3.0, 4.0, f64::NAN, -1.0]);
        assert_eq!(4, summary.samples);
        assert_eq!(Some(2.0), summary.p50_ms);
        assert_eq!(Some(4.0), summary.p95_ms);
        assert_eq!(Some(4.0), summary.max_ms);
        assert_eq!(Some(2.5), summary.mean_ms);

        assert_eq!(TimingSummary::default(), TimingSummary::from_samples(&[]));
    }

    #[test]
    fn budget_constants_match_the_engine_program() {
        assert_eq!(16.6, FRAME_BUDGET_MS);
        assert_eq!(14.0, GPU_BUDGET_MS);
    }
}
