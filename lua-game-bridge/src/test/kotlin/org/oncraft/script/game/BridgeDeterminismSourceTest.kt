package org.oncraft.script.game

import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * Structural guard: the bridge must not introduce a wall clock, RNG or thread into the
 * deterministic tick path. The demo script string lives under `src/main`, so this also catches a
 * fixture that reads forbidden globals through Kotlin.
 */
class BridgeDeterminismSourceTest {

    private val forbidden = listOf(
        "System.currentTimeMillis",
        "System.nanoTime",
        "Instant.now",
        "LocalDateTime.now",
        "kotlin.random",
        "java.util.Random",
        "Random.Default",
        "Thread.sleep",
        "Math.random",
        "parallelStream",
    )

    @Test
    fun `bridge production sources contain no wall clock rng or threads`() {
        val sourceDir = File(projectRoot(), "lua-game-bridge/src/main/kotlin/org/oncraft/script/game")
        assertTrue(sourceDir.isDirectory, "missing bridge source directory: $sourceDir")

        val violations = mutableListOf<String>()
        sourceDir.walkTopDown()
            .filter { file -> file.isFile && file.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { index, line ->
                    val trimmed = line.trimStart()
                    val isComment = trimmed.startsWith("//") ||
                        trimmed.startsWith("*") ||
                        trimmed.startsWith("/*")
                    if (isComment) return@forEachIndexed
                    forbidden.forEach { token ->
                        if (line.contains(token)) {
                            violations += "${file.name}:${index + 1}: $line"
                        }
                    }
                }
            }

        assertTrue(
            violations.isEmpty(),
            "non-deterministic token in bridge sources:\n${violations.joinToString("\n")}",
        )
    }

    private fun projectRoot(): File {
        var directory = File(".").canonicalFile
        while (true) {
            if (File(directory, "settings.gradle.kts").isFile) return directory
            directory = directory.parentFile ?: error("cannot locate project root")
        }
    }
}
