package org.oncraft.runtime.mode

import org.oncraft.event.engine.InMemoryEventBus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ModeHostTest {

    private val shooterId = RuntimeModeId("SHOOTER")
    private val pocketId = RuntimeModeId("POCKET_WORLD")

    private fun shooterConfig(
        renderPolicy: RenderPolicy = RenderPolicy.FULL,
        tickEveryTicks: Int = 1,
        renderEveryTicks: Int = RuntimeModeConfig.DEFAULT_THROTTLED_RENDER_EVERY,
    ) = RuntimeModeConfig(
        id = shooterId,
        tickEveryTicks = tickEveryTicks,
        backgroundTickEveryTicks = 10,
        renderPolicy = renderPolicy,
        renderEveryTicks = renderEveryTicks,
    )

    private fun pocketConfig(
        backgroundTickEveryTicks: Int? = 3,
        renderPolicy: RenderPolicy = RenderPolicy.HEADLESS,
    ) = RuntimeModeConfig(
        id = pocketId,
        tickEveryTicks = 1,
        backgroundTickEveryTicks = backgroundTickEveryTicks,
        renderPolicy = renderPolicy,
    )

    @Test
    fun `active shooter runs full ecs and renders while background pocket world ticks at reduced cadence`() {
        val host = ModeHost(InMemoryEventBus())
        val shooter = host.register(shooterConfig(), activate = true) { it.installCounter() }
        val pocket = host.register(pocketConfig()) { it.installCounter() }
        val shooterEntity = shooter.world!!.entities().single()
        val pocketEntity = pocket.world!!.entities().single()

        assertNotSame(shooter.world, pocket.world)
        assertEquals(ModeRole.ACTIVE, shooter.role)
        assertEquals(ModeRole.BACKGROUND, pocket.role)

        val first = host.step(0)
        assertEquals(2, first.ticksRun)
        assertEquals(shooterId, first.activeMode)
        assertEquals(true, first.renderAllowed)
        assertEquals(listOf(pocketId, shooterId), first.results.map { it.mode })
        assertEquals(true, first.result(pocketId)!!.ticked)
        assertEquals(false, first.result(pocketId)!!.renderAllowed)
        assertEquals(true, first.result(shooterId)!!.ticked)
        assertEquals(true, first.result(shooterId)!!.renderAllowed)
        assertEquals(1, shooter.counter(shooterEntity))
        assertEquals(1, pocket.counter(pocketEntity))

        val report = (1..5).fold(first) { _, tick -> host.step(tick.toLong()) }

        assertEquals(1, report.ticksRun)
        assertEquals(true, report.renderAllowed)
        assertEquals(false, report.result(pocketId)!!.ticked)
        assertEquals(true, report.result(shooterId)!!.ticked)
        assertEquals(6, shooter.counter(shooterEntity))
        assertEquals(2, pocket.counter(pocketEntity))

        assertEquals(true, host.canPublish(shooterId))
        assertEquals(false, host.canPublish(pocketId))
        assertEquals(
            RenderPlan(5, shooterId, RenderPolicy.FULL, listOf(shooterId)),
            host.renderPlan(),
        )
        assertTrue(host.renderPlan().publishAllowed)
    }

    @Test
    fun `activating another mode keeps ECS state and resets cadence without recreating worlds`() {
        val host = ModeHost(InMemoryEventBus())
        val shooter = host.register(shooterConfig(), activate = true) { it.installCounter() }
        val pocket = host.register(pocketConfig()) { it.installCounter() }
        val shooterEntity = shooter.world!!.entities().single()
        val pocketEntity = pocket.world!!.entities().single()
        val shooterWorld = shooter.world

        host.step(0)
        host.step(1)
        val shooterBefore = shooter.counter(shooterEntity)
        val pocketBefore = pocket.counter(pocketEntity)

        host.activate(pocketId)

        assertSame(shooterWorld, shooter.world)
        assertEquals(shooterBefore, shooter.counter(shooterEntity))
        assertEquals(pocketBefore, pocket.counter(pocketEntity))
        assertEquals(ModeRole.BACKGROUND, shooter.role)
        assertEquals(ModeRole.ACTIVE, pocket.role)
        assertEquals(pocketId, host.active)

        host.step(2)
        assertEquals(shooterBefore, shooter.counter(shooterEntity))
        assertEquals(pocketBefore + 1, pocket.counter(pocketEntity))
        assertEquals(false, host.canPublish(shooterId))
        assertEquals(false, host.canPublish(pocketId))
    }

    @Test
    fun `suspending and resuming the active mode restores the active slot`() {
        val host = ModeHost(InMemoryEventBus())
        val shooter = host.register(shooterConfig(), activate = true) { it.installCounter() }
        val pocket = host.register(pocketConfig()) { it.installCounter() }
        val shooterEntity = shooter.world!!.entities().single()
        val pocketEntity = pocket.world!!.entities().single()

        host.step(0)
        assertEquals(true, host.isSuspended(pocketId).not())
        assertEquals(1, shooter.counter(shooterEntity))

        host.suspend(shooterId)
        assertNull(host.active)
        assertTrue(host.isSuspended(shooterId))
        assertEquals(false, host.canPublish(shooterId))
        assertEquals(false, host.step(1).renderAllowed)
        assertFalse(host.step(2).result(shooterId)!!.ticked)

        host.resume(shooterId)
        assertEquals(shooterId, host.active)
        assertEquals(ModeRole.ACTIVE, shooter.role)
        assertEquals(false, host.isSuspended(shooterId))

        val resumed = host.step(3)
        assertEquals(true, resumed.result(shooterId)!!.ticked)
        assertEquals(true, resumed.renderAllowed)
        assertEquals(2, shooter.counter(shooterEntity))
        assertEquals(2, pocket.counter(pocketEntity))
    }

    @Test
    fun `suspended background mode does not tick until resumed`() {
        val host = ModeHost(InMemoryEventBus())
        host.register(shooterConfig(), activate = true) { it.installCounter() }
        val pocket = host.register(pocketConfig()) { it.installCounter() }
        val pocketEntity = pocket.world!!.entities().single()

        host.step(0)
        host.suspend(pocketId)
        assertEquals(ModeRole.SUSPENDED, pocket.role)

        host.step(1)
        host.step(2)
        host.step(3)
        assertEquals(1, pocket.counter(pocketEntity))

        host.resume(pocketId)
        assertEquals(ModeRole.BACKGROUND, pocket.role)
        host.step(4)
        assertEquals(2, pocket.counter(pocketEntity))
    }

    @Test
    fun `throttled active mode renders only on its configured cadence`() {
        val host = ModeHost(InMemoryEventBus())
        host.register(
            shooterConfig(renderPolicy = RenderPolicy.THROTTLED, renderEveryTicks = 2),
            activate = true,
        ) {
            it.installCounter()
        }
        host.register(pocketConfig(backgroundTickEveryTicks = null))

        val expected = mapOf(0L to true, 1L to false, 2L to true, 3L to false)
        for ((tick, allowed) in expected) {
            val report = host.step(tick)
            assertEquals(allowed, report.renderAllowed, "report tick $tick")
            assertEquals(allowed, host.canPublish(shooterId, tick), "canPublish tick $tick")
            assertEquals(allowed, host.renderPlan(tick).publishAllowed, "plan tick $tick")
            assertEquals(1, report.ticksRun)
            assertEquals(true, report.result(shooterId)!!.ticked)
        }
    }

    @Test
    fun `headless and paused active modes never render and paused never ticks`() {
        val headlessHost = ModeHost(InMemoryEventBus())
        val headless = headlessHost.register(
            shooterConfig(renderPolicy = RenderPolicy.HEADLESS),
            activate = true,
        ) { it.installCounter() }
        val headlessEntity = headless.world!!.entities().single()

        val headlessReport = headlessHost.step(0)
        assertEquals(true, headlessReport.result(shooterId)!!.ticked)
        assertEquals(false, headlessReport.renderAllowed)
        assertEquals(false, headlessHost.canPublish(shooterId))
        assertEquals(1, headless.counter(headlessEntity))

        val pausedHost = ModeHost(InMemoryEventBus())
        val paused = pausedHost.register(
            shooterConfig(renderPolicy = RenderPolicy.PAUSED),
            activate = true,
        ) { it.installCounter() }
        val pausedEntity = paused.world!!.entities().single()

        val pausedReport = pausedHost.step(0)
        assertEquals(false, pausedReport.result(shooterId)!!.ticked)
        assertEquals(false, pausedReport.renderAllowed)
        assertEquals(0, pausedReport.ticksRun)
        assertEquals(0, paused.counter(pausedEntity))
    }

    @Test
    fun `mode without ecs has no world and cannot add systems`() {
        val host = ModeHost(InMemoryEventBus())
        val runtime = host.register(
            RuntimeModeConfig(id = shooterId, ecsEnabled = false, renderPolicy = RenderPolicy.FULL),
            activate = true,
        )

        assertNull(runtime.world)
        assertNull(runtime.schedule)
        assertNull(runtime.runner)
        assertModeError(ModeErrorCode.INVALID_CONFIG) {
            runtime.addSystem("counter") { }
        }

        val report = host.step(0)
        assertEquals(true, report.result(shooterId)!!.ticked)
        assertEquals(false, report.result(shooterId)!!.ecsTicked)
        assertEquals(0, report.result(shooterId)!!.systemsRun)
        assertEquals(true, report.renderAllowed)
    }

    @Test
    fun `skipped cadence makes the mode ineligible to publish for that tick`() {
        val host = ModeHost(InMemoryEventBus())
        host.register(shooterConfig(tickEveryTicks = 3), activate = true) { it.installCounter() }

        assertEquals(true, host.step(0).renderAllowed)
        val skipped = host.step(1)
        assertEquals(false, skipped.result(shooterId)!!.ticked)
        assertEquals(false, skipped.renderAllowed)
        assertEquals(false, host.canPublish(shooterId, 1))
        assertEquals(false, host.renderPlan(1).publishAllowed)

        val due = host.step(3)
        assertEquals(true, due.result(shooterId)!!.ticked)
        assertEquals(true, due.renderAllowed)
        assertEquals(true, host.canPublish(shooterId, 3))
    }

    @Test
    fun `remove drops the mode and its subscriptions and clears the active slot`() {
        val host = ModeHost(InMemoryEventBus())
        val shooter = host.register(shooterConfig(), activate = true) { it.installCounter() }
        val pocket = host.register(pocketConfig()) { it.installCounter() }
        pocket.subscribe(TEST_EVENT_TYPE) { }

        assertEquals(1, pocket.subscriptionCount())
        host.remove(pocketId)

        assertEquals(listOf(shooterId), host.modes())
        assertEquals(shooterId, host.active)
        assertEquals(0, pocket.events.subscriberCount())
        assertModeError(ModeErrorCode.UNKNOWN_MODE) { host.remove(pocketId) }
        assertModeError(ModeErrorCode.MODE_CLOSED) {
            pocket.subscribe(TEST_EVENT_TYPE) { }
        }

        host.remove(shooterId)
        assertEquals(emptyList(), host.modes())
        assertNull(host.active)
        assertModeError(ModeErrorCode.UNKNOWN_MODE) { host.remove(shooterId) }
    }

    @Test
    fun `duplicate and unknown modes fail with stable codes`() {
        val host = ModeHost(InMemoryEventBus())
        host.register(shooterConfig())

        assertModeError(ModeErrorCode.DUPLICATE_MODE) {
            host.register(shooterConfig())
        }
        val missing = RuntimeModeId("MISSING")
        assertModeError(ModeErrorCode.UNKNOWN_MODE) { host.activate(missing) }
        assertModeError(ModeErrorCode.UNKNOWN_MODE) { host.suspend(missing) }
        assertModeError(ModeErrorCode.UNKNOWN_MODE) { host.resume(missing) }
        assertModeError(ModeErrorCode.UNKNOWN_MODE) { host.remove(missing) }
    }

    @Test
    fun `host ticks must be non-decreasing`() {
        val host = ModeHost(InMemoryEventBus())
        host.register(shooterConfig(), activate = true)

        host.step(5)
        assertModeError(ModeErrorCode.INVALID_TICK) { host.step(4) }
        host.step(5)
        host.step(6)
    }

    @Test
    fun `stats are sorted by mode id and stable across repeated calls`() {
        val host = ModeHost(InMemoryEventBus())
        host.register(shooterConfig(), activate = true) { it.installCounter() }
        host.register(pocketConfig()) { it.installCounter() }

        host.step(0)
        host.step(1)
        val stats = host.stats()

        assertEquals(2, stats.modes.size)
        assertEquals(listOf(pocketId, shooterId), stats.modes.map { it.mode })
        assertEquals(0, stats.subscriptionCount)
        assertEquals(2, stats.modes.first { it.mode == shooterId }.steps)
        assertEquals(1, stats.modes.first { it.mode == pocketId }.steps)
        assertEquals(stats.toText(), host.stats().toText())
        assertEquals(stats, host.stats())
        assertEquals(listOf(shooterId), stats.renderPlan.publications)
    }

    @Test
    fun `non-ecs mode runs caller-owned tick action by cadence and stops on close`() {
        val host = ModeHost(InMemoryEventBus())
        val aId = RuntimeModeId("A")
        val bId = RuntimeModeId("B")
        val aTicks = mutableListOf<Long>()
        val bTicks = mutableListOf<Long>()
        var aState = 0
        var bState = 100

        val a = host.register(
            RuntimeModeConfig(id = aId, ecsEnabled = false, tickEveryTicks = 2, backgroundTickEveryTicks = 3),
            activate = true,
        )
        val b = host.register(
            RuntimeModeConfig(id = bId, ecsEnabled = false, tickEveryTicks = 2, backgroundTickEveryTicks = 3),
        )
        a.onTick { tick -> aTicks += tick; aState += 1 }
        b.onTick { tick -> bTicks += tick; bState += 10 }

        assertNull(a.world); assertNull(a.schedule); assertNull(a.runner)
        assertNull(b.world); assertNull(b.schedule); assertNull(b.runner)

        host.step(0) // a active due, b background due
        host.step(1) // none due
        host.step(2) // a active due
        host.step(3) // b background due
        host.step(4) // a active due

        assertEquals(listOf(0L, 2L, 4L), aTicks)
        assertEquals(listOf(0L, 3L), bTicks)
        assertEquals(3, aState)
        assertEquals(120, bState)

        host.suspend(aId)
        val beforeSuspendState = aState
        host.step(6) // suspended: must not tick
        host.step(8)
        assertEquals(listOf(0L, 2L, 4L), aTicks)
        assertEquals(beforeSuspendState, aState)

        host.resume(aId) // active slot free => active, cadence reset
        host.step(9) // due immediately
        assertEquals(listOf(0L, 2L, 4L, 9L), aTicks)
        assertEquals(beforeSuspendState + 1, aState)

        val sub = a.subscribe(TEST_EVENT_TYPE) { }
        assertEquals(1, a.subscriptionCount())
        host.remove(aId)
        assertEquals(false, sub.isActive)
        assertModeError(ModeErrorCode.MODE_CLOSED) { a.onTick { } }

        host.step(10) // b background due (10-3>=3), a removed
        host.step(12) // b due (12-9>=3)
        assertEquals(listOf(0L, 2L, 4L, 9L), aTicks)
        assertEquals(listOf(0L, 3L, 6L, 9L, 12L), bTicks)

        host.close()
        assertEquals(0, b.subscriptionCount())
        assertModeError(ModeErrorCode.MODE_CLOSED) { b.onTick { } }
        assertNull(a.world); assertNull(a.schedule); assertNull(a.runner)
        assertNull(b.world); assertNull(b.schedule); assertNull(b.runner)
        assertNull(a.stats().ecs)
        assertNull(b.stats().ecs)
    }

    @Test
    fun `register rolls back failed configure without leaking subscriptions or state`() {
        val host = ModeHost(InMemoryEventBus())
        val aId = RuntimeModeId("A")
        val bId = RuntimeModeId("B")
        val aTicks = mutableListOf<Long>()

        host.register(
            RuntimeModeConfig(id = aId, ecsEnabled = false),
            activate = true,
        ) { runtime ->
            runtime.onTick { tick -> aTicks += tick }
        }

        var failed: ModeRuntime? = null
        var failedSubscription: ModeSubscription? = null
        val failure = IllegalStateException("boom")
        val thrown = assertFailsWith<IllegalStateException> {
            host.register(
                RuntimeModeConfig(id = bId, ecsEnabled = false),
                activate = true,
            ) { runtime ->
                failed = runtime
                runtime.onTick { }
                failedSubscription = runtime.subscribe(TEST_EVENT_TYPE) { }
                throw failure
            }
        }

        assertSame(failure, thrown)
        assertEquals(listOf(aId), host.modes())
        assertEquals(aId, host.active)
        assertNull(host.mode(bId))
        assertEquals(false, failedSubscription?.isActive)
        assertModeError(ModeErrorCode.MODE_CLOSED) { failed!!.onTick { } }

        host.step(0)
        assertEquals(listOf(0L), aTicks)

        val b = host.register(RuntimeModeConfig(id = bId, ecsEnabled = false)) { }
        assertEquals(listOf(aId, bId), host.modes())
        assertEquals(aId, host.active)
        assertNull(b.world)
        assertNull(b.schedule)
        assertNull(b.runner)
    }

    @Test
    fun `register rolls back failed configure when there is no active mode`() {
        val host = ModeHost(InMemoryEventBus())
        val id = RuntimeModeId("B")
        val failure = IllegalArgumentException("broken")
        val thrown = assertFailsWith<IllegalArgumentException> {
            host.register(RuntimeModeConfig(id = id, ecsEnabled = false)) { runtime ->
                runtime.subscribe(TEST_EVENT_TYPE) { }
                throw failure
            }
        }

        assertSame(failure, thrown)
        assertTrue(host.modes().isEmpty())
        assertNull(host.active)
        assertNull(host.mode(id))

        val recovered = host.register(RuntimeModeConfig(id = id, ecsEnabled = false)) { }
        assertEquals(listOf(id), host.modes())
        assertNull(host.active)
        assertNull(recovered.world)
    }

    @Test
    fun `closing the host releases every mode`() {
        val host = ModeHost(InMemoryEventBus())
        val shooter = host.register(shooterConfig(), activate = true)
        shooter.subscribe(TEST_EVENT_TYPE) { }

        host.close()

        assertEquals(0, shooter.events.subscriberCount())
        assertModeError(ModeErrorCode.MODE_CLOSED) { host.step(0) }
        assertModeError(ModeErrorCode.MODE_CLOSED) { host.register(shooterConfig()) }
    }


    @Test
    fun `two mode hosts run independent pocket worlds without shared state`() {
        val hostA = ModeHost(InMemoryEventBus())
        val hostB = ModeHost(InMemoryEventBus())
        val a = hostA.register(pocketConfig(), activate = true) { it.installCounter() }
        val b = hostB.register(shooterConfig(), activate = true) { it.installCounter() }

        assertNotSame(a.world, b.world)
        assertEquals(ModeRole.ACTIVE, a.role)
        assertEquals(ModeRole.ACTIVE, b.role)

        val resultA = hostA.step(0)
        val resultB = hostB.step(0)

        assertEquals(pocketId, resultA.activeMode)
        assertEquals(shooterId, resultB.activeMode)
        assertEquals(true, resultA.result(pocketId)!!.ticked)
        assertEquals(true, resultB.result(shooterId)!!.ticked)

        val aEntity = a.world!!.entities().single()
        val bEntity = b.world!!.entities().single()
        assertEquals(1, a.counter(aEntity))
        assertEquals(1, b.counter(bEntity))

        hostA.step(1)
        assertEquals(2, a.counter(aEntity))
        assertEquals(1, b.counter(bEntity))
    }
}
