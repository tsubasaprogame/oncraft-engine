package org.oncraft.audio.openal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SourcePoolTest {
    @Test
    fun `seventh short sound evicts oldest source with same id`() {
        val pool = SourcePool(capacity = 32, perShortIdLimit = 6)
        val acquired = (1..6).map {
            pool.acquire("audio/ui/click.wav", SourceKind.SHORT, sourceId = it).acquired()
        }

        val result = pool.acquire("audio/ui/click.wav", SourceKind.SHORT, sourceId = 7).acquired()

        assertEquals(acquired.first().lease.key, result.evicted?.key)
        assertEquals(6, pool.active().count { it.soundId == "audio/ui/click.wav" })
    }

    @Test
    fun `short effects never evict music loops or streams`() {
        val pool = SourcePool(capacity = 4, perShortIdLimit = 6)
        pool.acquire("music", SourceKind.MUSIC, 1).acquired()
        pool.acquire("loop", SourceKind.LOOP, 2).acquired()
        pool.acquire("stream-a", SourceKind.STREAM, 3).acquired()
        pool.acquire("stream-b", SourceKind.STREAM, 4).acquired()

        assertIs<AcquireResult.Rejected>(pool.acquire("effect", SourceKind.SHORT, 5))
        assertEquals(setOf(1, 2, 3, 4), pool.active().map { it.sourceId }.toSet())
    }

    @Test
    fun `full default pool evicts only oldest short`() {
        val pool = SourcePool()
        val leases = (1..32).map { pool.acquire("sound-$it", SourceKind.SHORT, it).acquired() }

        val result = pool.acquire("new", SourceKind.SHORT, 33).acquired()

        assertEquals(32, pool.active().size)
        assertEquals(leases.first().lease.key, result.evicted?.key)
        assertNull(pool.active().find { it.sourceId == 1 })
    }

    @Test
    fun `protected source can replace short but is never replaced itself`() {
        val pool = SourcePool(capacity = 2)
        pool.acquire("short", SourceKind.SHORT, 1).acquired()
        val music = pool.acquire("music", SourceKind.MUSIC, 2).acquired()

        val loop = pool.acquire("loop", SourceKind.LOOP, 3).acquired()
        assertEquals(1, loop.evicted?.sourceId)
        assertIs<AcquireResult.Rejected>(pool.acquire("other", SourceKind.STREAM, 4))
        assertEquals(setOf(music.lease.key, loop.lease.key), pool.active().map { it.key }.toSet())
    }

    @Test
    fun `release is safe and frees capacity`() {
        val pool = SourcePool(capacity = 1)
        val lease = pool.acquire("music", SourceKind.MUSIC, 1).acquired().lease

        pool.release(-1)
        assertIs<AcquireResult.Rejected>(pool.acquire("stream", SourceKind.STREAM, 2))
        pool.release(lease.key)

        assertIs<AcquireResult.Acquired>(pool.acquire("stream", SourceKind.STREAM, 2))
    }
}

private fun AcquireResult.acquired(): AcquireResult.Acquired =
    this as? AcquireResult.Acquired ?: error("Expected acquired source, got $this")
