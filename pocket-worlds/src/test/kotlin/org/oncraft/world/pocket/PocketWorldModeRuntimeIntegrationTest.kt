package org.oncraft.world.pocket

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.runtime.mode.ModeHost
import org.oncraft.runtime.mode.RuntimeModeConfig
import org.oncraft.runtime.mode.RuntimeModeId
import org.oncraft.world.db.WorldDatabase

/**
 * Integration proof: pocket-world persistence + mode-runtime non-ECS lifecycle.
 *
 * No ECS world is created. Caller owns plain state and maps PocketWorldId -> RuntimeModeId.
 */
class PocketWorldModeRuntimeIntegrationTest {

    private data class CounterState(val tick: Long, val value: Int)

    private class CounterCodec(private val label: String) : PocketSnapshotCodec<CounterState> {
        override val format: String = "oncraft.counter.$label.v1"
        override fun encode(value: CounterState): String = "tick=${value.tick};value=${value.value}"
        override fun decode(payload: String): CounterState {
            val parts = payload.split(';')
            require(parts.size == 2)
            return CounterState(
                tick = parts[0].removePrefix("tick=").toLong(),
                value = parts[1].removePrefix("value=").toInt(),
            )
        }
    }

    private class Scenario(
        val host: ModeHost,
        val alphaRepo: TypedPocketWorldRepository<CounterState>,
        val betaRepo: TypedPocketWorldRepository<CounterState>,
    ) {
        val alphaTicks = mutableListOf<Long>()
        val betaTicks = mutableListOf<Long>()
        var alpha = CounterState(0L, 0)
        var beta = CounterState(0L, 100)
    }

    private fun openScenario(
        db: WorldDatabase,
        alphaCodec: CounterCodec,
        betaCodec: CounterCodec,
        alpha: CounterState,
        beta: CounterState,
    ): Scenario {
        val alphaId = PocketWorldId("alpha")
        val betaId = PocketWorldId("beta")
        val alphaRepo = TypedPocketWorldRepository(db, alphaCodec)
        val betaRepo = TypedPocketWorldRepository(db, betaCodec)
        if (alphaRepo.world(alphaId) == null) {
            alphaRepo.createWithSnapshot(PocketWorldMeta(alphaId, "Alpha", 1L, 0L), 0L, alpha)
        }
        if (betaRepo.world(betaId) == null) {
            betaRepo.createWithSnapshot(PocketWorldMeta(betaId, "Beta", 2L, 0L), 0L, beta)
        }
        val host = ModeHost(InMemoryEventBus())
        val alphaRuntime = host.register(
            RuntimeModeConfig(id = RuntimeModeId("pocket:alpha"), ecsEnabled = false, tickEveryTicks = 2, backgroundTickEveryTicks = 3),
            activate = true,
        )
        val betaRuntime = host.register(
            RuntimeModeConfig(id = RuntimeModeId("pocket:beta"), ecsEnabled = false, tickEveryTicks = 2, backgroundTickEveryTicks = 3),
        )
        val scenario = Scenario(host, alphaRepo, betaRepo)
        scenario.alpha = alpha
        scenario.beta = beta
        alphaRuntime.onTick { tick -> scenario.alpha = CounterState(tick = tick, value = scenario.alpha.value + 1); scenario.alphaTicks += tick }
        betaRuntime.onTick { tick -> scenario.beta = CounterState(tick = tick, value = scenario.beta.value + 10); scenario.betaTicks += tick }
        return scenario
    }

    @Test
    fun `two plain pocket worlds tick checkpoint reopen and resume without ecs`() {
        val alphaId = PocketWorldId("alpha")
        val betaId = PocketWorldId("beta")
        val alphaCodec = CounterCodec("alpha")
        val betaCodec = CounterCodec("beta")
        val checkpointTick = 9L
        // Strictly > checkpoint. Chosen where both modes are due in the uninterrupted schedule
        // after resume (alpha cadence reset by resume; beta due at 12). ModeHost cadence is not persisted.
        val continuationTicks = listOf(12L)

        // Reference run: uninterrupted process, same host/tick sequence/policy.
        val ref: Scenario
        WorldDatabase.openInMemory().use { db ->
            ref = openScenario(db, alphaCodec, betaCodec, CounterState(0L, 0), CounterState(0L, 100))
            for (tick in listOf(0L, 1L, 2L, 3L, 4L)) ref.host.step(tick)
            ref.host.suspend(RuntimeModeId("pocket:alpha"))
            for (tick in listOf(6L, 8L, 9L)) ref.host.step(tick)
            ref.host.resume(RuntimeModeId("pocket:alpha")) // explicit reset policy
            for (tick in continuationTicks) ref.host.step(tick)
            ref.host.close()
        }

        // Persisted run: checkpoint/close/reopen/resume at same caller ticks.
        val path = TestDirs.databasePath("mode-lifecycle")
        val alphaChecksumBeforeClose: PocketWorldChecksums
        val alphaChecksumAfterBetaSave: PocketWorldChecksums
        WorldDatabase.open(path).use { db ->
            val run = openScenario(db, alphaCodec, betaCodec, CounterState(0L, 0), CounterState(0L, 100))
            val alphaRuntime = run.host.mode(RuntimeModeId("pocket:alpha"))!!
            val betaRuntime = run.host.mode(RuntimeModeId("pocket:beta"))!!
            assertNull(alphaRuntime.world); assertNull(alphaRuntime.schedule); assertNull(alphaRuntime.runner)
            assertNull(betaRuntime.world); assertNull(betaRuntime.schedule); assertNull(betaRuntime.runner)

            for (tick in listOf(0L, 1L, 2L, 3L, 4L)) run.host.step(tick)
            assertEquals(CounterState(4L, 3), run.alpha)
            assertEquals(CounterState(3L, 120), run.beta)

            run.host.suspend(RuntimeModeId("pocket:alpha"))
            for (tick in listOf(6L, 8L, 9L)) run.host.step(tick)
            assertEquals(CounterState(4L, 3), run.alpha) // unchanged while suspended
            assertEquals(CounterState(9L, 140), run.beta)

            run.alphaRepo.saveSnapshot(alphaId, run.alpha.tick, run.alpha)
            run.betaRepo.saveSnapshot(betaId, run.beta.tick, run.beta)
            assertEquals(checkpointTick, run.betaRepo.latestSnapshot(betaId)!!.tick)
            alphaChecksumBeforeClose = run.alphaRepo.checksums(alphaId)
            run.betaRepo.saveSnapshot(betaId, run.beta.tick, run.beta) // no-op-ish save; alpha checksum must stay stable
            alphaChecksumAfterBetaSave = run.alphaRepo.checksums(alphaId)
            assertEquals(alphaChecksumBeforeClose, alphaChecksumAfterBetaSave)

            run.host.remove(RuntimeModeId("pocket:alpha"))
            run.host.close()
        }

        WorldDatabase.open(path).use { db ->
            val alphaRepo = TypedPocketWorldRepository(db, alphaCodec)
            val betaRepo = TypedPocketWorldRepository(db, betaCodec)

            val restoredAlpha = alphaRepo.loadSnapshot(alphaId, 4L)
            val restoredBeta = betaRepo.loadSnapshot(betaId, checkpointTick)
            assertEquals(CounterState(4L, 3), restoredAlpha)
            assertEquals(CounterState(9L, 140), restoredBeta)
            assertEquals("oncraft.counter.alpha.v1", alphaRepo.latestSnapshot(alphaId)?.format)
            assertEquals("oncraft.counter.beta.v1", betaRepo.latestSnapshot(betaId)?.format)
            assertEquals(alphaChecksumBeforeClose, alphaRepo.checksums(alphaId))

            val resumed = openScenario(db, alphaCodec, betaCodec, restoredAlpha, restoredBeta)
            resumed.alphaTicks.clear(); resumed.betaTicks.clear()
            resumed.host.resume(RuntimeModeId("pocket:alpha")) // explicit reset policy on fresh host
            for (tick in continuationTicks) resumed.host.step(tick)

            // No tick <= checkpoint after restore, no duplicates.
            assertTrue(resumed.alphaTicks.all { it > checkpointTick })
            assertTrue(resumed.betaTicks.all { it > checkpointTick })
            assertEquals(resumed.alphaTicks.toSet().size, resumed.alphaTicks.size)
            assertEquals(resumed.betaTicks.toSet().size, resumed.betaTicks.size)

            // Same continuation as uninterrupted reference run.
            assertEquals(ref.alphaTicks.filter { it > checkpointTick }, resumed.alphaTicks)
            assertEquals(ref.betaTicks.filter { it > checkpointTick }, resumed.betaTicks)
            assertEquals(ref.alpha, resumed.alpha)
            assertEquals(ref.beta, resumed.beta)

            resumed.alphaRepo.saveSnapshot(alphaId, resumed.alpha.tick, resumed.alpha)
            resumed.betaRepo.saveSnapshot(betaId, resumed.beta.tick, resumed.beta)
            assertEquals(CounterState(4L, 3), resumed.alphaRepo.loadSnapshot(alphaId, 4L))
            assertEquals(CounterState(9L, 140), resumed.betaRepo.loadSnapshot(betaId, 9L))
            assertEquals(ref.alpha, resumed.alphaRepo.loadSnapshot(alphaId, resumed.alpha.tick))
            assertEquals(ref.beta, resumed.betaRepo.loadSnapshot(betaId, resumed.beta.tick))
            resumed.host.close()
        }

        // Uninterrupted reference exact ticks (sanity).
        assertEquals(listOf(0L, 2L, 4L, 12L), ref.alphaTicks)
        assertEquals(listOf(0L, 3L, 6L, 9L, 12L), ref.betaTicks)
    }
}
