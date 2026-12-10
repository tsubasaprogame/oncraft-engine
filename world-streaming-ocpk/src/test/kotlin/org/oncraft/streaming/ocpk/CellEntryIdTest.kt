package org.oncraft.streaming.ocpk

import org.junit.jupiter.api.Test
import org.oncraft.streaming.CellCoord
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CellEntryIdTest {

    @Test
    fun `round trips coordinates and LODs including negative values`() {
        val cases = listOf(
            CellCoord(0, 0) to 0,
            CellCoord(-1, -1) to 1,
            CellCoord(12, -4) to 42,
            CellCoord(Long.MIN_VALUE, Long.MAX_VALUE) to Int.MAX_VALUE,
        )
        for ((coord, lod) in cases) {
            val id = CellEntryId.format(coord, lod)
            val parsed = assertNotNull(CellEntryId.parse(id), id)
            assertEquals(coord, parsed.coord)
            assertEquals(lod, parsed.lod)
            assertTrue(CellEntryId.isValid(id), id)
        }
    }

    @Test
    fun `formats the canonical v1 entry id`() {
        assertEquals("cell/0/0/lod0", CellEntryId.format(CellCoord(0, 0), 0))
        assertEquals("cell/-12/7/lod1", CellEntryId.format(CellCoord(-12, 7), 1))
    }

    @Test
    fun `rejects non canonical or malformed ids`() {
        val invalid = listOf(
            "",
            "cell/0/0",
            "cell/0/0/lod",
            "cell/0/0/lod-1",
            "cell/0/0/lod01",
            "cell/0/0/lod+1",
            "cell/01/0/lod0",
            "cell/-0/0/lod0",
            "cell/+1/0/lod0",
            "cell/1/-02/lod0",
            "cell/1/2/lod0/extra",
            "Cell/1/2/lod0",
            "cell/1/2/LOD0",
            "cell/1/2/lod 0",
            "cell/1/2/lod0 ",
            "cell/9223372036854775808/0/lod0",
            "cell/1/2/lod2147483648",
        )
        for (id in invalid) {
            assertNull(CellEntryId.parse(id), id)
            assertFalse(CellEntryId.isValid(id), id)
            assertFailsWith<CellPackFormatException>(id) {
                CellEntryId.requireParse(id)
            }
        }
    }
}
