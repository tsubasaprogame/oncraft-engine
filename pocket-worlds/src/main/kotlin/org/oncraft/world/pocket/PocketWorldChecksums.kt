package org.oncraft.world.pocket

import java.nio.ByteBuffer
import java.security.MessageDigest
import org.oncraft.world.db.CellRecord
import org.oncraft.world.db.CommandRecord
import org.oncraft.world.db.WorldSnapshotRecord

/**
 * Deterministic logical checksums of one pocket world.
 *
 * These are SHA-256 digests of ordered logical content, never of the SQLite file bytes. Two
 * databases with identical worlds, snapshots, cells and commands therefore produce the same values
 * on every machine and after any reopen, independent of page layout or WAL timing.
 */
data class PocketWorldChecksums(
    val snapshotSha256: String,
    val cellSha256: String,
    val commandSha256: String,
    val worldSha256: String,
) {

    fun toText(): String = buildString {
        append("snapshot-sha256=").append(snapshotSha256).append('\n')
        append("cell-sha256=").append(cellSha256).append('\n')
        append("command-sha256=").append(commandSha256).append('\n')
        append("world-sha256=").append(worldSha256)
    }

    companion object {
        internal fun compute(
            meta: PocketWorldMeta,
            snapshots: List<WorldSnapshotRecord>,
            cells: List<CellRecord>,
            commands: List<CommandRecord>,
        ): PocketWorldChecksums {
            val snapshotDigest = DigestBuilder()
            for (snapshot in snapshots) {
                snapshotDigest.text(snapshot.worldId)
                snapshotDigest.long(snapshot.tick)
                snapshotDigest.text(snapshot.format)
                snapshotDigest.text(snapshot.payload)
            }

            val cellDigest = DigestBuilder()
            for (cell in cells) {
                cellDigest.long(cell.cellX)
                cellDigest.long(cell.cellZ)
                cellDigest.int(cell.lod)
                cellDigest.long(cell.updatedTick)
                cellDigest.bytes(cell.payload)
            }

            val commandDigest = DigestBuilder()
            for (command in commands) {
                commandDigest.long(command.tick)
                commandDigest.long(command.sequence)
                commandDigest.bytes(command.payload)
            }

            val worldDigest = DigestBuilder()
            worldDigest.text(meta.id.value)
            worldDigest.text(meta.name)
            worldDigest.long(meta.seed)
            worldDigest.long(meta.createdTick)
            for ((key, value) in meta.metadata.toSortedMap()) {
                worldDigest.text(key)
                worldDigest.text(value)
            }
            for (snapshot in snapshots) {
                worldDigest.text(snapshot.worldId)
                worldDigest.long(snapshot.tick)
                worldDigest.text(snapshot.format)
                worldDigest.text(snapshot.payload)
            }
            for (cell in cells) {
                worldDigest.long(cell.cellX)
                worldDigest.long(cell.cellZ)
                worldDigest.int(cell.lod)
                worldDigest.long(cell.updatedTick)
                worldDigest.bytes(cell.payload)
            }
            for (command in commands) {
                worldDigest.long(command.tick)
                worldDigest.long(command.sequence)
                worldDigest.bytes(command.payload)
            }

            return PocketWorldChecksums(
                snapshotSha256 = snapshotDigest.hex(),
                cellSha256 = cellDigest.hex(),
                commandSha256 = commandDigest.hex(),
                worldSha256 = worldDigest.hex(),
            )
        }
    }
}

private class DigestBuilder {
    private val digest = MessageDigest.getInstance("SHA-256")

    fun text(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
        digest.update(bytes)
    }

    fun int(value: Int) {
        digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value).array())
    }

    fun long(value: Long) {
        digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(value).array())
    }

    fun bytes(value: ByteArray) {
        digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value.size).array())
        digest.update(value)
    }

    fun hex(): String {
        val bytes = digest.digest()
        val chars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for ((index, byte) in bytes.withIndex()) {
            val value = byte.toInt() and 0xFF
            chars[index * 2] = digits[value ushr 4]
            chars[index * 2 + 1] = digits[value and 0x0F]
        }
        return String(chars)
    }
}
