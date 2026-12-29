package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Regression for ARCH039b: InputMapConfig.toInputMap() dropped binding.ramp.
 */
class InputRampRegressionTest {

    private val context = InputContextConfig("gameplay", priority = 100, enabledByDefault = true)

    @Test
    fun `physical key button ramp survives config to runtime and ramps on held ticks`() {
        val physical = InputControl.PhysicalKey("KeyW")
        val config = InputMapConfig(
            contexts = listOf(context),
            actions = listOf(
                InputActionConfig(
                    id = "move_forward",
                    bindings = listOf(
                        InputBindingConfig(
                            context = "gameplay",
                            device = InputControlConfig.DEVICE_PHYSICAL_KEY,
                            code = "KeyW",
                            ramp = 0.25f,
                        ),
                    ),
                ),
            ),
        )

        // Sanity: config parsed shape
        val binding = config.actions.single().bindings.single()
        assertEquals(0.25f, binding.ramp)
        assertEquals(physical, binding.toControl())

        // Bug: toInputMap() used to drop ramp.
        val map = config.toInputMap()
        val runtimeBinding = map.action(ActionId("move_forward"))!!.bindings.single().binding
        assertEquals(physical, runtimeBinding.control)
        assertEquals(0.25f, runtimeBinding.ramp)

        val actions = InputActions(map)
        val pressed = InputFrame.of(InputSignal.button(physical))

        actions.update(pressed)
        assertEquals(0.25f, actions.action("move_forward").value, 1e-6f)
        actions.update(pressed)
        assertEquals(0.5f, actions.action("move_forward").value, 1e-6f)
        actions.update(pressed)
        assertEquals(0.75f, actions.action("move_forward").value, 1e-6f)
        actions.update(pressed)
        assertEquals(1.0f, actions.action("move_forward").value, 1e-6f)

        // Reset on release.
        actions.update(InputFrame.empty())
        assertEquals(0f, actions.action("move_forward").value, 1e-6f)
        actions.update(pressed)
        assertEquals(0.25f, actions.action("move_forward").value, 1e-6f)
    }

    @Test
    fun `analog axis ramp is preserved as metadata but ignored by resolution`() {
        val axis = InputControl.GamepadAxis("RightTrigger")
        val config = InputMapConfig(
            contexts = listOf(context),
            actions = listOf(
                InputActionConfig(
                    id = "thrust",
                    bindings = listOf(
                        InputBindingConfig(
                            context = "gameplay",
                            device = InputControlConfig.DEVICE_GAMEPAD_AXIS,
                            name = "RightTrigger",
                            ramp = 0.5f,
                        ),
                    ),
                ),
            ),
        )

        val map = config.toInputMap()
        val runtimeBinding = map.action(ActionId("thrust"))!!.bindings.single().binding
        assertEquals(axis, runtimeBinding.control)
        assertEquals(0.5f, runtimeBinding.ramp) // metadata preserved

        // Metadata survives runtime -> config.
        val roundTripped = map.toConfig()
        val cfgBinding = roundTripped.actions.single().bindings.single()
        assertEquals(0.5f, cfgBinding.ramp)

        // Resolution ignores ramp for analog axis (full value immediately).
        val actions = InputActions(map)
        actions.update(InputFrame.of(InputSignal.axis(axis, 1.0f)))
        assertEquals(1.0f, actions.action("thrust").value, 1e-6f)
        actions.update(InputFrame.of(InputSignal.axis(axis, 1.0f)))
        assertEquals(1.0f, actions.action("thrust").value, 1e-6f)
    }

    @Test
    fun `null historic ramp remains unchanged and v1-v3 writer unchanged`() {
        val config = InputMapConfig(
            contexts = listOf(context),
            actions = listOf(
                InputActionConfig(
                    id = "jump",
                    bindings = listOf(
                        InputBindingConfig(
                            context = "gameplay",
                            device = InputControlConfig.DEVICE_KEY,
                            code = "Space",
                        ),
                    ),
                ),
            ),
        )
        val map = config.toInputMap()
        val runtimeBinding = map.action(ActionId("jump"))!!.bindings.single().binding
        assertNull(runtimeBinding.ramp)

        val actions = InputActions(map)
        val space = InputControl.Key("Space")
        actions.update(InputFrame.of(InputSignal.button(space)))
        assertEquals(1.0f, actions.action("jump").value, 1e-6f) // no ramp

        val v1 = InputMapConfig(
            version = 1,
            contexts = listOf(context),
            actions = listOf(InputActionConfig("jump", listOf(InputBindingConfig("gameplay", "key", code = "Space")))),
        )
        val v2 = InputMapConfig(
            version = 2,
            contexts = listOf(context),
            actions = listOf(InputActionConfig("jump", listOf(InputBindingConfig("gameplay", "key", code = "Space", slot = BindingSlot.SECONDARY)))),
        )
        val v3 = InputMapConfig(
            version = 3,
            contexts = listOf(context),
            actions = listOf(InputActionConfig("jump", listOf(InputBindingConfig("gameplay", "key", code = "Space")), chordSpecs = emptyList())),
        )
        assertEquals(1, InputMapConfig.fromJson(InputMapJson.write(v1)).version)
        assertEquals(2, InputMapConfig.fromJson(InputMapJson.write(v2)).version)
        assertEquals(3, InputMapConfig.fromJson(InputMapJson.write(v3)).version)
    }
}
