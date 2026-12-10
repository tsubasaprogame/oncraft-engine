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
  the car as a red `BOX`. With `-Doncraft.race.bots=N`, up to three coloured
  ghost-car boxes are appended after the player car.
- The camera is `CHASE` with `targetId="car"`, `distance=12` and `height=5`.
- Checkpoints are evaluated in order by `RaceSimulation`; the next pad is
  highlighted green.
- `RaceDemoSimulation` feeds the Jolt progress into the pure `:race-rules`
  `RaceSession`. Race events (phase, lap, best lap, finish and standings) are
  logged, but there is no lap HUD yet. The default demo race is one lap with no
  countdown; both are configurable in code.
- Transport is schema-v1 JSON Lines. Binary schema v2 does not carry entities
  or the camera yet, so the race demo must use the default JSON transport.

## Race rules and AI opponents

The tick-driven rules and driver live in `:race-rules`; see
[docs/RACE-RULES.md](RACE-RULES.md). AI opponents are off by default and opt-in
through a system property:

```bat
gradlew.bat :race-demo:run -Doncraft.race.bots=2
```

The value must be `0..3`. `RaceDemoSimulation` also accepts `botCount` and a
custom `RaceRulesConfig` directly for tests. When setting the property for
`play-race.bat`, pass it through the JVM:

```bat
set JAVA_TOOL_OPTIONS=-Doncraft.race.bots=2
play-race.bat
```

Each bot owns an independent `RaceSimulation` on the same track and starts from
a fixed grid offset. Cars do not collide with other cars, so opponents are
ghost cars: they only share the track and the race classification. They appear
as stable `bot-1`, `bot-2`, `bot-3` entities with distinct colours; the chase
camera stays on the player's red `car`.

## What the demo is not

- No car model, wheels, damage, deformation, engine sound, lap HUD, menus or
  multiplayer. AI opponents are the simple opt-in waypoint ghosts described
  above, not a racing AI.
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

## Portable Windows package

Workstream K adds a self-contained Windows x86-64 archive for the race demo with
the Forza preset selected:

```bat
gradlew.bat :packaging:distZip
```

The zip is written to
`packaging\build\distributions\oncraft-race-demo-<version>-windows-x64.zip` and
contains one top-level directory:

```text
play-forza.bat                       launcher (uses the bundled preset)
scripts\Start-OnCraftPortable.ps1    portable launcher implementation
app\bin\, app\lib\                   :race-demo installDist output and jars
oncraft-native.exe                   release cargo build of oncraft-native
config\forza-superbee.preset.json    Forza telemetry preset
README.txt                           requirements, controls, preset notes
manifest.sha256                      sorted SHA-256 of every packaged file
```

Task graph:

```text
:packaging:distZip
  -> :race-demo:installDist          (bin scripts + lib jars, including Jolt)
  -> :packaging:cargoBuildNative     (cargo build --release -p oncraft-native)
  -> :packaging:classes
```

Extract anywhere and run `play-forza.bat`; the launcher resolves everything
from `%~dp0`/`$PSScriptRoot` and accepts the same switches as the repository
launcher (`-SmokeTest`, `-Port`, `-Backend`, `-Adapter`, `-NoVsync`,
`-NoAudio`, `-Preset`). A JDK 17+ must be installed on the host: the package
does not bundle a Java runtime. Logs go to `.run\logs\<stamp>-<pid>\` inside
the extracted directory.

The archive is deterministic where the JDK zip API allows it: entries are
written in sorted order with a fixed 1980-01-01 DOS timestamp, a fixed DEFLATE
level and no extra fields; `manifest.sha256` is generated from the actual bytes.
The file set and hashes are stable, but the compressed byte stream depends on
the zlib implementation of the JDK that built the archive, so compare extracted
contents rather than raw zip bytes across JDKs. The package is Windows x86-64
only and uses the host JDK; unit tests for the layout, launcher, manifest and
duplicate rejection run without a GPU via `gradlew.bat :packaging:test`.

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
