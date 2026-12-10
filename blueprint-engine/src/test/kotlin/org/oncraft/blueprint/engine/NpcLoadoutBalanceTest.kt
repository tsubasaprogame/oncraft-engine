package org.oncraft.blueprint.engine

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.SlotType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Баланс NPC-кораблей из `content/blueprints/`.
 *
 * Решение 2026-10-21: NPC собираются по образцу корабля игрока — полный комплект
 * под сетку корпуса, включая реактор. Реактор даёт `energyCapacity`, модули
 * тратят `energyCost`; если трат больше, оружие не работает и NPC бесполезен.
 *
 * Тест читает **реальные JSON-файлы** и проверяет энергобаланс каждого корабля.
 * Так сломанный контент ловится на сборке, а не в бою.
 */
class NpcLoadoutBalanceTest {

    private val projectRoot = File(
        System.getProperty("oncraft.projectRoot") ?: "."
    )
    private val modulesDir = File(projectRoot, "content/modules")
    private val blueprintsDir = File(projectRoot, "content/blueprints")

    @org.junit.jupiter.api.BeforeEach
    fun requireContent() {
        org.junit.jupiter.api.Assumptions.assumeTrue(
            modulesDir.isDirectory && blueprintsDir.isDirectory,
            "private content/modules or content/blueprints is not present",
        )
    }

    private fun loadModules(): Map<String, ModuleBlueprint> =
        modulesDir.listFiles { f -> f.extension == "json" }!!.associate { file ->
            val text = file.readText()
            val id = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").find(text)!!.groupValues[1]
            val type = Regex("\"type\"\\s*:\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1)
            val energyCost = Regex("\"energyCost\"\\s*:\\s*(\\d+)").find(text)
                ?.groupValues?.get(1)?.toInt() ?: 0
            val capacity = Regex("\"energyCapacity\"\\s*:\\s*(\\d+)").find(text)
                ?.groupValues?.get(1)?.toInt() ?: 0
            id to ModuleBlueprint(
                id = id,
                name = id,
                type = type?.let { SlotType.valueOf(it) } ?: SlotType.UTILITY,
                energyCost = energyCost,
                stats = if (capacity > 0) mapOf("energyCapacity" to capacity) else emptyMap(),
                weaponSpec = if (type == "WEAPON") {
                    org.oncraft.blueprint.model.WeaponSpec(damage = 5, range = 100)
                } else null,
            )
        }

    /** `ship.modules` конкретного блюпринта. */
    private fun loadNpcShipModules(): Map<String, List<String>> =
        blueprintsDir.listFiles { f -> f.extension == "json" }!!
            .filter { it.readText().contains("\"kind\": \"SHIP\"") }
            .associate { file ->
                val text = file.readText()
                val id = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").find(text)!!.groupValues[1]
                // Модули лежат в массиве внутри "ship" — берём первый "modules" блок.
                val modulesBlock = Regex("\"modules\"\\s*:\\s*\\[([^\\]]*)]", RegexOption.DOT_MATCHES_ALL)
                    .find(text)?.groupValues?.get(1) ?: ""
                val list = Regex("\"([^\"]+)\"").findAll(modulesBlock).map { it.groupValues[1] }.toList()
                id to list
            }

    private fun loadHullSlots(): Map<String, List<SlotType>> =
        File(projectRoot, "content/hulls").listFiles { f -> f.extension == "json" }!!.associate { file ->
            val text = file.readText()
            val id = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").find(text)!!.groupValues[1]
            val types = Regex("\"type\"\\s*:\\s*\"([A-Z_]+)\"").findAll(text)
                .map { SlotType.valueOf(it.groupValues[1]) }.toList()
            id to types
        }

    private fun hullIdOf(file: File): String? =
        Regex("\"hullId\"\\s*:\\s*\"([^\"]+)\"").find(file.readText())?.groupValues?.get(1)

    @Test
    fun `every npc ship fits its energy budget`() {
        val modules = loadModules()
        val ships = loadNpcShipModules()
        assertTrue(ships.isNotEmpty(), "no NPC ship blueprints found")

        val failures = mutableListOf<String>()
        blueprintsDir.listFiles { f -> f.extension == "json" }!!
            .filter { it.readText().contains("\"kind\": \"SHIP\"") }
            .forEach { file ->
                val id = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").find(file.readText())!!.groupValues[1]
                val ids = ships[id] ?: return@forEach
                var capacity = 0
                var cost = 0
                ids.forEach { moduleId ->
                    val m = modules[moduleId]
                    if (m == null) {
                        failures += "$id references unknown module '$moduleId'"
                        return@forEach
                    }
                    if (m.type == SlotType.REACTOR) capacity += m.stats["energyCapacity"] ?: 0
                    cost += m.energyCost
                }
                if (cost > capacity) {
                    failures += "$id needs $cost energy but its reactor gives $capacity"
                }
            }

        assertTrue(failures.isEmpty(), "NPC energy budget broken:\n" + failures.joinToString("\n"))
    }

    @Test
    fun `every npc ship carries a reactor`() {
        val modules = loadModules()
        val ships = loadNpcShipModules()

        val withoutReactor = ships.filter { (_, ids) ->
            ids.none { modules[it]?.type == SlotType.REACTOR }
        }.keys

        assertTrue(
            withoutReactor.isEmpty(),
            "ships without a reactor cannot power weapons: $withoutReactor",
        )
    }

    @Test
    fun `npc modules fit the hull slot types`() {
        val modules = loadModules()
        val hullSlots = loadHullSlots()
        val ships = loadNpcShipModules()

        val problems = mutableListOf<String>()
        blueprintsDir.listFiles { f -> f.extension == "json" }!!
            .filter { it.readText().contains("\"kind\": \"SHIP\"") }
            .forEach { file ->
                val id = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").find(file.readText())!!.groupValues[1]
                val hullId = hullIdOf(file) ?: return@forEach
                val slots = hullSlots[hullId] ?: run {
                    problems += "$id uses unknown hull '$hullId'"
                    return@forEach
                }
                val ids = ships[id] ?: return@forEach

                // Сколько слотов каждого типа может принять модули.
                val available = slots.groupingBy { it }.eachCount().toMutableMap()
                ids.forEach { moduleId ->
                    val m = modules[moduleId] ?: return@forEach
                    val left = available[m.type] ?: 0
                    if (left <= 0) {
                        problems += "$id: no free ${m.type} slot for '$moduleId'"
                    } else {
                        available[m.type] = left - 1
                    }
                }
            }

        assertTrue(problems.isEmpty(), "NPC loadouts do not fit their hulls:\n" + problems.joinToString("\n"))
    }

    @Test
    fun `content directories are present`() {
        assertTrue(modulesDir.isDirectory, "content/modules missing")
        assertTrue(blueprintsDir.isDirectory, "content/blueprints missing")
        assertEquals(9, loadNpcShipModules().size, "expected 9 NPC ship blueprints")
    }
}
