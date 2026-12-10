# Template game (`:template-demo`)

Status: additive module, 2026-12-10.

`:template-demo` is the "start here" slice: a small but complete game that uses the engine's real
workflow instead of a mock. It combines deterministic ECS simulation, seeded spawning,
SQLite pocket-world save/load, schema-v1 render snapshots and the native wgpu launcher. Copy it as
the skeleton for a new game, then replace the gameplay systems.

The module package is `org.oncraft.template`. It does not add a new engine abstraction; every
dependency is an existing public API.

## 1. What to copy

```text
settings.gradle.kts          include(":template-demo")
template-demo/               the module
play-template.bat            launcher
scripts/Start-OnCraftNative.ps1   -Template mode (already added)
docs/TEMPLATE.md             this document
```

Module dependencies:

| Dependency | Used for |
|---|---|
| `:ecs-core` | `EcsWorld`, `ComponentKey`, entity lifecycle and queries |
| `:ecs-save` | typed component codecs and versioned JSON snapshots |
| `:pocket-worlds` | `PocketWorldRepository`, latest snapshot, save at tick |
| `:world-db` | `WorldDatabase` handle accepted by the repository |
| `:procgen` | `SeededRandom` (SplitMix64) for pickup placement |
| `:render-api` | `RenderSnapshot`, `RenderEntity`, `RenderCamera` |
| `:render-bridge` | `RenderTcpServer` loopback transport |
| `:core` | shared project conventions |

No domain rule is duplicated in the launcher or renderer. The render client receives only the
versioned render contract, and the SQLite layer receives only an already-computed `EcsWorld`.

## 2. Module layout

```text
template-demo/src/main/kotlin/org/oncraft/template/
  TemplateComponents.kt   Position2D, Velocity2D, Pickup, Player, Score, SimulationState, codecs
  TemplateSimulation.kt   fixed-step game loop, seeded spawns, collection, diagnostics, checksum
  TemplateScene.kt        ECS world -> RenderSnapshot entities and CHASE camera
  TemplateServer.kt       RenderTcpServer (JSON schema v1), read-only command policy
  TemplateStore.kt        SQLite pocket-world open/reset/save/load
  TemplateCli.kt          live host, bounded --smoke, options and diagnostics
  TemplateMain.kt         process entry point
template-demo/src/test/kotlin/org/oncraft/template/
  TemplateSimulationTest.kt
  TemplatePersistenceTest.kt
  TemplateSceneTest.kt
  TemplateServerTest.kt
  TemplateCliTest.kt
```

## 3. The game

The initial world is one simulation entity, one player and three seeded pickups. Gameplay is a
small collection game:

- the player follows a fixed ring path and has a real `Velocity2D` component;
- a pickup spawns every 45 ticks at a seeded lane on the same ring, up to 16 pickups;
- when the player is within 1.0 m of a pickup, the pickup is destroyed, its value is added to the
  player's `Score`, and a new pickup is spawned immediately with the next stable serial;
- the render id of a pickup is `pickup-<serial>`; the player is always `player`;
- simulation is 60 Hz and snapshots are published every 2 ticks (30 Hz).

The player path is intentionally deterministic rather than input-driven. Replace it with input,
steering or a behavior tree after copying the module.

### Deterministic loop

```text
stepTick():
  read SimulationState
  spawn due pickups from SeededRandom(seed).fork(spawnSerial)
  move player from tick (fixed ring path, no wall clock)
  collect contacts in ascending pickup serial order
  destroy collected pickup, add score, respawn, advance serial/collected counters
  tick += 1 in the same ECS snapshot
  if tick % 2 == 0 -> return RenderSnapshot
  else -> return null
```

Rules the template enforces:

- all ticks are caller-driven; `stepTick()` advances exactly one tick;
- no wall clock, `kotlin.random`, thread, background worker or hash-order iteration is used;
- every input to the next tick (tick, seed, spawn cursor, next spawn tick, counters, score,
  positions, velocities) lives in the ECS world and is snapshotted;
- `stateChecksum()` is stable across runs and save/load. It excludes entity indices, generations
  and render sequence numbers, which are storage or presentation details.

The main loop may pace itself with `System.nanoTime()`; that only affects when ticks happen, never
their result.

## 4. ECS and save/load boundary

Components:

| Component | Fields |
|---|---|
| `Position2D` | `x`, `y` (finite doubles) |
| `Velocity2D` | `vx`, `vy` |
| `Pickup` | `serial`, `value` |
| `Player` | fixed `playerId` marker |
| `Score` | non-negative score on the player |
| `SimulationState` | tick, seed, spawn serial, next spawn tick, spawned/collected counters |

`TemplateWorld.registry()` registers one `JacksonComponentCodec` per component and
`TemplateWorld.codec()` builds the `EcsSnapshotCodec`. Components are immutable and validate their
ranges in constructors, so a malformed snapshot fails during decode rather than poisoning the
simulation.

`TemplateStore` opens SQLite and exposes only:

```kotlin
store.resetAndCreate(world, seed)  // delete the template world, write tick 0
store.save(tick, world)            // upsert snapshot at (world, tick)
store.loadLatest()                 // highest tick + exact restored EcsWorld
store.info()                       // snapshot ticks, cells, commands
```

The repository preserves entity indices, generations, free slots and component values exactly. A
save at tick N followed by reopen/load/continue produces the same trajectory and score as an
uninterrupted run; this is covered by `TemplatePersistenceTest`.

`--save-every N` writes a snapshot at every completed tick divisible by N; `--save-every 0` keeps
only the initial snapshot and disables further saves. `--load` restores the latest snapshot and
continues from its tick. If no snapshot exists, `--load` exits with a clear usage error.

The database is a pocket-world ECS store, not `GameSave` v1 and not replay-autosave. Do not mix the
three contracts.

## 5. Render boundary

`TemplateScene` maps the world to `RenderSnapshot`:

- `systemId = "template-demo"`;
- fixed `worldPhase = RESOLVING`, empty ships/bodies;
- entity order: `arena-floor`, `arena-marker-00`..`arena-marker-15`, `pickup-<serial>` sorted by
  serial, then `player`;
- floor and markers are boxes; pickups are spheres; the player is a box with an emissive tint;
- camera is `CHASE`, target `player`, distance 16, height 10.

`TemplateServer` publishes the initial snapshot before binding the socket (so an immediate client
sees it), then publishes later snapshots as the loop calls `stepTick()`. JSON Lines schema v1 is
used because entity/camera channels are JSON-only. Every render command is rejected with
`TEMPLATE_READ_ONLY`; input belongs to the simulation, not to the presentation client.

## 6. Run and smoke

Live host + native window:

```powershell
.\play-template.bat
.\play-template.bat -SmokeTest
.\play-template.bat -Backend gl
.\play-template.bat -Port 4748
```

The launcher starts `:template-demo:run`, opens the release native client on the render port and
stops the host when the window closes. `-SmokeTest` runs the native client headless for a bounded
time and asserts:

- a snapshot with `system=template-demo` was received;
- `entities` is non-zero;
- the camera is `CHASE`.

Direct host control:

```powershell
# Fresh world, save every 60 ticks, default DB
.\gradlew.bat :template-demo:run --args="--save-every 60" --console=plain

# Continue from the latest snapshot
.\gradlew.bat :template-demo:run --args="--load" --console=plain

# Choose a DB file and a bounded run
.\gradlew.bat :template-demo:run --args="--db template-demo/build/.run/my.db --ticks 1200" --console=plain

# Headless save/load checks, no native window
.\gradlew.bat :template-demo:run --args="--smoke --ticks 240 --save-every 60" --console=plain
```

Options:

| Option | Meaning |
|---|---|
| `--db <path>` | SQLite file. Live default: `template-demo/build/.run/template.db`; smoke default: `template-demo/build/.run/template-smoke.db`. |
| `--save-every N` | Save at every completed tick divisible by N. Default 60; 0 disables periodic saves. |
| `--load` | Restore the latest snapshot and continue deterministically. |
| `--seed N` | Seed for a fresh run (decimal or `0x...`). Default `0x7E473A119C0D5EED`. |
| `--ticks N` | Bound a run to N ticks; 0 means until stopped. |
| `--port P` | Render TCP port; 0 chooses an ephemeral port. Default 4747. |
| `--smoke` | Bounded headless save/reopen/load/continue check. Recreates the smoke DB world. |

The host also accepts the launcher system properties `oncraft.render.port`,
`oncraft.template.db`, `oncraft.template.saveEvery` and `oncraft.template.load`.

The smoke is destructive only for the selected DB file's `template` world. Use `--db` to point it
at a scratch path if you keep a live world in the default file.

## 7. Replace the gameplay

1. Keep `SimulationState`, `TemplateStore` and the `stepTick()` contract; replace the player path
   and pickup rules with your systems.
2. Add components to `TemplateComponents.kt` and register a codec for each one. A world component
   without a codec fails the save before anything is written.
3. Keep every next-tick input inside the ECS snapshot. If you introduce an RNG cursor, persist it;
   never keep hidden random state in the object.
4. Keep `stepTick()` caller-driven. Pacing, sockets and file IO stay outside the simulation.
5. Map only stable gameplay state to `RenderEntity` ids. Do not add game fields to the render
   contract; extend the versioned contract only when the engine genuinely needs a new channel.
6. Replace the `TemplateServer` command policy only if your game needs input. Reuse
   `RenderTcpServer` and return a stable `CommandAck` code for rejected commands.
7. Update the scene/stability tests and the save/load equivalence test first; they catch most
   determinism regressions.

## 8. Tests

```powershell
.\gradlew.bat :template-demo:test :template-demo:check --console=plain
```

Covered behaviour:

- same seed/ticks -> identical checksum and diagnostics;
- different seed -> different pickup layout;
- pickup spawn/collect/respawn, bounded pickup count and score;
- snapshot cadence at 30 Hz;
- save at tick 240, close, reopen, load, continue to 600 -> identical diagnostics/checksum to an
  uninterrupted 600-tick run;
- scene ids, order, meshes and CHASE camera stability before and after respawns;
- fake TCP client receives the initial schema-v1 snapshot and a `TEMPLATE_READ_ONLY` ack;
- bounded CLI smoke exits 0 with `system=template-demo`, entities, score and checksum.

Scratch DB files live under `template-demo/build/.run/`, never under a system temp directory.

## 9. Limitations

- The template is single-player and presentation-only: no input, multiplayer, NAT traversal or
  dedicated server.
- It uses JSON Lines schema v1 for entities/camera. Binary schema v2 does not yet carry this
  additive channel.
- The pocket-world store is single-writer SQLite. It is not `GameSave` v1, replay autosave or an
  encrypted/cloud save.
- The launcher still needs a built Rust native client; the first `play-template.bat` run may build
  it and take several minutes.
- `--smoke` checks the deterministic save/load path headlessly; the native `-SmokeTest` checks the
  transport and scene separately. Both are cheap, but they are not a substitute for watching the
  live window.
- The fixed player path is a teaching device. Real gameplay should replace it, not keep it as a
  hidden rule.
