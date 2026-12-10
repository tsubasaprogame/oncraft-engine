# RENDER-HIZ-OCCLUSION — opt-in Hi-Z occlusion culling

Date: 2026-12-10. Status: implemented in `render-client-rs/crates/wgpu-renderer`,
validated by NOOP tests and a real-adapter Vulkan probe.

This document covers the opt-in hierarchical-depth (Hi-Z) occlusion cull that
extends the existing GPU vegetation cull. It does **not** change the default
image, the CPU frustum/budget path, PBR culling or the per-cascade shadow caster
selection.

## 1. Opt-in flag

The path lives inside the vegetation GPU cull, so both flags are required:

```rust
VegetationSettings {
    enabled: true,
    gpu_culling: true,          // existing opt-in compute compact + indirect
    occlusion_culling: true,    // new: build/use the Hi-Z pyramid
    occlusion_depth_bias: 1.0e-4, // normalized depth, sanitized to 0..=0.25
    ..VegetationSettings::default()
}
```

`occlusion_culling` defaults to `false`. With it off no pyramid buffer,
dispatch or bind-group work is encoded and the GPU cull is byte-identical to
the previous frustum-only path.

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

Allocation and bind-group layout live in `src/hiz.rs`; the shader is
`src/shaders/hiz_build.wgsl`.

## 3. Occlusion test

The vegetation cull shader (`vegetation_culling.wgsl`, group 1) receives the
pyramid, a level table and the view-projection. For every candidate that first
passes the existing frustum test:

1. Build a conservative camera-relative box around the animated card. The box
   half extents cover the crossed quads plus the shader's `0.06 * height` lean
   and `0.25 * wind_strength * height` tip sway (including the `0.35` z
   component).
2. Project the 8 box corners with the depth camera's view-projection. A
   projective transform maps line segments to line segments, so a rect around
   the projected corners is a true bound of the box image. (A
   projected-centre radius is *not* conservative for off-axis objects; see the
   limitations.) A 2-pixel pad absorbs rasterisation/rounding.
3. Reject the candidate immediately when the rect leaves the viewport or the
   box crosses the camera plane.
4. Compute the box's nearest depth: support of the box along the camera forward
   direction, projected to normalized depth, minus `occlusion_depth_bias`.
5. Select the coarsest mip whose footprint is at most two texels
   (`hiz_mip_for_rect`), expand the footprint by one texel in each direction
   and take the maximum depth over it.
6. Cull only when `nearest_depth > footprint_max + bias`. Because the pyramid
   stores maxima, the test can only under-cull. If the footprint maximum is
   zero/invalid, the candidate stays visible.

The depth texture row order is flipped relative to NDC y (`y = 0.5 - ndc.y *
0.5`); the probe would report false culls immediately without that conversion.

Stats are written by the prepare pass through two `atomicAdd` counters. The
compact pass does not record them, so they are counted once per candidate.
`HiZOcclusionStats::tested/culled` are filled by a debug readback; production
frames never read the buffer.

## 4. Latency and conservatism

* The pyramid uses the **previous frame's** depth, so there is one frame of
  latency. The current frame is occlusion-tested only when the un-jittered
  camera view-projection matches the one that produced that depth (element-wise
  absolute tolerance `HIZ_VIEW_EPSILON = 1e-5`). TAA's sub-pixel jitter is not
  part of the gate; its screen-space effect is absorbed by the 2-pixel rect pad
  and the one-texel footprint pad.
* When the camera changed, the frame reports
  `fallback_reason = Some("camera view changed")` and runs the exact
  frustum-only GPU cull. With no completed depth frame yet the reason is
  `"no depth history"`. This is correct but conservative: a moving camera gets
  no occlusion savings.
* Culling is conservative by construction: max-depth pyramid, box-corner screen
  rect, padded footprint, biased nearest depth, zero/invalid depth never culls.
  Real shadows and shadow casters are unaffected: per-cascade vegetation caster
  selection still runs on the CPU from the nearest-first reference prefix.

## 5. Fallback

`HiZSupport { compute }` is captured once from
`AdapterChoice::capabilities.compute_culling`. When compute is unavailable:

* no pyramid pipeline, buffers, per-level uniforms or bind groups are created;
* no Hi-Z dispatch is encoded;
* the vegetation renderer keeps the CPU path (or the GPU frustum-only path when
  compute/indirect are available);
* `HiZOcclusionStats { requested: true, supported: false,
  fallback_reason: Some("adapter lacks compute shaders") }` explains why;
* nothing panics.

The existing vegetation GPU path also requires indirect draws; Hi-Z is only
requested when both compute and indirect execution are available.

## 6. Diagnostics

`WgpuRenderer::hiz_occlusion_stats() -> HiZOcclusionStats`:

| Field | Meaning |
|---|---|
| `requested` | `occlusion_culling && gpu_culling && enabled` for the last frame |
| `supported` | adapter can create the compute pipeline |
| `active` | pyramid built and consumed this frame |
| `fallback_reason` | stable text for the CPU/frustum-only fallback |
| `pyramid_width/height` | mip-0 size (`ceil(depth/2)`) |
| `mip_count` | generated levels including mip 0 |
| `frame_source` | `PreviousFrame` when active, else `None` |
| `build_workgroups` | total build workgroups (8x8 tiles over all mips) |
| `tested/culled` | GPU atomics, filled by the probe readback |

`WgpuRenderer::read_hiz_occlusion_stats()` is the probe-only readback. The
regular `terrain_vegetation_gpu_culling_stats()` also reports
`occlusion_requested`, `occlusion_active`, `occlusion_tested` and
`occlusion_culled`, so occlusion culling is separable from the CPU frustum
counters.

## 7. Verification

NOOP (`tests/hiz_occlusion_noop.rs`): default disabled; first frame has no depth
history; second identical frame is active; a camera change falls back and then
recovers; empty candidates keep the culling dispatch off. The NOOP adapter
validates every descriptor, bind group and WGSL entry point without executing
compute.

Real adapter (`tests/hiz_occlusion_gpu_probe.rs`, `#[ignore]`, Vulkan, 640x480):

* frame 1-2: GPU frustum cull, occlusion off (frame 2 supplies the depth);
* frame 3: identical scene/camera with `occlusion_culling = true`;
* measured result:

```text
Build: debug
Hi-Z stats: active, previous-frame, 320x240, 10 mips, 1612 build workgroups
tested 7296, culled 4849
frustum-only visible 7296 -> Hi-Z visible 2447
frustum vs Hi-Z changed pixels: 0
```

The frustum-only control frames changed 0 pixels frame-to-frame, so the 0
comparison is meaningful. The existing
`vegetation_gpu_culling_gpu_probe` and `pbr_gpu_culling_gpu_probe` still pass
with 0 changed pixels; the default path is byte-identical after Hi-Z frames.

Commands:

```powershell
cd render-client-rs
cargo test -p oncraft-wgpu-renderer
cargo fmt --check
cargo clippy -p oncraft-wgpu-renderer --all-targets --no-deps -- -D warnings
$env:RUST_MIN_STACK="33554432"
cargo test -p oncraft-wgpu-renderer --test hiz_occlusion_gpu_probe -- --ignored --nocapture --test-threads=1
```

## 8. Limitations and next steps

1. **Static camera only.** No reprojection: a moved camera falls back to
   frustum-only. Reprojecting the previous depth into the current view (or
   building from the current frame's terrain depth between the terrain and
   vegetation passes) is the next step and would make the path useful in
   motion.
2. **Vegetation only.** PBR batches still use the frustum-only GPU compact
   path; the same pyramid can be shared with PBR in a follow-up.
3. **Conservative rect.** A box-corner rect is wider than a projected sphere
   silhouette, and the 2-pixel pad and one-texel footprint pad further reduce
   the hit rate. The measured 4849/7296 cull rate comes from a low camera over
   hilly terrain; open flat scenes will cull less.
4. **One frame of depth latency.** A newly appeared occluder can hide nothing
   until the next frame; a newly disappeared occluder is covered by the camera
   gate when the camera moves, and by the conservative max test otherwise.
5. **No Hi-Z for shadow casters.** Shadows remain on the existing per-cascade
   CPU selection; occluding a colour instance never removes its caster.
