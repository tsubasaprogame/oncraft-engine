package org.oncraft.destruction

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeformationTest {

    @Test
    fun `deformation accumulates with applied damage`() {
        val state = DestructionState(
            singlePartAssembly(maxHealth = 1_000f, deformationLimit = 1f),
        )
        state.applyImpact(PartId("only"), Impact(5f))
        assertVectorEquals(Vector3(0f, 0f, 0.05f), state.deformationOf(PartId("only")))

        state.applyImpact(PartId("only"), Impact(10f))
        assertVectorEquals(Vector3(0f, 0f, 0.15f), state.deformationOf(PartId("only")))
    }

    @Test
    fun `deformation is capped by the part limit`() {
        val state = DestructionState(
            singlePartAssembly(maxHealth = 1_000f, deformationLimit = 0.2f),
        )
        state.applyImpact(PartId("only"), Impact(1_000f))
        assertEquals(0.2f, state.deformationOf(PartId("only")).length(), 1e-5f)
    }

    @Test
    fun `armor reduces the deformation contribution`() {
        val state = DestructionState(
            assembly(part("only", maxHealth = 1_000f, armor = 8f, deformationLimit = 1f)),
        )
        state.applyImpact(PartId("only"), Impact(10f))
        assertEquals(0.02f, state.deformationOf(PartId("only")).length(), 1e-6f)
    }

    @Test
    fun `normal points inward and point falls back to the part radius`() {
        val normalState = DestructionState(
            singlePartAssembly(maxHealth = 1_000f, deformationLimit = 1f),
        )
        normalState.applyImpact(
            PartId("only"),
            Impact(10f, normal = Vector3.UNIT_Y),
        )
        assertVectorEquals(Vector3(0f, -0.1f, 0f), normalState.deformationOf(PartId("only")))

        val pointState = DestructionState(
            assembly(
                part(
                    "only",
                    maxHealth = 1_000f,
                    deformationLimit = 1f,
                    position = Vector3(1f, 0f, 0f),
                ),
            ),
        )
        pointState.applyImpact(
            PartId("only"),
            Impact(10f, point = Vector3.ZERO),
        )
        assertVectorEquals(Vector3(0.1f, 0f, 0f), pointState.deformationOf(PartId("only")))
    }

    @Test
    fun `zero deformation limit disables the proxy`() {
        val state = DestructionState(singlePartAssembly(maxHealth = 1_000f, deformationLimit = 0f))
        state.applyImpact(PartId("only"), Impact(100f))
        assertVectorEquals(Vector3.ZERO, state.deformationOf(PartId("only")))
        assertTrue(
            state.drainEvents().none { it.kind == DestructionEventKind.DEFORMATION_CHANGED },
        )
    }

    @Test
    fun `repair keeps plastic deformation while reset clears it`() {
        val state = DestructionState(
            singlePartAssembly(maxHealth = 100f, deformationLimit = 1f),
        )
        state.applyImpact(PartId("only"), Impact(20f))
        assertTrue(!state.deformationOf(PartId("only")).isZero())

        state.repair(PartId("only"), 100f)
        assertTrue(!state.deformationOf(PartId("only")).isZero())

        state.reset()
        assertVectorEquals(Vector3.ZERO, state.deformationOf(PartId("only")))
    }
}
