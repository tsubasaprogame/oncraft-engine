package org.oncraft.streaming.ocpk

import org.junit.jupiter.api.Test
import org.oncraft.asset.pipeline.AssetPackInput
import org.oncraft.asset.pipeline.AssetPackKind
import org.oncraft.asset.pipeline.AssetPackReader
import org.oncraft.asset.pipeline.AssetPackWriter
import org.oncraft.streaming.CellCoord
import org.oncraft.streaming.CellSourceResult
import org.oncraft.streaming.LoadRequestId
import org.oncraft.streaming.ResidentCell
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OcpkCellSourceTest {

    @Test
    fun `loads a cell and maps the handle to payload and bytes`() {
        val coord = CellCoord(-1, 2)
        val bytes = packBytes(listOf(CellPackEntry(coord, 1, payload(coord, 1))))
        OcpkCellSource.fromBytes(bytes).use { source ->
            val request = source.requestLoad(coord, 1)
            assertEquals(LoadRequestId(1), request)

            val result = source.pollResults(1).single()
            val completed = assertIs<CellSourceResult.Completed>(result)
            val loaded = assertIs<LoadedCell>(source.cell(completed.handle))
            assertEquals(coord, loaded.coord)
            assertEquals(1, loaded.lod)
            assertEquals(payload(coord, 1), loaded.payload)
            assertTrue(loaded.payloadBytes.isNotEmpty())

            assertEquals(OcpkCellSourceStats(requested = 1, completed = 1, handles = 1), source.stats())
        }
    }

    @Test
    fun `honours the per poll load budget`() {
        val coords = (0L until 5L).map { CellCoord(it, 0) }
        val entries = coords.map { CellPackEntry(it, 0, payload(it, 0)) }
        OcpkCellSource.fromBytes(packBytes(entries)).use { source ->
            coords.forEach { source.requestLoad(it, 0) }

            assertEquals(2, source.pollResults(2).size)
            assertEquals(2, source.pollResults(2).size)
            assertEquals(1, source.pollResults(2).size)
            assertTrue(source.pollResults(2).isEmpty())
            assertEquals(5, source.stats().handles)
            assertEquals(5, source.stats().completed)
        }
    }

    @Test
    fun `missing entry fails with a safe reason`() {
        OcpkCellSource.fromBytes(packBytes(emptyList())).use { source ->
            source.requestLoad(CellCoord(9, 9), 0)
            val failed = assertIs<CellSourceResult.Failed>(source.pollResults().single())
            assertTrue(failed.reason.contains("missing cell entry"), failed.reason)
            assertEquals(0, source.stats().handles)
            assertEquals(1, source.stats().failed)
        }
    }

    @Test
    fun `malformed mismatched and unreadable payloads fail without throwing`() {
        val id = "cell/0/0/lod0"
        val cases = listOf(
            "not json" to "malformed",
            CellPayloadJson.toJson(payload(CellCoord(1, 0), 0)) to "does not match",
            """{"format":"oncraft-cell-payload","version":2,"cellX":0,"cellZ":0,"lod":0,"assets":[]}""" to
                "malformed",
        )
        for ((payloadText, expectedReason) in cases) {
            val bytes = AssetPackWriter(
                listOf(
                    AssetPackInput(
                        id = id,
                        kind = AssetPackKind.RAW,
                        bytes = payloadText.toByteArray(StandardCharsets.UTF_8),
                    ),
                ),
            ).toByteArray()
            OcpkCellSource.fromBytes(bytes).use { source ->
                source.requestLoad(CellCoord(0, 0), 0)
                val failed = assertIs<CellSourceResult.Failed>(source.pollResults().single())
                assertTrue(failed.reason.contains(expectedReason), failed.reason)
                assertEquals(0, source.stats().handles)
                assertEquals(1, source.stats().failed)
            }
        }
    }

    @Test
    fun `cancel drops a pending request and no result is delivered`() {
        val coord = CellCoord(0, 0)
        OcpkCellSource.fromBytes(packBytes(listOf(CellPackEntry(coord, 0, payload(coord, 0))))).use { source ->
            val request = source.requestLoad(coord, 0)
            source.cancel(request)
            assertTrue(source.pollResults(8).isEmpty())
            assertEquals(1, source.stats().cancelled)
            assertEquals(0, source.stats().pending)
            assertEquals(0, source.stats().handles)
        }
    }

    @Test
    fun `unload releases the handle and unknown handles are ignored`() {
        val coord = CellCoord(2, -2)
        OcpkCellSource.fromBytes(packBytes(listOf(CellPackEntry(coord, 0, payload(coord, 0))))).use { source ->
            source.requestLoad(coord, 0)
            val completed = assertIs<CellSourceResult.Completed>(source.pollResults().single())
            val resident = ResidentCell(coord, 0, completed.handle, pinned = false)

            source.unload(resident)
            assertNull(source.cell(completed.handle))
            assertEquals(0, source.stats().handles)
            assertEquals(1, source.stats().unloaded)

            source.unload(resident)
            assertEquals(1, source.stats().ignoredUnloads)
        }
    }

    @Test
    fun `repeated request poll unload cycles leave no handles`() {
        val coord = CellCoord(0, 0)
        val directory = testDirectory("source-repeat")
        val path = directory.resolve("cells.ocpk")
        OcpkCellPackWriter(listOf(CellPackEntry(coord, 0, payload(coord, 0)))).write(path)

        OcpkCellSource.open(path).use { source ->
            repeat(50) {
                source.requestLoad(coord, 0)
                val completed = assertIs<CellSourceResult.Completed>(source.pollResults(1).single())
                source.unload(ResidentCell(coord, 0, completed.handle, pinned = false))
                assertEquals(0, source.stats().handles)
                assertEquals(0, source.stats().pending)
            }
            assertEquals(OcpkCellSourceStats(requested = 50, completed = 50, unloaded = 50), source.stats())
        }

        // On Windows an open FileChannel would keep the pack locked; deletion proves it is closed.
        Files.delete(path)
        assertTrue(Files.notExists(path))
        sourceClosedTwiceIsSafe()
    }

    @Test
    fun `request after close is rejected`() {
        val source = OcpkCellSource.fromBytes(packBytes(emptyList()))
        source.close()
        assertFailsWith<IllegalStateException> {
            source.requestLoad(CellCoord(0, 0), 0)
        }
    }

    @Test
    fun `reader io failure is reported as a failed result instead of throwing`() {
        val coord = CellCoord(0, 0)
        val directory = testDirectory("source-io-failure")
        val path = directory.resolve("cells.ocpk")
        OcpkCellPackWriter(listOf(CellPackEntry(coord, 0, payload(coord, 0)))).write(path)

        val reader = AssetPackReader.open(path)
        OcpkCellSource(reader).use { source ->
            source.requestLoad(coord, 0)
            // Caller-owned reader: closing the underlying channel makes the pending read fail with
            // an IOException rather than an AssetPackException.
            reader.close()

            val failed = assertIs<CellSourceResult.Failed>(source.pollResults(1).single())
            assertTrue(failed.reason.contains("unreadable"), failed.reason)
            assertEquals(1, source.stats().failed)
            assertEquals(0, source.stats().handles)
        }
    }

    @Test
    fun `close clears pending requests and loaded handles`() {
        val coord = CellCoord(0, 0)
        val source = OcpkCellSource.fromBytes(
            packBytes(
                listOf(
                    CellPackEntry(coord, 0, payload(coord, 0)),
                    CellPackEntry(CellCoord(1, 0), 0, payload(CellCoord(1, 0), 0)),
                ),
            ),
        )
        source.requestLoad(coord, 0)
        source.requestLoad(CellCoord(1, 0), 0)
        val completed = assertIs<CellSourceResult.Completed>(source.pollResults(1).single())
        assertTrue(source.cell(completed.handle) != null)
        assertEquals(1, source.stats().pending)
        assertEquals(1, source.stats().handles)

        source.close()

        assertEquals(0, source.stats().pending)
        assertEquals(0, source.stats().handles)
        assertNull(source.cell(completed.handle))
    }

    private fun sourceClosedTwiceIsSafe() {
        val source = OcpkCellSource.fromBytes(packBytes(emptyList()))
        source.close()
        source.close()
    }

    private fun packBytes(entries: List<CellPackEntry>): ByteArray =
        OcpkCellPackWriter(entries).toByteArray()
}
