package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StressSceneTest {
    @Test
    fun `stress scene is deterministic and exact sized`() {
        val first = StressScene.snapshot(2000)
        val second = StressScene.snapshot(2000)

        assertEquals(first, second)
        assertEquals(2000, first.ships.size + first.bodies.size)
        assertEquals(1, first.ships.count { it.player })
        assertEquals(1, StressScene.snapshot(1).ships.size + StressScene.snapshot(1).bodies.size)
    }

    @Test
    fun `stress scene rejects an empty request`() {
        assertFailsWith<IllegalArgumentException> {
            StressScene.snapshot(0)
        }
    }
}
