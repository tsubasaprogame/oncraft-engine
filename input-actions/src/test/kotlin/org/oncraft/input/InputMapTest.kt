package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InputMapTest {

    private val keyW = InputControl.Key("W")
    private val keyA = InputControl.Key("A")
    private val keyD = InputControl.Key("D")

    @Test
    fun `builder exposes actions contexts and controls in stable order`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 0)
            .context("menu", priority = 1_000, enabledByDefault = false)
            .addAction("move.forward")
            .addAction("menu.confirm")
            .bind("gameplay", "move.forward", keyW)
            .bind("menu", "menu.confirm", InputControl.Key("Enter"))
            .build()

        assertEquals(listOf("menu.confirm", "move.forward"), map.actionIds().map { it.name })
        assertEquals(listOf("menu", "gameplay"), map.contexts().map { it.id })
        assertEquals(
            listOf("key:Enter", "key:W"),
            map.controls().map { it.stableId },
        )
        assertNull(map.action(ActionId("missing")))
        assertNull(map.context("missing"))
    }

    @Test
    fun `duplicate actions and contexts are rejected`() {
        val duplicateAction = assertFailsWith<InputException> {
            InputMap.builder().addAction("jump").addAction("jump")
        }
        assertEquals(InputErrorCode.DUPLICATE_ACTION, duplicateAction.code)

        val duplicateContext = assertFailsWith<InputException> {
            InputMap.builder().context("gameplay").context("gameplay", priority = 5)
        }
        assertEquals(InputErrorCode.DUPLICATE_CONTEXT, duplicateContext.code)
    }

    @Test
    fun `duplicate bindings are rejected but different scales and contexts are allowed`() {
        val duplicate = assertFailsWith<InputException> {
            InputMap.builder()
                .context("gameplay")
                .addAction("jump")
                .bind("gameplay", "jump", keyW)
                .bind("gameplay", "jump", keyW)
        }
        assertEquals(InputErrorCode.DUPLICATE_BINDING, duplicate.code)

        val map = InputMap.builder()
            .context("gameplay")
            .context("menu")
            .addAction("jump")
            .bind("gameplay", "jump", keyW)
            .bind("gameplay", "jump", keyW, scale = 0.5f)
            .bind("menu", "jump", keyW)
            .build()

        val definition = map.action(ActionId("jump"))!!
        assertEquals(2, definition.bindingsIn("gameplay").size)
        assertEquals(1, definition.bindingsIn("menu").size)
    }

    @Test
    fun `unknown actions are rejected at bind time and unknown contexts at build time`() {
        val unknownAction = assertFailsWith<InputException> {
            InputMap.builder()
                .context("gameplay")
                .bind("gameplay", "missing", keyW)
        }
        assertEquals(InputErrorCode.UNKNOWN_ACTION, unknownAction.code)

        val unknownContext = assertFailsWith<InputException> {
            InputMap.builder()
                .addAction("jump")
                .bind("missing", "jump", keyW)
                .build()
        }
        assertEquals(InputErrorCode.UNKNOWN_CONTEXT, unknownContext.code)
    }

    @Test
    fun `chords are canonical and duplicate chords are rejected`() {
        val duplicate = assertFailsWith<InputException> {
            InputMap.builder()
                .context("gameplay")
                .addAction("dash")
                .bindChord("gameplay", "dash", keyA, keyD)
                .bindChord("gameplay", "dash", keyD, keyA)
        }
        assertEquals(InputErrorCode.DUPLICATE_BINDING, duplicate.code)

        val map = InputMap.builder()
            .context("gameplay")
            .addAction("dash")
            .bindChord("gameplay", "dash", keyD, keyA)
            .build()

        val binding = map.action(ActionId("dash"))!!.chords.single().binding
        assertEquals(Chord.of(keyA, keyD), binding.chord)
        assertTrue(map.controls().containsAll(listOf(keyA, keyD)))
    }

    @Test
    fun `map is immutable after build and toBuilder creates an independent copy`() {
        val builder = InputMap.builder()
            .context("gameplay")
            .addAction("jump")
            .bind("gameplay", "jump", keyW)

        val map = builder.build()
        builder.addAction("added.later").bind("gameplay", "added.later", keyA)

        assertEquals(listOf("jump"), map.actionIds().map { it.name })
        assertFailsWith<UnsupportedOperationException> {
            (map.actions() as MutableList).clear()
        }
        assertFailsWith<UnsupportedOperationException> {
            (map.action(ActionId("jump"))!!.bindings as MutableList).clear()
        }

        val rebuilt = map.toBuilder().bind("gameplay", "jump", keyD).build()
        assertEquals(listOf("jump"), map.actionIds().map { it.name })
        assertEquals(1, map.action(ActionId("jump"))!!.bindings.size)
        assertEquals(2, rebuilt.action(ActionId("jump"))!!.bindings.size)
    }

    @Test
    fun `action strings are accepted as a convenience`() {
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("jump")
            .bind("gameplay", "jump", keyW)
            .build()

        assertEquals(ActionId("jump"), map.action(ActionId("jump"))!!.id)
    }

    @Test
    fun `toBuilder preserves chord specs and controls include spec controls`() {
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("combo")
            .bindChordSpec("gameplay", "combo", ChordSpec.of(keyA, keyD))
            .build()

        val spec = map.action(ActionId("combo"))!!.chordSpecs.single().binding
        assertEquals(ChordSpec.of(keyA, keyD), spec.chordSpec)
        assertTrue(map.controls().containsAll(listOf(keyA, keyD)))

        val rebuilt = map.toBuilder().addAction("extra").build()
        assertEquals(
            map.action(ActionId("combo"))!!.chordSpecs.single().binding,
            rebuilt.action(ActionId("combo"))!!.chordSpecs.single().binding,
        )

        val extended = map.addBinding("gameplay", "combo", InputControl.Key("Q"))
        assertEquals(1, extended.action(ActionId("combo"))!!.chordSpecs.size)
        assertEquals(1, extended.action(ActionId("combo"))!!.bindings.size)
        assertTrue(extended.controls().contains(InputControl.Key("Q")))
    }
}
