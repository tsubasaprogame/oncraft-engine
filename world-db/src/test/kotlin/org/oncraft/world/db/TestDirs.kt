package org.oncraft.world.db

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Test-only directory helper.
 *
 * The project environment blocks `%TEMP%`, so tests keep their scratch files under the module
 * build directory: `world-db/build/.run/world-db-tests/`.
 */
object TestDirs {

    private val root: Path by lazy {
        val base = Paths.get(System.getProperty("user.dir"))
            .resolve("build")
            .resolve(".run")
            .resolve("world-db-tests")
        Files.createDirectories(base)
    }

    fun create(prefix: String): Path = Files.createTempDirectory(root, prefix)
}
