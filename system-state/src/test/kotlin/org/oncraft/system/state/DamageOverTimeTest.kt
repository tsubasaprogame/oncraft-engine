package org.oncraft.system.state

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance

/**
 * TD-108b: длительные эффекты урона.
 *
 * Большинство тестов — «на дурака»: проверяют не счастливый путь, а то,
 * что эффект не убивает дважды, не лечит, не висит вечно и не плодит
 * копии в состоянии.
 */
class DamageOverTimeTest {

    private fun ship(
        id: String = "ship-1",
        hullHp: Int = 100,
        maxHullHp: Int = 100,
        stats: Map<String, Int> = emptyMap(),
    ) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id,
            templateId = "test",
            hullHp = hullHp,
            maxHullHp = maxHullHp,
            stats = stats,
        ),
        coordinates = Coordinates(0, 0),
    )

    private fun burn(dmg: Int = 5, ticks: Int = 3, source: String? = "attacker") =
        DamageOverTime(
            type = "BURN",
            damagePerTick = dmg,
            remainingTicks = ticks,
            sourceShipId = source,
            damageType = "ENERGY",
        )

    // --- Наложение ---

    @Test
    @DisplayName("эффект накладывается и живёт в состоянии")
    fun `effect is applied`() {
        val withEffect = DamageOverTimeResolver.applyEffect(ship(), burn())
        assertEquals(1, withEffect.effects.size)
        assertEquals("BURN", withEffect.effects[0].type)
    }

    @Test
    @DisplayName("эффект с нулевым уроном не накладывается")
    fun `zero damage effect is ignored`() {
        val withEffect = DamageOverTimeResolver.applyEffect(ship(), burn(dmg = 0))
        assertTrue(withEffect.effects.isEmpty())
    }

    @Test
    @DisplayName("эффект с нулевой длительностью не накладывается")
    fun `zero ticks effect is ignored`() {
        val withEffect = DamageOverTimeResolver.applyEffect(ship(), burn(ticks = 0))
        assertTrue(withEffect.effects.isEmpty())
    }

    @Test
    @DisplayName("тот же тип не стакается — сильнейший заменяет слабый")
    fun `same type does not stack - strongest wins`() {
        var s = DamageOverTimeResolver.applyEffect(ship(), burn(dmg = 3, ticks = 5))
        s = DamageOverTimeResolver.applyEffect(s, burn(dmg = 7, ticks = 2))
        assertEquals(1, s.effects.size, "тот же тип не должен создавать вторую запись")
        assertEquals(7, s.effects[0].damagePerTick)
    }

    @Test
    @DisplayName("слабый эффект не перебивает сильный")
    fun `weaker effect does not override stronger`() {
        var s = DamageOverTimeResolver.applyEffect(ship(), burn(dmg = 9, ticks = 2))
        s = DamageOverTimeResolver.applyEffect(s, burn(dmg = 1, ticks = 9))
        assertEquals(9, s.effects[0].damagePerTick, "слабый не должен затирать сильный")
    }

    @Test
    @DisplayName("разные типы сосуществуют")
    fun `different types coexist`() {
        var s = DamageOverTimeResolver.applyEffect(ship(), burn(dmg = 3, ticks = 3))
        s = DamageOverTimeResolver.applyEffect(
            s,
            DamageOverTime(type = "BLEED", damagePerTick = 2, remainingTicks = 3),
        )
        assertEquals(2, s.effects.size)
        // Отсортировано по типу — детерминированный порядок применения.
        assertEquals("BLEED", s.effects[0].type)
        assertEquals("BURN", s.effects[1].type)
    }

    // --- Применение ---

    @Test
    @DisplayName("урон DoT доходит до корпуса")
    fun `dot damages hull`() {
        val s = DamageOverTimeResolver.applyEffect(ship(hullHp = 100), burn(dmg = 5, ticks = 3))
        val result = DamageOverTimeResolver.apply(s)
        assertEquals(95, result.ship.ship.hullHp)
        assertEquals(5, result.totalDamage)
    }

    @Test
    @DisplayName("броня снижает урон DoT")
    fun `armor reduces dot damage`() {
        val s = DamageOverTimeResolver.applyEffect(
            ship(hullHp = 100, stats = mapOf("hullArmor" to 3)),
            burn(dmg = 5, ticks = 3),
        )
        val result = DamageOverTimeResolver.apply(s)
        assertEquals(98, result.ship.ship.hullHp, "5 урона − 3 брони = 2 в корпус")
    }

    @Test
    @DisplayName("сопротивление типу снижает урон DoT")
    fun `type resistance reduces dot damage`() {
        val s = DamageOverTimeResolver.applyEffect(
            ship(hullHp = 100, stats = mapOf("resistEnergy" to 50)),
            burn(dmg = 10, ticks = 3),
        )
        val result = DamageOverTimeResolver.apply(s)
        assertEquals(95, result.ship.ship.hullHp, "10 урона − 50% = 5 в корпус")
    }

    @Test
    @DisplayName("щит снижает урон DoT")
    fun `shield reduces dot damage`() {
        val s = DamageOverTimeResolver.applyEffect(
            ship(hullHp = 100, stats = mapOf("shieldReduction" to 20)),
            burn(dmg = 10, ticks = 3),
        )
        val result = DamageOverTimeResolver.apply(s)
        assertEquals(92, result.ship.ship.hullHp, "10 урона − 20% = 8 в корпус")
    }

    @Test
    @DisplayName("нулевой урон через редукцию не лечит")
    fun `dot never heals`() {
        val s = DamageOverTimeResolver.applyEffect(
            ship(hullHp = 100, stats = mapOf("hullArmor" to 50)),
            burn(dmg = 5, ticks = 3),
        )
        val result = DamageOverTimeResolver.apply(s)
        assertEquals(100, result.ship.ship.hullHp, "урон не должен стать лечением")
        assertEquals(0, result.totalDamage)
    }

    @Test
    @DisplayName("счётчик тиков уменьшается")
    fun `ticks decrease after turn`() {
        val s = DamageOverTimeResolver.applyEffect(ship(), burn(ticks = 3))
        val result = DamageOverTimeResolver.apply(s)
        assertEquals(2, result.ship.effects.single().remainingTicks)
    }

    @Test
    @DisplayName("эффект исчезает по истечении тиков")
    fun `effect expires`() {
        var s = DamageOverTimeResolver.applyEffect(ship(), burn(ticks = 1))
        s = DamageOverTimeResolver.apply(s).ship
        assertTrue(s.effects.isEmpty(), "после последнего тика эффект убирается")
    }

    // --- Тесты «на дурака» ---

    @Test
    @DisplayName("мёртвый корабль не получает DoT-урона")
    fun `dead ship is not damaged by dot`() {
        val dead = DamageOverTimeResolver.applyEffect(ship(hullHp = 0), burn()).let {
            it.copy(ship = it.ship.copy(hullHp = 0))
        }
        val result = DamageOverTimeResolver.apply(dead)
        assertEquals(0, result.totalDamage)
        assertFalse(result.died, "уже мёртвого повторно не убиваем")
    }

    @Test
    @DisplayName("DoT не убивает дважды")
    fun `dot kills only once`() {
        val s = DamageOverTimeResolver.applyEffect(ship(hullHp = 3), burn(dmg = 10, ticks = 5))
        val first = DamageOverTimeResolver.apply(s)
        assertTrue(first.died, "первый тик убивает")
        assertEquals("attacker", first.killerId)

        val second = DamageOverTimeResolver.apply(first.ship)
        assertFalse(second.died, "второй тик по трупу не должен давать второе убийство")
        assertNull(second.killerId)
    }

    @Test
    @DisplayName("два эффекта по одному кораблю дают одно убийство")
    fun `two effects kill once`() {
        var s = DamageOverTimeResolver.applyEffect(ship(hullHp = 5), burn(dmg = 3, ticks = 3))
        s = DamageOverTimeResolver.applyEffect(
            s,
            DamageOverTime(type = "BLEED", damagePerTick = 3, remainingTicks = 3, sourceShipId = "other"),
        )
        val result = DamageOverTimeResolver.apply(s)
        assertTrue(result.died)
        // Один из двух — но не «два убийства»: killedBy один.
        assertTrue(result.killerId == "attacker" || result.killerId == "other")
    }

    @Test
    @DisplayName("эффект без источника не даёт килл-кредита")
    fun `no source means no kill credit`() {
        val s = DamageOverTimeResolver.applyEffect(ship(hullHp = 3), burn(dmg = 10, source = null))
        val result = DamageOverTimeResolver.apply(s)
        assertTrue(result.died)
        assertNull(result.killerId, "убийство без источника не приписывается никому")
    }

    @Test
    @DisplayName("корабль без эффектов не меняется")
    fun `no effects means no change`() {
        val s = ship()
        val result = DamageOverTimeResolver.apply(s)
        assertEquals(s, result.ship)
        assertEquals(0, result.totalDamage)
    }

    // --- Детерминизм ---

    @Test
    @DisplayName("два прогона одинакового сценария дают одинаковый результат")
    fun `dot is deterministic`() {
        fun run(): Pair<Int, List<DamageOverTime>> {
            var s = DamageOverTimeResolver.applyEffect(ship(hullHp = 100), burn(dmg = 5, ticks = 3))
            s = DamageOverTimeResolver.applyEffect(
                s,
                DamageOverTime(type = "BLEED", damagePerTick = 2, remainingTicks = 3),
            )
            var total = 0
            repeat(3) {
                val r = DamageOverTimeResolver.apply(s)
                s = r.ship
                total += r.totalDamage
            }
            return total to s.effects
        }

        val a = run()
        val b = run()
        assertEquals(a.first, b.first)
        assertEquals(a.second, b.second)
    }

    @Test
    @DisplayName("порядок наложения не влияет на итоговое состояние")
    fun `application order does not matter`() {
        val first = DamageOverTimeResolver.applyEffect(
            DamageOverTimeResolver.applyEffect(ship(), burn(dmg = 3, ticks = 3)),
            DamageOverTime(type = "BLEED", damagePerTick = 2, remainingTicks = 3),
        )
        val second = DamageOverTimeResolver.applyEffect(
            DamageOverTimeResolver.applyEffect(
                ship(),
                DamageOverTime(type = "BLEED", damagePerTick = 2, remainingTicks = 3),
            ),
            burn(dmg = 3, ticks = 3),
        )
        assertEquals(first.effects, second.effects, "порядок наложения не должен влиять")
    }
}
