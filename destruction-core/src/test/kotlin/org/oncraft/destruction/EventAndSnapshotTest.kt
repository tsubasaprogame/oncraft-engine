package org.oncraft.destruction

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EventAndSnapshotTest {

    @Test
    fun `events drain in FIFO order with monotonic contiguous sequences`() {
        val state = DestructionState(
            singlePartAssembly(maxHealth = 100f, deformationLimit = 1f),
        )
        state.applyImpact(PartId("only"), Impact(10f, source = "one"))
        val first = state.drainEvents()
        assertEquals(listOf(0L, 1L), first.map { it.sequence })
        assertEquals(
            listOf(DestructionEventKind.DAMAGED, DestructionEventKind.DEFORMATION_CHANGED),
            first.map { it.kind },
        )
        assertEquals(0, state.pendingEventCount)
        assertTrue(state.drainEvents().isEmpty())

        state.applyImpact(PartId("only"), Impact(5f))
        val second = state.drainEvents()
        assertEquals(listOf(2L, 3L), second.map { it.sequence })
    }

    @Test
    fun `repair and reset emit repaired events`() {
        val state = DestructionState(singlePartAssembly(maxHealth = 100f))
        state.applyImpact(PartId("only"), Impact(40f))
        state.drainEvents()

        assertEquals(10f, state.repair(PartId("only"), 10f), 1e-5f)
        val repaired = state.drainEvents()
        assertEquals(1, repaired.size)
        assertEquals(DestructionEventKind.REPAIRED, repaired.single().kind)
        assertEquals(10f, repaired.single().amount, 1e-5f)

        state.applyImpact(PartId("only"), Impact(1_000f))
        state.drainEvents()
        state.reset()
        val reset = state.drainEvents()
        assertTrue(reset.all { it.kind == DestructionEventKind.REPAIRED })
        assertEquals(1, reset.size)
        assertEquals("reset", reset.single().detail)
        assertEquals(100f, state.healthOf(PartId("only")))
        assertFalse(state.isDetached(PartId("only")))
    }

    @Test
    fun `snapshot is sorted by part id and text is stable`() {
        val state = DestructionState(sampleAssembly())
        state.applyImpact(PartId("a1"), Impact(30f))
        val snapshot = state.snapshot()

        assertEquals(
            listOf("a", "a1", "a2", "b", "root"),
            snapshot.parts.map { it.id.name },
        )
        assertEquals(snapshot.toText(), state.snapshot().toText())
        assertTrue(snapshot.toText().startsWith("assembly=assembly destroyed=false"))
        assertTrue(snapshot.toText().contains("part=a1 health=970.0000/1000.0000 detached=false"))
    }

    @Test
    fun `damage events follow target parent child order`() {
        val state = DestructionState(sampleAssembly())
        state.applyImpact(PartId("a"), Impact(100f))
        val damaged = state.drainEvents()
            .filter { it.kind == DestructionEventKind.DAMAGED }
            .map { it.partId }
        assertEquals(
            listOf(PartId("a"), PartId("root"), PartId("a1"), PartId("a2")),
            damaged,
        )
    }

    @Test
    fun `assembly destroyed is emitted once`() {
        val state = DestructionState(sampleAssembly())
        state.applyImpact(PartId("root"), Impact(10_000f))
        state.applyImpact(PartId("root"), Impact(10_000f))
        val destroyed = state.drainEvents()
            .filter { it.kind == DestructionEventKind.ASSEMBLY_DESTROYED }
        assertEquals(1, destroyed.size)
        assertEquals(null, destroyed.single().partId)
    }

    @Test
    fun `reset emits repaired only for parts whose state changed`() {
        val state = DestructionState(sampleAssembly())
        state.applyImpact(PartId("b"), Impact(50f))
        state.drainEvents()
        state.reset()
        val repaired = state.drainEvents()
        assertEquals(2, repaired.size)
        assertEquals(setOf(PartId("b"), PartId("root")), repaired.map { it.partId }.toSet())
    }
}
