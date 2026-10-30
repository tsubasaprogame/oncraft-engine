package org.oncraft.arch

import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * TD-6c: правила слоёв и детерминизма.
 * Проверяет исходники через текстовый анализ — быстрая замена detekt.
 */
class LayerRulesTest {

    private val projectRoot: File = File(".").canonicalFile
        .let { root ->
            // Если запускаем из :core, поднимаемся на уровень вверх
            val candidate = root.parentFile
            if (File(candidate, "settings.gradle.kts").exists()) candidate else root
        }

    @Test
    fun `slices-domain must not import UI`() {
        checkNoImports(
            moduleDir = "slices-domain",
            forbidden = listOf(
                "org.oncraft.ui.",
                "androidx.compose.",
            ),
            reason = "Domain не знает про UI (правило 2 TD-6c)",
        )
    }

    @Test
    fun `slices-session must not import UI`() {
        checkNoImports(
            moduleDir = "slices-session",
            forbidden = listOf(
                "org.oncraft.ui.",
                "androidx.compose.",
            ),
            reason = "Session не знает про UI",
        )
    }

    @Test
    fun `slices-registry must not import UI`() {
        checkNoImports(
            moduleDir = "slices-registry",
            forbidden = listOf("org.oncraft.ui.", "androidx.compose."),
            reason = "Registry не знает про UI",
        )
    }

    @Test
    fun `slices-content must not import UI`() {
        checkNoImports(
            moduleDir = "slices-content",
            forbidden = listOf("org.oncraft.ui."),
            reason = "Content не знает про UI",
        )
    }

    @Test
    fun `slices must not depend on ui modules in gradle`() {
        val checkMap = mapOf(
            "slices-content" to listOf(":ui-cli", ":ui-desktop", ":app"),
            "slices-registry" to listOf(":ui-cli", ":ui-desktop", ":app"),
            "slices-domain" to listOf(":ui-cli", ":ui-desktop", ":app"),
            "slices-player" to listOf(":ui-cli", ":ui-desktop"),
            "slices-session" to listOf(":ui-cli", ":ui-desktop"),
        )
        val violations = mutableListOf<String>()
        checkMap.forEach { (module, forbidden) ->
            val gradleFile = File(projectRoot, "$module/build.gradle.kts")
            if (!gradleFile.exists()) return@forEach
            val content = gradleFile.readText()
            forbidden.forEach { f ->
                if (content.contains("project(\"$f\")")) {
                    violations += "$module depends on $f"
                }
            }
        }
        assertTrue(
            violations.isEmpty(),
            "Слои нарушены в .gradle.kts:\n${violations.joinToString("\n")}",
        )
    }

    @Test
    fun `combat-ai-flight must not use non-deterministic math`() {
        val modules = listOf("combat-engine", "combat-model", "flight-engine")
        val forbidden = listOf(
            "Math.sin", "Math.cos", "Math.tan", "Math.atan2",
            "Math.exp", "Math.log", "Math.pow",
            "System.nanoTime", "System.currentTimeMillis",
            "Instant.now",
            "HashMap(", "HashSet(",
            "parallelStream",
        )
        for (m in modules) {
            checkNoOccurrences(
                moduleDir = m,
                forbidden = forbidden,
                reason = "Правило 27.5: детерминизм в combat/AI/flight",
            )
        }
    }

    /**
     * ACTIVITY Фаза 5: мини-игры — соседний слой, а не часть квест-движка.
     *
     * Если мини-игра начнёт импортировать `:activity-model`, то правила
     * игры протекут в модель квеста, и `ActivityEngine` обрастёт боевой
     * логикой, физикой и карточными правилами. Если потянет UI — её нельзя
     * будет прогнать в тесте без Compose.
     */
    @Test
    fun `minigame-model must not import activity or UI`() {
        checkNoImports(
            moduleDir = "minigame-model",
            forbidden = listOf(
                "org.oncraft.ui.",
                "androidx.compose.",
                "org.oncraft.activity.",
            ),
            reason = "Мини-игра — чистый слой: ни UI, ни activity-model",
        )
    }

    /**
     * ACTIVITY Фаза 5: квест-движок не должен знать конкретные мини-игры.
     *
     * Он видит только `MinigameOutcome`; знание о «Бомбере» здесь означало бы,
     * что новая игра требует правки движка.
     */
    @Test
    fun `activity-model must not import concrete minigames`() {
        checkNoImports(
            moduleDir = "activity-model",
            forbidden = listOf(
                "org.oncraft.minigame.bomber.",
                "org.oncraft.minigame.citadels.",
            ),
            reason = "Модель квеста не знает о конкретных мини-играх",
        )
    }

    @Test
    fun `render-api must stay independent from UI renderer and domain`() {
        checkNoImports(
            moduleDir = "render-api",
            forbidden = listOf(
                "org.oncraft.ui.",
                "androidx.compose.",
                "org.lwjgl.",
                "org.oncraft.app.",
                "org.oncraft.system.",
                "org.oncraft.space.",
                "org.oncraft.ship.",
            ),
            reason = "Transport DTO не зависят от UI, LWJGL и домена",
        )
    }

    // === helpers ===

    private fun checkNoImports(
        moduleDir: String,
        forbidden: List<String>,
        reason: String,
        allowed: List<String> = emptyList(),
    ) {
        val srcDir = File(projectRoot, "$moduleDir/src/main/kotlin")
        if (!srcDir.exists()) return
        val violations = mutableListOf<String>()
        srcDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { i, line ->
                    if (!line.startsWith("import ")) return@forEachIndexed
                    // Проверяем allowed-импорты — пропускаем
                    if (allowed.any { line.trim().endsWith(it) }) return@forEachIndexed
                    forbidden.forEach { f ->
                        if (line.contains(f)) {
                            violations += "${file.relativeTo(projectRoot)}:${i + 1}: $line"
                        }
                    }
                }
            }
        assertTrue(
            violations.isEmpty(),
            "Нарушено: $reason\n${violations.joinToString("\n")}",
        )
    }

    private fun checkNoOccurrences(
        moduleDir: String,
        forbidden: List<String>,
        reason: String,
    ) {
        val srcDir = File(projectRoot, "$moduleDir/src/main/kotlin")
        if (!srcDir.exists()) return
        val violations = mutableListOf<String>()
        srcDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { i, line ->
                    if (line.trimStart().startsWith("//") ||
                        line.trimStart().startsWith("*")) return@forEachIndexed
                    forbidden.forEach { f ->
                        if (line.contains(f)) {
                            violations += "${file.relativeTo(projectRoot)}:${i + 1}: $line"
                        }
                    }
                }
            }
        assertTrue(
            violations.isEmpty(),
            "Нарушено: $reason\n${violations.joinToString("\n")}",
        )
    }
}
