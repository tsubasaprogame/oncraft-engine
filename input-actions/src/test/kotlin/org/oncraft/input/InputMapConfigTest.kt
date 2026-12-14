package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InputMapConfigTest {

    @Test
    fun `json round trip preserves contexts actions bindings and canonical order`() {
        val config = InputMapConfig(
            contexts = listOf(
                InputContextConfig("gameplay", priority = 100, enabledByDefault = true),
                InputContextConfig("menu", priority = 200, enabledByDefault = false),
            ),
            actions = listOf(
                InputActionConfig("zeta", listOf(testBinding(code = "W", context = "menu"))),
                InputActionConfig(
                    "alpha",
                    listOf(
                        testBinding(code = "W"),
                        testBinding(code = "A"),
                        testBinding(code = "D"),
                    ),
                ),
            ),
        )

        val json = InputMapJson.write(config)
        val parsed = InputMapJson.read(json)

        assertEquals(listOf("menu", "gameplay"), parsed.contexts.map { it.id })
        assertEquals(listOf("alpha", "zeta"), parsed.actions.map { it.id })
        assertEquals(
            listOf("key:A", "key:D", "key:W"),
            parsed.actions.first().bindings.map {
                InputControlConfig(it.device, it.code, it.name, it.axis).toControl().stableId
            },
        )
        assertEquals(config.canonicalized(), parsed)
        assertEquals(parsed, parsed.toInputMap().toConfig())
    }

    @Test
    fun `same logical config produces identical json bytes`() {
        val first = InputMapConfig(
            contexts = listOf(
                InputContextConfig("gameplay", 100, true),
                InputContextConfig("menu", 200, false),
            ),
            actions = listOf(
                InputActionConfig("jump", listOf(testBinding(code = "Space"))),
                InputActionConfig("move", listOf(testBinding(code = "W"))),
            ),
        )
        val second = InputMapConfig(
            contexts = first.contexts.reversed(),
            actions = first.actions.reversed().map { it.copy(bindings = it.bindings.reversed()) },
        )

        assertEquals(InputMapJson.write(first), InputMapJson.write(second))
        assertEquals(InputMapJson.write(first), InputMapJson.write(first))
    }

    @Test
    fun `default config file validates and builds the expected map`() {
        val config = defaultInputMapConfig()
        val map = config.toInputMap()

        assertEquals(InputMapConfig.FORMAT, config.format)
        assertEquals(InputMapConfig.VERSION, config.version)
        assertEquals(listOf("menu", "gameplay"), map.contexts().map { it.id })
        assertEquals(200, map.context("menu")!!.priority)
        assertEquals(100, map.context("gameplay")!!.priority)
        assertFalse(map.context("menu")!!.enabledByDefault)

        assertEquals(
            listOf(
                "brake",
                "context_menu",
                "handbrake",
                "interact",
                "move_backward",
                "move_forward",
                "pause",
                "reset",
                "select",
                "steer_left",
                "steer_right",
                "toggle_debug_ui",
                "ui_accept",
                "ui_cancel",
            ),
            map.actionIds().map { it.name },
        )
        val forward = map.action(ActionId("move_forward"))!!
        assertTrue(
            forward.bindingsIn("gameplay").any { it.control == InputControl.Key("W") },
        )
        assertTrue(
            forward.bindingsIn("gameplay").any {
                it.control == InputControl.GamepadStick("Left", StickAxis.Y) &&
                    it.deadZone == 0.15f &&
                    it.invert
            },
        )
        assertFalse(InputMapJson.write(config).contains("\"chords\""))
    }

    @Test
    fun `duplicate contexts actions bindings and chords are rejected`() {
        assertInputError(InputErrorCode.DUPLICATE_CONTEXT) {
            InputMapConfig(
                contexts = listOf(
                    InputContextConfig("gameplay"),
                    InputContextConfig("gameplay", priority = 5),
                ),
            ).validate()
        }

        assertInputError(InputErrorCode.DUPLICATE_ACTION) {
            InputMapConfig(
                actions = listOf(
                    InputActionConfig("jump"),
                    InputActionConfig("jump"),
                ),
            ).validate()
        }

        assertInputError(InputErrorCode.DUPLICATE_BINDING) {
            InputMapConfig(
                contexts = listOf(InputContextConfig("gameplay")),
                actions = listOf(
                    InputActionConfig(
                        "jump",
                        listOf(testBinding(code = "Space"), testBinding(code = "Space")),
                    ),
                ),
            ).validate()
        }

        val first = InputControlConfig(InputControlConfig.DEVICE_KEY, code = "A")
        val second = InputControlConfig(InputControlConfig.DEVICE_KEY, code = "D")
        assertInputError(InputErrorCode.DUPLICATE_BINDING) {
            InputMapConfig(
                contexts = listOf(InputContextConfig("gameplay")),
                actions = listOf(
                    InputActionConfig(
                        "dash",
                        chords = listOf(
                            InputChordConfig("gameplay", first, second),
                            InputChordConfig("gameplay", first, second),
                        ),
                    ),
                ),
            ).validate()
        }
    }

    @Test
    fun `unknown contexts blank ids unsupported devices and invalid numbers are rejected`() {
        assertInputError(InputErrorCode.UNKNOWN_CONTEXT) {
            InputMapConfig(
                contexts = listOf(InputContextConfig("menu")),
                actions = listOf(
                    InputActionConfig("jump", listOf(testBinding(context = "gameplay"))),
                ),
            ).validate()
        }

        assertInputError(InputErrorCode.INVALID_ACTION) {
            InputMapConfig(actions = listOf(InputActionConfig(""))).validate()
        }

        assertInputError(InputErrorCode.INVALID_CONTEXT) {
            InputMapConfig(contexts = listOf(InputContextConfig(" "))).validate()
        }

        assertInputError(InputErrorCode.UNSUPPORTED_DEVICE) {
            InputMapConfig(
                contexts = listOf(InputContextConfig("gameplay")),
                actions = listOf(
                    InputActionConfig(
                        "tap",
                        listOf(InputBindingConfig("gameplay", device = "touch", name = "Tap")),
                    ),
                ),
            ).validate()
        }

        assertInputError(InputErrorCode.INVALID_BINDING) {
            InputMapConfig(
                contexts = listOf(InputContextConfig("gameplay")),
                actions = listOf(
                    InputActionConfig("jump", listOf(testBinding(code = "Space", scale = 0f))),
                ),
            ).validate()
        }

        assertInputError(InputErrorCode.INVALID_BINDING) {
            InputMapConfig(
                contexts = listOf(InputContextConfig("gameplay")),
                actions = listOf(
                    InputActionConfig("jump", listOf(testBinding(code = "Space", deadZone = 1f))),
                ),
            ).validate()
        }

        assertInputError(InputErrorCode.INVALID_BINDING) {
            InputMapConfig(
                contexts = listOf(InputContextConfig("gameplay")),
                actions = listOf(
                    InputActionConfig(
                        "move",
                        listOf(
                            InputBindingConfig(
                                "gameplay",
                                device = InputControlConfig.DEVICE_GAMEPAD_STICK,
                                name = "Left",
                            ),
                        ),
                    ),
                ),
            ).validate()
        }

        assertInputError(InputErrorCode.INVALID_BINDING) {
            InputMapConfig(
                contexts = listOf(InputContextConfig("gameplay")),
                actions = listOf(
                    InputActionConfig(
                        "jump",
                        listOf(testBinding(code = "Space").copy(name = "Left")),
                    ),
                ),
            ).validate()
        }
    }

    @Test
    fun `format version and unknown json fields are rejected`() {
        assertInputError(InputErrorCode.INVALID_CONFIG) {
            InputMapConfig.fromJson(
                """{"format":"other","version":1,"contexts":[],"actions":[]}""",
            )
        }
        assertInputError(InputErrorCode.UNSUPPORTED_VERSION) {
            InputMapConfig.fromJson(
                """{"format":"oncraft.input-map","version":3,"contexts":[],"actions":[]}""",
            )
        }
        assertInputError(InputErrorCode.INVALID_CONFIG) {
            InputMapConfig.fromJson(
                """{"format":"oncraft.input-map","version":1,"contexts":[],"actions":[],"extra":1}""",
            )
        }
    }

    @Test
    fun `version 1 documents load with default slot and kind`() {
        val config = InputMapConfig.fromJson(
            """{"format":"oncraft.input-map","version":1,"contexts":[{"id":"gameplay","priority":100,"enabledByDefault":true}],"actions":[{"id":"jump","bindings":[{"context":"gameplay","device":"key","code":"Space"}]}]}""",
        )

        assertEquals(1, config.version)
        val binding = config.actions.single().bindings.single()
        kotlin.test.assertNull(binding.slot)
        kotlin.test.assertNull(binding.kind)

        val runtime = binding.toBinding()
        assertEquals(BindingSlot.PRIMARY, runtime.slot)
        assertEquals(BindingKind.ASSIGNABLE, runtime.kind)
    }

    @Test
    fun `explicit default slot and kind serialize identically to omitted fields`() {
        val context = listOf(InputContextConfig("gameplay", priority = 100))
        val explicit = InputMapConfig(
            contexts = context,
            actions = listOf(
                InputActionConfig(
                    "jump",
                    listOf(
                        testBinding(code = "Space").copy(
                            slot = BindingSlot.PRIMARY,
                            kind = BindingKind.ASSIGNABLE,
                        ),
                    ),
                ),
            ),
        )
        val implicit = InputMapConfig(
            contexts = context,
            actions = listOf(InputActionConfig("jump", listOf(testBinding(code = "Space")))),
        )

        assertEquals(InputMapJson.write(explicit), InputMapJson.write(implicit))
    }

    @Test
    fun `chords survive the optional round trip extension`() {
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("move_left")
            .addAction("dash")
            .bind("gameplay", "move_left", InputControl.Key("A"))
            .bindChord("gameplay", "dash", InputControl.Key("A"), InputControl.Key("D"))
            .build()

        val config = map.toConfig()
        val dash = config.actions.first { it.id == "dash" }
        assertEquals(1, dash.chords.size)
        val json = config.toJson()
        assertTrue(json.contains("\"chords\""))

        val rebuilt = InputMapConfig.fromJson(json).toInputMap()
        assertEquals(
            map.action(ActionId("dash"))!!.chords.single().binding,
            rebuilt.action(ActionId("dash"))!!.chords.single().binding,
        )
    }
}
