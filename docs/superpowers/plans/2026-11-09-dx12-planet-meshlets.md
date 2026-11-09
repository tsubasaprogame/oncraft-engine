# DX12 Planet 100K and Meshlet Rendering Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Render the existing PLANET snapshot as exactly 100,000 triangles through legacy, indexed-indirect and a hardware-verified DX12 mesh-shader path, with honest fallback and reproducible stress evidence.

**Architecture:** `MeshFactory` owns the deterministic 250×200 sphere; a backend-neutral `MeshletBuilder` vendors meshoptimizer v1.3 and validates all offsets, indices and bounds. `MeshShaderRenderer` owns DXC-compiled amplification/mesh shaders, meshlet resources, indirect dispatch and deferred counters. `Renderer` selects this path only for a single PLANET body with GPU pipeline, occlusion and LOD disabled; all other scenes retain their current path.

**Tech Stack:** C++17, DirectX 12 Shader Model 6.5, meshoptimizer v1.3 (MIT), DXC/DXIL from Windows SDK 10.0.26100.0, CTest, Python 3 integration tests, Pillow image comparison.

## Global Constraints

- Stay on branch `dx12-render-client`; do not modify gameplay, save, network or UI contracts.
- Preserve `legacy` and the existing GPU indexed-indirect path. DX11/Vulkan/WebGL remain future backends without fake stubs.
- Mesh shaders activate only when `D3D12_FEATURE_D3D12_OPTIONS7.MeshShaderTier >= D3D12_MESH_SHADER_TIER_1` and the mesh PSO/resources are ready.
- `--mesh-shaders auto|on|off`: `on` reports an explicit fallback if unsupported; it never pretends mesh shaders ran.
- First mesh-shader scope is exactly `--demo-scene planet --pipeline gpu --gpu-occlusion off --gpu-lod off`. Requested occlusion/LOD produce a reported indexed fallback.
- Counters are read only after the corresponding two-frame-slot fence; no synchronous GPU wait for statistics.
- Every meshlet has at most 64 unique vertices and 124 triangles; local indices are stored as `uint32_t` for simple SRV access.
- Benchmark numbers must be fresh, single-run unless explicitly labelled median, at 1920×1080 with the same camera, seed and sky.
- No background renderer processes and no push without a new explicit user command.

---

### Task 1: Exact Planet Geometry and Backend-Neutral Meshlets

**Files:**
- Create: `render-dx12/third_party/meshoptimizer/` (required `src/*.cpp`, `src/meshoptimizer.h`, `LICENSE.md` from tag v1.3)
- Create: `render-dx12/src/render/MeshletBuilder.h`
- Create: `render-dx12/src/render/MeshletBuilder.cpp`
- Create: `render-dx12/tests/meshlet_tests.cpp`
- Modify: `render-dx12/src/scene/MeshFactory.h`
- Modify: `render-dx12/src/scene/MeshFactory.cpp`
- Modify: `render-dx12/CMakeLists.txt`

**Interfaces:**
- Consumes: existing `Mesh { std::vector<MeshVertex> vertices; std::vector<std::uint32_t> indices; }`.
- Produces: `Mesh MeshFactory::createPlanet100K()` and `MeshletMesh buildMeshlets(const Mesh&, std::size_t maxVertices = 64, std::size_t maxTriangles = 124)`.
- Produces: `MeshletMesh` containing meshlet descriptors, global vertex remap, packed local `uint32_t` triangle indices and source triangle count.

- [ ] **Step 1: Vendor the pinned dependency**

Fetch tag `v1.3` (`9e1f07b159d3cb777f1c67ed31fc11fd117986f4`) into a build-only shallow clone, copy the required implementation/header and `LICENSE.md` into `render-dx12/third_party/meshoptimizer`, and never add the nested `.git`. Verify the license and pinned provenance are present.

- [ ] **Step 2: Write failing geometry/meshlet tests**

The new CTest executable must assert:

```cpp
const Mesh planet = MeshFactory::createPlanet100K();
expect(planet.vertices.size() == 50451, "planet vertex count");
expect(planet.indices.size() == 300000, "planet index count");
const MeshletMesh built = buildMeshlets(planet);
expect(built.sourceTriangleCount == 100000, "source triangles");
std::size_t totalTriangles = 0;
for (const Meshlet& m : built.meshlets) {
    expect(m.vertexCount <= 64 && m.triangleCount <= 124, "meshlet limits");
    expect(m.vertexOffset + m.vertexCount <= built.vertices.size(), "vertex range");
    expect(m.triangleOffset + m.triangleCount * 3 <= built.triangles.size(), "triangle range");
    expect(std::isfinite(m.bounds.radius) && m.bounds.radius >= 0.0f, "finite bounds");
    totalTriangles += m.triangleCount;
    for (std::size_t i = 0; i < m.triangleCount * 3; ++i) {
        const std::uint32_t local = built.triangles[m.triangleOffset + i];
        expect(local < m.vertexCount, "local index");
        expect(built.vertices[m.vertexOffset + local] < planet.vertices.size(), "global index");
    }
}
expect(totalTriangles == planet.indices.size() / 3, "no lost or duplicated triangles");
```

Also compare every reconstructed triangle's three global indices with the source mesh in meshlet order. Add invalid-argument tests for zero limits, non-triangle index counts and out-of-range source indices.

- [ ] **Step 3: Run the new test and verify RED**

Run: `"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug --target oncraft-dx12-meshlet-tests`

Expected: compilation fails because `createPlanet100K`, `MeshletBuilder.h` and `buildMeshlets` do not yet exist. Do not implement before observing this failure.

- [ ] **Step 4: Implement the minimal geometry and builder**

Add `Mesh createPlanet100K();` implemented as `return createSphere(250, 200);`. Implement meshoptimizer scan (`meshopt_buildMeshletsBound`), bounded meshlet allocation, `meshopt_buildMeshlets`, `meshopt_computeMeshletBounds`, and conversion from byte-local triangle indices to `uint32_t`. Validate limits against meshoptimizer's maxima, reject malformed source indices and calculate cone data from `MeshVertex::normal`. Keep the public layout:

```cpp
struct MeshletBounds {
    DirectX::XMFLOAT3 center;
    float radius;
    DirectX::XMFLOAT3 coneApex;
    DirectX::XMFLOAT3 coneAxis;
    float coneCutoff;
};
struct Meshlet {
    std::uint32_t vertexOffset, triangleOffset, vertexCount, triangleCount;
    MeshletBounds bounds;
};
struct MeshletMesh {
    std::vector<Meshlet> meshlets;
    std::vector<std::uint32_t> vertices, triangles;
    std::size_t sourceTriangleCount;
};
```

- [ ] **Step 5: Build and run focused then full native tests**

Run: `"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug`

Run: `"/c/Program Files/CMake/bin/ctest.exe" --test-dir render-dx12/build -C Debug --output-on-failure`

Expected: meshlet test passes exact counts, all prior CTest tests remain green.

---

### Task 2: Hardware-Probed DX12 Mesh-Shader Renderer and Honest Statistics

**Files:**
- Create: `render-dx12/shaders/meshlet.hlsl`
- Create: `render-dx12/src/dx/MeshShaderRenderer.h`
- Create: `render-dx12/src/dx/MeshShaderRenderer.cpp`
- Modify: `render-dx12/src/render/RenderFrameStats.h`
- Modify: `render-dx12/src/dx/Renderer.h`
- Modify: `render-dx12/src/dx/Renderer.cpp`
- Modify: `render-dx12/src/main.cpp`
- Modify: `render-dx12/CMakeLists.txt`

**Interfaces:**
- Consumes: `MeshletMesh`, existing `InstanceData`, view-projection matrix, eye, existing SceneConstants b0 and frame slot.
- Produces: `MeshShaderMode { Auto, On, Off }` parsed from CLI.
- Produces: `MeshShaderRenderer::supported()`, `ready()`, `active()`, `fallbackReason()`, `record(...)`, `copyCompleted(...)`, `readCompleted(...)`.
- Produces stats fields `meshShaders`, `meshletsTested`, `meshletsDrawn`, `meshletTriangles`, `meshletFallbackReason`, `meshletReadbackAge`.

- [ ] **Step 1: Add failing CLI/statistics integration test**

Create a preliminary `render-dx12/tests/planet_meshlet_stress.py` which invokes `--demo-scene planet --pipeline gpu --gpu-occlusion off --gpu-lod off --mesh-shaders auto --frames 120` and requires JSON keys:

```python
for key in ("mesh_shaders", "meshlets_tested", "meshlets_drawn",
            "meshlet_triangles", "meshlet_fallback_reason", "meshlet_readback_age"):
    assert key in data, (key, data)
assert data["meshlets_tested"] > 0
assert data["meshlet_fallback_reason"] in ("", "unsupported", "occlusion_or_lod", "disabled", "initialization_failed")
```

Run the test before Task 2 implementation and expect argument rejection or missing JSON fields.

- [ ] **Step 2: Probe hardware before selecting the path**

After device creation, use:

```cpp
D3D12_FEATURE_DATA_D3D12_OPTIONS7 options7 = {};
const bool supported = SUCCEEDED(device->CheckFeatureSupport(
    D3D12_FEATURE_D3D12_OPTIONS7, &options7, sizeof(options7))) &&
    options7.MeshShaderTier >= D3D12_MESH_SHADER_TIER_1;
```

Write `MESH SHADERS supported=0|1 ready=0|1 active=0|1 fallback=<reason>` into `render-features.txt`. `off` means disabled; `auto` means use if supported and initialization succeeds; `on` means request and still report a truthful fallback instead of crashing or silently claiming success.

- [ ] **Step 3: Compile AS/MS/PS using DXC, not D3DCompileFromFile**

Add a DXC helper using `DxcCreateInstance`, `IDxcCompiler3::Compile`, `-T as_6_5`, `-T ms_6_5`, `-T ps_6_5`, `-E ASMain/MSMain/PSMain` and DXIL signing through the SDK `dxil.dll`. Cache by source timestamp and fail with full DXC diagnostics. Add SDK include/lib discovery to CMake and link `dxcompiler`; do not require a machine-wide environment variable.

- [ ] **Step 4: Define the GPU contract and resource ownership**

Use a 64-byte `GpuMeshlet` (`center/radius`, `coneApex/coneCutoff`, `coneAxis/vertexOffset`, `triangleOffset/vertexCount/triangleCount/padding`) with a C++ `static_assert`. Own default-heap source vertices, meshlets, remap and local-index buffers plus per-slot counter UAV/readback and upload constants. Upload staging remains alive until the existing initialization fence completes.

Root bindings are b0 SceneConstants, b1 MeshletConstants (six frustum planes, eye and padding), t0 MeshVertex, t1 GpuMeshlet, t2 remap, t3 local indices, t4 InstanceData and u0 per-group counters. Create a `D3D12_DISPATCH_MESH_ARGUMENTS` command signature and a pipeline-state-stream PSO with reversed-Z `GREATER_EQUAL`, solid fill, clockwise rasterization matching `gpuPipeline` and no input layout.

- [ ] **Step 5: Implement cluster culling and real ExecuteIndirect**

AS uses 64 threads, one meshlet per lane, a groupshared payload containing count and IDs[64], sphere/frustum tests with world-uniform scale, conservative cone culling and `DispatchMesh(count, 1, 1, payload)`. MS uses 64 threads, `vertices(64)` and `primitives(124)`, transforms through the same world/normal/color contract as `instanced.hlsl`, and loops triangle output by 64 threads. The draw call is `ID3D12GraphicsCommandList6::ExecuteIndirect`, not a direct `DispatchMesh` shortcut.

Counters contain tested meshlets, visible meshlets and visible triangles per AS group. Record UAV barriers and copy to the current frame slot readback. Sum only fenced slots; expose readback age and leave zero/unavailable before the first completed sample rather than blocking.

- [ ] **Step 6: Build and run the hardware smoke**

Run: `"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug`

Run: `python render-dx12/tests/planet_meshlet_stress.py`

Expected: executable builds, JSON distinguishes active mesh shaders from fallback, no debug-device error, and the planet remains visible. If PSO/shader initialization fails, fix the implementation rather than changing the probe result.

---

### Task 3: Planet Integration, Visual Parity, Stress and Benchmarks

**Files:**
- Modify: `render-dx12/src/dx/Renderer.cpp`
- Modify: `render-dx12/src/main.cpp`
- Modify: `render-dx12/tests/planet_meshlet_stress.py`
- Modify: `render-dx12/tests/render_smoke.py`
- Modify: `docs/render-performance.md`

**Interfaces:**
- Consumes: Task 1 `createPlanet100K/buildMeshlets` and Task 2 `MeshShaderRenderer` API.
- Produces: identical PLANET geometry in legacy/indexed/mesh modes and machine-readable stress/benchmark JSON.

- [ ] **Step 1: Integrate exactly one active body path**

Upload `planet100K` and build its meshlets during initialization. For `snapshot->location.kind == "PLANET"`, select the high-detail body mesh in legacy and indexed modes. When mesh mode is active and exactly one selected body exists, submit that body through `MeshShaderRenderer` and exclude it from old body indirect draws; never double-render or double-count it. Occlusion/LOD requests select indexed mode with `occlusion_or_lod`. Other locations and stress scenes keep existing meshes and behavior.

- [ ] **Step 2: Complete the stress assertions**

Test exact 100K legacy/indexed fallback, supported/ready/active/fallback diagnostics, positive tested counts, counter consistency, no synchronous readback, readback age normally one, and absence of an empty frame. Capture static indexed and mesh images at 1920×1080, compare RGB with a documented tight tolerance, then rotate the camera and move the planet outside the frustum. Assert outside-frustum `meshlets_drawn == 0` after a completed readback and no NaN/crash. Add a camera-motion loop ensuring readback invariants on every measured frame.

- [ ] **Step 3: Fix any parity/culling regression through a failing test**

If mesh and indexed captures differ beyond the tolerance, preserve the failing capture/test first. Check frustum-plane handedness, cone transform, local-index packing, group ID payload selection, normal matrix and winding. Do not hide the discrepancy by removing image assertions or unconditionally disabling cone culling.

- [ ] **Step 4: Run the complete regression suite**

Run:

```bash
"/c/Program Files/CMake/bin/ctest.exe" --test-dir render-dx12/build -C Debug --output-on-failure
python render-dx12/tests/render_smoke.py
python render-dx12/tests/gpu_lod_stress.py
python render-dx12/tests/gpu_occlusion_stress.py
python render-dx12/tests/planet_meshlet_stress.py
python render-dx12/tests/layered_motion_invariants.py
python render-dx12/tests/star_motion_stability.py
python render-dx12/tests/gpu_lod_stress.py
python render-dx12/tests/gpu_occlusion_stress.py
```

Expected: all pass with no orphaned renderer process.

- [ ] **Step 5: Measure and document only observed results**

Run separate 2-second warmup + 10-second measurement jobs for legacy, indexed and mesh-auto at 1920×1080 with fixed camera/seed/sky. Store `planet-legacy-1080.json`, `planet-indexed-1080.json`, `planet-mesh-1080.json` and representative PNGs under `render-dx12/build`. Document FPS, GPU time, active/fallback state, meshlets tested/drawn/triangles, culling outcome and single-run methodology. Do not claim a speedup unless measured.

- [ ] **Step 6: Review and commit**

Run `git diff --check`, inspect `git status --short` and the complete diff for contract or legacy regressions. Commit only Task 1–3 source, shader, dependency/license, test and documentation files:

```bash
git commit -m "feat(render-dx12): add meshlet planet rendering"
```

Do not commit build outputs or push.
