# Third-party components

Last audited: 2026-12-10, base commit `9eb7293b`, branch `agent/audio-permissive`.

This inventory covers every direct Rust and Gradle dependency that can end up in
an OnCraft binary, plus notable transitive licenses. It does **not** replace the
license text shipped with each package; it records what we rely on and why.

The project itself is Apache-2.0 (see `LICENSE`). The policy and the steps for
adding a dependency are in [LICENSING.md](LICENSING.md). Asset provenance is
tracked separately from this engine-only export.

## How to regenerate

```bash
# Rust: license allow-list, advisories, bans and sources for all workspaces.
cargo deny --manifest-path render-client-rs/Cargo.toml check licenses advisories bans sources
cargo deny --manifest-path render-schema/rust/Cargo.toml check licenses advisories bans sources
cargo deny --manifest-path render-schema/codegen/Cargo.toml check licenses advisories bans sources

# Full Rust license listing (crate -> license).
cargo deny --manifest-path render-client-rs/Cargo.toml list

# Gradle: resolve each module's runtimeClasspath and verify allowed licenses.
./gradlew checkLicense --no-parallel
# HTML report: build/reports/dependency-license/index.html
```

`deny.toml` is the single source of truth for the Rust allow-list. Gradle uses
`config/allowed-licenses.json`.

## Direct Rust dependencies (render-client-rs)

All crates below are permissive except the documented MPL-2.0 exception.
Versions are the locked versions from `Cargo.lock`.

| Crate | Version | License | Used for | Notes |
|---|---|---|---|---|
| serde | 1.0.230 | MIT OR Apache-2.0 | Render protocol and JSON models | Choose Apache-2.0 |
| serde_json | 1.0.157 | MIT OR Apache-2.0 | JSON transport, snapshot files | Security update, see advisories |
| prost | 0.14.6 | Apache-2.0 | Schema v2 protobuf codec | Same version as Kotlin codegen |
| pbjson | 0.9.0 | MIT | JSON mapping for protobuf types | |
| wgpu | 30.0.2 | MIT OR Apache-2.0 | GPU renderer backend | Pinned exactly |
| winit | 0.30.13 | Apache-2.0 | Native window/input | Pinned exactly |
| egui / egui-wgpu / egui-winit | 0.38.0 | MIT OR Apache-2.0 | Opt-in `--debug-ui` inspector | Not in the simulation/render contract |
| rfd | 0.18.0 | MIT | Native file dialog in debug UI | |
| notify | 9.0.0 | **CC0-1.0** | Snapshot hot reload | Public-domain dedication; no attribution required, recorded anyway |
| gilrs | 0.11.2 | MIT OR Apache-2.0 | Native gamepad polling for the input map | Optional backend; keyboard-only when unavailable |
| rodio | 0.23.0 | MIT OR Apache-2.0 | Native audio playback | Pulls the MPL-2.0 symphonia decoders |
| glam | 0.34.3 | MIT OR Apache-2.0 | Math types | |
| bytemuck | 1.25.2 | Zlib OR Apache-2.0 OR MIT | Pod casts for GPU buffers | Choose Apache-2.0 |
| pollster | 0.4.0 | Apache-2.0/MIT (legacy expression) | Blocking GPU calls | |
| fontdue | 0.9.5 | MIT OR Apache-2.0 OR Zlib | Font rasterization | Choose Apache-2.0 |
| png | 0.17.16 | MIT OR Apache-2.0 | PNG decode/encode | `image` also pulls a second `png` 0.18.x; both are permissive |
| flate2 | 1.1.11 | MIT OR Apache-2.0 | Gzip decode for the IRON YARD IYS1 scene pack | `rust_backend` feature (pure-Rust miniz_oxide), cargo deny clean |
| miniz_oxide | 0.8.9 | MIT OR Zlib OR Apache-2.0 | Deflate backend for flate2 (already transitive via png) | Locked version via flate2 |
| gltf | 1.4.1 | MIT OR Apache-2.0 | glTF/GLB parsing | `import`, `utils`, `names`, `extensions` features |
| image | 0.25.10 | MIT OR Apache-2.0 | PNG/JPEG/WebP decode to RGBA8 | Default formats trimmed; no AVIF/TIFF/EXR |
| meshopt | 0.7.0 | MIT OR Apache-2.0 | Vertex-cache optimization and LOD | Vendored meshoptimizer C library, upstream MIT |
| ktx2 | 0.5.0 | Apache-2.0 | KTX2 header/index/DFD writing in `oncraft-gltf-import` | Pure Rust, no unsafe |
| basis-universal / basis-universal-sys | 0.3.1 | MIT OR Apache-2.0 | Cook-time UASTC encode + BC7 transcode | Vendored Binomial codec; Apache-2.0/BSD/Zlib components retained |
| thiserror | 2.0.21 | MIT OR Apache-2.0 | Error derives in render-import | glTF still uses 1.0.69 transitively |
| naga | 30.0.2 | MIT OR Apache-2.0 | Runtime WGSL validation for `oncraft.shader-material` (and tests) | Runtime dependency |
| proptest | 1.12.0 | MIT OR Apache-2.0 | OCPK property tests | Dev-dependency only |
| minimp3-sys | 0.6.0 | MIT | Raw minimp3 0.6.x C bindings for default MP3 decode | `audio-codecs-native`; avoids the vulnerable `minimp3` wrapper/`slice-ring-buffer` |
| claxon | 0.4.3 | Apache-2.0 | Default FLAC decode in the audio JNI cdylib | `audio-codecs-native`, permissive path |
| jni | 0.21.1 | MIT OR Apache-2.0 | JNI bridge for the audio cdylib | Choose Apache-2.0 |
| flacenc | 0.5.1 | Apache-2.0 | Generate FLAC fixtures in Rust tests | Dev-dependency only; not shipped |

`render-schema/rust` uses prost 0.14.6, pbjson 0.9.0, serde 1.0.230 and
serde_json 1.0.157 under the same licenses. `render-schema/codegen` uses
prost-build 0.14.6 (Apache-2.0) and pbjson-build 0.9.0 (MIT) at build time only.

### Rust transitive licences worth naming

| Crate(s) | Version | License | Why it matters |
|---|---|---|---|
| symphonia, symphonia-core, symphonia-bundle-flac, symphonia-bundle-mp3, symphonia-codec-pcm, symphonia-codec-vorbis, symphonia-format-ogg, symphonia-format-riff, symphonia-metadata, symphonia-utils-xiph | 0.5.5 | **MPL-2.0** | Only MPL in the graph. File-level copyleft; used unmodified. Scoped exception in `deny.toml`. |
| r-efi | 5.3.0, 6.0.0 | MIT OR Apache-2.0 OR LGPL-2.1-or-later | We rely on the MIT/Apache option. The LGPL option is not exercised. |
| self_cell | 1.3.0 | Apache-2.0 OR GPL-2.0-only | We rely on Apache-2.0. The GPL option is not exercised. |
| encoding_rs | 0.8.44 | (Apache-2.0 OR MIT) AND BSD-3-Clause | Both terms are permissive; BSD notice retained. |
| unicode-ident, unicode-properties | 1.0.x | (MIT OR Apache-2.0) AND Unicode-3.0 | Unicode data licence requires its notice; retained by the crates. |
| icu_* / litemap / tinystr / writeable / yoke / zerofrom / zerotrie / zerovec | 2.4 / 0.8 | Unicode-3.0 | IDNA/URL stack. Permissive. |
| tiny-skia, tiny-skia-path | 0.11.4 | BSD-3-Clause | Pulled by egui/epaint. |
| clipboard-win, error-code, xxhash-rust | 5.5 / 3.4 / 0.8 | BSL-1.0 | Boost licence, permissive; attribution retained. |
| byteorder, byteorder-lite, memchr, termcolor, winapi-util, same-file, walkdir | 1.x / 2.x | Unlicense OR MIT | Permissive; choose MIT. |
| inotify, inotify-sys, libloading | 0.11 / 0.1 / 0.8 | ISC | Permissive. |
| adler2 | 2.0.1 | 0BSD OR MIT OR Apache-2.0 | Permissive. |
| dpi | 0.1.2 | Apache-2.0 AND MIT | Both permissive. |

No GPL-, AGPL- or SSPL-only crate appears in the graph.

## Direct Gradle dependencies

`runtimeClasspath` across all modules is checked by `checkLicense`. Test-only
artifacts are not shipped and are listed separately.

| Module / artifact | Version | License | Purpose | Notes |
|---|---|---|---|---|
| org.jetbrains.kotlin:kotlin-stdlib, kotlin-reflect | 2.1.20 | Apache-2.0 | Kotlin runtime | |
| org.jetbrains.kotlinx:kotlinx-coroutines-core | 1.10.1 | Apache-2.0 | Async session/UI work | |
| com.google.devtools.ksp (plugin and symbol-processing-api) | 2.1.20-1.0.31 | Apache-2.0 | Primitive catalog codegen | Build-time |
| org.jline:jline-* | 3.29.0 | BSD-3-Clause | Former console shell | Declared in the catalog, not referenced by a module |
| com.fasterxml.jackson.core:jackson-databind / module-kotlin | 2.18.2 | Apache-2.0 | Content, saves, replay JSON | |
| org.slf4j:slf4j-api / slf4j-simple | 2.0.16 | MIT | Logging | |
| org.jetbrains.compose (Compose Multiplatform) and Skiko | 1.7.3 | Apache-2.0 | Desktop UI and editor | Skiko native libs are Apache-2.0 |
| org.lwjgl:lwjgl, lwjgl-opengl, lwjgl-glfw, lwjgl-openal, lwjgl-stb (+ natives) | 3.3.6 | BSD-3-Clause | LWJGL renderer and OpenAL audio | Native binaries in `runtimeOnly` |
| com.google.protobuf:protobuf-java, protobuf-kotlin, protobuf-java-util | 3.25.5 | BSD-3-Clause | Schema v2 transport | |
| com.github.stephengold:jolt-jni-Windows64 | 8.0.0 | MIT | Jolt 3D physics JNI | Jolt Physics is MIT, Copyright Jorrit Rouwe |
| org.recast4j:recast, detour, detour-crowd | 1.5.12 | Zlib | Navmesh construction, path queries and crowd in `:navmesh` | Copyright (c) 2015 Mikko Mononen, Piotr Piastucki; notice in `NOTICE` |
| io.github.electrostat-lab:snaploader | 1.2.0-stable | BSD-3-Clause | Extract/load the Jolt native library | Long POM name accepted by the scoped rule |
| org.xerial:sqlite-jdbc | 3.47.1.0 | Apache-2.0 | `:world-db` SQLite storage | SQLite itself is public domain |
| org.luaj:luaj-jse | 3.0.1 | MIT | Sandboxed Lua scripting | |
| com.microsoft.onnxruntime:onnxruntime | 1.32.0 | MIT | CPU-only local ONNX inference in `:ai-onnx` | Bundles CPU EP and native libraries; no GPU provider |
| org.joml:joml | 1.10.8 | MIT | Math in `:render-lwjgl` | |
| javazoom:jlayer | 1.0.1 | **LGPL-2.1** | MP3 decode in optional `:audio-codecs-lgpl` | Non-default, non-exported; see below |
| org.jflac:jflac-codec | 1.5.2 | **LGPL-2.1** | FLAC decode in optional `:audio-codecs-lgpl` | Non-default, non-exported; see below |

The default MP3/FLAC path is not a Gradle library dependency: it is the
generated `audio-openal` JNI resource built from the Apache-2.0
`oncraft-audio-codecs-native` crate (minimp3 + claxon). Rust/cargo is a build
prerequisite for the default codec set.

Test-only (not in a shipped runtime):

| Artifact | Version | License | Notes |
|---|---|---|---|
| org.junit:junit-bom, junit-jupiter, junit-jupiter-params, junit-platform-launcher | 5.11.4 (one module still pins 5.10.0 explicitly) | EPL-2.0 | Weak copyleft, but tests are not distributed. Replace the stray 5.10.0 pin with the BOM when convenient. |
| org.junit.vintage:junit-vintage-engine | managed by Compose/JUnit | EPL-2.0 | Runs JUnit 4 Compose UI tests only |
| org.jetbrains.compose.desktop:ui-test-junit4 | 1.7.3 | Apache-2.0 | Test infrastructure |

Build and audit tooling (not linked into the product):

| Tool | Version | License | Purpose |
|---|---|---|---|
| Gradle wrapper | 8.13 | Apache-2.0 | Build |
| com.github.jk1.dependency-license-report | 3.1.6 | Apache-2.0 | JVM license report and `checkLicense` |
| cargo-deny | 0.22.3 (CI action v2.1.5) | MIT OR Apache-2.0 | Rust licenses, advisories, bans, sources |
| proptest | 1.12.0 | MIT OR Apache-2.0 | OCPK property tests |

### Bundled Java runtime (portable race-demo package only)

The `:packaging:distZip` portable Windows archive bundles a minimal Java runtime
image in `runtime/`, generated at build time with `jdeps` + `jlink` from the
host JDK. It is **not** a Gradle dependency and is not part of the Apache-2.0
OnCraft code.

| Component | Version | License | Purpose | Notes |
|---|---|---|---|---|
| OpenJDK / Eclipse Temurin runtime image (`runtime/`) | Host JDK 17+ (exact version in `runtime/release`) | **GPL-2.0-only WITH Classpath-exception-2.0** | Runs the `:race-demo` JVM in the self-contained portable zip | Unmodified jlink image; only `java.base` plus the modules reported by `jdeps`; scoped exception, see below |

License and notice texts ship inside the archive (`runtime/NOTICE`,
`runtime/legal/<module>/LICENSE`, `ASSEMBLY_EXCEPTION`,
`ADDITIONAL_LICENSE_INFO`, plus `licenses/OPENJDK-RUNTIME-NOTICE.txt`).
Source is available from the Eclipse Temurin and OpenJDK projects for the
version recorded in `runtime/release`.

## Documented exceptions

1. **notify 9.0.0 — CC0-1.0.** Public-domain dedication. It is compatible with
   Apache-2.0; no attribution is legally required, but it is recorded here and
   in `NOTICE`.
2. **symphonia 0.5.5 family — MPL-2.0.** Weak, file-level copyleft. The crates
   are separate files, used unmodified, and their source is available from
   crates.io. `deny.toml` allows MPL-2.0 **only** for these ten crates, not
   globally. Any modification must stay under MPL-2.0 and the source must remain
   available; modified files must not be presented as Apache-2.0. The native
   renderer still uses this stack through rodio; the JVM audio path now has
   permissive claxon/minimp3 alternatives, but they are not wired into rodio.
   Revisit before a standalone SDK release.
3. **jlayer 1.0.1 and jflac-codec 1.5.2 — LGPL-2.1.** Confined to the
   optional `:audio-codecs-lgpl` module. They are unmodified, dynamically
   linked JARs; their source is published by the upstream projects and Maven
   Central. The module is not a dependency of `:audio-engine`, `:audio-openal`,
   `:ui-desktop` or `:render-lwjgl` by default, is excluded from the
   `checkLicense` scan, and must be omitted from public/permissive exports.
   The default MP3/FLAC path is the permissive native cdylib (minimp3/claxon).
   If a private build distributes this module, LGPL-2.1 obligations apply:
   notice, source availability and the ability to relink. The scoped Gradle
   allow-list entries exist only for that opt-in private build; they do not
   make LGPL part of the Apache-2.0 licensed default artifact.
4. **Dual-licensed dependencies.** `self_cell` (Apache-2.0 OR GPL-2.0-only) and
   `r-efi` (MIT OR Apache-2.0 OR LGPL-2.1-or-later) are used under their
   permissive options. The copyleft option is not exercised. No
   GPL/LGPL/AGPL/SSPL code is intended to enter engine core.
5. **JUnit 5 — EPL-2.0.** Test scope only; excluded from `checkLicense` because
   it scans `runtimeClasspath`.
6. **OpenJDK runtime image — GPL-2.0-only WITH Classpath-exception-2.0.**
   Scoped exclusively to the unmodified `runtime/` directory bundled in the
   portable race-demo zip, generated from the host JDK at packaging time. It is
   not linked into engine code and is not a Gradle dependency. The global
   allow-list stays permissive: `config/allowed-licenses.json` only carries a
   synthetic scoped entry (`org.oncraft.packaging:bundled-openjdk-runtime`).
   The archive preserves the GPL/Classpath Exception notices and legal files;
   source availability is documented in [LICENSING.md](LICENSING.md). Do not
   extend this exception to any GPL/LGPL library.

## Known advisory status (2026-12-10)

`cargo deny check advisories` is clean after these dependency updates:

- serde_json 1.0.154 → 1.0.157: fixes RUSTSEC-2026-0649 (RawValue validation
  bypass), RUSTSEC-2026-0650 (stack overflow via `$serde_json::private::RawValue`)
  and RUSTSEC-2026-0659 (non-UTF-8 bool map-key error message).
- serde / serde_core / serde_derive 1.0.229 → 1.0.230: 1.0.229 was yanked.
- pin-project-lite 0.2.17 → 0.2.19: 0.2.17 was yanked.

`cargo deny check advisories` reports no open vulnerabilities, yanked crates or
unmaintained warnings for the locked graph at this commit.

RUSTSEC-2025-0044 (`slice-ring-buffer`, four double-free issues) is avoided
deliberately: `audio-codecs-native` uses the raw `minimp3-sys` 0.6 bindings, not
the `minimp3` 0.6.1 safe wrapper that pulls the vulnerable crate. The codec
crate keeps the whole input in memory and needs no ring buffer.

## Deferred / out of scope

- **`ui-web/` npm dependencies.** The web HUD has its own `package.json` and
  lockfile; it is not covered by `cargo deny` or `checkLicense`. Run an npm
  license/audit tool before distributing the web HUD. The live HUD is an
  optional client and does not change the engine license.
- **Earth model and B8 city background.** Upstream rights are undocumented;
  these assets are not included in this public export and must be confirmed or
  replaced before external distribution.
- **LGPL audio decoders.** JLayer/jFLAC are isolated in the optional
  `:audio-codecs-lgpl` module and replaced by permissive native decoders in the
  default build. Keep them out of public exports; see
  [AUDIO-CODECS.md](AUDIO-CODECS.md).
- **MPL-2.0 symphonia.** Keep the scoped exception under review at every
  dependency refresh; do not promote MPL-2.0 to the global allow-list casually.

## Apache-2.0 compatibility and attribution

- MIT, BSD-2/3-Clause, ISC, Zlib, CC0-1.0, BSL-1.0, Unlicense, 0BSD and
  Unicode-3.0 are permissive and can be combined into an Apache-2.0 work. Their
  copyright/license notices must be retained in source distributions; binary
  distributions must reproduce the notices that the licences require.
- Apache-2.0 dependencies are compatible. If an upstream package contains a
  `NOTICE` file, Apache-2.0 §4(d) requires its attributions to be carried into
  our distribution. The root `NOTICE` covers the components that need it; the
  dependency artifacts keep their own texts.
- MPL-2.0 is compatible at the file level, provided MPL-covered files stay
  MPL-2.0, modifications are documented, and source remains available. It must
  not be described as "relicensed to Apache-2.0".
- EPL-2.0 is weak copyleft. It is acceptable for test-only tooling that is not
  distributed; shipping it would require a separate review.
- LGPL-2.1 requires dynamic linking, notice, source availability and the ability
  to relink. It is not compatible with a "permissive only" claim. The two audio
  JARs above are confined to the optional, non-default module and are not part
  of the public/default artifact; the default audio path is permissive.
- GPL, AGPL and SSPL are not allowed anywhere in engine core or shipped modules.
  `deny.toml` denies them by omission from the allow-list; the Gradle allow-list
  does the same for the JVM side.
