# OnCraft Engine

Deterministic engine core for a single-player space RPG: domain models and
engines, slice bootstrap, session API, save/replay contracts, a versioned render
contract with a loopback bridge, and a Rust + wgpu render client.

This repository contains **engine code only**. Game content, story, design
documents, UI clients and local tooling are not part of it.

## Structure

| Path | Role |
|---|---|
| `core`, `i18n`, `tick-model`, `save-model`, `replay-model` | Foundation: results, time, persistence contracts |
| `engine-core` | Engine plugins, phases and deterministic frame schedules |
| `asset-pipeline` | SHA-256 content manifest, PNG import, cache and hot reload |
| `render-schema` | Prototype render contract v2 (protobuf) and Kotlin/Rust round-trip harness |
| `*-model` / `*-engine` | Domain: entity, ship, galaxy, combat, activity, dialogue, market, inventory, social, reputation, stat |
| `slices-*`, `session-api` | Bootstrap layers and the `FlightSession` boundary |
| `render-api`, `render-bridge` | Versioned `RenderSnapshot` schema and TCP JSON Lines bridge |
| `render-client-rs` | Rust + wgpu render client (Vulkan/DX12/GL): PBR, CSM, IBL, HDR/ACES, SSAO/bloom, terrain LOD, atmosphere/fog, vegetation and water |
| `audio-engine` | Audio facade and no-op fallback |

## Build

Kotlin engine:

```bash
./gradlew build
```

Rust render client:

```bash
cargo test --manifest-path render-client-rs/Cargo.toml
cargo test --manifest-path render-schema/rust/Cargo.toml
```

A handful of audio/model asset tests are marked `#[ignore]`: they require the
private game content repository and are not part of the engine-only export.

The render bridge and the Rust client are separate processes; the bridge owns
the game loop and publishes snapshots over loopback TCP (JSON Lines, schema 1).

## License and attribution

Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE).

If you use or redistribute this engine or a derivative work, you must keep the
copyright notice and the [NOTICE](NOTICE) file with the distribution, so the
author is credited. Third-party components and their licenses are listed in
NOTICE.

Copyright 2026 tsubasaprogame.
