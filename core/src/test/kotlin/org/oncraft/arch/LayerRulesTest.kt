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

    @Test
    fun `physics module is registered and has no production dependencies`() {
        val settings = File(projectRoot, "settings.gradle.kts").readText()
        assertTrue(
            Regex("include\\(\\s*\":physics\"\\s*\\)").containsMatchIn(settings),
            "Модуль :physics должен быть зарегистрирован",
        )

        val buildFile = File(projectRoot, "physics/build.gradle.kts")
        assertTrue(buildFile.isFile, "Отсутствует physics/build.gradle.kts")
        val productionDependencies = buildFile.readLines().filter { line ->
            val declaration = line.trimStart()
            listOf("api(", "implementation(", "compileOnly(", "runtimeOnly(")
                .any { declaration.startsWith(it) }
        }
        assertTrue(
            productionDependencies.isEmpty(),
            ":physics не должен иметь production-зависимостей:\n" +
                productionDependencies.joinToString("\n"),
        )
    }

    @Test
    fun `physics must stay deterministic and independent from game and UI layers`() {
        checkNoImports(
            moduleDir = "physics",
            forbidden = listOf(
                "org.oncraft.ui.",
                "org.oncraft.activity.",
                "org.oncraft.ship.",
                "org.oncraft.flight.",
                "androidx.compose.",
                "org.lwjgl.",
            ),
            reason = "Universal physics не зависит от UI, Activity и игровых адаптеров",
        )
        checkNoOccurrences(
            moduleDir = "physics",
            forbidden = listOf(
                "System.nanoTime", "System.currentTimeMillis", "Instant.now",
                "HashMap(", "HashSet(", "parallelStream",
                "java.util.Random", "kotlin.random.",
            ),
            reason = "Physics не использует wall clock, hash-order или внутренний RNG",
        )

        val sourceDir = File(projectRoot, "physics/src/main/kotlin")
        if (!sourceDir.exists()) return
        val violations = mutableListOf<String>()
        sourceDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { index, line ->
                    val code = line.replace("StrictMath.", "")
                    if (Regex("(?<![A-Za-z0-9_])Math\\.").containsMatchIn(code) ||
                        code.contains("kotlin.math.") ||
                        (file.name != "PhysicsMath.kt" && line.contains("StrictMath."))
                    ) {
                        violations += "${file.relativeTo(projectRoot)}:${index + 1}: $line"
                    }
                }
            }
        assertTrue(
            violations.isEmpty(),
            "StrictMath разрешён только в PhysicsMath:\n${violations.joinToString("\n")}",
        )
    }

    @Test
    fun `physics must not define genre-specific bodies`() {
        val forbiddenFiles = setOf(
            "ShipBody.kt", "VehicleBody.kt", "AsteroidBody.kt",
            "BulletBody.kt", "PlanetBody.kt",
        )
        val sourceDir = File(projectRoot, "physics/src/main/kotlin")
        if (!sourceDir.exists()) return
        val violations = sourceDir.walkTopDown()
            .filter { it.isFile && it.name in forbiddenFiles }
            .map { it.relativeTo(projectRoot).toString() }
            .toList()
        assertTrue(
            violations.isEmpty(),
            "Genre-specific телa не принадлежат universal physics:\n" +
                violations.joinToString("\n"),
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
