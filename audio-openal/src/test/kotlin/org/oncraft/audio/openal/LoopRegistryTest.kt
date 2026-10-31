package org.oncraft.audio.openal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LoopRegistryTest {
    @Test
    fun `keyed and global loops are isolated and keyed sound can be replaced`() {
        val registry = LoopRegistry()
        registry.putGlobal("audio/planets/mars_ambient.mp3", 10)
        registry.putKeyed("ship:sol:npc", "audio/combat/engine.wav", 20)

        assertEquals(10, registry.global("audio/planets/mars_ambient.mp3")?.leaseKey)
        assertEquals(20, registry.keyed("ship:sol:npc")?.leaseKey)
        assertEquals("audio/combat/engine.wav", registry.keyed("ship:sol:npc")?.soundId)

        registry.putKeyed("ship:sol:npc", "audio/combat/other.wav", 21)
        assertEquals(21, registry.keyed("ship:sol:npc")?.leaseKey)
        assertEquals(10, registry.removeGlobal("audio/planets/mars_ambient.mp3", 10)?.leaseKey)
        assertNull(registry.keyed("missing"))
    }

    @Test
    fun `lease removal and unknown keyed stop are safe`() {
        val registry = LoopRegistry()
        registry.putKeyed("ship:sol:npc", "audio/combat/engine.wav", 20)

        assertEquals(20, registry.removeLease(20)?.leaseKey)
        assertNull(registry.keyed("ship:sol:npc"))
        assertNull(registry.removeKeyed("ship:sol:npc"))
    }
}
