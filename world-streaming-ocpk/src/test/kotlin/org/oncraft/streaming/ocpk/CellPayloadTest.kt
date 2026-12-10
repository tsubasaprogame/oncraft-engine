package org.oncraft.streaming.ocpk

import org.junit.jupiter.api.Test
import org.oncraft.streaming.CellCoord
import java.util.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CellPayloadTest {

    private val coord = CellCoord(-3, 8)

    @Test
    fun `canonical JSON round trips and sorts metadata keys`() {
        val bytes = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        val payload = CellPayload(
            cellX = coord.x,
            cellZ = coord.z,
            lod = 1,
            assets = listOf("cells/-3/8/terrain", "cells/-3/8/props"),
            bytes = bytes,
            metadata = linkedMapOf("z" to "last", "a" to "first"),
        )

        val json = CellPayloadJson.toJson(payload)
        assertTrue(json.startsWith("""{"format":"oncraft-cell-payload","version":1,"""))
        assertTrue(json.contains(""""metadata":{"a":"first","z":"last"}"""), json)
        assertFalse(json.contains("\n"), "canonical payload JSON must be compact")

        val reparsed = CellPayloadJson.fromJson(json)
        assertEquals(payload, reparsed)
        assertContentEquals(CellPayloadJson.toBytes(payload), CellPayloadJson.toBytes(reparsed))
    }

    @Test
    fun `optional fields are omitted from canonical JSON`() {
        val minimal = CellPayload(
            cellX = coord.x,
            cellZ = coord.z,
            lod = 0,
            assets = listOf("cells/-3/8/terrain"),
        )
        val json = CellPayloadJson.toJson(minimal)
        assertFalse(json.contains("\"bytes\""), json)
        assertFalse(json.contains("\"metadata\""), json)
        assertEquals(minimal, CellPayloadJson.fromBytes(CellPayloadJson.toBytes(minimal)))
    }

    @Test
    fun `rejects version format and type mismatches`() {
        val invalid = listOf(
            """{"format":"oncraft-cell-payload","version":2,"cellX":0,"cellZ":0,"lod":0,"assets":[]}""",
            """{"format":"other","version":1,"cellX":0,"cellZ":0,"lod":0,"assets":[]}""",
            """{"format":"oncraft-cell-payload","version":1,"cellZ":0,"lod":0,"assets":[]}""",
            """{"format":"oncraft-cell-payload","version":1,"cellX":"0","cellZ":0,"lod":0,"assets":[]}""",
            """{"format":"oncraft-cell-payload","version":1,"cellX":0,"cellZ":0,"lod":0}""",
            """{"format":"oncraft-cell-payload","version":1,"cellX":0,"cellZ":0,"lod":-1,"assets":[]}""",
            """{"format":"oncraft-cell-payload","version":1,"cellX":0,"cellZ":0,"lod":0,"assets":[1]}""",
            """{"format":"oncraft-cell-payload","version":1,"cellX":0,"cellZ":0,"lod":0,"assets":[],"metadata":{"a":1}}""",
            """{"format":"oncraft-cell-payload","version":1,"cellX":0,"cellZ":0,"lod":0,"assets":[],"bytes":"***"}""",
            """{"format":"oncraft-cell-payload","version":1,"cellX":0,"cellZ":0,"lod":0,"assets":[""]}""",
            "not json",
            "",
        )
        for (json in invalid) {
            assertFailsWith<CellPackFormatException>(json) {
                CellPayloadJson.fromJson(json)
            }
        }
    }

    @Test
    fun `rejects payload coordinates and LOD that do not match the entry`() {
        val payload = payload(coord, 1)
        payload.requireMatches(coord, 1)

        assertFailsWith<CellPackFormatException> {
            payload.requireMatches(CellCoord(coord.x + 1, coord.z), 1)
        }
        assertFailsWith<CellPackFormatException> {
            payload.requireMatches(coord, 0)
        }
    }

    @Test
    fun `constructor rejects non canonical base64 and invalid asset ids`() {
        assertFailsWith<CellPackFormatException> {
            CellPayload(cellX = 0, cellZ = 0, lod = 0, bytes = "***")
        }
        assertFailsWith<CellPackFormatException> {
            CellPayload(cellX = 0, cellZ = 0, lod = 0, bytes = "AQID====")
        }
        assertFailsWith<CellPackFormatException> {
            CellPayload(cellX = 0, cellZ = 0, lod = 0, assets = listOf(""))
        }
    }
}
