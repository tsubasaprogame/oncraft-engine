package org.oncraft.ui.desktop.minigame

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 5: загрузка конфига мини-игры из `content/minigames/`.
 *
 * Проверяется на **реальном файле**: конфиг в коде мог бы разойтись
 * с тем, что лежит в контенте, и никто бы не заметил.
 */
class MinigameConfigLoaderTest {

    /**
     * Gradle запускает тесты из каталога модуля, а не корня проекта.
     * Ищем корень по `settings.gradle.kts` — как в остальных тестах контента.
     */
    private fun contentDir(): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile ?: error("project root not found")
        }
        return File(dir, "content/minigames")
    }

    @BeforeEach
    fun reset() = MinigameConfigLoader.clearCache()

    @Test
    fun `real bomber config loads`() {
        val config = MinigameConfigLoader.bomber("bomber", contentDir())

        assertNotNull(config, "content/minigames/bomber.json должен читаться")
        assertTrue(config!!.width > 0)
        assertTrue(config.height > 0)
        assertTrue(config.ammo.isNotEmpty())
    }

    @Test
    fun `null configId falls back to bomber`() {
        val config = MinigameConfigLoader.bomber(null, contentDir())
        assertNotNull(config, "Без configId игра берёт единственный встроенный конфиг")
    }

    @Test
    fun `missing file returns null instead of throwing`() {
        // Контент может ссылаться на игру, файла которой ещё нет:
        // это диагностика, а не падение квеста.
        val config = MinigameConfigLoader.bomber("no_such_game", contentDir())
        assertNull(config)
    }

    @Test
    fun `broken json returns null instead of throwing`() {
        val dir = kotlin.io.path.createTempDirectory("mg").toFile()
        try {
            File(dir, "broken.json").writeText("{ not json")
            assertNull(MinigameConfigLoader.bomber("broken", dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `config is cached between calls`() {
        // Экран читает конфиг на каждой рекомпозиции — парсить JSON каждый
        // кадр бессмысленно.
        val a = MinigameConfigLoader.bomber("bomber", contentDir())
        val b = MinigameConfigLoader.bomber("bomber", contentDir())

        assertTrue(a === b, "Повторный вызов должен вернуть тот же объект")
    }

    @Test
    fun `real config is playable`() {
        // Конфиг должен не только парситься, но и давать ходы:
        // иначе экран покажет пустую сетку без кнопок.
        val config = MinigameConfigLoader.bomber("bomber", contentDir())!!
        val state = MinigameSession.startBomber(config, "corelib", "accuse_butler_step")

        assertTrue(MinigameSession.movesFor(state, config).isNotEmpty())
        assertEquals(config.startX, state.x)
        assertEquals(config.startY, state.y)
    }

    @Test
    fun `same step gives a reproducible start on the real config`() {
        val config = MinigameConfigLoader.bomber("bomber", contentDir())!!
        val a = MinigameSession.startBomber(config, "corelib", "step")
        val b = MinigameSession.startBomber(config, "corelib", "step")

        assertEquals(a.windSpeed, b.windSpeed, "Ветер обязан быть воспроизводимым")
    }
}
