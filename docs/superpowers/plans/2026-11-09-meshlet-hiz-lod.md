# Meshlet Hi-Z and GPU LOD Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Keep the hardware PLANET mesh-shader path active with two-phase Hi-Z occlusion and GPU-selected LOD0/LOD1/impostor representations.

**Architecture:** `MeshShaderRenderer` packs three meshlet representations, selects one in a one-thread GPU pass, and performs early/rejected-late amplification against the existing `GpuVisibility` Hi-Z pyramid. `Renderer` owns pass ordering and depth-pyramid builds; no CPU selection or synchronous statistics readback is introduced.

**Tech Stack:** C++17, DirectX 12 Shader Model 6.5, DXC, HLSL compute/amplification/mesh shaders, CTest, Python 3, Pillow.

## Global Constraints

- Stay on `dx12-render-client`; preserve legacy and `--mesh-shaders off` indexed PLANET rendering.
- SPACE ship batches and non-PLANET scenes retain their current indexed renderer.
- Use existing Hi-Z thresholds, reversed-Z comparison and LOD hysteresis; do not add a second depth pyramid.
- Early and late GPU constants must be separate per frame slot; no CPU write may overwrite an unsubmitted earlier pass.
- No synchronous GPU wait for selection or statistics; readback remains two-frame-slot deferred.
- Do not commit or push in this task. Leave source and reports for user review.
- After the 2026-11-09 `dxgmms2.sys` bugcheck, never create a D3D12 device on the host for this work. Run renderer acceptance only through `sandbox/oncraft-warp.wsb` with vGPU/networking disabled and `--adapter warp`; host-safe work is limited to compilation and static/CPU checks.
- Do not enable Windows components or reboot the host. If Windows Sandbox is unavailable, leave runtime verification explicitly blocked.
- Stop every renderer process after acceptance.

---

### Task 1: Failing Hardware Acceptance and Motion Fixture

**Files:**
- Create: `render-dx12/tests/planet_meshlet_hiz_lod_stress.py`
- Modify: `render-dx12/src/main.cpp`
- Test: `render-dx12/tests/planet_meshlet_stress.py`

**Interfaces:**
- Consumes: existing `--demo-scene planet`, `--gpu-occlusion`, `--gpu-lod`, `--mesh-shaders` and benchmark JSON.
- Produces: `--demo-scene planet-motion`; JSON fields `meshlets_early_drawn`, `meshlets_late_drawn`, `meshlets_occluded`, `meshlet_representation`, `peak_meshlet_late_restored`.

- [ ] **Step 1: Add the failing acceptance runner**

Create a runner whose core assertion is:

```python
def assert_active(data, passes):
    assert data["mesh_shaders"] is True, data
    assert data["meshlet_fallback_reason"] == "", data
    assert data["indirect_commands"] == passes, data
    assert data["draw_submissions"] == passes, data
    assert data["synchronous_readback"] is False, data
    assert 0 < data["meshlet_readback_age"] <= 2, data
    assert data["meshlet_readback_failures"] == 0, data
    assert data["meshlet_counter_failures"] == 0, data
    assert data["drawn_triangles"] == data["meshlet_triangles"], data
```

Run near/medium/far at 1280×720 with distances 25/120/250 and LOD on. Require representations 0/1/2, representation counters summing to `drawn_instances`, and far output of two triangles. Run `planet-motion` for 240 frames with occlusion and LOD enabled; require representation mask 7, nonzero `peak_meshlet_late_restored`, and zero per-frame failures.

- [ ] **Step 2: Verify RED**

Run: `python render-dx12/tests/planet_meshlet_hiz_lod_stress.py`

Expected: existing JSON reports `mesh_shaders=false` and `meshlet_fallback_reason=occlusion_or_lod`; new detailed fields are absent.

- [ ] **Step 3: Add the deterministic motion fixture**

Recognize `planet-motion` in the existing `demoScene` parser and give it PLANET location semantics alongside `planet`. In the frame loop use:

```cpp
if (demoScene == "planet-motion") {
    constexpr float pi = 3.14159265358979323846f;
    camera.yaw = cameraYaw + static_cast<float>(framesRendered) * 0.045f;
    camera.distance = 137.5f - 112.5f * std::cos(framesRendered * 2.0f * pi / 120.0f);
}
```

Add per-frame peak tracking and the five JSON fields. Keep all existing fields unchanged.

---

### Task 2: Packed Representations and GPU LOD Selection

**Files:**
- Modify: `render-dx12/src/dx/MeshShaderRenderer.h`
- Modify: `render-dx12/src/dx/MeshShaderRenderer.cpp`
- Modify: `render-dx12/shaders/meshlet.hlsl`
- Modify: `render-dx12/src/dx/Renderer.cpp`

**Interfaces:**
- Produces:

```cpp
struct MeshletLodInput {
    const Mesh* mesh = nullptr;
    const MeshletMesh* meshlets = nullptr;
    std::uint32_t representation = 0;
};
struct MeshletFrame {
    UINT slot = 0;
    ID3D12Resource* sceneConstants = nullptr;
    ID3D12Resource* instanceBuffer = nullptr;
    DirectX::XMMATRIX viewProjection;
    DirectX::XMFLOAT3 eye = {};
    DirectX::XMFLOAT3 forward = {0.0f, 0.0f, -1.0f};
    float projectionScaleY = 1.7320508f;
    UINT width = 1;
    UINT height = 1;
    UINT hiZMipCount = 1;
    bool occlusionEnabled = false;
    bool lodEnabled = false;
    ID3D12DescriptorHeap* hiZHeap = nullptr;
    D3D12_GPU_DESCRIPTOR_HANDLE hiZDescriptor = {};
};
```

- Produces: `initialize(..., const std::vector<MeshletLodInput>&, ...)`, `recordEarly(...)`, `recordLate(...)`, `copyCompleted(...)`.

- [ ] **Step 1: Keep the acceptance failure focused on missing implementation**

Run Task 1 again after adding only API declarations. Expected: build fails until the corresponding definitions and Renderer call sites are supplied; no test expectation is relaxed.

- [ ] **Step 2: Pack LOD0, LOD1 and impostor resources**

In Renderer initialization build meshlets for `createPlanet100K()`, `createSphere(12, 6)` and `createQuad()` and pass them in that order. In `MeshShaderRenderer`, concatenate source vertices and each remap after adding the source-vertex base. Adjust each descriptor's packed vertex/triangle offsets and store its representation in the former padding field. Record `firstMeshlets[3]` and `meshletCounts[3]`; retain `meshletCount()` as the LOD0 count for existing diagnostics.

- [ ] **Step 3: Implement one-thread GPU selection**

Add this HLSL selection logic and call it from `CSMain` with one thread:

```hlsl
uint selectRepresentation(float pixels, uint previous)
{
    if (previous == 0)
    {
        if (pixels < 32.0) return 2;
        if (pixels < 160.0) return 1;
        return 0;
    }
    if (previous == 1)
    {
        if (pixels > 180.0) return 0;
        if (pixels < 32.0) return 2;
        return 1;
    }
    if (pixels > 180.0) return 0;
    if (pixels > 40.0) return 1;
    return 2;
}
```

Compute pixels as `radius * projectionScaleY * height / max(clip.w, 0.001)`. Force representation zero when LOD is disabled. Otherwise read/write the single history element and reset `selection[0].rejectedCount`. Add a UAV barrier before amplification.

- [ ] **Step 4: Render every representation through MS/PS**

Filter AS lanes by the selected `[firstMeshlet, meshletCount)` range. For representations 0/1 preserve existing sphere transforms. For representation 2 use `cameraRight/cameraUp`, world translation and maximum world-axis scale exactly as `VSImpostor`; output source XY as UV, skip cone rejection and use the disk discard/spherical-normal equations from `PSImpostor`.

- [ ] **Step 5: Build and check LOD endpoints**

Run the Debug build and acceptance runner. Expected: all three representations report active mesh shaders, medium/far no longer use indexed indirect, far draws two triangles, and original LOD-off parity remains intact.

---

### Task 3: Two-Phase Meshlet Hi-Z

**Files:**
- Modify: `render-dx12/src/dx/GpuVisibility.h`
- Modify: `render-dx12/src/dx/GpuVisibility.cpp`
- Modify: `render-dx12/src/dx/MeshShaderRenderer.h`
- Modify: `render-dx12/src/dx/MeshShaderRenderer.cpp`
- Modify: `render-dx12/shaders/meshlet.hlsl`
- Modify: `render-dx12/src/dx/Renderer.cpp`

**Interfaces:**
- Produces `GpuVisibility::hiZHeap()`, `GpuVisibility::hiZDescriptor()`, `GpuVisibility::historyValid()` and `GpuVisibility::setHistoryValid(bool)`.
- Consumes `MeshletFrame` from Task 2.

- [ ] **Step 1: Expose borrowed Hi-Z state without transferring ownership**

Return the existing descriptor heap and `gpuDescriptor(1)` through const accessors. History invalidation remains in `GpuVisibility`; mesh mode marks history valid only after its final pyramid build.

- [ ] **Step 2: Add separate early/late resources and a Hi-Z root binding**

Use per-slot arrays `[2]` for constants, counters and indirect arguments. Extend the root signature with a `Texture2D<float>` descriptor table at `t5`, point sampler `s0`, selection/history UAVs and rejected-ID UAV. Store both counter regions in one deferred readback allocation.

- [ ] **Step 3: Implement conservative meshlet rejection**

Port `occludedByHiZ` from `visibility_cull.hlsl` without changing its comparison or mip calculation. For LOD0/1 use transformed meshlet bounds; for the impostor use whole-object center/radius. Early AS appends rejected global IDs and increments per-group occlusion counters. Late AS reads only `rejected[lane]`, tests against current depth and never appends.

- [ ] **Step 4: Order Renderer passes**

Record early mesh work, build Hi-Z, record late mesh work, build Hi-Z again, then copy both counter regions. With occlusion disabled, skip both Hi-Z builds and late drawing and report one indirect submission. With occlusion enabled, report two.

- [ ] **Step 5: Verify motion and empty-frustum behavior**

Run the new acceptance test and `planet_meshlet_stress.py`. Expected: previous-depth rejection and late restoration are nonzero during `planet-motion`; outside-frustum still produces zero draws/triangles; readback age stays within two frames and no debug-device error occurs.

---

### Task 4: Regression, Visual Evidence and Benchmarks

**Files:**
- Modify: `docs/render-performance.md`
- Create under ignored build output: `render-dx12/build/planet-meshlet-hiz-lod-report.json`
- Create under ignored build output: `render-dx12/build/planet-meshlet-lod-comparison.png`

**Interfaces:**
- Consumes completed hardware counters and captures from Tasks 1–3.

- [ ] **Step 1: Capture all representations**

Capture near/medium/far at identical viewport and lighting. Assemble a labeled comparison and reject blank, white or missing geometry. Preserve the original indexed/mesh no-LOD comparison unchanged.

- [ ] **Step 2: Run complete regression**

Build without creating a D3D12 device, then run the static host-safe checks:

```bash
"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug
python render-dx12/tests/meshlet_root_binding_tests.py
python sandbox/tests/test_sandbox_contract.py
```

Run renderer and CTest regression only inside Windows Sandbox through `sandbox/oncraft-warp.wsb`. The sandbox launcher must first run the static guard, then `planet_meshlet_hiz_lod_stress.py`; add the remaining suites to that isolated runner only with the same Sandbox/WARP guard. Never execute the former host GPU command list.

Expected: build and static checks exit 0 on the host. Runtime results remain unverified until fresh Sandbox output exists; unsupported WARP mesh shaders are recorded as a limitation, not bypassed on hardware.

- [ ] **Step 3: Measure fixed-camera 1080p jobs**

For LOD off/on and occlusion off/on run separate two-second warmup plus ten-second measurement jobs with the same camera and default sky. Record FPS, frame p95, CPU prepare, GPU total/early/Hi-Z/late timings, selected representation, drawn meshlets and triangles. Label all figures as Debug single runs.

- [ ] **Step 4: Review without committing**

Run `git diff --check`, inspect status and the complete diff, verify no build output is staged, and confirm no `oncraft-render-dx12.exe` process remains. Report the new capability, measured costs, visual comparison and any remaining multi-entity limitation. Do not commit or push.
