package org.oncraft.procgen

import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * Guards the procgen determinism contract at the source level: production code must not use a
 * platform random source, a clock or hash-order iteration. The test intentionally scans only
 * `src/main/kotlin`; test code may use JUnit facilities freely.
 */
class DeterminismRulesTest {

    private val forbidden = listOf(
        "kotlin.random",
        "java.util.Random",
        "Math.random",
        "ThreadLocalRandom",
        "SecureRandom",
        "System.nanoTime",
        "System.currentTimeMillis",
        "Instant.now",
        "LocalDateTime.now",
        "LocalDate.now",
        "Clock.system",
        "UUID.randomUUID",
        "HashMap(",
        "HashSet(",
        "parallelStream",
    )

    @Test
    fun `production sources contain no platform randomness clock or hash-order iteration`() {
        val root = projectRoot()
        val sourceDir = File(root, "procgen/src/main/kotlin")
        assertTrue(sourceDir.isDirectory, "missing $sourceDir")

        val violations = mutableListOf<String>()
        sourceDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { index, line ->
                    val code = line.trimStart()
                    if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")) {
                        return@forEachIndexed
                    }
                    forbidden.forEach { token ->
                        if (line.contains(token)) {
                            violations += "${file.relativeTo(root)}:${index + 1}: $line"
                        }
                    }
                }
            }
        assertTrue(
            violations.isEmpty(),
            "Forbidden determinism-sensitive token in procgen:\n" +
                violations.joinToString("\n"),
        )
    }

    @Test
    fun `repeated generation has no observable random or clock input`() {
        val config = DungeonConfig(
            width = 18,
            height = 12,
            roomAttempts = 40,
            roomMinSize = 3,
            roomMaxSize = 6,
            seed = 20261210L,
        )
        val snapshots = List(5) { DungeonGenerator.generate(config).ascii() }
        assertTrue(snapshots.distinct().size == 1, "generation must be stable across repeats")
    }

    private fun projectRoot(): File {
        var candidate: File? = File(".").canonicalFile
        while (candidate != null) {
            if (File(candidate, "settings.gradle.kts").isFile) return candidate
            candidate = candidate.parentFile
        }
        error("Could not locate project root from ${File(".").canonicalPath}")
    }
}
