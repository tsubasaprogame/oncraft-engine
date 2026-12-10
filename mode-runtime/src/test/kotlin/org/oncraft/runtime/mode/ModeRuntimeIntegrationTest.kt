package org.oncraft.runtime.mode

import org.oncraft.event.engine.InMemoryEventBus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/**
 * Proves the three scopes together: a background pocket-world ECS ticks at a
 * reduced cadence, the active shooter publishes render snapshots, and neither
 * mode sees the other's event subscribers.
 */
class ModeRuntimeIntegrationTest {

    private val shooterId = RuntimeModeId("SHOOTER")
    private val pocketId = RuntimeModeId("POCKET_WORLD")

    @Test
    fun `pocket world simulates headless while shooter renders and publishes scoped events`() {
        val globalBus = InMemoryEventBus()
        val host = ModeHost(globalBus)

        val shooter = host.register(
            RuntimeModeConfig(
                id = shooterId,
                tickEveryTicks = 1,
                backgroundTickEveryTicks = 4,
                renderPolicy = RenderPolicy.FULL,
            ),
            activate = true,
        ) { mode ->
            mode.installCounter("shooter.counter")
        }
        val pocket = host.register(
            RuntimeModeConfig(
                id = pocketId,
                tickEveryTicks = 1,
                backgroundTickEveryTicks = 3,
                renderPolicy = RenderPolicy.HEADLESS,
            ),
        ) { mode ->
            mode.installCounter("pocket.counter")
        }

        val shooterEntity = shooter.world!!.entities().single()
        val pocketEntity = pocket.world!!.entities().single()
        assertNotSame(shooter.world, pocket.world)

        var shooterEvents = 0
        var pocketEvents = 0
        var globalEvents = 0
        shooter.subscribe(TEST_EVENT_TYPE) { shooterEvents++ }
        pocket.subscribe(TEST_EVENT_TYPE) { pocketEvents++ }
        globalBus.subscribe(TEST_EVENT_TYPE) { globalEvents++ }

        shooter.addSystem("shooter.events") { frame ->
            shooter.publish(worldEvent("shot-${frame.tick}", frame.tick))
        }

        val reports = (0L..4L).map { tick -> host.step(tick) }

        assertEquals(5, shooter.counter(shooterEntity))
        assertEquals(2, pocket.counter(pocketEntity))
        assertEquals(5, shooterEvents)
        assertEquals(0, pocketEvents)
        assertEquals(5, globalEvents)

        for (report in reports) {
            assertEquals(true, report.renderAllowed, "tick ${report.tick}")
            assertEquals(true, report.result(shooterId)!!.renderAllowed)
            assertEquals(false, report.result(pocketId)!!.renderAllowed)
            assertEquals(false, host.canPublish(pocketId, report.tick))
            assertEquals(1, report.eventCounts[shooterId])
            assertEquals(null, report.eventCounts[pocketId])
            assertEquals(1, report.result(shooterId)!!.eventsPublished)
            assertEquals(ModeRole.BACKGROUND, report.result(pocketId)!!.role)
        }
        assertEquals(listOf(shooterId), host.renderPlan().publications)

        val tickThree = reports.first { it.tick == 3L }
        assertEquals(2, tickThree.ticksRun)
        assertTrue(tickThree.result(pocketId)!!.ecsTicked)
        assertTrue(tickThree.result(shooterId)!!.ecsTicked)
        assertEquals(1, reports.first { it.tick == 4L }.ticksRun)

        val shooterStats = host.stats().modes.first { it.mode == shooterId }
        val pocketStats = host.stats().modes.first { it.mode == pocketId }
        assertEquals(5, shooterStats.steps)
        assertEquals(2, pocketStats.steps)
        assertEquals(1, pocketStats.ecs!!.aliveEntities)
    }
}
