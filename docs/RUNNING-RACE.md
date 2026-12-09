# Running the race demo

`play-race.bat` is the one-command launcher for the FlatOut-style vertical slice:
a Kotlin Jolt race simulation publishes render entities and a chase camera over
the existing loopback render protocol, and the Rust/wgpu native client draws
them in a window.

```bat
play-race.bat
```

The launcher starts `:race-demo:run` on port `4747`, waits for the listener,
builds `oncraft-native` in release mode when needed, and opens the window with
`--race`. Closing the window stops the demo process. Ctrl+C in the launcher
performs the same cleanup.

```bat
play-race.bat -SmokeTest      rem headless: race-demo + native --race --connect-seconds 4
play-race.bat -Backend gl     rem force a wgpu backend
play-race.bat -Port 4748      rem use another loopback port
```

`play-native.bat` is unchanged and still runs the space bridge.

## Controls

| Input | Action |
|---|---|
| `W` | Throttle forward. |
| `S` | Throttle reverse / brake. |
| `A` / `D` | Steer left / right. |
| `Space` | Handbrake. |
| `R` | Reset the car to the start pose. |

The native client sends `SET_VEHICLE_INPUT` when a key changes and repeats the
current input as a 15 Hz heartbeat. Space HUD actions are not reachable in
`--race` mode; the same keys keep their old meaning without `--race`.

## What the demo is

- `:race-demo` starts `JoltPhysicsWorld` + `RaceTrack` + `RaceSimulation`
  directly. It does **not** call `RootSlices.bootstrap` and does not load
  content, saves, quests or the space session.
- Physics runs at a fixed 60 Hz. Snapshots are published at 30 Hz with a
  monotonic `sequence` and `tick`.
- The snapshot uses `systemId="race-demo"` with empty `ships`/`bodies`. All
  visible geometry is in the additive `entities` channel:
  ground slab, four boundary walls, two obstacles, four checkpoint pads and
  the car as a red `BOX`.
- The camera is `CHASE` with `targetId="car"`, `distance=12` and `height=5`.
- Checkpoints are evaluated in order by `RaceSimulation`; the next pad is
  highlighted green. Lap state is simulated but not shown in a HUD.
- Transport is schema-v1 JSON Lines. Binary schema v2 does not carry entities
  or the camera yet, so the race demo must use the default JSON transport.

## What the demo is not

- No car model, wheels, damage, deformation, engine sound, lap timer, HUD,
  menus, AI opponents or multiplayer.
- No terrain, banked corners or mesh track: the venue is a flat rectangle with
  box walls and obstacles.
- No save/replay integration: a race session is not persisted.
- No gameplay changes to the space bridge, editor or scene formats.

## Smoke test

```bat
play-race.bat -SmokeTest
```

The smoke run starts the race demo and runs:

```text
oncraft-native.exe --race --connect-seconds 4 --presentation --port 4747
```

without a window. It asserts a `state:`/`final:` line with
`system=race-demo` and a non-zero `entities=` count, prints `SMOKE PASS` and
exits `0`. Any build, connection or assertion failure prints `SMOKE FAIL` and
exits `1`. The demo is always stopped afterwards.

## Troubleshooting

**Port already occupied** — the launcher exits with code `2` before starting
anything. Stop the previous bridge/race demo or use `play-race.bat -Port 4748`.
Check with `Get-NetTCPConnection -LocalPort 4747 -State Listen`.

**Jolt is unavailable** — `:physics-jolt` is Windows x86-64 only. Its native
DLL is extracted on first use; the demo exits with a Jolt error on other
platforms.

**Window is black or the car does not move** — check `client.err.log` for
adapter or shader errors and `bridge.out.log` for the periodic
`race-demo: tick=... speed=...` line. Try `play-race.bat -Backend gl` or
`-Backend vulkan`. The demo still simulates when no client is connected, so a
stale connection can be closed and reconnected.

**Keys do nothing** — the window must be focused. `--race` is a client input
mode; without it the same keys retain their space HUD meaning.

**Processes outlive the window** — the launcher stops the demo tree in its
`finally` block. If a leftover JVM still owns the port:

```powershell
Get-NetTCPConnection -LocalPort 4747 -State Listen |
    ForEach-Object { Stop-Process -Id $_.OwningProcess -Force }
```

## Logs

The launcher writes under `.run/logs/<yyyyMMdd-HHmmss>-<launcher pid>/`:
`bridge-build.*.log`, `bridge.*.log` (the race demo), `build.*.log`,
`client.*.log` and `smoke.*.log` during a smoke run.

## Next step

Add a race HUD (speed, next checkpoint, lap timer) and replace the primitive
box car with a real car model. Neither changes the frozen protocol contract:
the entity channel already carries position, rotation, scale, colour and mesh.
