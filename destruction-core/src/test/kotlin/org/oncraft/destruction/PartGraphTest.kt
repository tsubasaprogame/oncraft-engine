package org.oncraft.destruction

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PartGraphTest {

    @Test
    fun `empty assembly is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            AssemblyDefinition(AssemblyId("empty"), emptyList())
        }
    }

    @Test
    fun `duplicate ids are rejected`() {
        val error = assertFailsWith<IllegalArgumentException> {
            assembly(part("root"), part("dup"), part("dup", parent = "root"))
        }
        assertTrue(error.message!!.contains("Duplicate part id"))
    }

    @Test
    fun `exactly one root is required`() {
        assertFailsWith<IllegalArgumentException> {
            assembly(part("first"), part("second"))
        }
    }

    @Test
    fun `missing parent is rejected`() {
        val error = assertFailsWith<IllegalArgumentException> {
            assembly(part("root"), part("child", parent = "ghost"))
        }
        assertTrue(error.message!!.contains("missing parent"))
    }

    @Test
    fun `self parent and cycles are rejected`() {
        assertFailsWith<IllegalArgumentException> {
            assembly(part("root"), part("self", parent = "self"))
        }
        val error = assertFailsWith<IllegalArgumentException> {
            assembly(
                part("root"),
                part("a", parent = "b"),
                part("b", parent = "a"),
            )
        }
        assertTrue(error.message!!.contains("Cycle"))
    }

    @Test
    fun `pre-order and children are deterministic and sorted`() {
        val graph = sampleAssembly().graph()
        assertEquals(
            listOf("root", "a", "a1", "a2", "b"),
            graph.orderedParts.map { it.id.name },
        )
        assertEquals(listOf(PartId("a"), PartId("b")), graph.childrenOf(PartId("root")))
        assertEquals(listOf(PartId("a1"), PartId("a2")), graph.childrenOf(PartId("a")))
        assertEquals(
            listOf(PartId("a1"), PartId("a2")),
            graph.descendantsOf(PartId("a")),
        )
        assertEquals(
            listOf(PartId("a"), PartId("a1"), PartId("a2"), PartId("b")),
            graph.descendantsOf(PartId("root")),
        )
        assertNull(graph.parentOf(PartId("root")))
        assertEquals(PartId("a"), graph.parentOf(PartId("a1")))
    }

    @Test
    fun `order does not depend on input order`() {
        val parts = listOf(
            part("root"),
            part("a", parent = "root"),
            part("a1", parent = "a"),
            part("a2", parent = "a"),
            part("b", parent = "root"),
        )
        val forward = AssemblyDefinition(AssemblyId("x"), parts).graph()
        val reverse = AssemblyDefinition(AssemblyId("x"), parts.reversed()).graph()
        assertEquals(
            forward.orderedParts.map { it.id },
            reverse.orderedParts.map { it.id },
        )
        assertEquals(forward.snapshotOrderText(), reverse.snapshotOrderText())
    }

    @Test
    fun `deep chains keep deterministic descendant order`() {
        val parts = ArrayList<PartDefinition>()
        for (index in 0 until 300) {
            val name = "p" + index.toString().padStart(3, '0')
            val parent = if (index == 0) null else "p" + (index - 1).toString().padStart(3, '0')
            parts += part(name, parent = parent)
        }
        val graph = AssemblyDefinition(AssemblyId("deep"), parts).graph()

        val rootDescendants = graph.descendantsOf(PartId("p000"))
        assertEquals(299, rootDescendants.size)
        assertEquals(PartId("p001"), rootDescendants.first())
        assertEquals(PartId("p299"), rootDescendants.last())
        assertEquals(listOf(PartId("p002"), PartId("p003")), graph.descendantsOf(PartId("p001")).take(2))
    }

    @Test
    fun `single part is a valid tree`() {
        val graph = singlePartAssembly().graph()
        assertEquals(1, graph.orderedParts.size)
        assertEquals(PartId("only"), graph.root.id)
        assertTrue(graph.childrenOf(PartId("only")).isEmpty())
        assertTrue(graph.descendantsOf(PartId("only")).isEmpty())
    }

    private fun PartGraph.snapshotOrderText(): String =
        orderedParts.joinToString("|") { it.id.name }
}
