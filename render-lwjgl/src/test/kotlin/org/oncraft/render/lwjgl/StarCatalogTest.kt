package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StarCatalogTest {
    @Test
    fun `loads valid rows and rejects damaged or unreliable rows`() {
        val csv = """
            id,ra_deg,dec_deg,parallax_mas,magnitude,color_index
            hip-1,10,-20,100,3.5,0.65
            hip-2,20,10,0,2,0.1
            hip-3,NaN,5,4,4,1.2
            broken,1
        """.trimIndent()
        val warnings = mutableListOf<String>()
        val catalog = StarCatalog.load(csv.byteInputStream(), warnings::add)
        assertEquals(listOf("hip-1"), catalog.stars.map { it.id })
        assertEquals(0.65, catalog.stars.single().colorIndex)
        assertEquals(3, catalog.rejectedCount)
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("rejected=3"))
    }

    @Test
    fun `missing resource is empty and emits one warning`() {
        val warnings = mutableListOf<String>()
        val catalog = StarCatalog.load(null, warnings::add)
        assertTrue(catalog.stars.isEmpty())
        assertEquals(0, catalog.rejectedCount)
        assertEquals(listOf("Star catalog is unavailable; using dark background"), warnings)
    }

    @Test
    fun `malformed rows produce one summary and blank color is null`() {
        val malformed = (1..25).joinToString("\n") { "broken,$it" }
        val csv = "id,ra_deg,dec_deg,parallax_mas,magnitude,color_index\n" +
            "hip-ok,1,2,100,4,\n" + malformed
        val warnings = mutableListOf<String>()
        val catalog = StarCatalog.load(csv.byteInputStream(), warnings::add)
        assertNull(catalog.stars.single().colorIndex)
        assertEquals(25, catalog.rejectedCount)
        assertEquals(listOf("Star catalog loaded=1 rejected=25"), warnings)
    }
}
