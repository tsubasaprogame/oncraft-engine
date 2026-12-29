package org.oncraft.input

import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InputMapCompatibilityTest {

    private fun readResource(name: String): String =
        requireNotNull(javaClass.getResourceAsStream("/compat/input/$name")) {
            "Missing test resource /compat/input/$name"
        }.use { it.readBytes().toString(StandardCharsets.UTF_8) }

    @Test
    fun `v1 historical fixture loads with default slot kind and preserves v1 on write`() {
        val json = readResource("fixture_input_map_v1_historical.json")
        val config = InputMapConfig.fromJson(json)

        assertEquals(InputMapConfig.FORMAT, config.format)
        assertEquals(1, config.version)
        assertEquals(listOf("gameplay"), config.contexts.map { it.id })
        val action = config.actions.single()
        assertEquals("jump", action.id)
        val binding = action.bindings.single()
        assertEquals("gameplay", binding.context)
        assertEquals(InputControlConfig.DEVICE_KEY, binding.device)
        assertEquals("Space", binding.code)
        assertNull(binding.slot)
        assertNull(binding.kind)
        assertEquals(BindingSlot.PRIMARY, binding.resolvedSlot)
        assertEquals(BindingKind.ASSIGNABLE, binding.resolvedKind)
        assertEquals(1f, binding.scale)
        assertEquals(0f, binding.deadZone)
        assertFalse(binding.invert)
        assertNull(binding.ramp)

        val runtime = config.toInputMap()
        val runtimeBinding = runtime.action(ActionId("jump"))!!.bindings.single().binding
        assertEquals(InputControl.Key("Space"), runtimeBinding.control)
        assertEquals(BindingSlot.PRIMARY, runtimeBinding.slot)
        assertEquals(BindingKind.ASSIGNABLE, runtimeBinding.kind)

        // Writer preserves v1 version for v1 configs (no silent upgrade).
        val written = InputMapJson.write(config)
        val parsedAgain = InputMapConfig.fromJson(written)
        assertEquals(1, parsedAgain.version)
        assertEquals(InputMapConfig.VERSION, runtime.toConfig().version)
        assertEquals(config.canonicalized(), parsedAgain.canonicalized())
        assertEquals(written, InputMapJson.write(parsedAgain))
    }

    @Test
    fun `v2 secondary slot fixture preserves explicit non-default slot`() {
        val config = InputMapConfig.fromJson(readResource("fixture_input_map_v2_secondary_slot.json"))

        assertEquals(2, config.version)
        val binding = config.actions.single().bindings.single()
        assertEquals(BindingSlot.SECONDARY, binding.slot)
        assertEquals(BindingSlot.SECONDARY, binding.resolvedSlot)
        assertNull(binding.kind) // default omitted
        assertEquals(BindingKind.ASSIGNABLE, binding.resolvedKind)

        val written = InputMapJson.write(config)
        val reparsed = InputMapConfig.fromJson(written)
        assertEquals(2, reparsed.version)
        assertEquals(BindingSlot.SECONDARY, reparsed.actions.single().bindings.single().resolvedSlot)
        assertEquals(written, InputMapJson.write(reparsed))
    }

    @Test
    fun `v3 nonempty chordSpecs fixture preserves chord controls and primary`() {
        val config = InputMapConfig.fromJson(readResource("fixture_input_map_v3_nonempty_chordspecs.json"))

        assertEquals(3, config.version)
        val action = config.actions.single()
        assertEquals("combo", action.id)
        assertEquals(1, action.chordSpecs.size)
        val spec = action.chordSpecs.single()
        assertEquals("gameplay", spec.context)
        assertEquals(listOf("key:A", "key:D", "key:Space"), spec.controls.map { it.toControl().stableId })
        assertEquals("key:Space", spec.primary!!.toControl().stableId)

        val runtime = config.toInputMap()
        val runtimeSpec = runtime.action(ActionId("combo"))!!.chordSpecs.single().binding.chordSpec
        assertEquals(3, runtimeSpec.controls.size)
        assertEquals(InputControl.Key("Space"), runtimeSpec.primary)

        val written = InputMapJson.write(config)
        val reparsed = InputMapConfig.fromJson(written)
        assertEquals(3, reparsed.version)
        assertEquals(InputMapConfig.VERSION, runtime.toConfig().version)
        assertEquals(config.canonicalized(), reparsed.canonicalized())
        assertEquals(written, InputMapJson.write(reparsed))
    }

    @Test
    fun `v4 physicalKey and ramp fixture loads real runtime meaning`() {
        val config = InputMapConfig.fromJson(readResource("fixture_input_map_v4_physicalkey_ramp.json"))

        assertEquals(4, config.version)
        val forward = config.actions.first { it.id == "move_forward" }.bindings.single()
        assertEquals(InputControlConfig.DEVICE_PHYSICAL_KEY, forward.device)
        assertEquals("KeyW", forward.code)
        assertEquals(0.25f, forward.ramp)
        assertEquals(InputControl.PhysicalKey("KeyW"), forward.toControl())

        val thrust = config.actions.first { it.id == "thrust" }.bindings.single()
        assertEquals(InputControlConfig.DEVICE_GAMEPAD_AXIS, thrust.device)
        assertEquals("RightTrigger", thrust.name)
        assertEquals(0.1f, thrust.deadZone)
        assertEquals(0.5f, thrust.ramp)

        val runtime = config.toInputMap()
        val runtimeForward = runtime.action(ActionId("move_forward"))!!.bindings.single().binding
        assertEquals(InputControl.PhysicalKey("KeyW"), runtimeForward.control)
        assertEquals(0.25f, runtimeForward.ramp)

        val written = InputMapJson.write(config)
        val reparsed = InputMapConfig.fromJson(written)
        assertEquals(4, reparsed.version)
        assertEquals(config.canonicalized(), reparsed.canonicalized())
        assertEquals(written, InputMapJson.write(reparsed))
    }

    @Test
    fun `shipped v4 baseline fixture is exact-byte canonical and preserves meaning`() {
        val json = readResource("fixture_input_map_v4_shipped_baseline.json")
        val config = InputMapConfig.fromJson(json)

        assertEquals(4, config.version)
        assertEquals(listOf("menu", "gameplay"), config.contexts.map { it.id })
        assertTrue(config.actions.any { it.id == "toggle_debug_ui" })
        val moveForward = config.actions.first { it.id == "move_forward" }
        assertEquals(4, moveForward.bindings.size)
        assertTrue(moveForward.bindings.any { it.device == "gamepadAxis" && it.name == "LeftTrigger" && it.deadZone == 0.1f })
        assertTrue(moveForward.bindings.any { it.device == "key" && it.code == "Up" })
        assertTrue(moveForward.bindings.any { it.device == "key" && it.code == "W" })
        assertTrue(moveForward.bindings.any { it.device == "gamepadStick" && it.name == "Left" && it.axis == "Y" && it.invert && it.deadZone == 0.15f })

        // Exact-byte baseline: shipped file is canonical for this writer.
        val written = InputMapJson.write(config)
        assertEquals(json, written)
        assertEquals(written, InputMapJson.write(InputMapConfig.fromJson(written)))
    }

    @Test
    fun `unknown field and unsupported version fixtures are rejected`() {
        val unknown = readResource("fixture_input_map_bad_unknown_field.json")
        val err = assertInputError(InputErrorCode.INVALID_CONFIG) {
            InputMapConfig.fromJson(unknown)
        }
        assertTrue(err.code == InputErrorCode.INVALID_CONFIG)

        val v5 = readResource("fixture_input_map_v5_unsupported.json")
        assertInputError(InputErrorCode.UNSUPPORTED_VERSION) {
            InputMapConfig.fromJson(v5)
        }
    }

    @Test
    fun `immutable compatibility fixtures match pinned SHA256`() {
        val pinned = mapOf(
            "fixture_input_map_bad_unknown_field.json" to "f0fe92f9489d009bdf8867480c6f40c12e0687c6f4e49ab2ebf6d9fa18c9eb5d",
            "fixture_input_map_v1_historical.json" to "935382c0ca556728f6251707e1f064ebd1ef854aaca5f39d6253ef1ae78a5b5d",
            "fixture_input_map_v2_secondary_slot.json" to "287d6f2be033dbc4721485ce5cc5a8a8eb5f30c7537eca186f7b87716ddcfcfe",
            "fixture_input_map_v3_nonempty_chordspecs.json" to "dc3cf53daaa47d40c794ec92ba99b26852194543fe1b0c8dc0834cddec7c1429",
            "fixture_input_map_v4_physicalkey_ramp.json" to "1df845ce49fcf17048eafafab5e31856815e73776f4e36d055208e8efa7c73c9",
            "fixture_input_map_v4_shipped_baseline.json" to "ec6189f59a32a176e24d3e2e458b3ad87383a5be33e342c9472ed8283c0c7bbc",
            "fixture_input_map_v5_unsupported.json" to "4c07dda666e18a6f595a1c70b7d153734f379fa68fcce27cde3904696648ed38",
        )
        for ((name, hash) in pinned) {
            val bytes = requireNotNull(javaClass.getResourceAsStream("/compat/input/$name")).use { it.readBytes() }
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            assertEquals(hash, digest, name)
        }
    }
}
