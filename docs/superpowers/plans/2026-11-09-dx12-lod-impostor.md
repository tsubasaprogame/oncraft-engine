# DX12 GPU LOD and Impostor Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Select full mesh, reduced mesh or camera-facing impostor on the GPU before vertex processing, with stable hysteresis and no synchronous readback.

**Architecture:** Keep a small CPU reference for boundary tests. Extend each existing body/ship visibility batch to three independent visible buffers and indexed-indirect commands. A per-batch GPU history buffer keyed by stable ID supplies the previous representation; rejected objects carry their already-selected representation into the late pass.

**Tech Stack:** C++17, DirectX 12, HLSL SM 5.0/5.1, DirectXMath, CMake/CTest, Python GPU smoke/visual tests.

## Global Constraints

- Do not change gameplay, saves, network `RenderSnapshot`, picking or UI contracts.
- Keep the legacy renderer byte-for-byte visual behavior; LOD applies only to explicit `--pipeline gpu --gpu-lod on`.
- LOD selection happens before vertex processing. Thresholds use projected diameter in pixels, not distance alone.
- Hysteresis thresholds: LOD0 → LOD1 below 160 px, LOD1 → LOD0 above 180 px; LOD1 → impostor below 32 px, impostor → LOD1 above 40 px. Direct multi-level transitions use the corresponding outer thresholds.
- Previous representation lives in a GPU history buffer indexed by `stableId`; no current-frame counter/history readback is allowed.
- Impostors are camera-facing quads with circular analytical coverage and opaque depth writes. They use the same `InstanceData`, color and floating origin as mesh representations.
- Preserve conservative two-phase Hi-Z, odd-resolution behavior and same-frame disocclusion recovery.

---

### Task 1: LOD Reference and GPU History/Command Layout

**Files:**
- Create: `render-dx12/src/render/LodSelection.h`
- Create: `render-dx12/src/render/LodSelection.cpp`
- Create: `render-dx12/tests/lod_tests.cpp`
- Modify: `render-dx12/CMakeLists.txt`
- Modify: `render-dx12/src/dx/GpuVisibility.h`
- Modify: `render-dx12/src/dx/GpuVisibility.cpp`
- Modify: `render-dx12/shaders/visibility_reset.hlsl`
- Modify: `render-dx12/shaders/visibility_cull.hlsl`

**Interfaces:**
- `enum class RenderRepresentation : std::uint32_t { Lod0 = 0, Lod1 = 1, Impostor = 2 };`
- `constexpr UINT kRenderRepresentationCount = 3;`
- `RenderRepresentation selectRepresentation(float projectedDiameterPixels, RenderRepresentation previous);`
- `float projectedDiameterPixels(float radius, float viewDepth, float projectionScaleY, UINT viewportHeight);`
- `ID3D12Resource* GpuVisibility::visibleBuffer(UINT slot, UINT batch, UINT representation) const;`
- `void GpuVisibility::draw(ID3D12GraphicsCommandList*, UINT slot, UINT batch, UINT representation, bool late) const;`

- [ ] **Step 1: Write failing projected-size and hysteresis tests**

```cpp
expect(selectRepresentation(200, RenderRepresentation::Lod0) == RenderRepresentation::Lod0, "large LOD0");
expect(selectRepresentation(159, RenderRepresentation::Lod0) == RenderRepresentation::Lod1, "enter LOD1");
expect(selectRepresentation(170, RenderRepresentation::Lod1) == RenderRepresentation::Lod1, "LOD1 hold");
expect(selectRepresentation(181, RenderRepresentation::Lod1) == RenderRepresentation::Lod0, "leave LOD1");
expect(selectRepresentation(31, RenderRepresentation::Lod1) == RenderRepresentation::Impostor, "enter impostor");
expect(selectRepresentation(36, RenderRepresentation::Impostor) == RenderRepresentation::Impostor, "impostor hold");
expect(selectRepresentation(41, RenderRepresentation::Impostor) == RenderRepresentation::Lod1, "leave impostor");
expect(selectRepresentation(20, RenderRepresentation::Lod0) == RenderRepresentation::Impostor, "direct LOD0 to impostor");
expect(selectRepresentation(200, RenderRepresentation::Impostor) == RenderRepresentation::Lod0, "direct impostor to LOD0");
expectNear(projectedDiameterPixels(2, 10, 1.7320508f, 1080), 374.123, 0.01, "projected diameter");
```

- [ ] **Step 2: Verify RED**

Run: `"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug --target oncraft-dx12-lod-tests`
Expected: target or declarations are missing.

- [ ] **Step 3: Implement the reference and GPU layout**

Use the exact threshold rules above. `projectedDiameterPixels` returns `2 * radius * projectionScaleY * viewportHeight / (2 * max(viewDepth, 0.001))`. Clamp invalid previous values to LOD0.

Allocate `visible_[2][2][3]` and `lodHistory_[2][2]`. Use 32-byte draw-command strides. Early body commands start at 0 and ship commands at 96; late body commands start at 192 and late ship commands at 288. Each group contains LOD0/LOD1/impostor at `base + representation * 32`. Move counters to offsets 384–511 and rejected counts to 496/500.

Add one root UAV for history. In early cull, calculate `clip = mul(float4(center,1), viewProjection)`, select using `lodHistory[stableId]`, store the choice back and into `object.metadata.z`. Late cull reuses `object.metadata.z`. Bind the visible UAV for the selected representation. On the first use of a history slot, previous is LOD0; every uploaded stable ID is below capacity.

- [ ] **Step 4: Verify native reference tests**

Run: `"/c/Program Files/CMake/bin/ctest.exe" --test-dir render-dx12/build -C Debug -R "lod|visibility" --output-on-failure`
Expected: both tests pass.

- [ ] **Step 5: Commit the independently testable layout/reference**

```bash
git add render-dx12/src/render/LodSelection.* render-dx12/tests/lod_tests.cpp render-dx12/CMakeLists.txt render-dx12/src/dx/GpuVisibility.* render-dx12/shaders/visibility_*.hlsl
git commit -m "feat(render-dx12): add GPU LOD selection and history"
```

### Task 2: Reduced Meshes and Camera-Facing Impostor Draws

**Files:**
- Modify: `render-dx12/src/scene/MeshFactory.h`
- Modify: `render-dx12/src/scene/MeshFactory.cpp`
- Modify: `render-dx12/src/dx/Renderer.cpp`
- Modify: `render-dx12/src/main.cpp`
- Modify: `render-dx12/src/render/RenderFrameStats.h`
- Create: `render-dx12/shaders/impostor.hlsl`
- Modify: `render-dx12/tests/render_smoke.py`
- Create: `render-dx12/tests/gpu_lod_stress.py`

**Interfaces:**
- `Mesh MeshFactory::createShipLod();`
- `Mesh MeshFactory::createQuad();`
- CLI: `--gpu-lod on|off`, default `off`.
- `CompletedVisibility` and `RenderFrameStats`: `lod0Instances`, `lod1Instances`, `impostorInstances`.
- `SceneConstants` adds `cameraRight` and `cameraUp` vectors after the existing light fields.

- [ ] **Step 1: Add failing integration assertions**

Run a 2000-object GPU stress scene with `--gpu-lod on --frames 120`. Require all three representation counters to be present, their sum to equal `drawn_instances`, at least one impostor, `drawn_triangles < 606000`, no overflow and no synchronous readback. Require the same scene with `--gpu-lod off` to retain LOD0-only rendering.

- [ ] **Step 2: Verify RED**

Run: `python render-dx12/tests/gpu_lod_stress.py`
Expected: unknown option or missing representation counters.

- [ ] **Step 3: Add reduced meshes and impostor PSO**

Create body LOD1 with `createSphere(12, 6)`. Implement `createShipLod()` with a small non-degenerate nose/body/wing silhouette using the existing `addTriangle`. Implement a two-triangle XY quad with ±0.5 positions.

Compile `impostor.hlsl` as unique `VSImpostor`/`PSImpostor` entries. The vertex shader extracts translation and maximum basis-vector length from `InstanceData.world`, then offsets the center by `(cameraRight * position.x + cameraUp * position.y) * 2 * scale`. The pixel shader maps the quad to `[-1,1]`, discards outside unit radius and shades a hemispherical normal with the existing light direction. Create a reversed-Z PSO with the existing input layout/root signature.

- [ ] **Step 4: Wire GPU draws and counters**

Upload sphere LOD0/LOD1, ship LOD0/LOD1 and the shared quad into default heaps. Populate each batch's three index counts. Draw three representations per body/ship batch in early and late passes, switching to the impostor PSO only for representation 2 and restoring `gpuPipeline` afterward. Read all early+late command counts and compute triangles from each command's own index count. Expose representation counters in text and JSON reports.

- [ ] **Step 5: Verify GREEN and regression coverage**

Run:

```bash
python render-dx12/tests/gpu_lod_stress.py
python render-dx12/tests/render_smoke.py
python render-dx12/tests/gpu_occlusion_stress.py
"/c/Program Files/CMake/bin/ctest.exe" --test-dir render-dx12/build -C Debug --output-on-failure
python render-dx12/tests/sky_visual_compare.py --mode layered --pipeline gpu --label gpu-lod-off
```

Expected: LOD counters/triangle reduction are valid; legacy and LOD-off images/counters retain previous behavior; all tests pass.

- [ ] **Step 6: Commit**

```bash
git add render-dx12
git commit -m "feat(render-dx12): render reduced LODs and billboard impostors"
```

### Task 3: LOD Motion Stability and Measured Report

**Files:**
- Modify: `render-dx12/tests/gpu_lod_stress.py`
- Modify: `docs/render-performance.md`

**Interfaces:**
- A camera-distance sequence crossing 32/40 and 160/180 thresholds repeatedly.
- Benchmark JSON includes representation counters and `gpu_lod` state.

- [ ] **Step 1: Add threshold-crossing soak**

Render at least 180 frames while camera distance oscillates across both hysteresis bands. Assert that every completed frame has `lod0 + lod1 + impostor == drawn_instances`, no overflow, no device removal and readback age at most the existing frame-slot count. Save a capture at the closest and farthest endpoints for visual inspection.

- [ ] **Step 2: Verify stability**

Run: `python render-dx12/tests/gpu_lod_stress.py`
Expected: PASS with representation transitions and no invalid counters.

- [ ] **Step 3: Measure the explicit LOD mode**

Run one 10-second warmup + 60-second measured 1920×1080 full GPU pass with LOD on, using the existing benchmark CLI. Save `render-dx12/build/benchmarks/gpu-hiz-lod-run-1.json`. Do not compare it as a median until three runs exist.

- [ ] **Step 4: Document observed results and commit**

Record exact command, representation counts, triangle reduction, frame/FPS/CPU/GPU metrics and whether this is a single run. State that 12-layer sky and mesh shaders are separate later tasks.

```bash
git add render-dx12/tests/gpu_lod_stress.py docs/render-performance.md
git commit -m "test(render-dx12): validate LOD transitions and impostor stats"
```
