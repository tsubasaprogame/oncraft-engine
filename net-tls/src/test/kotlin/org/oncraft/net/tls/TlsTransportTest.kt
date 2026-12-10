package org.oncraft.net.tls

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.net.InputFrame
import org.oncraft.net.NetCommand
import org.oncraft.net.NetEnvelope
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetPayloadType
import org.oncraft.net.NetProtocol
import org.oncraft.net.mode.NetFrames
import org.oncraft.net.mode.TcpNetTransport
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class TlsTransportTest {

    @Test
    fun `tls transport exchanges framed envelopes and decrypts identical bytes`() {
        val server = TlsServer.bind(serverTlsConfig(), port = 0).getOrThrow()
        var accepted: TlsNetTransport? = null
        var client: TlsNetTransport? = null
        try {
            client = TlsNetTransport.connect(
                config = clientTlsConfig(),
                host = "127.0.0.1",
                port = server.port,
            ).getOrThrow()
            accepted = server.accept().getOrThrow()

            val request = envelope(sequence = 7, tick = 3)
            val requestBytes = NetFrames.encode(request).getOrThrow()
            client.send(request).getOrThrow()
            val receivedRequest = awaitEnvelope(accepted)
                ?: fail("TLS server did not receive the framed request")
            assertEquals(request, receivedRequest)
            assertContentEquals(
                requestBytes,
                NetFrames.encode(receivedRequest).getOrThrow(),
                "TLS must not change canonical frame bytes after decryption",
            )

            val response = envelope(sequence = 9, tick = 4)
            accepted.send(response).getOrThrow()
            assertEquals(response, awaitEnvelope(client))

            assertTrue(
                client.negotiatedProtocol in TlsConfig.ALLOWED_PROTOCOLS,
                "unexpected negotiated protocol ${client.negotiatedProtocol}",
            )
            assertTrue(
                accepted.negotiatedProtocol in TlsConfig.ALLOWED_PROTOCOLS,
                "unexpected negotiated protocol ${accepted.negotiatedProtocol}",
            )
        } finally {
            client?.close()
            accepted?.close()
            server.close()
        }
        assertTrue(client!!.isClosed)
        assertTrue(accepted!!.isClosed)
    }

    @Test
    fun `tls can be pinned to tls 1_2`() {
        val server = TlsServer.bind(
            serverTlsConfig(protocols = listOf("TLSv1.2")),
            port = 0,
        ).getOrThrow()
        var accepted: TlsNetTransport? = null
        var client: TlsNetTransport? = null
        try {
            client = TlsNetTransport.connect(
                config = clientTlsConfig(protocols = listOf("TLSv1.2")),
                port = server.port,
            ).getOrThrow()
            accepted = server.accept().getOrThrow()
            client.send(envelope()).getOrThrow()
            awaitEnvelope(accepted)
            assertEquals("TLSv1.2", client.negotiatedProtocol)
        } finally {
            client?.close()
            accepted?.close()
            server.close()
        }
    }

    @Test
    fun `jks keystore is accepted in addition to pkcs12`(@TempDir directory: Path) {
        val password = TEST_KEYSTORE_PASSWORD.toCharArray()
        val store = KeyStore.getInstance("PKCS12")
        Files.newInputStream(testKeystorePath()).use { store.load(it, password) }
        val jks = directory.resolve("test-keystore.jks")
        Files.newOutputStream(jks).use { store.store(it, password) }

        val serverConfig = serverTlsConfig().copy(keyStorePath = jks, trustStorePath = jks)
        val clientConfig = clientTlsConfig().copy(keyStorePath = jks, trustStorePath = jks)
        val server = TlsServer.bind(serverConfig, port = 0).getOrThrow()
        var accepted: TlsNetTransport? = null
        var client: TlsNetTransport? = null
        try {
            client = TlsNetTransport.connect(config = clientConfig, port = server.port).getOrThrow()
            accepted = server.accept().getOrThrow()
            client.send(envelope()).getOrThrow()
            assertEquals(envelope(), awaitEnvelope(accepted))
        } finally {
            client?.close()
            accepted?.close()
            server.close()
        }
    }

    @Test
    fun `an in-memory SSLContext works without keystore files`() {
        val context = testSslContext()
        val server = TlsServer.bind(TlsConfig(sslContext = context), port = 0).getOrThrow()
        var accepted: TlsNetTransport? = null
        var client: TlsNetTransport? = null
        try {
            client = TlsNetTransport.connect(
                config = TlsConfig(sslContext = context),
                port = server.port,
            ).getOrThrow()
            accepted = server.accept().getOrThrow()
            client.send(envelope()).getOrThrow()
            assertEquals(envelope(), awaitEnvelope(accepted))
        } finally {
            client?.close()
            accepted?.close()
            server.close()
        }
    }

    @Test
    fun `plaintext client is rejected by a tls listener`() {
        val server = TlsServer.bind(serverTlsConfig(), port = 0).getOrThrow()
        var accepted: TlsNetTransport? = null
        var plaintext: TcpNetTransport? = null
        try {
            plaintext = TcpNetTransport.connect(port = server.port).getOrThrow()
            accepted = server.accept().getOrThrow()
            plaintext.send(envelope()).getOrThrow()

            assertNull(
                awaitEnvelope(accepted, timeoutMillis = 1_000L),
                "a plaintext frame must never be delivered by a TLS listener",
            )
            assertTrue(
                awaitClosed(accepted),
                "TLS listener should close a connection that cannot complete the handshake",
            )
            assertTrue(
                awaitClosed(plaintext),
                "plaintext client should observe the rejected TLS connection",
            )
        } finally {
            plaintext?.close()
            accepted?.close()
            server.close()
        }
    }

    @Test
    fun `requireClientAuth accepts a configured client certificate`() {
        val config = serverTlsConfig(requireClientAuth = true)
        val server = TlsServer.bind(config, port = 0).getOrThrow()
        var accepted: TlsNetTransport? = null
        var client: TlsNetTransport? = null
        try {
            client = TlsNetTransport.connect(
                config = clientTlsConfig(),
                port = server.port,
            ).getOrThrow()
            accepted = server.accept().getOrThrow()
            client.send(envelope()).getOrThrow()
            assertEquals(envelope(), awaitEnvelope(accepted))
        } finally {
            client?.close()
            accepted?.close()
            server.close()
        }
    }

    @Test
    fun `invalid tls configuration fails with stable codes and redacts secrets`() {
        val secret = "test-shared-secret-value"
        val password = "not-the-real-password"
        val config = TlsConfig(
            keyStorePath = testKeystorePath(),
            keyStorePassword = TEST_KEYSTORE_PASSWORD.toCharArray(),
            sharedSecret = secret,
        )
        val text = config.toString()
        assertFalse(text.contains(secret), "shared secret leaked through toString")
        assertFalse(text.contains(TEST_KEYSTORE_PASSWORD), "keystore password leaked through toString")
        assertTrue(text.contains("<redacted>"))

        assertEquals(
            NetErrorCode.TLS_CONFIGURATION,
            failureCode(TlsServer.bind(config.copy(enabled = false))),
        )
        assertEquals(
            NetErrorCode.TLS_CONFIGURATION,
            failureCode(TlsServer.bind(TlsConfig(keyStorePath = null))),
        )
        assertEquals(
            NetErrorCode.TLS_CONFIGURATION,
            failureCode(TlsServer.bind(config.copy(protocols = listOf("TLSv1.1")))),
        )
        assertEquals(
            NetErrorCode.INVALID_FIELD,
            failureCode(TlsServer.bind(config.copy(sharedSecret = "  "))),
        )

        val wrongPassword = config.copy(keyStorePassword = password.toCharArray())
        val failed = TlsServer.bind(wrongPassword)
        assertEquals(NetErrorCode.TLS_CONFIGURATION, failureCode(failed))
        val message = (failed as org.oncraft.core.errors.Result.Failure).error.message ?: ""
        assertFalse(message.contains(password), "keystore password leaked through an error message")
        assertNotEquals("", message)
    }

    private fun envelope(sequence: Long = 0L, tick: Long = 0L): NetEnvelope = NetEnvelope(
        schemaVersion = NetProtocol.CURRENT_VERSION,
        type = NetPayloadType.INPUT_FRAME,
        sessionId = "session-1",
        playerId = "player-1",
        sequence = sequence,
        tick = tick,
        payload = InputFrame(
            tick = tick,
            sequence = sequence,
            commands = listOf(NetCommand("thrust", mapOf("amount" to "1"))),
        ),
    )

    private fun assertContentEquals(
        expected: ByteArray,
        actual: ByteArray,
        message: String? = null,
    ) {
        assertTrue(expected.contentEquals(actual), message ?: "byte arrays differ")
    }
}
