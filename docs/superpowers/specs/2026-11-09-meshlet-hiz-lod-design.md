# Meshlet Hi-Z and GPU LOD Design

**Date:** 2026-11-09  
**Status:** Approved implementation direction from the preceding GPU-driven planet milestone  
**Target:** RX 9070 XT, DirectX 12 Shader Model 6.5

## Goal and scope

Remove the `occlusion_or_lod` fallback from the existing hardware mesh-shader PLANET path. A planet must remain on amplification/mesh shaders when previous-depth occlusion and GPU LOD are enabled, including medium-detail and impostor representations.

This change does not convert SPACE ship batches or arbitrary multi-body scenes to mesh shaders. Those scenes retain the existing indexed compute/Hi-Z/LOD implementation. Legacy rendering and indexed PLANET rendering remain available through `--mesh-shaders off` for comparison and compatibility.

## Alternatives considered

1. **Single-pass meshlet occlusion with CPU-selected LOD.** Smallest change, but previous-depth rejection without a late pass loses newly visible geometry. CPU LOD would also require synchronous readback or diverge from the existing GPU-selection contract. Rejected.
2. **Two-phase meshlet visibility with GPU LOD and a mesh-shader impostor.** Reuses the existing Hi-Z pyramid, preserves conservative disocclusion recovery and keeps every PLANET representation in the mesh-shader pipeline. Selected.
3. **General multi-entity meshlet scene renderer.** Would replace all body/ship indexed batches at once, but requires a new object/meshlet indirection format, per-instance payload capacity and broader content changes. Deferred as a separate migration.

## Architecture

### Packed planet representations

`MeshShaderRenderer` receives three backend-neutral inputs at initialization:

- LOD0: `createPlanet100K()` and its existing 1064 meshlets;
- LOD1: `createSphere(12, 6)` and its meshlets;
- impostor: `createQuad()` and one meshlet.

The renderer packs source vertices, global vertex remaps, local triangle indices and meshlet descriptors into shared GPU buffers. Each descriptor carries a representation index in the former padding field. Constants contain the first meshlet and count for each representation. The source triangle counts and local indices remain unchanged.

The impostor uses the existing camera-facing disk equations from `impostor.hlsl`, ported to the mesh and pixel shader entry points. Cone culling is skipped for the camera-facing impostor. Its pixel shader discards outside the disk and evaluates the same synthetic spherical normal and lighting as the indexed impostor.

### GPU LOD selection

A one-thread compute entry in `meshlet.hlsl` runs before early meshlet culling. It computes the whole planet's projected diameter from its bounding radius, view depth, projection scale and viewport height. It calls the same thresholds and hysteresis as `selectRepresentation`:

- LOD0 at high pixel coverage;
- LOD1 below the medium threshold, with the existing 160/180-pixel hysteresis;
- impostor below the far threshold, with the existing 32/40-pixel hysteresis.

The previous representation lives in a small GPU history buffer. The compute pass writes the current representation and resets the rejected-meshlet count. No selection result is read by the CPU. With LOD disabled, selection is forced to LOD0 without depending on stale history.

### Two-phase Hi-Z visibility

`GpuVisibility` exposes its existing Hi-Z descriptor heap, pyramid SRV and history state. It remains the sole owner of depth-pyramid construction and resource transitions.

The mesh-shader path records:

1. LOD selection and early amplification against the previous frame's Hi-Z, when camera/system continuity permits it;
2. early `ExecuteIndirect` mesh drawing;
3. existing `recordBuildHiZ`;
4. late amplification over only the rejected meshlet IDs, using the freshly built pyramid;
5. late `ExecuteIndirect` mesh drawing and a final `recordBuildHiZ`.

Early and late passes use separate per-frame constant, counter and indirect-argument storage. CPU writes for a late pass therefore cannot overwrite constants still needed by the early GPU pass. No synchronous fence or statistics wait is added.

Frustum and conservative cone rejection happen before Hi-Z sampling. Hi-Z uses the same reversed-Z comparison, projected-radius mip selection and five-sample footprint as `visibility_cull.hlsl`. A rejected list contains global packed meshlet IDs. The late pass tests only those IDs and never appends new rejections.

### Statistics and ownership

Per-group counters are copied after early and late drawing into the existing two-slot deferred readback. `CompletedMeshlets` additionally reports early/late drawn counts, occluded meshlets and the selected representation.

Object-level frame statistics remain comparable with indexed rendering:

- `drawn_instances` is zero or one for the selected planet;
- exactly one of `lod0_instances`, `lod1_instances`, `impostor_instances` is one when geometry is drawn;
- `occlusion_culled` is one only when the whole planet remains hidden;
- `late_restored` is one when an initially hidden planet is restored by the late pass;
- new meshlet-specific counters expose early/late and occlusion details without redefining old fields.

`mesh_shaders` stays true with occlusion and LOD enabled. `meshlet_fallback_reason` remains empty while the hardware path is active. `--mesh-shaders off` continues to select indexed indirect rendering.

## Error handling and compatibility

- Unsupported mesh shaders retain the existing `unsupported` fallback.
- `--mesh-shaders off` retains exact legacy/indexed geometry and statistics.
- Camera cuts, system changes and pipeline transitions invalidate previous-depth history; the first frame draws conservatively without previous-depth rejection.
- Empty late lists produce zero late triangles and no invalid payload access.
- Impostor selection produces one camera-facing meshlet and two triangles; it does not invoke the old indexed impostor pipeline.
- Existing non-PLANET scenes are untouched.

## Acceptance tests

A new `planet_meshlet_hiz_lod_stress.py` must run only inside Windows Sandbox with vGPU and networking disabled, using the explicit `--adapter warp` renderer path. Host GPU execution is not authorized. If WARP lacks mesh-shader tier 1, the runtime result is a documented limitation rather than permission to retry on the host adapter. The acceptance contract requires:

1. Baseline LOD-off parity with the existing 1064/514/47845 result and no fallback.
2. LOD-enabled near, medium and far camera positions selecting LOD0, LOD1 and impostor respectively, with representation counters summing to visible instances.
3. A threshold-crossing camera sequence observing all three representations without per-frame counter/readback failures.
4. A rapid orbital-camera sequence where previous-depth rejection is exercised and newly visible meshlets are restored by the late pass, with mesh shaders active throughout. Whole-object indexed occlusion remains covered by the existing occlusion suite.
5. Full-frustum rejection producing zero drawn instances and zero triangles.
6. No synchronous readback, bounded readback age and one submission per active early/late mesh pass.
7. Visual checks for the medium sphere and camera-facing impostor, plus preservation of the original no-occlusion/no-LOD parity capture.
8. Existing CTest, render, indexed Hi-Z/LOD and sky suites remaining green.

Benchmarks will use the same Debug 1920×1080 fixed-camera methodology as the previous milestone. Results will be reported separately for occlusion and LOD; no universal GPU-time improvement will be claimed without fresh evidence.
