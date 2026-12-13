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

The optional `--prediction` switch wires the additive `:net-prediction` engine into the same loop.
The local client then applies each input frame to a local prediction world immediately and
reconciles the merged view against buffered server snapshots; the render contract and the native
client are unchanged. `--interpolation-delay-ticks N` additionally samples remote players from a
bounded authoritative history so they move between snapshots instead of stepping at the snapshot
rate.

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

With `--prediction` the caller-loop box also owns a `PredictionEngine`: the same local input frame
is applied once to the prediction world, snapshots are buffered/reconciled, and the mapper receives
the merged predicted-local + authoritative-remote `WorldSnapshot`.

## Module layout

| Module | Responsibility |
|---|---|
| `:net-protocol` | Existing network envelope, sessions, canonical JSON. |
| `:net-mode` | Existing TCP host/client, deterministic `NetworkWorld`, snapshots. |
| `:net-prediction` | Deterministic prediction engine, history, reconciliation and stats. |
| `:net-render-demo` | Snapshot parsing, pure mapping, render TCP bridge, CLI modes, launcher task. |

New sources live in `net-render-demo/src/main/kotlin/org/oncraft/net/render`:

```text
NetRenderMapper      pure WorldSnapshot -> RenderSnapshot mapping
NetWorldStateCodec   parser for the canonical Snapshot.state JSON
NetRenderInput       render-command validation and latest-input coalescing
NetRenderBridge      owner of the existing RenderTcpServer
NetPredictionSession prediction engine + delayed snapshot buffer + merged/interpolated view
NetRenderCli         --host / --client / --solo / --smoke / --net-input / --prediction /
                     --interpolation-delay-ticks / heartbeat+reconnect supervision loop
NetRenderMain        process entry point
```

The module depends on `:net-mode`, `:net-prediction`, `:net-protocol`, `:render-api`,
`:render-bridge`, `:core` and Jackson for the state parser. It does not modify the render contract, `wgpu-renderer`, skinning,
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

## TLS and shared-secret authentication

The render demo passes the same `NetworkHost` / `NetworkClient` transport factories as any other
caller. TLS and auth are off by default; `--tls`, `--tls-keystore`, `--tls-password`,
`--tls-truststore`, `--tls-client-auth` and `--auth-token` opt in. The render contract and
`RenderSnapshot` do not change. See [NET-TLS.md](NET-TLS.md) for the trust model, keystore setup,
flag semantics and limits. Passwords and tokens are never echoed by the demo.

The launcher exposes the same options through `-Tls`, `-TlsKeystore`, `-TlsPassword`,
`-TlsTruststore`, `-TlsTrustPassword`, `-TlsClientAuth`, `-TlsServerName` and `-AuthToken`
(see [Launcher](#launcher)). Value-bearing options are handed to the demo through
`ORG_GRADLE_PROJECT_*` environment variables rather than `-P` command-line properties, so
keystore paths and passwords that contain spaces survive the `cmd /s /c` argument chain. The
launcher also refuses `-Tls` without `-TlsKeystore`/`-TlsPassword`, which the host would reject.

The client verifies the server certificate against the dialed address
(`endpointIdentificationAlgorithm = "HTTPS"` in `:net-tls`). A certificate whose SAN does not
cover the connect host (by default `127.0.0.1`) fails the handshake and the demo reports
`handshake did not complete`; build the keystore per the [NET-TLS.md](NET-TLS.md) example with
`SAN=dns:localhost,ip:127.0.0.1`.

## Liveness and automatic reconnect

Clients in `--solo` and `--client` send a protocol `ping` every `--heartbeat-interval-ms`
(default 2000) and treat a host that sends nothing for `--heartbeat-timeout-ms` (default 6000) as
gone (`HEARTBEAT_TIMEOUT`). Any inbound frame, including the automatic `pong`, refreshes the
deadline. `--no-heartbeat` disables pings.

After a transport failure or missed heartbeat the client reconnects automatically under the same
`--player-id` with exponential backoff:

| Flag | Default | Meaning |
|---|---|---|
| `--reconnect-initial-delay-ms` | `250` | first retry delay, `0..60000` |
| `--reconnect-max-delay-ms` | `2000` | backoff cap, `0..60000` |
| `--reconnect-attempts` | `0` | give up after N failures; `0` retries until exit |
| `--no-reconnect` | off | close on a transport failure instead of retrying |

The host side of the same supervision is `--heartbeat-ticks` (default `600`, `0` disables): a
connection that sends no frame for that many host ticks is closed and recorded as
`HEARTBEAT_TIMEOUT`; a ready player then enters the normal `--grace-ticks` window. `--solo
--no-heartbeat` also defaults `--heartbeat-ticks` to `0`, because the bundled local client would
otherwise be dropped. `--heartbeat-ticks` is a host/solo option.

During a reconnect the loop stops sending local input, does not require a snapshot for every host
tick, and logs `connection=reconnecting` in periodic status lines. When the client installs a new
session (`connectionEpoch` changes), the loop clears `lastObservedSnapshotTick`, `latestWorld` and
the published-state markers and resets the prediction session, so a restarted host whose ticks
start over cannot freeze the render view. The host keeps the player position only when the same
host process is still inside `--grace-ticks`; a restarted host starts a new world.

## Client-side prediction (`--prediction`)

`--prediction` is additive and off by default; without it the loop maps the latest authoritative
snapshot exactly as before. It is valid for the modes with a local client (`--solo`, `--client`)
and rejected with `--host`.

```powershell
.\play-net-render.bat                                    # unchanged default (no prediction)
.\play-net-render.bat -Prediction                        # launcher switch for the demo CLI flag
.\play-net-render.bat -Prediction -PredictionDelayTicks 3
.\play-net-render.bat -InterpolationDelayTicks 2
.\gradlew.bat :net-render-demo:run --args="--solo --bots 1 --prediction" --console=plain
.\gradlew.bat :net-render-demo:run --args="--solo --bots 1 --prediction --prediction-delay-ticks 3" --console=plain
```

The launcher switches map to the demo CLI flags through the `:net-render-demo:runSolo` task:
`-Prediction` → `-PnetRenderPrediction=true` → `--prediction`,
`-PredictionDelayTicks N` → `--prediction-delay-ticks N`,
`-InterpolationDelayTicks N` → `--interpolation-delay-ticks N` (the CLI implies `--prediction`
from the interpolation flag alone).

`NetPredictionSession` owns one `PredictionEngine` for `--player-id`. Per loop tick:

1. the local input frame is read once (native coalesced input with `--net-input`, otherwise the
   deterministic solo script);
2. that exact frame is sent to the host and applied once to `PredictionEngine.applyLocalInput`,
   which steps the predicted world exactly one host tick;
3. every new authoritative snapshot is fed to the session in arrival order;
4. the render snapshot is published from the merged view when its canonical state changed.

### Snapshot delay

`--prediction-delay-ticks N` (0..120, default 0) buffers server snapshots for `N` ticks before
reconciling them, simulating latency on loopback. The first snapshot is applied immediately because
a client cannot predict before it has authoritative state; later snapshots are released once at
least `N` newer snapshots are buffered. With `N > 0` the predicted tick runs ahead of the applied
server tick and reconciliation replays the unacknowledged local inputs. Duplicate and older
snapshots reach the engine unchanged and are reported as `IGNORED_DUPLICATE` / `IGNORED_OLD`.

### Merged render view

The published `WorldSnapshot` is built from:

- the predicted local player at `PredictionEngine.predictedTick`;
- remote players copied from the newest authoritative snapshot, or sampled from the bounded
  interpolation history when `--interpolation-delay-ticks` is enabled;
- both lists sorted by `playerId`.

`NetRenderMapper` therefore keeps its existing `net-player-<id>` ids, palette colours, box geometry,
`ENTITY_HEIGHT`, yaw mapping and CHASE camera. The predicted local player changes every local tick,
so the native window shows motion between and after server snapshots. Without interpolation remote
players step at the authoritative snapshot rate; with interpolation their display position is
sampled between authoritative snapshots. The render protocol remains schema v1 and the native
client is not changed.

### Remote interpolation (`--interpolation-delay-ticks`)

`--interpolation-delay-ticks N` (0..1000) enables remote interpolation and implies `--prediction`.
It is off unless the flag is present, so the default and prediction-only paths are unchanged and
are covered by tests.

```powershell
.\gradlew.bat :net-render-demo:run --args="--solo --bots 1 --interpolation-delay-ticks 2" --console=plain
.\gradlew.bat :net-render-demo:run --args="--solo --bots 1 --prediction --interpolation-delay-ticks 2" --console=plain
```

Per loop tick:

1. every new authoritative snapshot is parsed, stored as `latestWorld`, and fed to
   `RemoteInterpolationBuffer` on arrival (independently of `--prediction-delay-ticks`);
2. the local input frame is applied once to the prediction world, exactly as before;
3. the merged view samples remote players at `latestRemoteTick - N` (or an explicit caller render
   tick via `PredictionEngine.renderState` / `NetPredictionSession.mergedSnapshot(renderTick)`);
4. the local player always comes from prediction and is never sampled from authoritative history.

Sampling interpolates position and velocity linearly and heading along the shortest wrapped path.
Ticks before the oldest or after the newest retained snapshot clamp; there is no extrapolation. The
history keeps `maxSnapshots = 120` newest entries per remote player. Duplicate and out-of-order
snapshots are ignored. A player that joins begins at its first snapshot; a player that leaves is
removed.

Diagnostics include `interpolation=on|off`, `interpolationDelayTicks`, `bufferedSnapshots`,
`sampledRemoteTick`, `remotePlayers` and `ignoredRemoteSnapshots` alongside the prediction stats.

### Diagnostics

Prediction stats are printed at the existing bounded cadence (tick 1 and every 120 ticks), plus in
the smoke and final summary:

```text
net-render-demo: prediction predictedTick=120 lastServerTick=117 replayCount=3 totalReplayCount=348 positionError=0.000001 headingError=0.000000 corrections=116 historySize=3 lastOutcome=RECONCILED localPlayerPresent=true errorAvailable=true maxPositionError=0.000001 finalPositionError=0.000001 maxHeadingError=0.000001 reconciliations=117 delayTicks=3 pendingSnapshots=3 interpolation=on interpolationDelayTicks=2 bufferedSnapshots=234 sampledRemoteTick=115.000000 remotePlayers=2 ignoredRemoteSnapshots=0
```

`positionError`/`finalPositionError` are the last measured error at the applied server tick;
`maxPositionError` is the largest measured error over the run. `corrections` counts every applied
snapshot after initialisation, `reconciliations` excludes ignored duplicates/older snapshots, and
`pendingSnapshots` shows the delay buffer depth.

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

The smoke summary also reports prediction and interpolation state when those flags are enabled:

```powershell
.\gradlew.bat :net-render-demo:run --args="--solo --smoke --prediction --prediction-delay-ticks 2 --bots 1" --console=plain
.\gradlew.bat :net-render-demo:run --args="--solo --smoke --interpolation-delay-ticks 2 --bots 2 --ticks 120" --console=plain
```

```text
net-render-demo: smoke ok ticks=240 published=240 entities=2 camera=CHASE mode=solo prediction=on interpolation=off
net-render-demo: smoke ok ticks=120 published=120 entities=3 camera=CHASE mode=solo prediction=on interpolation=on
```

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
.\play-net-render.bat -Prediction
.\play-net-render.bat -InterpolationDelayTicks 2
.\play-net-render.bat -Announce -RoomName "My Room"
.\play-net-render.bat -Tls -TlsKeystore C:\certs\keystore.p12 -TlsPassword secret
.\play-net-render.bat -AuthToken mytoken
```

`-Prediction`, `-PredictionDelayTicks` and `-InterpolationDelayTicks` are the only prediction
switches the launcher accepts; they are opt-in and additive, and they apply to the solo host
process only. Without them the launch stays on the unchanged default path.

Discovery and security switches are opt-in and additive too:

- `-Announce` / `-RoomName` map to the demo's `--announce` / `--room-name` (a LAN room
  announcement; `-RoomName` requires `-Announce`).
- `-Tls`, `-TlsKeystore`, `-TlsPassword`, `-TlsTruststore`, `-TlsTrustPassword`,
  `-TlsClientAuth` and `-TlsServerName` map to the demo's `--tls*` flags.
- `-AuthToken` maps to `--auth-token` and works with or without `-Tls`.

All of them apply to the solo host process only. The value-bearing switches (`-RoomName`,
`-TlsKeystore`, `-TlsPassword`, `-TlsTruststore`, `-TlsTrustPassword`, `-TlsServerName`,
`-AuthToken`) are passed to `:net-render-demo:runSolo` through `ORG_GRADLE_PROJECT_*`
environment variables instead of `-P` properties, so values containing spaces (paths,
passwords) are preserved through the `cmd /s /c` argument chain. Secrets are never echoed by
the launcher or the demo.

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
- `NetPredictionSessionTest` — predicted local snapshot before the next server snapshot, lockstep
  reconciliation against a `NetworkWorld` within tolerance, delayed buffering with replay, duplicate
  and old snapshots ignored, remote players taken from the newest snapshot, remote interpolation
  midpoint and authoritative end values, unchanged non-interpolated path, interpolation diagnostics,
  stable ordering, mapper ids/colours/camera and delayed-input validation.
- `NetRenderSoloSmokeTest` — bounded `--solo --smoke` runs with and without `--net-input`, with
  `--prediction` and with `--interpolation-delay-ticks` (no native window); asserts exit `0`, entity
  snapshots, both actual ports and the prediction/interpolation diagnostic lines. Also asserts
  `--prediction` is rejected for `--host`, `--prediction-delay-ticks` requires `--prediction`,
  interpolation implies prediction and requires a local client, reconnect/heartbeat flags validate
  and appear in the status line, the smoke run stays bounded with explicit liveness settings, and
  `--help` documents the flags.

All tests bind port `0`. Every test closes the client, host and render server in `finally`.

## Limits and non-goals

- Gameplay TCP is loopback by default; `--bind` and `--connect` enable LAN sessions, and
  `--announce` publishes the room over UDP for `:net-discovery`. No NAT traversal or matchmaking.
  TLS/auth are available through the `:net-tls` flags documented in [NET-TLS.md](NET-TLS.md).
- Client-side prediction is opt-in and local-player only. Remote players are not predicted; they
  can optionally be interpolated for display with `--interpolation-delay-ticks`, which samples
  authoritative history and never extrapolates. There is no rollback, lag compensation, hit
  detection or multi-local-player prediction. `--prediction-delay-ticks` and
  `--interpolation-delay-ticks` model latency in the demo loop; they are not a network simulation.
  Neither is enabled by default; the launcher exposes them through `-Prediction`,
  `-PredictionDelayTicks` and `-InterpolationDelayTicks`, and neither changes the render protocol
  or native client.
- The render TCP port itself is unauthenticated: any local process on the loopback render port can
  send `SET_VEHICLE_INPUT`. Gameplay auth/TLS protects the network session, not the render bridge.
  The host still validates and clamps values, and all authority stays in `NetworkWorld`.
- Input is intentionally bounded to at most one coalesced frame per host tick; the 15 Hz native
  heartbeat is not a simulation rate.
- No interpolation or TAA integration in the wgpu client itself; this demo interpolates only the
  remote-player display positions sampled from network history. If the caller polls slower than the
  host, remote positions are sampled between snapshots rather than extrapolated.
- JSON Lines schema v1 only. Binary schema v2 intentionally does not carry entity/camera channels.
- `RenderTcpServer` serves one active render client at a time. Multiple network players are
  supported by the host; the render transport is a single-viewer window.
- The demo forwards only vehicle axes. Other UI/gameplay commands are rejected as read-only, and
  `reset` is acknowledged but ignored by `NetworkWorld`.
- `NetworkWorld` is the generic 2D demo world, not the spaceship/flight simulation. This is a
  visible transport, mapping and input demo, not a gameplay integration.
- No persistence or dedicated-server supervision. Host authentication/TLS and an opt-in
  per-connection inbound frame limit (`--rate-limit`) come from `:net-mode`/`:net-tls`; the render
  bridge has no rate limit of its own.
- Automatic reconnect retries the transport only. It does not preserve state across a restarted
  host, does not carry a resume token and does not authenticate the reconnecting peer beyond the
  configured `--player-id` (plus TLS/auth). Heartbeat timeouts use wall-clock time on the client and
  host ticks on the host; neither enters the render contract.
