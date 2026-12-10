package org.oncraft.runtime.mode

import kotlin.test.Test
import kotlin.test.assertEquals

class RuntimeModeConfigTest {

    @Test
    fun `mode ids reject blank and surrounding whitespace`() {
        assertModeError(ModeErrorCode.INVALID_MODE_ID) { RuntimeModeId("") }
        assertModeError(ModeErrorCode.INVALID_MODE_ID) { RuntimeModeId("   ") }
        assertModeError(ModeErrorCode.INVALID_MODE_ID) { RuntimeModeId(" SHOOTER") }
        assertModeError(ModeErrorCode.INVALID_MODE_ID) { RuntimeModeId("SHOOTER ") }
    }

    @Test
    fun `mode ids sort by exact name and stay stable`() {
        val ids = listOf(
            RuntimeModeId("SHOOTER"),
            RuntimeModeId("POCKET_WORLD"),
            RuntimeModeId("EDITOR"),
        ).sorted()

        assertEquals(
            listOf("EDITOR", "POCKET_WORLD", "SHOOTER"),
            ids.map { it.name },
        )
        assertEquals("SHOOTER", RuntimeModeId("SHOOTER").toString())
    }

    @Test
    fun `config defaults are explicit and deterministic`() {
        val config = RuntimeModeConfig(RuntimeModeId("SHOOTER"))

        assertEquals(1, config.tickEveryTicks)
        assertEquals(null, config.backgroundTickEveryTicks)
        assertEquals(true, config.ecsEnabled)
        assertEquals(RenderPolicy.FULL, config.renderPolicy)
        assertEquals(RuntimeModeConfig.DEFAULT_MAX_SUBSCRIPTIONS, config.maxSubscriptions)
        assertEquals(
            RuntimeModeConfig.DEFAULT_THROTTLED_RENDER_EVERY,
            config.renderEveryTicks,
        )
    }

    @Test
    fun `invalid cadence and limits are rejected`() {
        val id = RuntimeModeId("SHOOTER")

        assertModeError(ModeErrorCode.INVALID_CONFIG) {
            RuntimeModeConfig(id, tickEveryTicks = 0)
        }
        assertModeError(ModeErrorCode.INVALID_CONFIG) {
            RuntimeModeConfig(id, backgroundTickEveryTicks = 0)
        }
        assertModeError(ModeErrorCode.INVALID_CONFIG) {
            RuntimeModeConfig(id, maxSubscriptions = 0)
        }
        assertModeError(ModeErrorCode.INVALID_CONFIG) {
            RuntimeModeConfig(id, renderEveryTicks = 0)
        }
    }

    @Test
    fun `nullable background cadence disables background simulation`() {
        val config = RuntimeModeConfig(
            id = RuntimeModeId("POCKET_WORLD"),
            backgroundTickEveryTicks = null,
        )

        assertEquals(null, config.backgroundTickEveryTicks)
    }
}
