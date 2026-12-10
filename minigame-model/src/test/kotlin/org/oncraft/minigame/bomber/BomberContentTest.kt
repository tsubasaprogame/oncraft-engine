package org.oncraft.minigame.bomber

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.oncraft.minigame.model.MinigameOutcome

/**
 * Реальный конфиг «Бомбера» из `content/minigames/bomber.json`.
 *
 * Единичные тесты собирают конфиг в коде — этот читает файл с диска.
 * Так ловится расхождение между тем, что задумано в данных, и тем,
 * что умеет разбирать модель.
 */
class BomberContentTest {

    private fun load(): BomberConfig {
        val file = projectRoot().resolve("content/minigames/bomber.json")
        assumeTrue(Files.exists(file), "Missing private content fixture: $file")
        assertTrue(Files.exists(file), "Ожидался content/minigames/bomber.json")
        val mapper = ObjectMapper()
            .registerModule(KotlinModule.Builder().build())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        return mapper.readValue(Files.readString(file, Charsets.UTF_8), BomberConfig::class.java)
    }

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    @Test
    fun `content config loads`() {
        val config = load()

        assertEquals(4, config.width)
        assertEquals(3, config.height)
        assertEquals(8, config.ammo["poison"])
        assertEquals(3, config.ammo["seismic"])
        assertEquals(4, config.ammo["thermal"])
    }

    @Test
    fun `content wind bands match the SR2 table`() {
        val config = load()

        // SR2: 1-5 без сноса, 8-12 ровно один, 20+ два-три.
        assertEquals(0..0, config.driftFor(1))
        assertEquals(0..0, config.driftFor(5))
        assertEquals(1..1, config.driftFor(10))
        assertEquals(2..3, config.driftFor(25))
    }

    @Test
    fun `content hazard cell is honoured`() {
        val config = load()

        assertTrue(config.isHazard(0, 2, "seismic"), "Сектор A3 сейсмическим = проигрыш")
        assertEquals(false, config.isHazard(0, 2, "poison"), "Другой тип урона безопасен")
    }

    @Test
    fun `content ammo covers the whole grid`() {
        // Игра должна быть проходима в принципе: суммарного боезапаса
        // хватает на все секторы карты.
        val config = load()
        val cells = config.width * config.height
        val ammo = config.ammo.values.sum()

        assertTrue(
            ammo >= cells,
            "Боезапас $ammo меньше числа секторов $cells — конфиг непроходим",
        )
    }

    @Test
    fun `game starts and is not finished`() {
        val config = load()
        val state = BomberGame.initial(config, seed = 12345L)

        assertEquals(null, BomberGame.outcome(state, config))
        assertTrue(BomberGame.legalMoves(state, config).isNotEmpty())
        assertNotNull(BomberGame.legalMoves(state, config).firstOrNull { it is BomberMove.Shoot })
    }

    @Test
    fun `hazard shot on the real grid loses`() {
        val config = load()
        // Старт (0,0): доехать до (0,2) нечем без топлива, поэтому
        // проверяем правило на состоянии, поставленном в hazard.
        val state = BomberGame.initial(config, seed = 1L).copy(x = 0, y = 2)

        val after = BomberGame.apply(state, BomberMove.Shoot("seismic"), config)

        assertEquals(MinigameOutcome.Lose, BomberGame.outcome(after, config))
    }
}
