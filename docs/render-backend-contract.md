# Backend-neutral render contract

## Pipeline selection

The native DX12 and Kotlin OpenGL clients expose the same logical modes: `auto`, `gpu`, and `legacy`.

- `legacy` always retains the existing renderer.
- `auto` selects GPU-driven rendering only when the backend supports compute dispatch and indexed indirect drawing, and the scene contains at least 256 candidates.
- `gpu` requires those same capabilities and reports an error when any is unavailable. `--gpu-occlusion on` additionally requires a working depth pyramid; `--gpu-occlusion off` runs compute frustum/distance culling without claiming Hi-Z support. Mesh shaders are optional and never gate indexed indirect rendering.
- GPU mode uses reversed-Z, clear depth 0 and `GREATER_EQUAL`; legacy retains conventional depth. Counters are copied per frame slot and read only after that slot's fence, never synchronously for the current frame.

Capability records describe support, not API objects. They must not contain shader source, descriptor heaps, SSBOs, fences, or graphics API enums.

## Future backend boundaries

The same scene, origin, batch, LOD, impostor, and counter records can be implemented without changing their semantics:

- **DX11:** CPU visibility with instanced rendering; a later compute path is optional.
- **Vulkan:** full compute visibility, multi-draw indirect, and optional mesh shaders.
- **WebGL:** instanced rendering and LOD without assuming compute, Hi-Z, or indirect support.
- **DX12/OpenGL:** the implementations developed by the current GPU-driven plans.

These are extension points, not placeholder backends. Only capabilities needed by a working implementation are added.

## Native resource and frame scheduling

DX12 uses two frame slots. A slot fence is awaited only before reusing that slot's allocator or upload buffers; there is no full GPU wait immediately after `Present`. Initialization, resize and shutdown retain full GPU synchronization.

Static vertex and index buffers live in default-heap resources. Initialization records one-time copies from temporary upload buffers, transitions the resources to `GENERIC_READ`, executes the copies and waits before releasing staging storage. Static meshes do not retain per-frame upload arenas.
