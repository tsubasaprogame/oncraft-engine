# Network Protocol Foundation

`:net-protocol` is the transport-agnostic, versioned network protocol foundation for OnCraft. It is
pure Kotlin/JVM and depends only on `:core` (for `Result`) and Jackson for JSON. It defines schema
v1, canonical JSON, a deterministic in-memory session state machine and a loopback transport.

The runnable loopback-TCP host/client mode, deterministic world and demo built on this foundation
are documented in [NETWORK-MODE.md](NETWORK-MODE.md).

## Scope

This layer provides:

- a versioned envelope (`NetEnvelope`) and an explicit payload union;
- a canonical JSON writer/reader with fixed field order and stable error codes;
- deterministic handshake, sequence, session-id and snapshot-checksum validation;
- an in-memory, caller-driven loopback transport with FIFO delivery.

## Non-goals

This is a foundation, not a networking implementation. It deliberately does **not** include:

- sockets, TCP/UDP, WebSocket, Netty, Ktor or any network dependency;
- server threads, schedulers, async delivery or wall-clock timing;
- TLS, authentication, account identity, matchmaking or lobbies;
- gameplay command semantics, world state, prediction or reconciliation;
- render-contract, renderer, scene-preview, animation or physics/race integration.

`sessionId`, `playerId`, `seed`, `tick` and command payloads are opaque values for this layer. The
game layer owns their meaning.

## Schema v1

`NetProtocol.CURRENT_VERSION` is `1`. `NetProtocol.PROTOCOL_VERSION` (`1`) is advertised in
`ClientHello.protocolVersion`; it is separate from the envelope schema version.

### Envelope

Every message is one JSON object:

| Field | Type | Meaning |
|---|---|---|
| `schemaVersion` | integer | Must be `NetProtocol.CURRENT_VERSION` (`1`). |
| `type` | string | Payload discriminator, e.g. `inputFrame`. |
| `sessionId` | string | Empty only for `clientHello`; assigned by `serverWelcome` afterwards. |
| `playerId` | string | Sender identity, non-blank. |
| `sequence` | integer | Non-negative per-sender sequence. |
| `tick` | integer | Non-negative session tick. |
| `payload` | object | Payload matching `type`. |

### Payloads

| `type` | Kotlin payload | Fields |
|---|---|---|
| `clientHello` | `ClientHello` | `protocolVersion: Int`, `playerName: String` |
| `serverWelcome` | `ServerWelcome` | `sessionId: String`, `tick: Long`, `seed: Long` |
| `clientReady` | `ClientReady` | none (`{}`) |
| `inputFrame` | `InputFrame` | `tick: Long`, `sequence: Long`, `commands: List<NetCommand>` |
| `snapshot` | `Snapshot` | `tick: Long`, `checksum: String`, `state: String?` |
| `ack` | `Ack` | `sequence: Long` |
| `disconnect` | `Disconnect` | `reason: String` |
| `ping` | `Ping` | `nonce: Long` |
| `pong` | `Pong` | `nonce: Long` |

`NetCommand(type: String, payload: Map<String, String> = emptyMap())` is intentionally generic. It
carries no game rules; the game layer interprets both `type` and string values.

`InputFrame.sequence` must equal the envelope `sequence`. A `null` snapshot `state` is hashed as an
empty string and omitted from canonical JSON.

### Canonical JSON

The writer emits compact JSON with this fixed order:

```text
schemaVersion, type, sessionId, playerId, sequence, tick, payload
```

Payload order follows the model:

```text
clientHello:     protocolVersion, playerName
serverWelcome:   sessionId, tick, seed
inputFrame:      tick, sequence, commands
snapshot:        tick, checksum, state (only when non-null)
ack:             sequence
disconnect:      reason
ping:            nonce
pong:            nonce
command:         type, payload
```

Command payload keys are sorted lexicographically. Two maps with the same entries therefore produce
identical bytes regardless of insertion order. Arrays (commands) keep caller order.

Example:

```json
{"schemaVersion":1,"type":"inputFrame","sessionId":"session-1","playerId":"player-1","sequence":2,"tick":4,"payload":{"tick":4,"sequence":2,"commands":[{"type":"thrust","payload":{"axis":"1","duration":"2"}}]}}
```

Reader rules:

- unknown fields are ignored at envelope, payload and command levels (additive evolution);
- missing required fields are rejected;
- missing or non-integral `schemaVersion` is rejected; any value other than `1` is rejected;
- unknown `type` values are rejected;
- negative, non-integral, non-finite (`"NaN"`, `"Infinity"`) or out-of-range `sequence`/`tick`
  values are rejected;
- `type` must match the payload's type, and `InputFrame.sequence` must match the envelope.

The reader never reads a wall clock, the platform line separator or an RNG. Same input bytes
produce the same envelope; same envelope produces the same output bytes.

## Error codes

Failures use `NetProtocolException`, which carries a stable `NetErrorCode`:

| Code | Meaning |
|---|---|
| `INVALID_JSON` | Not valid JSON, empty input, or root is not an object. |
| `MISSING_FIELD` | Required envelope/payload field is absent. |
| `INVALID_FIELD` | Wrong JSON type, blank required string, inconsistent envelope. |
| `UNSUPPORTED_VERSION` | `schemaVersion` is not `1`. |
| `UNKNOWN_MESSAGE_TYPE` | `type` is not a known wire name. |
| `INVALID_SEQUENCE` | Negative/non-integral/out-of-range/inconsistent sequence. |
| `INVALID_TICK` | Negative/non-integral/out-of-range tick. |
| `DUPLICATE_SEQUENCE` | Sequence was already accepted. |
| `OUT_OF_ORDER_SEQUENCE` | Sequence is stale or leaves a gap. |
| `PROTOCOL_VERSION_MISMATCH` | Client/server handshake versions differ. |
| `CHECKSUM_MISMATCH` | Snapshot checksum does not match its state. |
| `HANDSHAKE_REQUIRED` | Message arrived before the handshake completed. |
| `UNEXPECTED_MESSAGE` | Type is invalid for the session role/state. |
| `SESSION_MISMATCH` | Envelope session id does not match the session. |
| `DISCONNECTED` | Session was closed or disconnected. |
| `SEQUENCE_OVERFLOW` | Sequence/handshake counter would overflow signed 64-bit. |
| `TICK_OVERFLOW` | Tick addition would overflow signed 64-bit. |
| `TRANSPORT_CLOSED` | The transport was closed or its peer went away. |
| `FRAME_TOO_LARGE` | A framed payload exceeds the maximum frame size (8 MiB). |
| `FRAME_TRUNCATED` | A frame header or payload ended before its declared length. |
| `TRANSPORT_IO` | A socket or writer-queue operation failed. |
| `AUTH_REQUIRED` | The host requires a shared-secret token and the peer sent none. |
| `AUTH_FAILED` | The shared-secret token does not match the host's token. |
| `TLS_CONFIGURATION` | TLS keystore, truststore or protocol configuration is invalid. |
| `RATE_LIMITED` | The peer exceeded the host's inbound frame rate limit. |
| `HEARTBEAT_TIMEOUT` | No frame arrived from the peer within the configured liveness window. |

## Sessions

`NetSession` is synchronous and transport-independent. `NetTransport` carries decoded
`NetEnvelope` values, not JSON. `NetSession` exposes `connect`, `send`, `sendInput`, `sendReady`,
`receive`, `tick`, `sessionId`, `playerId`, `tick` and `state`.

### State machine

```text
CLIENT: NEW -> HELLO_SENT -> CONNECTED -> DISCONNECTED
SERVER: NEW -> LISTENING -> CONNECTED -> DISCONNECTED
CLOSED is terminal.
```

Handshake:

1. `server.connect()` enters `LISTENING`.
2. `client.connect()` resets counters and queues `clientHello` with sequence `0` and an empty
   session id.
3. The server checks the protocol version, allocates a fresh deterministic session id
   (`session-1`, `session-2`, ...), resets inbound sequence tracking and queues `serverWelcome`.
4. The client sets its session id from the welcome and both sides are `CONNECTED`.
5. `client.sendReady()` sends `clientReady` with the next sequence.

Version mismatch fails the handshake with `PROTOCOL_VERSION_MISMATCH` before a session id is
assigned.

### Sequences

Each sender has an independent monotonic sequence starting at `0` (the hello/welcome). The receiver
accepts exactly `last + 1`:

- a repeat is `DUPLICATE_SEQUENCE`;
- a stale or gapped value is `OUT_OF_ORDER_SEQUENCE`;
- a failed checksum does **not** consume the sequence, so a corrected snapshot may be retried with
  the same sequence;
- sequence and tick arithmetic is checked. Counters never wrap or throw an overflow panic.

### Session ids and reconnect

Every `clientHello` starts a fresh server-side session. A reconnect therefore gets a new session id
and fresh inbound sequence tracking. A disconnected client's next `connect()` resets its outgoing
sequence to `0`; stale sequence state is never reused. The server's handshake counter is a plain
in-order counter, so the same script produces the same ids.

### Liveness (`ping` / `pong`)

`Ping(nonce)` and `Pong(nonce)` are ordinary established-session payloads; the nonce is opaque and
echoed unchanged. Validation requires a non-empty `sessionId`, like every other post-handshake
frame. `NetSession.receive` answers each accepted `Ping` with a `Pong` automatically on its outbound
queue and returns `NetEvent.PingReceived`; the answer arrives as `NetEvent.PongReceived`. No
application handler is required, and neither event changes world state. `sendPing(nonce)` is the
convenience sender.

The protocol layer only defines the frames. Heartbeat scheduling, timeout decisions and reconnect
backoff live in `:net-mode` (`HeartbeatOptions`, `ReconnectPolicy`, `NetworkClient`); see
[NETWORK-MODE.md](NETWORK-MODE.md). A session that sees `HEARTBEAT_TIMEOUT` has been abandoned by
its supervisor, not by a protocol rule.

### Snapshot checksum

`NetChecksum.of(state)` is SHA-256 over the UTF-8 bytes of the state (`null` is empty), rendered as
lowercase hexadecimal. `Snapshot.checksum` is compared on `receive`; a mismatch fails with
`CHECKSUM_MISMATCH`.

## Loopback transport

`LoopbackTransport` is an in-memory FIFO pair. `send` appends to an outbox; `deliver()` or
`deliverOne()` moves envelopes to the peer inbox. Nothing is delivered implicitly and no thread is
started. `LoopbackSession.pair(...)` wires a client and server:

```kotlin
val pair = LoopbackSession.pair("player-1", seed = 7)
pair.server.connect().getOrThrow()
val hello = pair.client.connect().getOrThrow()!!
pair.client.deliver()                       // client -> server
val serverEvent = pair.server.receive().getOrThrow()!!
pair.server.deliver()                       // server -> client
val clientEvent = pair.client.receive().getOrThrow()!!
```

Use `receive(envelope)` to inject a specific envelope without the queue, for example when testing a
duplicate or forced out-of-order sequence.

## Determinism

- No wall clock, RNG, thread, coroutine or socket is used.
- JSON output is compact, field-ordered and platform-independent; command payload keys are sorted.
- Session ids, welcome seeds and ticks come only from constructor inputs and in-order counters.
- The caller drives delivery and ticking; identical operation order produces identical envelopes
  and bytes.
- Checksums are deterministic SHA-256 over UTF-8 bytes.

## Current limitations

- One session id names one client; multi-client lobbies and routing are out of scope.
- The server does not resend lost messages or maintain an ack window; `Ack` is a notification only.
- There is no compression, binary encoding, TLS or authentication.
- `LoopbackTransport` is a test/foundation transport, not a production queue.
- JSON is not a size or throughput optimization; a binary codec can be added later behind the same
  `NetTransport` boundary without changing the model.
