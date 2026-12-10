# Net Render Demo (host-authoritative network snapshots -> native client)

`:net-render-demo` makes the existing host-authoritative TCP network mode visible without changing
the render contract or the wgpu renderer. A client consumes canonical `WorldSnapshot` messages from
`:net-mode`, converts them into a schema-v1 `RenderSnapshot` entity/camera scene, and serves that
snapshot over the existing `RenderTcpServer` transport. The native client then connects to the
render port exactly as it does for the race demo or render bridge.

```text
NetworkHost (authoritative NetworkWorld)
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
NetRenderBridge      owner of the existing RenderTcpServer
NetRenderCli         --host / --client / --solo / --smoke loop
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
- **Read-only commands:** the render bridge acknowledges client render commands with
  `accepted=false`, code `READ_ONLY_NET_DEMO`; commands are not forwarded into the host world.

The native client additionally sorts entities by id, so the order is deterministic twice over.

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

The client does not simulate; it is a pure viewer of the authoritative snapshots.

### Solo

```powershell
.\gradlew.bat :net-render-demo:run --args="--solo --bots 1" --console=plain
```

Starts a host on an ephemeral port, one local client (`player-1` by default), optional bots and the
render server in one process. Both actual ports are printed:

```text
net-render-demo: mode=solo host=127.0.0.1:63973 render=127.0.0.1:4747 player=player-1 bots=1
```

In solo mode the local client also sends the deterministic input script, so the CHASE camera moves
even without bots. Additional bots make the other entities move too.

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
`--solo --bots 1 --render-port <Port>` to the demo. The native client is started with the same
transport (`--protocol auto`) as the race/presentation paths; no `--race` input flag is used because
the demo is read-only. In `-SmokeTest` the launcher keeps the solo host alive until the native
headless client has finished, then verifies the native summary:

- `system=net-demo`
- `entities>=1`
- `camera=CHASE`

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
- `NetRenderIntegrationTest` — real `NetworkHost` + `NetworkClient` + `RenderTcpServer` on
  ephemeral ports; a fake TCP reader receives a valid `RenderSnapshot` with the expected entity and
  CHASE camera. Also verifies read-only command rejection.
- `NetRenderSoloSmokeTest` — bounded `--solo --smoke` run with no native window; asserts exit `0`
  and that the demo served entity snapshots and printed both actual ports.

All tests bind port `0`. Every test closes the client, host and render server in `finally`.

## Limits and non-goals

- Loopback only (`127.0.0.1`); no LAN/WAN discovery, NAT traversal, matchmaking or TLS.
- No client prediction, reconciliation, rollback, interpolation or lag compensation. The native
  client displays exactly the latest authoritative snapshot.
- No interpolation or TAA integration in the wgpu client for this demo; positions jump at the
  network tick rate if the client polls slower than the host.
- JSON Lines schema v1 only. Binary schema v2 intentionally does not carry entity/camera channels.
- `RenderTcpServer` serves one active render client at a time. Multiple network players are
  supported by the host; the render transport is a single-viewer window.
- The demo is read-only: native commands are acknowledged as rejected. There is no prediction or
  input forwarding into `NetworkHost`.
- `NetworkWorld` is the generic 2D demo world, not the spaceship/flight simulation. This is a
  visible transport and mapping demo, not a gameplay integration.
- No persistence, rate limiting, authentication or dedicated-server supervision.
