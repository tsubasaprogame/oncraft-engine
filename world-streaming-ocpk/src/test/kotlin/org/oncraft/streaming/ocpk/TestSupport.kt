package org.oncraft.streaming.ocpk

import org.oncraft.streaming.CellCoord
import java.nio.file.Files
import java.nio.file.Path

/** Creates a clean directory under the module `build/` tree, never the system temp directory. */
internal fun testDirectory(name: String): Path {
    val root = Path.of("build", "tmp", "world-streaming-ocpk-tests")
    val directory = root.resolve(name)
    if (Files.exists(directory)) {
        check(directory.toFile().deleteRecursively()) {
            "cannot delete old test directory $directory"
        }
    }
    Files.createDirectories(directory)
    return directory
}

internal fun payload(
    coord: CellCoord,
    lod: Int,
    assets: List<String> = listOf("cells/${coord.x}/${coord.z}/terrain"),
): CellPayload = CellPayload(
    cellX = coord.x,
    cellZ = coord.z,
    lod = lod,
    assets = assets,
    metadata = mapOf("lod" to lod.toString()),
)
