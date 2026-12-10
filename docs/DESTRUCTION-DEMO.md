# Destruction demo

`play-destruction.bat` is the one-command launcher for the deterministic destruction
vertical slice. `:destruction-demo` owns a Jolt breakable assembly, maps every part to an
entity in the existing render contract and publishes those snapshots over the normal loopback
render TCP transport. The Rust/wgpu native client draws the parts and a chase camera.

```bat
play-destruction.bat
play-destruction.bat -SmokeTest
play-destruction.bat -Backend gl
play-destruction.bat -Port 4748
```

The launcher starts `:destruction-demo:run` on port `4747`, waits for the listener, builds
`oncraft-native` in release mode when needed, and opens the window. Closing the window stops
the demo process. Ctrl+C in the launcher performs the same cleanup.

## What the demo is

- One `JoltPhysicsWorld` with a static ground box and a deterministic ten-part
  `BreakableAssembly` from `JoltDestructionDemo` (chassis, engine, hood, two doors, two front
  wheels, glass and front/rear bumpers).
- Fixed 60 Hz physics. Snapshots are published at 30 Hz with a monotonic `sequence` and `tick`.
- The scene uses `systemId="destruction-demo"` with empty `ships`/`bodies`. All visible
  geometry is in the additive `entities` channel.
- One stable `base` entity plus one stable `part-<PartId>` box per part. Entity order is fixed:
  base first, then parts sorted by id. Per-part colours come from a fixed palette; the current
  transform, rotation and deformation proxy scale/offset come from `AssemblyVisualSnapshot`.
- The camera is `CHASE` with `targetId="part-chassis"`, `distance=9` and `height=4.5`.
- Transport is schema-v1 JSON Lines. Binary schema v2 does not carry entities or the camera,
  so the demo must use the default JSON transport.
- The demo does **not** call `RootSlices.bootstrap`, load content, saves or content registries,
  and it does not read the wall clock or use RNG in simulation state.

## Automatic impact script

There is no manual input. The simulation applies a deterministic physical impulse to one
authored part at fixed ticks. A 660-tick cycle is 11 seconds at 60 Hz.

| Tick | Part | Effect |
|---:|---|---|
| 30 | `hood` | first cosmetic panel detaches |
| 90 | `bumper-front` | front bumper detaches |
| 150 | `door-left` | left door detaches |
| 210 | `door-right` | right door detaches |
| 270 | `wheel-front-left` | left wheel detaches |
| 330 | `wheel-front-right` | right wheel detaches |
| 390 | `glass` | glass detaches |
| 450 | `engine` | heavier engine detaches |
| 510 | `bumper-rear` | rear bumper detaches |
| 570 | `chassis` | heavy hit destroys the assembly and detaches what remains |
| 660 | — | assembly is rebuilt at the same origin and the cycle repeats |

The script lives in `DestructionDemoSimulation.DEFAULT_IMPACT_SCHEDULE`. The demo uses a
custom `DamageRules` with a reduced parent weight so the chain of part hits does not destroy
the chassis before the final scripted chassis impact. Each impulse is large enough to detach
its target but small enough that parts detach one at a time.

## Diagnostics

`DestructionDemoSimulation.diagnostics()` returns stable values: `tick`, attached/detached
part counts, `lastImpactTick`, `lastImpactPart`, `impactCount`, cumulative `eventCount`,
`resetCount` and `sequence`. The main loop logs them periodically:

```text
destruction-demo: tick=120 attached=9 detached=1 lastImpact=hood@30 events=5 resets=0
```

## Ports and properties

| Property | Default | Meaning |
|---|---:|---|
| `oncraft.render.port` | `4747` | loopback render TCP port |

```bat
gradlew.bat :destruction-demo:run -Doncraft.render.port=4748
```

The port must be free. A bind failure exits with code `2`; the launcher also refuses to start
when a listener already owns the port.

## Smoke test

```bat
play-destruction.bat -SmokeTest
```

The smoke run starts the destruction demo and runs:

```text
oncraft-native.exe --connect-seconds 4 --presentation --port 4747
```

without a window. It asserts a `state:`/`final:` line with `system=destruction-demo` and a
non-zero `entities=` count, prints `SMOKE PASS` and exits `0`. Any build, connection or
assertion failure prints `SMOKE FAIL` and exits `1`. The demo is always stopped afterwards.

## Tests

```bat
gradlew.bat :destruction-demo:test :destruction-demo:check --console=plain
```

The tests cover the deterministic initial snapshot and stable entity ids, the authored detach
order, the fixed-cycle reset (constraints, health and attachment), wall-clock-independent
results, scene mapping (ids, colours, proxy scale/offset, camera) and a fake TCP client that
receives the initial snapshot. Jolt tests are reported as skipped when the native runtime is
unavailable.

## Limitations

- The assembly is a box fixture, not a production car asset. There is no welded mesh
  deformation; `proxyScale`/`proxyOffset` only scale and translate the box entities.
- Fixed constraints only. There are no hinges, sliders or per-joint break thresholds.
- No manual control, camera orbit input, HUD, audio, debris particles, fire or smoke.
- No save/replay integration and no multiplayer replication.
- Jolt determinism is same-binary/same-platform only; the pure damage core is deterministic
  across machines, but the physics slice inherits Jolt's limits.
- No renderer or render-contract changes: the demo uses only existing `RenderEntity`,
  `RenderCamera` and `RenderSnapshot` fields.
