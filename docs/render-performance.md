# Render performance measurements

## Current DX12 GPU-visibility benchmark

Measurements were taken locally on 2026-11-09 with an AMD Radeon RX 9070 XT, Windows driver `32.0.32015.7029`. The executable was the Debug build. The deterministic stress scene contains exactly 1000 ships and 1000 bodies: 2000 candidates and 606000 triangles before visibility culling.

Every mode was measured three times at 1920 × 1080 with VSync disabled. Each process ran for a 10-second warmup followed by a 60-second measured interval. The table reports the median of the three runs, not the best run. Frame times are intervals between the starts of adjacent frames, so they include snapshot preparation/copies, renderer work, window messages and object destruction. FPS is calculated from those measured intervals. CPU preparation/submission and GPU timestamps are separate asynchronous measurements; GPU samples are read only after their frame-slot fence, normally one frame later.

Exact reproduction commands:

```bash
"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug --target oncraft-render-dx12
python render-dx12/tests/visibility_benchmark.py --mode legacy
python render-dx12/tests/visibility_benchmark.py --mode gpu
python render-dx12/tests/visibility_benchmark.py --mode gpu-hiz
```

Each individual report and median summary is saved under `render-dx12/build/benchmarks/`. The runner executes the equivalent of:

```bash
render-dx12/build/Debug/oncraft-render-dx12.exe \
  --demo-scene stress --stress-count 2000 --width 1920 --height 1080 \
  --pipeline gpu --gpu-occlusion on \
  --warmup-seconds 10 --benchmark-seconds 60 \
  --benchmark-output render-dx12/build/benchmarks/gpu-hiz-run-1.json --no-audio
```

### Frame and CPU/GPU timings

| Mode | Measured frames | Average FPS | Average frame, ms | p95 frame, ms | p99 frame, ms | CPU prepare, ms | CPU submit, ms | GPU total, ms | GPU p95, ms | GPU p99, ms |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Legacy | 11621 | 193.678 | 5.163 | 5.427 | 5.990 | 1.118 | 0.260 | 0.724 | 0.773 | 0.806 |
| GPU compute/indirect, Hi-Z off | 11373 | 189.546 | 5.276 | 5.547 | 6.121 | 1.211 | 0.265 | 0.731 | 0.762 | 0.842 |
| GPU compute/indirect, full Hi-Z | 11277 | 187.945 | 5.321 | 5.600 | 6.147 | 1.221 | 0.278 | 0.856 | 0.898 | 0.950 |

The full GPU path records the following median pass times:

| GPU pass | Time, ms |
|---|---:|
| Layered sky | 0.645 |
| Early frustum/distance/previous-Hi-Z cull | 0.030 |
| Early indexed indirect draw | 0.041 |
| Early + final Hi-Z pyramid builds | 0.116 |
| Late indirect-dispatch cull | 0.009 |
| Late indexed indirect draw | 0.001 |
| Total command-list GPU interval | 0.856 |

### Visibility and submission counters

| Mode | Uploaded instances | Drawn instances | Drawn triangles | Frustum culled | Occlusion culled | Draw submissions | Indirect commands | Overflow | Readback age |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Legacy | 2000 | 2000 | 606000 | 0 | 0 | 2 | 0 | 0 | 0 |
| GPU, Hi-Z off | 2000 | 1077 | 320052 | 923 | 0 | 2 | 2 | 0 | 1 frame |
| GPU, full Hi-Z | 2000 | 1075 | 318900 | 923 | 2 | 4 | 4 | 0 | 1 frame |

The compute path reduces submitted triangles by about 47% in this camera view, and full Hi-Z removes another 1152 triangles. It does **not** improve wall-clock FPS in this particular scene: the legacy median remains higher, while CPU-side work outside the GPU passes dominates the frame interval. Full Hi-Z adds about 0.125 ms of GPU time over the no-Hi-Z GPU path. These measurements therefore establish correctness and a repeatable baseline, not a claim that GPU culling is already faster for every scene.

## GPU LOD and impostor single run

The explicit `--pipeline gpu --gpu-lod on` path was measured once on 2026-11-09 using the same RX 9070 XT, Debug build, 1920 × 1080, 2000-object scene, disabled VSync and 10-second warmup + 60-second measured interval. This is a **single run, not a median**, and must not be presented as a statistically controlled comparison with the three-run table above.

```bash
render-dx12/build/Debug/oncraft-render-dx12.exe \
  --demo-scene stress --stress-count 2000 --width 1920 --height 1080 \
  --pipeline gpu --gpu-occlusion on --gpu-lod on \
  --warmup-seconds 10 --benchmark-seconds 60 \
  --benchmark-output render-dx12/build/benchmarks/gpu-hiz-lod-run-1.json --no-audio
```

| Frames | Average FPS | Average frame, ms | p95, ms | p99, ms | CPU prepare, ms | CPU submit, ms | GPU total, ms |
|---:|---:|---:|---:|---:|---:|---:|---:|
| 10610 | 176.820 | 5.655 | 6.035 | 6.983 | 1.361 | 0.278 | 0.837 |

The final completed visibility sample contained 49 LOD0, 631 LOD1 and 396 impostor instances: 1076 visible objects and 26994 submitted triangles. Against the 318900 triangles in the full-Hi-Z LOD-off sample, this is about 91.5% fewer submitted triangles. The mode uses 12 indirect commands (three representations per batch in early and late passes), overflow 0 and readback age 1. GPU selection uses projected-diameter thresholds with 160/180-pixel and 32/40-pixel hysteresis bands; reduced representations are disabled unless both explicit GPU and `--gpu-lod on` are requested.

`python render-dx12/tests/gpu_lod_stress.py` checks LOD-off compatibility, representation accounting, triangle reduction and a 240-frame camera-distance soak across both hysteresis bands. The soak observed all three representations with zero per-frame accounting/readback failures. Near and far inspection captures are saved as `render-dx12/build/lod-motion-near.png` and `render-dx12/build/lod-motion-far.png`.

## Twelve-layer texture-array sky

The DX12 sky now accepts up to 12 independent panorama records plus one galaxy and three star layers: 16 depth-sorted composition objects in one fullscreen draw. The four source panoramas are uploaded as a 12-slice `Texture2DArray`; additional slices reuse those sources cyclically while their depth, drift, rotation, opacity and blend remain independent. The default four-layer profile retains its previous composition order and image. OpenGL parity was verified for that default profile; custom 12-layer rendering is currently a DX12 verification path.

Two separate 10-second measurements were taken after a 2-second warmup on the same RX 9070 XT, Debug build, 1920 × 1080, disabled VSync and sky-only scene. They are **single runs, not medians**:

| Profile | Measured frames | Average FPS | GPU sky, ms | GPU total, ms |
|---|---:|---:|---:|---:|
| Default four panoramas | 10095 | 1009.422 | 0.665 | 0.691 |
| Custom twelve panoramas | 9148 | 914.729 | 0.778 | 0.804 |

The eight additional panoramas cost about 0.113 ms of GPU sky time in this pair of runs. This is a measured cost, not a claim that extra layers are free or that the FPS difference generalizes to another scene.

`python render-dx12/tests/sky_array_stress.py` verifies a real custom 12-layer capture, all 16 composition objects and 12 uploaded slices. Default layered OpenGL/DX12 mean absolute RGB difference was `[0.015, 0.024, 0.028]`; texture mode difference was `[0.021, 0.022, 0.023]`. Motion invariants passed, including byte-identical frozen frames and stronger near-layer parallax. Star-motion stability also passed with relative bright-pixel range 0.040127 and zero halo artifacts.

## Exact 100K planet and DX12 mesh shaders

The PLANET demo now uses a deterministic 250 × 200 sphere with 50451 vertices and exactly 100000 source triangles in legacy, indexed-indirect and mesh-shader modes. Meshoptimizer v1.3 builds 1064 meshlets with at most 64 vertices and 124 triangles each. The hardware path requires Shader Model 6.5 mesh-shader support and uses amplification frustum/cone culling plus real `ExecuteIndirect` dispatch. Two frame slots provide deferred counters without a synchronous GPU wait. `--mesh-shaders auto|on|off` reports the active path and fallback explicitly; requesting occlusion or LOD currently selects the indexed path with `occlusion_or_lod` instead of pretending those features work in the mesh path.

`python render-dx12/tests/planet_meshlet_stress.py` checks exact source counts, fallback behavior, per-frame readback/counter invariants, four camera positions and complete frustum exit. On the RX 9070 XT the normal camera tested all 1064 meshlets, drew 514 and submitted 47845 triangles; the outside-frustum case drew zero. Indexed and mesh 1920 × 1080 captures with the sky disabled had normalized mean absolute RGB differences of `[0.0, 0.0000000019, 0.0]`. The captures and machine-readable report are saved as `planet-indexed-1080.png`, `planet-mesh-1080.png`, `planet-meshlet-parity.png` and `planet-meshlet-stress-report.json` under `render-dx12/build/`.

Three separate measurements were taken on 2026-11-09 with the same RX 9070 XT, Debug build, 1920 × 1080 borderless client, default layered sky, fixed demo tick/camera and disabled VSync. Each process ran a 2-second warmup followed by a 10-second measured interval. These are **single runs, not medians**. The measured JSON files are `planet-legacy-1080.json`, `planet-indexed-1080.json` and `planet-mesh-1080.json` under `render-dx12/build/`.

| Mode | Measured frames | Average FPS | Average frame, ms | p95 frame, ms | CPU prepare, ms | CPU submit, ms | GPU total, ms | GPU early draw, ms | Submitted triangles |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Legacy | 5538 | 553.746 | 1.806 | 12.368 | 1.602 | 0.171 | 0.716 | 0.004 | 100000 |
| GPU indexed indirect | 5042 | 504.603 | 1.982 | 14.464 | 1.807 | 0.144 | 0.728 | 0.015 | 100000 |
| GPU mesh shaders | 8928 | 892.764 | 1.120 | 1.218 | 0.926 | 0.161 | 0.842 | 0.032 | 47845 |

In these particular runs, mesh shaders produced about 61.2% more wall-clock FPS than legacy and 76.9% more than indexed indirect. GPU total and early-draw times were not lower, so this is not evidence of universal GPU-time savings. The scene submits one indirect command in both GPU modes; the mesh path additionally culls whole meshlets before rasterization.

## Earlier foundation baselines

The following 1280 × 720, 600-frame runs predate GPU timestamps, p99 and warmup exclusion. They are retained only as frame-scheduling history and must not be compared directly with the table above.

| DX12 foundation stage | Frames | Average renderer interval, ms | Approx. FPS | p95, ms | Instances | Triangles | Draw submissions |
|---|---:|---:|---:|---:|---:|---:|---:|
| Full GPU wait after Present; upload-heap meshes | 600 | 1.723 | 580.5 | 1.984 | 2000 | 606000 | 2 |
| Two frame slots; default-heap meshes | 600 | 1.479 | 676.1 | 1.816 | 2000 | 606000 | 2 |

The older OpenGL legacy run used a 1920 × 1080 window, disabled VSync and a 60-second measurement window without an excluded warmup. It reported 98248 frames, 1637.459 average FPS, 0.870 ms p95 frame time, 0.439 ms average GPU time, 2000 instances, 606000 triangles and 1001 draw submissions. Its workload, renderer and timing methodology differ from the current DX12 benchmark, so it is not a like-for-like OpenGL-versus-DX12 comparison.

## Verification commands

```bash
"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug
"/c/Program Files/CMake/bin/ctest.exe" --test-dir render-dx12/build -C Debug --output-on-failure
python render-dx12/tests/render_smoke.py
python render-dx12/tests/gpu_occlusion_stress.py
python render-dx12/tests/gpu_lod_stress.py
python render-dx12/tests/planet_meshlet_stress.py
python render-dx12/tests/star_motion_stability.py
python render-dx12/tests/layered_motion_invariants.py
python render-dx12/tests/sky_array_stress.py
python render-dx12/tests/sky_visual_compare.py --mode layered --pipeline gpu --label gpu-profiler
python render-dx12/tests/sky_visual_compare.py --mode texture --pipeline gpu --label gpu-profiler-texture
render-dx12/build/Debug/oncraft-render-dx12.exe --demo-scene stress --stress-count 2000 --frames 1200 --pipeline gpu --gpu-occlusion on --benchmark-output render-dx12/build/gpu-profiler-dense-1200.json --no-audio
```

## Next performance work

The next mesh-shader increment can cover multiple bodies and integrate LOD/occlusion without changing the snapshot or visibility contracts; the current single-planet fallback is intentional. CPU-side demo snapshot copying/destruction is also a measured optimization target. OpenGL 4.6 can implement the same backend-neutral records separately; OpenGL 3.3 remains the legacy fallback. DX11, Vulkan and WebGL remain future implementations rather than placeholder backends. Async compute and an additional depth prepass require separate profiling before enablement.
