package org.oncraft.input

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InputContextPredicateTest {

    private val keyF = InputControl.Key("F")
    private val toggle = InputControl.Key("T")

    private fun button(control: InputControl, isDown: Boolean = true): InputFrame =
        InputFrame.of(InputSignal.Button(control, isDown))

    @Test
    fun `predicate activates a disabled context when it holds`() {
        val map = InputMap.builder()
            .context("gameplay")
            .context(
                "radar",
                priority = InputContext.HUD_PRIORITY,
                enabledByDefault = false,
                predicate = { frame -> frame.isDown(toggle) },
            )
            .addAction("scan")
            .bind("radar", "scan", keyF)
            .build()
        val input = InputActions(map)

        // toggle released: radar inactive even though F is held
        input.update(button(keyF))
        assertFalse(input.action("scan").isDown, "radar is inactive without the toggle")

        // toggle held: radar active, F drives scan
        input.update(InputFrame.of(InputSignal.Button(keyF, true), InputSignal.Button(toggle, true)))
        assertTrue(input.action("scan").isDown)
        assertTrue(input.action("scan").wasPressed)

        // toggle released again: radar deactivates
        input.update(button(keyF))
        assertFalse(input.action("scan").isDown)
    }

    @Test
    fun `explicit enable takes precedence over a false predicate`() {
        val map = InputMap.builder()
            .context("gameplay")
            .context(
                "radar",
                priority = InputContext.HUD_PRIORITY,
                enabledByDefault = false,
                predicate = { false },
            )
            .addAction("scan")
            .bind("radar", "scan", keyF)
            .build()
        val input = InputActions(map)

        input.enableContext("radar")
        input.update(button(keyF))
        assertTrue(input.action("scan").isDown, "explicit enable wins over a false predicate")
    }

    @Test
    fun `predicate driven context consumes controls from lower contexts`() {
        val map = InputMap.builder()
            .context("gameplay")
            .context(
                "radar",
                priority = InputContext.HUD_PRIORITY,
                enabledByDefault = false,
                predicate = { frame -> frame.isDown(toggle) },
            )
            .addAction("move")
            .addAction("scan")
            .bind("gameplay", "move", keyF)
            .bind("radar", "scan", keyF)
            .build()
        val input = InputActions(map)

        // radar inactive: gameplay owns F
        input.update(button(keyF))
        assertTrue(input.action("move").isDown)
        assertFalse(input.action("scan").isDown)

        // radar active: it owns F, gameplay cannot see it
        input.update(InputFrame.of(InputSignal.Button(keyF, true), InputSignal.Button(toggle, true)))
        assertTrue(input.action("scan").isDown)
        assertFalse(input.action("move").isDown)
    }

    @Test
    fun `predicate is not serialized and toBuilder preserves it`() {
        val predicate: (InputFrame) -> Boolean = { frame -> frame.isDown(toggle) }
        val map = InputMap.builder()
            .context("gameplay")
            .context(
                "radar",
                priority = InputContext.HUD_PRIORITY,
                enabledByDefault = false,
                predicate = predicate,
            )
            .addAction("scan")
            .bind("radar", "scan", keyF)
            .build()

        // JSON round-trip drops the predicate (runtime-only metadata)
        val fromJson = InputMapConfig.fromJson(map.toConfig().toJson()).toInputMap()
        assertNull(fromJson.context("radar")!!.predicate, "predicate is not part of the JSON schema")

        // toBuilder keeps the predicate and it still evaluates
        val rebuilt = map.toBuilder().build()
        val rebuiltPredicate = rebuilt.context("radar")!!.predicate
        assertTrue(rebuiltPredicate != null)
        assertTrue(rebuiltPredicate!!.invoke(button(toggle)))
        assertFalse(rebuiltPredicate.invoke(InputFrame.empty()))
    }

    @Test
    fun `maps without predicates stay deterministic`() {
        fun run(): Pair<List<ActionState>, String> {
            val map = InputMap.builder()
                .context("gameplay")
                .addAction("scan")
                .bind("gameplay", "scan", keyF)
                .build()
            val input = InputActions(map)
            input.update(button(keyF))
            input.update(InputFrame.empty())
            return map.actionIds().map(input::action) to input.diagnostics().toText()
        }

        assertEquals(run(), run())
    }

    @Test
    fun `default config has no predicates`() {
        val map = defaultInputMapConfig().toInputMap()
        assertTrue(map.contexts().all { it.predicate == null })
    }
}