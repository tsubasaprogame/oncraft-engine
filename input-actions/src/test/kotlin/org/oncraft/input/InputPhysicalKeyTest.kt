package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InputPhysicalKeyTest {

    private val context = InputContextConfig("gameplay", priority = 100)

    @Test
    fun `physical key has a layout independent stable id`() {
        val key = InputControl.PhysicalKey("KeyW")
        assertEquals("physical:KeyW", key.stableId)
        assertTrue(key.isButton)
        assertEquals(
            listOf("key:W", "physical:KeyW"),
            listOf(key, InputControl.Key("W")).sorted().map { it.stableId },
        )
    }

    @Test
    fun `physical key survives the v4 json round trip`() {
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
                        ),
                    ),
                ),
            ),
        )

        val json = InputMapJson.write(config)
        assertTrue(json.contains("\"device\" : \"physicalKey\""))
        assertTrue(json.contains("\"code\" : \"KeyW\""))

        val parsed = InputMapConfig.fromJson(json)
        assertEquals(4, parsed.version)
        assertEquals(
            InputControl.PhysicalKey("KeyW"),
            parsed.actions.single().bindings.single().toControl(),
        )
    }

    @Test
    fun `physical binding wins over the logical key for the same action`() {
        val physical = InputControl.PhysicalKey("KeyW")
        val logical = InputControl.Key("W")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("move_forward")
            .bind("gameplay", "move_forward", logical, scale = 1f)
            .bind("gameplay", "move_forward", physical, scale = 0.5f)
            .build()
        val actions = InputActions(map)

        actions.update(
            InputFrame.of(
                InputSignal.button(logical),
                InputSignal.button(physical),
            ),
        )

        assertEquals(0.5f, actions.action("move_forward").value, 1e-6f)
    }

    @Test
    fun `ramp reaches full scale over held ticks`() {
        val space = InputControl.Key("Space")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("thrust")
            .bind("gameplay", "thrust", space, ramp = 0.5f)
            .build()
        val actions = InputActions(map)

        actions.update(InputFrame.of(InputSignal.button(space)))
        assertEquals(0.5f, actions.action("thrust").value, 1e-6f)
        assertEquals(1, actions.control(space).heldTicks)

        actions.update(InputFrame.of(InputSignal.button(space)))
        assertEquals(1f, actions.action("thrust").value, 1e-6f)
        assertEquals(2, actions.control(space).heldTicks)

        actions.update(InputFrame.empty())
        assertEquals(0f, actions.action("thrust").value, 1e-6f)
        assertEquals(0, actions.control(space).heldTicks)
    }
}
