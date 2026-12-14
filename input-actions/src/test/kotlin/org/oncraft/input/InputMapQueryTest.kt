package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InputMapQueryTest {

    private val keyW = InputControl.Key("W")
    private val keyA = InputControl.Key("A")
    private val keyD = InputControl.Key("D")

    @Test
    fun `bindingsFor returns canonical context and action order`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 0)
            .context("menu", priority = 1_000, enabledByDefault = false)
            .addAction("move.forward")
            .addAction("move.backward")
            .addAction("menu.confirm")
            .bind("gameplay", "move.forward", keyW)
            .bind("gameplay", "move.backward", keyW, scale = 0.5f)
            .bind("menu", "menu.confirm", keyW)
            .build()

        val bindings = map.bindingsFor(keyW)
        assertEquals(
            listOf("menu.confirm", "move.backward", "move.forward"),
            bindings.map { it.action.name },
        )
        assertEquals(
            listOf("menu", "gameplay", "gameplay"),
            bindings.map { it.contextId },
        )
        assertEquals(bindings.first().binding, map.currentBindingFor(keyW))
    }

    @Test
    fun `actionsUsing includes direct bindings chords and chord specs`() {
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("move.forward")
            .addAction("move.backward")
            .addAction("dash")
            .addAction("menu.confirm")
            .bind("gameplay", "move.forward", keyW)
            .bindChord("gameplay", "move.backward", keyW, keyA)
            .bindChordSpec("gameplay", "dash", ChordSpec.of(keyW, keyA, keyD))
            .build()

        assertEquals(
            listOf("dash", "move.backward", "move.forward"),
            map.actionsUsing(keyW).map { it.name },
        )
        assertEquals(listOf("dash", "move.backward"), map.actionsUsing(keyA).map { it.name })
        assertEquals(listOf("dash"), map.actionsUsing(keyD).map { it.name })
        assertEquals(listOf("move.forward"), map.bindingsFor(keyW).map { it.action.name })
        assertEquals(keyW, map.currentBindingFor(keyW)?.control)
    }

    @Test
    fun `unknown controls have no bindings or actions`() {
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("move.forward")
            .bind("gameplay", "move.forward", keyW)
            .build()

        assertNull(map.currentBindingFor(InputControl.Key("Z")))
        assertEquals(emptyList(), map.bindingsFor(InputControl.Key("Z")))
        assertEquals(emptyList(), map.actionsUsing(InputControl.Key("Z")))
    }
}
