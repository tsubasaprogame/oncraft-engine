package org.oncraft.destruction

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DetachCascadeTest {

    @Test
    fun `reaching zero health detaches the part`() {
        val state = DestructionState(
            assembly(
                part("root", maxHealth = 100f),
                part("target", parent = "root", maxHealth = 10f),
            ),
        )
        val result = state.applyImpact(PartId("target"), Impact(20f))
        assertTrue(state.isDetached(PartId("target")))
        assertEquals(0f, state.healthOf(PartId("target")))
        assertTrue(result.detachedParts.contains(PartId("target")))
        assertFalse(state.isDestroyed)
    }

    @Test
    fun `detaching descendants marks the whole subtree`() {
        val state = DestructionState(sampleAssembly())
        val result = state.applyImpact(PartId("a"), Impact(2_000f))

        assertEquals(
            listOf(PartId("a"), PartId("a1"), PartId("a2")),
            result.detachedParts,
        )
        assertTrue(state.isDetached(PartId("a")))
        assertTrue(state.isDetached(PartId("a1")))
        assertTrue(state.isDetached(PartId("a2")))
        assertFalse(state.isDetached(PartId("root")))
        assertFalse(state.isDetached(PartId("b")))
        assertFalse(state.isDestroyed)
    }

    @Test
    fun `detaching the root destroys the assembly`() {
        val state = DestructionState(sampleAssembly())
        val result = state.applyImpact(PartId("root"), Impact(5_000f))

        assertTrue(state.isDestroyed)
        assertTrue(result.assemblyDestroyed)
        assertTrue(state.isDetached(PartId("root")))
        assertTrue(state.isDetached(PartId("a")))
        assertTrue(state.isDetached(PartId("a1")))
        assertTrue(state.isDetached(PartId("a2")))
        assertTrue(state.isDetached(PartId("b")))
        assertEquals(0, state.attachedPartCount)
        assertEquals(
            1,
            state.drainEvents().count { it.kind == DestructionEventKind.ASSEMBLY_DESTROYED },
        )
    }

    @Test
    fun `inherit damage mode keeps children attached when they survive`() {
        val state = DestructionState(
            assembly(
                part("root", maxHealth = 10f),
                part("child", parent = "root", maxHealth = 100f),
            ),
            DamageRules(cascadeMode = CascadeMode.INHERIT_DAMAGE),
        )
        val result = state.applyImpact(PartId("root"), Impact(20f))

        assertTrue(state.isDetached(PartId("root")))
        assertFalse(state.isDetached(PartId("child")))
        // 2 direct child share + 10 * 0.5 inherited damage.
        assertEquals(93f, state.healthOf(PartId("child")), 1e-5f)
        assertEquals(listOf(PartId("root")), result.detachedParts)
        assertFalse(state.isDestroyed)
    }

    @Test
    fun `inherit damage can cascade into descendants`() {
        val state = DestructionState(
            assembly(
                part("root", maxHealth = 10f),
                part("child", parent = "root", maxHealth = 20f),
                part("leaf", parent = "child", maxHealth = 100f),
            ),
            DamageRules(cascadeMode = CascadeMode.INHERIT_DAMAGE),
        )
        val result = state.applyImpact(PartId("root"), Impact(200f))

        // Root detaches and passes 5 inherited damage to the child. The child then takes its
        // direct 20-point child share, detaches, and passes 7.5 to the leaf.
        assertTrue(state.isDetached(PartId("root")))
        assertTrue(state.isDetached(PartId("child")))
        assertFalse(state.isDetached(PartId("leaf")))
        assertEquals(92.5f, state.healthOf(PartId("leaf")), 1e-4f)
        assertEquals(listOf(PartId("root"), PartId("child")), result.detachedParts)
    }

    @Test
    fun `impacts on detached parts are ignored`() {
        val state = DestructionState(sampleAssembly())
        state.applyImpact(PartId("a"), Impact(2_000f))
        state.drainEvents()

        val result = state.applyImpact(PartId("a"), Impact(1_000f))
        assertEquals(0f, result.totalDamage)
        assertTrue(result.damagedParts.isEmpty())
        assertTrue(result.detachedParts.isEmpty())
        assertEquals(0, state.drainEvents().size)
    }
}
