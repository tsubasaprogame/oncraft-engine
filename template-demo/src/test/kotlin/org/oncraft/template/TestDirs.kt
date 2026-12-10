package org.oncraft.template

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** Test scratch files live under the module build directory, never under a system temp dir. */
object TestDirs {
    private val root: Path by lazy {
        val base = Paths.get(System.getProperty("user.dir"))
            .resolve("build")
            .resolve(".run")
            .resolve("template-tests")
        Files.createDirectories(base)
    }

    fun database(name: String): Path = root.resolve("$name.db")

    fun deleteDatabase(path: Path) {
        val absolute = path.toAbsolutePath().normalize()
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            runCatching { Files.deleteIfExists(Paths.get(absolute.toString() + suffix)) }
        }
    }
}
