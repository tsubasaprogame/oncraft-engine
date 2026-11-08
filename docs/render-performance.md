# Render performance measurements

## Environment and method

Measurements were taken locally on 2026-11-09 with an AMD Radeon RX 9070 XT, Windows driver `32.0.32015.7029`. The deterministic stress scene contains exactly 1000 ships and 1000 bodies (2000 candidates, 606000 submitted triangles before visibility culling).

The DX12 runs use a 1280 × 720 window. Passing `--frames` disables VSync. There is no warmup exclusion: every rendered frame is included in the native average and p95. The average FPS values below are calculated as `1000 / averageFrameMs`; they are not independent GPU measurements. Native GPU timestamps and p99 are not instrumented yet.

```bash
render-dx12/build/Debug/oncraft-render-dx12.exe --demo-scene stress --stress-count 2000 --frames 600 --no-audio
```

| DX12 foundation stage | Frames | Average frame, ms | Approx. FPS | p95, ms | Instances | Triangles | Draw submissions |
|---|---:|---:|---:|---:|---:|---:|---:|
| Full GPU wait after Present; upload-heap meshes | 600 | 1.723 | 580.5 | 1.984 | 2000 | 606000 | 2 |
| Two frame slots; default-heap meshes | 600 | 1.479 | 676.1 | 1.816 | 2000 | 606000 | 2 |

A separate 1200-frame stability run after frame-slot scheduling completed without device removal or render corruption: average 1.428 ms, p95 1.796 ms, 2000 instances, 606000 triangles and 2 draws.

The OpenGL legacy run uses a 1920 × 1080 window, disabled VSync and a 60-second measurement window. It has no excluded warmup interval. GPU times come only from completed asynchronous timer queries.

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-21.0.12.1" ./gradlew.bat \
  -Doncraft.render.stress=2000 \
  -Doncraft.render.benchmark=true \
  -Doncraft.render.vsync=false \
  :render-lwjgl:run --console=plain
```

| Backend | Resolution | Frames | Average FPS | p95 frame, ms | Average GPU, ms | p95 GPU, ms | Instances | Triangles | Draw submissions |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| OpenGL 3.3 legacy | 1920 × 1080 | 98248 | 1637.459 | 0.870 | 0.439 | 0.475 | 2000 | 606000 | 1001 |

The OpenGL and DX12 rows are not a like-for-like backend comparison: their resolutions and timing methods differ. These are foundation baselines, not GPU-driven visibility results.

## Verification commands

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-21.0.12.1" ./gradlew.bat :render-lwjgl:test --console=plain
"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug
"/c/Program Files/CMake/bin/ctest.exe" --test-dir render-dx12/build -C Debug --output-on-failure
python render-dx12/tests/render_smoke.py
python render-dx12/tests/star_motion_stability.py
python render-dx12/tests/sky_visual_compare.py --mode layered --label gpu-foundation
```

## Next performance work

The next implementation adds DX12 compute visibility, indexed indirect draws, reversed-Z and two-phase Hi-Z occlusion. OpenGL 4.6 can implement the same backend-neutral records separately; OpenGL 3.3 remains the legacy fallback. DX11, Vulkan and WebGL remain future implementations rather than placeholder backends. Async compute and an additional depth prepass require separate profiling before enablement.
