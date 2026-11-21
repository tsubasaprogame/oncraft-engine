package org.oncraft.app.slices.session

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Страж детерминизма игрового пути.
 *
 * ## Зачем тест читает исходники
 *
 * Обычный юнит-тест видит поведение, но не видит появления новой точки
 * недетерминизма: `Random.Default` внутри метода даёт зелёный тест и красный
 * реплей через час игры. Расхождение обнаруживается позже и стоит дороже
 * любой проверки, поэтому запрет проверяется статически, по тексту файлов.
 *
 * ## Что именно запрещено в `main` модулей ядра
 *
 * - `Random.Default` и голый `Random()` — источник без сида;
 * - `System.currentTimeMillis()` и `System.nanoTime()` — wall clock в логике;
 * - `UUID.randomUUID()` — случайный идентификатор в состоянии.
 *
 * Разрешено: `Random(<выражение>)` с явным сидом от `tick`, `id` или тика мира.
 *
 * ## Почему проверка идёт построчно с исключениями
 *
 * Часть вхождений законна и обоснована комментарием рядом: например, сид по
 * умолчанию для одиночной игры. Такие места перечислены явно, чтобы новое
 * нарушение нельзя было добавить молча.
 */
class DeterminismGuardTest {

    /** Модули, где детерминизм обязателен: от них зависит реплей и кооп. */
    private val guardedRoots = listOf(
        "slices-core/src/main",
        "slices-session/src/main",
        "slices-domain/src/main",
        "combat-engine/src/main",
        "combat-model/src/main",
        "activity-engine/src/main",
        "world-engine/src/main",
        "system-state/src/main",
        "event-model/src/main",
        "player-engine/src/main",
    )

    /**
     * Разрешённые вхождения: файл (суффикс пути) плюс подстрока строки.
     *
     * Каждое исключение обязано быть осознанным решением, а не «так исторически
     * сложилось»: при разборе нарушения сначала правят код, и только потом
     * трогают этот список.
     */
    private val allowed = listOf(
        // Сид мира по умолчанию для одиночной игры: часы допустимы только здесь,
        // и только если сид дальше пишется в сейв и в лог.
        "AppConfig.kt" to "System.currentTimeMillis()",
        // Устаревший метод помечен @Deprecated и оставлен ради перехода.
        "EventFactory.kt" to "System.currentTimeMillis()",
        // Фабрика событий: явно документированный отказ от wall clock.
        "EventFactory.kt" to "AtomicLong",
    )

    private fun projectRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        while (dir.parentFile != null) {
            if (File(dir, "settings.gradle.kts").exists()) return dir
            dir = dir.parentFile
        }
        return File(System.getProperty("user.dir"))
    }

    private fun kotlinFiles(root: File): List<File> =
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()

    private fun violations(pattern: Regex): List<String> {
        val base = projectRoot()
        val found = mutableListOf<String>()
        for (relative in guardedRoots) {
            val root = File(base, relative)
            if (!root.exists()) continue
            for (file in kotlinFiles(root)) {
                file.readLines().forEachIndexed { index, line ->
                    val code = line.trimStart()
                    // Комментарии и KDoc описывают запрет, а не нарушают его.
                    // Без этого фильтра тест падает на собственной документации.
                    if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")) {
                        return@forEachIndexed
                    }
                    if (!pattern.containsMatchIn(line)) return@forEachIndexed
                    val isAllowed = allowed.any { (suffix, sub) ->
                        file.path.endsWith(suffix) && line.contains(sub)
                    }
                    if (!isAllowed) {
                        val where = file.relativeTo(base).path
                        found += "$where:${index + 1}: ${line.trim()}"
                    }
                }
            }
        }
        return found
    }

    @Test
    fun `no unseeded random in the game path`() {
        val found = violations(Regex("""Random\.Default|(?<![\w.])Random\(\s*\)"""))
        assertTrue(
            found.isEmpty(),
            "Несеяный Random в игровом пути. Возьми сид от tick/id:\n" +
                found.joinToString("\n"),
        )
    }

    @Test
    fun `no wall clock in the game path`() {
        val found = violations(Regex("""System\.(currentTimeMillis|nanoTime)\("""))
        assertTrue(
            found.isEmpty(),
            "Wall clock в игровом пути ломает реплей. Нужен tick:\n" +
                found.joinToString("\n"),
        )
    }

    @Test
    fun `no random identity in the game path`() {
        val found = violations(Regex("""UUID\.randomUUID\("""))
        assertTrue(
            found.isEmpty(),
            "Случайный идентификатор в состоянии невоспроизводим:\n" +
                found.joinToString("\n"),
        )
    }
}
