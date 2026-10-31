package org.oncraft.audio.openal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.oncraft.audio.PlaylistMode

class PlaylistControllerTest {
    @Test
    fun `sequential playlist stops after last track without repeat`() {
        val playlist = PlaylistController(listOf("a", "b", "c"), PlaylistMode.SEQUENTIAL, false, 0)

        assertEquals("a", playlist.current())
        assertEquals("b", playlist.next())
        assertEquals("c", playlist.next())
        assertNull(playlist.next())
        assertEquals("c", playlist.current())
    }

    @Test
    fun `repeat wraps next and previous`() {
        val playlist = PlaylistController(listOf("a", "b", "c"), PlaylistMode.SEQUENTIAL, true, 7)

        assertEquals("a", playlist.current())
        assertEquals("b", playlist.next())
        assertEquals("a", playlist.previous())
        assertEquals("c", playlist.previous())
        assertEquals("a", playlist.next())
    }

    @Test
    fun `previous stays on first track without repeat`() {
        val playlist = PlaylistController(listOf("a", "b"), PlaylistMode.SEQUENTIAL, false, 0)

        assertEquals("a", playlist.previous())
        assertEquals("a", playlist.current())
    }

    @Test
    fun `shuffle is deterministic and does not mutate input`() {
        val ids = mutableListOf("a", "b", "c", "d")
        val first = PlaylistController(ids, PlaylistMode.SHUFFLE, true, 42)
        val second = PlaylistController(ids, PlaylistMode.SHUFFLE, true, 42)

        val firstOrder = listOf(first.current()) + List(first.size - 1) { first.next()!! }
        val secondOrder = listOf(second.current()) + List(second.size - 1) { second.next()!! }

        assertEquals(firstOrder, secondOrder)
        assertEquals(listOf("a", "b", "c", "d"), ids)
        assertEquals(ids.toSet(), firstOrder.toSet())
    }

    @Test
    fun `shuffle order is stable when moving backward`() {
        val playlist = PlaylistController(listOf("a", "b", "c"), PlaylistMode.SHUFFLE, true, 9)
        val initial = playlist.current()
        val next = playlist.next()!!

        assertEquals(initial, playlist.previous())
        assertEquals(next, playlist.next())
    }
}
