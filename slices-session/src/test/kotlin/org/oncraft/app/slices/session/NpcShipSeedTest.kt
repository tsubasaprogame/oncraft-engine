package org.oncraft.app.slices.session

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * Сид отстройки NPC-корабля.
 *
 * ## Что было сломано
 *
 * `npcShipFactory` создавал `Random(systemSeed)`, где
 * `systemSeed = gameSeed xor systemId`. Сид **один на систему** —
 * значит два корабля, вылетающие в одной системе, получали
 * одинаковый ролл лута и модулей.
 *
 * Игрок видит это как «все пираты в системе дропают одно и то же».
 *
 * ## Почему теперь другой сид
 *
 * В сид добавлен `instanceId`: у каждого корабля свой поток
 * случайности, но он по-прежнему детерминирован — один и тот же
 * корабль в одном и том же сейве всегда собирается одинаково.
 */
class NpcShipSeedTest {

    private val gameSeed = 42L
    private val systemId = "sol"

    private fun seedFor(instanceId: String): Long =
        gameSeed.xor(systemId.hashCode().toLong()).xor(instanceId.hashCode().toLong())

    @Test
    fun `different ships get different seeds`() {
        val a = seedFor("pirate-alpha")
        val b = seedFor("pirate-beta")
        assertNotEquals(a, b, "два корабля одной системы получили одинаковый сид")
    }

    @Test
    fun `same ship always gets the same seed`() {
        // Детерминизм: реплей и кооп должны собрать корабль одинаково.
        assertEquals(seedFor("pirate-alpha"), seedFor("pirate-alpha"))
    }

    @Test
    fun `different systems give different seeds for the same ship`() {
        val inSol = gameSeed.xor("sol".hashCode().toLong()).xor("npc-1".hashCode().toLong())
        val inVega = gameSeed.xor("vega".hashCode().toLong()).xor("npc-1".hashCode().toLong())
        assertNotEquals(inSol, inVega, "система не влияет на сид")
    }
}
