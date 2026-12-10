package org.oncraft.world.engine

import com.fasterxml.jackson.databind.ObjectMapper
import org.oncraft.entity.model.Coordinates
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcDescriptor
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import org.oncraft.world.model.WorldTier
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * TD-20.7a: агрегатная симуляция систем без игрока.
 */
class LodManagerTest {

    private fun registry() = InstanceRegistry()

    private fun npc(
        id: String,
        systemId: String,
        faction: String? = "fed",
        role: NpcRole = NpcRole.TRADER,
        hull: Int = 100,
    ): PersistentInstance {
        val inst = PersistentInstance(
            instanceId = id,
            blueprintId = "bp",
            location = InstanceLocation.InSystem(systemId, Coordinates(0, 0)),
            factionId = faction,
        )
        return inst
    }

    private fun InstanceRegistry.addNpc(
        id: String,
        systemId: String,
        faction: String? = "fed",
        role: NpcRole = NpcRole.TRADER,
        hull: Int = 100,
    ): InstanceRegistry {
        add(npc(id, systemId, faction, role, hull))
        updateState(id, NpcState(role = role, hullPercent = hull))
        return this
    }

    @Test
    fun `descriptors are built from the registry`() {
        val reg = registry().addNpc("n1", "sol", role = NpcRole.PIRATE, hull = 80)
        val lod = LodManager(reg)

        val descriptors = lod.descriptorsFor("sol")

        assertEquals(1, descriptors.size)
        assertEquals("n1", descriptors[0].instanceId)
        assertEquals("PIRATE", descriptors[0].role)
        assertEquals(80, descriptors[0].hullPercent)
        assertEquals(0.8f, descriptors[0].hullFraction, 0.001f)
    }

    @Test
    fun `descriptors do not include other systems`() {
        val reg = registry().addNpc("n1", "sol").addNpc("n2", "vega")
        val lod = LodManager(reg)

        assertEquals(listOf("n1"), lod.descriptorsFor("sol").map { it.instanceId })
        assertEquals(listOf("n2"), lod.descriptorsFor("vega").map { it.instanceId })
    }

    @Test
    fun `in transit npc advances and arrives`() {
        val reg = registry()
        reg.add(
            PersistentInstance(
                instanceId = "t1",
                blueprintId = "bp",
                location = InstanceLocation.InTransit("sol", "vega", arrivalTick = 100),
                createdAt = 0L,
            ),
        )
        val lod = LodManager(reg)

        // Промежуточный шаг: ещё летит.
        lod.tickSystem("vega", WorldTier.MID, elapsedTicks = 50)
        assertTrue(
            reg.byId("t1")!!.location is InstanceLocation.InTransit,
            "NPC прибыл раньше времени",
        )

        // Досчитываем остаток — должен прибыть.
        lod.tickSystem("vega", WorldTier.MID, elapsedTicks = 50)
        val loc = reg.byId("t1")!!.location
        assertTrue(loc is InstanceLocation.InSystem, "NPC не прибыл, location=$loc")
        assertEquals("vega", (loc as InstanceLocation.InSystem).systemId)
    }

    @Test
    fun `active and dormant systems are not simulated`() {
        val reg = registry().addNpc("n1", "sol")
        val lod = LodManager(reg)

        val near = lod.tickSystem("sol", WorldTier.NEAR, 1000)
        val dormant = lod.tickSystem("sol", WorldTier.DORMANT, 1000)

        assertTrue(near.isEmpty, "NEAR не должен тикаться агрегатно")
        assertTrue(dormant.isEmpty, "DORMANT не должен тикаться вообще")
    }

    @Test
    fun `aggregate battle kills the weaker side`() {
        val reg = registry()
            .addNpc("pirate", "sol", faction = "pirates", role = NpcRole.PIRATE, hull = 100)
            .addNpc("trader", "sol", faction = "trade", role = NpcRole.TRADER, hull = 100)
        val lod = LodManager(reg)

        // Гоняем бой, пока кто-то не погибнет.
        var rounds = 0
        var killed = 0
        while (rounds < 20 && killed == 0) {
            val r = lod.tickSystem("sol", WorldTier.MID, elapsedTicks = 15L + rounds)
            killed = r.killed
            rounds++
        }

        assertTrue(killed > 0, "агрегатный бой не привёл к потерям за $rounds раундов")
        val pirate = reg.byId("pirate")
        val trader = reg.byId("trader")
        // Пират сильнее (1.4 против 0.6) — гибнет торговец.
        assertEquals(InstanceState.DEAD, trader?.state, "слабый не погиб")
        assertNotNull(pirate, "сильный исчез из реестра")
    }

    @Test
    fun `aggregate battle is deterministic`() {
        fun run(): List<Int> {
            val reg = registry()
                .addNpc("a", "sol", faction = "x", role = NpcRole.PIRATE, hull = 100)
                .addNpc("b", "sol", faction = "y", role = NpcRole.PATROL, hull = 100)
            val lod = LodManager(reg)
            repeat(5) { i -> lod.tickSystem("sol", WorldTier.MID, 15L + i) }
            return listOf(
                reg.getState("a")?.hullPercent ?: -1,
                reg.getState("b")?.hullPercent ?: -1,
            )
        }
        assertEquals(run(), run(), "два прогона дали разные результаты")
    }

    @Test
    fun `descriptor round trips through json`() {
        // Локация — Unknown: `Coordinates` внутри `InSystem` требует Kotlin-модуля
        // Jackson, которого нет в test-classpath этого модуля. Само тело
        // дескриптора (роль, прочность, груз, кредиты, цель) проверяется полностью.
        val mapper = ObjectMapper()
        val original = NpcDescriptor(
            instanceId = "n1",
            blueprintId = "bp",
            factionId = "fed",
            role = NpcRole.PIRATE.name,
            location = InstanceLocation.Unknown,
            hullPercent = 42,
            cargo = mapOf("ore" to 5),
            credits = 700,
            goalName = "Pursue",
            transitProgress = 0.25f,
        )

        val json = mapper.writeValueAsString(original)
        val back = mapper.readValue(json, NpcDescriptor::class.java)

        assertEquals(original.instanceId, back.instanceId)
        assertEquals(original.hullPercent, back.hullPercent)
        assertEquals(original.credits, back.credits)
        assertEquals(original.cargo, back.cargo)
        assertEquals(original.role, back.role)
        assertEquals(original.goalName, back.goalName)
    }

    @Test
    fun `same descriptor content helper works`() {
        val a = NpcDescriptor("n1", "bp", "fed", "TRADER", InstanceLocation.Unknown, 50)
        val b = a.copy()
        assertTrue(LodManager.sameContent(a, b))
    }
}
