package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.net.NetCommand
import org.oncraft.net.NetErrorCode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A5 host tests: a spectator joins for snapshots and cannot change the world.
 *
 * The claim is client-declared but only ever restrictive: it removes input rights and never
 * grants them. The host is the enforcement point, so a modified client that keeps sending input
 * still cannot move anything.
 */
class SpectatorHostTest {

    private fun handshake(host: NetworkHost, client: NetworkClient) = awaitCondition(
        message = "handshake did not complete",
    ) {
        client.poll()
        host.poll()
        client.ready && host.readyPlayerIds.contains(client.playerId)
    }

    @Test
    fun `spectator receives snapshots without becoming a world player`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val client = NetworkClient.connect("viewer-1", host.port, spectator = true).getOrThrow()
        try {
            assertTrue(client.spectator)
            handshake(host, client)
            assertEquals(0, host.playerCount, "a spectator must not occupy a world slot")
            assertTrue(host.readyPlayerIds.contains("viewer-1"))

            host.tick().getOrThrow()
            awaitCondition(message = "spectator did not receive the snapshot") {
                host.poll()
                client.poll()
                client.latestSnapshot != null
            }

            val snapshot = assertNotNull(client.latestSnapshot)
            assertEquals(host.worldSnapshot().tick, snapshot.tick)
            assertTrue(host.worldSnapshot().players.isEmpty())
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `spectator input is refused and the world stays unchanged`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val spectator = NetworkClient.connect("viewer-1", host.port, spectator = true).getOrThrow()
        val player = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            handshake(host, spectator)
            handshake(host, player)
            val before = host.worldSnapshot().players

            // A modified spectator client can still put a frame on the wire; the host must
            // refuse it, keep the connection open and leave the world alone.
            spectator.sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "spectator input was not refused") {
                host.poll()
                host.rejections.any { it.code == NetErrorCode.SPECTATOR_READ_ONLY }
            }
            assertEquals(0, host.pendingInputCount)
            assertFalse(spectator.closed)

            host.tick().getOrThrow()
            assertEquals(before, host.worldSnapshot().players)
            assertTrue(host.directorAudit().isEmpty())
        } finally {
            runCatching { spectator.close() }
            runCatching { player.close() }
            host.close()
        }
    }

    @Test
    fun `spectator effect frame is refused before the director sees it`() {
        val applied = mutableListOf<org.oncraft.uicontrol.Effect>()
        val director = DirectorControl(
            registry = CapabilityRegistry(
                mapOf("dir-token" to org.oncraft.uicontrol.Principal("director-1", org.oncraft.uicontrol.UiRole.DIRECTOR)),
            ),
            sink = { _, effect -> applied += effect },
        )
        val host = NetworkHost.bind(port = 0, director = director).getOrThrow()
        val spectator = NetworkClient.connect(
            "viewer-1",
            host.port,
            capabilityToken = "dir-token",
            spectator = true,
        ).getOrThrow()
        try {
            handshake(host, spectator)
            spectator.sendInput(
                listOf(
                    NetCommand(
                        type = NetCommand.EFFECT_TYPE,
                        effectId = "grant_credits",
                        commandId = "cmd-1",
                        params = mapOf("amount" to "100"),
                    ),
                ),
            ).getOrThrow()

            awaitCondition(message = "spectator effect was not refused") {
                host.poll()
                host.rejections.any { it.code == NetErrorCode.SPECTATOR_READ_ONLY }
            }
            host.tick().getOrThrow()
            assertTrue(applied.isEmpty(), "a spectator must not reach the director sink")
            assertTrue(host.directorAudit().isEmpty())
        } finally {
            runCatching { spectator.close() }
            host.close()
        }
    }
}
