# Audio codecs

This document describes the decoder provider SPI, the default (permissive)
codec set, the optional LGPL module, the native JNI build and the packaging
rules for public exports.

## Module map

| Module | Contents | License of shipped code |
|---|---|---|
| `:audio-engine` | `AudioEngine` facade, backend contract, PCM decoder SPI and registry | Apache-2.0 |
| `:audio-openal` | OpenAL backend, audio thread, WAV/OGG decoders, native MP3/FLAC providers, JNI loader | Apache-2.0 + BSD-3-Clause LWJGL; native lib is MIT/Apache-2.0 |
| `:audio-codecs-lgpl` | Optional MP3 (JLayer) and FLAC (jFLAC) providers | **LGPL-2.1** — optional, non-default, not exported |
| `render-client-rs/crates/audio-codecs-native` | JNI cdylib: minimp3 (MP3) + claxon (FLAC) | Apache-2.0; MIT (minimp3), Apache-2.0 (claxon), MIT/Apache-2.0 (jni) |

The default dependency direction is:

```text
:ui-desktop / :render-lwjgl
        │
        ▼
:audio-openal ──► :audio-engine ──► :core
        │
        └── bundled native audio-codecs cdylib (MP3/FLAC)

:audio-codecs-lgpl ──► :audio-engine     (optional, never a default dependency)
```

## Decoder provider SPI

The contract lives in `:audio-engine`, package `org.oncraft.audio.pcm`:

```kotlin
interface PcmDecoder : AutoCloseable {
    val format: PcmFormat                 // sample rate, channels, always PCM16
    fun read(maxBytes: Int): ByteArray?    // S16LE interleaved, null = EOF
    override fun close()
}

interface AudioDecoderProvider {
    val id: String
    val extensions: Set<String>            // lowercase, no dot
    val mimeTypes: Set<String>
    val isAvailable: Boolean get() = true  // false = drop from registry
    val priority: Int get() = 0            // higher wins duplicate extensions
    fun decode(file: File): PcmDecoder
}
```

Providers are discovered with `java.util.ServiceLoader` from
`META-INF/services/org.oncraft.audio.pcm.AudioDecoderProvider`.
`AudioDecoderRegistry` validates extensions, drops unavailable providers and
resolves duplicates by priority. `DecoderFactory` in `:audio-openal` owns the
lazily discovered registry.

Built-in providers:

| Provider id | Extensions | Backend | License | Priority |
|---|---|---|---|---|
| `openal-wav` | `wav` | JDK RIFF parser, PCM8/16/24 → PCM16 | Apache-2.0 | 0 |
| `openal-ogg` | `ogg` | LWJGL `stb_vorbis` | BSD-3-Clause (LWJGL) | 0 |
| `native-minimp3` | `mp3` | bundled JNI cdylib, minimp3-sys 0.6 C decoder | MIT | 100 |
| `native-claxon` | `flac` | bundled JNI cdylib, claxon | Apache-2.0 | 100 |
| `jlayer-mp3` | `mp3` | JLayer JAR (optional module) | LGPL-2.1 | 0 |
| `jflac-flac` | `flac` | jFLAC JAR (optional module) | LGPL-2.1 | 0 |

Higher priority is deliberate: when the optional LGPL module is present
together with the native library, the permissive native decoder wins. The
LGPL providers remain usable standalone (for example if the native build is
skipped) but are never selected over the default permissive path.

## Default behavior

| Codec | Default public build | With native build skipped | With `:audio-codecs-lgpl` only |
|---|---|---|---|
| WAV | supported | supported | supported |
| OGG Vorbis | supported | supported | supported |
| MP3 | supported via minimp3 | `UnsupportedAudioCodecException` | supported via JLayer |
| FLAC | supported via claxon | `UnsupportedAudioCodecException` | supported via jFLAC |

`UnsupportedAudioCodecException` is an ordinary `IOException`. The OpenAL
backend logs the failure and returns `AudioStreamHandle.INVALID` (streams) or
skips the sound (buffered effects/music); it never crashes the game loop.

## Native MP3/FLAC codecs

### Crate and JNI contract

`render-client-rs/crates/audio-codecs-native` builds the cdylib
`oncraft_audio_codecs` (Windows: `oncraft_audio_codecs.dll`). MP3 uses the raw
`minimp3-sys` 0.6 bindings (MIT), deliberately not the `minimp3` 0.6.1 safe
wrapper, which depends on the vulnerable `slice-ring-buffer`
(RUSTSEC-2025-0044). FLAC uses claxon (Apache-2.0). It has two JNI entry points,
both taking the whole file as `byte[]`:

```text
NativeAudioCodecs.decodeMp3Native(byte[]) -> byte[]?   // IOException on bad input
NativeAudioCodecs.decodeFlacNative(byte[])-> byte[]?   // IOException on bad input
NativeAudioCodecs.nativeVersion()          -> String   // load probe
```

The returned payload is:

```text
offset  size  meaning
0       4     sample rate, little-endian u32
4       2     channel count, little-endian u16 (1 or 2)
6       2     reserved, zero
8       ..    interleaved signed 16-bit little-endian PCM
```

Rust errors are translated to `java/io/IOException`; panics are caught at the
FFI boundary and also surface as `IOException`. The Rust core never calls the
JVM except through these entry points.

### Gradle build and packaging

`:audio-openal:buildNativeAudioCodecs` runs cargo and stages the library as a
JVM resource:

```text
audio-openal/build/generated/native-resources/
  native/<os>-<arch>/oncraft_audio_codecs.dll   (or .so / .dylib)
```

`processResources` depends on the task, so the DLL is packaged inside the
`audio-openal` JAR and is **not checked into git**. At runtime,
`NativeAudioCodecs` extracts it once per SHA-256 content hash under
`<tmp>/oncraft-audio-codecs/<hash>/` and calls `System.load`.
A missing library, unsupported platform, extraction failure or missing JNI
symbol is cached as unavailable; the native providers are filtered out and
MP3/FLAC report the unsupported-codec error.

Commands:

```powershell
# Default: build + bundle the native codecs, then run audio tests
.\gradlew.bat :audio-openal:test

# Explicitly build without Rust (MP3/FLAC become unsupported at runtime)
.\gradlew.bat :audio-openal:test "-Poncraft.audio.native.skip=true"

# Build only the staged native resource
.\gradlew.bat :audio-openal:buildNativeAudioCodecs -Poncraft.audio.native.profile=release

# Rust tests (FLAC fixture encoded in-memory with flacenc; minimal silent MP3)
cd render-client-rs
cargo test -p oncraft-audio-codecs-native
cargo fmt --check
cargo clippy -p oncraft-audio-codecs-native --all-targets --no-deps -- -D warnings
```

`-Poncraft.audio.native.profile=debug` uses the cargo debug output instead of
`--release` during local iteration. With
`-Poncraft.audio.native.skip=true` any previously staged resource is removed
from `build/resources/main/native`, so a stale DLL cannot be reused silently.

### Packaging and launchers

No manual DLL copy is required in `scripts/Start-OnCraftNative.ps1` or
`play-*.bat`: the library is a normal `audio-openal` JAR resource and is
extracted by `NativeAudioCodecs` at first use. The portable race-demo archive
(`:packaging`) does not include the audio backend and needs no change. A future
installer that ships `audio-openal` must include the generated resource from
that module's JAR; it must not copy the DLL from `render-client-rs/target`
independently, because the JAR is the packaging boundary.

### Platform scope

The Gradle task builds the **host** platform only (no cross-compilation):
Windows x86-64 is the tested target; the loader and file naming also support
Linux x86-64/aarch64 and macOS x86-64/aarch64 when the project is built there.
A public Windows export therefore ships only the Windows x86-64 DLL. Builds on
other platforms must build their own artifact on that platform; the DLL is not
portable across operating systems.

Rust/cargo is a build prerequisite for the default audio codec set, the same
toolchain used by `render-client-rs`. A C compiler is also required because
`minimp3-sys` compiles the bundled minimp3 C sources through the `cc` crate
(MSVC build tools on Windows, the usual system compiler on Linux/macOS).
Environments without Rust must pass `-Poncraft.audio.native.skip=true` and lose
MP3/FLAC playback, never crash.

## Optional LGPL module

`:audio-codecs-lgpl` is included in `settings.gradle.kts` so it can be built and
tested, but it is **not** a dependency of `:audio-openal`, `:audio-engine`,
`:ui-desktop` or `:render-lwjgl`.

Private local build with both native and LGPL fallback:

```powershell
.\gradlew.bat :ui-desktop:run "-Poncraft.audio.lgplCodecs=true"
```

That flag adds `runtimeOnly(project(":audio-codecs-lgpl"))` to `:audio-openal`.
It must never be enabled for a public export.

Public/permissive export rules:

1. Build without `-Poncraft.audio.lgplCodecs=true`.
2. Do not add `:audio-codecs-lgpl` to any published application or distribution.
3. Verify the runtime classpath has no `javazoom:jlayer` or `org.jflac:jflac-codec`:
   `.\gradlew.bat :audio-openal:verifyPermissiveRuntimeClasspath`
4. `.\gradlew.bat checkLicense --no-parallel` must pass. The license report
   intentionally excludes `:audio-codecs-lgpl`; the module is documented
   separately in `THIRD-PARTY.md`.
5. Keep the generated native DLL in the `audio-openal` resource tree/JAR; it is
   permissive and is the default MP3/FLAC path.

## Adding or replacing a provider

1. Implement `AudioDecoderProvider` in a module that depends on
   `:audio-engine` (do not add a reverse dependency from `:audio-engine`).
2. Return `PcmDecoder` chunks of signed 16-bit little-endian interleaved PCM.
3. Declare the provider in
   `src/main/resources/META-INF/services/org.oncraft.audio.pcm.AudioDecoderProvider`.
4. Use `priority` only to resolve an intentional duplicate; the native
   permissive providers use 100.
5. Add tests for valid input, EOF/chunking, malformed input and provider
   discovery.
6. Record the dependency and license in `docs/THIRD-PARTY.md`; LGPL/GPL-family
   providers belong in a non-default module and must be omitted from exports.

## Limitations

- Decoding is whole-file: the JVM reads the file into memory and the native
  library returns one PCM payload. Large music tracks need memory proportional
  to the decoded PCM; streaming decode/seek is future work.
- MP3 handling is minimp3; very unusual/invalid streams may be rejected.
- FLAC supports mono/stereo and bit depths 1–32, downshifting to PCM16.
- The native library is built for the host OS/architecture; there is no
  cross-compilation matrix yet.
- WAV/OGG behavior, the OpenAL thread model, source pool and buffer cache are
  unchanged.

## Licensing summary

- Default/public audio path: Apache-2.0 engine code, BSD-3-Clause LWJGL,
  MIT minimp3-sys, Apache-2.0 claxon, MIT/Apache-2.0 jni. Permissive-only.
- LGPL-2.1 JLayer/jFLAC remain only in the optional `:audio-codecs-lgpl`
  module; they are unmodified, dynamically linked JARs and are not part of the
  default or public distribution. Their obligations (notice, source
  availability, relinking ability) apply only if that module is distributed.
- Do not describe JLayer/jFLAC as Apache-2.0 and do not fold them into the
  permissive artifact.
