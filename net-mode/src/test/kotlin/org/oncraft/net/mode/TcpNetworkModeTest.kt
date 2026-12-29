package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.net.InputFrame
import org.oncraft.net.NetChecksum
import org.oncraft.net.NetCommand
import org.oncraft.net.NetErrorCode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TcpNetworkModeTest {

    @Test
    fun `host and two clients handshake exchange snapshots and acknowledgements`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            assertTrue(host.port in 1..65_535, "ephemeral port must be assigned")
            repeat(2) { index ->
                clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow()
            }

            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }
                host.poll()
                clients.all { it.ready } &&
                    host.readyPlayerIds == listOf("player-1", "player-2")
            }

            for (tick in 1L..5L) {
                clients.forEachIndexed { index, client ->
                    client.sendInput(
                        listOf(
                            NetCommand("thrust", mapOf("amount" to "1")),
                            NetCommand("turn", mapOf("amount" to if (index == 0) "0.25" else "-0.25")),
                        ),
                    ).getOrThrow()
                }
                awaitCondition(message = "inputs for tick $tick did not arrive") {
                    host.poll()
                    host.pendingInputCount == 2
                }
                val report = host.tick().getOrThrow()
                assertEquals(tick, report.tick)
                assertEquals(2, report.acceptedInputs)
                awaitCondition(message = "snapshot for tick $tick did not reach both clients") {
                    clients.forEach { it.poll() }
                    clients.all { it.latestSnapshot?.tick == tick }
                }
            }

            val finalSnapshot = host.worldSnapshot()
            assertEquals(2, finalSnapshot.players.size)
            assertEquals(listOf("player-1", "player-2"), finalSnapshot.players.map { it.playerId })
            for (client in clients) {
                val snapshot = client.latestSnapshot!!
                assertEquals(finalSnapshot.state, snapshot.state)
                assertEquals(NetChecksum.of(finalSnapshot.state), snapshot.checksum)
                assertEquals(5, client.acknowledgements.size)
                assertTrue(
                    client.acknowledgements.zipWithNext().all { (first, second) -> second > first },
                    "acknowledgements must be monotonic",
                )
                assertTrue(client.acknowledgements.all { it > 0L })
            }
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `duplicate and out-of-order input sequences are rejected`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }

            val first = client.sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "first input did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            awaitCondition(message = "first input was not acknowledged") {
                client.poll()
                client.acknowledgements.contains(first.sequence)
            }

            client.sendRaw(first)
            awaitCondition(message = "duplicate was not rejected") {
                host.poll()
                host.rejections.any { it.code == NetErrorCode.DUPLICATE_SEQUENCE }
            }

            val payload = first.payload as InputFrame
            val gapSequence = first.sequence + 2
            val gap = first.copy(
                sequence = gapSequence,
                payload = InputFrame(
                    tick = first.tick,
                    sequence = gapSequence,
                    commands = payload.commands,
                ),
            )
            client.sendRaw(gap)
            awaitCondition(message = "out-of-order input was not rejected") {
                host.poll()
                host.rejections.any { it.code == NetErrorCode.OUT_OF_ORDER_SEQUENCE }
            }

            val next = client.sendInput(listOf(NetCommand("turn", mapOf("amount" to "-1")))).getOrThrow()
            assertEquals(first.sequence + 1, next.sequence, "rejections must not consume the client sequence")
            awaitCondition(message = "valid input after rejections did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            awaitCondition(message = "valid input was not acknowledged") {
                client.poll()
                client.acknowledgements.contains(next.sequence)
            }
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `disconnect and reconnect get a fresh session and keep the player`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        var reconnected: NetworkClient? = null
        try {
            awaitCondition(message = "host did not become ready") {
                client.poll()
                host.poll()
                client.ready && host.connectedClientCount == 1 &&
                    host.readyPlayerIds == listOf("player-1")
            }
            val firstSession = client.sessionId
            assertTrue(firstSession.isNotBlank())

            client.disconnect("reconnect test")
            awaitCondition(message = "host did not notice the disconnect") {
                host.poll()
                host.connectedClientCount == 0
            }

            reconnected = NetworkClient.connect("player-1", host.port).getOrThrow()
            val fresh = reconnected!!
            awaitCondition(message = "reconnect did not become ready") {
                fresh.poll()
                host.poll()
                fresh.ready && host.connectedClientCount == 1 &&
                    host.readyPlayerIds == listOf("player-1")
            }
            assertNotEquals(firstSession, fresh.sessionId)

            val input = fresh.sendInput(listOf(NetCommand("brake", mapOf("amount" to "1")))).getOrThrow()
            assertEquals(2L, input.sequence, "reconnect starts at hello=0, ready=1")
            awaitCondition(message = "reconnected input did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            awaitCondition(message = "reconnected input was not acknowledged") {
                fresh.poll()
                fresh.acknowledgements.contains(input.sequence)
            }
            assertEquals(1, host.worldSnapshot().players.size)
        } finally {
            reconnected?.close()
            client.close()
            host.close()
        }
    }

    @Test
    fun `disconnected player is removed after the reconnect grace window`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 5).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }
            host.tick().getOrThrow()

            client.disconnect("grace test")
            awaitCondition(message = "host did not record the disconnect") {
                host.poll()
                host.disconnectedPlayerIds == listOf("player-1")
            }
            assertEquals(1, host.playerCount, "the player must survive inside the grace window")

            var ticks = 0
            while (host.playerCount > 0 && ticks < 20) {
                host.tick().getOrThrow()
                ticks += 1
            }

            assertEquals(0, host.playerCount, "the player must expire after the grace window")
            assertTrue(ticks in 1..10, "grace must expire deterministically, took $ticks ticks")
            assertEquals(emptyList(), host.worldSnapshot().players)
            assertEquals(emptyList(), host.disconnectedPlayerIds)
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `reconnecting inside the grace window keeps the player state`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 100).getOrThrow()
        var client = NetworkClient.connect("player-1", host.port).getOrThrow()
        var reconnected: NetworkClient? = null
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }
            client.sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "input did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            client.poll()
            val movedBefore = host.worldSnapshot().players.single()
            assertTrue(movedBefore.x > 0.0, "the player must have moved before reconnecting")

            client.disconnect("reconnect inside grace")
            awaitCondition(message = "host did not record the disconnect") {
                host.poll()
                host.disconnectedPlayerIds == listOf("player-1")
            }
            host.tick().getOrThrow()
            host.tick().getOrThrow()

            reconnected = NetworkClient.connect("player-1", host.port).getOrThrow()
            val fresh = reconnected!!
            awaitCondition(message = "reconnect did not complete") {
                fresh.poll()
                host.poll()
                fresh.ready && host.readyPlayerIds == listOf("player-1")
            }

            assertEquals(emptyList(), host.disconnectedPlayerIds)
            val kept = host.worldSnapshot().players.single()
            assertEquals("player-1", kept.playerId)
            assertTrue(kept.x >= movedBefore.x, "reconnect must keep the authoritative position")
        } finally {
            reconnected?.close()
            client.close()
            host.close()
        }
    }

    @Test
    fun `host closes a connection that exceeds the inbound frame rate limit`() {
        val allowedFrames = 2 // clientHello + clientReady
        val factory = InboundRateLimiterFactory {
            var seen = 0
            InboundRateLimiter {
                seen += 1
                seen <= allowedFrames
            }
        }
        val host = NetworkHost.bind(port = 0, rateLimiterFactory = factory).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }

            client.sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "rate limit was not reported") {
                host.poll()
                host.rejections.any { it.code == NetErrorCode.RATE_LIMITED }
            }

            assertEquals(0, host.connectedClientCount)
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `host binds an explicit address and clients dial it by name`() {
        val address = java.net.InetAddress.getByName("127.0.0.1")
        val host = NetworkHost.bind(port = 0, bindAddress = address).getOrThrow()
        val client = NetworkClient.connect(
            playerId = "player-1",
            port = host.port,
            host = "127.0.0.1",
        ).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }
            assertTrue(host.port in 1..65_535)
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `protocol version mismatch is reported and the client never becomes ready`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val client = NetworkClient.connect(
            playerId = "player-1",
            port = host.port,
            protocolVersion = 2,
        ).getOrThrow()
        try {
            awaitCondition(message = "version mismatch was not reported") {
                host.poll()
                host.rejections.any { it.code == NetErrorCode.PROTOCOL_VERSION_MISMATCH }
            }
            assertFalse(client.awaitReady(300L))
            assertEquals(0, host.connectedClientCount)
            assertEquals(emptyList(), host.readyPlayerIds)
        } finally {
            client.close()
            host.close()
        }
    }


    @Test
    fun `host drains burst inputs from two tcp clients without losing frames`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }
                host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }

            val sent = mutableListOf<Long>()
            for (client in clients) {
                repeat(3) {
                    sent += client.sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow().sequence
                }
            }
            awaitCondition(message = "burst inputs did not arrive") {
                host.poll()
                host.pendingInputCount == 6
            }
            val report = host.tick().getOrThrow()
            assertEquals(6, report.acceptedInputs)
            awaitCondition(message = "acks did not reach clients") {
                clients.forEach { it.poll() }
                clients.all { it.acknowledgements.size == 3 }
            }
            assertEquals(listOf(2L, 3L, 4L), clients[0].acknowledgements)
            assertEquals(listOf(2L, 3L, 4L), clients[1].acknowledgements)
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }


    @Test
    fun `one client disconnect does not remove the other player`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }
                host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }

            clients[1].disconnect("leave")
            awaitCondition(message = "disconnect not observed") {
                host.poll()
                host.connectedClientCount == 1
            }

            assertEquals(listOf("player-1"), host.readyPlayerIds)
            assertEquals(2, host.playerCount)

            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "remaining input did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            awaitCondition(message = "remaining ack not received") {
                clients[0].poll()
                clients[0].acknowledgements.isNotEmpty()
            }
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }


    @Test
    fun `owner can move active players between pockets without breaking identity or ticks`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }
                host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }

            assertEquals(PlayerLocationRegistry.DEFAULT_POCKET_ID, host.playerLocation("player-1").pocketId)
            assertEquals(PlayerLocationRegistry.DEFAULT_POCKET_ID, host.playerLocation("player-2").pocketId)
            assertEquals(listOf(PlayerLocationRegistry.DEFAULT_POCKET_ID), host.knownPocketIds())
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.movePlayerToPocket("player-2", "pocket-b")))

            host.registerPocket("pocket-b").getOrThrow()
            val moved = host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            assertEquals("player-2", moved.playerId)
            assertEquals("pocket-b", moved.pocketId)
            assertEquals(PlayerLocationRegistry.DEFAULT_POCKET_ID, host.playerLocation("player-1").pocketId)
            assertEquals("pocket-b", host.playerLocation("player-2").pocketId)

            val duplicate = host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            assertEquals(moved.generation, duplicate.generation)
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.movePlayerToPocket("player-2", " ")))
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.movePlayerToPocket("ghost", "pocket-b")))

            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "inputs did not arrive") {
                host.poll()
                host.pendingInputCount == 2
            }
            val report = host.tick().getOrThrow()
            assertEquals(1L, report.tick)
            assertEquals(listOf("player-1", "player-2"), report.players.map { it.playerId })
            assertEquals("pocket-b", host.playerLocation("player-2").pocketId)
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }


    @Test
    fun `clients receive only same-pocket players in snapshots`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }
                host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }

            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            host.tick().getOrThrow()

            awaitCondition(message = "filtered snapshots did not arrive") {
                clients.forEach { it.poll() }
                val s1 = clients[0].latestSnapshot
                val s2 = clients[1].latestSnapshot
                s1 != null && s2 != null &&
                    NetworkWorldState.parse(s1.state ?: "").getOrThrow().players.map { it.playerId } == listOf("player-1") &&
                    NetworkWorldState.parse(s2.state ?: "").getOrThrow().players.map { it.playerId } == listOf("player-2")
            }
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `real two clients split reunite with canonical checksums and grace expiry`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 2).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }
                host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }

            assertEquals(listOf(PlayerLocationRegistry.DEFAULT_POCKET_ID), host.knownPocketIds())
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.registerPocket(" ")))
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.movePlayerToPocket("player-2", "pocket-missing")))

            host.registerPocket("pocket-b").getOrThrow()
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.registerPocket("pocket-b")))
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.unregisterPocket("pocket-missing")))
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.unregisterPocket(PlayerLocationRegistry.DEFAULT_POCKET_ID)))

            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.unregisterPocket("pocket-b")))

            host.tick().getOrThrow()
            awaitCondition(message = "split snapshots did not arrive") {
                clients.forEach { it.poll() }
                clients.all { it.latestSnapshot?.tick == 1L }
            }
            val split1 = clients[0].latestSnapshot!!
            val split2 = clients[1].latestSnapshot!!
            assertEquals(listOf("player-1"), NetworkWorldState.parse(split1.state ?: "").getOrThrow().players.map { it.playerId })
            assertEquals(listOf("player-2"), NetworkWorldState.parse(split2.state ?: "").getOrThrow().players.map { it.playerId })
            assertEquals(NetChecksum.of(split1.state ?: ""), split1.checksum)
            assertEquals(NetChecksum.of(split2.state ?: ""), split2.checksum)
            assertNotEquals(split1.checksum, split2.checksum)

            host.movePlayerToPocket("player-2", PlayerLocationRegistry.DEFAULT_POCKET_ID).getOrThrow()
            host.tick().getOrThrow()
            awaitCondition(message = "reunited snapshots did not arrive") {
                clients.forEach { it.poll() }
                clients.all { (it.latestSnapshot?.tick ?: -1L) >= 2L }
            }
            val reunited1 = clients[0].latestSnapshot!!
            val reunited2 = clients[1].latestSnapshot!!
            val reunitedIds = listOf("player-1", "player-2")
            assertEquals(reunitedIds, NetworkWorldState.parse(reunited1.state ?: "").getOrThrow().players.map { it.playerId })
            assertEquals(reunited1.state, reunited2.state)
            assertEquals(reunited1.checksum, reunited2.checksum)
            assertEquals(NetChecksum.of(reunited1.state ?: ""), reunited1.checksum)

            clients[1].disconnect("grace")
            awaitCondition(message = "disconnect not observed") {
                host.poll()
                host.disconnectedPlayerIds == listOf("player-2")
            }
            assertTrue(host.playerCount == 2)

            var ticks = 0
            while (host.playerCount > 1 && ticks < 10) {
                host.tick().getOrThrow()
                ticks += 1
            }
            assertEquals(1, host.playerCount)
            assertEquals(emptyList(), host.disconnectedPlayerIds)
            assertEquals(PlayerLocationRegistry.DEFAULT_POCKET_ID, host.playerLocation("player-2").pocketId)
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.movePlayerToPocket("player-2", PlayerLocationRegistry.DEFAULT_POCKET_ID)))

            host.unregisterPocket("pocket-b").getOrThrow()
            assertEquals(listOf(PlayerLocationRegistry.DEFAULT_POCKET_ID), host.knownPocketIds())
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `per-pocket runtime splits ticks movement and wire snapshots without cross-pocket leaks`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }
                host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }

            host.tick().getOrThrow()
            host.tick().getOrThrow()
            host.tick().getOrThrow()
            assertEquals(3L, host.hostTick)
            host.registerPocket("pocket-b").getOrThrow()
            val defaultLocal = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.tick
            val pocketBLocal = host.pocketSnapshot("pocket-b")!!.tick
            assertEquals(3L, defaultLocal)
            assertEquals(0L, pocketBLocal)

            // Give player-1 movement in default pocket before split.
            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "pre-split inputs did not arrive") {
                host.poll(); host.pendingInputCount == 2
            }
            host.tick().getOrThrow() // tick 4: applies to default world
            awaitCondition(message = "pre-split snapshots missing") {
                clients.forEach { it.poll() }; clients.all { (it.latestSnapshot?.tick ?: -1L) == 4L }
            }
            val p1BeforeSplit = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            val p2BeforeSplit = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-2" }
            assertTrue(p1BeforeSplit.x > 0.0)
            assertTrue(p2BeforeSplit.x > 0.0)

            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            assertEquals(1, host.pocketSnapshot("pocket-b")!!.players.size)
            assertEquals("player-2", host.pocketSnapshot("pocket-b")!!.players.single().playerId)
            assertEquals(listOf("player-1"), host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.map { it.playerId })

            // Command only player-2 in pocket-b; player-1 should keep drifting in default world unaffected.
            clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "pocket-b input did not arrive") { host.poll(); host.pendingInputCount == 1 }
            host.tick().getOrThrow() // tick 5
            awaitCondition(message = "split tick snapshots missing") {
                clients.forEach { it.poll() }; clients.all { (it.latestSnapshot?.tick ?: -1L) == 5L }
            }

            val p1After = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            val p2After = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            assertTrue(p1After.x > p1BeforeSplit.x, "default-pocket player must continue moving independently")
            assertTrue(p2After.x > p2BeforeSplit.x, "moved player must move in its own pocket world")
            // No cross-pocket leak: player-2 not in default, player-1 not in pocket-b.
            assertTrue(host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.none { it.playerId == "player-2" })
            assertTrue(host.pocketSnapshot("pocket-b")!!.players.none { it.playerId == "player-1" })

            val s1 = clients[0].latestSnapshot!!
            val s2 = clients[1].latestSnapshot!!
            assertEquals(NetChecksum.of(s1.state ?: ""), s1.checksum)
            assertEquals(NetChecksum.of(s2.state ?: ""), s2.checksum)
            assertEquals(5L, s1.tick)
            assertEquals(5L, s2.tick)
            assertEquals(listOf("player-1"), NetworkWorldState.parse(s1.state ?: "").getOrThrow().players.map { it.playerId })
            assertEquals(listOf("player-2"), NetworkWorldState.parse(s2.state ?: "").getOrThrow().players.map { it.playerId })
            // local pocket ticks differ (proof of actual per-pocket runtimes)
            assertEquals(5L, host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.tick)
            assertEquals(2L, host.pocketSnapshot("pocket-b")!!.tick)

            // Rejoin player-2 to default; state/control/position preserved.
            val p2BeforeRejoin = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            host.movePlayerToPocket("player-2", PlayerLocationRegistry.DEFAULT_POCKET_ID).getOrThrow()
            val p2AfterRejoin = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-2" }
            assertEquals(p2BeforeRejoin, p2AfterRejoin)

            host.tick().getOrThrow() // tick 6
            awaitCondition(message = "rejoin snapshots missing") {
                clients.forEach { it.poll() }; clients.all { (it.latestSnapshot?.tick ?: -1L) == 6L }
            }
            val rejoin1 = clients[0].latestSnapshot!!
            val rejoin2 = clients[1].latestSnapshot!!
            assertEquals(rejoin1.state, rejoin2.state)
            assertEquals(rejoin1.checksum, rejoin2.checksum)
            assertEquals(listOf("player-1", "player-2"), NetworkWorldState.parse(rejoin1.state ?: "").getOrThrow().players.map { it.playerId })
            // wire ticks monotonic for each client
            assertTrue(clients[0].acknowledgements.zipWithNext().all { (a, b) -> b > a })
            assertTrue(clients[1].acknowledgements.zipWithNext().all { (a, b) -> b > a })
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `secondary pocket reconnect grace spectator and capacity invariants`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 2).getOrThrow()
        val spectator = NetworkClient.connect("viewer-1", host.port, spectator = true).getOrThrow()
        val c1 = NetworkClient.connect("player-1", host.port).getOrThrow()
        var c2 = NetworkClient.connect("player-2", host.port).getOrThrow()
        var c2b: NetworkClient? = null
        try {
            awaitCondition(message = "handshake did not complete") {
                spectator.poll(); c1.poll(); c2.poll(); host.poll()
                spectator.ready && c1.ready && c2.ready && host.readyPlayerIds.containsAll(listOf("player-1", "player-2", "viewer-1"))
            }

            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.movePlayerToPocket("viewer-1", "pocket-b")))
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.movePlayerToPocket("player-2", "pocket-missing")))

            // Spectator stays on default-only view and cannot move world.
            host.tick().getOrThrow()
            awaitCondition(message = "spectator/default snapshot missing") {
                spectator.poll(); c1.poll(); c2.poll()
                spectator.latestSnapshot?.tick == 1L && c1.latestSnapshot?.tick == 1L && c2.latestSnapshot?.tick == 1L
            }
            assertEquals(listOf("player-1"), NetworkWorldState.parse(spectator.latestSnapshot?.state ?: "").getOrThrow().players.map { it.playerId })
            assertEquals(listOf("player-2"), NetworkWorldState.parse(c2.latestSnapshot?.state ?: "").getOrThrow().players.map { it.playerId })

            // Reconnect in secondary pocket preserves state.
            val beforeDisconnect = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            c2.disconnect("drop")
            awaitCondition(message = "disconnect not observed") {
                host.poll(); host.disconnectedPlayerIds == listOf("player-2")
            }
            assertEquals(NetErrorCode.INVALID_FIELD, failureCode(host.unregisterPocket("pocket-b")))
            // No host tick here: reconnect must preserve exact pocket state within grace.
            c2b = NetworkClient.connect("player-2", host.port).getOrThrow()
            val re = c2b!!
            awaitCondition(message = "reconnect to secondary pocket did not complete") {
                re.poll(); host.poll(); re.ready && host.readyPlayerIds.contains("player-2") && host.disconnectedPlayerIds.isEmpty()
            }
            assertEquals("pocket-b", host.playerLocation("player-2").pocketId)
            val afterReconnect = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            assertEquals(beforeDisconnect, afterReconnect)
            assertTrue(host.playerCount >= 2)

            // Grace expiry removes from own world and frees unregister.
            re.disconnect("bye")
            awaitCondition(message = "disconnect 2 not observed") { host.poll(); host.disconnectedPlayerIds == listOf("player-2") }
            var ticks = 0
            while (host.playerCount > 1 && ticks < 10) { host.tick().getOrThrow(); ticks++ }
            assertEquals(1, host.playerCount)
            assertEquals(emptyList(), host.disconnectedPlayerIds)
            host.unregisterPocket("pocket-b").getOrThrow()
            assertEquals(listOf(PlayerLocationRegistry.DEFAULT_POCKET_ID), host.knownPocketIds())
        } finally {
            runCatching { c2b?.close() }
            runCatching { c2.close() }
            runCatching { c1.close() }
            runCatching { spectator.close() }
            host.close()
        }
    }

    @Test
    fun `stale input is rejected when player moves A to B to A before tick`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll(); host.poll(); client.ready && host.readyPlayerIds == listOf("player-1")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.tick().getOrThrow() // advance host; pocket-b remains at local tick 0

            val stale = client.sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "stale input was not queued") {
                host.poll(); host.pendingInputCount == 1
            }

            host.movePlayerToPocket("player-1", "pocket-b").getOrThrow()
            host.movePlayerToPocket("player-1", PlayerLocationRegistry.DEFAULT_POCKET_ID).getOrThrow()

            val report = host.tick().getOrThrow()
            assertEquals(0, report.acceptedInputs)
            assertTrue(host.rejections.any { it.playerId == "player-1" && it.message.contains("crossed pocket/location boundary") })
            awaitCondition(message = "stale input ACK was not received") {
                client.poll(); client.acknowledgements.contains(stale.sequence)
            }

            val before = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            assertEquals(0.0, before.x)
            assertEquals(0.0, before.vx)

            val fresh = client.sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "fresh input was not queued") {
                host.poll(); host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            awaitCondition(message = "fresh input ACK was not received") {
                client.poll(); client.acknowledgements.contains(fresh.sequence)
            }
            val after = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            assertTrue(after.x > 0.0, "fresh input after A->B->A boundary must apply")
        } finally {
            runCatching { client.close() }
            host.close()
        }
    }

    @Test
    fun `same-id spectator is not evicted by real player reconnect`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 10).getOrThrow()
        val real = NetworkClient.connect("player-1", host.port).getOrThrow()
        val spectator = NetworkClient.connect("player-1", host.port, spectator = true).getOrThrow()
        var reconnected: NetworkClient? = null
        try {
            awaitCondition(message = "handshake did not complete") {
                real.poll(); spectator.poll(); host.poll()
                real.ready && spectator.ready && host.playerCount == 1 && host.connectedClientCount == 2
            }
            host.tick().getOrThrow()
            awaitCondition(message = "spectator snapshot missing") {
                real.poll(); spectator.poll(); host.poll(); if (spectator.latestSnapshot == null) host.tick().getOrThrow(); spectator.latestSnapshot != null
            }

            real.disconnect("drop")
            awaitCondition(message = "disconnect not observed") {
                host.poll(); host.disconnectedPlayerIds == listOf("player-1")
            }
            assertFalse(spectator.closed)

            reconnected = NetworkClient.connect("player-1", host.port).getOrThrow()
            val re = reconnected!!
            awaitCondition(message = "real reconnect did not complete") {
                re.poll(); spectator.poll(); host.poll()
                re.ready && host.readyPlayerIds.contains("player-1") && host.disconnectedPlayerIds.isEmpty()
            }
            assertFalse(spectator.closed, "spectator with same id must not be evicted by real reconnect")
            host.tick().getOrThrow()
            awaitCondition(message = "spectator still receiving snapshots") {
                spectator.poll(); re.poll(); host.poll(); (spectator.latestSnapshot?.tick ?: -1L) >= host.hostTick
            }
            assertFalse(spectator.closed)
        } finally {
            runCatching { reconnected?.close() }; runCatching { spectator.close() }; runCatching { real.close() }; host.close()
        }
    }

    @Test
    fun `spectator sharing id does not block grace expiry of real secondary-pocket player`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 2).getOrThrow()
        val real = NetworkClient.connect("player-2", host.port).getOrThrow()
        val spectator = NetworkClient.connect("player-2", host.port, spectator = true).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                real.poll(); spectator.poll(); host.poll()
                real.ready && spectator.ready && host.playerCount == 1 && host.connectedClientCount == 2
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            host.tick().getOrThrow()
            awaitCondition(message = "spectator snapshot missing") {
                real.poll(); spectator.poll(); host.poll(); if (spectator.latestSnapshot == null) host.tick().getOrThrow(); spectator.latestSnapshot != null
            }
            assertEquals(emptyList<String>(), NetworkWorldState.parse(spectator.latestSnapshot?.state ?: "").getOrThrow().players.map { it.playerId })

            real.disconnect("drop real")
            awaitCondition(message = "disconnect not observed") {
                host.poll(); host.disconnectedPlayerIds == listOf("player-2")
            }
            assertFalse(spectator.closed)

            var ticks = 0
            while (host.playerCount > 0 && ticks < 10) { host.tick().getOrThrow(); ticks++ }
            assertEquals(0, host.playerCount)
            assertEquals(emptyList(), host.disconnectedPlayerIds)

            host.tick().getOrThrow()
            awaitCondition(message = "observer did not remain connected") {
                spectator.poll(); host.poll(); (spectator.latestSnapshot?.tick ?: -1L) >= host.hostTick
            }
            assertFalse(spectator.closed)
            assertEquals(emptyList<String>(), NetworkWorldState.parse(spectator.latestSnapshot?.state ?: "").getOrThrow().players.map { it.playerId })
        } finally {
            runCatching { spectator.close() }; runCatching { real.close() }; host.close()
        }
    }

    @Test
    fun `global player capacity is enforced across pocket worlds`() {
        val host = NetworkHost.bind(port = 0, maxPlayers = 2).getOrThrow()
        val c1 = NetworkClient.connect("player-1", host.port).getOrThrow()
        val c2 = NetworkClient.connect("player-2", host.port).getOrThrow()
        var c3: NetworkClient? = null
        try {
            awaitCondition(message = "first two did not become ready") {
                c1.poll(); c2.poll(); host.poll()
                c1.ready && c2.ready && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            c3 = NetworkClient.connect("player-3", host.port).getOrThrow()
            // third player must be rejected by global cap even though pockets are split
            awaitCondition(message = "global cap rejection not observed") {
                c3!!.poll(); host.poll()
                host.rejections.any { it.playerId == "player-3" } || c3!!.closed
            }
            assertFalse(host.readyPlayerIds.contains("player-3"))
            assertEquals(2, host.playerCount)
        } finally {
            runCatching { c3?.close() }; runCatching { c2.close() }; runCatching { c1.close() }; host.close()
        }
    }

    @Test
    fun `paused turn step is coalesced scheduled and does not step other pocket extra`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }
                host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()

            host.tick().getOrThrow() // baseline
            awaitCondition(message = "baseline snapshots missing") {
                clients.forEach { it.poll() }; clients.all { (it.latestSnapshot?.tick ?: -1L) == 1L }
            }
            val a0 = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            val b0 = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            val bLocal0 = host.pocketSnapshot("pocket-b")!!.tick

            // A moves in realtime; B paused (generic movement rejected+ACKed, no local step).
            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "inputs not queued") { host.poll(); host.pendingInputCount == 2 }
            host.tick().getOrThrow()
            awaitCondition(message = "post-tick snapshots missing") {
                clients.forEach { it.poll() }; clients.all { (it.latestSnapshot?.tick ?: -1L) == 2L }
            }
            val a1 = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            val b1 = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            assertTrue(a1.x > a0.x)
            assertEquals(b0, b1)
            assertEquals(bLocal0, host.pocketSnapshot("pocket-b")!!.tick)
            assertTrue(host.rejections.any { it.playerId == "player-2" && it.message.contains("paused") })

            // Queue generic movement for B and request turn step twice (coalesced).
            clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "paused input not queued") { host.poll(); host.pendingInputCount == 1 }
            host.requestPocketTurnStep("pocket-b").getOrThrow()
            host.requestPocketTurnStep("pocket-b").getOrThrow() // coalesce

            val hostTickBefore = host.hostTick
            host.tick().getOrThrow()
            awaitCondition(message = "turn snapshots missing") {
                clients.forEach { it.poll() }; clients.all { (it.latestSnapshot?.tick ?: -1L) == hostTickBefore + 1 }
            }
            val a2 = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            val b2 = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            // A stepped once normally; B stepped once (scheduled turn) but generic input was rejected.
            assertTrue(a2.x > a1.x, "A should step once normally")
            assertEquals(bLocal0 + 1, host.pocketSnapshot("pocket-b")!!.tick, "B should step exactly once")
            assertEquals(b1.x, b2.x, "generic paused input must not apply even when turn step queued")
            assertTrue(host.rejections.any { it.playerId == "player-2" && it.message.contains("paused") })

            // No second pending step consumed automatically.
            val bLocalAfter = host.pocketSnapshot("pocket-b")!!.tick
            host.tick().getOrThrow()
            assertEquals(bLocalAfter, host.pocketSnapshot("pocket-b")!!.tick, "coalesced turn step must not repeat")
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `stale paused input is rejected on resume and cadence gates off-tick inputs`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()

            // Queue input while realtime, then pause+resume before tick (policy generation boundary).
            val stale = clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "stale input not queued") { host.poll(); host.pendingInputCount == 1 }
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.paused()).getOrThrow()
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.REALTIME).getOrThrow()
            host.tick().getOrThrow()
            awaitCondition(message = "stale ack missing") { clients[1].poll(); clients[1].acknowledgements.contains(stale.sequence) }
            val bAfterStale = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            assertEquals(0.0, bAfterStale.x)
            assertTrue(host.rejections.any { it.playerId == "player-2" && it.message.contains("policy changed") })

            // Cadence N=2: off-tick rejects, on-tick applies.
            host.setPocketTimePolicy("pocket-b", PocketTimePolicy.cadence(2)).getOrThrow()
            host.tick().getOrThrow() // hostTick becomes 2 -> cadence step due (2 % 2 == 0)
            val bLocalAfterStep = host.pocketSnapshot("pocket-b")!!.tick

            val offTick = clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "off-tick input not queued") { host.poll(); host.pendingInputCount == 1 }
            host.tick().getOrThrow() // hostTick becomes 3 -> off-tick
            awaitCondition(message = "off-tick ack missing") { clients[1].poll(); clients[1].acknowledgements.contains(offTick.sequence) }
            val bOff = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            assertEquals(0.0, bOff.x)
            assertEquals(bLocalAfterStep, host.pocketSnapshot("pocket-b")!!.tick, "cadence off-tick must not step world")
            assertTrue(host.rejections.any { it.playerId == "player-2" && it.message.contains("not stepping this tick") })

            val onTick = clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "on-tick input not queued") { host.poll(); host.pendingInputCount == 1 }
            host.tick().getOrThrow() // hostTick becomes 4 -> on-tick
            awaitCondition(message = "on-tick ack missing") { clients[1].poll(); clients[1].acknowledgements.contains(onTick.sequence) }
            val bOn = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            assertTrue(bOn.x > 0.0, "cadence on-tick input must apply")
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `invalid mixed command frame is all-or-nothing over real tcp and does not affect other pocket`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            repeat(2) { index -> clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow() }
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients.all { it.ready } && host.readyPlayerIds == listOf("player-1", "player-2")
            }
            host.registerPocket("pocket-b").getOrThrow()
            host.movePlayerToPocket("player-2", "pocket-b").getOrThrow()
            awaitCondition(message = "move settled") { host.poll(); clients.forEach { it.poll() }; host.playerLocation("player-2").pocketId == "pocket-b" }

            val bad = clients[1].sendInput(
                listOf(
                    NetCommand("thrust", mapOf("amount" to "1")),
                    NetCommand("turn", mapOf("amount" to "abc")), // invalid after valid prefix
                ),
            ).getOrThrow()
            val goodOther = clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "inputs not queued") { host.poll(); host.pendingInputCount == 2 }

            val beforeB = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            host.tick().getOrThrow()

            val committedTick = host.hostTick
            awaitCondition(message = "committed snapshots or good ack missing") {
                clients.forEach { it.poll() }
                clients.all { it.latestSnapshot?.tick == committedTick } && clients[0].acknowledgements.contains(goodOther.sequence)
            }
            // Legacy invalid-world-command semantics: host records rejection, no success ACK.
            assertFalse(clients[1].acknowledgements.contains(bad.sequence))

            val afterA = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            val afterB = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            assertTrue(afterA.x > 0.0, "other pocket/player must be unaffected")
            assertEquals(beforeB.x, afterB.x, "invalid frame must not partially apply thrust")
            assertEquals(beforeB.y, afterB.y)
            assertEquals(beforeB.vx, afterB.vx)
            assertEquals(beforeB.vy, afterB.vy)
            assertEquals(beforeB.heading, afterB.heading)
            assertTrue(host.rejections.any { it.playerId == "player-2" && it.code == NetErrorCode.INVALID_FIELD })

            // Good packet recovers.
            val recover = clients[1].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "recover input not queued") { host.poll(); host.pendingInputCount == 1 }
            host.tick().getOrThrow()
            awaitCondition(message = "recover ack missing") { clients[1].poll(); clients[1].acknowledgements.contains(recover.sequence) }
            val recovered = host.pocketSnapshot("pocket-b")!!.players.single { it.playerId == "player-2" }
            assertTrue(recovered.x > 0.0, "valid input after rejected frame must apply")
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `application command default host returns unavailable without mutating world and enforces pending limit`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            clients += NetworkClient.connect("player-1", host.port).getOrThrow()
            clients += NetworkClient.connect("player-2", host.port, spectator = true).getOrThrow()
            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }; host.poll()
                clients[0].ready && clients[1].ready && host.readyPlayerIds == listOf("player-1", "player-2") && host.playerCount==1 && host.connectedClientCount == 2
            }

            val before = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!

            clients[0].sendApplicationCommand(1L, "cmd-1", "quest.accept", "default", 0L, """{"step":1}""").getOrThrow()
            // one in-flight per connection
            val second = clients[0].sendApplicationCommand(2L, "cmd-2", "quest.accept", "default", 0L, """{"step":2}""")
            assertTrue(second is org.oncraft.core.errors.Result.Failure)

            awaitCondition(message = "application result missing") {
                clients[0].poll(); host.poll(); clients[0].latestApplicationCommandResult != null
            }
            val res = clients[0].latestApplicationCommandResult!!
            assertEquals(1L, res.requestId)
            assertEquals("cmd-1", res.commandId)
            assertEquals(org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE, res.status)
            assertEquals("NO_HANDLER", res.outcomeCode)
            assertEquals(null, res.committedHostTick)
            assertEquals(null, res.payload)
            assertTrue(clients[0].sendApplicationCommand(1L,"repeat", "quest.accept","default",0L,"{}") is org.oncraft.core.errors.Result.Failure)
            clients[0].sendApplicationCommand(2L,"cmd-2","quest.accept","default",0L,"{}" ).getOrThrow()
            awaitCondition(message="second result missing"){clients[0].poll();host.poll();clients[0].latestApplicationCommandResult?.requestId==2L}

            // spectator also unavailable, no info
            clients[1].sendApplicationCommand(1L, "cmd-s1", "quest.accept", "default", 0L, """{"x":1}""").getOrThrow()
            awaitCondition(message = "spectator application result missing") {
                clients[1].poll(); host.poll(); clients[1].latestApplicationCommandResult != null
            }
            val spec = clients[1].latestApplicationCommandResult!!
            assertEquals(org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE, spec.status)
            assertEquals("NO_HANDLER", spec.outcomeCode)
            assertEquals(null, spec.payload)

            // No world mutation / legacy snapshot normal.
            val after = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!
            assertEquals(before, after)

            clients[0].sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "input not queued") { host.poll(); host.pendingInputCount == 1 }
            host.tick().getOrThrow()
            awaitCondition(message = "snapshot missing") { clients[0].poll(); clients[0].latestSnapshot != null && clients[0].latestSnapshot!!.tick == 1L }
            val moved = host.pocketSnapshot(PlayerLocationRegistry.DEFAULT_POCKET_ID)!!.players.single { it.playerId == "player-1" }
            assertTrue(moved.x > 0.0)
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `application command reconnect clears pending result and resets request id`() {
        val host=NetworkHost.bind(port=0,reconnectGraceTicks=200).getOrThrow()
        val client=NetworkClient.connect(playerId="player-1",port=host.port,reconnect=ReconnectPolicy(initialDelayMillis=5,maxDelayMillis=20,connectTimeoutMillis=500)).getOrThrow()
        try {
            awaitCondition(message="ready"){client.poll();host.poll();client.ready&&host.readyPlayerIds==listOf("player-1")}
            client.sendApplicationCommand(7L,"old-id","quest.accept","default",0L,"{}").getOrThrow()
            assertEquals(7L,client.pendingApplicationCommandRequestId)
            val oldEpoch=client.connectionEpoch
            client.simulateTransportFailure()
            assertEquals(null,client.pendingApplicationCommandRequestId)
            assertEquals(null,client.latestApplicationCommandResult)
            awaitCondition(message="disconnected"){host.poll();host.disconnectedPlayerIds.contains("player-1")}
            awaitCondition(message="reconnected"){client.poll();host.poll();client.ready&&client.connectionEpoch>oldEpoch&&host.readyPlayerIds==listOf("player-1")}
            client.sendApplicationCommand(1L,"new-id","quest.accept","default",0L,"{}").getOrThrow()
            awaitCondition(message="new result"){host.poll();client.poll();client.latestApplicationCommandResult?.requestId==1L}
            assertEquals("new-id",client.latestApplicationCommandResult!!.commandId)
            assertEquals(org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE,client.latestApplicationCommandResult!!.status)
        } finally {client.close();host.close()}
    }

    @Test
    fun `application command flood closes only flooding peer`() {
        val host=NetworkHost.bind(port=0).getOrThrow()
        val healthy=NetworkClient.connect("healthy",host.port).getOrThrow()
        val transport=TcpNetTransport.connect(port=host.port).getOrThrow()
        val raw=org.oncraft.net.NetSession(transport,org.oncraft.net.NetRole.CLIENT,"flood")
        try {
            raw.connect().getOrThrow()
            var rawReady=false
            awaitCondition(message="both ready"){
                host.poll();healthy.poll();val event=raw.receive().getOrThrow()
                if(event is org.oncraft.net.NetEvent.Connected){raw.sendReady().getOrThrow();rawReady=true}
                rawReady&&healthy.ready&&host.readyPlayerIds.containsAll(listOf("healthy","flood"))
            }
            repeat(24){raw.send(org.oncraft.net.ApplicationCommandRequest((it+1).toLong(),"cmd-$it","quest.accept","default",0L,"{}")).getOrThrow()}
            assertTrue(transport.awaitFlushed(1000))
            awaitCondition(message="flood rejected"){host.poll();healthy.poll();host.rejections.any{it.code==NetErrorCode.RATE_LIMITED&&it.playerId=="flood"}}
            assertEquals(listOf("healthy"),host.readyPlayerIds)
            healthy.sendApplicationCommand(1L,"healthy-id","quest.accept","default",0L,"{}").getOrThrow()
            awaitCondition(message="healthy receives"){host.poll();healthy.poll();healthy.latestApplicationCommandResult?.requestId==1L}
            assertEquals(org.oncraft.net.ApplicationCommandStatus.UNAVAILABLE,healthy.latestApplicationCommandResult!!.status)
        } finally {raw.close();healthy.close();host.close()}
    }
}
