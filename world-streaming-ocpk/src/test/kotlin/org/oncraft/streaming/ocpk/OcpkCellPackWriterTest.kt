package org.oncraft.streaming.ocpk

import org.junit.jupiter.api.Test
import org.oncraft.asset.pipeline.AssetIdRules
import org.oncraft.asset.pipeline.AssetPackReader
import org.oncraft.streaming.CellCoord
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class OcpkCellPackWriterTest {

    @Test
    fun `writer and reader round trip cell payloads`() {
        val entries = listOf(
            CellPackEntry(CellCoord(-1, 2), 0, payload(CellCoord(-1, 2), 0)),
            CellPackEntry(CellCoord(0, 0), 1, payload(CellCoord(0, 0), 1)),
            CellPackEntry(CellCoord(3, -5), 0, payload(CellCoord(3, -5), 0)),
        )
        val writer = OcpkCellPackWriter(entries)
        val bytes = writer.toByteArray()

        AssetPackReader.fromBytes(bytes).use { reader ->
            assertEquals(writer.entryIds(), reader.entries.map { it.id })
            for (id in writer.entryIds()) {
                val ref = CellEntryId.requireParse(id)
                val parsed = CellPayloadJson.fromBytes(assertNotNull(reader.payload(id)))
                assertEquals(ref.coord, CellCoord(parsed.cellX, parsed.cellZ))
                assertEquals(ref.lod, parsed.lod)
                parsed.requireMatches(ref.coord, ref.lod)
            }
        }
    }

    @Test
    fun `same entries produce identical pack bytes regardless of input order`() {
        val entries = CellPackFixtureForWriter.entries
        val left = OcpkCellPackWriter(entries).toByteArray()
        val right = OcpkCellPackWriter(entries.reversed()).toByteArray()
        val shuffled = OcpkCellPackWriter(listOf(entries[2], entries[0], entries[1])).toByteArray()

        assertContentEquals(left, right)
        assertContentEquals(left, shuffled)

        val path = testDirectory("writer-determinism").resolve("cells.ocpk")
        OcpkCellPackWriter(entries).write(path)
        assertContentEquals(left, Files.readAllBytes(path))
    }

    @Test
    fun `entry ids are sorted in OCPK order`() {
        val ids = OcpkCellPackWriter(CellPackFixtureForWriter.entries).entryIds()
        val expected = ids.sortedWith { left, right -> AssetIdRules.compare(left, right) }
        assertEquals(expected, ids)
    }

    @Test
    fun `rejects duplicate coordinates and LODs`() {
        val coord = CellCoord(4, 4)
        assertFailsWith<CellPackFormatException> {
            OcpkCellPackWriter(
                listOf(
                    CellPackEntry(coord, 0, payload(coord, 0)),
                    CellPackEntry(coord, 0, payload(coord, 0)),
                ),
            )
        }
    }

    @Test
    fun `rejects a payload stored for the wrong cell or LOD`() {
        assertFailsWith<CellPackFormatException> {
            CellPackEntry(CellCoord(1, 1), 0, payload(CellCoord(2, 1), 0))
        }
        assertFailsWith<CellPackFormatException> {
            CellPackEntry(CellCoord(1, 1), 1, payload(CellCoord(1, 1), 0))
        }
    }

    private object CellPackFixtureForWriter {
        val entries = listOf(
            CellPackEntry(CellCoord(0, 0), 0, payload(CellCoord(0, 0), 0)),
            CellPackEntry(CellCoord(1, -2), 1, payload(CellCoord(1, -2), 1)),
            CellPackEntry(CellCoord(-3, 4), 0, payload(CellCoord(-3, 4), 0)),
        )
    }
}
