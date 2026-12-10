package org.oncraft.net.tls

import org.junit.jupiter.api.Test
import org.oncraft.net.NetCommand
import org.oncraft.net.NetErrorCode
import org.oncraft.net.mode.NetworkClient
import org.oncraft.net.mode.NetworkHost
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TlsAuthTest {

    @Test
    fun `tls host with matching token completes the handshake and accepts input`() {
        val host = NetworkHost.bind(
            port = 0,
            serverFactory = TlsServerFactory(serverTlsConfig()),
            sharedSecret = TOKEN,
        ).getOrThrow()
        val client = NetworkClient.connect(
            playerId = "player-1",
            port = host.port,
            transportFactory = TlsClientTransportFactory(clientTlsConfig()),
            sharedSecret = TOKEN,
        ).getOrThrow()
        try {
            awaitCondition(message = "TLS authentication did not complete") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }
            val input = client.sendInput(
                listOf(NetCommand("thrust", mapOf("amount" to "1"))),
            ).getOrThrow()
            awaitCondition(message = "authenticated input did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            val report = host.tick().getOrThrow()
            assertEquals(1, report.acceptedInputs)
            awaitCondition(message = "snapshot did not reach the authenticated client") {
                client.poll()
                client.latestSnapshot?.tick == report.tick
            }
            assertTrue(client.acknowledgements.contains(input.sequence))
            assertEquals(listOf("player-1"), report.snapshot.players.map { it.playerId })
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `tls host rejects a wrong token with AUTH_FAILED and never mutates the world`() {
        val host = NetworkHost.bind(
            port = 0,
            serverFactory = TlsServerFactory(serverTlsConfig()),
            sharedSecret = TOKEN,
        ).getOrThrow()
        val client = NetworkClient.connect(
            playerId = "player-1",
            port = host.port,
            transportFactory = TlsClientTransportFactory(clientTlsConfig()),
            sharedSecret = "wrong-token",
        ).getOrThrow()
        try {
            awaitCondition(message = "wrong token was not rejected") {
                client.poll()
                host.poll()
                host.rejections.any { it.code == NetErrorCode.AUTH_FAILED }
            }
            assertTrue(
                host.rejections.none { it.message.contains("wrong-token") },
                "rejection message must not contain the supplied token",
            )
            assertFalse(client.ready)
            assertFalse(client.awaitReady(300L))
            assertEquals(emptyList(), host.readyPlayerIds)
            assertEquals(0, host.connectedClientCount)
            assertEquals(emptyList(), host.worldSnapshot().players)
            assertEquals(0L, host.worldSnapshot().tick)
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `tls host rejects a missing token with AUTH_REQUIRED and never mutates the world`() {
        val host = NetworkHost.bind(
            port = 0,
            serverFactory = TlsServerFactory(serverTlsConfig()),
            sharedSecret = TOKEN,
        ).getOrThrow()
        val client = NetworkClient.connect(
            playerId = "player-1",
            port = host.port,
            transportFactory = TlsClientTransportFactory(clientTlsConfig()),
        ).getOrThrow()
        try {
            awaitCondition(message = "missing token was not rejected") {
                client.poll()
                host.poll()
                host.rejections.any { it.code == NetErrorCode.AUTH_REQUIRED }
            }
            assertFalse(client.ready)
            assertEquals(emptyList(), host.readyPlayerIds)
            assertEquals(0, host.worldSnapshot().players.size)
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `shared-secret authentication also works over the plaintext transport`() {
        val host = NetworkHost.bind(port = 0, sharedSecret = TOKEN).getOrThrow()
        val wrong = NetworkClient.connect(
            playerId = "wrong",
            port = host.port,
            sharedSecret = "not-the-token",
        ).getOrThrow()
        try {
            awaitCondition(message = "plaintext wrong token was not rejected") {
                wrong.poll()
                host.poll()
                host.rejections.any { it.code == NetErrorCode.AUTH_FAILED }
            }
            assertEquals(emptyList(), host.readyPlayerIds)
        } finally {
            wrong.close()
        }

        val correct = NetworkClient.connect(
            playerId = "player-1",
            port = host.port,
            sharedSecret = TOKEN,
        ).getOrThrow()
        try {
            awaitCondition(message = "plaintext authentication did not complete") {
                correct.poll()
                host.poll()
                correct.ready && host.readyPlayerIds == listOf("player-1")
            }
        } finally {
            correct.close()
            host.close()
        }
    }

    private companion object {
        const val TOKEN = "integration-test-shared-secret"
    }
}
