# RENDER-HIZ-OCCLUSION — opt-in Hi-Z occlusion culling

Date: 2026-12-10. Status: implemented in `render-client-rs/crates/wgpu-renderer`,
validated by NOOP tests and real-adapter Vulkan probes. Extended the same day
from vegetation to the PBR instanced batches and with opt-in camera
reprojection.

This document covers the opt-in hierarchical-depth (Hi-Z) occlusion cull that
sits on top of the GPU vegetation and PBR culls. It does **not** change the
default image, the CPU frustum/budget path or the per-cascade shadow caster
selection.

## 1. Opt-in flags

Vegetation (inside the vegetation GPU cull, so both flags are required):

```rust
VegetationSettings {
    enabled: true,
    gpu_culling: true,             // existing opt-in compute compact + indirect
    occlusion_culling: true,       // build/use the Hi-Z pyramid
    occlusion_depth_bias: 1.0e-4,  // normalized depth, sanitized to 0..=0.25
    occlusion_reprojection: true,  // opt-in: use a moved camera
    ..VegetationSettings::default()
}
```

PBR instanced batches (cube/sphere, i.e. BOX/SPHERE/CAPSULE entities):

```rust
PbrFrame::with_draws(light, draws)
    .with_frustum_culling(true)
    .with_gpu_culling(true)             // existing compute compact + indirect
    .with_occlusion_culling(true)       // new: test against the shared pyramid
    .with_occlusion_depth_bias(1.0e-4)  // same normalized range
    .with_occlusion_reprojection(true)  // opt-in: use a moved camera
```

`occlusion_culling` and `occlusion_reprojection` default to `false`. With
occlusion off no pyramid work, extra binding or dispatch is encoded and both
GPU culls stay byte-identical to the previous frustum-only path. Occlusion is
only requested together with the family's `gpu_culling`; the CPU fallback and
the frustum-only GPU path remain exact.

`occlusion_depth_bias` is the normalized-depth safety margin subtracted from the
candidate's nearest depth. Larger values under-cull more (safer near contact).
Non-finite values fall back to `DEFAULT_HIZ_DEPTH_BIAS = 1e-4`; values are
clamped to `0..=0.25`.

## 2. Depth pyramid

At the start of a frame, before any pass clears the depth target, a compute
pass reads the **previous frame's** `Depth32Float` buffer with `textureLoad` and
builds a max-depth pyramid into one packed `array<f32>` storage buffer:

```text
depth N x M   --2x2 max-->  mip0 ceil(N/2) x ceil(M/2)
mip0          --2x2 max-->  mip1 ceil(w/2)  x ceil(h/2)
...                          until 1 x 1 (max 16 levels)
```

* One dispatch per mip (`hiz_build.wgsl`, `@workgroup_size(8,8)`); separate
  compute passes give wgpu an explicit storage-buffer barrier between levels.
* Odd and non-power-of-two sizes use `ceil` division; source texels outside the
  source rect are clamped to the last valid texel (equivalent to ignoring
  them).
* Every texel stores the **maximum** (farthest) depth of its footprint.
* `NaN` never wins a comparison and a footprint with no valid depth stays `0`.
  A zero pyramid maximum never culls.
* Buffers, per-level uniforms and bind groups are rebuilt only when the frame
  size changes. There is no per-frame allocation.
* One pyramid is shared by vegetation and PBR. Each family has its own cull
  uniform and bind group (independent flags, bias and reprojection state) but
  both reference the same pyramid buffer. Vegetation writes atomic counter slots
  0/1, PBR writes 2/3.

Allocation and bind-group layout live in `src/hiz.rs`; the shader is
`src/shaders/hiz_build.wgsl`.

## 3. Occlusion test

The vegetation and PBR cull shaders (`vegetation_culling.wgsl`,
`pbr_culling.wgsl`, group 1) receive the pyramid, a level table, the depth and
current view-projections, their inverses and the depth bias. For every
candidate that first passes the existing frustum test:

1. Build a conservative box: the animated vegetation card box, or the exact
   model-column AABB for PBR cubes/spheres.
2. Project the 8 box corners with the relevant view-projection. A projective
   transform maps line segments to line segments, so a rect around the
   projected corners is a true bound of the box image. A 2-pixel pad absorbs
   rasterisation/rounding.
3. Reject the candidate immediately when the rect leaves the viewport or the
   box crosses the camera plane.
4. Compute the box's nearest depth: support of the box along the camera forward
   direction, projected to normalized depth. A non-positive or out-of-range
   result keeps the candidate visible.
5. Select the coarsest mip whose footprint is at most two texels
   (`hiz_mip_for_rect`), expand the footprint by one texel in each direction
   and take the maximum depth over it.
6. Cull only when `nearest_depth > footprint_max + bias`. Because the pyramid
   stores maxima, the test can only under-cull. If the footprint maximum is
   zero/invalid, the candidate stays visible.

The depth texture row order is flipped relative to NDC y (`y = 0.5 - ndc.y *
0.5`); the probes would report false culls immediately without that conversion.

Stats are written by the prepare pass through two `atomicAdd` counters per
family. The compact pass does not record them, so they are counted once per
candidate. `HiZOcclusionStats::vegetation_tested/culled` and
`pbr_tested/culled` are filled by a debug readback; production frames never read
the buffer.

## 4. Latency, reprojection and conservatism

* The pyramid uses the **previous frame's** depth, so there is one frame of
  latency.
* **Reprojection off (default):** the pyramid is used only when the un-jittered
  camera view-projection matches the one that produced that depth (element-wise
  absolute tolerance `HIZ_VIEW_EPSILON = 1e-5`). TAA's sub-pixel jitter is not
  part of the gate; its screen-space effect is absorbed by the 2-pixel rect pad
  and the one-texel footprint pad. A moved camera reports
  `fallback_reason = Some("camera view changed")` (per family) and runs the
  exact frustum-only GPU cull. With no completed depth frame yet the reason is
  `"no depth history"`.
* **Reprojection on (`occlusion_reprojection`):** a moved camera keeps using
  the pyramid. For each candidate:
  1. test the box in the previous view that produced the depth (previous screen
     rect, previous nearest depth vs the previous max-depth footprint);
  2. reproject the previous occluder depth into the current view: sample the
     padded previous footprint at its corners and centre at the previous
     maximum depth, unproject each sample with the previous inverse
     view-projection and project it with the current view-projection;
  3. cull only when the candidate is behind the previous footprint **and**
     behind the farthest reprojected occluder depth plus the bias.

  Any invalid sample (zero/one/NaN/infinite depth, a point behind the current
  camera, an out-of-range current depth, a missing or non-invertible previous
  matrix) keeps the candidate visible. When the camera did not move, the
  reprojection flag has no effect and the static path above runs unchanged.
  Reprojection assumes the previous occluder surface is still present, so it is
  an opt-in temporal optimisation, not a replacement for two-phase culling
  against the current frame's depth.
* Culling is conservative by construction: max-depth pyramid, box-corner screen
  rect, padded footprint, biased nearest depth, zero/invalid depth never culls.
  Real shadows and shadow casters are unaffected: per-cascade vegetation and
  PBR caster selection still runs on the CPU reference lists.

## 5. Fallback

`HiZSupport { compute }` is captured once from
`AdapterChoice::capabilities.compute_culling`. When compute is unavailable:

* no pyramid pipeline, buffers, per-level uniforms or bind groups are created;
* no Hi-Z dispatch is encoded;
* vegetation and PBR keep the CPU path (or the GPU frustum-only path when
  compute/indirect are available);
* `HiZOcclusionStats { requested: true, supported: false,
  fallback_reason: Some("adapter lacks compute shaders") }` explains why;
* nothing panics.

The existing GPU culls also require indirect draws; Hi-Z is only requested when
both compute and indirect execution are available. PBR motion vectors still
force the PBR CPU path, so a PBR Hi-Z request is dropped with the existing
`"motion vectors keep the PBR CPU path"` reason. If the Hi-Z group layout is
missing, both GPU culls fall back to the CPU path with
`"hi-z cull layout unavailable"`. If reprojection was requested but the tracked
matrices are not usable, the family reports
`"camera reprojection unavailable"` and stays frustum-only.

## 6. Diagnostics

`WgpuRenderer::hiz_occlusion_stats() -> HiZOcclusionStats`:

| Field | Meaning |
|---|---|
| `requested` | at least one family requested Hi-Z for the last frame |
| `supported` | adapter can create the compute pipelines |
| `active` | pyramid built and consumed by at least one family |
| `fallback_reason` | aggregate stable text for the fallback |
| `vegetation_requested/active/fallback_reason` | vegetation-specific state |
| `pbr_requested/active/fallback_reason` | PBR-specific state |
| `reprojection_requested` | a requesting family opted into reprojection |
| `reprojection_active` | a moved camera actually used reprojection |
| `camera_moved` | the un-jittered camera changed since the depth frame |
| `pyramid_width/height` | mip-0 size (`ceil(depth/2)`) |
| `mip_count` | generated levels including mip 0 |
| `frame_source` | `PreviousFrame` when active, else `None` |
| `build_workgroups` | total build workgroups (8x8 tiles over all mips) |
| `tested/culled` | aggregate GPU atomics, filled by the probe readback |
| `vegetation_tested/culled`, `pbr_tested/culled` | per-family GPU atomics |

`WgpuRenderer::read_hiz_occlusion_stats()` is the probe-only readback and
returns `[vegetation tested, vegetation culled, PBR tested, PBR culled]`.

`terrain_vegetation_gpu_culling_stats()` reports the vegetation-specific
`occlusion_requested`, `occlusion_active`, `occlusion_tested` and
`occlusion_culled`. `pbr_gpu_culling_stats()` reports `occlusion_requested`,
`occlusion_active`, `occlusion_fallback_reason`, `occlusion_tested`,
`occlusion_culled` and `occlusion_reprojection`, all separate from the frustum
`cpu_visible/cpu_culled` counters.

## 7. Verification

NOOP (`tests/hiz_occlusion_noop.rs`, `tests/pbr_hiz_occlusion_noop.rs`): default
disabled; first frame has no depth history; second identical frame is active;
a camera change falls back without reprojection and then recovers; a camera
change stays active with reprojection; PBR occlusion requires the GPU path and
is dropped for motion vectors; empty candidates keep the culling dispatch off.
The NOOP adapter validates every descriptor, bind group and WGSL entry point
without executing compute. `tests/shader_validation.rs` parses/validates the
modified `pbr_culling.wgsl` and `vegetation_culling.wgsl` through naga.

Real adapter, vegetation (`tests/hiz_occlusion_gpu_probe.rs`, `#[ignore]`,
Vulkan, 640x480, static camera):

```text
frustum-only visible 7296 -> Hi-Z visible 2447
tested 7296, culled 4849
frustum vs Hi-Z changed pixels: 0
```

Real adapter, PBR with camera reprojection
(`tests/pbr_hiz_occlusion_gpu_probe.rs`, `#[ignore]`, Vulkan, 640x480):

* scene: a 12 x 8 x 0.4 wall at 14 units with a 4 x 4 cube/sphere grid 8 units
  behind it;
* frame 1: frustum-only from camera B (control pixels and visible count);
* frame 2: frustum-only from camera A (depth seed);
* frame 3: camera B + PBR Hi-Z + reprojection against A's depth;
* measured result (2026-12-10, debug build):

```text
PBR Hi-Z stats: pbr_active, previous-frame, 320x240, 10 mips, 1612 build workgroups
camera_moved, reprojection_requested, reprojection_active
PBR counters: tested 17, culled 16
frustum-only visible 17 -> Hi-Z visible 1 (cube 1, sphere 0)
frustum vs PBR Hi-Z changed pixels: 0
default path after Hi-Z frames: byte-identical
```

The existing `vegetation_gpu_culling_gpu_probe` and
`pbr_gpu_culling_gpu_probe` still pass, and the default path is byte-identical
after Hi-Z frames.

Commands:

```powershell
cd render-client-rs
cargo test -p oncraft-wgpu-renderer
cargo fmt --check
cargo clippy -p oncraft-wgpu-renderer --all-targets --no-deps -- -D warnings
$env:RUST_MIN_STACK="33554432"
cargo test -p oncraft-wgpu-renderer --test hiz_occlusion_gpu_probe -- --ignored --nocapture --test-threads=1
cargo test -p oncraft-wgpu-renderer --test pbr_hiz_occlusion_gpu_probe -- --ignored --nocapture --test-threads=1
```

Clippy currently reports 35 pre-existing diagnostics in unrelated renderer
files (`cloud.rs`, `terrain_texture.rs`, `water.rs`, `model_asset.rs`,
`cloud2d.rs`, `shadow.rs`, `ui_kit.rs`, plus two unchanged `renderer.rs` lines).
None of them are in the Hi-Z/PBR-culling change; the touched files are clean.

## 8. Limitations and next steps

1. **One frame of depth latency.** Reprojection makes a moved camera usable but
   still assumes temporal occluder coherence. Two-phase culling from the current
   frame's depth (for example the depth prepass) remains the exact solution and
   is the next step.
2. **Conservative rect.** A box-corner rect is wider than the true silhouette,
   and the 2-pixel pad and one-texel footprint pad further reduce the hit rate.
3. **No Hi-Z for shadow casters.** Shadows remain on the existing per-cascade
   CPU selection; occluding a colour instance never removes its caster.
4. **PBR shares the frame camera.** The shared uniform and pyramid use the
   frame's render camera. A caller that supplies a terrain frame with a
   different camera from the PBR/CSM camera must keep them consistent;
   reprojection and both GPU culls assume one render camera.
5. **Motion vectors keep the PBR CPU path**, so PBR Hi-Z cannot be combined
   with the PBR velocity pass yet. The vegetation path is unaffected.
