# DX12 GPU Visibility Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a production DX12 GPU-driven path with precise floating origin, reversed-Z, compute frustum/distance culling, indexed indirect rendering and conservative two-phase Hi-Z while preserving the checked-in legacy renderer.

**Architecture:** Keep camera/reference visibility code independent of D3D12 and test it against boundary cases. A native `GpuVisibility` component owns per-slot object, visible-instance, rejected-list, command, counter and readback buffers; the existing `Renderer` selects legacy or GPU without changing `RenderSnapshot`, gameplay, picking commands or UI models. GPU results are read only after their frame-slot fence, never synchronously during submission.

**Tech Stack:** C++17, DirectX 12, HLSL SM 5.1, DirectXMath, CMake/CTest, Python smoke/visual tests.

## Global Constraints

- Do not change gameplay simulation, save format, network `RenderSnapshot` or UI contract.
- `legacy` remains operational and keeps conventional depth; `gpu` uses reversed-Z, clear depth 0 and `D3D12_COMPARISON_FUNC_GREATER_EQUAL`.
- `auto` selects GPU only for supported scenes with at least 256 candidates; explicit unsupported `gpu` fails clearly.
- Wait only when reusing a completed frame slot. No current-frame counter readback and no full GPU wait after `Present`.
- All static meshes remain in default heaps. Dynamic capacity is bounded and overflow is reported; critical → distance → stable ID determines retention.
- Camera cut, system change, first frame and resize disable previous-frame occlusion. Late cull restores disoccluded objects in the same frame.
- Reversed-Z Hi-Z stores farthest depth using conservative `min` reduction and handles odd mip dimensions.
- DX11, Vulkan and WebGL remain extension points without empty stubs. OpenGL 3.3 remains legacy.
- No performance claim without an observed RX 9070 XT report.

---

### Task 1: Reversed-Z and Exact Render Origin

**Files:**
- Modify: `render-dx12/src/scene/OrbitCamera.h`
- Modify: `render-dx12/src/scene/OrbitCamera.cpp`
- Create: `render-dx12/src/scene/SceneOrigin.h`
- Modify: `render-dx12/tests/scene_tests.cpp`
- Modify: `render-dx12/src/main.cpp`
- Modify: `render-dx12/src/dx/Renderer.cpp`

**Interfaces:**
- `XMMATRIX OrbitCamera::projection(float aspect, bool reversedZ = false) const`.
- `XMMATRIX OrbitCamera::viewProjection(float aspect, const XMFLOAT3& target, bool reversedZ = false) const`.
- `RenderOrigin SceneOrigin::fromSnapshot(const Snapshot&)`, selecting the player's absolute double position or zero.
- `XMFLOAT3 SceneOrigin::target(const Snapshot&, const RenderOrigin&)`, preserving the legacy ground target height `0.0` for a player.

- [ ] **Step 1: Write failing depth/origin tests**

```cpp
OrbitCamera camera;
const auto conventional = camera.projection(16.0f / 9.0f, false);
const auto reversed = camera.projection(16.0f / 9.0f, true);
auto depthAt = [](const XMMATRIX& matrix, float viewZ) {
    const XMVECTOR clip = XMVector4Transform(XMVectorSet(0, 0, viewZ, 1), matrix);
    return XMVectorGetZ(clip) / XMVectorGetW(clip);
};
expectNear(depthAt(conventional, -0.1f), 0.0, 1e-6, "conventional near");
expectNear(depthAt(conventional, -2000.0f), 1.0, 1e-6, "conventional far");
expectNear(depthAt(reversed, -0.1f), 1.0, 1e-6, "reversed near");
expectNear(depthAt(reversed, -2000.0f), 0.0, 1e-6, "reversed far");
Snapshot snapshot;
Ship player;
player.player = true;
player.position = {1'000'000'000.0, -2'000'000'000.0};
snapshot.ships.push_back(player);
const auto origin = SceneOrigin::fromSnapshot(snapshot);
const auto target = SceneOrigin::target(snapshot, origin);
expectNear(target.x, 0.0, 0.0, "origin target x");
expectNear(target.y, 0.0, 0.0, "origin target height preserves legacy camera");
expectNear(origin.relative(player.position.x + 25, player.position.y - 40).z, 4.0, 1e-6, "origin relative z");
```

- [ ] **Step 2: Verify RED**

Run: `"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug --target oncraft-dx12-scene-tests`
Expected: compilation fails because the new overloads and `SceneOrigin` do not exist.

- [ ] **Step 3: Implement the minimal math and integrate one origin**

```cpp
XMMATRIX OrbitCamera::projection(float aspect, bool reversedZ) const {
    const float nearPlane = 0.1f;
    const float farPlane = 2000.0f;
    return XMMatrixPerspectiveFovRH(
        XMConvertToRadians(60.0f), aspect,
        reversedZ ? farPlane : nearPlane,
        reversedZ ? nearPlane : farPlane);
}
```

Use the same `RenderOrigin` for world transforms, camera target, ship picking, ground commands, sky translation, combat/location effects and overlays. Convert picked ground back with `origin.x + ground.x * 10` and `origin.y - ground.z * 10`. GPU mode uses clear depth `0.0f`, `GREATER_EQUAL` and reversed projection; legacy remains unchanged.

- [ ] **Step 4: Verify GREEN and visual parity**

Run native scene tests, `python render-dx12/tests/render_smoke.py` and `python render-dx12/tests/sky_visual_compare.py --mode layered --label gpu-origin`.
Expected: all pass and RGB difference remains below the existing 0.25 threshold.

- [ ] **Step 5: Commit**

```bash
git add render-dx12/src/scene render-dx12/src/main.cpp render-dx12/src/dx/Renderer.cpp render-dx12/tests/scene_tests.cpp
 git commit -m "feat(render-dx12): add reversed-Z and exact render origin"
```

### Task 2: CPU Reference Visibility and Bounded Priority

**Files:**
- Create: `render-dx12/src/render/Visibility.h`
- Create: `render-dx12/src/render/Visibility.cpp`
- Create: `render-dx12/tests/visibility_tests.cpp`
- Modify: `render-dx12/CMakeLists.txt`

**Interfaces:**
- `struct BoundingSphere { XMFLOAT3 center; float radius; };`
- `struct FrustumPlanes { std::array<XMFLOAT4, 6> values; };`
- `FrustumPlanes extractFrustum(const XMMATRIX& viewProjection);`
- `bool sphereVisible(const BoundingSphere&, const FrustumPlanes&);`
- `bool withinDistance(const BoundingSphere&, const XMFLOAT3& eye, float maximum);`
- `float reduceFarthestDepth(const std::vector<float>& source, UINT sourceWidth, UINT sourceHeight, UINT x, UINT y);`
- `std::vector<std::size_t> prioritizedIndices(const std::vector<PrioritizedObject>&, std::size_t capacity, std::uint32_t& overflow);`

- [ ] **Step 1: Write failing boundary and odd-mip tests**

```cpp
expect(sphereVisible({{0, 0, -10}, 1}, extractFrustum(camera.viewProjection(16.0f / 9.0f, {0, 0, 0}, true))), "sphere in front");
expect(!sphereVisible({{0, 0, 10}, 1}, extractFrustum(camera.viewProjection(16.0f / 9.0f, {0, 0, 0}, true))), "sphere behind");
expect(withinDistance({{10, 0, 0}, 4}, {0, 0, 0}, 6), "nearest bounds point determines distance");
const std::vector<float> odd = {1, 2, 3, 4, 5, 6, 7, 8, 9};
expectNear(reduceFarthestDepth(odd, 3, 3, 1, 1), 1.0, 0.0, "odd reversed-Z mip keeps farthest depth");
const std::vector<PrioritizedObject> objects = {
    {"body", false, 1, 0}, {"player", true, 100, 1}, {"near", false, 2, 2}};
std::uint32_t overflow = 0;
const auto retained = prioritizedIndices(objects, 2, overflow);
expect(retained.size() == 2 && retained[0] == 1 && retained[1] == 2, "critical then distance");
expect(overflow == 1, "overflow is counted");
```

- [ ] **Step 2: Verify RED**

Build the new test target. Expected: missing implementation/target failure.

- [ ] **Step 3: Implement conservative reference functions**

Normalize six frustum planes and retain a sphere when `dot(plane.xyz, center) + plane.w >= -radius`. Distance is `max(length(eye-center)-radius, 0) <= maximum`. Reduction samples the complete 2×2 footprint plus the extra row/column at odd boundaries and returns the minimum. Priority sorts critical first, then squared distance, then stable ID; it never silently clears ships.

- [ ] **Step 4: Verify GREEN**

Run: `"/c/Program Files/CMake/bin/ctest.exe" --test-dir render-dx12/build -C Debug -R visibility --output-on-failure`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add render-dx12/src/render/Visibility.* render-dx12/tests/visibility_tests.cpp render-dx12/CMakeLists.txt
 git commit -m "test(render-dx12): add conservative visibility reference"
```

### Task 3: Compute Frustum/Distance Culling and ExecuteIndirect

**Files:**
- Create: `render-dx12/src/dx/GpuVisibility.h`
- Create: `render-dx12/src/dx/GpuVisibility.cpp`
- Create: `render-dx12/shaders/visibility_reset.hlsl`
- Create: `render-dx12/shaders/visibility_cull.hlsl`
- Modify: `render-dx12/src/dx/Renderer.h`
- Modify: `render-dx12/src/dx/Renderer.cpp`
- Modify: `render-dx12/src/main.cpp`
- Modify: `render-dx12/CMakeLists.txt`
- Modify: `render-dx12/tests/render_smoke.py`

**Interfaces:**
- `void GpuVisibility::initialize(ID3D12Device*, UINT capacity);`
- `void GpuVisibility::record(ID3D12GraphicsCommandList*, const GpuVisibilityFrame&);`
- `void GpuVisibility::draw(ID3D12GraphicsCommandList*, const GpuBatch&, UINT earlyOffset, UINT lateOffset);`
- `CompletedVisibility GpuVisibility::readCompleted(UINT slot);`, called only after `waitForFrameSlot(slot)`.
- CLI `--pipeline auto|gpu|legacy`, `--gpu-occlusion on|off`, `--benchmark-output <path>`.

- [ ] **Step 1: Add failing GPU-path diagnostics assertions**

Require `PIPELINE mode=GPU indirect=INDEXED compute=1` for `--pipeline gpu` and `PIPELINE mode=LEGACY reason=requested` for `--pipeline legacy`. Stress validation must report `candidates=2000`, `drawnInstances<=2000`, `overflow=0`, nonzero indirect commands and no synchronous readback.

- [ ] **Step 2: Verify RED**

Run `python render-dx12/tests/render_smoke.py`. Expected: unknown `--pipeline` or missing GPU diagnostics.

- [ ] **Step 3: Implement packed per-slot records and compute compaction**

Use fixed 128-byte `InstanceData` and a 160-byte `GpuObject` (`instance`, `centerRadius`, `critical/stable flags`). Preallocate geometrically growing vectors outside the steady-state frame loop. Upload two object batches per slot. Each indirect argument contains `IndexCountPerInstance`, `InstanceCount`, `StartIndexLocation`, `BaseVertexLocation`, `StartInstanceLocation`; reset only instance counts on GPU. Compute applies distance + frustum and atomically compacts surviving `InstanceData` into early visible buffers. `ExecuteIndirect` uses one draw-argument entry per batch with no per-object CPU draws.

- [ ] **Step 4: Add delayed counters and honest stats**

Copy arguments and counters to per-slot readback. On the next reuse of an already-signalled slot, map completed data and publish candidates, drawn instances/triangles, frustum/distance culled, overflow, API submissions and actual indirect commands. Return the last completed snapshot with its readback age; never wait for the current frame to populate metrics.

- [ ] **Step 5: Verify GREEN and compare images**

Run full CTest, smoke, 1200-frame stress and layered visual compare in both `legacy` and `gpu` modes. Expected: no device removal, overflow or stale-slot corruption; all visible reference objects match within the capture threshold.

- [ ] **Step 6: Commit**

```bash
git add render-dx12 docs/render-backend-contract.md
 git commit -m "feat(render-dx12): add compute culling and indexed indirect draws"
```

### Task 4: Two-Phase Conservative Hi-Z

**Files:**
- Create: `render-dx12/shaders/hiz_copy.hlsl`
- Create: `render-dx12/shaders/hiz_reduce.hlsl`
- Modify: `render-dx12/shaders/visibility_cull.hlsl`
- Modify: `render-dx12/src/dx/GpuVisibility.h`
- Modify: `render-dx12/src/dx/GpuVisibility.cpp`
- Modify: `render-dx12/src/dx/Renderer.cpp`
- Create: `render-dx12/tests/gpu_occlusion_stress.py`
- Modify: `render-dx12/tests/render_smoke.py`

**Interfaces:**
- Early cull emits visible instances plus rejected object records and indirect late-dispatch arguments.
- `recordBuildHiZ` converts opaque depth to `R32_FLOAT` mip 0 and reduces every mip with farthest-depth `min`.
- Late cull is executed by `D3D12_INDIRECT_ARGUMENT_TYPE_DISPATCH`, tests the current early-draw Hi-Z and emits late visible batches.
- `CompletedVisibility` adds `occlusionCulled` and `lateRestored`.

- [ ] **Step 1: Add failing occlusion and reset assertions**

Create an occluder scene with fully hidden, partially protruding and foreground objects. Require full occlusion to reject the hidden object, partial/foreground objects to survive, and a camera cut/resize/system change to disable previous-frame occlusion for that frame. Require odd-resolution reduction diagnostics.

- [ ] **Step 2: Verify RED**

Run `python render-dx12/tests/gpu_occlusion_stress.py`. Expected: no Hi-Z counters/resources or incorrect visibility.

- [ ] **Step 3: Implement early/late resources and barriers**

Create the depth texture as `R32_TYPELESS` with a `D32_FLOAT` DSV and `R32_FLOAT` SRV. Build a full `R32_FLOAT` pyramid. Copy mip 0 from opaque depth; reduction uses `RWTexture2D<float>` for distinct source/destination mips, a 2×2 footprint and conservative odd-edge samples. Transition the whole pyramid between UAV and non-pixel SRV states only at pass boundaries.

- [ ] **Step 4: Implement same-frame disocclusion recovery**

Early cull uses previous-final Hi-Z unless invalidated. Occluded objects enter bounded rejected lists. After early opaque draw and current Hi-Z build, indirect late dispatch retests rejected records and appends late draws. Rebuild final Hi-Z after late draw so the next frame receives previous-final depth. A rejected object is never discarded solely by the previous pyramid without the late test.

- [ ] **Step 5: Verify correctness and stability**

Run the new occlusion test at 1280×720 and an odd resolution, full smoke/CTest, camera-cut capture sequence and 1200-frame dense stress. Expected: hidden objects are culled, partial/foreground/disoccluded objects render in the same frame, no stale depth or resource-state errors.

- [ ] **Step 6: Commit**

```bash
git add render-dx12
 git commit -m "feat(render-dx12): add two-phase conservative Hi-Z culling"
```

### Task 5: GPU Timings and Repeatable Visibility Benchmarks

**Files:**
- Create: `render-dx12/src/dx/GpuProfiler.h`
- Create: `render-dx12/src/dx/GpuProfiler.cpp`
- Modify: `render-dx12/src/main.cpp`
- Modify: `render-dx12/src/render/RenderFrameStats.h`
- Modify: `render-dx12/tests/render_smoke.py`
- Modify: `docs/render-performance.md`

**Interfaces:**
- Timestamp query heap plus per-slot readback for early cull, early draw, Hi-Z, late cull, late draw, sky and total GPU time.
- Reports add p99, CPU preparation/submit, delayed readback age, indirect commands, visibility counters and upload/capacity/overflow counters.

- [ ] **Step 1: Add failing p99/GPU timing assertions**

Require `p99_ms`, nonzero `gpu_total_ms` after warmup and per-pass timing fields in benchmark JSON. Verify a short run does not synchronously wait merely to fill the report.

- [ ] **Step 2: Verify RED**

Run the smoke benchmark. Expected: missing p99/timestamp fields.

- [ ] **Step 3: Implement delayed timestamp readback**

Record timestamps around the logical passes, use the direct queue frequency and resolve only into the current slot's query/readback resources. Read them with that slot's other completed counters. Keep query storage bounded by `kFrameCount`.

- [ ] **Step 4: Verify and measure**

Run three 10-second warmup + 60-second measured 1920×1080 passes for `legacy`, `gpu --gpu-occlusion off` and full `gpu`. Save every JSON report and the median; do not mix resolutions or claim unobserved FPS.

- [ ] **Step 5: Document and commit**

Update `docs/render-performance.md` with exact commands, driver, scene, counters and all observed values.

```bash
git add render-dx12 docs/render-performance.md
 git commit -m "perf(render-dx12): profile GPU visibility with delayed readback"
```

## Exit Gate

- Legacy and GPU paths pass all native tests, smoke, visual comparison, star motion and occlusion sequences.
- GPU dense stress performs compute culling and indexed indirect drawing without current-frame readback.
- Reversed-Z, floating origin and odd-resolution Hi-Z pass reference tests.
- Camera cuts and disocclusion recover in the same frame; overflow never silently removes critical objects.
- Reports contain measured CPU/GPU/frame percentiles and visibility/draw counters from the RX 9070 XT.
- The next plan can add LOD/impostors, 12-layer texture-array sky and meshlets without changing snapshot or visibility contracts.
