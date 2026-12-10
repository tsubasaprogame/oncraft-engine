package org.oncraft.net.prediction

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.net.mode.NetworkWorld
import org.oncraft.net.mode.NetworkWorldState
import org.oncraft.net.mode.PlayerWorldState
import org.oncraft.net.mode.WorldSnapshot
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PredictionEngineTest {

    @Test
    fun `applyLocalInput before the first snapshot fails clearly`() {
        val engine = PredictionEngine(LOCAL)
        val result = engine.applyLocalInput(listOf(thrust("1")))
        assertFailure(result)
        assertTrue((result as Result.Failure).error.message!!.contains("not present"))
        assertFalse(engine.isInitialized)
        assertFalse(engine.hasLocalPlayer)
        assertNull(engine.localPlayerState())
    }

    @Test
    fun `first reconcile initializes local and remote state`() {
        val host = hostWorld()
        host.applyCommands(REMOTE, listOf(thrust("1"))).getOrThrow()
        host.step().getOrThrow()

        val engine = PredictionEngine(LOCAL)
        val result = engine.reconcile(host.snapshot()).getOrThrow()
        assertEquals(ReconcileOutcome.INITIALIZED, result.outcome)
        assertEquals(1L, result.predictedTick)
        assertEquals(1L, engine.predictedTick)
        assertEquals(1L, engine.lastServerTick)
        assertTrue(engine.hasLocalPlayer)
        assertEquals(listOf(LOCAL, REMOTE), engine.predictedState().players.map { it.playerId })
        assertEquals(0L, engine.stats().corrections)
    }

    @Test
    fun `local prediction has exact step parity with a reference world`() {
        val reference = NetworkWorld()
        reference.addPlayer(LOCAL).getOrThrow()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(reference.snapshot()).getOrThrow()

        repeat(60) { tick ->
            val commands = script(tick)
            reference.applyCommands(LOCAL, commands).getOrThrow()
            reference.step().getOrThrow()
            val predicted = engine.applyLocalInput(commands).getOrThrow()
            assertEquals(tick.toLong(), predicted.tick)
            assertEquals(reference.tick, engine.predictedTick)
        }

        assertEquals(
            reference.snapshot().state,
            engine.predictedState().toSnapshot().getOrThrow().state,
        )
    }

    @Test
    fun `reconcile replays unacknowledged input up to the predicted tick`() {
        val host = hostWorld()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(host.snapshot()).getOrThrow()
        val snapshots = mutableListOf(host.snapshot())

        repeat(5) { tick ->
            val commands = script(tick)
            host.applyCommands(LOCAL, commands).getOrThrow()
            host.applyCommands(REMOTE, remoteScript(tick)).getOrThrow()
            host.step().getOrThrow()
            snapshots += host.snapshot()
            engine.applyLocalInput(commands).getOrThrow()
        }

        assertEquals(5L, engine.predictedTick)
        val result = engine.reconcile(snapshots[2]).getOrThrow()
        assertEquals(ReconcileOutcome.RECONCILED, result.outcome)
        assertEquals(2L, result.serverTick)
        assertEquals(5L, result.predictedTick)
        assertEquals(3, result.replayedTicks)
        assertTrue(result.errorAvailable)
        assertTrue(result.positionError < 1e-5, "error was ${result.positionError}")
        assertEquals(3, engine.historySize)
        assertEquals(1L, engine.stats().corrections)

        val hostLocal = host.snapshot().players.first { it.playerId == LOCAL }
        assertPlayerEquals(hostLocal, assertNotNull(engine.localPlayerState()), 1e-5)
    }

    @Test
    fun `duplicate snapshot is idempotent`() {
        val host = hostWorld()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(host.snapshot()).getOrThrow()
        val snapshots = mutableListOf(host.snapshot())
        repeat(4) { tick ->
            val commands = script(tick)
            host.applyCommands(LOCAL, commands).getOrThrow()
            host.step().getOrThrow()
            snapshots += host.snapshot()
            engine.applyLocalInput(commands).getOrThrow()
        }
        engine.reconcile(snapshots[1]).getOrThrow()
        val statsBefore = engine.stats().toText()
        val stateBefore = engine.predictedState().toSnapshot().getOrThrow().state

        val duplicate = engine.reconcile(snapshots[1]).getOrThrow()
        assertEquals(ReconcileOutcome.IGNORED_DUPLICATE, duplicate.outcome)
        assertEquals(0, duplicate.replayedTicks)
        assertEquals(statsBefore, engine.stats().toText())
        assertEquals(stateBefore, engine.predictedState().toSnapshot().getOrThrow().state)
    }

    @Test
    fun `older snapshot is ignored`() {
        val host = hostWorld()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(host.snapshot()).getOrThrow()
        val snapshots = mutableListOf(host.snapshot())
        repeat(4) { tick ->
            val commands = script(tick)
            host.applyCommands(LOCAL, commands).getOrThrow()
            host.step().getOrThrow()
            snapshots += host.snapshot()
            engine.applyLocalInput(commands).getOrThrow()
        }
        engine.reconcile(snapshots[2]).getOrThrow()
        val statsBefore = engine.stats().toText()
        val stateBefore = engine.predictedState().toSnapshot().getOrThrow().state

        val old = engine.reconcile(snapshots[1]).getOrThrow()
        assertEquals(ReconcileOutcome.IGNORED_OLD, old.outcome)
        assertEquals(statsBefore, engine.stats().toText())
        assertEquals(stateBefore, engine.predictedState().toSnapshot().getOrThrow().state)
    }

    @Test
    fun `snapshot ahead of prediction resynchronises without replay`() {
        val host = hostWorld()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(host.snapshot()).getOrThrow()
        repeat(2) { tick ->
            host.applyCommands(LOCAL, script(tick)).getOrThrow()
            host.step().getOrThrow()
            engine.applyLocalInput(script(tick)).getOrThrow()
        }
        repeat(4) { tick ->
            host.applyCommands(LOCAL, script(tick + 2)).getOrThrow()
            host.step().getOrThrow()
        }

        val result = engine.reconcile(host.snapshot()).getOrThrow()
        assertEquals(ReconcileOutcome.RESYNC_AHEAD, result.outcome)
        assertEquals(6L, result.predictedTick)
        assertEquals(0, result.replayedTicks)
        assertEquals(0, engine.historySize)
        assertPlayerEquals(
            host.snapshot().players.first { it.playerId == LOCAL },
            assertNotNull(engine.localPlayerState()),
            1e-5,
        )
    }

    @Test
    fun `lag above maxReplayTicks resynchronises and reports it`() {
        val host = hostWorld()
        val engine = PredictionEngine(
            LOCAL,
            PredictionConfig(historyTicks = 32, maxReplayTicks = 2),
        )
        engine.reconcile(host.snapshot()).getOrThrow()
        val snapshots = mutableListOf(host.snapshot())
        repeat(5) { tick ->
            val commands = script(tick)
            host.applyCommands(LOCAL, commands).getOrThrow()
            host.step().getOrThrow()
            snapshots += host.snapshot()
            engine.applyLocalInput(commands).getOrThrow()
        }

        val result = engine.reconcile(snapshots[2]).getOrThrow()
        assertEquals(ReconcileOutcome.RESYNC_HISTORY, result.outcome)
        assertEquals(2L, result.predictedTick)
        assertEquals(0, result.replayedTicks)
        assertEquals(0, engine.historySize)
    }

    @Test
    fun `trimmed history makes replay impossible and resyncs`() {
        val host = hostWorld()
        val engine = PredictionEngine(
            LOCAL,
            PredictionConfig(historyTicks = 2, maxReplayTicks = 2),
        )
        engine.reconcile(host.snapshot()).getOrThrow()
        val snapshots = mutableListOf(host.snapshot())
        repeat(5) { tick ->
            val commands = script(tick)
            host.applyCommands(LOCAL, commands).getOrThrow()
            host.step().getOrThrow()
            snapshots += host.snapshot()
            engine.applyLocalInput(commands).getOrThrow()
        }
        assertEquals(2, engine.historySize)

        val result = engine.reconcile(snapshots[2]).getOrThrow()
        assertEquals(ReconcileOutcome.RESYNC_HISTORY, result.outcome)
        assertEquals(0, result.replayedTicks)
    }

    @Test
    fun `remote players come from the snapshot and do not move during local prediction`() {
        val host = hostWorld()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(host.snapshot()).getOrThrow()
        repeat(3) { tick ->
            host.applyCommands(REMOTE, remoteScript(tick)).getOrThrow()
            host.step().getOrThrow()
        }
        engine.reconcile(host.snapshot()).getOrThrow()
        val remoteBefore = engine.predictedState().players.first { it.playerId == REMOTE }

        engine.applyLocalInput(listOf(thrust("1"))).getOrThrow()
        val remoteAfter = engine.predictedState().players.first { it.playerId == REMOTE }
        assertEquals(remoteBefore, remoteAfter)

        val authoritativeRemote = host.snapshot().players.first { it.playerId == REMOTE }
        assertEquals(authoritativeRemote.x, remoteBefore.x, 1e-6)
        assertEquals(authoritativeRemote.y, remoteBefore.y, 1e-6)
    }

    @Test
    fun `missing local player suspends prediction and recovers later`() {
        val host = NetworkWorld()
        host.addPlayer(REMOTE).getOrThrow()
        host.step().getOrThrow()
        val engine = PredictionEngine(LOCAL)

        val missing = engine.reconcile(host.snapshot()).getOrThrow()
        assertEquals(ReconcileOutcome.INITIALIZED, missing.outcome)
        assertFalse(engine.hasLocalPlayer)
        assertFailure(engine.applyLocalInput(listOf(thrust("1"))))
        assertEquals(listOf(REMOTE), engine.predictedState().players.map { it.playerId })

        host.addPlayer(LOCAL).getOrThrow()
        host.step().getOrThrow()
        val recovered = engine.reconcile(host.snapshot()).getOrThrow()
        assertEquals(ReconcileOutcome.RESYNC_AHEAD, recovered.outcome)
        assertTrue(engine.hasLocalPlayer)
        engine.applyLocalInput(listOf(thrust("1"))).getOrThrow()
    }

    @Test
    fun `position and wrapped heading errors are measured at the server tick`() {
        val initial = NetworkWorldState(
            tick = 0L,
            players = listOf(player(LOCAL, heading = 3.1)),
        ).toSnapshot().getOrThrow()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(initial).getOrThrow()
        repeat(5) { engine.applyLocalInput(listOf(thrust("1"))).getOrThrow() }
        val predicted = assertNotNull(engine.localPlayerState())

        val authoritative = NetworkWorldState(
            tick = 5L,
            players = listOf(
                predicted.copy(
                    x = predicted.x + 3.0,
                    y = predicted.y + 4.0,
                    heading = -3.1,
                    thrust = 0.0,
                    turn = 0.0,
                    brake = 0.0,
                ),
            ),
        ).toSnapshot().getOrThrow()

        val result = engine.reconcile(authoritative).getOrThrow()
        assertTrue(result.errorAvailable)
        assertEquals(5.0, result.positionError, 1e-6)
        val expectedHeading = abs(NetworkWorld.normalizeAngle(3.1 - (-3.1)))
        assertEquals(expectedHeading, result.headingError, 1e-6)
        assertTrue(result.headingError < Math.PI / 2.0)
        assertEquals(result.positionError, engine.stats().positionError)
        assertEquals(result.headingError, engine.stats().headingError)
    }

    @Test
    fun `invalid snapshots fail without changing prediction`() {
        val host = hostWorld()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(host.snapshot()).getOrThrow()
        engine.applyLocalInput(listOf(thrust("1"))).getOrThrow()
        val stateBefore = engine.predictedState().toSnapshot().getOrThrow().state
        val statsBefore = engine.stats().toText()

        val malformed = WorldSnapshot(
            tick = 1L,
            players = emptyList(),
            checksum = "checksum",
            state = "{",
        )
        assertFailure(engine.reconcile(malformed))

        val good = engine.predictedState().toSnapshot().getOrThrow()
        assertFailure(engine.reconcile(good.copy(tick = good.tick + 1)))

        val duplicateState = """
            {"tick":1,"players":[
              {"id":"$LOCAL","x":0,"y":0,"vx":0,"vy":0,"heading":0},
              {"id":"$LOCAL","x":1,"y":0,"vx":0,"vy":0,"heading":0}
            ]}
        """.trimIndent()
        assertFailure(
            engine.reconcile(
                WorldSnapshot(
                    tick = 1L,
                    players = emptyList(),
                    checksum = "checksum",
                    state = duplicateState,
                ),
            ),
        )

        assertEquals(stateBefore, engine.predictedState().toSnapshot().getOrThrow().state)
        assertEquals(statsBefore, engine.stats().toText())
    }

    @Test
    fun `correction smoothing produces a decaying visual-only offset`() {
        val initial = NetworkWorldState(
            tick = 0L,
            players = listOf(player(LOCAL)),
        ).toSnapshot().getOrThrow()
        val engine = PredictionEngine(
            LOCAL,
            PredictionConfig(correctionSmoothing = 0.5),
        )
        engine.reconcile(initial).getOrThrow()
        engine.applyLocalInput(listOf(thrust("1"))).getOrThrow()
        val predicted = assertNotNull(engine.localPlayerState())

        val authoritative = NetworkWorldState(
            tick = 1L,
            players = listOf(predicted.copy(x = predicted.x + 2.0, thrust = 0.0)),
        ).toSnapshot().getOrThrow()
        engine.reconcile(authoritative).getOrThrow()

        val afterReconcile = assertNotNull(engine.visualPose())
        val simulated = assertNotNull(engine.localPlayerState())
        assertEquals(predicted.x, afterReconcile.x, 1e-5)
        assertEquals(-2.0, afterReconcile.x - simulated.x, 1e-5)

        engine.applyLocalInput(emptyList()).getOrThrow()
        val afterOneStep = assertNotNull(engine.visualPose())
        val simulatedAfterOne = assertNotNull(engine.localPlayerState())
        assertEquals(-1.0, afterOneStep.x - simulatedAfterOne.x, 1e-5)

        engine.applyLocalInput(emptyList()).getOrThrow()
        val afterTwoSteps = assertNotNull(engine.visualPose())
        val simulatedAfterTwo = assertNotNull(engine.localPlayerState())
        assertEquals(-0.5, afterTwoSteps.x - simulatedAfterTwo.x, 1e-5)
    }

    @Test
    fun `smoothing zero snaps the visual pose immediately`() {
        val initial = NetworkWorldState(0L, listOf(player(LOCAL))).toSnapshot().getOrThrow()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(initial).getOrThrow()
        engine.applyLocalInput(listOf(thrust("1"))).getOrThrow()
        val predicted = assertNotNull(engine.localPlayerState())
        val authoritative = NetworkWorldState(
            1L,
            listOf(predicted.copy(x = predicted.x + 1.0, thrust = 0.0)),
        ).toSnapshot().getOrThrow()
        engine.reconcile(authoritative).getOrThrow()

        val simulated = assertNotNull(engine.localPlayerState())
        val visual = assertNotNull(engine.visualPose())
        assertEquals(simulated.x, visual.x)
        assertEquals(simulated.y, visual.y)
        assertEquals(simulated.heading, visual.heading)
    }

    @Test
    fun `identical scripts produce identical stats and predicted bytes`() {
        val first = runDeterministicScript()
        val second = runDeterministicScript()
        assertEquals(first.first, second.first)
        assertEquals(first.second, second.second)
    }

    @Test
    fun `invalid local input leaves state and history untouched`() {
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(NetworkWorldState(0L, listOf(player(LOCAL))).toSnapshot().getOrThrow())
            .getOrThrow()
        val stateBefore = engine.predictedState().toSnapshot().getOrThrow().state
        assertFailure(engine.applyLocalInput(listOf(NetCommand("teleport", mapOf("amount" to "1")))))
        assertFailure(engine.applyLocalInput(listOf(thrust("NaN"))))
        assertEquals(stateBefore, engine.predictedState().toSnapshot().getOrThrow().state)
        assertEquals(0, engine.historySize)
    }

    @Test
    fun `reset clears every epoch so a restarted host can initialise again`() {
        val host = hostWorld()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(host.snapshot()).getOrThrow()
        repeat(3) { tick ->
            host.applyCommands(LOCAL, script(tick)).getOrThrow()
            host.step().getOrThrow()
            engine.applyLocalInput(script(tick)).getOrThrow()
            engine.reconcile(host.snapshot()).getOrThrow()
        }
        assertTrue(engine.isInitialized)
        assertTrue(engine.stats().corrections > 0L)

        engine.reset()

        assertFalse(engine.isInitialized)
        assertFalse(engine.hasLocalPlayer)
        assertNull(engine.localPlayerState())
        assertEquals(-1L, engine.lastServerTick)
        assertEquals(0L, engine.predictedTick)
        assertEquals(0, engine.historySize)
        assertEquals(ReconcileOutcome.NONE, engine.stats().lastOutcome)
        assertEquals(0L, engine.stats().corrections)

        // A restarted host counts ticks from zero again; the old epoch must not block it.
        val restarted = NetworkWorld()
        restarted.addPlayer(LOCAL).getOrThrow()
        val initialized = engine.reconcile(restarted.snapshot()).getOrThrow()
        assertEquals(ReconcileOutcome.INITIALIZED, initialized.outcome)
        assertEquals(0L, initialized.serverTick)
        assertTrue(engine.hasLocalPlayer)
    }

    private fun runDeterministicScript(): Pair<String, String> {
        val host = hostWorld()
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(host.snapshot()).getOrThrow()
        val snapshots = mutableListOf<WorldSnapshot>()
        repeat(40) { tick ->
            val commands = script(tick)
            host.applyCommands(LOCAL, commands).getOrThrow()
            host.applyCommands(REMOTE, remoteScript(tick)).getOrThrow()
            host.step().getOrThrow()
            if (tick % 5 == 0) snapshots += host.snapshot()
            engine.applyLocalInput(commands).getOrThrow()
            snapshots.firstOrNull { it.tick == tick.toLong() - 2 }?.let {
                engine.reconcile(it).getOrThrow()
            }
        }
        return engine.stats().toText() to
            engine.predictedState().toSnapshot().getOrThrow().state
    }

    private fun hostWorld(): NetworkWorld {
        val host = NetworkWorld()
        host.addPlayer(LOCAL).getOrThrow()
        host.addPlayer(REMOTE).getOrThrow()
        return host
    }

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

    private fun assertFailure(result: Result<*>) {
        assertIs<Result.Failure>(result)
    }

    private fun player(
        id: String,
        x: Double = 0.0,
        y: Double = 0.0,
        vx: Double = 0.0,
        vy: Double = 0.0,
        heading: Double = 0.0,
        thrust: Double = 0.0,
        turn: Double = 0.0,
        brake: Double = 0.0,
    ) = PlayerWorldState(id, x, y, vx, vy, heading, thrust, turn, brake)

    companion object {
        private const val LOCAL = "player-1"
        private const val REMOTE = "player-2"

        private fun thrust(amount: String) = NetCommand("thrust", mapOf("amount" to amount))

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
