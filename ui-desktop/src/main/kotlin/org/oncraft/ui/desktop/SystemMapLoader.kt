package org.oncraft.ui.desktop

import org.oncraft.app.source.FileSystemMapSource
import org.oncraft.core.errors.Result
import org.oncraft.space.model.StarSystem
import java.nio.file.Files
import java.nio.file.Paths

object SystemMapLoader {

    private val candidates = listOf(
        Paths.get("../content/systems"),
        Paths.get("content/systems"),
        Paths.get("../../content/systems")
    )

    private val source: FileSystemMapSource? by lazy {
        val dir = candidates.firstOrNull { Files.exists(it) } ?: return@lazy null
        FileSystemMapSource(dir)
    }

    fun load(systemId: String): StarSystem? {
        val src = source ?: run {
            System.err.println("[SystemMapLoader] content/systems not found in any candidate")
            return null
        }
        return when (val r = src.load(systemId)) {
            is Result.Success -> r.value
            is Result.Failure -> {
                System.err.println("[SystemMapLoader] $systemId: ${r.error.message}")
                null
            }
        }
    }
}
