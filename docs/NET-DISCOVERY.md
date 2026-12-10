# NET-DISCOVERY: LAN room announcements over UDP

`:net-discovery` is an optional layer that lets a host advertise itself on the local network so
clients can find rooms without typing an IP address. It has no build dependency on `:net-mode` or
`:net-tls`, does not change the gameplay protocol, `WorldSnapshot` or the render contract, and adds
no third-party dependency: UDP and JSON come from the JDK and `:net-protocol`.

```text
:core / :net-protocol   Result, NetErrorCode, canonical JSON
      ↑            ↑
:net-mode     :net-discovery   TCP host/client | UDP beacon + listener
```

`NetworkHost` and `LanBeacon` are not coupled at the type level. Discovery only needs a room name
and a TCP port; a caller such as the render demo pairs them.

## What discovery does and does not do

Does:

- send one UDP datagram with the room name, gameplay TCP port, player counts and TLS/auth flags;
- listen on a UDP port and report distinct rooms together with the datagram source address;
- ignore unrelated, malformed or unsupported UDP traffic on the same port.

Does not:

- carry the shared secret, certificates, world state or render data;
- replace TLS or the `clientHello` authentication — every connection still performs the normal
  `:net-mode`/`:net-tls` handshake;
- implement NAT traversal, relays, matchmaking, room heartbeats or a server list across subnets;
- protect against spoofing: discovery is intentionally unauthenticated and spoofable.

A `DiscoveredRoom` is a hint about where to dial, not proof of the host's identity. Trust is
established only by TLS and/or the shared secret during the real connection.

## Datagram format

One datagram is a compact UTF-8 JSON object:

```json
{
  "magic": "oncraft-lan",
  "schemaVersion": 1,
  "type": "room",
  "name": "OnCraft",
  "gamePort": 4747,
  "players": 2,
  "maxPlayers": 8,
  "tls": true,
  "authRequired": true
}
```

Rules:

- `magic` must be exactly `oncraft-lan`, `schemaVersion` must be the integer `1`, `type` must be
  `room`.
- `name` is 1..64 characters with no ISO control characters.
- `gamePort` is 1..65535, `maxPlayers` is 1..64, `players` is 0..`maxPlayers`.
- `tls` and `authRequired` are required booleans.
- Unknown fields are ignored so newer hosts can add metadata without breaking older clients.
- A datagram larger than `LanBeacon.MAX_DATAGRAM_BYTES` (2048 bytes) is rejected before sending;
  the listener drops such packets without decoding them.
- A wrong magic/version/type, invalid JSON or invalid fields is not a receive error: it is
  "foreign traffic" and is silently skipped.

The discovery schema is versioned separately from `NetProtocol.PROTOCOL_VERSION`; changing
discovery never requires a gameplay protocol bump.

## API

### Beacon (host)

```kotlin
val beacon = LanBeacon.open().getOrThrow()
beacon.announce(
    RoomAdvertisement(
        name = "OnCraft",
        gamePort = host.port,
        players = host.playerCount,
        maxPlayers = host.maxPlayers,
        tls = true,
        authRequired = true,
    ),
)
```

- `LanBeacon.open()` opens an ephemeral UDP socket with `broadcast = true` and `SO_REUSEADDR`.
- `announce(room, target)` defaults to `255.255.255.255:47470` (`LanBeacon.DEFAULT_PORT`). Tests
  and non-standard networks can pass an explicit `InetSocketAddress`.
- Sending is fire-and-forget: no handshake, retry or acknowledgement. A host typically calls
  `announce` every 1–2 seconds from its own loop; the modules do not impose a cadence.
- `announce` returns `Result<Unit>`; a socket error should not stop the gameplay loop.

### Listener (client)

```kotlin
val discovery = LanDiscovery.open().getOrThrow()
val count = discovery.collect(timeoutMillis = 3_000) { room ->
    println("${room.name} ${room.host}:${room.gamePort}")
}.getOrThrow()
```

- `LanDiscovery.open(port = LanBeacon.DEFAULT_PORT)` binds `0.0.0.0:$port`; `0` selects an
  ephemeral port (useful in tests).
- `collect` blocks the calling thread for at most the timeout and returns the number of distinct
  rooms. A timeout with no datagrams is a successful `0`, not an error.
- The uniqueness key is `host + gamePort + name`; repeated announcements of the same room are not
  duplicated within one call.
- `host` comes from the datagram source address, not from the payload: a host cannot lie about its
  address, although the packet itself can still be spoofed at the LAN level.
- The listener does not choose an interface or require multicast; broadcasts only reach the local
  broadcast domain.

### CLI

```powershell
.\gradlew.bat :net-discovery:run --args="--listen 3" --console=plain
```

`installDist` creates `oncraft-net-discovery`:

```powershell
.\gradlew.bat :net-discovery:installDist --console=plain
.\net-discovery\build\install\oncraft-net-discovery\bin\oncraft-net-discovery.bat --listen 3 --port 47470
```

One line per room:

```text
net-discovery: listening on udp=47470 for 3000 ms
room name=OnCraft host=192.168.1.20 port=4747 players=2/8 tls=on auth=on
net-discovery: rooms=1
```

Connect to a discovered room with the normal client path:

```powershell
.\gradlew.bat :net-render-demo:run --args="--client --connect 192.168.1.20 --host-port 4747 --tls ..." --console=plain
```

### `:net-render-demo` flags

```text
--bind ADDRESS       host/solo TCP bind address (default 127.0.0.1; 0.0.0.0 for LAN)
--connect HOST       client host address (default 127.0.0.1)
--announce           host/solo: announce the room over UDP every ~2 seconds
--room-name NAME     advertised room name (default OnCraft; requires --announce)
--grace-ticks N      reconnect window in host ticks (default 600)
--rate-limit N       max inbound frames/second per connection (0 = unlimited)
--heartbeat-ticks N  host/solo: drop a connection silent for N ticks (default 600, 0 = off)
```

Client liveness and reconnect flags (`--heartbeat-interval-ms`, `--heartbeat-timeout-ms`,
`--reconnect-*`, `--no-heartbeat`, `--no-reconnect`) are documented in
[NET-RENDER.md](NET-RENDER.md#liveness-and-automatic-reconnect).

Example LAN host:

```powershell
.\gradlew.bat :net-render-demo:run --console=plain --args="--host --bind 0.0.0.0 --host-port 4747 --announce --room-name Lab"
```

## Networking and firewall

- Discovery uses UDP **47470** by default. The gameplay TCP port is separate (`--host-port`);
  `0` means ephemeral, so LAN sessions should set a fixed port.
- On Windows, allow the application's inbound UDP and TCP traffic on private networks the first
  time it runs. Without that, the beacon may send but a listener on another machine hears nothing.
- Broadcast packets do not cross routers or VPN tunnels. Multiple subnets need an explicit
  `announce` target or a different mechanism; that is outside this module.
- If the UDP port is already taken, `LanDiscovery.open` returns `TRANSPORT_IO`; `LanBeacon.open`
  uses an ephemeral port and rarely conflicts.
- IPv6 broadcast is not supported: `LanBeacon.broadcastTarget()` uses `255.255.255.255`.

## Tests

```powershell
.\gradlew.bat :net-discovery:test :net-discovery:check --console=plain
```

Coverage:

- beacon → listener over `127.0.0.1`, source address and all room fields;
- de-duplication of repeated announcements;
- foreign text, empty JSON, unknown magic/version, an oversize datagram and a valid room in one
  packet stream;
- `RoomAdvertisement` validation and a non-positive `collect` timeout.

All tests bind UDP port `0` and close sockets in `finally`; the fixed `47470` is only the CLI
default.

## Limitations

- No heartbeat or room expiry: `collect` is a snapshot over a listening window, not a live list.
- No query/response: only periodic broadcast announcements.
- No authentication, encryption or replay/spoofing protection. Do not treat discovery as a trust
  source or as a replacement for TLS.
- No multicast, IPv6 or inter-subnet discovery.
- The module is not part of the bootstrap slices and does not affect simulation determinism.
