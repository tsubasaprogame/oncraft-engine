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

    @Test
    fun `least recently used unreferenced buffer is evicted automatically`() {
        val cache = BufferCache(maxEntries = 2)
        cache.put("first", 10)
        cache.put("second", 20)
        assertEquals(10, cache.bufferId("first"))

        val evicted = cache.put("third", 30)

        assertEquals(listOf(20), evicted)
        assertEquals(10, cache.bufferId("first"))
        assertNull(cache.bufferId("second"))
        assertEquals(30, cache.bufferId("third"))
    }

    @Test
    fun `automatic eviction never removes active buffers`() {
        val cache = BufferCache(maxEntries = 2)
        cache.put("active", 10)
        cache.retain("active")
        cache.put("free", 20)

        val evicted = cache.put("new", 30)

        assertEquals(listOf(20), evicted)
        assertEquals(10, cache.bufferId("active"))
        assertEquals(30, cache.bufferId("new"))
    }
}
