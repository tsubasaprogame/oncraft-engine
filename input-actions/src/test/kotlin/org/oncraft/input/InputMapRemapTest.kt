package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InputMapRemapTest {

    private val keyW = InputControl.Key("W")
    private val keyZ = InputControl.Key("Z")
    private val keySpace = InputControl.Key("Space")
    private val keyEscape = InputControl.Key("Escape")

    private fun baseMap(): InputMap = InputMap.builder()
        .context("gameplay", priority = 100)
        .context("menu", priority = 200, enabledByDefault = false)
        .addAction("move_forward")
        .addAction("jump")
        .bind(
            context = "gameplay",
            action = "move_forward",
            control = keyW,
            scale = 0.5f,
            deadZone = 0.2f,
            invert = true,
        )
        .bind("gameplay", "jump", keySpace)
        .build()

    @Test
    fun `addBinding returns a new map and rejects duplicates unknown targets`() {
        val original = baseMap()
        val extended = original.addBinding("gameplay", "move_forward", keyZ)

        assertEquals(1, original.action(ActionId("move_forward"))!!.bindingsIn("gameplay").size)
        assertEquals(2, extended.action(ActionId("move_forward"))!!.bindingsIn("gameplay").size)
        assertTrue(extended.controls().contains(keyZ))

        assertInputError(InputErrorCode.DUPLICATE_BINDING) {
            extended.addBinding("gameplay", "move_forward", keyZ)
        }
        assertInputError(InputErrorCode.UNKNOWN_ACTION) {
            original.addBinding("gameplay", "missing", keyZ)
        }
        assertInputError(InputErrorCode.UNKNOWN_CONTEXT) {
            original.addBinding("missing", "jump", keyZ)
        }
    }

    @Test
    fun `withBinding is a copy-on-write alias for addBinding`() {
        val extended = baseMap().withBinding(
            context = "gameplay",
            action = ActionId("jump"),
            binding = ActionBinding(InputControl.Key("Enter")),
        )
        assertTrue(extended.controls().contains(InputControl.Key("Enter")))
    }

    @Test
    fun `rebind preserves scale dead zone and inversion and leaves the original untouched`() {
        val original = baseMap()
        val rebound = original.rebind(
            action = ActionId("move_forward"),
            context = "gameplay",
            oldControl = keyW,
            newControl = keyZ,
        )

        val originalBinding = original.action(ActionId("move_forward"))!!.bindingsIn("gameplay").single()
        val reboundBinding = rebound.action(ActionId("move_forward"))!!.bindingsIn("gameplay").single()
        assertEquals(keyW, originalBinding.control)
        assertEquals(keyZ, reboundBinding.control)
        assertEquals(0.5f, reboundBinding.scale)
        assertEquals(0.2f, reboundBinding.deadZone)
        assertTrue(reboundBinding.invert)
        assertEquals(originalBinding, original.action(ActionId("move_forward"))!!.bindingsIn("gameplay").single())
    }

    @Test
    fun `rebind can replace individual binding attributes`() {
        val rebound = baseMap().rebind(
            action = "move_forward",
            context = "gameplay",
            oldControl = keyW,
            newControl = keyZ,
            scale = 1f,
            deadZone = 0f,
            invert = false,
        )

        val binding = rebound.action(ActionId("move_forward"))!!.bindingsIn("gameplay").single()
        assertEquals(ActionBinding(keyZ, 1f, 0f, false), binding)
    }

    @Test
    fun `rebind rejects missing ambiguous and conflicting bindings`() {
        val map = baseMap()
        assertInputError(InputErrorCode.INVALID_BINDING) {
            map.rebind("jump", "gameplay", keyEscape, keyZ)
        }
        assertInputError(InputErrorCode.UNKNOWN_ACTION) {
            map.rebind("missing", "gameplay", keyW, keyZ)
        }
        assertInputError(InputErrorCode.UNKNOWN_CONTEXT) {
            map.rebind("jump", "missing", keySpace, keyZ)
        }

        val ambiguous = map
            .addBinding("gameplay", "move_forward", keyW, scale = 0.25f)
        assertInputError(InputErrorCode.INVALID_BINDING) {
            ambiguous.rebind("move_forward", "gameplay", keyW, keyZ)
        }

        val conflict = map.addBinding(
            "gameplay",
            "move_forward",
            keyZ,
            scale = 0.5f,
            deadZone = 0.2f,
            invert = true,
        )
        assertInputError(InputErrorCode.DUPLICATE_BINDING) {
            conflict.rebind("move_forward", "gameplay", keyW, keyZ)
        }
    }

    @Test
    fun `removeBinding removes sensitivity variants and rejects missing matches`() {
        val map = baseMap()
            .addBinding("gameplay", "move_forward", keyW, scale = 0.25f)
        val removed = map.removeBinding("gameplay", "move_forward", keyW)

        assertTrue(removed.action(ActionId("move_forward"))!!.bindingsIn("gameplay").isEmpty())
        assertEquals(2, map.action(ActionId("move_forward"))!!.bindingsIn("gameplay").size)
        assertFalse(removed.controls().contains(keyW))

        assertInputError(InputErrorCode.INVALID_BINDING) {
            removed.removeBinding("gameplay", "move_forward", keyW)
        }
        assertInputError(InputErrorCode.UNKNOWN_ACTION) {
            map.removeBinding("gameplay", "missing", keyW)
        }
        assertInputError(InputErrorCode.UNKNOWN_CONTEXT) {
            map.removeBinding("missing", "move_forward", keyW)
        }
    }

    @Test
    fun `remapped map keeps canonical config and deterministic output`() {
        val rebound = baseMap().rebind("move_forward", "gameplay", keyW, keyZ)
        val config = rebound.toConfig()
        val binding = config.actions.first { it.id == "move_forward" }.bindings.single()

        assertEquals("Z", binding.code)
        assertEquals(0.5f, binding.scale)
        assertEquals(0.2f, binding.deadZone)
        assertTrue(binding.invert)
        assertEquals(rebound.toConfig().toJson(), rebound.toConfig().toJson())
        assertEquals(rebound.toConfig(), InputMap.fromConfig(config).toConfig())
    }
}
