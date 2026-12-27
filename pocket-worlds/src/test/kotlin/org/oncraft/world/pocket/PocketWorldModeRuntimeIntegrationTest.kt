package org.oncraft.world.pocket

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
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

    @Test
    fun `two plain pocket worlds tick checkpoint reopen and resume without ecs`() {
        val path = TestDirs.databasePath("mode-lifecycle")
        val alphaId = PocketWorldId("alpha")
        val betaId = PocketWorldId("beta")
        val alphaMode = RuntimeModeId("pocket:alpha")
        val betaMode = RuntimeModeId("pocket:beta")
        val alphaCodec = CounterCodec("alpha")
        val betaCodec = CounterCodec("beta")

        var alpha = CounterState(tick = 0L, value = 0)
        var beta = CounterState(tick = 0L, value = 100)

        val alphaChecksumBeforeClose: PocketWorldChecksums
        val betaChecksumBeforeClose: PocketWorldChecksums
        val alphaRefTick4: PocketWorldSnapshotRef
        val betaRefTick9: PocketWorldSnapshotRef

        WorldDatabase.open(path).use { db ->
            val alphaRepo = TypedPocketWorldRepository(db, alphaCodec)
            val betaRepo = TypedPocketWorldRepository(db, betaCodec)
            alphaRepo.createWithSnapshot(PocketWorldMeta(alphaId, "Alpha", 1L, 0L), 0L, alpha)
            betaRepo.createWithSnapshot(PocketWorldMeta(betaId, "Beta", 2L, 0L), 0L, beta)

            val host = ModeHost(InMemoryEventBus())
            val alphaRuntime = host.register(
                RuntimeModeConfig(id = alphaMode, ecsEnabled = false, tickEveryTicks = 2, backgroundTickEveryTicks = 3),
                activate = true,
            )
            val betaRuntime = host.register(
                RuntimeModeConfig(id = betaMode, ecsEnabled = false, tickEveryTicks = 2, backgroundTickEveryTicks = 3),
            )
            alphaRuntime.onTick { tick -> alpha = CounterState(tick = tick, value = alpha.value + 1) }
            betaRuntime.onTick { tick -> beta = CounterState(tick = tick, value = beta.value + 10) }

            assertNull(alphaRuntime.world); assertNull(alphaRuntime.schedule); assertNull(alphaRuntime.runner)
            assertNull(betaRuntime.world); assertNull(betaRuntime.schedule); assertNull(betaRuntime.runner)

            host.step(0) // alpha active due, beta background due
            host.step(1) // none due
            host.step(2) // alpha due
            host.step(3) // beta due
            host.step(4) // alpha due

            assertEquals(CounterState(4L, 3), alpha)
            assertEquals(CounterState(3L, 120), beta)

            host.suspend(alphaMode)
            host.step(6) // alpha suspended: no mutation; beta due
            host.step(8) // beta not due
            host.step(9) // beta due

            assertEquals(CounterState(4L, 3), alpha) // unchanged while suspended
            assertEquals(CounterState(9L, 140), beta)

            alphaRefTick4 = alphaRepo.saveSnapshot(alphaId, alpha.tick, alpha)
            betaRefTick9 = betaRepo.saveSnapshot(betaId, beta.tick, beta)
            assertEquals(4L, alphaRefTick4.tick)
            assertEquals("oncraft.counter.alpha.v1", alphaRefTick4.format)
            assertEquals(9L, betaRefTick9.tick)
            assertEquals("oncraft.counter.beta.v1", betaRefTick9.format)
            alphaChecksumBeforeClose = alphaRepo.checksums(alphaId)
            betaChecksumBeforeClose = betaRepo.checksums(betaId)

            host.remove(alphaMode)
            host.close()
        }

        WorldDatabase.open(path).use { db ->
            val alphaRepo = TypedPocketWorldRepository(db, alphaCodec)
            val betaRepo = TypedPocketWorldRepository(db, betaCodec)

            val restoredAlpha = alphaRepo.loadSnapshot(alphaId, 4L)
            val restoredBeta = betaRepo.loadSnapshot(betaId, 9L)
            assertEquals(CounterState(4L, 3), restoredAlpha)
            assertEquals(CounterState(9L, 140), restoredBeta)
            assertEquals(alphaChecksumBeforeClose, alphaRepo.checksums(alphaId))
            assertEquals(betaChecksumBeforeClose, betaRepo.checksums(betaId))
            assertEquals("oncraft.counter.alpha.v1", alphaRepo.latestSnapshot(alphaId)?.format)
            assertEquals("oncraft.counter.beta.v1", betaRepo.latestSnapshot(betaId)?.format)

            var resumedAlpha = restoredAlpha
            var resumedBeta = restoredBeta
            val host = ModeHost(InMemoryEventBus())
            val alphaRuntime = host.register(
                RuntimeModeConfig(id = alphaMode, ecsEnabled = false, tickEveryTicks = 2, backgroundTickEveryTicks = 3),
                activate = true,
            )
            val betaRuntime = host.register(
                RuntimeModeConfig(id = betaMode, ecsEnabled = false, tickEveryTicks = 2, backgroundTickEveryTicks = 3),
            )
            alphaRuntime.onTick { tick -> resumedAlpha = CounterState(tick, resumedAlpha.value + 1) }
            betaRuntime.onTick { tick -> resumedBeta = CounterState(tick, resumedBeta.value + 10) }

            // Resume from checkpoints: alpha last due 4, beta last due 9.
            host.step(6)  // alpha due immediately (cadence reset); beta 6-9 < 3 => no
            host.step(8)  // alpha due (8-6>=2); beta 8-9 < 0? no
            host.step(9)  // alpha 9-8<2 no; beta 9-9 < 3? no (cadence reset means first due at step 9) => due
            host.step(10) // alpha 10-8>=2 due; beta 10-9<3 no
            host.step(12) // alpha 12-10>=2 due; beta 12-9>=3 due

            assertEquals(CounterState(12L, 7), resumedAlpha)
            assertEquals(CounterState(12L, 170), resumedBeta)

            // Isolation: saving beta must not alter alpha snapshot/checksum.
            alphaRepo.saveSnapshot(alphaId, resumedAlpha.tick, resumedAlpha)
            betaRepo.saveSnapshot(betaId, resumedBeta.tick, resumedBeta)
            assertEquals(CounterState(12L, 7), alphaRepo.loadSnapshot(alphaId, 12L))
            assertEquals(CounterState(12L, 170), betaRepo.loadSnapshot(betaId, 12L))
            assertEquals(CounterState(4L, 3), alphaRepo.loadSnapshot(alphaId, 4L))
            assertEquals(CounterState(9L, 140), betaRepo.loadSnapshot(betaId, 9L))
        }
    }
}
