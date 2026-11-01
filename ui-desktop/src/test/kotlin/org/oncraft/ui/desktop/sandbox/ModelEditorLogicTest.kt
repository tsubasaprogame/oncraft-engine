package org.oncraft.ui.desktop.sandbox

import org.oncraft.ui.desktop.theme.Edge
import org.oncraft.ui.desktop.theme.Vertex3D
import org.oncraft.ui.desktop.theme.WireModel
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Логика редактора без Compose.
 *
 * ## Что здесь главное
 *
 * Проекция «экран → модель → экран» должна быть **обратимой**: иначе точка,
 * поставленная мышью, после перерисовки уедет, и рисовать станет невозможно.
 * Это проверяется для всех трёх видов отдельно — у них разные оси.
 */
class ModelEditorLogicTest {

    private val metrics = ViewMetrics(width = 300f, height = 300f, pixelsPerUnit = 100f)

    @Test
    fun `front view round-trips x and y`() {
        val carried = EditPoint(0f, 0f, 0.42f)
        val p = screenToModel(OrthoView.FRONT, metrics, screenX = 210f, screenY = 90f, carried = carried)

        assertEquals(0.6f, p.modelX, 1e-4f)   // (210-150)/100
        assertEquals(0.6f, p.modelY, 1e-4f)   // (150-90)/100
        assertEquals(0.42f, p.modelZ, 1e-4f)  // взято из carried

        val (sx, sy) = modelToScreen(OrthoView.FRONT, metrics, p)
        assertEquals(210f, sx, 1e-3f)
        assertEquals(90f, sy, 1e-3f)
    }

    @Test
    fun `side view maps screen x to model z`() {
        val p = screenToModel(OrthoView.SIDE, metrics, 250f, 150f, EditPoint(0.3f, 0f, 0f))

        assertEquals(1.0f, p.modelZ, 1e-4f)
        assertEquals(0.0f, p.modelY, 1e-4f)
        assertEquals(0.3f, p.modelX, 1e-4f)

        val (sx, sy) = modelToScreen(OrthoView.SIDE, metrics, p)
        assertEquals(250f, sx, 1e-3f)
        assertEquals(150f, sy, 1e-3f)
    }

    @Test
    fun `top view maps screen y to model z`() {
        val p = screenToModel(OrthoView.TOP, metrics, 150f, 50f, EditPoint(0f, 0.7f, 0f))

        assertEquals(0.0f, p.modelX, 1e-4f)
        assertEquals(1.0f, p.modelZ, 1e-4f)
        assertEquals(0.7f, p.modelY, 1e-4f)
    }

    @Test
    fun `screen y is inverted so model up looks up`() {
        // Экранный Y растёт вниз; точка выше центра должна дать больший модельный Y.
        val above = screenToModel(OrthoView.FRONT, metrics, 150f, 50f, EditPoint(0f, 0f, 0f))
        val below = screenToModel(OrthoView.FRONT, metrics, 150f, 250f, EditPoint(0f, 0f, 0f))
        assertTrue(above.modelY > below.modelY)
    }

    @Test
    fun `pick returns nearest vertex within radius`() {
        val model = WireModel(
            vertices = listOf(
                Vertex3D(0f, 0f, 0f),
                Vertex3D(0.5f, 0f, 0f),
            ),
            edges = emptyList(),
        )
        // Второй клик — 4px от второй вершины (0.5 → 200px).
        val hit = pickVertex(OrthoView.FRONT, metrics, model.vertices, 204f, 150f, radiusPx = 8f)
        assertEquals(1, hit)
    }

    @Test
    fun `pick returns null when far from every vertex`() {
        val model = WireModel(listOf(Vertex3D(0f, 0f, 0f)), emptyList())
        assertNull(pickVertex(OrthoView.FRONT, metrics, model.vertices, 20f, 20f))
    }

    // ── рёбра ─────────────────────────────────────────────────────────

    @Test
    fun `edge is added once`() {
        val model = WireModel(
            vertices = listOf(Vertex3D(0f, 0f, 0f), Vertex3D(1f, 0f, 0f)),
            edges = emptyList(),
        )
        val (after, result) = addEdge(model, 0, 1)

        assertTrue(result is AddEdgeResult.Added)
        assertEquals(1, after.edges.size)
        assertEquals(Edge(0, 1), after.edges.first())
    }

    @Test
    fun `reverse edge is treated as duplicate`() {
        val model = WireModel(
            vertices = listOf(Vertex3D(0f, 0f, 0f), Vertex3D(1f, 0f, 0f)),
            edges = listOf(Edge(0, 1)),
        )
        val (after, result) = addEdge(model, 1, 0)

        assertEquals(AddEdgeResult.Duplicate, result)
        assertEquals(1, after.edges.size)
    }

    @Test
    fun `self loop is rejected`() {
        val model = WireModel(listOf(Vertex3D(0f, 0f, 0f)), emptyList())
        val (after, result) = addEdge(model, 0, 0)

        assertEquals(AddEdgeResult.SelfLoop, result)
        assertTrue(after.edges.isEmpty())
    }

    @Test
    fun `out of range index is rejected`() {
        val model = WireModel(listOf(Vertex3D(0f, 0f, 0f)), emptyList())
        val (_, result) = addEdge(model, 0, 5)
        assertEquals(AddEdgeResult.InvalidIndex, result)
    }

    // ── JSON ──────────────────────────────────────────────────────────

    @Test
    fun `json round-trip preserves model`() {
        val model = WireModel(
            vertices = listOf(
                Vertex3D(0f, 0f, 0f),
                Vertex3D(1.5f, -0.25f, 0.75f),
            ),
            edges = listOf(Edge(0, 1)),
        )
        val text = model.toJson("ship").toJsonString()
        val parsed = parseModelJson(text)
        assertNotNull(parsed)
        val back = parsed.toModel()

        assertEquals(model.vertices.size, back.vertices.size)
        assertEquals(model.edges, back.edges)
        model.vertices.forEachIndexed { i, v ->
            assertTrue(abs(v.x - back.vertices[i].x) < 1e-4f)
            assertTrue(abs(v.y - back.vertices[i].y) < 1e-4f)
            assertTrue(abs(v.z - back.vertices[i].z) < 1e-4f)
        }
        assertEquals("ship", parsed.id)
    }

    @Test
    fun `broken json returns null instead of throwing`() {
        assertNull(parseModelJson("{ not json"))
    }

    @Test
    fun `edges with bad indices are dropped on import`() {
        val json = """
            {
              "id": "x",
              "vertices": [{"x":0,"y":0,"z":0}],
              "edges": [{"start":0,"end":9},{"start":0,"end":0}]
            }
        """.trimIndent()
        val parsed = parseModelJson(json)
        assertNotNull(parsed)
        val model = parsed.toModel()
        assertTrue(model.edges.isEmpty(), "both edges are invalid and must be dropped")
        assertEquals(1, model.vertices.size)
    }

    @Test
    fun `duplicate edges in json are collapsed`() {
        val json = """
            {
              "id": "x",
              "vertices": [{"x":0,"y":0,"z":0},{"x":1,"y":0,"z":0}],
              "edges": [{"start":0,"end":1},{"start":1,"end":0}]
            }
        """.trimIndent()
        val model = parseModelJson(json)!!.toModel()
        assertEquals(1, model.edges.size)
    }
}
