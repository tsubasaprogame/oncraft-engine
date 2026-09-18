package org.oncraft.mission.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class PlayerProgressTest {

    @Test
    fun empty_is_empty() {
        val empty = PlayerProgress.EMPTY
        assertEquals(0, empty.items.size)
        assertEquals(0, empty.reputation.size)
        assertEquals(0, empty.completedMissionIds.size)
    }

    @Test
    fun creation_with_items_and_reputation() {
        val progress = PlayerProgress(
            items = mapOf("iron_ore" to 10),
            reputation = mapOf("faction1" to 5),
            completedMissionIds = setOf("m1", "m2")
        )
        assertEquals(10, progress.items["iron_ore"])
        assertEquals(5, progress.reputation["faction1"])
        assertEquals(2, progress.completedMissionIds.size)
    }

    @Test
    fun items_default_empty() {
        val progress = PlayerProgress()
        assertFalse(progress.items.isNotEmpty())
    }

    @Test
    fun reputation_default_empty() {
        val progress = PlayerProgress()
        assertFalse(progress.reputation.isNotEmpty())
    }

    @Test
    fun completedMissionIds_default_empty() {
        val progress = PlayerProgress()
        assertFalse(progress.completedMissionIds.isNotEmpty())
    }
}
