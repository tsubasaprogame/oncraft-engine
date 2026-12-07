package org.oncraft.combat.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Выбор цели боевым AI.
 *
 * ## Что здесь было сломано
 *
 * 1. **`HIGHEST_DPS` повторял `WEAKEST`** — обе ветки давали
 *    `minByOrNull { hullHp }`. Профили `corsair_calculated`
 *    и `federation_elite` задумывались как «бьёт самого опасного»,
 *    а добивали самого слабого. Это меняло баланс боя молча.
 *
 * 2. **`RANDOM` звал `enemies.random()`** — не seeded. Реплей
 *    и кооп выбирали разные цели при одинаковом состоянии.
 */
class AIPilotTargetingTest {

    private fun ship(id: String, hp: Int, x: Int, faction: String = "pirate") = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id,
            templateId = "scout",
            hullId = "hull_mk1",
            hullHp = hp,
            maxHullHp = hp,
        ),
        coordinates = Coordinates(x, 0),
        faction = faction,
    )

    private fun resolverWithDamage(vararg pairs: Pair<String, Int>) = object : WeaponResolver {
        override fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon> {
            val dmg = pairs.firstOrNull { it.first == ship.id }?.second ?: 0
            return if (dmg <= 0) emptyList() else listOf(
                ResolvedWeapon(slotIndex = 0, moduleId = "laser", damage = dmg, range = 100),
            )
        }
    }

    private fun stateOf(vararg ships: ShipInSpace) =
        SystemState(systemId = "sys", tick = 1, ships = ships.associateBy { it.shipId })

    private fun plan(state: SystemState, strategy: TargetStrategy, resolver: WeaponResolver) =
        AIPilot.fillPlan(
            state = state,
            shipId = "self",
            profile = AiProfile(
                id = "test",
                name = "Test",
                aggression = 0.9,
                targetStrategy = strategy,
            ),
            playerIds = emptySet(),
            weaponResolver = resolver,
            isHostile = { a, b -> a != b },
        )

    @Test
    fun `highest dps targets the most dangerous enemy not the weakest`() {
        // Слабый по HP, но с большим уроном — именно его должен бить
        // профиль HIGHEST_DPS.
        val self = ship("self", hp = 100, x = 0, faction = "player")
        val weakButDeadly = ship("deadly", hp = 10, x = 10)
        val tankyButHarmless = ship("harmless", hp = 100, x = 20)
        val state = stateOf(self, weakButDeadly, tankyButHarmless)

        val result = plan(
            state,
            TargetStrategy.HIGHEST_DPS,
            resolverWithDamage("deadly" to 50, "harmless" to 1),
        )

        assertEquals("deadly", result?.target, "HIGHEST_DPS обязан выбрать самого опасного")
    }

    @Test
    fun `highest dps differs from weakest`() {
        // Прямая защита от возврата дубля.
        //
        // Данные обязаны различать стратегии: у самого опасного
        // НЕ должен быть самый малый HP, иначе WEAKEST и HIGHEST_DPS
        // законно дают одного и того же врага, и тест ничего не проверяет.
        val self = ship("self", hp = 100, x = 0, faction = "player")
        val dangerous = ship("dangerous", hp = 80, x = 10)
        val feeble = ship("feeble", hp = 20, x = 20)
        val state = stateOf(self, dangerous, feeble)
        val resolver = resolverWithDamage("dangerous" to 50, "feeble" to 1)

        val dps = plan(state, TargetStrategy.HIGHEST_DPS, resolver)?.target
        val weak = plan(state, TargetStrategy.WEAKEST, resolver)?.target

        assertEquals("dangerous", dps, "HIGHEST_DPS должен бить сильного по урону")
        assertEquals("feeble", weak, "WEAKEST должен бить слабого по HP")
        assertNotEquals(dps, weak, "HIGHEST_DPS снова совпал с WEAKEST")
    }

    @Test
    fun `random strategy is deterministic`() {
        // Один и тот же вход — одна и та же цель. Иначе реплей и кооп
        // расходятся на ровном месте.
        val self = ship("self", hp = 100, x = 0, faction = "player")
        val a = ship("alpha", hp = 50, x = 10)
        val b = ship("beta", hp = 50, x = 20)
        val c = ship("gamma", hp = 50, x = 30)
        val state = stateOf(self, a, b, c)
        val resolver = resolverWithDamage()

        val first = plan(state, TargetStrategy.RANDOM, resolver)?.target
        val second = plan(state, TargetStrategy.RANDOM, resolver)?.target

        assertEquals(first, second, "RANDOM не детерминирован")
        assertTrue(first != null, "RANDOM не выбрал цель")
    }

    @Test
    fun `weakest and strongest stay opposite`() {
        // Контроль: эти две ветки не должны были пострадать от правки.
        val self = ship("self", hp = 100, x = 0, faction = "player")
        val a = ship("frail", hp = 10, x = 10)
        val b = ship("sturdy", hp = 90, x = 20)
        val state = stateOf(self, a, b)
        val resolver = resolverWithDamage()

        assertEquals("frail", plan(state, TargetStrategy.WEAKEST, resolver)?.target)
        assertEquals("sturdy", plan(state, TargetStrategy.STRONGEST, resolver)?.target)
    }
}
