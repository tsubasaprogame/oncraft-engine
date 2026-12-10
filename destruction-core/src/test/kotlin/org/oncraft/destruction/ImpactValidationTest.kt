package org.oncraft.destruction

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ImpactValidationTest {

    @Test
    fun `non-finite and negative impact values are rejected`() {
        assertFailsWith<IllegalArgumentException> { Impact(Float.NaN) }
        assertFailsWith<IllegalArgumentException> { Impact(Float.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { Impact(-1f) }
        assertFailsWith<IllegalArgumentException> { Impact(1f, impulse = -1f) }
        assertFailsWith<IllegalArgumentException> { Impact(1f, impulse = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { Impact(1f, normal = Vector3.ZERO) }
        assertFailsWith<IllegalArgumentException> { Impact(1f, point = Vector3(Float.NaN, 0f, 0f)) }
        assertFailsWith<IllegalArgumentException> { Impact(1f, source = "  ") }
    }

    @Test
    fun `invalid part definitions are rejected`() {
        assertFailsWith<IllegalArgumentException> { part("bad", maxHealth = 0f) }
        assertFailsWith<IllegalArgumentException> { part("bad", maxHealth = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { part("bad", armor = -1f) }
        assertFailsWith<IllegalArgumentException> { part("bad", deformationLimit = -1f) }
        assertFailsWith<IllegalArgumentException> { part("bad", mass = 0f) }
    }

    @Test
    fun `invalid rules are rejected`() {
        assertFailsWith<IllegalArgumentException> { DamageRules(criticalMultiplier = 1f) }
        assertFailsWith<IllegalArgumentException> { DamageRules(criticalMultiplier = 1.5f) }
        assertFailsWith<IllegalArgumentException> { DamageRules(cosmeticMultiplier = 0.5f) }
        assertFailsWith<IllegalArgumentException> { DamageRules(targetWeight = -1f) }
        assertFailsWith<IllegalArgumentException> { DamageRules(cascadeInheritFraction = 2f) }
    }

    @Test
    fun `invalid ids are rejected`() {
        assertFailsWith<IllegalArgumentException> { PartId("") }
        assertFailsWith<IllegalArgumentException> { PartId(" padded") }
        assertFailsWith<IllegalArgumentException> { AssemblyId("line\nbreak") }
    }

    @Test
    fun `unknown target is rejected`() {
        val state = DestructionState(singlePartAssembly())
        assertFailsWith<IllegalArgumentException> {
            state.applyImpact(PartId("ghost"), Impact(10f))
        }
    }

    @Test
    fun `impact without target or point is rejected`() {
        val state = DestructionState(singlePartAssembly())
        assertFailsWith<IllegalArgumentException> {
            state.applyImpact(Impact(10f))
        }
    }

    @Test
    fun `empty target list and single part behave predictably`() {
        val state = DestructionState(singlePartAssembly(maxHealth = 10f))
        val result = state.applyImpact(PartId("only"), Impact(25f))
        assertTrue(result.detachedParts.contains(PartId("only")))
        assertTrue(state.isDestroyed)
        assertEquals(0f, state.healthOf(PartId("only")))

        val again = state.applyImpact(PartId("only"), Impact(100f))
        assertEquals(0f, again.totalDamage)
        assertTrue(again.detachedParts.isEmpty())
    }
}
