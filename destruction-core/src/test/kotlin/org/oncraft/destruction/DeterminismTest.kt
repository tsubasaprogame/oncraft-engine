package org.oncraft.destruction

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeterminismTest {

    @Test
    fun `identical inputs produce identical snapshots and events regardless of input order`() {
        val parts = listOf(
            part("root", maxHealth = 800f, deformationLimit = 0.5f),
            part("engine", parent = "root", maxHealth = 100f, armor = 4f, deformationLimit = 0.2f),
            part("hood", parent = "root", maxHealth = 60f, cosmetic = true, deformationLimit = 0.3f),
            part("wheel", parent = "root", maxHealth = 40f, deformationLimit = 0.1f),
        )
        val first = DestructionState(AssemblyDefinition(AssemblyId("car"), parts))
        val second = DestructionState(AssemblyDefinition(AssemblyId("car"), parts.reversed()))

        val impacts = listOf(
            PartId("hood") to Impact(30f, source = "hit-1"),
            PartId("wheel") to Impact(55f, source = "hit-2"),
            PartId("root") to Impact(120f, source = "hit-3"),
            PartId("engine") to Impact(90f, source = "hit-4"),
        )
        for ((target, impact) in impacts) {
            val a = first.applyImpact(target, impact)
            val b = second.applyImpact(target, impact)
            assertEquals(a, b)
        }

        assertEquals(first.snapshot(), second.snapshot())
        assertEquals(first.snapshot().toText(), second.snapshot().toText())
        assertEquals(first.drainEvents(), second.drainEvents())
    }

    @Test
    fun `repeated runs in the same process are deterministic`() {
        fun run(): Pair<String, List<DestructionEvent>> {
            val state = DestructionState(sampleAssembly())
            state.applyImpact(
                PartId("a"),
                Impact(80f, normal = Vector3(0f, 1f, 0f), source = "repeat"),
            )
            state.applyImpact(PartId("a1"), Impact(40f, point = Vector3(0f, 0f, 1f)))
            return state.snapshot().toText() to state.drainEvents()
        }

        val first = run()
        val second = run()
        assertEquals(first.first, second.first)
        assertEquals(first.second, second.second)
    }

    @Test
    fun `impact point resolution is stable for equal distances`() {
        val definition = assembly(
            part("root", position = Vector3(0f, 1f, 0f)),
            part("c", parent = "root", position = Vector3(0f, 0f, 1f)),
            part("a", parent = "root", position = Vector3(-1f, 0f, 0f)),
            part("b", parent = "root", position = Vector3(1f, 0f, 0f)),
        )
        val targets = buildList {
            repeat(5) {
                val state = DestructionState(definition)
                add(state.applyImpact(Impact(1f, point = Vector3.ZERO)).target)
            }
        }
        assertTrue(targets.all { it == PartId("a") })
    }
}
