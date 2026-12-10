# Network Mode (TCP, host-authoritative)

`:net-mode` turns the transport-agnostic `:net-protocol` foundation into a runnable,
host-authoritative network mode over TCP. It is pure Kotlin/JVM and adds no networking,
serialization or concurrency dependency: sockets come from the JDK, JSON from `:net-protocol`
(Jackson), and results from `:core`.

The default listener still binds `127.0.0.1`. Passing an explicit `bindAddress` (for example
`0.0.0.0` or a LAN address) on `NetworkHost.bind` turns the same host into a LAN session; see
[NET-DISCOVERY.md](NET-DISCOVERY.md) for letting clients find it without typing an IP.

This wave is transport + deterministic host logic + a headless demo. Render, race, scene-preview,
animation and packaging integration are intentionally out of scope.

## Module layout

| Module | Responsibility |
|---|---|
| `:net-protocol` | Envelope schema v1, canonical JSON, `NetSession`, `NetAuth`, `NetTransport`, checksums. |
| `:net-mode` | TCP framing/transport, `NetworkHost`, `NetworkClient`, `NetworkWorld`, rate limiting, demo CLI. |
| `:net-tls` | Optional JDK TLS transport and shared-secret configuration; not a dependency of `:net-mode`. |
| `:net-discovery` | Optional UDP room announcements and a bounded LAN listener; never carries secrets or world state. |

`TcpNetTransport` implements the existing `NetTransport` contract from `:net-protocol`; no adapter
is needed. `NetSession` remains the owner of handshake, session ids, sequence checks, optional
shared-secret authentication and snapshot checksum verification.

`NetworkHost.bind` and `NetworkClient.connect` accept an optional framed transport factory. The
default remains plaintext TCP with a loopback bind, so the bytes and behaviour described below are
unchanged. `NetworkHost.bind(bindAddress = ...)` selects the listener address and
`NetworkClient.connect(host = ...)` dials a remote one.
See [NET-TLS.md](NET-TLS.md) for encrypted and authenticated sessions.

Source packages:

```text
org.oncraft.net.mode
  NetFrames             u32-length framing + JSON codec
  FramedTransport       FramedNetTransport / FramedServer / factory interfaces
  TcpServer             framed listener, loopback by default, port 0 -> ephemeral port
  TcpNetTransport       NetTransport over a Socket (daemon reader/writer threads)
  RateLimit             InboundRateLimiter / factory, token-bucket implementation
  Reconnect             HeartbeatOptions / ReconnectPolicy client supervision
  NetworkWorld          deterministic generic 2D world
  NetworkHost           multi-client host, caller-driven tick, reconnect grace, idle expiry
  NetworkClient         handshake, input, snapshot/ack polling, heartbeat and auto-reconnect
  demo.NetDemoCli       headless two-client demo (optional --auth-token)
```

## TCP framing

Every message is one frame:

```text
frame   := payload_len u32 big-endian | payload[payload_len]
payload := compact UTF-8 JSON NetEnvelope (schema v1)
```

- Maximum payload: **8 MiB** (`NetFrames.MAX_FRAME_BYTES`).
- The reader rejects a declared length above the limit **before** allocating the body.
- A partial header or partial body fails with `FRAME_TRUNCATED`.
- A zero-length payload fails with `INVALID_JSON`.
- Malformed JSON keeps the normal `NetJson` codes (`INVALID_JSON`, `MISSING_FIELD`, ...).
- Oversize output from `NetFrames.encode` fails with `FRAME_TOO_LARGE`.
- New stable codes added to `:net-protocol` for this layer: `FRAME_TOO_LARGE`,
  `FRAME_TRUNCATED`, `TRANSPORT_IO`, `RATE_LIMITED`.

`NetFrames.read` handles fragmented reads and coalesced frames: it reads exactly one header and
one body, then returns; the next call continues at the next frame boundary. Tests cover one-byte
fragmentation and multiple frames in one buffer.

## Threading model

```text
caller thread (host/client)          daemon threads per connection
--------------------------           ----------------------------
NetworkHost.poll()/tick()            reader: Socket -> NetFrames -> inbound queue
NetworkClient.poll()/sendInput()     writer: outbound queue -> frame -> Socket
```

- All blocking socket I/O is on daemon threads.
- Both queues are thread-safe FIFOs, so ordering per connection is deterministic.
- The simulation never touches a socket. `NetSession`, `NetworkWorld`, `NetworkHost` and
  `NetworkClient` are single-threaded from the caller's point of view.
- The host has one extra daemon thread that accepts sockets and puts transports on a queue.
- A client with `ReconnectPolicy` has one daemon retry thread that reconnects after a transport
  failure and hands the new session to the caller's next `poll()`. `poll()` and `sendInput()` never
  block on it; only `awaitReady`/`awaitSnapshot` sleep.
- No wall clock, RNG or scheduler participates in simulation state. Heartbeat and reconnect
  supervision read a wall clock (injectable as `clockMillis`) because they supervise sockets, not
  the deterministic world. `awaitReady`, `awaitSnapshot` and the demo use timeouts only for
  orchestration.

## Host and client

### Lifecycle

```kotlin
val host = NetworkHost.bind(port = 0).getOrThrow()   // actual port in host.port
val client = NetworkClient.connect("player-1", host.port).getOrThrow()

// In-process tests/demo must poll both sides; a remote host polls itself.
client.poll(); host.poll()                            // hello -> welcome -> ready
host.tick()                                           // apply inputs, advance world, broadcast
client.poll()                                         // snapshot + ack
```

Handshake is exactly the `:net-protocol` handshake:

1. client sends `clientHello` (sequence 0, empty session id);
2. host allocates a fresh session id (`session-<connection>-<n>`) and answers `serverWelcome`;
3. client sends `clientReady`; the host adds the player to `NetworkWorld`.

Each accepted socket gets its own server `NetSession`, so session ids and inbound sequence
tracking are isolated per connection. A protocol version mismatch fails the handshake with
`PROTOCOL_VERSION_MISMATCH`; the host records it and closes that connection.

### Input, ack, duplicate/out-of-order

- A client sends `InputFrame` with its next sequence and its current session tick.
- The host accepts an input only after `clientReady`.
- Accepted frames are queued for the next `tick()`. When the world successfully applies the
  commands, the host sends `Ack(sequence)` and broadcasts the new snapshot.
- `DUPLICATE_SEQUENCE` and `OUT_OF_ORDER_SEQUENCE` are **recoverable**: the host records a
  `HostRejection`, leaves the sequence window unchanged, and keeps the connection. The next
  valid sequence is still `last + 1`.
- Fatal protocol errors close that client only; other clients continue.
- `HostRejection` entries are capped at 128 and are available via `host.rejections`.

### Disconnect, reconnect and grace

- A graceful `Disconnect` or an EOF/transport failure removes the connection.
- A ready player that loses its connection enters a **tick-based grace window**
  (`reconnectGraceTicks`, default `600` = ten seconds at 60 Hz). The player stays in the world
  with its position, so a reconnect inside the window resumes without a reset.
- Expiry is checked at the start of `tick()`: a player is removed after the window elapses and
  there is still no live ready connection. Removal is deterministic (sorted player ids) and uses
  no wall clock. `reconnectGraceTicks = 0` removes the player on the next tick.
- A new connection with the same `playerId` inside the window reattaches to the retained state,
  gets a new session id and starts its client sequence at hello `0`. Reconnecting clears the
  pending expiry.
- If the same player connects while its previous connection is still ready, the previous
  connection is closed and replaced. That replacement does not start a grace timer.
- `host.playerCount`, `host.maxPlayers` and `host.disconnectedPlayerIds` expose the result.

### Heartbeat and automatic reconnect

Liveness supervision is opt-in and lives in `:net-mode`; the deterministic world and every protocol
frame stay unchanged.

- `NetworkClient.connect(heartbeat = HeartbeatOptions(intervalMillis, timeoutMillis))` sends
  `ping` every `intervalMillis`. Any inbound frame, including the host's automatic `pong`, refreshes
  the deadline. When no frame arrives for `timeoutMillis`, the client abandons the socket with
  `HEARTBEAT_TIMEOUT`. `timeoutMillis` must be at least `intervalMillis`.
- `NetworkHost.bind(heartbeatTimeoutTicks = N)` closes a connection that sent no frame for `N`
  host ticks and records `HEARTBEAT_TIMEOUT` in `host.rejections`. `0` disables the check. The check
  is tick-based, runs at the start of `tick()` before grace expiry, and closing a ready player
  starts the ordinary reconnect grace window. A live client must therefore ping even when it has no
  gameplay input; the bundled demo does.
- `NetworkClient.connect(reconnect = ReconnectPolicy(...))` keeps the client alive after a
  transport failure or missed heartbeat. A daemon worker retries with exponential backoff
  (`initialDelayMillis`, `multiplier`, `maxDelayMillis`, optional `connectTimeoutMillis`) under the
  same `playerId`. `poll()` installs the new session at the caller's next iteration and the normal
  handshake resumes; input sent while `!ready` fails with `HANDSHAKE_REQUIRED` and should be skipped.
  `maxAttempts = 0` retries until `close()`; a positive value closes the client after that many
  failed attempts.
- A successful reconnect increments `client.reconnectCount` and `client.connectionEpoch`, and clears
  `client.lastError`. `lastDisconnectError` keeps the failure that abandoned the previous
  connection. `client.reconnecting` is true while the worker is active. The host retains player
  state through the grace window, so a reconnect inside it resumes from the same authoritative
  position with a fresh session id.
- Reconnect is client supervision, not a resume token: the host does not prove that the new
  connection is the same peer beyond the `playerId` (plus TLS/auth when enabled). It also does not
  cover a restarted host process, which starts from an empty world.

### Inbound rate limiting

- `NetworkHost.bind(rateLimiterFactory = ...)` installs one limiter per accepted connection.
  `InboundRateLimiterFactory.UNLIMITED` (the default) keeps historical throughput.
- `TokenBucketRateLimiter(permitsPerSecond, burst)` allows `burst` back-to-back frames and refills
  at the configured sustained rate. The clock is injectable; the transport-level limiter never
  participates in world state or replays.
- The limiter runs on every event returned by `NetSession.receive`: after TLS decryption,
  framing and envelope validation, but before the host dispatches the event or touches the world.
  A rejection records `RATE_LIMITED` in `host.rejections` and closes only that connection.
- Limits are per connection: a reconnect gets a fresh bucket. Discovery and TLS handshakes are
  not affected because the limiter applies to framed protocol envelopes only.

## Tick model

`NetworkHost.tick()` is synchronous and caller-driven:

1. `poll()` drains accepted sockets and all queued envelopes.
2. Connections silent past `heartbeatTimeoutTicks` are closed (`0` disables the check).
3. Disconnected players whose grace window elapsed are removed from `NetworkWorld`.
4. All pending input frames are applied in **ascending `playerId`, then sequence** order.
5. `NetworkWorld.step()` advances exactly one fixed step (`1/60 s` by default).
6. Accepted sequences are acknowledged.
7. A canonical `Snapshot` is broadcast to every connected client.

The host never sleeps or reads a clock. A real-time server can call `tick()` from a fixed-rate
loop; the headless demo calls it as fast as TCP delivery allows. Clients only consume snapshots
and do not simulate the world.

## Generic world

`NetworkWorld` is deliberately game-agnostic: 1..8 players, 2D position/velocity/heading.
Commands use the protocol's opaque `NetCommand` shape:

| Command | Payload | Meaning |
|---|---|---|
| `thrust` | `amount` in `-1..1` (default `1`) | acceleration along heading |
| `turn` | `amount` in `-1..1` (default `1`) | heading change |
| `brake` | `amount` in `0..1` (default `1`) | velocity damping |

Unknown commands, unknown players and non-finite amounts return `Result.Failure`, never throw.

Snapshot state JSON is canonical and ordered:

```json
{"tick":120,"players":[{"id":"player-1","x":25.028677,"y":-1.615454,"vx":19.044614,"vy":-3.240362,"heading":-0.500000}],"checksum":"a86c117b..."}
```

- Numbers use six decimals, `Locale.ROOT`, no scientific notation and no negative zero.
- Players are sorted by `playerId`, independent of join order or packet arrival order.
- `WorldSnapshot.checksum` hashes `tick` + `players`.
- `WorldSnapshot.stateChecksum` is `NetChecksum.of(state)` and is the value placed in
  `Snapshot.checksum`; it lets `NetSession` reject corrupted JSON.

## Determinism

Host-only guarantees:

- one fixed step per `tick()`, no wall clock, RNG, thread or platform line separator;
- stable `playerId` ordering for input application, world iteration and snapshots;
- deterministic JSON field order and number formatting;
- `StrictMath.sin/cos/rint` rather than platform intrinsics for cross-platform reproducible
  math;
- tests run the same input script with reversed join order and compare final snapshot bytes.

Clients never simulate, so they cannot diverge; they verify the transport checksum and can
compare state bytes. TCP ordering per connection is preserved by one reader and one writer queue.
The host does not implement rollback, prediction or reconciliation. An additive, opt-in
client-side prediction foundation lives in [NET-PREDICTION.md](NET-PREDICTION.md); it consumes the
unchanged snapshots and is not wired into this host/client path yet.

## Demo

Gradle:

```powershell
.\gradlew.bat :net-mode:run --args="--ticks 120 --clients 2" --console=plain
```

or:

```powershell
.\play-net.bat
```

`installDist` produces a launcher named `oncraft-net-demo`:

```powershell
.\gradlew.bat :net-mode:installDist --console=plain
.\net-mode\build\install\oncraft-net-demo\bin\oncraft-net-demo.bat --ticks 120 --clients 2
```

Options:

```text
--help              usage
--ticks <n>         number of host ticks (default 120, 1..100000)
--clients <n>       number of clients (default 2, 1..8)
--port <p>          loopback port (default 0 -> OS-assigned, 0..65535)
--auth-token <t>    optional shared secret (plaintext transport; see NET-TLS.md)
```

The demo hosts on `127.0.0.1`, connects the clients, runs a fixed deterministic input script,
prints sampled snapshots and exits `0`. It is not an endless dedicated server.

Example tail of a run:

```text
net-demo: host=127.0.0.1:63973 clients=2 ticks=120
net-demo: tick=120 players=2 accepted=2 worldChecksum=a86c117b...
net-demo: state={"tick":120,"players":[...],"checksum":"a86c117b..."}
net-demo: client=player-1 snapshotTick=120 checksum=941c42a5...
net-demo: client=player-2 snapshotTick=120 checksum=941c42a5...
net-demo: final tick=120 players=2 worldChecksum=a86c117b... stateChecksum=941c42a5...
net-demo: ok
```

## Tests

```powershell
.\gradlew.bat :net-mode:test --console=plain
.\gradlew.bat :net-mode:check --console=plain
```

Coverage:

- `NetFramesTest`: round-trip, stable bytes, fragmented/coalesced reads, oversize rejection
  before allocation, truncated header/body, zero-length, malformed JSON.
- `NetworkWorldTest`: identical checksum and state bytes for the same script with reversed join
  order, stable sorted player order, tick progression, 8-player bound, player removal and slot
  reuse, invalid command handling.
- `RateLimitTest`: burst exhaustion, timed refill, burst cap, non-advancing clock, validation.
- `ReconnectTest`: automatic reconnect inside grace with a retained player and position, bounded
  retry giving up and closing, host idle expiry, client heartbeat keeping a quiet connection alive,
  client heartbeat abandoning a silent host, backoff growth.
- `TcpNetworkModeTest`: real loopback host + two clients, handshake, input, snapshots, acks,
  duplicate/out-of-order rejection, grace expiry, reconnect inside grace, rate-limit rejection,
  explicit bind address, protocol version mismatch.

All tests bind port `0`; no fixed shared port is used. Every test closes all clients and the host
in `finally`.

## Limitations and non-goals

- LAN or loopback only. No NAT traversal, relays or matchmaking. LAN rooms can announce
  themselves over UDP via [NET-DISCOVERY.md](NET-DISCOVERY.md); discovery itself is optional,
  unauthenticated and spoofable.
- The default transport is plaintext and unauthenticated. Optional JDK TLS and shared-secret
  authentication live in `:net-tls` and are opt-in (see [NET-TLS.md](NET-TLS.md)). Rate limiting
  is opt-in per host and has no per-player authorization or persistence.
- TCP only for gameplay. UDP is used only by discovery and carries no world state.
- One host process; no dedicated-server supervisor or lobby service.
- `Ack` is a notification, not a retransmission window. Lost TCP bytes are handled by TCP itself.
- Reconnect keeps world state in memory for the grace window; expired players are removed and
  there is no session restore across host restarts. A restarted host therefore starts a new world
  epoch even when the client reconnects to the same address.
- Heartbeat and reconnect are client/host supervision only: they detect dead sockets and retry
  transports. There is no resume token, peer attestation, anti-cheat or state reconciliation
  beyond the existing `playerId` (and optional TLS/auth).
- Maximum 8 world players; input is JSON, not binary.
- A caller can require `clientHello.authToken` without TLS via `sharedSecret`; plaintext exposes
  that token, so use `:net-tls` for LAN sessions.
- No client prediction, lag compensation or rollback in this transport path; clients consume host
  snapshots. `:net-prediction` is a separate additive foundation and is not integrated here yet.
- Not integrated with `:render-api`, `:render-bridge`, race demo, animation, physics or packaging.
  The additive, opt-in `:net-render-demo` visualisation is documented in
  [NET-RENDER.md](NET-RENDER.md); this module itself stays transport + world only.
