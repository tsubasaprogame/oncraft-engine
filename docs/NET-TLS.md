# NET-TLS: optional TLS and shared-secret authentication

`:net-tls` adds opt-in encryption and peer authentication to the existing framed transport in
`:net-mode`. It uses only the JDK `javax.net.ssl` / JSSE provider, so the project gains no runtime
dependency and keeps the Apache-2.0 dependency inventory unchanged.

The default transport is still plaintext loopback TCP. Nothing in `:net-mode`,
`:net-protocol` or `NetworkWorld` changes unless a caller passes a TLS factory or a shared
secret. Frame bytes, canonical JSON, snapshots and checksums are unchanged after decryption.

## Modules and dependencies

```text
:net-protocol  envelopes, NetSession, NetAuth, NetTransport
      ↑
:net-mode      framing, NetworkHost/NetworkClient, plaintext TCP, world
      ↑
:net-tls       TlsConfig, TlsServer, TlsNetTransport, TlsServerFactory, TlsClientTransportFactory
```

`:net-tls` has no third-party runtime dependency. `javax.net.ssl` is part of the JDK. It is safe
to include in the public/permissive export together with `:net-mode`.

## Trust model

- **Server authentication.** The host presents a certificate and private key loaded from a
  PKCS12 or JKS keystore. The client verifies the chain with its trust store. If no trust store
  is supplied, the JDK default trust store is used.
- **Hostname verification.** Clients enable the JSSE `HTTPS` endpoint-identification algorithm.
  The certificate must contain the host name or IP address the client dials (DNS SAN for a name,
  IP SAN for `127.0.0.1` or another address). A certificate that only names a different host is
  rejected.
- **Optional client authentication.** `requireClientAuth = true` sets `needClientAuth` on the
  server socket. The server then needs a trust store containing the client certificate chain.
- **TLS versions.** Only `TLSv1.3` and `TLSv1.2` are enabled. Older protocol versions are
  rejected during validation. TLS 1.2 remains available for JDKs or peers without TLS 1.3.
- **No PKI or CA service.** This module does not issue, rotate or discover certificates. Use a
  self-signed certificate for loopback/LAN, or provide a private CA trust store. There is no
  ACME, OCSP, CRL distribution or certificate pinning beyond the configured trust store.
- **No secrets in logs.** `TlsConfig.toString()` redacts passwords and the shared secret.
  Keystore errors name the file and failing operation but never a password or token value. The
  demo prints only `tls=on/off` and `auth=on/off`.

## Keystore and certificate setup

Create a PKCS12 keystore with a DNS and IP SAN for loopback use:

```powershell
keytool -genkeypair -alias oncraft -keyalg RSA -keysize 2048 -validity 3650 `
  -dname "CN=localhost, OU=OnCraft, O=OnCraft, C=US" `
  -ext "SAN=dns:localhost,ip:127.0.0.1" `
  -storetype PKCS12 -keystore oncraft-tls.p12 `
  -storepass <password> -keypass <password>
```

For a LAN address, add the LAN DNS name and/or IP to `SAN`, for example
`-ext "SAN=dns:my-host.local,ip:192.168.1.20"`. Clients must dial a name/IP covered by the
certificate.

The test suite uses `net-tls/src/test/resources/tls/test-keystore.p12`. Its password exists only
in test sources; do not reuse it outside tests and do not put real passwords in documentation.

## API

### Server

```kotlin
val tls = TlsConfig(
    keyStorePath = Paths.get("oncraft-tls.p12"),
    keyStorePassword = password,
    keyPassword = password,
    // Optional: trust store for client certificates.
    trustStorePath = Paths.get("oncraft-clients.p12"),
    trustStorePassword = clientTrustPassword,
    requireClientAuth = false,
    sharedSecret = "shared token", // optional app-layer auth
)

val host = NetworkHost.bind(
    port = 0,
    serverFactory = TlsServerFactory(tls),
    sharedSecret = tls.sharedSecret,
    bindAddress = InetAddress.getByName("0.0.0.0"), // LAN; omit for loopback
).getOrThrow()
```

`TlsServer.bind(config, port, maxFrameBytes, address)` is available when the listener is used
directly. It defaults to loopback; pass a LAN `InetAddress` explicitly for a LAN session.

### Client

```kotlin
val tls = TlsConfig(
    trustStorePath = Paths.get("oncraft-tls.p12"),
    trustStorePassword = password,
    sharedSecret = "shared token",
)

val client = NetworkClient.connect(
    playerId = "player-1",
    port = host.port,
    transportFactory = TlsClientTransportFactory(tls),
    sharedSecret = tls.sharedSecret,
).getOrThrow()
```

`TlsConfig(sslContext = ...)` accepts an already initialised `SSLContext` instead of files. This
is useful for tests, custom key stores, or a platform integration that owns TLS material.

`TlsConfig.serverName` sets SNI for a client. Certificate hostname verification still uses the
host passed to `NetworkClient.connect` / `TlsNetTransport.connect`; to verify a name that differs
from the dialed address, dial that name or include the dialed IP/name in the certificate SAN.

### Direct transport

```kotlin
val server = TlsServer.bind(tls, port = 0).getOrThrow()
val accepted = server.accept().getOrThrow()
val client = TlsNetTransport.connect(tls, host = "127.0.0.1", port = server.port).getOrThrow()

client.send(envelope).getOrThrow()
val received = accepted.receive().getOrThrow()
```

`TlsNetTransport` implements `FramedNetTransport` and reuses `NetFrames`; only the socket stream
is encrypted. The factory names `TlsServerSocketFactory` and `TlsSocketFactory` have the shorter
aliases `TlsServerFactory` and `TlsClientTransportFactory`; both forms are public API.

## Shared-secret authentication

The token is an additive, optional `clientHello.authToken` JSON field. An unauthenticated
`clientHello` omits the field entirely, so its canonical bytes are unchanged.

Server-side flow:

1. `NetworkHost` creates a `NetSession` with the configured token.
2. `NetSession.receiveClientHello` checks the token **before** resetting counters, allocating a
   session id, answering `serverWelcome` or touching `NetworkWorld`.
3. No token: `AUTH_REQUIRED`. Wrong token: `AUTH_FAILED`. Both close only that connection.
4. Comparison hashes both values with SHA-256 and uses `MessageDigest.isEqual`, so it does not
   return early on the first differing byte and does not leak token length through timing.
5. Tokens are bounded to `NetAuth.MAX_TOKEN_LENGTH` (512 UTF-16 code units) and must not contain
   ISO control characters. The host records the stable code in `HostRejection.code`; the token
   value is never included in the message.

A missing token is rejected with `AUTH_REQUIRED`; a wrong token with `AUTH_FAILED`. Invalid TLS
configuration (missing keystore, wrong protocol list, unreadable store) returns
`TLS_CONFIGURATION`. The client
does not receive a protocol-level error frame because it is not authenticated; it observes the
transport closing and never becomes ready. This keeps the failure path unable to mutate world
state or disclose whether a specific token was close to the configured value.

Authentication is independent of TLS: it works over plaintext too, but plaintext exposes the
token to the network. Use TLS and authentication together for LAN sessions.

### Plaintext peers

A plaintext client connecting to a TLS listener fails the JSSE handshake on the transport reader
thread. It never reaches `NetSession`, so no hello, session id, snapshot or world mutation is
produced. A TLS client connecting to a plaintext listener fails for the same reason in the other
direction.

## Demo flags

`:net-render-demo` accepts opt-in flags; defaults stay plaintext and unauthenticated:

```text
--tls                       enable JDK TLS for host/client
--tls-keystore PATH         PKCS12/JKS keystore (host/solo require it)
--tls-password VALUE        keystore/key password
--tls-truststore PATH       trust store (defaults to --tls-keystore)
--tls-trust-password VALUE  trust store password (defaults to --tls-password)
--tls-client-auth           host requires a client certificate
--tls-server-name NAME      SNI name override for the client; certificate verification still
                            checks the host actually dialed
--auth-token TOKEN          shared secret sent in clientHello
```

Example:

```powershell
.\gradlew.bat :net-render-demo:run --args="--solo --smoke --tls --tls-keystore oncraft-tls.p12 --tls-password <password> --auth-token <token>" --console=plain
```

Command-line secrets can be visible to other local processes. For production use, construct
`TlsConfig` in code and read the password/token from a protected source instead of a shell
history entry.

`:net-mode`'s headless demo accepts `--auth-token` for the plaintext path. It intentionally has
no TLS flags: `:net-mode` does not depend on `:net-tls`, avoiding a module cycle.

## Migration and compatibility

- Existing calls to `NetworkHost.bind` and `NetworkClient.connect` compile and behave exactly as
  before; the new parameters are appended with plaintext/no-auth defaults.
- Existing `clientHello` JSON is byte-identical when no token is configured.
- `NetFrames`, envelope schema version `1` and `NetProtocol.PROTOCOL_VERSION` are unchanged.
- A future envelope change is not required for TLS because encryption is below framing.
- Old peers that do not know `authToken` can still connect to a host that does not require it.
  A host that requires authentication rejects them with `AUTH_REQUIRED`.

## Limitations

- Loopback/LAN only. No NAT traversal, relays, matchmaking or dedicated-server supervisor.
  LAN room discovery is a separate UDP layer documented in
  [NET-DISCOVERY.md](NET-DISCOVERY.md); it does not change the TLS trust model.
- No public PKI, CA service, certificate rotation, OCSP/CRL validation, pinning UI or secret
  storage. Certificates and tokens are caller-supplied.
- No authorization: every authenticated peer can send every protocol message its role allows.
  Optional per-connection rate limiting in `NetworkHost` runs after TLS decryption, framing and
  envelope validation, before the host dispatches the event; a rejection closes that connection
  with `RATE_LIMITED`.
- TLS protects transport bytes and authenticates the server; the shared secret authenticates the
  client at the application layer. It is not a replacement for per-player accounts or
  authorization policies.
- `TlsServer` and `TlsNetTransport` use JDK blocking SSL sockets and daemon reader/writer threads,
  matching the existing `:net-mode` threading model. The simulation remains caller-driven.
- Client authentication requires a trust store with the client's chain. This module does not
  generate client certificates.
- No render contract, `WorldSnapshot`, race, destruction, streaming or ECS changes.

## Tests

```powershell
.\gradlew.bat :net-tls:test :net-tls:check :net-mode:test :net-protocol:test --console=plain
```

Coverage:

- TLS handshake and framed round-trip on loopback, clean close, negotiated protocol.
- PKCS12 and JKS keystores; an in-memory `SSLContext` with no files.
- TLS 1.2 pinning and `requireClientAuth`.
- Plaintext client rejected by a TLS listener without delivering a frame.
- Correct, wrong and missing tokens over TLS; wrong token over plaintext; `AUTH_FAILED` and
  `AUTH_REQUIRED` recorded with no world mutation.
- Decrypted frame bytes equal the plaintext canonical bytes.
- Invalid config codes, wrong keystore password and secret redaction.
- `:net-render-demo` TLS + auth smoke and CLI validation.
