# GPU-driven Renderer Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the testable backend-neutral contracts, large-coordinate math, deterministic stress scenes, metrics and non-blocking DX12 frame/resource infrastructure required by the full GPU-driven renderer.

**Architecture:** Keep scene records and capability decisions independent of graphics APIs, with native C++ and Kotlin implementations of the same documented contract. Preserve the legacy renderer while adding deterministic stress fixtures and instrumentation; DX12 waits only when reusing a completed frame slot and uploads static meshes to default-heap resources.

**Tech Stack:** C++17, DirectX 12, Kotlin, OpenGL/LWJGL, JOML, CMake/CTest, Gradle/JUnit 5, Python 3.

## Global Constraints

- Do not change gameplay simulation, save format, network `RenderSnapshot` or UI contract.
- Preserve `legacy` as a working renderer at every task boundary.
- Backend-neutral records must not contain HLSL/GLSL, descriptor heaps, SSBO, fences or OpenGL enums.
- DX11, Vulkan and WebGL are extension points only; do not add empty backend stubs.
- OpenGL GPU-driven will require core 4.6 in the next plan; the current 3.3 path remains functional here.
- Use two frames in flight by default. Never perform a full GPU wait immediately after `Present`.
- Static DX12 mesh/index buffers must use default heaps with one-time staging upload.
- No FPS claim is allowed without an actual RX 9070 XT report.
- Follow the approved spec: `docs/superpowers/specs/2026-11-08-gpu-driven-renderer-design.md`.
- Subsequent plans implement indexed compute/indirect + Hi-Z + reversed-Z, impostors + 12-layer sky, then meshlets/mesh shaders.

---

## File Map

- `docs/render-backend-contract.md`: API-neutral records, capability semantics and future backend boundaries.
- `render-dx12/src/render/RenderPipeline.{h,cpp}`: native pipeline mode/capability selection.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderPipeline.kt`: Kotlin equivalent.
- `render-dx12/src/scene/RenderOrigin.h`: double-origin to float-world conversion.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderOrigin.kt`: equivalent JOML conversion.
- `render-dx12/src/scene/StressScene.{h,cpp}`: deterministic native stress objects.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StressScene.kt`: deterministic API stress snapshot.
- `render-dx12/src/render/RenderFrameStats.h`: native per-frame counters.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderFrameStats.kt`: Kotlin counters and report integration.
- `render-dx12/src/dx/Renderer.cpp`: frame-slot fence scheduling, default-heap meshes and stats.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/InstancedMesh.kt`: reuse native packing storage and expose draw stats.
- `docs/render-performance.md`: exact benchmark commands and result table populated from observed reports.

### Task 1: Backend-Neutral Pipeline Contract

**Files:**
- Create: `docs/render-backend-contract.md`
- Create: `render-dx12/src/render/RenderPipeline.h`
- Create: `render-dx12/src/render/RenderPipeline.cpp`
- Create: `render-dx12/tests/render_pipeline_tests.cpp`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderPipeline.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderPipelineTest.kt`
- Modify: `render-dx12/CMakeLists.txt`

**Interfaces:**
- Produces C++: `PipelineMode selectPipeline(PipelineMode requested, int candidates, const RenderCapabilities& capabilities)`.
- Produces Kotlin: `fun selectPipeline(requested: PipelineMode, candidates: Int, capabilities: RenderCapabilities): PipelineMode`.
- `GPU` requires compute + indexed indirect + depth pyramid; mesh shaders are optional.
- `AUTO` uses GPU only at `candidates >= 256`; `LEGACY` always selects legacy; explicit unsupported `GPU` throws.

- [ ] **Step 1: Write failing native and Kotlin tests**

```cpp
#include "render/RenderPipeline.h"
#include <functional>
#include <stdexcept>

namespace {
void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}
template <typename Action>
void expectThrows(Action action, const char* message) {
    try { action(); } catch (const std::exception&) { return; }
    throw std::runtime_error(message);
}
}

int main() {
    const RenderCapabilities gpu{true, true, true, false};
    const RenderCapabilities cpu{false, false, false, false};
    expect(selectPipeline(PipelineMode::Auto, 2000, gpu) == PipelineMode::Gpu,
        "auto selects GPU for dense supported scenes");
    expect(selectPipeline(PipelineMode::Auto, 20, gpu) == PipelineMode::Legacy,
        "auto retains legacy for small scenes");
    expect(selectPipeline(PipelineMode::Legacy, 2000, gpu) == PipelineMode::Legacy,
        "explicit legacy is stable");
    expectThrows([] { selectPipeline(PipelineMode::Gpu, 2000, cpu); },
        "explicit GPU rejects missing capabilities");
    expect(selectPipeline(PipelineMode::Gpu, 2000, gpu) == PipelineMode::Gpu,
        "mesh shaders are optional");
}
```

```kotlin
class RenderPipelineTest {
    private val gpu = RenderCapabilities(compute = true, indexedIndirect = true,
        depthPyramid = true, meshShaders = false)

    @Test fun `auto selects by support and candidate count`() {
        assertEquals(PipelineMode.GPU, selectPipeline(PipelineMode.AUTO, 2000, gpu))
        assertEquals(PipelineMode.LEGACY, selectPipeline(PipelineMode.AUTO, 20, gpu))
        assertEquals(PipelineMode.LEGACY, selectPipeline(PipelineMode.LEGACY, 2000, gpu))
    }

    @Test fun `explicit gpu rejects unsupported backend`() {
        assertFailsWith<IllegalArgumentException> {
            selectPipeline(PipelineMode.GPU, 2000, RenderCapabilities())
        }
    }
}
```

- [ ] **Step 2: Verify RED**

Run: `JAVA_HOME="C:\Users\User\.jdks\ms-21.0.12.1" ./gradlew.bat :render-lwjgl:test --tests "*RenderPipelineTest" --console=plain`

Expected: FAIL because `RenderPipeline.kt` does not exist.

Run: `"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug --target oncraft-dx12-render-pipeline-tests`

Expected: FAIL because the native target/files do not exist.

- [ ] **Step 3: Implement the contract and selectors**

```cpp
// RenderPipeline.h
#pragma once

enum class PipelineMode { Auto, Gpu, Legacy };
struct RenderCapabilities {
    bool compute = false;
    bool indexedIndirect = false;
    bool depthPyramid = false;
    bool meshShaders = false;
    bool gpuDriven() const { return compute && indexedIndirect && depthPyramid; }
};
PipelineMode selectPipeline(PipelineMode requested, int candidates,
    const RenderCapabilities& capabilities);
```

```cpp
// RenderPipeline.cpp
#include "render/RenderPipeline.h"
#include <stdexcept>

PipelineMode selectPipeline(PipelineMode requested, int candidates,
    const RenderCapabilities& capabilities) {
    if (requested == PipelineMode::Legacy) return PipelineMode::Legacy;
    if (requested == PipelineMode::Auto && candidates < 256) return PipelineMode::Legacy;
    if (!capabilities.gpuDriven()) {
        if (requested == PipelineMode::Gpu)
            throw std::invalid_argument("GPU-driven requires compute, indirect and depth pyramid");
        return PipelineMode::Legacy;
    }
    return PipelineMode::Gpu;
}
```

```kotlin
enum class PipelineMode { AUTO, GPU, LEGACY }
data class RenderCapabilities(
    val compute: Boolean = false,
    val indexedIndirect: Boolean = false,
    val depthPyramid: Boolean = false,
    val meshShaders: Boolean = false,
) {
    fun gpuDriven(): Boolean = compute && indexedIndirect && depthPyramid
}

fun selectPipeline(
    requested: PipelineMode,
    candidates: Int,
    capabilities: RenderCapabilities,
): PipelineMode = when {
    requested == PipelineMode.LEGACY -> PipelineMode.LEGACY
    requested == PipelineMode.AUTO && candidates < 256 -> PipelineMode.LEGACY
    !capabilities.gpuDriven() && requested == PipelineMode.GPU ->
        throw IllegalArgumentException("GPU-driven requires compute, indirect and depth pyramid")
    !capabilities.gpuDriven() -> PipelineMode.LEGACY
    else -> PipelineMode.GPU
}
```

Document in `render-backend-contract.md` that DX11 may implement CPU visibility, Vulkan full GPU visibility and WebGL instanced LOD without changing these records. Add the C++ test executable and CTest registration in `CMakeLists.txt`.

- [ ] **Step 4: Verify GREEN**

Run: `JAVA_HOME="C:\Users\User\.jdks\ms-21.0.12.1" ./gradlew.bat :render-lwjgl:test --tests "*RenderPipelineTest" --console=plain`

Run: `"/c/Program Files/CMake/bin/cmake.exe" -S render-dx12 -B render-dx12/build && "/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug && "/c/Program Files/CMake/bin/ctest.exe" --test-dir render-dx12/build -C Debug -R render-pipeline --output-on-failure`

Expected: both PASS.

- [ ] **Step 5: Commit**

```bash
git add docs/render-backend-contract.md render-dx12/src/render render-dx12/tests/render_pipeline_tests.cpp render-dx12/CMakeLists.txt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderPipeline.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderPipelineTest.kt
git commit -m "feat(render): add backend-neutral pipeline contract"
```

### Task 2: Floating-Origin Math Without Changing Legacy Rendering Yet

**Files:**
- Create: `render-dx12/src/scene/RenderOrigin.h`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderOrigin.kt`
- Modify: `render-dx12/tests/scene_tests.cpp`
- Modify: `render-dx12/CMakeLists.txt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderOriginTest.kt`

**Interfaces:**
- Produces C++: `RenderOrigin::at(double x, double y)` and `relative(double x, double y, double height) const`.
- Produces Kotlin: `RenderOrigin.at(x: Double, y: Double)` and `relative(x: Double, y: Double, height: Float): Vector3f`.
- Conversion is exactly `float((absolute - origin) / 10.0)`, with world mapping `(x, height, -y)`.

- [ ] **Step 1: Write failing precision tests**

```cpp
const auto origin = RenderOrigin::at(1'000'000'000.0, -2'000'000'000.0);
const auto point = origin.relative(1'000'000'025.0, -2'000'000'040.0, 0.65);
expectNear(point.x, 2.5f, 0.0001f, "relative x");
expectNear(point.y, 0.65f, 0.0001f, "relative height");
expectNear(point.z, -4.0f, 0.0001f, "relative z");
expectNear(origin.relative(origin.x, origin.y).x, 0.0f, 0.0f, "origin x");
```

```kotlin
@Test fun `large absolute coordinates retain local precision`() {
    val origin = RenderOrigin.at(1_000_000_000.0, -2_000_000_000.0)
    val point = origin.relative(1_000_000_025.0, -2_000_000_040.0, 0.65f)
    assertEquals(2.5f, point.x, 0.0001f)
    assertEquals(0.65f, point.y, 0.0001f)
    assertEquals(-4.0f, point.z, 0.0001f)
    assertEquals(Vector3f(), origin.relative(origin.x, origin.y))
}
```

- [ ] **Step 2: Verify RED**

Run native scene tests and Kotlin `RenderOriginTest`; expected compilation FAIL due to missing types.

- [ ] **Step 3: Implement origin math**

```cpp
#pragma once
#include <DirectXMath.h>

struct RenderOrigin {
    double x = 0.0;
    double y = 0.0;
    static RenderOrigin at(double x, double y) { return {x, y}; }
    DirectX::XMFLOAT3 relative(double absoluteX, double absoluteY, double height = 0.0) const {
        return {
            static_cast<float>((absoluteX - x) / 10.0),
            static_cast<float>(height),
            static_cast<float>(-(absoluteY - y) / 10.0),
        };
    }
};
```

```kotlin
data class RenderOrigin(val x: Double = 0.0, val y: Double = 0.0) {
    fun relative(absoluteX: Double, absoluteY: Double, height: Float = 0f): Vector3f = Vector3f(
        ((absoluteX - x) / SceneGeometry.WORLD_SCALE).toFloat(),
        height,
        (-(absoluteY - y) / SceneGeometry.WORLD_SCALE).toFloat(),
    )

    companion object { fun at(x: Double, y: Double) = RenderOrigin(x, y) }
}
```

Include `RenderOrigin.h` in native scene tests; no new native object file is needed because implementation is header-only.

- [ ] **Step 4: Verify GREEN**

Run: `JAVA_HOME="C:\Users\User\.jdks\ms-21.0.12.1" ./gradlew.bat :render-lwjgl:test --tests "*RenderOriginTest" --console=plain`

Run: `"/c/Program Files/CMake/bin/ctest.exe" --test-dir render-dx12/build -C Debug -R scene --output-on-failure`

Expected: PASS; legacy image remains unchanged because integration is deferred to the visibility plan.

- [ ] **Step 5: Commit**

```bash
git add render-dx12/src/scene/RenderOrigin.h render-dx12/tests/scene_tests.cpp render-dx12/CMakeLists.txt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderOrigin.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderOriginTest.kt
git commit -m "feat(render): add precise floating-origin math"
```

### Task 3: Deterministic 2000-Object Stress Scene and Honest Frame Stats

**Files:**
- Create: `render-dx12/src/scene/StressScene.h`
- Create: `render-dx12/src/scene/StressScene.cpp`
- Create: `render-dx12/src/render/RenderFrameStats.h`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StressScene.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderFrameStats.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StressSceneTest.kt`
- Modify: `render-dx12/src/main.cpp`
- Modify: `render-dx12/src/dx/Renderer.h`
- Modify: `render-dx12/src/dx/Renderer.cpp`
- Modify: `render-dx12/CMakeLists.txt`
- Modify: `render-dx12/tests/render_smoke.py`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/InstancedMesh.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/FrameBenchmark.kt`
- Modify: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/FrameBenchmarkTest.kt`
- Modify: `render-lwjgl/build.gradle.kts`

**Interfaces:**
- Produces C++: `void appendStressObjects(Snapshot&, int totalObjects)`; the final `ships + bodies == totalObjects`.
- Produces Kotlin: `StressScene.snapshot(totalObjects: Int, tick: Long = 30L): RenderSnapshot`.
- Produces both: `RenderFrameStats { candidates, drawnInstances, drawnTriangles, drawSubmissions }`.
- DX12 `Renderer::render` returns `RenderFrameStats` instead of `uint32_t`.
- CLI: `--demo-scene stress --stress-count 2000`.
- JVM: `-Doncraft.render.stress=2000`.

- [ ] **Step 1: Write failing deterministic/count/report tests**

```kotlin
@Test fun `stress scene is deterministic and exact sized`() {
    val first = StressScene.snapshot(2000)
    val second = StressScene.snapshot(2000)
    assertEquals(first, second)
    assertEquals(2000, first.ships.size + first.bodies.size)
    assertEquals(1, first.ships.count { it.player })
    require(StressScene.snapshot(1).ships.size + StressScene.snapshot(1).bodies.size == 1)
}
```

Add to `FrameBenchmarkTest`:

```kotlin
assertTrue(text.contains("candidates=2000"), text)
assertTrue(text.contains("drawnInstances=2000"), text)
assertTrue(text.contains("drawnTriangles=24000"), text)
assertTrue(text.contains("drawSubmissions=2"), text)
```

Extend `render_smoke.py` with a stress run requiring `instances=2000`, `candidates=2000`, nonzero triangles and `draws=2`.

- [ ] **Step 2: Verify RED**

Run the focused Kotlin tests and DX12 smoke stress command. Expected FAIL: stress options/stats are absent.

- [ ] **Step 3: Implement deterministic fixtures**

```cpp
void appendStressObjects(Snapshot& snapshot, int totalObjects) {
    if (totalObjects < 1) throw std::invalid_argument("stress count must be positive");
    int index = 0;
    while (static_cast<int>(snapshot.ships.size() + snapshot.bodies.size()) < totalObjects) {
        const double angle = index * 2.399963229728653;
        const double distance = 30.0 + 12.0 * std::sqrt(static_cast<double>(index));
        Ship ship;
        ship.id = "stress-ship-" + std::to_string(index);
        ship.position = {std::cos(angle) * distance, std::sin(angle) * distance};
        ship.heading = std::fmod(index * 37.0, 360.0);
        ship.hullHp = ship.maxHullHp = 100;
        snapshot.ships.push_back(std::move(ship));
        ++index;
        if (static_cast<int>(snapshot.ships.size() + snapshot.bodies.size()) >= totalObjects) break;
        Body body;
        body.id = "stress-body-" + std::to_string(index);
        body.kind = index % 5 == 0 ? "MOON" : "PLANET";
        body.position = {std::cos(-angle) * distance, std::sin(-angle) * distance};
        body.radius = 3.0 + static_cast<double>(index % 7);
        snapshot.bodies.push_back(std::move(body));
        ++index;
    }
}
```

Use the same golden-angle formula in Kotlin and construct required `RenderShip`/`RenderBody` fields explicitly. In `LwjglMain.kt`, `stressSnapshot = System.getProperty("oncraft.render.stress")?.toInt()?.let(StressScene::snapshot)` and `frameSnapshot = stressSnapshot ?: combatInput.snapshot`; pass that snapshot to combat/location/interaction presentation exactly as the network snapshot was passed before.

- [ ] **Step 4: Instrument actual draws and reuse OpenGL packing storage**

```kotlin
data class RenderFrameStats(
    val candidates: Int = 0,
    val drawnInstances: Int = 0,
    val drawnTriangles: Long = 0,
    val drawSubmissions: Int = 0,
)
```

`InstancedMesh.draw` returns `DrawStats(instances, triangles = indexCount / 3L * instances, submissions = 1)` and keeps a reusable `FloatArray`/direct buffer whose capacity grows geometrically; do not allocate `InstancePacker.pack` output every frame. `GlRenderer` sums measured body/ship draws into `lastFrameStats`; imported model triangle counts come from the loaded mesh index count, not an estimate.

DX12 accumulates the exact two `DrawIndexedInstanced` submissions and their triangle counts. `Renderer::render` and native `RenderFrameStats` use 64-bit triangle counts.

- [ ] **Step 5: Verify GREEN and run the first stress baseline**

Run: `JAVA_HOME="C:\Users\User\.jdks\ms-21.0.12.1" ./gradlew.bat :render-lwjgl:test --console=plain`

Run: `python render-dx12/tests/render_smoke.py`

Run: `render-dx12/build/Debug/oncraft-render-dx12.exe --demo-scene stress --stress-count 2000 --frames 600 --no-audio`

Expected: PASS and `instances=2000`; save the observed text for Task 5 documentation.

- [ ] **Step 6: Commit**

```bash
git add render-dx12 render-lwjgl
git commit -m "test(render): add deterministic stress scene and draw metrics"
```

### Task 4: DX12 Frame Slots Without Per-Present Full GPU Wait

**Files:**
- Modify: `render-dx12/src/dx/Renderer.cpp`
- Modify: `render-dx12/tests/render_smoke.py`

**Interfaces:**
- Consumes existing `kFrameCount = 2`, `frameIndex`, `nextFenceValue`, `fence`, `fenceEvent`.
- Adds internal `frameFenceValues[kFrameCount]`, `waitForFrameSlot(UINT)` and `signalFrameSlot(UINT)`.
- Keeps full `waitForGpu()` only for initialization, resize and shutdown.

- [ ] **Step 1: Add a failing scheduling assertion**

Require `render-features.txt` to contain `FRAME SCHEDULING slots=2 wait_after_present=0`. The old renderer lacks this line and waits after every present, so the assertion fails.

- [ ] **Step 2: Verify RED**

Run: `python render-dx12/tests/render_smoke.py`

Expected: FAIL on missing frame scheduling diagnostics.

- [ ] **Step 3: Implement slot fences**

```cpp
UINT64 frameFenceValues[kFrameCount] = {};

void waitForFrameSlot(UINT slot) {
    const UINT64 value = frameFenceValues[slot];
    if (value == 0 || fence->GetCompletedValue() >= value) return;
    check(fence->SetEventOnCompletion(value, fenceEvent), "SetEventOnCompletion(frame slot)");
    WaitForSingleObject(fenceEvent, INFINITE);
}

void signalFrameSlot(UINT slot) {
    const UINT64 value = nextFenceValue++;
    check(queue->Signal(fence.Get(), value), "Fence Signal(frame slot)");
    frameFenceValues[slot] = value;
}
```

At the start of `render`, call `waitForFrameSlot(frameIndex)` before resetting the slot allocator or writing its buffers. After `Present`, call `signalFrameSlot(frameIndex)` and then update `frameIndex = swapChain->GetCurrentBackBufferIndex()`. Remove the immediate `waitForGpu()`. Keep `waitForGpu()` in resize/shutdown. Emit the exact feature line from Step 1.

- [ ] **Step 4: Verify GREEN and stability**

Run: `python render-dx12/tests/render_smoke.py`

Run: `render-dx12/build/Debug/oncraft-render-dx12.exe --demo-scene stress --stress-count 2000 --frames 1200 --no-audio`

Expected: PASS, no device removal, no stale frame corruption and no `wait_after_present=1`.

- [ ] **Step 5: Commit**

```bash
git add render-dx12/src/dx/Renderer.cpp render-dx12/tests/render_smoke.py
git commit -m "perf(render-dx12): pipeline frames without present wait"
```

### Task 5: Default-Heap Static Meshes and Baseline Documentation

**Files:**
- Modify: `render-dx12/src/dx/Renderer.cpp`
- Modify: `render-dx12/tests/render_smoke.py`
- Modify: `docs/render-performance.md`
- Modify: `docs/render-backend-contract.md`

**Interfaces:**
- Changes native `uploadMesh` to record copies into default-heap vertex/index resources.
- Uses a temporary upload arena only during initialization; GPU mesh lifetime is independent of that arena.
- Produces feature diagnostics `MESH STORAGE heap=DEFAULT`.

- [ ] **Step 1: Add failing storage diagnostics assertion**

Require `MESH STORAGE heap=DEFAULT` in `render-features.txt`; current upload-heap implementation fails.

- [ ] **Step 2: Verify RED**

Run: `python render-dx12/tests/render_smoke.py`

Expected: FAIL on mesh storage diagnostics.

- [ ] **Step 3: Implement one-time staging upload**

Create each GPU resource with `D3D12_HEAP_TYPE_DEFAULT`, initial state `COPY_DEST` and matching byte size. Create temporary upload buffers with `D3D12_HEAP_TYPE_UPLOAD`, copy mesh data into them, record `CopyBufferRegion` into the initialization command list, transition both resources to `GENERIC_READ`, execute once and call the initialization-only `waitForGpu()` before releasing staging resources. Set views from the default-heap resource GPU addresses.

Do not map a default-heap resource and do not retain per-frame staging buffers for static meshes.

- [ ] **Step 4: Run all foundation verification**

Run: `JAVA_HOME="C:\Users\User\.jdks\ms-21.0.12.1" ./gradlew.bat :render-lwjgl:test --console=plain`

Run: `"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug && "/c/Program Files/CMake/bin/ctest.exe" --test-dir render-dx12/build -C Debug --output-on-failure`

Run: `python render-dx12/tests/render_smoke.py && python render-dx12/tests/star_motion_stability.py`

Run: `python render-dx12/tests/sky_visual_compare.py --mode layered --label gpu-foundation`

Expected: all PASS; layered RGB difference remains within the existing `0.25` threshold.

- [ ] **Step 5: Record measured baseline and review portability**

Create `docs/render-performance.md` with exact commands, GPU/driver, resolution, scene, warmup, frame count and the observed average/p95/draw/triangle values. Separate measured values from targets. Document that the next plan adds OpenGL 4.6/DX12 compute visibility, while DX11/Vulkan/WebGL remain future implementations of the same records.

Run: `git diff --check && git status --short`

Expected: no whitespace errors and only intended files.

- [ ] **Step 6: Commit**

```bash
git add docs/render-performance.md docs/render-backend-contract.md render-dx12/src/dx/Renderer.cpp render-dx12/tests/render_smoke.py
git commit -m "perf(render-dx12): store static meshes on GPU default heap"
```

## Foundation Exit Gate

- Both test suites pass and the legacy visual comparison passes.
- Stress scene contains exactly 2000 deterministic objects in both clients.
- Reports contain measured candidates, instances, triangles and draw submissions.
- DX12 performs no full GPU wait after `Present`.
- Static DX12 meshes reside in default heaps.
- Backend-neutral docs leave DX11/Vulkan/WebGL extension points without adding stubs.
- The next implementation plan can begin compute culling without changing stress fixtures or report semantics.
