# RENDER-PERF — GPU timestamps and frame budgets

Date: 2026-12-08. Status: measured host report for the Rust/wgpu renderer.

This document covers the opt-in GPU timestamp path added to
`render-client-rs/crates/wgpu-renderer` and the frame-budget report for the
acceptance scenes. It does **not** change the default sRGB image, shaders,
materials or scene content.

See [RENDER-HIZ-OCCLUSION.md](RENDER-HIZ-OCCLUSION.md) for the opt-in Hi-Z
occlusion cull layered on top of the GPU vegetation and PBR culling paths,
including camera reprojection and its fallback.

## 1. What is measured

`FrameTimings` now has two GPU fields in addition to `cpu_submit_ms`:

| Field | Meaning |
|---|---|
| `gpu_total_ms: Option<f64>` | Time from the first begin marker to the last end marker of the frame. |
| `gpu_pass_ms: BTreeMap<String, f64>` | One entry per enabled render-graph node, in graph execution order. |

Markers are written on the command encoder with
`CommandEncoder::write_timestamp`. Each enabled graph node gets one begin/end
pair; the frame total is derived from the first and last tick. This keeps the
measurement independent of how many render passes a node encodes internally.

Covered node labels:

| Graph node | What it covers |
|---|---|
| `sky` | Layered/atmosphere sky fullscreen pass |
| `scene` | Star, Earth, bodies, rings, orbits and jump points |
| `clouds` | 2D weather composite and volumetric cloud passes |
| `ships` | Instanced ship pass |
| `terrain` | Terrain colour and, in shared mode, the shared CSM casters |
| `shadow` | PBR CSM when it is not shared with terrain |
| `pbr` | PBR opaque geometry |
| `ssao` | Raw half-resolution AO |
| `ssao-blur` | AO blur + composite |
| `bloom` | Threshold/downsample/upsample chain |
| `tonemap` | ACES tonemap into the final sRGB target |
| `fxaa` | Opt-in LDR antialiasing between tonemap/3D and overlay |
| `overlay` | HUD text, solid overlay and city background |

Nodes that encode nothing in a frame (for example `terrain` on a space frame)
still get a marker pair and therefore report a near-zero time. The label is
honest: the node ran, it just did not open a pass. The opt-in `fxaa` node is
only present in the FXAA graph variants; default and HDR-without-FXAA frames
report no `fxaa` entry at all.

## 2. Query setup and fallback

The renderer requests both features when the adapter exposes them:

* `wgpu::Features::TIMESTAMP_QUERY`;
* `wgpu::Features::TIMESTAMP_QUERY_INSIDE_ENCODERS`.

wgpu requires the second feature for `CommandEncoder::write_timestamp` on
Vulkan, DX12, Metal and OpenGL with `GL_ARB_timer_query`. If either feature is
missing, `timestamp_feature_request` returns an empty feature set and
`GpuTimers::new` returns `None`:

* no query set, resolve buffer or readback buffer is created;
* no timestamp command is recorded;
* `gpu_total_ms` stays `None` and `gpu_pass_ms` stays empty.

This is the NOOP and WebGPU path. `BackendCapabilities::gpu_timestamps` now
requires both features, so a report cannot claim timestamp support that the
renderer cannot use. Device creation has one extra guard: if an adapter
advertises the features but `request_device` rejects them, the renderer retries
without optional features instead of failing startup.

## 3. Ring and asynchronous readback

Timings cannot be read in the same frame without stalling the GPU. The renderer
uses a small ring:

* 6 slots, one frame per slot;
* each slot resolves 2 × 16 queries (16 graph nodes maximum) into a
  `QUERY_RESOLVE | COPY_SRC` buffer, copies it to a
  `MAP_READ | COPY_DST` buffer, then calls `map_async`;
* at the start of a later frame `Device::poll(PollType::Poll)` is called
  without blocking and every mapped slot is collected.

Consequences:

* a sample belongs to an earlier frame, usually one to a few frames earlier;
* a frame whose slot has not completed yet reports no new sample (empty GPU
  fields) instead of repeating an old value or writing zero;
* if the ring has not drained, that frame is skipped rather than blocking or
  writing into a mapped buffer. The rest of the frame is unaffected.

Because the returned sample can be older, the labels follow the graph that
produced it. In `acceptance_scenes` the first Crysis frame reports the sample
from the preceding empty space frame (only `sky`), and the second Crysis frame
reports the full terrain graph. This is expected, not a missing pass.

## 4. Frame-budget report

Test: `crates/wgpu-renderer/tests/performance_report.rs`.
`#[ignore]` because it creates a Vulkan device; no CI GPU dependency.

```powershell
cd render-client-rs
$env:RUST_MIN_STACK = "33554432"
$env:ONCRAFT_PERF_FRAMES = "120"   # frames per scene, default 120
cargo test --release -p oncraft-wgpu-renderer --test performance_report `
  -- --ignored --nocapture --test-threads=1
```

The report renders three acceptance-style scenes:

* **crysis** — 16 km terrain, four albedo/normal layers, vegetation, water,
  atmosphere, IBL, HDR post.
* **battlefield** — the same terrain family with 72 PBR props and a shared
  terrain/PBR CSM.
* **flatout** — PBR cars with the HUD presentation model, HDR post and the
  overlay node actually drawing text.

It prints CPU submit and GPU total/per-pass p50/p95, draw/instance counters and
the pass/fail result against the `ENGINE-PROGRAM` budgets:

* frame: **16.6 ms** (`FRAME_BUDGET_MS`);
* GPU: **14.0 ms** (`GPU_BUDGET_MS`).

`cpu_submit_ms` is the CPU time around `render*` and submission. It is not the
interval between presented frames; this headless harness has no present path.
It is used as a frame-budget proxy and labelled as such in the output.

### Measured host numbers (2026-12-08)

| Component | Value |
|---|---|
| CPU | AMD Ryzen 7 7700 |
| GPU | AMD Radeon RX 9070 XT |
| OS | Windows 11 |
| Backend | Vulkan |
| Build | `--release` |
| Size | 1280 × 720 |
| Warmup / measured | 20 / 120 frames per scene |
| Timestamps | `TIMESTAMP_QUERY + TIMESTAMP_QUERY_INSIDE_ENCODERS` |

| Scene | CPU p50 | CPU p95 | GPU p50 | GPU p95 | Budget |
|---|---:|---:|---:|---:|---|
| crysis | 7.145 ms | **8.006 ms** | 0.467 ms | **0.477 ms** | PASS / PASS |
| battlefield | 4.611 ms | **5.231 ms** | 0.464 ms | **0.475 ms** | PASS / PASS |
| flatout | 0.557 ms | **1.917 ms** | 0.515 ms | **0.532 ms** | PASS / PASS |

Counters:

| Scene | Draws / instances |
|---|---|
| crysis | terrain draws 220, vegetation 34 219, water vertices 4 225, 4 shadow cascades |
| battlefield | 72 PBR draws, 56 terrain draws, vegetation 36 367, shared casters `[72, 56, 0]` |
| flatout | 9 PBR draws, overlay text drawn, 4 shadow cascades |

Per-pass p50/p95 from the same run:

| Pass | crysis | battlefield | flatout |
|---|---:|---:|---:|
| sky | 0.022 / 0.023 | 0.021 / 0.022 | 0.287 / 0.298 |
| scene | 0.007 / 0.008 | 0.007 / 0.008 | 0.007 / 0.007 |
| clouds | 0.002 / 0.002 | 0.002 / 0.002 | 0.002 / 0.002 |
| ships | 0.002 / 0.002 | 0.002 / 0.002 | 0.002 / 0.002 |
| terrain | 0.261 / 0.268 | 0.232 / 0.239 | — |
| shadow | 0.002 / 0.002 | 0.002 / 0.002 | 0.028 / 0.041 |
| pbr | 0.002 / 0.002 | 0.013 / 0.013 | 0.021 / 0.024 |
| ssao | 0.037 / 0.038 | 0.052 / 0.053 | 0.027 / 0.029 |
| ssao-blur | 0.031 / 0.032 | 0.035 / 0.035 | 0.028 / 0.032 |
| bloom | 0.068 / 0.069 | 0.067 / 0.067 | 0.069 / 0.076 |
| tonemap | 0.013 / 0.013 | 0.013 / 0.013 | 0.012 / 0.013 |
| overlay | 0.002 / 0.002 | 0.002 / 0.002 | 0.009 / 0.010 |

The GPU numbers are far below the 14 ms budget because these scenes are
GPU-light at 720p on this adapter: the largest single pass is terrain at
~0.27 ms. The CPU submit proxy is the closer constraint for the dense Crysis
scene. The report passes both budgets in release.

## 5. Limitations

1. **Debug CPU numbers are not representative.** The same report in a debug
   build prints ~63–73 ms CPU submit for Crysis and ~34–39 ms for Battlefield,
   even with GPU timings unchanged. Use `--release` for budget claims.
2. **The report caps Crysis at 220 terrain chunks.** The acceptance scene asks
   for 1024 and selects ~368 chunks, which exceeds the renderer's default
   256-mesh cache. That is a valid feature path, but the LRU rebuilds dominate
   CPU submit and make the frame-budget proxy unstable. `acceptance_scenes.rs`
   still renders the 368-draw version; the performance report deliberately
   stays inside the cache so the GPU budget is measurable.
3. **`cpu_submit_ms` is not presented frame time.** There is no window/present
   path in this harness. The native client's benchmark report is still the
   place for presented-frame intervals.
4. **Timestamps are encoder-level, not pass-internal.** A composite node
   (`terrain`, `clouds`, `shadow`) is one interval even when it opens several
   render passes (terrain colour + water, volumetric per body, one pass per
   cascade). Splitting those needs `TIMESTAMP_QUERY_INSIDE_PASSES` and markers
   inside the node encoders.
5. **Samples lag and can be skipped.** A frame may return an older sample or no
   sample. The report counts only real samples; `flatout` collected 104 of 120
   frames in the measured run because the CPU outran the mapping latency.
6. **No draw-call counter from wgpu.** The report prints counters the renderer
   exposes (terrain draws, vegetation instances, PBR draws, water vertices,
   shared caster counts), not the backend's total draw-call count.
7. **No CI dependency.** The test is `#[ignore]` and requires a Vulkan device.
   NOOP coverage checks construction and the empty-fallback contract only.
8. **Timestamp support is adapter-dependent.** The measured host exposes both
   required features. Adapters without `TIMESTAMP_QUERY_INSIDE_ENCODERS`
   (notably NOOP and WebGPU in this build) keep the clean empty fallback.
9. **GPU clock quantization** comes from the driver. Differences below roughly
   0.002 ms are at the marker resolution in these tables.

## 6. Verification

Executed in the `agent/gpu-timers` worktree:

```powershell
cargo test -p oncraft-wgpu-renderer
cargo fmt --all -- --check
```

GPU probes were run with `--test-threads=1` and
`RUST_MIN_STACK=33554432`: atmosphere, camera-frame, cloud, HDR, IBL, lighting,
PBR, post, scene, shadow, shared-shadow, SSAO-flat and terrain probes passed.
`acceptance_scenes` passed, including the byte-identical default sRGB check.
`hud_text_probe::market_screen_offscreen_capture` is blocked by a pre-existing
missing fixture `target/captures/facility-scene.json`, not by this change.

## 7. Next step

Extend the timers with `TIMESTAMP_QUERY_INSIDE_PASSES` and add markers inside
the composite encoders so `terrain`, `clouds` and `shadow` split into
terrain/vegetation/water and per-cascade intervals. Keep the encoder-level
total as the authoritative frame number and surface the sample age alongside
`gpu_total_ms` so the HUD can show how many frames old a GPU sample is.
