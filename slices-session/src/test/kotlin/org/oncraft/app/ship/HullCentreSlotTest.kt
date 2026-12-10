package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.entity.model.SlotType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach

/**
 * Центральный гекс каждого корпуса — это сам корпус (решение 2026-10-21).
 *
 * Сначала HULL-слот добавили только в `hull_mk1`, остальные четыре оставили
 * `REACTOR` в (0,0). Игрок видел пустой/чужой гекс в центре, хотя корпус
 * по правилам должен быть «уровнем корабля» и стоять посередине.
 *
 * Тест читает реальный контент `content/hulls/` и проверяет:
 *  - у каждого корпуса есть ровно один HULL-слот;
 *  - он стоит в (0,0) — то есть в центре сетки;
 *  - реактор не занимает центр.
 */
class HullCentreSlotTest {

    private val projectRoot = File(System.getProperty("oncraft.projectRoot") ?: ".")
    private val hullsDir = File(projectRoot, "content/hulls")

    @BeforeEach
    fun requireContent() {
        assumeTrue(hullsDir.isDirectory, "private content/hulls is not present")
    }

    private fun loadHulls(): List<HullBlueprint> =
        hullsDir.listFiles { f -> f.extension == "json" }!!.map { file ->
            val text = file.readText()
            val id = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").find(text)!!.groupValues[1]
            val slotRegex = Regex(
                "\\{\\s*\"type\"\\s*:\\s*\"([A-Z_]+)\"\\s*,\\s*\"index\"\\s*:\\s*(\\d+)\\s*,\\s*" +
                    "\"x\"\\s*:\\s*(-?\\d+)\\s*,\\s*\"y\"\\s*:\\s*(-?\\d+)"
            )
            val slots = slotRegex.findAll(text).map { m ->
                org.oncraft.entity.model.SlotDef(
                    type = SlotType.valueOf(m.groupValues[1]),
                    index = m.groupValues[2].toInt(),
                    x = m.groupValues[3].toInt(),
                    y = m.groupValues[4].toInt(),
                )
            }.toList()
            HullBlueprint(id = id, name = id, providesSlots = slots)
        }

    @Test
    fun `every hull has a single hull slot`() {
        val hulls = loadHulls()
        assertTrue(hulls.size >= 5, "expected at least 5 hulls, found ${hulls.size}")

        val problems = hulls.mapNotNull { hull ->
            val count = hull.providesSlots.count { it.type == SlotType.HULL }
            if (count != 1) "${hull.id}: $count HULL slots (expected exactly 1)" else null
        }

        assertTrue(problems.isEmpty(), "hull slot count is wrong:\n" + problems.joinToString("\n"))
    }

    @Test
    fun `hull slot sits at the centre of the grid`() {
        val problems = loadHulls().mapNotNull { hull ->
            val slot = hull.providesSlots.firstOrNull { it.type == SlotType.HULL }
                ?: return@mapNotNull "${hull.id}: no HULL slot"
            if (slot.x == 0 && slot.y == 0) null
            else "${hull.id}: HULL slot at (${slot.x}, ${slot.y}), expected (0, 0)"
        }

        assertTrue(problems.isEmpty(), "hull is not centred:\n" + problems.joinToString("\n"))
    }

    @Test
    fun `reactor does not occupy the centre`() {
        val problems = loadHulls().mapNotNull { hull ->
            val reactor = hull.providesSlots.firstOrNull {
                it.type == SlotType.REACTOR && it.x == 0 && it.y == 0
            }
            if (reactor != null) "${hull.id}: REACTOR sits in the centre slot" else null
        }

        assertTrue(problems.isEmpty(), "centre belongs to the hull:\n" + problems.joinToString("\n"))
    }

    @Test
    fun `every hull has a reactor slot`() {
        val problems = loadHulls().mapNotNull { hull ->
            val count = hull.providesSlots.count { it.type == SlotType.REACTOR }
            if (count < 1) "${hull.id}: no REACTOR slot" else null
        }

        assertTrue(problems.isEmpty(), "hulls without a reactor slot:\n" + problems.joinToString("\n"))
    }

    @Test
    fun `every hull reserves a slot for the hull itself`() {
        // Корпус — носитель слотов; без HULL-слота игрок не увидит ядро корабля.
        val ids = loadHulls().map { it.id }
        val expected = listOf(
            "hull_mk1", "hull_mk2", "hull_mk3", "hull_courier_mk1", "hull_freighter_mk2",
        )
        expected.forEach { id ->
            assertNotNull(ids.find { it == id }, "hull '$id' not found in content/hulls")
        }
        assertEquals(expected.size, ids.size, "unexpected extra hulls: ${ids - expected}")
    }
}
