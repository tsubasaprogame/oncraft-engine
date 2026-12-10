# CI policy and hosted-runner budget

## Why a private run can fail in seconds

When the account spending limit is reached, GitHub does not start any job. The
workflow run completes in a few seconds with every job marked `failure`, no
runner name and zero executed steps. That is a billing condition, not a test
failure. The fix is account-level:

1. <https://github.com/settings/billing/budgets> -> **New budget** -> Actions.
2. Set `$0` to stop usage, or a small positive cap to allow an overflow.
3. Enable "stop usage when the budget limit is reached".

Public repositories use free standard runners and are not affected by the
private-repository minute allowance. A self-hosted runner also avoids hosted
minutes.

## What runs when

The workflow filters by changed paths before starting expensive jobs:

| Change | Jobs |
|---|---|
| `*.kt`, `*.kts`, Gradle/build-logic/config/content | Kotlin engine |
| `render-client-rs/**` | Rust renderer |
| `render-schema/**`, `render-api/**`, protocol crate | Render schema |
| Gradle/Cargo manifests, `deny.toml`, license files | License audit |
| Markdown/docs only | nothing (workflow is skipped) |

`changed paths` is a small Linux job; the rest are skipped when their paths did
not change.

## Pull request vs main

- **Pull request**: compile every module (`testClasses`) plus fast core tests
  (engine, ECS, event, modes, input map, Godot migration, render API, network,
  TLS). No full suite, no coverage gates.
- **Push to `main` / manual dispatch**: full `build` with tests and coverage,
  full Rust workspace test, license audits and schema round-trip.

Use `workflow_dispatch` to force the full path without a code change.

## Runner cost

| Runner | Multiplier |
|---|---|
| Linux | 1x |
| Windows | 2x |
| macOS | 10x |

The public engine workflow runs PR Kotlin on Linux (fast compile/tests, no
Windows-only LWJGL natives) and keeps the full Kotlin suite on Windows for
`main`, where audio-openal and render-lwjgl tests need the Windows natives. The
private workflow keeps the full Kotlin build on Windows for UI/Jolt/native-codec
parity but still moves Rust, schema and license jobs to Linux. Changed-path
filters also avoid Windows for docs-only and unrelated changes.

## Local equivalents

```bash
./gradlew testClasses \
  :core:test :engine-core:test :event:test :ecs-core:test \
  :mode-runtime:test :input-actions:test :godot-migrate:test \
  :render-api:test :net-protocol:test :net-mode:test :net-tls:test
./gradlew build -x :render-lwjgl:jacocoTestCoverageVerification
cargo test --manifest-path render-client-rs/Cargo.toml
cargo fmt --manifest-path render-client-rs/Cargo.toml --all -- --check
./gradlew checkLicense --no-parallel
cargo deny --manifest-path render-client-rs/Cargo.toml check licenses advisories bans sources
```
