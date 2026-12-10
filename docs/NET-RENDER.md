# Net Render Demo (host-authoritative network snapshots -> playable native client)

`:net-render-demo` makes the existing host-authoritative TCP network mode visible without changing
the render contract or the wgpu renderer. A client consumes canonical `WorldSnapshot` messages from
`:net-mode`, converts them into a schema-v1 `RenderSnapshot` entity/camera scene, and serves that
snapshot over the existing `RenderTcpServer` transport. The native client then connects to the
render port exactly as it does for the race demo or render bridge.

In playable mode the same native window sends W/S/A/D/Space/R as `SET_VEHICLE_INPUT` commands over
the render TCP transport. The bridge validates and coalesces that input, then the demo loop forwards
at most one generic `thrust`/`turn`/`brake` frame per host tick to its authoritative
`NetworkWorld`.

```text
native window input ── SET_VEHICLE_INPUT ── RenderTcpServer ── NetRenderInput (validate + coalesce)
                                                                        │
                                                                        ▼ at most 1 frame / tick
NetworkHost (authoritative NetworkWorld) ◀── NetCommand(thrust/turn/brake) ── demo loop
        │  canonical Snapshot JSON over TCP (schema v1)
        ▼
NetworkClient ── NetWorldStateCodec.parse ── NetRenderMapper.map
        │                                         │
        │                                         ▼
        │                               RenderSnapshot (system=net-demo)
        │                                         │
        └──────────── caller loop ────────── RenderTcpServer (JSON Lines, schema v1)
                                                  │
                                                  ▼
                                         native client (CHASE camera)
```

## Module layout

| Module | Responsibility |
|---|---|
| `:net-protocol` | Existing network envelope, sessions, canonical JSON. |
| `:net-mode` | Existing TCP host/client, deterministic `NetworkWorld`, snapshots. |
| `:net-render-demo` | Snapshot parsing, pure mapping, render TCP bridge, CLI modes, launcher task. |

New sources live in `net-render-demo/src/main/kotlin/org/oncraft/net/render`:

```text
NetRenderMapper      pure WorldSnapshot -> RenderSnapshot mapping
NetWorldStateCodec   parser for the canonical Snapshot.state JSON
NetRenderInput       render-command validation and latest-input coalescing
NetRenderBridge      owner of the existing RenderTcpServer
NetRenderCli         --host / --client / --solo / --smoke / --net-input loop
NetRenderMain        process entry point
```

The module depends on `:net-mode`, `:net-protocol`, `:render-api`, `:render-bridge`, `:core` and
Jackson for the state parser. It does not modify the render contract, `wgpu-renderer`, skinning,
asset residency, physics or animation code.

## Snapshot mapping

`NetRenderMapper` is pure and deterministic: no wall clock, RNG, mutable state or platform-specific
math.

- **System and phase:** `systemId = "net-demo"`, `worldPhase = RESOLVING`.
- **Players:** sorted by `playerId`; entity order is therefore independent of packet and join order.
- **Entity ids:** `net-player-<playerId>`.
- **Positions:** world `x` → render `x`, world `y` → render `z`; render `y` is the fixed
  `ENTITY_HEIGHT = 0.75` m (the box is 1.5 m tall).
- **Heading:** render yaw for a model whose local forward is `+Z`:
  `yaw = normalize(PI / 2 - heading)`. This keeps the native CHASE camera behind the entity and
  makes the forward direction follow the authoritative world velocity direction.
- **Shape:** `BOX` with scale `(1.8, 1.5, 3.0)`.
- **Colours:** an 8-entry palette indexed by a stable hash of the player id. The same player keeps
  the same colour when other players join or leave.
- **Camera:** `CHASE` targeting the local player's entity with fixed
  `distance = 14.0` and `height = 7.0`. If the local player is not in the snapshot (or the caller
  passes an unknown id), the camera falls back to `ORBIT`.
- **Before the first snapshot:** `map(null, id)` returns `null`, so nothing is published—no
  entities and no camera.
- **Sequence/tick:** both come from the authoritative world tick.

The native client additionally sorts entities by id, so the order is deterministic twice over.

## Playable controls and input mapping

Run the native window with `--net-input` (the launcher does this automatically):

| Key | Meaning |
|---|---|
| `W` / `S` | throttle forward / reverse (`throttle = +1` / `-1`) |
| `A` / `D` | steer left / right (`steer = -1` / `+1`) |
| `Space` | handbrake |
| `R` | reset (sent once; acknowledged but ignored by `NetworkWorld`) |

Opposite keys cancel. The native client sends `SET_VEHICLE_INPUT` at a 15 Hz heartbeat and
immediately when a key changes. It never requires race-only snapshot fields: any entity/camera
`RenderSnapshot` is rendered, and the same input stays available to the user.

`NetRenderInput` validates the render command:

- `throttle` and `steer` must be finite and are clamped to `-1..1`;
- `brake` must be finite and is clamped to `0..1`;
- `handbrake` is a boolean; while held it maps to a full brake (`brake = 1.0`);
- omitted fields keep their previous value, matching the additive `RenderCommand` contract;
- non-finite values reject the whole command with `INVALID_INPUT`;
- `reset` has no game-agnostic equivalent, so it is acknowledged and ignored.

The bridge maps the validated intent onto the game-agnostic `NetworkWorld` commands:

| Render input | `NetCommand` |
|---|---|
| `throttle` | `thrust` with `amount` |
| `steer` | `turn` with `amount` |
| `brake` (or held handbrake) | `brake` with `amount` |

All other render commands (for example `START_TURN`) are rejected with
`accepted=false, code=READ_ONLY_NET_DEMO`; they never reach the host world. Commands with a wrong
schema version are rejected with `INCOMPATIBLE_SCHEMA`.

### Cadence and coalescing

The bridge stores only the latest validated input. The demo loop reads it once per host tick and
sends at most one network input frame (`thrust` + `turn` + `brake`) per tick, so a burst of native
key events or socket commands collapses to the newest values instead of growing the network
sequence or flooding the host. Pacing belongs to the caller loop; `NetRenderInput` itself has no
wall clock, RNG or threads.

### Scripted demo mode

`--solo` without `--net-input` keeps the old deterministic local script, which is useful for
headless smoke runs and reproducible demos. `--net-input` replaces the local script with native
input, so the local player stands still until the window sends its first frame.

## Run modes

### Headless host

```powershell
.\gradlew.bat :net-render-demo:run --args="--host --bots 2" --console=plain
```

Starts only `NetworkHost` and its fixed-step `NetworkWorld` loop. Bots send the same deterministic
input script used by `:net-mode`'s demo. The host port is printed; port `0` means an OS-assigned
ephemeral port. There is no render server in this mode.

### Client

```powershell
.\gradlew.bat :net-render-demo:run `
  --args="--client --host-port 63973 --render-port 4747 --player-id player-1 --bots 1" `
  --console=plain
```

Connects to an existing `NetworkHost`, polls it, maps every new snapshot and serves
`RenderSnapshot` over the render TCP port. Then start the native client:

```powershell
render-client-rs\target\release\oncraft-native.exe --host 127.0.0.1 --port 4747
```

The client does not simulate. Without `--net-input` it is a pure viewer of the authoritative
snapshots; with `--net-input` it forwards coalesced vehicle intent to the host loop.

### Solo

```powershell
.\gradlew.bat :net-render-demo:run --args="--solo --bots 1" --console=plain
```

Starts a host on an ephemeral port, one local client (`player-1` by default), optional bots and the
render server in one process. Both actual ports are printed:

```text
net-render-demo: mode=solo host=127.0.0.1:63973 render=127.0.0.1:4747 player=player-1 bots=1
```

In solo mode the local client sends the deterministic input script unless `--net-input` is passed,
so the CHASE camera moves even without bots. Additional bots make the other entities move too.

For a playable run, pass `--net-input` and start the native window with `--net-input`:

```powershell
.\gradlew.bat :net-render-demo:run --args="--solo --bots 1 --net-input" --console=plain
render-client-rs\target\release\oncraft-native.exe --window --net-input --port 4747
```

### Smoke

```powershell
.\gradlew.bat :net-render-demo:run --args="--solo --smoke --bots 1" --console=plain
```

`--smoke` bounds the loop (`--ticks`, default 240 at 60 Hz) and exits `0` only after at least one
render snapshot with entities was published. A run that produces no entity snapshot exits `1`.
`--smoke` is valid with `--solo` and `--client`.

### Help

```powershell
.\gradlew.bat :net-render-demo:run --args="--help" --console=plain
```

## Launcher

`play-net-render.bat` starts the solo demo and the native client against the chosen render port:

```powershell
.\play-net-render.bat
.\play-net-render.bat -SmokeTest
.\play-net-render.bat -Port 4748 -Backend gl
```

It is a thin wrapper around the existing native launcher:

```powershell
.\scripts\Start-OnCraftNative.ps1 -NetRender -Port 4747
```

The `-NetRender` mode uses the dedicated Gradle task `:net-render-demo:runSolo`, which passes
`--solo --bots 1 --net-input --render-port <Port>` to the demo. The native window is started with
`--net-input` and the same transport (`--protocol auto`) as the race/presentation paths; it does not
use `--race`, so no race-only snapshot fields are required. In `-SmokeTest` the launcher keeps the
solo host alive until the native headless client has finished, then verifies the native summary:

- `system=net-demo`
- `entities>=1`
- `camera=CHASE`

The headless smoke client does not send input, so its assertions stay deterministic.

It exits `0` only when all three are present. The demo process is always stopped in the launcher's
`finally` block.

## Tests

```powershell
.\gradlew.bat :net-render-demo:test :net-render-demo:check --console=plain
```

Coverage:

- `NetRenderMapperTest` — player order and entity ids, position/height/heading/yaw mapping, stable
  per-player colours, local-player CHASE camera, unknown-player ORBIT fallback, `null` snapshot and
  empty snapshot behaviour.
- `NetRenderInputTest` — neutral input, throttle/steer/brake clamping, omitted fields, handbrake
  mapping, non-finite rejection, reset, unsupported commands and command coalescing.
- `NetRenderIntegrationTest` — real `NetworkHost` + `NetworkClient` + `RenderTcpServer` on
  ephemeral ports; a fake TCP reader receives a valid `RenderSnapshot` with the expected entity and
  CHASE camera. Vehicle input sent over the render socket moves and steers the host player, and
  snapshots reflect it. Invalid/unsupported commands are rejected without mutating the world.
- `NetRenderSoloSmokeTest` — bounded `--solo --smoke` runs with and without `--net-input`, no native
  window; asserts exit `0` and that the demo served entity snapshots and printed both actual ports.

All tests bind port `0`. Every test closes the client, host and render server in `finally`.

## Limits and non-goals

- Loopback only (`127.0.0.1`); no LAN/WAN discovery, NAT traversal, matchmaking or TLS.
- No client prediction, reconciliation, rollback, interpolation or lag compensation in this demo.
  The native client displays exactly the latest authoritative snapshot and sends plain intent.
  The additive `:net-prediction` foundation is documented in [NET-PREDICTION.md](NET-PREDICTION.md)
  and is not wired into this bridge yet.
- No authentication or anti-cheat: any local process on the loopback render port can send
  `SET_VEHICLE_INPUT`. The host still validates and clamps values, and all authority stays in
  `NetworkWorld`.
- Input is intentionally bounded to at most one coalesced frame per host tick; the 15 Hz native
  heartbeat is not a simulation rate.
- No interpolation or TAA integration in the wgpu client for this demo; positions jump at the
  network tick rate if the client polls slower than the host.
- JSON Lines schema v1 only. Binary schema v2 intentionally does not carry entity/camera channels.
- `RenderTcpServer` serves one active render client at a time. Multiple network players are
  supported by the host; the render transport is a single-viewer window.
- The demo forwards only vehicle axes. Other UI/gameplay commands are rejected as read-only, and
  `reset` is acknowledged but ignored by `NetworkWorld`.
- `NetworkWorld` is the generic 2D demo world, not the spaceship/flight simulation. This is a
  visible transport, mapping and input demo, not a gameplay integration.
- No persistence, rate limiting, authentication or dedicated-server supervision.
