# glTF/GLB Import v1

`oncraft-render-import` turns real glTF 2.0 models into a deterministic,
versioned JSON scene that the render client can consume. It is a **cook-time
tool**, not a renderer integration: there is no GPU code, no Kotlin coupling
and no wall clock in the output.

- Rust crate: `render-client-rs/crates/render-import` (`oncraft-render-import`).
- CLI: `oncraft-gltf-import`.
- OCPK writer: `render-client-rs/crates/render-pack` (`oncraft-render-pack`).
- Schema: `ImportedScene` v1, `format = "oncraft.gltf"`, `version = 1`.
- Tests: `cargo test -p oncraft-render-import`.
- Related formats: [ASSET-PACK.md](ASSET-PACK.md) (OCPK transport) and
  [KTX2.md](KTX2.md) (runtime KTX2 upload).

The crate uses `#![forbid(unsafe_code)]`. `gltf`, `image`, `meshopt`,
`serde`/`serde_json`, `thiserror`, `ktx2` and `oncraft-render-pack` are
permissive dependencies. The optional cook-time texture encoder lives in
`crates/basis-encode` (`oncraft-basis-encode`), a small safe wrapper around the
vendored MIT/Apache-2.0 `basis-universal` C++ codec; that is the only
`unsafe` boundary and it is confined to the wrapper crate. The `meshopt` crate
vendors meshoptimizer and performs its own internal FFI; the importer itself
contains no `unsafe` blocks.

## 1. Supported input

| Feature | Support |
|---|---|
| `.gltf` + external buffers/images | Yes; relative URIs resolve against the model directory |
| `.glb` (embedded JSON + BIN) | Yes |
| Embedded `data:` URIs | Yes, when they are base64 data URIs |
| Indexed and non-indexed triangle meshes | Yes |
| Triangle strips and fans | Converted to triangle lists deterministically |
| Positions, normals, tangents | Preserved |
| `TEXCOORD_0..3` | Preserved; sets must be contiguous from 0 |
| `COLOR_0..1` | Preserved as RGBA f32 |
| `JOINTS_0` / `WEIGHTS_0` | Preserved as `[u16; 4]` / `[f32; 4]` |
| Materials | Base color, metallic/roughness, emissive, alpha mode/cutoff, double-sided, `normalTexture.scale` → `normal_scale`, `occlusionTexture.strength` → `occlusion_strength`, `KHR_materials_transmission` → alpha blend approximation, `ONCRAFT_materials_foliage` → `foliage` |
| PBR texture slots | Base color, metallic/roughness, normal, occlusion, emissive |
| Samplers | Mag/min filter and wrap modes |
| Skins | Joint node indices, skeleton root, inverse bind matrices |
| Animations | Translation, rotation, scale and morph-weight sampler outputs |
| Cameras | Perspective and orthographic |
| Lights | `KHR_lights_punctual` directional, point and spot |
| PNG / JPEG / WebP textures | Decoded to tightly packed RGBA8 |
| PNG / JPEG / WebP with `--ktx2` | Cooked to BC7 KTX2 with an optional mip chain |
| KTX2 textures | Passed through unchanged (header dimensions recorded) |

Points, lines and line loops are rejected with an explicit error. Unknown
attributes are ignored; recognized attributes above the supported set count
are rejected rather than dropped. Morph targets themselves are not imported in
v1; morph-weight animation sampler data is preserved.

### External references

External buffers and images are read relative to the model file. Absolute
paths, Windows drive paths and URI schemes other than `data:` are rejected.
This keeps cook output independent of the machine layout.

## 2. Determinism and ordering

The importer is deterministic: the same input bytes and options produce the
same `ImportedScene` values and byte-identical JSON.

- Collections are `Vec`s, never `HashMap`s.
- Nodes, meshes, primitive lists, materials, textures, skins, animations,
  cameras and lights are sorted by source index, then name.
- Animation samplers and channels are sorted by source index.
- Primitive LODs are sorted by level.
- Struct declaration order is the JSON field order; there is no map-order
  serialization.
- All floats must be finite. NaN and infinity fail the import.
- JSON key order in the input does not affect output: glTF is parsed into
  typed structs, not into a value map used for emission.
- Texture blobs are content-addressed as `textures/<sha256>.<ext>`, so equal
  payloads deduplicate and different inputs cannot silently reuse a blob.
- `--ktx2` uses one basis-universal job-pool thread and fixed encoder options.
  The same source pixels plus the same config produce byte-identical KTX2
  output; mip levels are stored base → smallest and the default chain stops at
  4×4 so BC7 levels stay uploadable.
- No timestamps, random values, host names or working-directory paths enter
  the output.

Unreferenced animation samplers are omitted from the `samplers` list, but the
kept sampler entries preserve their source index and channels continue to
reference that index. All other source collections are imported even when
unreferenced.

## 3. Resource limits

`ImportLimits` is checked before large allocations or decoding. Defaults:

| Limit | Default |
|---|---:|
| Nodes | 65,536 |
| Meshes / materials | 16,384 |
| Textures / images | 65,536 |
| Primitives total / per mesh | 65,536 / 4,096 |
| Vertices total / per primitive | 16,000,000 / 4,000,000 |
| Indices total / per primitive | 48,000,000 / 12,000,000 |
| Texture bytes per image (encoded and decoded) | 64 MiB |
| Texture bytes total (unique images) | 256 MiB |
| Texture dimension | 4096 (CLI override: `--max-texture`) |
| Buffer bytes (declared and loaded) | 512 MiB |
| Skins / joints per skin | 4096 / 65,536 |
| Animations / samplers / channels per animation | 4096 / 4096 / 16,384 |
| Animation keys per sampler | 1,000,000 |
| Cameras / lights | 4096 / 4096 |

Failures are typed `ImportError` values with the limit name, actual value and
maximum value. Non-finite attribute, animation, node, camera/light or material
values are rejected with `ImportError::NonFinite`; the message names the mesh
(index and name when present), primitive, field and first offending
vertex/component or element index (or material index/name).

## 4. CLI

```text
oncraft-gltf-import --in model.glb --out imported.json --lods 3 \
    [--no-optimize] [--max-texture 4096] [--lod-ratio 0.5] [--help]
oncraft-gltf-import --in model.glb --ocpk assets.ocpk [--lods 3]
oncraft-gltf-import --in model.glb --ocpk assets.ocpk --ktx2 \
    [--texture-quality 2] [--no-texture-mips]
```

| Option | Meaning |
|---|---|
| `--in <PATH>` | Input `.gltf` or `.glb` |
| `--out <PATH>` | Output JSON; texture blobs go to `<dir>/textures/` |
| `--ocpk <PATH>` | Pack the same JSON and texture blobs into OCPK v1 |
| `--lods <N>` | Total LOD levels including level 0 (1..8, default 1) |
| `--lod-ratio <R>` | Triangle ratio per successive level (default 0.5) |
| `--no-optimize` | Skip vertex-cache/fetch optimization on the base mesh |
| `--max-texture <N>` | Override the maximum texture dimension |
| `--ktx2` | Cook PNG/JPEG/WebP textures to BC7 KTX2 |
| `--texture-format <F>` | `rgba8` (default) or `ktx2`/`bc7` |
| `--texture-quality <N>` | UASTC quality level 0..4 (default 2) |
| `--texture-mips <M>` / `--no-texture-mips` | `full` (default) or base level only |
| `--texture-srgb` | Force sRGB encoding for every cooked texture |
| `--texture-normal-map` | Force linear normal-map tuning for every texture |
| `-h`, `--help` | Print usage |

At least one of `--out` or `--ocpk` is required; both may be used together. With
`--ocpk` alone no JSON or `textures/` directory is written next to the model.
Texture options require `--ktx2` or `--texture-format ktx2`; combining `--ktx2`
with `--texture-format rgba8` or `--texture-srgb` with
`--texture-normal-map` is a usage error.

Exit codes:

| Code | Meaning |
|---:|---|
| 0 | Success or `--help` |
| 2 | Usage/argument error |
| 3 | Import/content error |
| 4 | Filesystem I/O error (input, external buffer/image, output) |

On success the CLI prints the JSON SHA-256, node/mesh/primitive counts, source
and optimized vertex/triangle counts, LOD triangle totals, and every written
blob with its SHA-256 and length. With `--ktx2` it also prints a
`texture-encode` summary and `format=bc7 mips=<n>` on each cooked blob. With
`--ocpk` it also prints:
`pack <path> sha256=<hex> bytes=<size> entries=<count>`.

Example output tree:

```text
imported.json
textures/3f2c...e1.rgba8
textures/91ab...07.ktx2
```

With `--ktx2` the source PNG becomes a BC7 container:

```text
textures/<sha256>.ktx2
```

## 5. Output schema v1

`ImportedScene` fields, in serialization order:

```text
format, version, source,
nodes, meshes, materials, textures, skins, animations, cameras, lights, stats
```

- `source`: container (`glb`/`gltf`), generator, copyright, sorted
  `extensions_used`/`extensions_required`.
- `nodes`: `index`, optional `name`, optional `parent`, TRS, optional
  `mesh`/`skin`/`camera`/`light`.
- `meshes`: `index`, optional `name`, `primitives`.
- `primitives`: `index`, `source_mode`, optional `material`,
  `source_triangle_count`, `geometry`, and `lods`.
- `geometry`: positions, optional normals/tangents, UV sets, color sets,
  optional joints/weights, indices, bounds, vertex/triangle counts. Indices
  always describe a triangle list.
- `lods`: `level` (1..N), requested `ratio`, relative simplifier error, and a
  complete `geometry` snapshot with the same attribute sets as the base.
- `materials`: factors, alpha mode/cutoff, double-sided, texture refs, and the
  optional `normal_scale` (glTF `normalTexture.scale`) and `occlusion_strength`
  (glTF `occlusionTexture.strength`) fields. Both are snake_case and are emitted
  only when they differ from the glTF default `1.0`; on load they default to
  `1.0`, so older cooked JSON stays compatible. Values must be finite —
  non-finite scales/strengths fail the import. `foliage: true` is emitted only
  for materials carrying `ONCRAFT_materials_foliage`; on load it defaults to
  `false` and is omitted when false, so existing cooked JSON stays
  byte-compatible.
- `textures`: source image index, MIME, `format` (`rgba8` or `ktx2`), width,
  height, byte length, SHA-256, relative blob path, optional `encoding`
  metadata (encoder/version/basis format/output format/VkFormat/mips/colour
  semantics), sampler settings.
- `skins`: joints, optional skeleton node, optional column-major 4x4 inverse
  bind matrices (glTF/GPU layout).
- `animations`: samplers (`interpolation`, `input` times, typed `output`) and
  channels (`sampler`, `target_node`, `path`).
- `cameras`: perspective/orthographic parameters.
- `lights`: kind, color, intensity, range, optional spot cone.
- `stats`: deterministic aggregate counts used by the CLI and cook logs.

Texture payload bytes are **not** embedded in JSON. `ImportedTexture::bytes()`
returns them on a freshly imported scene; after a JSON round-trip the bytes are
empty and the `blob` file is the payload.

All geometry is stored as float arrays in source units; the importer does not
apply axis conversion or unit scaling.

## 6. meshoptimizer, LODs and attributes

With optimization enabled (default), every primitive is processed as:

1. `optimize_vertex_cache` on the triangle indices.
2. `optimize_vertex_fetch` on one POD vertex record containing positions,
   normals, tangents, UV sets, color sets, joints and weights.

This keeps all attributes synchronized; UVs, tangents and skin data are never
silently discarded. `--no-optimize` skips these two passes for the base
geometry. LOD generation still simplifies and compacts each generated level.

`--lods N` produces levels `1..N-1`. Level `i` targets
`floor(source_triangles * ratio^i)` triangles, with at least one triangle.
`meshopt::simplify_decoder` uses a relative target error of `0.01`; the actual
relative error is recorded per LOD. Simplification only removes vertices and
reuses the original attribute streams, so bounds cannot expand. Each LOD is
then cache/fetch optimized and compacted independently. The report contains
source, optimized and per-LOD triangle counts.

## 7. Textures and KTX2

- PNG, JPEG and WebP are decoded with `image` and converted to tightly packed
  RGBA8. Width, height and raw byte length are checked against limits.
- WebP is handled by the importer even though the glTF `image` importer used
  by the `gltf` crate only covers PNG/JPEG.
- KTX2 images are detected by `mimeType` or the KTX2 identifier and are passed
  through byte-for-byte. The importer reads `pixelWidth`/`pixelHeight` from the
  KTX2 header and records `format = "ktx2"`. It does not transcode BasisLZ,
  Zstd or ZLIB data.
- With `--ktx2`, decoded RGBA8 images are cooked to BC7 KTX2:
  `basis-universal` UASTC 4×4 → BC7 blocks → standard KTX2
  (`VK_FORMAT_BC7_UNORM_BLOCK` / `BC7_SRGB_BLOCK`, `typeSize = 1`, no
  supercompression). Existing `.ktx2` inputs are still passed through and are
  never re-encoded.
- Colour semantics are derived from material slots: base colour and emissive
  use sRGB; normal maps use linear + normal-map tuning; metallic/roughness,
  occlusion and unreferenced textures use linear. `--texture-srgb` and
  `--texture-normal-map` override the derivation; a normal map is always
  linear.
- Mip levels are generated by the encoder. The default chain stops at 4×4
  because wgpu cannot upload BC levels smaller than a block;
  `--no-texture-mips` stores only level 0.
- `KHR_texture_basisu` is accepted as a texture source indirection.
- Duplicate image payloads share a content-addressed blob path.

## 8. Extensions

Supported extension names:

- `KHR_lights_punctual`
- `KHR_materials_emissive_strength`
- `KHR_materials_transmission`
- `KHR_texture_basisu`
- `ONCRAFT_materials_foliage` (vendor extension)

`KHR_materials_transmission` is approximated with source-over alpha: a
material that is already `BLEND` keeps its authored alpha, while an `OPAQUE`
material with `transmissionFactor > 0` becomes `BLEND` with
`alpha = 1 - transmissionFactor`. The transmission texture and refraction are
not simulated; the renderer has no transmission pass.

`ONCRAFT_materials_foliage` is a vendor extension for two-sided foliage
billboards and grass cards. A material that carries it sets `foliage: true`
and implies `double_sided: true` in the cooked scene. The runtime renders both
faces with the same geometric normal (no back-face flip) and wrapped diffuse
(`abs(N·L)`), including skinned draws and shadow casting. Materials without
the extension are unaffected.

Any other extension in `extensionsUsed` or `extensionsRequired` is rejected.
This includes `KHR_draco_mesh_compression` and `EXT_meshopt_compression`: the
importer neither decompresses Draco nor decodes meshopt-compressed glTF
buffers, so it fails loudly instead of producing wrong geometry.

## 9. Cook to OCPK (import → pack)

`--ocpk <PATH>` cooks the in-memory import result into an OCPK v1 pack through
`oncraft-render-pack`. The scene JSON payload is byte-identical to the `--out`
file, including the trailing newline. `--out` and `--ocpk` can be used together
or independently.

Entry layout (the writer sorts globally by unsigned UTF-8 id bytes):

| Entry id | Kind | Payload |
|---|---|---|
| `scene/imported.json` | `MODEL` | Pretty scene JSON + `\n` |
| `textures/<sha256>.rgba8` | `TEXTURE` | Decoded, tightly packed RGBA8 |
| `textures/<sha256>.ktx2` | `TEXTURE` | Pass-through KTX2 or cooked BC7 KTX2 |

- The scene entry carries stable metadata
  `{"importerId":"gltf","importerVersion":1}`. No source path, timestamp, host
  name or working-directory path is embedded.
- Texture entry ids are exactly `ImportedTexture::blob`. Equal payloads share a
  content hash and are written once.
- Cooked textures carry compact, stable metadata recording the encoder and
  output format, for example
  `{"encoder":"basis-universal","encoder_version":"0.3.1","source_format":"rgba8","basis_format":"uastc4x4","output_format":"bc7","vk_format":145,"mip_levels":1,"srgb":false,"normal_map":true}`.
  Pass-through and RGBA8 entries keep empty metadata.
- LOD geometries stay inside the scene JSON (`lods[].geometry`); v1 does not
  emit separate LOD mesh blobs.
- Writer guarantees: 64-byte header and index prefix, 64-byte payload
  alignment, per-entry SHA-256, blank/duplicate id rejection, atomic
  tmp+rename write with fallback replace, and a 2 GiB pack limit.
- Determinism: the same glTF bytes and options produce the same scene JSON and
  therefore the same pack bytes, regardless of input JSON key order or repeated
  runs.
- The pack reads back through the normal runtime path:

  ```rust
  let bytes = oncraft_asset::read_file(std::path::Path::new("assets.ocpk"))?;
  let pack = oncraft_asset::AssetPack::parse(&bytes)?;
  let scene = pack.payload("scene/imported.json")?;
  let texture = pack.payload("textures/3f2c...e1.rgba8")?;
  ```

## 10. Runtime consumption

The native wgpu client can load a cooked scene directly and draw it without the
Kotlin bridge. It also accepts the raw `.glb`/`.gltf`, importing it in memory:

```bat
render-client-rs\target\release\oncraft-native.exe --model-scene imported.json
render-client-rs\target\release\oncraft-native.exe --window --model-scene assets.ocpk
render-client-rs\target\release\oncraft-native.exe --window --model-scene hero.glb ^
  --model-clip wave --no-audio
```

The runtime resolves the node TRS hierarchy, uploads base geometry and all
referenced RGBA8 PBR texture slots once, and reuses the main camera/depth pass.
glTF skins and clips become GPU `SkinnedFrame` draws; `--model-clip` selects a
startup clip, `[`/`]` switch at runtime, and `--attach <bone>=<file>` places a
model on a posed bone. The committed demo pair is
`fixtures/model-scene/skinned-hero.glb` (raw GLB) and `skinned-hero.json`
(cooked); both load into the same runtime scene. Morph targets, LOD switching,
the full glTF material graph (clearcoat, sheen, transmission/refraction,
anisotropy) and per-instance clip time are not implemented yet; see
[MODEL-SCENE-RUNTIME.md](MODEL-SCENE-RUNTIME.md) for the exact supported subset,
errors and limits. KTX2 textures are currently outside that runtime subset; cook
with `--texture-format rgba8` when a scene is meant for the native model-scene
flag.

## 11. Limitations and next steps

- No morph target geometry, Draco, or meshopt-compressed glTF.
- Cook-time texture compression is BC7-only. ETC1S/UASTC KTX2
  (`VK_FORMAT_UNDEFINED` + supercompression) is not emitted because the runtime
  has no transcoder; BC1/BC2/ASTC/ETC2 are not exposed either.
- `--ktx2` requires the default `texture-encode` feature and a working C++
  toolchain for `basis-universal-sys`. Builds with `--no-default-features`
  reject `--ktx2` with a clear encoder-unavailable error and never write a
  partial pack.
- Materials outside core PBR metallic-roughness and the supported extensions
  are rejected by the extension gate.
- Animation samplers are exported as authored; clip sampling and state graphs
  remain in the Kotlin `animation-core`/`animation-format` layer.
- External URI resolution is local-filesystem only and rejects absolute paths
  and all URI schemes except base64 `data:`.
