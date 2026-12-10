package org.oncraft.card

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.oncraft.procgen.SeededRandom

/**
 * Guards the card determinism contract at the source level and by repeating a whole scenario.
 * Test code may use JUnit and filesystem facilities freely; only `src/main/kotlin` is scanned.
 */
class CardDeterminismRulesTest {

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
        "java.util.HashMap",
        "java.util.HashSet",
        "parallelStream",
    )

    @Test
    fun `production sources contain no platform randomness clock or hash-order sources`() {
        val root = projectRoot()
        val sourceDir = File(root, "card-core/src/main/kotlin")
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
            "Forbidden determinism-sensitive token in card-core:\n" +
                violations.joinToString("\n"),
        )
    }

    @Test
    fun `repeated identical operations with the same seed produce identical snapshots and events`() {
        val first = scenario()
        val second = scenario()

        assertEquals(first.first, second.first)
        assertEquals(first.second, second.second)
        assertTrue(first.second.isNotEmpty())
    }

    private fun scenario(): Pair<String, List<CardEvent>> {
        val table = CardTable.create(
            listOf("p"),
            CardTableConfig(emptyLibraryBehavior = EmptyLibraryBehavior.RESHUFFLE_DISCARD),
        )
        val ids = table.addNames("p", listOf("a", "b", "c", "d", "e"))
        table.shuffleLibrary("p", SeededRandom(99L))
        table.draw("p", 2, SeededRandom(99L))
        table.mill("p", 1)
        table.moveCard(ids[2], ZoneId.DISCARD)
        table.addNames("p", listOf("f"), ZoneId.HAND)
        return table.debugSnapshot().toText() to table.drainEvents()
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
