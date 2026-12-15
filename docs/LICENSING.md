# Licensing policy

OnCraft is distributed under the **Apache License, Version 2.0**. The full text
is in [LICENSE](../LICENSE); required third-party attributions are in
[NOTICE](../NOTICE); the dependency inventory is in
[THIRD-PARTY.md](THIRD-PARTY.md).

This policy applies to engine code, the desktop/native clients, build tooling
and any artifact we publish. Asset provenance is covered separately in
[ASSET-LICENSES.md](ASSET-LICENSES.md).

## Rules

1. **Permissive dependencies only, unless explicitly documented.** The default
   allow-list is MIT, Apache-2.0, Apache-2.0 WITH LLVM-exception, BSD-2-Clause,
   BSD-3-Clause, ISC, CC0-1.0, Zlib, BSL-1.0, Unlicense, 0BSD and Unicode-3.0.
   Vendor spelling is normalized where possible; `org.recast4j:*` has a scoped
   `"Zlib License"` alias in `config/allowed-licenses.json` because its POM does
   not use the SPDX id. This does not widen the global allow-list.
2. **No GPL, LGPL, AGPL or SSPL in engine core or shipped modules.** The Rust
   allow-list denies them implicitly (anything not listed is denied). The Gradle
   allow-list is equally explicit. The default and public audio path is
   permissive-only: WAV/OGG plus the native minimp3/claxon decoders. LGPL-2.1
   JLayer/jFLAC live only in the optional, non-default `:audio-codecs-lgpl`
   module, which must be omitted from public exports (see
   [AUDIO-CODECS.md](AUDIO-CODECS.md) and THIRD-PARTY.md). The only GPL-licensed
   payload permitted in a public artifact is the unmodified OpenJDK runtime
   image bundled as `runtime/` in the portable race-demo package; this is a
   scoped exception with its own notices and is not a library dependency (see
   below).
3. **MPL-2.0 only case by case.** It is never added to the global allow-list.
   A new MPL crate needs an entry in `[licenses.exceptions]` and a written
   justification. The files must remain unmodified or their modifications must
   be published under MPL-2.0, and source must stay available.
4. **Test-only weak copyleft is not shipped.** JUnit 5 is EPL-2.0 and is
   excluded because the Gradle report resolves `runtimeClasspath` only. Do not
   add an EPL/LGPL test dependency to a shipped configuration.
5. **Preserve upstream notices.** Keep the license and NOTICE files inside
   vendored packages. If an Apache-2.0 dependency carries a NOTICE, its
   attributions must reach the root [NOTICE](../NOTICE) or the distribution
   documentation (Apache-2.0 §4(d)).
6. **Record every direct dependency.** Update [THIRD-PARTY.md](THIRD-PARTY.md)
   with name, version, license, purpose and compatibility notes in the same
   change that adds the dependency. Update `NOTICE` when attribution is
   required.
7. **Assets are not code.** Fonts, models, textures and generated maps follow
   [ASSET-LICENSES.md](ASSET-LICENSES.md) and must not be described as
   Apache-2.0 without documented rights.

## Before adding a dependency

1. Find the license in the crate's `Cargo.toml`/published metadata, or in the
   Maven POM **and its parent POM**. Missing POM metadata is not permission:
   trace it to the upstream project.
2. Check that the license is on the allow-list. If it is not, stop and get an
   explicit decision; do not add it and silence the checker.
3. Run the gates below locally.
4. Add the entry to THIRD-PARTY.md and, when required, NOTICE.
5. Prefer the smallest feature set; do not pull optional codecs, TLS stacks or
   native libraries that are not used.

## Optional LGPL audio codecs

`JLayer` 1.0.1 and `jFLAC` 1.5.2 are LGPL-2.1. They are isolated in
`:audio-codecs-lgpl`, an optional module that is not a dependency of
`:audio-engine`, `:audio-openal`, `:ui-desktop` or `:render-lwjgl` and is not
part of the default runtime classpath.

- A public/permissive artifact must not include the module or the
  `-Poncraft.audio.lgplCodecs=true` flag.
- The default MP3/FLAC path is the bundled `audio-codecs-native` cdylib
  (minimp3 MIT, claxon Apache-2.0, jni MIT/Apache-2.0), which is permissive.
- If the LGPL module is distributed by a private build, LGPL-2.1 obligations
  apply: keep the JARs unmodified, provide the license/notice, keep upstream
  source available and preserve the ability to relink. Do not describe these
  JARs as Apache-2.0.
- `checkLicense` intentionally excludes `:audio-codecs-lgpl`; the scoped
  LGPL entries in `config/allowed-licenses.json` exist only for opt-in private
  builds. Verify the default runtime with
  `:audio-openal:verifyPermissiveRuntimeClasspath`.

## Bundled OpenJDK runtime (portable race-demo package only)

The portable Windows race-demo zip (`:packaging:distZip`) contains a reduced
Java runtime image generated at build time with `jlink` and stored in
`runtime/`. The image is an unmodified OpenJDK build from the host JDK
(typically Eclipse Temurin) and is licensed under the **GNU General Public
License, version 2, with the Classpath Exception** (SPDX:
`GPL-2.0-only WITH Classpath-exception-2.0`). It is a separate program, not
part of the Apache-2.0 OnCraft source code, and must not be described as
Apache-2.0.

- This is a **scoped exception** for the bundled `runtime/` directory only.
  `config/allowed-licenses.json` contains one synthetic scoped entry for it
  (`org.oncraft.packaging:bundled-openjdk-runtime`); the global allow-list
  remains permissive-only. No GPL/LGPL library may be added to OnCraft code or
  Gradle module dependencies through this exception.
- The archive keeps the upstream license and notice texts: `runtime/NOTICE`
  (copied from the JDK root, Eclipse Temurin NOTICE), the per-module
  `runtime/legal/<module>/LICENSE`, `ASSEMBLY_EXCEPTION` and
  `ADDITIONAL_LICENSE_INFO` files produced by `jlink`, and a human-readable
  summary at `licenses/OPENJDK-RUNTIME-NOTICE.txt` (source:
  `packaging/src/main/resources/org/oncraft/packaging/OPENJDK-RUNTIME-NOTICE.txt`).
- `runtime/release` records the exact `JAVA_VERSION` and included modules.
  Corresponding source for the OpenJDK/Temurin release is available from
  `https://github.com/adoptium/temurin-build` and `https://openjdk.org/`.
  Redistributors must keep the notices with the image and preserve source
  availability as required by GPLv2+CE.
- If the package is redistributed without `runtime/`, the launcher falls back
  to a host JDK 17+; that fallback does not bundle or distribute OpenJDK.
- The jlink image is generated, not checked in. Do not add a JDK or OpenJDK
  JAR to Gradle dependencies to implement this packaging step.

## Permissive native audio codecs

`render-client-rs/crates/audio-codecs-native` is an Apache-2.0 workspace crate
that links minimp3-sys 0.6.x (MIT, raw bindings), claxon 0.4.x (Apache-2.0),
jni 0.21.x (MIT OR Apache-2.0) and test-only flacenc 0.5.x (Apache-2.0). The
Gradle `:audio-openal:buildNativeAudioCodecs` task builds the cdylib and
packages it as a JVM resource; the binary is generated, not checked in.
Rust/cargo and a C compiler (for minimp3-sys/`cc`) are build prerequisites for
the default codec set.

## Gates

```bash
# Rust: licenses, advisories, bans (wildcards/duplicates) and sources.
cargo deny --manifest-path render-client-rs/Cargo.toml check licenses advisories bans sources
cargo deny --manifest-path render-schema/rust/Cargo.toml check licenses advisories bans sources
cargo deny --manifest-path render-schema/codegen/Cargo.toml check licenses advisories bans sources

# JVM: all modules' runtimeClasspath against config/allowed-licenses.json.
./gradlew checkLicense --no-parallel
# Report: build/reports/dependency-license/index.html

# Default audio path: MP3/FLAC native tests and LGPL isolation.
cd render-client-rs && cargo test -p oncraft-audio-codecs-native && cd ..
./gradlew :audio-engine:test :audio-openal:test :audio-codecs-lgpl:test
./gradlew :audio-openal:verifyPermissiveRuntimeClasspath
```

Both run in CI:

- `license-audit` (ubuntu-latest) runs the pinned cargo-deny action for all
  three Rust workspaces.
- `gradle-license-audit` (windows-latest) runs `checkLicense`.
- The `rust` job also runs the OCPK property tests explicitly.

## Handling advisories

- Vulnerabilities fail `cargo deny check advisories`. Update the affected crate
  or, if no fixed release exists, document a time-bounded exception in
  `deny.toml` with a reason and a follow-up date.
- Informational "unmaintained" entries are reviewed, not automatically fatal.
- Yanked versions are warnings; replace them when a non-yanked compatible
  release exists.

## Adding a new license to the allow-list

A change to `deny.toml` or `config/allowed-licenses.json` is a policy change.
It must include:

- the exact SPDX identifier(s) and the crate/module that needs it;
- why a permissive alternative is not available;
- the compatibility analysis and any attribution/source obligations;
- an update to this document and THIRD-PARTY.md.

Prefer a scoped `[licenses.exceptions]` entry over widening the global list.
