package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InputBindingSlotsTest {

    private val keyA = InputControl.Key("A")
    private val keyZ = InputControl.Key("Z")
    private val keyE = InputControl.Key("E")

    private fun fixedDefaultConfig(): InputMapConfig = InputMapConfig(
        contexts = listOf(InputContextConfig("gameplay", priority = 100)),
        actions = listOf(
            InputActionConfig(
                "pause",
                listOf(
                    testBinding(code = "Escape").copy(kind = BindingKind.FIXED),
                    testBinding(code = "Z"),
                ),
            ),
        ),
    ).canonicalized().validate()

    private fun twoActionDefault(betaKind: BindingKind): InputMapConfig = InputMapConfig(
        contexts = listOf(InputContextConfig("gameplay", priority = 100)),
        actions = listOf(
            InputActionConfig("alpha", listOf(testBinding(code = "W"))),
            InputActionConfig("beta", listOf(testBinding(code = "Z").copy(kind = betaKind))),
        ),
    ).canonicalized().validate()

    @Test
    fun `action binding defaults are primary and assignable`() {
        val binding = ActionBinding(keyA)
        assertEquals(BindingSlot.PRIMARY, binding.slot)
        assertEquals(BindingKind.ASSIGNABLE, binding.kind)
    }

    @Test
    fun `config round trip preserves slot and kind and omits defaults`() {
        val config = InputMapConfig(
            contexts = listOf(InputContextConfig("gameplay", priority = 100)),
            actions = listOf(
                InputActionConfig(
                    "move",
                    listOf(
                        testBinding(code = "A").copy(slot = BindingSlot.GAMEPAD),
                        testBinding(code = "D").copy(kind = BindingKind.FIXED),
                        testBinding(code = "W").copy(kind = BindingKind.HIDDEN),
                    ),
                ),
            ),
        )

        val json = InputMapJson.write(config)
        assertTrue(json.contains("\"slot\" : \"GAMEPAD\""))
        assertTrue(json.contains("\"kind\" : \"FIXED\""))
        assertTrue(json.contains("\"kind\" : \"HIDDEN\""))
        assertFalse(json.contains("PRIMARY"))
        assertFalse(json.contains("ASSIGNABLE"))

        val parsed = InputMapJson.read(json)
        val bindings = parsed.actions.single().bindings
        assertEquals(BindingSlot.GAMEPAD, bindings[0].slot)
        assertEquals(BindingKind.FIXED, bindings[1].kind)
        assertEquals(BindingKind.HIDDEN, bindings[2].kind)
        assertNull(bindings[2].slot)
    }

    @Test
    fun `map config round trip preserves slot and kind`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("dash")
            .bind("gameplay", "dash", keyA, slot = BindingSlot.GAMEPAD, kind = BindingKind.FIXED)
            .build()

        val rebuilt = InputMapConfig.fromJson(map.toConfig().toJson()).toInputMap()
        val binding = rebuilt.action(ActionId("dash"))!!.bindingsIn("gameplay").single()

        assertEquals(BindingSlot.GAMEPAD, binding.slot)
        assertEquals(BindingKind.FIXED, binding.kind)
    }

    @Test
    fun `fixed binding survives a profile override`() {
        val profile = InputProfile(
            overrides = listOf(
                InputActionConfig("pause", listOf(testBinding(code = "Space"))),
            ),
        )

        val merged = profile.applyTo(fixedDefaultConfig())
        val bindings = merged.actions.single().bindings.map { it.toBinding() }

        assertTrue(bindings.any { it.control == InputControl.Key("Escape") && it.kind == BindingKind.FIXED })
        assertTrue(bindings.any { it.control == InputControl.Key("Space") })
        assertFalse(bindings.any { it.control == InputControl.Key("Z") })
        assertEquals(2, bindings.size)
    }

    @Test
    fun `override matching a fixed binding is filtered instead of duplicated`() {
        val profile = InputProfile(
            overrides = listOf(
                InputActionConfig("pause", listOf(testBinding(code = "Escape"))),
            ),
        )

        val merged = profile.applyTo(fixedDefaultConfig())
        val pause = merged.actions.single()

        assertEquals(1, pause.bindings.size)
        assertEquals(BindingKind.FIXED, pause.bindings.single().kind)
        assertEquals("key:Escape", pause.bindings.single().toControl().stableId)
    }

    @Test
    fun `replace conflict cannot drop a fixed binding`() {
        val profile = InputProfile(
            overrides = listOf(InputActionConfig("alpha", listOf(testBinding(code = "Z")))),
        )

        val error = assertInputError(InputErrorCode.CONFLICT) {
            profile.applyTo(twoActionDefault(BindingKind.FIXED))
        }
        assertTrue(error.message!!.contains("fixed"))
    }

    @Test
    fun `replace drops an assignable binding of the other action`() {
        val profile = InputProfile(
            overrides = listOf(InputActionConfig("alpha", listOf(testBinding(code = "Z")))),
        )

        val merged = profile.applyTo(twoActionDefault(BindingKind.ASSIGNABLE))
        val alpha = merged.actions.first { it.id == "alpha" }
        val beta = merged.actions.first { it.id == "beta" }

        assertEquals(listOf("key:Z"), alpha.bindings.map { it.toControl().stableId })
        assertEquals(emptyList(), beta.bindings)
        assertEquals(emptyList(), merged.findConflicts())
    }

    @Test
    fun `rebind rejects a fixed binding`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("pause")
            .bind("gameplay", "pause", InputControl.Key("Escape"), kind = BindingKind.FIXED)
            .build()

        assertInputError(InputErrorCode.FIXED_BINDING) {
            map.rebind("pause", "gameplay", InputControl.Key("Escape"), keyZ)
        }
    }

    @Test
    fun `removeBinding rejects a fixed binding`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("pause")
            .bind("gameplay", "pause", InputControl.Key("Escape"), kind = BindingKind.FIXED)
            .build()

        assertInputError(InputErrorCode.FIXED_BINDING) {
            map.removeBinding("gameplay", "pause", InputControl.Key("Escape"))
        }
    }

    @Test
    fun `rebind preserves slot and kind of the rebound binding`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("dash")
            .bind("gameplay", "dash", keyA, slot = BindingSlot.SECONDARY, kind = BindingKind.HIDDEN)
            .build()

        val rebound = map.rebind("dash", "gameplay", keyA, keyZ)
        val binding = rebound.action(ActionId("dash"))!!.bindingsIn("gameplay").single()

        assertEquals(keyZ, binding.control)
        assertEquals(BindingSlot.SECONDARY, binding.slot)
        assertEquals(BindingKind.HIDDEN, binding.kind)
    }

    @Test
    fun `toBuilder and withBinding preserve slot and kind`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("dash")
            .bind("gameplay", "dash", keyA, slot = BindingSlot.SECONDARY, kind = BindingKind.HIDDEN)
            .build()

        val copied = map.toBuilder().build()
        assertEquals(
            map.action(ActionId("dash"))!!.bindingsIn("gameplay").single(),
            copied.action(ActionId("dash"))!!.bindingsIn("gameplay").single(),
        )

        val added = map.withBinding(
            "gameplay",
            ActionId("dash"),
            ActionBinding(keyE, slot = BindingSlot.GAMEPAD),
        )
        val addedBinding = added.action(ActionId("dash"))!!.bindingsIn("gameplay")
            .first { it.control == keyE }
        assertEquals(BindingSlot.GAMEPAD, addedBinding.slot)
        assertEquals(BindingKind.ASSIGNABLE, addedBinding.kind)
    }

    @Test
    fun `slot and kind do not distinguish duplicate bindings`() {
        assertInputError(InputErrorCode.DUPLICATE_BINDING) {
            InputMap.builder()
                .context("gameplay", priority = 100)
                .addAction("dash")
                .bind("gameplay", "dash", keyA)
                .bind("gameplay", "dash", keyA, slot = BindingSlot.GAMEPAD)
                .build()
        }
    }

    @Test
    fun `hidden binding still resolves at runtime`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("select")
            .bind("gameplay", "select", keyE, kind = BindingKind.HIDDEN)
            .build()

        val input = InputActions(map)
        input.update(InputFrame.of(InputSignal.Button(keyE, true)))

        val state = input.action(ActionId("select"))
        assertTrue(state.isDown)
        assertTrue(state.wasPressed)
    }
}