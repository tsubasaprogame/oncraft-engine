package org.oncraft.render.lwjgl

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkyProfileStoreTest {
    @Test
    fun `watched profile preserves last valid settings and polls once per second`() {
        val path = Files.createTempFile("oncraft-sky", ".json")
        var now = 0L
        try {
            Files.writeString(path, """{"version":1,"seed":10}""")
            val store = SkyProfileStore(SkyProfileLoader.default(), path, watch = true) { now }
            assertEquals(10, store.current().seed)

            Files.writeString(path, "{broken")
            now += 2_000_000_000
            assertEquals(10, store.current().seed)

            Files.writeString(path, """{"version":1,"seed":12}""")
            now += 2_000_000_000
            assertEquals(12, store.current().seed)

            Files.writeString(path, """{"version":1,"seed":13}""")
            assertEquals(12, store.current().seed)
            now += 1_000_000_000
            assertEquals(13, store.current().seed)
        } finally {
            Files.deleteIfExists(path)
        }
    }

    @Test
    fun `external profile loads once without watching`() {
        val path = Files.createTempFile("oncraft-sky", ".json")
        try {
            Files.writeString(path, """{"version":1,"seed":22}""")
            val store = SkyProfileStore(SkyProfileLoader.default(), path, watch = false) { 0L }
            assertEquals(22, store.current().seed)
            assertTrue(store.current().layeredSky.galaxy.enabled)
        } finally {
            Files.deleteIfExists(path)
        }
    }
}
