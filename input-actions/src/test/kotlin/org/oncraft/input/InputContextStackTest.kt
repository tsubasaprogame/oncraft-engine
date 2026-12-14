package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InputContextStackTest {

    private val keySpace = InputControl.Key("Space")
    private val keyEnter = InputControl.Key("Enter")

    private fun button(control: InputControl, isDown: Boolean = true): InputFrame =
        InputFrame.of(InputSignal.Button(control, isDown))

    private fun threeContextMap(): InputMap = InputMap.builder()
        .context("gameplay", priority = InputContext.GAMEPLAY_PRIORITY)
        .context("menu", priority = InputContext.MENU_PRIORITY, enabledByDefault = false)
        .context("modal", priority = InputContext.MODAL_PRIORITY, enabledByDefault = false)
        .addAction("confirm")
        .addAction("cancel")
        .addAction("interact")
        .bind("gameplay", "interact", keySpace)
        .bind("menu", "confirm", keyEnter)
        .bind("modal", "cancel", keyEnter)
        .build()

    @Test
    fun `push and pop restore the enabled context set`() {
        val input = InputActions(threeContextMap())
        input.enableContext("menu")

        val snapshot = input.pushContexts()
        assertTrue(snapshot.isEnabled("menu"))
        assertFalse(snapshot.isEnabled("modal"))

        input.disableContext("menu")
        input.enableContext("modal")

        input.popContexts(snapshot)

        assertTrue(input.isContextEnabled("menu"))
        assertFalse(input.isContextEnabled("modal"))
        assertTrue(input.isContextEnabled("gameplay"))
    }

    @Test
    fun `snapshot is independent of changes made after push`() {
        val input = InputActions(threeContextMap())
        val snapshot = input.pushContexts()

        input.enableContext("menu")
        input.enableContext("modal")

        input.popContexts(snapshot)

        assertFalse(input.isContextEnabled("menu"))
        assertFalse(input.isContextEnabled("modal"))
    }

    @Test
    fun `snapshot reports all context ids in canonical order`() {
        val input = InputActions(threeContextMap())
        val snapshot = input.pushContexts()

        assertEquals(listOf("gameplay", "menu", "modal"), snapshot.contextIds)
        assertEquals(3, snapshot.size)
    }

    @Test
    fun `pop restores resolution and clears stale edges on the next update`() {
        val input = InputActions(threeContextMap())

        // menu active: Enter confirms
        input.enableContext("menu")
        input.update(button(keyEnter))
        assertTrue(input.action("confirm").isDown)
        assertFalse(input.action("cancel").isDown)

        val snapshot = input.pushContexts()

        // switch to modal directly
        input.disableContext("menu")
        input.enableContext("modal")
        input.update(button(keyEnter))
        assertTrue(input.action("cancel").isDown)
        assertFalse(input.action("confirm").isDown)

        // pop back to the menu state
        input.popContexts(snapshot)
        input.update(button(keyEnter))
        assertTrue(input.action("confirm").isDown)
        assertTrue(input.action("confirm").wasPressed, "context switch after pop clears edges")
        assertFalse(input.action("cancel").isDown)
    }

    @Test
    fun `nested push and pop pairs restore independently`() {
        val input = InputActions(threeContextMap())

        val outer = input.pushContexts()
        input.enableContext("menu")

        val inner = input.pushContexts()
        input.enableContext("modal")

        // pop inner: menu stays, modal off
        input.popContexts(inner)
        assertTrue(input.isContextEnabled("menu"))
        assertFalse(input.isContextEnabled("modal"))

        // pop outer: back to the initial state
        input.popContexts(outer)
        assertTrue(input.isContextEnabled("gameplay"))
        assertFalse(input.isContextEnabled("menu"))
        assertFalse(input.isContextEnabled("modal"))
    }

    @Test
    fun `default config round-trips through push and pop`() {
        val input = InputActions(defaultInputMapConfig().toInputMap())
        input.enableContext("menu")

        val snapshot = input.pushContexts()
        input.disableContext("menu")
        input.popContexts(snapshot)

        assertTrue(input.isContextEnabled("menu"))
    }

    @Test
    fun `predicate driven activation is not captured by a snapshot`() {
        val map = InputMap.builder()
            .context("gameplay")
            .context(
                "radar",
                priority = InputContext.HUD_PRIORITY,
                enabledByDefault = false,
                predicate = { frame -> frame.isDown(InputControl.Key("T")) },
            )
            .addAction("scan")
            .bind("radar", "scan", InputControl.Key("F"))
            .build()
        val input = InputActions(map)

        val snapshot = input.pushContexts()
        assertFalse(snapshot.isEnabled("radar"), "radar is predicate-driven, not explicitly enabled")

        // A snapshot never records predicate activation; restoring it leaves radar disabled, so the
        // predicate is the only way it can become active again.
        input.popContexts(snapshot)
        assertFalse(input.isContextEnabled("radar"))
    }
}