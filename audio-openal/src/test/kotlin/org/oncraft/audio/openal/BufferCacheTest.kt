package org.oncraft.audio.openal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BufferCacheTest {
    @Test
    fun `clear removes only unreferenced buffers`() {
        val cache = BufferCache()
        cache.put("free", 10)
        cache.put("active", 20)
        cache.retain("active")

        assertEquals(listOf(10), cache.clearUnused())
        assertEquals(20, cache.bufferId("active"))
        assertNull(cache.bufferId("free"))

        cache.release("active")
        assertEquals(listOf(20), cache.clearUnused())
    }

    @Test
    fun `multiple sources retain and release the same buffer independently`() {
        val cache = BufferCache()
        cache.put("sound", 42)
        cache.retain("sound")
        cache.retain("sound")

        cache.release("sound")
        assertEquals(emptyList(), cache.clearUnused())
        assertEquals(42, cache.bufferId("sound"))

        cache.release("sound")
        assertEquals(listOf(42), cache.clearUnused())
        assertNull(cache.bufferId("sound"))
    }

    @Test
    fun `release never lowers reference count below zero`() {
        val cache = BufferCache()
        cache.put("sound", 42)

        cache.release("sound")
        cache.release("missing")

        assertEquals(listOf(42), cache.clearUnused())
    }

    @Test
    fun `put does not replace an already loaded buffer`() {
        val cache = BufferCache()
        cache.put("sound", 42)
        cache.retain("sound")

        cache.put("sound", 99)

        assertEquals(42, cache.bufferId("sound"))
        cache.release("sound")
        assertEquals(listOf(42), cache.clearUnused())
    }
}
