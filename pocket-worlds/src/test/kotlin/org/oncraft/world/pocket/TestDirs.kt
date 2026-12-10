package org.oncraft.world.pocket

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Test-only directory helper.
 *
 * Scratch files live under `pocket-worlds/build/.run/pocket-worlds-tests/`, never under `%TEMP%`.
 */
object TestDirs {

    private val root: Path by lazy {
        val base = Paths.get(System.getProperty("user.dir"))
            .resolve("build")
            .resolve(".run")
            .resolve("pocket-worlds-tests")
        Files.createDirectories(base)
    }

    fun create(prefix: String): Path = Files.createTempDirectory(root, prefix)

    fun databasePath(prefix: String): Path = create(prefix).resolve("world.db")
}
