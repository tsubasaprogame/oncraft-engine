package org.oncraft.streaming.ocpk.demo

import org.oncraft.streaming.CellCoord
import org.oncraft.streaming.ocpk.CellPackEntry
import org.oncraft.streaming.ocpk.CellPayload
import org.oncraft.streaming.ocpk.OcpkCellPackWriter
import java.nio.file.Path

/**
 * Deterministic demo/fixture content for the OCPK cell-pack convention.
 *
 * A grid of `size x size` cells centred on `(0, 0)` is produced for every requested LOD. Sizes are
 * odd so the centre is unambiguous. Coordinates and LOD 0/1 are the only inputs; there is no RNG,
 * clock or filesystem-dependent content.
 */
object CellPackFixture {

    val DEFAULT_LODS: IntRange = 0..1

    fun gridEntries(
        gridCells: Int,
        lods: IntRange = DEFAULT_LODS,
    ): List<CellPackEntry> {
        require(gridCells >= 1) { "gridCells must be at least 1: $gridCells" }
        require(gridCells % 2 == 1) { "gridCells must be odd: $gridCells" }
        require(!lods.isEmpty()) { "lods must not be empty" }
        require(lods.first >= 0) { "LODs must be non-negative: $lods" }

        val radius = gridCells / 2
        val entries = ArrayList<CellPackEntry>(gridCells * gridCells * lods.count())
        for (x in -radius..radius) {
            for (z in -radius..radius) {
                for (lod in lods) {
                    val coord = CellCoord(x.toLong(), z.toLong())
                    entries += CellPackEntry(coord, lod, payload(coord, lod))
                }
            }
        }
        return entries
    }

    fun payload(coord: CellCoord, lod: Int): CellPayload = CellPayload(
        cellX = coord.x,
        cellZ = coord.z,
        lod = lod,
        assets = listOf(
            "cells/${coord.x}/${coord.z}/lod$lod/terrain",
            "cells/${coord.x}/${coord.z}/lod$lod/props",
        ),
        metadata = mapOf(
            "lod" to lod.toString(),
            "source" to "world-streaming-ocpk-demo",
        ),
    )

    fun writePack(
        path: Path,
        gridCells: Int,
        lods: IntRange = DEFAULT_LODS,
    ): Path = OcpkCellPackWriter(gridEntries(gridCells, lods)).write(path)
}
