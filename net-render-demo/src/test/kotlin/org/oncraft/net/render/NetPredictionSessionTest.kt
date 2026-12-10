package org.oncraft.net.render

import org.junit.jupiter.api.Test
import org.oncraft.net.NetCommand
import org.oncraft.net.mode.NetworkWorld
import org.oncraft.net.mode.PlayerWorldState
import org.oncraft.net.mode.WorldSnapshot
import org.oncraft.net.prediction.ReconcileOutcome
import org.oncraft.net.prediction.RemoteInterpolationConfig
import org.oncraft.render.api.RenderCameraMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetPredictionSessionTest {

    @Test
    fun `prediction is visible before the next server snapshot`() {
        val host = hostWorld()
        val session = NetPredictionSession(LOCAL)
        val initial = host.snapshot()
        session.offer(initial)
        assertTrue(session.isInitialized)

        session.applyLocalInput(thrust("1"))
        val merged = assertNotNull(session.mergedSnapshot())

        assertEquals(1L, merged.tick)
        assertTrue(merged.tick > initial.tick, "predicted tick must run ahead of authority")
        val predictedLocal = merged.players.first { it.playerId == LOCAL }
        assertTrue(predictedLocal.x > 0.0, "local input must move the predicted player")
        val authoritativeRemote = initial.players.first { it.playerId == REMOTE }
        val mergedRemote = merged.players.first { it.playerId == REMOTE }
        assertEquals(authoritativeRemote.x, mergedRemote.x, 1e-9)
        assertEquals(authoritativeRemote.y, mergedRemote.y, 1e-9)
        assertEquals(listOf(LOCAL, REMOTE), merged.players.map { it.playerId })
    }

    @Test
    fun `merged snapshot keeps mapper ids colours and chase camera`() {
        val host = hostWorld()
        val session = NetPredictionSession(LOCAL)
        session.offer(host.snapshot())
        session.applyLocalInput(thrust("1"))

        val render = assertNotNull(NetRenderMapper.map(assertNotNull(session.mergedSnapshot()), LOCAL))
        assertEquals(
            listOf("net-player-$LOCAL", "net-player-$REMOTE"),
            render.entities.map { it.id },
        )
        assertEquals(NetRenderMapper.playerColor(LOCAL), render.entities[0].baseColor)
        assertEquals(NetRenderMapper.playerColor(REMOTE), render.entities[1].baseColor)
        val camera = assertNotNull(render.camera)
        assertEquals(RenderCameraMode.CHASE, camera.mode)
        assertEquals("net-player-$LOCAL", camera.targetId)
    }

    @Test
    fun `lockstep prediction reconciles to the host within tolerance`() {
        val host = hostWorld()
        val session = NetPredictionSession(LOCAL, delayTicks = 0)
        session.offer(host.snapshot())

        repeat(90) { tick ->
            val commands = script(tick)
            val input = assertNotNull(
                session.applyLocalInput(commands),
                "prediction must be initialized at tick $tick",
            )
            assertEquals(tick.toLong(), input.tick)
            host.applyCommands(LOCAL, commands).getOrThrow()
            host.applyCommands(REMOTE, remoteScript(tick)).getOrThrow()
            host.step().getOrThrow()
            val results = session.offer(host.snapshot())
            assertTrue(results.isNotEmpty(), "undelayed snapshot must reconcile at tick $tick")
        }

        val hostLocal = host.snapshot().players.first { it.playerId == LOCAL }
        val predicted = assertNotNull(session.engine.localPlayerState())
        assertEquals(host.tick, session.predictedTick)
        assertEquals(host.tick, session.lastServerTick)
        assertPlayerEquals(hostLocal, predicted, 1e-4)
        assertTrue(
            session.maxObservedPositionError < 1e-4,
            "max error was ${session.maxObservedPositionError}",
        )
        assertEquals(0, session.pendingSnapshotCount)
    }

    @Test
    fun `delayed snapshots are buffered and reconciled with replay`() {
        val host = hostWorld()
        val session = NetPredictionSession(LOCAL, delayTicks = 4)
        session.offer(host.snapshot())

        repeat(30) { tick ->
            val commands = script(tick)
            session.applyLocalInput(commands)
            host.applyCommands(LOCAL, commands).getOrThrow()
            host.applyCommands(REMOTE, remoteScript(tick)).getOrThrow()
            host.step().getOrThrow()
            session.offer(host.snapshot())
        }

        assertEquals(30L, session.predictedTick)
        assertEquals(26L, session.lastServerTick, "snapshots must be delayed by four ticks")
        assertEquals(4, session.pendingSnapshotCount)

        val results = session.drainPending()
        assertEquals(4, results.size)
        assertTrue(
            results.any { it.outcome == ReconcileOutcome.RECONCILED && it.replayedTicks > 0 },
            "delayed reconciliation must replay local input: $results",
        )
        assertEquals(30L, session.lastServerTick)
        val hostLocal = host.snapshot().players.first { it.playerId == LOCAL }
        assertPlayerEquals(hostLocal, assertNotNull(session.engine.localPlayerState()), 1e-4)
        assertTrue(session.reconciliationCount > 0L)
    }

    @Test
    fun `duplicate and old snapshots are ignored by the engine`() {
        val host = hostWorld()
        val session = NetPredictionSession(LOCAL)
        val initial = host.snapshot()
        session.offer(initial)
        session.applyLocalInput(thrust("1"))
        host.applyCommands(LOCAL, thrust("1")).getOrThrow()
        host.step().getOrThrow()

        val applied = session.offer(host.snapshot()).single()
        assertEquals(ReconcileOutcome.RECONCILED, applied.outcome)
        val statsBefore = session.engine.stats().toText()
        val stateBefore = assertNotNull(session.mergedSnapshot()).state

        val duplicate = session.offer(host.snapshot()).single()
        assertEquals(ReconcileOutcome.IGNORED_DUPLICATE, duplicate.outcome)
        val old = session.offer(initial).single()
        assertEquals(ReconcileOutcome.IGNORED_OLD, old.outcome)

        assertEquals(statsBefore, session.engine.stats().toText())
        assertEquals(stateBefore, assertNotNull(session.mergedSnapshot()).state)
    }

    @Test
    fun `remote players come from the newest authoritative snapshot`() {
        val host = hostWorld()
        val session = NetPredictionSession(LOCAL, delayTicks = 5)
        session.offer(host.snapshot())
        repeat(6) { tick ->
            host.applyCommands(REMOTE, remoteScript(tick)).getOrThrow()
            host.step().getOrThrow()
            session.offer(host.snapshot())
        }

        assertEquals(1L, session.lastServerTick, "only the first delayed snapshot is applied")
        val authoritativeRemote = host.snapshot().players.first { it.playerId == REMOTE }
        val mergedRemote = assertNotNull(session.mergedSnapshot())
            .players.first { it.playerId == REMOTE }
        // The merged state is canonicalised to six decimals, so compare within wire precision.
        assertEquals(authoritativeRemote.x, mergedRemote.x, 1e-5)
        assertEquals(authoritativeRemote.y, mergedRemote.y, 1e-5)
        assertTrue(authoritativeRemote.x != 0.0, "the remote player must have moved")
    }

    @Test
    fun `merged view stays sorted when the local player sorts last`() {
        val host = NetworkWorld()
        host.addPlayer("alpha").getOrThrow()
        host.addPlayer("zulu").getOrThrow()
        val session = NetPredictionSession("zulu")
        session.offer(host.snapshot())
        session.applyLocalInput(thrust("1"))

        val players = assertNotNull(session.mergedSnapshot()).players
        assertEquals(listOf("alpha", "zulu"), players.map { it.playerId })
    }

    @Test
    fun `prediction before the first snapshot is suspended`() {
        val session = NetPredictionSession(LOCAL)
        assertNull(session.applyLocalInput(thrust("1")))
        assertNull(session.mergedSnapshot())
        assertEquals(-1L, session.lastServerTick)
    }

    @Test
    fun `delay is validated against the replay window`() {
        val failure = runCatching {
            NetPredictionSession(LOCAL, delayTicks = 121)
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException, "unexpected $failure")
    }

    @Test
    fun `remote interpolation samples between snapshots and ends at authority`() {
        val host = hostWorld()
        val session = NetPredictionSession(
            LOCAL,
            remoteInterpolation = RemoteInterpolationConfig(
                interpolationDelayTicks = 0,
                maxSnapshots = 16,
            ),
        )
        val snapshots = mutableListOf(host.snapshot())
        session.offer(snapshots.last())
        repeat(4) { tick ->
            host.applyCommands(REMOTE, remoteScript(tick)).getOrThrow()
            host.step().getOrThrow()
            snapshots += host.snapshot()
            session.offer(snapshots.last())
        }
        // Local prediction has moved beyond every authoritative snapshot.
        session.applyLocalInput(thrust("1"))

        val remoteAt2 = remote(snapshots[2])
        val remoteAt3 = remote(snapshots[3])
        val midway = assertNotNull(session.mergedSnapshot(renderTick = 2.5))
        val midwayRemote = remote(midway)
        assertEquals((remoteAt2.x + remoteAt3.x) / 2.0, midwayRemote.x, 1e-5)
        assertEquals((remoteAt2.y + remoteAt3.y) / 2.0, midwayRemote.y, 1e-5)

        val authoritative = assertNotNull(session.mergedSnapshot(renderTick = 4.0))
        val authoritativeRemote = remote(authoritative)
        val expected = remote(snapshots[4])
        assertEquals(expected.x, authoritativeRemote.x, 1e-5)
        assertEquals(expected.y, authoritativeRemote.y, 1e-5)

        val local = assertNotNull(session.engine.localPlayerState())
        assertEquals(local.x, authoritative.players.first { it.playerId == LOCAL }.x, 1e-6)
        assertEquals(listOf(REMOTE), session.interpolation!!.playerIds)
    }

    @Test
    fun `merged view without interpolation still uses the newest snapshot`() {
        val host = hostWorld()
        val session = NetPredictionSession(LOCAL)
        session.offer(host.snapshot())
        repeat(3) { tick ->
            host.applyCommands(REMOTE, remoteScript(tick)).getOrThrow()
            host.step().getOrThrow()
            session.offer(host.snapshot())
        }
        session.applyLocalInput(thrust("1"))

        val newest = host.snapshot().players.first { it.playerId == REMOTE }
        val merged = assertNotNull(session.mergedSnapshot(renderTick = 0.5))
        val mergedRemote = merged.players.first { it.playerId == REMOTE }
        assertEquals(newest.x, mergedRemote.x, 1e-5)
        assertEquals(newest.y, mergedRemote.y, 1e-5)
        assertNull(session.interpolation)
        assertTrue(session.diagnosticText().contains("interpolation=off"))
    }

    @Test
    fun `interpolation diagnostics report delay buffered snapshots and sampled tick`() {
        val host = hostWorld()
        val session = NetPredictionSession(
            LOCAL,
            remoteInterpolation = RemoteInterpolationConfig(interpolationDelayTicks = 2),
        )
        session.offer(host.snapshot())
        repeat(3) {
            host.applyCommands(REMOTE, remoteScript(it)).getOrThrow()
            host.step().getOrThrow()
            session.offer(host.snapshot())
        }

        val diagnostics = session.diagnosticText()
        assertTrue(diagnostics.contains("interpolation=on"), diagnostics)
        assertTrue(diagnostics.contains("interpolationDelayTicks=2"), diagnostics)
        assertTrue(diagnostics.contains("bufferedSnapshots=4"), diagnostics)
        assertTrue(diagnostics.contains("sampledRemoteTick=1.000000"), diagnostics)
        assertTrue(diagnostics.contains("remotePlayers=1"), diagnostics)
    }

    @Test
    fun `reset drops buffered snapshots and accepts a restarted host epoch`() {
        val host = hostWorld()
        val session = NetPredictionSession(LOCAL, delayTicks = 4)
        val snapshot = host.snapshot()
        session.offer(snapshot)
        repeat(2) { tick ->
            host.applyCommands(REMOTE, remoteScript(tick)).getOrThrow()
            host.step().getOrThrow()
            session.offer(host.snapshot())
        }
        assertTrue(session.isInitialized)
        assertTrue(session.pendingSnapshotCount > 0)
        assertTrue(session.diagnosticText().contains("reconciliations="))

        session.reset()

        assertFalse(session.isInitialized)
        assertEquals(-1L, session.lastServerTick)
        assertEquals(0, session.pendingSnapshotCount)
        assertNull(session.mergedSnapshot())

        // The restarted host starts from a lower tick; without the reset this would be ignored.
        val restarted = NetworkWorld()
        restarted.addPlayer(LOCAL).getOrThrow()
        restarted.addPlayer(REMOTE).getOrThrow()
        session.offer(restarted.snapshot())
        assertTrue(session.isInitialized)
        assertEquals(0L, session.lastServerTick)
        assertEquals(0.0, session.maxObservedPositionError)
    }

    private fun hostWorld(): NetworkWorld {
        val host = NetworkWorld()
        host.addPlayer(LOCAL).getOrThrow()
        host.addPlayer(REMOTE).getOrThrow()
        return host
    }

    private fun remote(snapshot: WorldSnapshot) =
        snapshot.players.first { it.playerId == REMOTE }

    private fun assertPlayerEquals(
        expected: org.oncraft.net.mode.PlayerSnapshot,
        actual: PlayerWorldState,
        tolerance: Double,
    ) {
        assertEquals(expected.playerId, actual.playerId)
        assertEquals(expected.x, actual.x, tolerance)
        assertEquals(expected.y, actual.y, tolerance)
        assertEquals(expected.vx, actual.vx, tolerance)
        assertEquals(expected.vy, actual.vy, tolerance)
        assertEquals(expected.heading, actual.heading, tolerance)
    }

    companion object {
        private const val LOCAL = "player-1"
        private const val REMOTE = "player-2"

        private fun thrust(amount: String) =
            listOf(NetCommand("thrust", mapOf("amount" to amount)))

        private fun script(tick: Int): List<NetCommand> = listOf(
            NetCommand("thrust", mapOf("amount" to if (tick % 4 == 0) "0.5" else "1")),
            NetCommand(
                "turn",
                mapOf(
                    "amount" to when (tick % 5) {
                        0 -> "0.5"
                        1 -> "1.0"
                        2 -> "-0.5"
                        3 -> "-1.0"
                        else -> "0.0"
                    },
                ),
            ),
        )

        private fun remoteScript(tick: Int): List<NetCommand> = listOf(
            NetCommand("thrust", mapOf("amount" to "0.7")),
            NetCommand("turn", mapOf("amount" to if (tick % 2 == 0) "-0.4" else "0.4")),
        )
    }
}
