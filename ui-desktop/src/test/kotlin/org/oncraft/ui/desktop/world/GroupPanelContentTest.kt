package org.oncraft.ui.desktop.world

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.GroupActivity

/**
 * ACTIVITY Фаза 4b: содержимое вкладки «ОБЩЕЕ».
 *
 * Вычисление вынесено из Composable, поэтому проверяется на числах
 * и строках — без Skia и без UI-теста.
 */
class GroupPanelContentTest {

    private fun coopGroup(
        players: List<String>,
        arrivals: Map<String, Set<String>> = emptyMap(),
        flags: Set<String> = emptySet(),
    ): GroupActivity {
        var group = GroupActivity()
        players.forEach { id ->
            group = group.withStateOf(id, ActivityState.EMPTY, forceCoop = true)
        }
        arrivals.forEach { (step, ids) -> ids.forEach { group = group.withArrival(step, it) } }
        flags.forEach { group = group.withSharedFlag(it) }
        return group
    }

    // ── 1. Соло ──────────────────────────────────────────────────────────

    @Test
    fun `solo has no tabs`() {
        // Кнопка «ОБЩЕЕ» в соло вела бы в пустоту.
        assertFalse(GroupPanelContent.shouldShowTabs(null))
        assertFalse(GroupPanelContent.shouldShowTabs(GroupActivity()))
    }

    @Test
    fun `solo has no shared rows`() {
        assertTrue(GroupPanelContent.sharedRows(null).isEmpty())
        assertTrue(GroupPanelContent.sharedRows(GroupActivity()).isEmpty())
    }

    // ── 2. Кооп: участники ───────────────────────────────────────────────

    @Test
    fun `coop shows the tab`() {
        assertTrue(GroupPanelContent.shouldShowTabs(coopGroup(listOf("alice", "bob"))))
    }

    @Test
    fun `participants are listed sorted`() {
        val rows = GroupPanelContent.sharedRows(coopGroup(listOf("bob", "alice")))

        val participants = rows.first { it.first == "Участники" }.second
        assertEquals("alice, bob", participants, "Порядок стабилен — не зависит от карты")
    }

    // ── 3. Точки сбора ───────────────────────────────────────────────────

    @Test
    fun `arrivals are shown per step`() {
        val group = coopGroup(
            players = listOf("alice", "bob"),
            arrivals = mapOf("safe" to setOf("alice", "bob")),
        )

        val row = GroupPanelContent.sharedRows(group).first { it.first == "Сбор · safe" }
        assertEquals("alice, bob", row.second)
    }

    @Test
    fun `empty arrival sets are hidden`() {
        // Список всех шагов квеста игроку не нужен.
        val group = coopGroup(listOf("alice", "bob"), arrivals = mapOf("safe" to setOf("alice")))
            .withoutArrival("safe", "alice")

        assertTrue(GroupPanelContent.sharedRows(group).none { it.first.startsWith("Сбор") })
    }

    // ── 4. Общие флаги ───────────────────────────────────────────────────

    @Test
    fun `shared flags are listed`() {
        val group = coopGroup(listOf("alice", "bob"), flags = setOf("case_open"))

        val row = GroupPanelContent.sharedRows(group).first { it.first == "Общие флаги" }
        assertEquals("case_open", row.second)
    }

    @Test
    fun `no flags means no flag row`() {
        val group = coopGroup(listOf("alice", "bob"))
        assertTrue(GroupPanelContent.sharedRows(group).none { it.first == "Общие флаги" })
    }

    // ── 5. Полнота ───────────────────────────────────────────────────────

    @Test
    fun `rows always include participants`() {
        // Даже пустая группа с досками показывает, кто в ней.
        val rows = GroupPanelContent.sharedRows(coopGroup(listOf("solo_player")))
        assertTrue(rows.any { it.first == "Участники" })
    }

    @Test
    fun `order is deterministic`() {
        // Две одинаковые группы дают одинаковый вывод — иначе UI «дрожит».
        val a = GroupPanelContent.sharedRows(coopGroup(listOf("b", "a"), mapOf("s" to setOf("b", "a"))))
        val b = GroupPanelContent.sharedRows(coopGroup(listOf("a", "b"), mapOf("s" to setOf("a", "b"))))

        assertEquals(a, b)
    }
}
