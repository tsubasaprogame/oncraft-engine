package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class ConnectedPlayerRegistryTest {
    @Test
    fun `recipients are sorted and support optional exclusion`() = runBlocking {
        val registry = ConnectedPlayerRegistry()
        val beta = player("beta")
        val alpha = player("alpha")
        registry.register(beta)
        registry.register(alpha)

        assertEquals(listOf("alpha", "beta"), registry.recipients().map { it.playerId })
        assertEquals(listOf("beta"), registry.recipients("alpha").map { it.playerId })
        assertSame(alpha, registry.find("alpha"))
        assertNull(registry.find("unknown"))
    }

    @Test
    fun `unregister is safe for absent and replaced players`() = runBlocking {
        val registry = ConnectedPlayerRegistry()
        registry.unregister("absent")
        registry.register(player("alpha", "Old"))
        registry.register(player("alpha", "New"))

        assertEquals(listOf("New"), registry.recipients().map { it.name })
        registry.unregister("alpha")
        assertEquals(emptyList(), registry.recipients())
    }

    private fun player(id: String, name: String = id) = PlayerEngine(
        playerId = id,
        initialState = PlayerState.Active(playerId = id, name = name),
    )
}
