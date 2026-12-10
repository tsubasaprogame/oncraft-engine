package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InputDiagnosticsTest {

    @Test
    fun `diagnostics list contexts actions and controls in stable order`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 0)
            .context("menu", priority = InputContext.MENU_PRIORITY, enabledByDefault = false)
            .addAction("move.forward")
            .addAction("menu.confirm")
            .bind("gameplay", "move.forward", InputControl.Key("W"))
            .bind("menu", "menu.confirm", InputControl.Key("Enter"))
            .build()
        val input = InputActions(map)

        input.update(
            InputFrame.of(
                InputSignal.Button(InputControl.Key("Enter"), true),
                InputSignal.Button(InputControl.Key("W"), true),
            ),
        )

        val diagnostics = input.diagnostics()

        assertEquals(1L, diagnostics.tick)
        assertEquals("gameplay", diagnostics.activeContext)
        assertEquals(listOf("menu", "gameplay"), diagnostics.contexts.map { it.id })
        assertEquals(listOf("menu.confirm", "move.forward"), diagnostics.actions.map { it.action.name })
        assertEquals(
            listOf("key:Enter", "key:W"),
            diagnostics.controls.map { it.control.stableId },
        )

        val text = diagnostics.toText()
        assertTrue(text.contains("tick=1"))
        assertTrue(text.contains("activeContext=gameplay"))
        assertTrue(text.contains("menu priority=1000 enabled=false default=false"))
        assertTrue(text.contains("move.forward down=true pressed=true released=false value=1"))
    }

    @Test
    fun `diagnostics reflect context switches and buffers deterministically`() {
        val map = InputMap.builder()
            .context("gameplay")
            .context("menu", priority = InputContext.MENU_PRIORITY, enabledByDefault = false)
            .addAction("jump")
            .addAction("menu.confirm")
            .bind("gameplay", "jump", InputControl.Key("Space"))
            .bind("menu", "menu.confirm", InputControl.Key("Space"))
            .build()
        val input = InputActions(map)

        input.update(InputFrame.of(InputSignal.Button(InputControl.Key("Space"), true)))
        input.bufferIfPressed(ActionId("jump"), 2)
        input.enableContext("menu")
        input.update(InputFrame.of(InputSignal.Button(InputControl.Key("Space"), true)))

        val diagnostics = input.diagnostics()
        assertEquals("menu", diagnostics.activeContext)
        assertEquals(false, diagnostics.actions.first { it.action.name == "jump" }.isDown)
        assertEquals(2, diagnostics.actions.first { it.action.name == "jump" }.bufferedTicks)
        assertEquals(true, diagnostics.actions.first { it.action.name == "menu.confirm" }.isDown)
        assertTrue(diagnostics.toText().contains("buffer=2"))
    }
}
