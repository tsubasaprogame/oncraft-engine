# Render acceptance scenes

`crates/wgpu-renderer/tests/acceptance_scenes.rs` is a headless Vulkan harness
that builds four deterministic scenes for the target games from the public
`oncraft-client-core` / `oncraft-wgpu-renderer` APIs. It is a **feature and
readability check**, not a performance benchmark: each scene renders three
frames, the last one is read back and saved.

## Run

```powershell
cd render-client-rs
$env:RUST_MIN_STACK = "33554432"
cargo test -p oncraft-wgpu-renderer --test acceptance_scenes -- --ignored --nocapture --test-threads=1
```

The test is `#[ignore]` because it creates a Vulkan device. `--test-threads=1`
is required on the host for the same reason as the other GPU probes. A run
takes a few seconds after the first build.

## Output

`render-client-rs/target/acceptance/<scene>.png` (1280×720, sRGB after ACES):

| File | Scene |
|---|---|
| `crysis.png` | 16 km lakeside terrain from a low camera |
| `flatout.png` | track strip with PBR cars and HDR post |
| `morrowind.png` | rolling 16 km terrain with ruins and vegetation |
| `battlefield.png` | large terrain with 72 PBR draws, vegetation and a sea |

Each frame prints the CPU submit time. When the adapter exposes
`TIMESTAMP_QUERY` + `TIMESTAMP_QUERY_INSIDE_ENCODERS` (the host Vulkan adapter
does), the harness also prints the asynchronous GPU total and per-graph-node
times. Without those features `gpu_total_ms` stays `None` and `gpu_pass_ms`
stays empty; the harness says so instead of inventing a number. See
[docs/RENDER-PERF.md](../docs/RENDER-PERF.md).

## Scenes

### Crysis

- `TerrainConfig::new(16_384.0, 32, 32, 480.0, 4)` — 16×16 km, 512 m chunks,
  normalized heightmap sampled at 64 m.
- Four procedural albedo layers (`TerrainTextures::default`) and four normal
  maps (`TerrainNormalMaps::default`).
- 4-cascade CSM terrain self-shadows; the same vegetation instances are shadow
  casters.
- `AtmosphereSettings` sky + distance/height fog.
- Opt-in Cook-Torrance terrain shading (`with_pbr_lighting(true)`) with a
  prebuilt `Ibl` bake.
- Dense instanced grass (`tufts_per_chunk = 192`, `max_instances = 65_536`).
- Camera-centred water plane over a lake, with waves and Fresnel.
- Low scenic camera: ~20 m above the beach, looking almost horizontally across
  the lake; the terrain uses a custom 50 km far plane.

### FlatOut 2

- Flat 4 km terrain with a darker 24 m × 420 m asphalt slab, lane dashes,
  side barriers.
- Eight PBR cube/sphere cars (metal/rough materials) plus the track props.
- HDR post with default exposure/SSAO/bloom; atmosphere for distance fade.

### Morrowind

- 16 km rolling terrain (`height_scale = 120`), same albedo/normal layers.
- Atmosphere/fog with a longer fog distance, maximum scene-camera distance.
- 16 large PBR ruin cubes/spheres plus instanced vegetation.

### Battlefield

- 16 km terrain with a coastline and a shallow sea.
- 72 PBR cube/sphere props (vehicles/structures) spread across the map.
- Dense vegetation and the camera-centred water plane.
- Camera at an intermediate distance, looking across the map.

## Invariants

For every scene the harness asserts:

- the HDR frame is not black (`non-black > 1/3` of pixels);
- no excessive clipping (`pixels with all RGB ≥ 250 < 1/10`);
- the frame differs from the empty space baseline;
- the expected passes are active: terrain draws > 0, vegetation instances > 0
  where configured, water vertices > 0 where configured, 4 CSM cascades, and
  albedo/normal/IBL/atmosphere counters for Crysis;
- PBR draw counts: FlatOut ≥ 8, Morrowind = 16, Battlefield ≥ 64;
- after every scene, the default sRGB space path (no terrain, no PBR, no HDR)
  is **byte-identical** to the first baseline frame. This proves the opt-in
  passes do not leak into the default renderer.

## Limitations

- The renderer takes the PBR camera from `CameraView`, so mixed PBR + terrain
  scenes inherit its fixed 60° FOV, 0.1/2000 m depth range and 35° orbit pitch.
  Only the terrain-only Crysis scene can use a custom low-angle far plane.
- `TerrainFrame` GPU meshes are cached by `(chunk, lod)` and assume one stable
  terrain. The harness calls `renderer.clear_terrain_cache()` before each
  different terrain; a real streaming client must key or evict its cache when
  the terrain data changes. Skipping this makes later scenes reuse earlier
  geometry (props then appear buried).
- PBR prop shadows are a separate CSM from the terrain CSM, so props cast
  PBR-frame shadows but do not darken the terrain/vegetation shader. The track
  slab and buried prop bases keep the compositions readable.
- No streaming, GPU culling, LOD imposters, skeletal animation, particles,
  decals or motion blur are exercised; those are later high-end plan items.
- The PNG is a headless readback of the post-tonemap sRGB target, not a window
  capture, so it does not include DWM/PrintWindow effects.

## Related

- [docs/RENDER-HIGH-END-PLAN.md](../../docs/RENDER-HIGH-END-PLAN.md) — target
  scene/budget table.
- Existing capabilities are covered one pass at a time by the `*_gpu_probe`
  tests in the same directory; this harness composes them into game-shaped
  scenes.
- `run-gpu-probes.ps1` runs the individual probes serially.
