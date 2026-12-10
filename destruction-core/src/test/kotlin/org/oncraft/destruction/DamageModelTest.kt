package org.oncraft.destruction

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DamageModelTest {

    @Test
    fun `armor absorbs flat damage and never heals`() {
        val state = DestructionState(
            assembly(part("root", maxHealth = 100f, armor = 10f)),
        )
        val absorbed = state.applyImpact(PartId("root"), Impact(8f))
        assertEquals(0f, absorbed.totalDamage)
        assertEquals(100f, state.healthOf(PartId("root")))

        val partial = state.applyImpact(PartId("root"), Impact(20f))
        assertEquals(10f, partial.totalDamage)
        assertEquals(90f, state.healthOf(PartId("root")))
    }

    @Test
    fun `critical parts take less damage than cosmetic parts`() {
        val rules = DamageRules()
        val critical = DestructionState(
            assembly(part("only", maxHealth = 1_000f, criticality = PartCriticality.CRITICAL)),
        )
        val cosmetic = DestructionState(
            assembly(part("only", maxHealth = 1_000f, cosmetic = true)),
        )
        val normal = DestructionState(
            assembly(part("only", maxHealth = 1_000f)),
        )

        critical.applyImpact(PartId("only"), Impact(20f))
        cosmetic.applyImpact(PartId("only"), Impact(20f))
        normal.applyImpact(PartId("only"), Impact(20f))

        val criticalDamage = 1_000f - critical.healthOf(PartId("only"))
        val cosmeticDamage = 1_000f - cosmetic.healthOf(PartId("only"))
        val normalDamage = 1_000f - normal.healthOf(PartId("only"))

        assertEquals(20f * rules.criticalMultiplier, criticalDamage, 1e-5f)
        assertEquals(20f * rules.cosmeticMultiplier, cosmeticDamage, 1e-5f)
        assertEquals(20f, normalDamage, 1e-5f)
        assertTrue(criticalDamage < normalDamage)
        assertTrue(cosmeticDamage > normalDamage)
    }

    @Test
    fun `damage is distributed to target parent and children`() {
        val state = DestructionState(sampleAssembly())
        val result = state.applyImpact(PartId("a"), Impact(100f))

        assertEquals(100f, 1_000f - state.healthOf(PartId("a")), 1e-5f)
        assertEquals(25f, 1_000f - state.healthOf(PartId("root")), 1e-5f)
        assertEquals(10f, 1_000f - state.healthOf(PartId("a1")), 1e-5f)
        assertEquals(10f, 1_000f - state.healthOf(PartId("a2")), 1e-5f)
        assertEquals(0f, 1_000f - state.healthOf(PartId("b")), 1e-5f)

        assertEquals(145f, result.totalDamage, 1e-5f)
        assertEquals(
            listOf(PartId("a"), PartId("root"), PartId("a1"), PartId("a2")),
            result.damagedParts,
        )
    }

    @Test
    fun `nearest attached part resolves an impact point`() {
        val state = DestructionState(
            assembly(
                part("root", position = Vector3.ZERO),
                part("left", parent = "root", position = Vector3(-10f, 0f, 0f)),
                part("right", parent = "root", position = Vector3(10f, 0f, 0f)),
            ),
        )
        val result = state.applyImpact(
            Impact(10f, point = Vector3(-9f, 0f, 0f)),
        )
        assertEquals(PartId("left"), result.target)
        assertEquals(10f, 100f - state.healthOf(PartId("left")), 1e-5f)
    }

    @Test
    fun `nearest part tie is broken by part id`() {
        val state = DestructionState(
            assembly(
                part("root", position = Vector3(1f, 0f, 0f)),
                part("a", parent = "root", position = Vector3(-1f, 0f, 0f)),
            ),
        )
        val result = state.applyImpact(Impact(1f, point = Vector3.ZERO))
        assertEquals(PartId("a"), result.target)
    }

    @Test
    fun `damage source is copied into the damaged event`() {
        val state = DestructionState(singlePartAssembly())
        state.applyImpact(PartId("only"), Impact(10f, source = "test-source"))
        val event = state.drainEvents().first { it.kind == DestructionEventKind.DAMAGED }
        assertEquals("test-source", event.detail)
    }

    @Test
    fun `health never goes below zero and overkill is ignored`() {
        val state = DestructionState(singlePartAssembly(maxHealth = 10f))
        val result = state.applyImpact(PartId("only"), Impact(1_000f))
        assertEquals(10f, result.totalDamage, 1e-5f)
        assertEquals(0f, state.healthOf(PartId("only")))
        val detached = state.drainEvents().first { it.kind == DestructionEventKind.PART_DETACHED }
        assertEquals(10f, detached.previousHealth, 1e-5f)
        assertFalse(detached.partId == null)
    }
}
