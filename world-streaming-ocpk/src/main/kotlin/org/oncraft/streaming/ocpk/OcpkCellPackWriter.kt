package org.oncraft.streaming.ocpk

import org.oncraft.asset.pipeline.AssetIdRules
import org.oncraft.asset.pipeline.AssetPackInput
import org.oncraft.asset.pipeline.AssetPackKind
import org.oncraft.asset.pipeline.AssetPackWriter
import org.oncraft.streaming.CellCoord
import java.nio.file.Path

/** One cell payload together with the coordinate and LOD it belongs to. */
data class CellPackEntry(
    val coord: CellCoord,
    val lod: Int,
    val payload: CellPayload,
) {
    init {
        if (lod < 0) throw CellPackFormatException("cell pack entry LOD must be non-negative: $lod")
        payload.requireMatches(coord, lod)
    }
}

/**
 * Builds a deterministic OCPK v1 pack of [CellPayload] entries.
 *
 * Each entry id follows [CellEntryId] (`cell/<x>/<z>/lod<lod>`) and stores the canonical
 * [CellPayloadJson] bytes as an OCPK `RAW` payload. Entries are sorted by their OCPK id
 * (unsigned UTF-8 bytes), which is also ASCII/natural order for this convention. Duplicate
 * coordinates/LODs are rejected here instead of surfacing later as an opaque OCPK duplicate-id
 * error.
 */
class OcpkCellPackWriter(entries: List<CellPackEntry>) {

    private val sorted: List<CellPackEntry>

    init {
        val ids = LinkedHashSet<String>()
        for (entry in entries) {
            val id = CellEntryId.format(entry.coord, entry.lod)
            if (!ids.add(id)) {
                throw CellPackFormatException("duplicate cell pack entry '$id'")
            }
        }
        sorted = entries.sortedWith { left, right ->
            AssetIdRules.compare(
                CellEntryId.format(left.coord, left.lod),
                CellEntryId.format(right.coord, right.lod),
            )
        }
    }

    /** Canonical OCPK inputs in pack-index order. */
    fun inputs(): List<AssetPackInput> = sorted.map { entry ->
        AssetPackInput(
            id = CellEntryId.format(entry.coord, entry.lod),
            kind = AssetPackKind.RAW,
            bytes = CellPayloadJson.toBytes(entry.payload),
        )
    }

    /** Entry ids in pack-index order. */
    fun entryIds(): List<String> = sorted.map { CellEntryId.format(it.coord, it.lod) }

    /** Canonical pack bytes; the same entries always produce identical bytes. */
    fun toByteArray(): ByteArray = AssetPackWriter(inputs()).toByteArray()

    /** Atomically writes the canonical pack and returns the normalized path. */
    fun write(path: Path): Path = AssetPackWriter(inputs()).write(path)

    companion object {
        /** Convenience adapter for callers that keep `(coord, lod, payload)` triples. */
        fun fromCells(cells: List<Triple<CellCoord, Int, CellPayload>>): OcpkCellPackWriter =
            OcpkCellPackWriter(cells.map { CellPackEntry(it.first, it.second, it.third) })
    }
}
