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
                """{"format":"oncraft.input-map","version":5,"contexts":[],"actions":[]}""",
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

    @Test
    fun `chord specs survive the v3 round trip extension`() {
        val keyA = InputControl.Key("A")
        val keyD = InputControl.Key("D")
        val keySpace = InputControl.Key("Space")
        val map = InputMap.builder()
            .context("gameplay")
            .addAction("move_left")
            .addAction("combo")
            .bind("gameplay", "move_left", keyA)
            .bindChordSpec(
                "gameplay",
                "combo",
                ChordSpec.of(keyA, keyD, keySpace, primary = keySpace),
            )
            .build()

        val config = map.toConfig()
        assertEquals(4, config.version)
        val combo = config.actions.first { it.id == "combo" }
        assertEquals(1, combo.chordSpecs.size)
        val spec = combo.chordSpecs.single()
        assertEquals("gameplay", spec.context)
        assertEquals(
            listOf("key:A", "key:D", "key:Space"),
            spec.controls.map { it.toControl().stableId },
        )
        assertEquals(
            InputControlConfig(InputControlConfig.DEVICE_KEY, code = "Space"),
            spec.primary,
        )
        assertEquals(1f, spec.scale)
        assertEquals(false, spec.invert)

        val json = config.toJson()
        assertTrue(json.contains("\"chordSpecs\""))
        assertTrue(json.contains("\"primary\""))

        val rebuilt = InputMapConfig.fromJson(json).toInputMap()
        assertEquals(
            map.action(ActionId("combo"))!!.chordSpecs.single().binding,
            rebuilt.action(ActionId("combo"))!!.chordSpecs.single().binding,
        )
        assertEquals(
            map.action(ActionId("move_left"))!!.bindings.single().binding,
            rebuilt.action(ActionId("move_left"))!!.bindings.single().binding,
        )
    }

    @Test
    fun `chord spec control order is canonical and registration order is not`() {
        val keyA = InputControl.Key("A")
        val keyD = InputControl.Key("D")
        val keyE = InputControl.Key("E")
        val first = InputMap.builder()
            .context("gameplay")
            .addAction("combo")
            .bindChordSpec("gameplay", "combo", ChordSpec(listOf(keyD, keyA, keyE)))
            .build()
        val second = InputMap.builder()
            .context("gameplay")
            .addAction("combo")
            .bindChordSpec("gameplay", "combo", ChordSpec(listOf(keyE, keyD, keyA)))
            .build()

        val firstConfig = first.toConfig()
        val secondConfig = second.toConfig()
        assertEquals(
            listOf("key:A", "key:D", "key:E"),
            firstConfig.actions.single().chordSpecs.single().controls
                .map { it.toControl().stableId },
        )
        assertEquals(InputMapJson.write(firstConfig), InputMapJson.write(secondConfig))
    }

    @Test
    fun `chord specs reject invalid control sets and unknown contexts`() {
        val keyA = InputControlConfig(InputControlConfig.DEVICE_KEY, code = "A")
        val keyD = InputControlConfig(InputControlConfig.DEVICE_KEY, code = "D")
        val stick = InputControlConfig(
            device = InputControlConfig.DEVICE_GAMEPAD_STICK,
            name = "Left",
            axis = "Y",
        )

        fun config(specs: List<InputChordSpecConfig>, contexts: List<InputContextConfig> = listOf(InputContextConfig("gameplay"))) =
            InputMapConfig(
                contexts = contexts,
                actions = listOf(InputActionConfig("combo", chordSpecs = specs)),
            )

        assertInputError(InputErrorCode.INVALID_CHORD) {
            config(listOf(InputChordSpecConfig("gameplay", controls = listOf(keyA)))).validate()
        }
        assertInputError(InputErrorCode.INVALID_CHORD) {
            config(listOf(InputChordSpecConfig("gameplay", controls = emptyList()))).validate()
        }
        assertInputError(InputErrorCode.INVALID_CHORD) {
            config(
                listOf(InputChordSpecConfig("gameplay", controls = listOf(keyA, stick))),
            ).validate()
        }
        assertInputError(InputErrorCode.INVALID_CHORD) {
            config(
                listOf(
                    InputChordSpecConfig(
                        "gameplay",
                        controls = listOf(keyA, keyD),
                        primary = InputControlConfig(InputControlConfig.DEVICE_KEY, code = "W"),
                    ),
                ),
            ).validate()
        }
        assertInputError(InputErrorCode.UNKNOWN_CONTEXT) {
            config(
                listOf(InputChordSpecConfig("menu", controls = listOf(keyA, keyD))),
                contexts = listOf(InputContextConfig("gameplay")),
            ).validate()
        }
    }

    @Test
    fun `chord spec duplicates are rejected and unified with binary chords`() {
        val keyA = InputControlConfig(InputControlConfig.DEVICE_KEY, code = "A")
        val keyD = InputControlConfig(InputControlConfig.DEVICE_KEY, code = "D")

        assertInputError(InputErrorCode.DUPLICATE_BINDING) {
            InputMapConfig(
                contexts = listOf(InputContextConfig("gameplay")),
                actions = listOf(
                    InputActionConfig(
                        "dash",
                        chords = listOf(InputChordConfig("gameplay", keyA, keyD)),
                        chordSpecs = listOf(
                            InputChordSpecConfig("gameplay", controls = listOf(keyA, keyD)),
                        ),
                    ),
                ),
            ).validate()
        }

        assertInputError(InputErrorCode.DUPLICATE_BINDING) {
            InputMapConfig(
                contexts = listOf(InputContextConfig("gameplay")),
                actions = listOf(
                    InputActionConfig(
                        "dash",
                        chordSpecs = listOf(
                            InputChordSpecConfig(
                                "gameplay",
                                controls = listOf(keyA, keyD),
                                primary = keyD,
                            ),
                            InputChordSpecConfig(
                                "gameplay",
                                controls = listOf(keyA, keyD),
                                primary = keyD,
                            ),
                        ),
                    ),
                ),
            ).validate()
        }

        // The same control set with a different primary is a distinct spec.
        val distinct = InputMapConfig(
            contexts = listOf(InputContextConfig("gameplay")),
            actions = listOf(
                InputActionConfig(
                    "dash",
                    chordSpecs = listOf(
                        InputChordSpecConfig(
                            "gameplay",
                            controls = listOf(keyA, keyD),
                            primary = keyA,
                        ),
                        InputChordSpecConfig(
                            "gameplay",
                            controls = listOf(keyA, keyD),
                            primary = keyD,
                        ),
                    ),
                ),
            ),
        ).validate()
        assertEquals(2, distinct.actions.single().chordSpecs.size)
    }

    @Test
    fun `version 4 is current and versions 1 to 3 remain readable`() {
        assertEquals(4, InputMapConfig.VERSION)
        assertTrue(4 in InputMapConfig.SUPPORTED_VERSIONS)

        val v1 = InputMapConfig.fromJson(
            """{"format":"oncraft.input-map","version":1,"contexts":[{"id":"gameplay","priority":100,"enabledByDefault":true}],"actions":[{"id":"jump","bindings":[{"context":"gameplay","device":"key","code":"Space"}]}]}""",
        )
        assertEquals(1, v1.version)
        assertTrue(v1.actions.single().chordSpecs.isEmpty())
        assertEquals(v1.canonicalized(), InputMapConfig.fromJson(v1.toJson()).canonicalized())

        val v2 = InputMapConfig.fromJson(
            """{"format":"oncraft.input-map","version":2,"contexts":[{"id":"gameplay","priority":100,"enabledByDefault":true}],"actions":[{"id":"jump","bindings":[{"context":"gameplay","device":"key","code":"Space","slot":"SECONDARY"}]}]}""",
        )
        assertEquals(2, v2.version)
        assertEquals(
            BindingSlot.SECONDARY,
            v2.actions.single().bindings.single().resolvedSlot,
        )

        val v3 = InputMapConfig.fromJson(
            """{"format":"oncraft.input-map","version":3,"contexts":[{"id":"gameplay","priority":100,"enabledByDefault":true}],"actions":[{"id":"jump","bindings":[{"context":"gameplay","device":"key","code":"Space"}],"chordSpecs":[]}]}""",
        )
        assertEquals(3, v3.version)
        assertEquals(3, InputMapConfig.fromJson(v3.toJson()).version)
    }
}
