package org.oncraft.runtime.mode

import org.oncraft.event.engine.InMemoryEventBus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModeEventScopeTest {

    private val shooterId = RuntimeModeId("SHOOTER")
    private val pocketId = RuntimeModeId("POCKET_WORLD")

    private fun config(id: RuntimeModeId, policy: RenderPolicy, maxSubscriptions: Int = 8) =
        RuntimeModeConfig(
            id = id,
            tickEveryTicks = 1,
            backgroundTickEveryTicks = 2,
            renderPolicy = policy,
            maxSubscriptions = maxSubscriptions,
        )

    @Test
    fun `mode events reach only their mode and explicit global subscribers`() {
        val globalBus = InMemoryEventBus()
        val host = ModeHost(globalBus)
        val shooter = host.register(config(shooterId, RenderPolicy.FULL), activate = true)
        val pocket = host.register(config(pocketId, RenderPolicy.HEADLESS))

        var shooterEvents = 0
        var pocketEvents = 0
        var globalEvents = 0
        shooter.subscribe(TEST_EVENT_TYPE) { shooterEvents++ }
        pocket.subscribe(TEST_EVENT_TYPE) { pocketEvents++ }
        globalBus.subscribe(TEST_EVENT_TYPE) { globalEvents++ }

        // Mode listeners live on mode-owned buses; the global bus only knows an
        // explicitly global listener.
        assertEquals(1, globalBus.subscriberCount())

        assertTrue(shooter.publish(worldEvent("s1")).isSuccess())
        assertEquals(1, shooterEvents)
        assertEquals(0, pocketEvents)
        assertEquals(1, globalEvents)

        assertFailureCode(ModeErrorCode.MODE_INACTIVE) {
            pocket.publish(worldEvent("p1"))
        }
        assertEquals(0, pocketEvents)
        assertEquals(1, globalEvents)

        host.activate(pocketId)
        assertFailureCode(ModeErrorCode.MODE_INACTIVE) {
            shooter.publish(worldEvent("s2"))
        }

        assertTrue(pocket.publish(worldEvent("p2")).isSuccess())
        assertEquals(1, pocketEvents)
        assertEquals(1, shooterEvents)
        assertEquals(2, globalEvents)
    }

    @Test
    fun `closing a mode releases its subscriptions without clearing the global bus`() {
        val globalBus = InMemoryEventBus()
        val host = ModeHost(globalBus)
        val shooter = host.register(config(shooterId, RenderPolicy.FULL), activate = true)
        val pocket = host.register(config(pocketId, RenderPolicy.HEADLESS))

        var shooterEvents = 0
        var pocketEvents = 0
        shooter.subscribe(TEST_EVENT_TYPE) { shooterEvents++ }
        pocket.subscribe(TEST_EVENT_TYPE) { pocketEvents++ }
        globalBus.subscribe(TEST_EVENT_TYPE) { }

        assertEquals(1, shooter.subscriptionCount())
        assertEquals(1, pocket.subscriptionCount())
        assertEquals(1, globalBus.subscriberCount())

        host.remove(shooterId)

        assertEquals(0, shooter.events.subscriberCount())
        assertEquals(0, shooter.subscriptionCount())
        assertEquals(1, globalBus.subscriberCount(), "global bus must not be cleared")
        assertEquals(1, pocket.subscriptionCount())

        host.step(0)
        host.activate(pocketId)
        assertTrue(pocket.publish(worldEvent("p1")).isSuccess())
        assertEquals(0, shooterEvents)
        assertEquals(1, pocketEvents)
        assertEquals(1, globalBus.subscriberCount())

        host.close()
        assertEquals(0, pocket.events.subscriberCount())
        assertEquals(1, globalBus.subscriberCount(), "host close must not clear the global bus")
    }

    @Test
    fun `subscription handles detach one listener and keep others`() {
        val host = ModeHost(InMemoryEventBus())
        val shooter = host.register(config(shooterId, RenderPolicy.FULL), activate = true)

        var first = 0
        var second = 0
        val firstHandle = shooter.subscribe(TEST_EVENT_TYPE) { first++ }
        shooter.subscribe(TEST_EVENT_TYPE) { second++ }

        shooter.publish(worldEvent("s1"))
        assertEquals(1, first)
        assertEquals(1, second)

        firstHandle.close()
        firstHandle.close()
        assertFalse(firstHandle.isActive)
        shooter.publish(worldEvent("s2"))
        assertEquals(1, first)
        assertEquals(2, second)
        assertEquals(1, shooter.subscriptionCount())
    }

    @Test
    fun `per-mode subscription limit is enforced and recovered after close`() {
        val host = ModeHost(InMemoryEventBus())
        val shooter = host.register(
            config(shooterId, RenderPolicy.FULL, maxSubscriptions = 2),
            activate = true,
        )
        val pocket = host.register(
            config(pocketId, RenderPolicy.HEADLESS, maxSubscriptions = 2),
        )

        val first = shooter.subscribe(TEST_EVENT_TYPE) { }
        shooter.subscribe(TEST_EVENT_TYPE) { }
        assertModeError(ModeErrorCode.SUBSCRIPTION_LIMIT) {
            shooter.subscribe(TEST_EVENT_TYPE) { }
        }

        // The limit is per mode, not global.
        pocket.subscribe(TEST_EVENT_TYPE) { }
        assertEquals(2, shooter.subscriptionCount())
        assertEquals(1, pocket.subscriptionCount())

        first.close()
        shooter.subscribe(TEST_EVENT_TYPE) { }
        assertEquals(2, shooter.subscriptionCount())
    }

    @Test
    fun `paused and closed scopes reject publication`() {
        val host = ModeHost(InMemoryEventBus())
        val shooter = host.register(config(shooterId, RenderPolicy.PAUSED), activate = true)

        assertFailureCode(ModeErrorCode.MODE_INACTIVE) {
            shooter.publish(worldEvent("paused"))
        }

        host.close()
        assertModeError(ModeErrorCode.MODE_CLOSED) {
            shooter.publish(worldEvent("closed"))
        }
        assertModeError(ModeErrorCode.MODE_CLOSED) {
            shooter.events.publish(worldEvent("closed"))
        }
    }
}
