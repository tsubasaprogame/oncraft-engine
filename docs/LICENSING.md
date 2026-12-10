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
2. **No GPL, LGPL, AGPL or SSPL in engine core or shipped modules.** The Rust
   allow-list denies them implicitly (anything not listed is denied). The Gradle
   allow-list is equally explicit. Existing LGPL audio JARs are a scoped,
   documented exception and a release blocker for a permissive-only artifact
   (see THIRD-PARTY.md).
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

## Gates

```bash
# Rust: licenses, advisories, bans (wildcards/duplicates) and sources.
cargo deny --manifest-path render-client-rs/Cargo.toml check licenses advisories bans sources
cargo deny --manifest-path render-schema/rust/Cargo.toml check licenses advisories bans sources
cargo deny --manifest-path render-schema/codegen/Cargo.toml check licenses advisories bans sources

# JVM: all modules' runtimeClasspath against config/allowed-licenses.json.
./gradlew checkLicense --no-parallel
# Report: build/reports/dependency-license/index.html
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
