package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class InputMapConflictTest {

    private val keyW = InputControl.Key("W")
    private val keyS = InputControl.Key("S")
    private val keyA = InputControl.Key("A")
    private val keyB = InputControl.Key("B")
    private val keyE = InputControl.Key("E")

    private fun cleanMap(): InputMap = InputMap.builder()
        .context("gameplay", priority = 100)
        .context("menu", priority = 200, enabledByDefault = false)
        .addAction("move_forward")
        .addAction("move_backward")
        .addAction("ui_accept")
        .bind("gameplay", "move_forward", keyW)
        .bind("gameplay", "move_backward", keyS)
        .bind("menu", "ui_accept", keyE)
        .build()

    @Test
    fun `clean map reports no conflicts`() {
        assertEquals(emptyList(), cleanMap().findConflicts())
    }

    @Test
    fun `same control on two actions in one context is ambiguous`() {
        val map = cleanMap().addBinding("gameplay", "ui_accept", keyW)

        val conflicts = map.findConflicts()
        assertEquals(1, conflicts.size)
        val conflict = conflicts.single()
        assertEquals(InputConflictKind.AMBIGUOUS_CONTROL, conflict.kind)
        assertEquals("gameplay", conflict.contextId)
        assertEquals(listOf(keyW), conflict.controls)
        assertEquals(listOf(ActionId("move_forward"), ActionId("ui_accept")), conflict.actions)
    }

    @Test
    fun `same action with two sensitivities on one control is not a conflict`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("move_forward")
            .bind("gameplay", "move_forward", keyW, scale = 1f)
            .bind("gameplay", "move_forward", keyW, scale = 0.5f)
            .build()

        assertEquals(emptyList(), map.findConflicts())
    }

    @Test
    fun `same control in two contexts is not a conflict`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .context("menu", priority = 200)
            .addAction("pause")
            .addAction("ui_cancel")
            .bind("gameplay", "pause", InputControl.Key("Escape"))
            .bind("menu", "ui_cancel", InputControl.Key("Escape"))
            .build()

        assertEquals(emptyList(), map.findConflicts())
    }

    @Test
    fun `two chords with the same control set are overlapping`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("fire")
            .addAction("taunt")
            .bindChord("gameplay", "fire", keyA, keyB)
            .bindChord("gameplay", "taunt", keyB, keyA)
            .build()

        val conflicts = map.findConflicts()
        assertEquals(1, conflicts.size)
        val conflict = conflicts.single()
        assertEquals(InputConflictKind.CHORD_OVERLAP, conflict.kind)
        assertEquals("gameplay", conflict.contextId)
        assertEquals(listOf(keyA, keyB), conflict.controls)
        assertEquals(listOf(ActionId("fire"), ActionId("taunt")), conflict.actions)
    }

    @Test
    fun `two chord specs with the same control set are overlapping`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("fire")
            .addAction("taunt")
            .bindChordSpec("gameplay", "fire", ChordSpec.of(keyA, keyB))
            .bindChordSpec("gameplay", "taunt", ChordSpec.of(keyB, keyA))
            .build()

        val conflicts = map.findConflicts()
        assertEquals(1, conflicts.size)
        val conflict = conflicts.single()
        assertEquals(InputConflictKind.CHORD_OVERLAP, conflict.kind)
        assertEquals("gameplay", conflict.contextId)
        assertEquals(listOf(keyA, keyB), conflict.controls)
        assertEquals(listOf(ActionId("fire"), ActionId("taunt")), conflict.actions)
    }

    @Test
    fun `a binary chord and an equal two-control spec overlap`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("fire")
            .addAction("taunt")
            .bindChord("gameplay", "fire", keyA, keyB)
            .bindChordSpec("gameplay", "taunt", ChordSpec.of(keyA, keyB))
            .build()

        val conflicts = map.findConflicts()
        assertEquals(1, conflicts.size)
        assertEquals(InputConflictKind.CHORD_OVERLAP, conflicts.single().kind)
        assertEquals(listOf(keyA, keyB), conflicts.single().controls)
    }

    @Test
    fun `specs with different control sets or different primaries do not overlap`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("fire")
            .addAction("taunt")
            .addAction("parry")
            .bindChordSpec("gameplay", "fire", ChordSpec.of(keyA, keyB))
            .bindChordSpec("gameplay", "taunt", ChordSpec.of(keyA, keyB, keyE))
            .bindChordSpec("gameplay", "parry", ChordSpec(listOf(keyA, keyB), primary = keyB))
            .build()

        // Same set, different primary: the overlap is grouped by the control set, so fire and
        // parry still conflict; taunt with a third control does not.
        val conflicts = map.findConflicts()
        assertEquals(1, conflicts.size)
        val conflict = conflicts.single()
        assertEquals(listOf(keyA, keyB), conflict.controls)
        assertEquals(listOf(ActionId("fire"), ActionId("parry")), conflict.actions)
    }

    @Test
    fun `chord plus individual binding on one control is not a conflict`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("walk")
            .addAction("sprint")
            .bind("gameplay", "walk", keyW)
            .bindChord("gameplay", "sprint", keyW, keyA)
            .build()

        assertEquals(emptyList(), map.findConflicts())
    }

    @Test
    fun `conflicts are ordered by context priority then kind then canonical shape`() {
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .context("hud", priority = 500)
            .addAction("move_forward")
            .addAction("move_backward")
            .addAction("select")
            .addAction("interact")
            .addAction("ping")
            .bind("gameplay", "move_forward", keyW)
            .bind("gameplay", "move_backward", keyW)
            .bind("gameplay", "select", keyA)
            .bind("gameplay", "interact", keyA)
            .bind("hud", "ping", keyE)
            .bind("hud", "select", keyE)
            .build()

        val texts = map.findConflicts().map { it.toText() }
        assertEquals(
            listOf(
                // hud has priority 500 and comes before gameplay (priority 100).
                "ambiguous_control context=hud controls=[key:E] actions=[ping, select]",
                "ambiguous_control context=gameplay controls=[key:A] actions=[interact, select]",
                "ambiguous_control context=gameplay controls=[key:W] actions=[move_backward, move_forward]",
            ),
            texts,
        )
    }

    @Test
    fun `conflict message is a readable one-liner`() {
        val conflict = InputConflict(
            kind = InputConflictKind.AMBIGUOUS_CONTROL,
            contextId = "gameplay",
            controls = listOf(keyW),
            actions = listOf(ActionId("move_forward"), ActionId("ui_accept")),
        )
        assertEquals(
            "Control 'key:W' in context 'gameplay' is bound to actions [move_forward, ui_accept]",
            conflict.message,
        )
    }

    @Test
    fun `conflict construction rejects unsorted or duplicated lists`() {
        assertFailsWith<IllegalArgumentException> {
            InputConflict(
                kind = InputConflictKind.AMBIGUOUS_CONTROL,
                contextId = "gameplay",
                controls = listOf(keyW, keyS),
                actions = listOf(ActionId("a")),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            InputConflict(
                kind = InputConflictKind.AMBIGUOUS_CONTROL,
                contextId = "gameplay",
                controls = listOf(keyW),
                actions = listOf(ActionId("a"), ActionId("a")),
            )
        }
    }

    @Test
    fun `axis dual-rail bindings are not a conflict`() {
        // The default map drives move_forward and move_backward from one stick axis with opposite
        // inversion; that pattern is legal and must stay invisible to conflict detection.
        val map = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("move_forward")
            .addAction("move_backward")
            .bind(
                context = "gameplay",
                action = "move_backward",
                control = InputControl.GamepadStick("Left", StickAxis.Y),
                deadZone = 0.15f,
            )
            .bind(
                context = "gameplay",
                action = "move_forward",
                control = InputControl.GamepadStick("Left", StickAxis.Y),
                deadZone = 0.15f,
                invert = true,
            )
            .build()

        assertEquals(emptyList(), map.findConflicts())
    }

    @Test
    fun `applyTo replaces the conflicting default binding by default`() {
        val default = cleanMap().toConfig()
        val profile = InputProfile(
            overrides = listOf(
                InputActionConfig(
                    id = "ui_accept",
                    bindings = listOf(
                        InputBindingConfig(context = "gameplay", device = "key", code = "W"),
                    ),
                ),
            ),
        )

        val merged = profile.applyTo(default)
        val map = merged.toInputMap()

        // The override now owns W in gameplay.
        assertEquals(listOf(keyW), map.action(ActionId("ui_accept"))!!.bindingsIn("gameplay").map { it.control })
        // The default owner of W lost its binding in that context.
        assertEquals(
            emptyList(),
            map.action(ActionId("move_forward"))!!.bindingsIn("gameplay"),
        )
        // Other actions are untouched.
        assertEquals(listOf(keyS), map.action(ActionId("move_backward"))!!.bindingsIn("gameplay").map { it.control })
        // Menu binding of ui_accept is gone as well: the override replaced the whole action set.
        assertEquals(emptyList(), map.action(ActionId("ui_accept"))!!.bindingsIn("menu"))
        assertEquals(emptyList(), map.findConflicts())
    }

    @Test
    fun `applyTo with REJECT fails the merge on a conflict`() {
        val default = cleanMap().toConfig()
        val profile = InputProfile(
            overrides = listOf(
                InputActionConfig(
                    id = "ui_accept",
                    bindings = listOf(
                        InputBindingConfig(context = "gameplay", device = "key", code = "W"),
                    ),
                ),
            ),
        )

        val error = assertInputError(InputErrorCode.CONFLICT) {
            profile.applyTo(default, ConflictResolver { ConflictResolution.REJECT })
        }
        assertTrue(error.message!!.contains("ui_accept"))
    }

    @Test
    fun `applyTo rejects a conflict between two overridden actions`() {
        val default = cleanMap().toConfig()
        val profile = InputProfile(
            overrides = listOf(
                InputActionConfig(
                    id = "move_forward",
                    bindings = listOf(
                        InputBindingConfig(context = "gameplay", device = "key", code = "W"),
                    ),
                ),
                InputActionConfig(
                    id = "ui_accept",
                    bindings = listOf(
                        InputBindingConfig(context = "gameplay", device = "key", code = "W"),
                    ),
                ),
            ),
        )

        assertInputError(InputErrorCode.CONFLICT) {
            profile.applyTo(default)
        }
    }

    @Test
    fun `applyTo leaves default-map-only conflicts untouched`() {
        val base = cleanMap().toConfig().canonicalized()
        val default = base.copy(
            actions = base.actions.map { action ->
                if (action.id == "move_backward") {
                    action.copy(
                        bindings = action.bindings + InputBindingConfig(
                            context = "gameplay",
                            device = "key",
                            code = "W",
                        ),
                    )
                } else {
                    action
                }
            },
        ).canonicalized().validate()

        assertTrue(default.findConflicts().isNotEmpty())

        // A profile that overrides nothing changes nothing and does not fail.
        val merged = InputProfile.EMPTY.applyTo(default)
        assertEquals(default.findConflicts().map { it.toText() }, merged.findConflicts().map { it.toText() })
    }

    @Test
    fun `applyTo resolves chained conflicts in one pass`() {
        // Default: move_forward=W, move_backward=S, ui_accept=E (menu).
        // Override: move_forward -> A (A is free in gameplay), ui_accept -> S (S is taken by
        // move_backward). The second override forces dropping move_backward's S binding.
        val default = cleanMap().toConfig()
        val profile = InputProfile(
            overrides = listOf(
                InputActionConfig(
                    id = "move_forward",
                    bindings = listOf(
                        InputBindingConfig(context = "gameplay", device = "key", code = "A"),
                    ),
                ),
                InputActionConfig(
                    id = "ui_accept",
                    bindings = listOf(
                        InputBindingConfig(context = "gameplay", device = "key", code = "S"),
                    ),
                ),
            ),
        )

        val merged = profile.applyTo(default)
        val map = merged.toInputMap()

        assertEquals(listOf(keyA), map.action(ActionId("move_forward"))!!.bindingsIn("gameplay").map { it.control })
        assertEquals(listOf(keyS), map.action(ActionId("ui_accept"))!!.bindingsIn("gameplay").map { it.control })
        assertEquals(emptyList(), map.action(ActionId("move_backward"))!!.bindingsIn("gameplay"))
        assertEquals(emptyList(), map.findConflicts())
    }

    @Test
    fun `applyTo drops a conflicting default chord spec when resolving`() {
        val keyA = InputControl.Key("A")
        val keyB = InputControl.Key("B")
        val default = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("fire")
            .addAction("taunt")
            .bindChordSpec("gameplay", "taunt", ChordSpec.of(keyA, keyB))
            .build()
            .toConfig()
        val profile = InputProfile(
            overrides = listOf(
                InputActionConfig(
                    id = "fire",
                    chordSpecs = listOf(
                        InputChordSpecConfig(
                            context = "gameplay",
                            controls = listOf(
                                InputControlConfig(InputControlConfig.DEVICE_KEY, code = "A"),
                                InputControlConfig(InputControlConfig.DEVICE_KEY, code = "B"),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val merged = profile.applyTo(default)
        val map = merged.toInputMap()

        assertEquals(1, map.action(ActionId("fire"))!!.chordSpecs.size)
        assertEquals(emptyList(), map.action(ActionId("taunt"))!!.chordSpecs)
        assertEquals(emptyList(), map.findConflicts())
    }

    @Test
    fun `applyTo rejects a spec conflict between two overridden actions`() {
        val default = InputMap.builder()
            .context("gameplay", priority = 100)
            .addAction("fire")
            .addAction("taunt")
            .bindChordSpec("gameplay", "fire", ChordSpec.of(keyA, keyB))
            .build()
            .toConfig()
        val profile = InputProfile(
            overrides = listOf(
                InputActionConfig(
                    id = "fire",
                    chordSpecs = listOf(
                        InputChordSpecConfig(
                            context = "gameplay",
                            controls = listOf(
                                InputControlConfig(InputControlConfig.DEVICE_KEY, code = "A"),
                                InputControlConfig(InputControlConfig.DEVICE_KEY, code = "B"),
                            ),
                        ),
                    ),
                ),
                InputActionConfig(
                    id = "taunt",
                    chordSpecs = listOf(
                        InputChordSpecConfig(
                            context = "gameplay",
                            controls = listOf(
                                InputControlConfig(InputControlConfig.DEVICE_KEY, code = "A"),
                                InputControlConfig(InputControlConfig.DEVICE_KEY, code = "B"),
                            ),
                        ),
                    ),
                ),
            ),
        )

        assertInputError(InputErrorCode.CONFLICT) {
            profile.applyTo(default)
        }
    }

    @Test
    fun `InputMapConfig findConflicts delegates to the built map`() {
        val config = cleanMap()
            .addBinding("gameplay", "ui_accept", keyW)
            .toConfig()
        assertEquals(
            cleanMap().addBinding("gameplay", "ui_accept", keyW).findConflicts().map { it.toText() },
            config.findConflicts().map { it.toText() },
        )
    }

    private fun assertInputError(expected: InputErrorCode, block: () -> Unit): InputException {
        val error = assertFailsWith<InputException> { block() }
        assertEquals(expected, error.code, error.message)
        return error
    }
}