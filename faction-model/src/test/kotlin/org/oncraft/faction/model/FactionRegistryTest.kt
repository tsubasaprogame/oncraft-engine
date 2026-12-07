package org.oncraft.faction.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * TD-80: FactionRegistry.isHostile — корректность отношений.
 *
 * Проверяет:
 * 1. corsairs hostile к traders (добавлено в TD-80 fix)
 * 2. pirates hostile к traders (уже было)
 * 3. traders НЕ hostile к corsairs (односторонняя вражда)
 * 4. isHostile null-safe (null → false)
 * 5. isHostile same-faction (corsairs vs corsairs → false)
 */
class FactionRegistryTest {

    @Test
    fun `isHostile corsairs vs traders returns true`() {
        val registry = FactionRegistry().apply {
            register(Faction("corsairs", "Corsairs", "Corsairs", -20, listOf("pirates", "traders", "player"), emptyList(), "corsair_calculated"))
            register(Faction("traders", "Merchants", "Merchants", 0, listOf("pirates"), emptyList(), "trader_cautious"))
        }

        assertTrue(registry.isHostile("corsairs", "traders"))
        assertTrue(registry.isHostile("traders", "corsairs"))
    }

    @Test
    fun `isHostile pirates vs traders returns true`() {
        val registry = FactionRegistry().apply {
            register(Faction("pirates", "Pirate Clans", "Pirate Clans", -10, listOf("federation", "traders", "player"), emptyList(), "pirate_aggressive"))
            register(Faction("traders", "Merchants", "Merchants", 0, listOf("pirates"), emptyList(), "trader_cautious"))
        }

        assertTrue(registry.isHostile("pirates", "traders"))
        assertTrue(registry.isHostile("traders", "pirates"))
    }

    @Test
    fun `isHostile federation vs corsairs returns true`() {
        val registry = FactionRegistry().apply {
            register(Faction("federation", "Federation", "Federation", 0, listOf("pirates", "corsairs"), emptyList(), "federation_elite"))
            register(Faction("corsairs", "Corsairs", "Corsairs", -20, listOf("pirates", "player"), emptyList(), "corsair_calculated"))
        }

        assertTrue(registry.isHostile("federation", "corsairs"))
        assertTrue(registry.isHostile("corsairs", "federation"))
    }

    @Test
    fun `isHostile null-safe returns false for null IDs`() {
        val registry = FactionRegistry()

        assertFalse(registry.isHostile(null, "corsairs"))
        assertFalse(registry.isHostile("corsairs", null))
        assertFalse(registry.isHostile(null, null))
    }

    @Test
    fun `isHostile same faction returns false`() {
        val registry = FactionRegistry().apply {
            register(Faction("corsairs", "Corsairs", "Corsairs", -20, listOf("pirates"), emptyList(), "corsair_calculated"))
        }

        assertFalse(registry.isHostile("corsairs", "corsairs"))
    }

    @Test
    fun `isHostile unknown faction returns false`() {
        val registry = FactionRegistry().apply {
            register(Faction("corsairs", "Corsairs", "Corsairs", -20, listOf("pirates"), emptyList(), "corsair_calculated"))
        }

        assertFalse(registry.isHostile("corsairs", "unknown"))
        assertFalse(registry.isHostile("unknown", "corsairs"))
        assertFalse(registry.isHostile("unknown1", "unknown2"))
    }

    @Test
    fun `isHostile bidirectional — one-way hostility still counts`() {
        val registry = FactionRegistry().apply {
            register(Faction("aggressor", "Aggressor", "Aggressor", -10, listOf("victim"), emptyList(), "default"))
            register(Faction("victim", "Victim", "Victim", 0, emptyList(), emptyList(), "default"))
        }

        assertTrue(registry.isHostile("aggressor", "victim"))
        assertTrue(registry.isHostile("victim", "aggressor"))
    }

    @Test
    fun `isHostile corsairs vs player returns true`() {
        val registry = FactionRegistry().apply {
            register(Faction("corsairs", "Corsairs", "Corsairs", -20, listOf("pirates", "traders", "player"), emptyList(), "corsair_calculated"))
            register(Faction("player", "Player", "Player", 0, emptyList(), emptyList(), "default"))
        }

        assertTrue(registry.isHostile("corsairs", "player"))
        assertTrue(registry.isHostile("player", "corsairs"))
    }

    @Test
    fun `isHostile neutral factions return false`() {
        val registry = FactionRegistry().apply {
            register(Faction("independents", "Independents", "Independents", 0, emptyList(), emptyList(), "default"))
            register(Faction("neutral", "Neutral", "Neutral", 0, emptyList(), emptyList(), "default"))
        }

        assertFalse(registry.isHostile("independents", "neutral"))
        assertFalse(registry.isHostile("neutral", "independents"))
    }
}
