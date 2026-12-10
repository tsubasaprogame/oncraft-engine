package org.oncraft.net.prediction

import org.junit.jupiter.api.Test
import org.oncraft.net.NetCommand
import org.oncraft.net.mode.NetworkWorldState
import org.oncraft.net.mode.PlayerWorldState
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PredictionRenderStateTest {

    @Test
    fun `render state interpolates remotes between authoritative snapshots`() {
        val engine = engineWithInterpolation()
        engine.reconcile(state(0L, localX = 0.0, remoteX = 0.0).toSnapshot().getOrThrow())
        engine.reconcile(state(1L, localX = 1.0, remoteX = 10.0).toSnapshot().getOrThrow())
        engine.reconcile(state(2L, localX = 2.0, remoteX = 20.0).toSnapshot().getOrThrow())
        engine.reconcile(state(3L, localX = 3.0, remoteX = 30.0).toSnapshot().getOrThrow())

        val midway = engine.renderState(2.5)
        assertTrue(midway.interpolated)
        assertEquals(2.5, midway.sampledRemoteTick)
        val remote = midway.remotePlayers.single()
        assertEquals(25.0, remote.x, 1e-9)
        assertTrue(remote.x != 20.0 && remote.x != 30.0, "must differ from both snapshots")

        val authoritative = engine.renderState(3.0)
        assertEquals(30.0, authoritative.remotePlayers.single().x, 1e-9)
        assertEquals(engine.localPlayerState(), authoritative.localPlayer)
    }

    @Test
    fun `local player is never interpolated from authoritative history`() {
        val engine = engineWithInterpolation()
        engine.reconcile(
            state(0L, localX = 0.0, remoteX = 0.0).toSnapshot().getOrThrow(),
        )
        engine.applyLocalInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
        engine.applyLocalInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()

        val predicted = assertNotNull(engine.localPlayerState())
        assertTrue(predicted.x > 0.0, "the local prediction must have moved")

        val render = engine.renderState(0.0)
        val local = assertNotNull(render.localPlayer)
        assertEquals(predicted, local)
        assertEquals(predicted.x, local.x, 1e-12)
        assertEquals(listOf(REMOTE), engine.interpolation!!.playerIds)
        assertNull(engine.interpolation!!.samplePlayer(LOCAL, 0.0))
    }

    @Test
    fun `default render state is identical to predicted state`() {
        val engine = PredictionEngine(LOCAL)
        engine.reconcile(
            state(0L, localX = 0.0, remoteX = 4.0).toSnapshot().getOrThrow(),
        )
        engine.applyLocalInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()

        val render = engine.renderState()
        assertTrue(!render.interpolated)
        assertEquals(engine.lastServerTick.toDouble(), render.sampledRemoteTick)
        assertEquals(engine.predictedState().players, render.players)
        assertEquals(
            engine.predictedSnapshot().getOrThrow().state,
            engine.renderSnapshot().getOrThrow().state,
        )
    }

    @Test
    fun `repeated render samples are deterministic`() {
        val engine = engineWithInterpolation()
        engine.reconcile(state(0L, localX = 0.0, remoteX = 0.0).toSnapshot().getOrThrow())
        engine.reconcile(state(10L, localX = 0.0, remoteX = 100.0).toSnapshot().getOrThrow())

        val first = engine.renderState(4.25)
        val second = engine.renderState(4.25)
        assertEquals(first.players, second.players)
        assertEquals(first.sampledRemoteTick, second.sampledRemoteTick)
        assertEquals(42.5, first.remotePlayers.single().x, 1e-9)
    }

    private fun engineWithInterpolation() = PredictionEngine(
        LOCAL,
        remoteInterpolation = RemoteInterpolationConfig(interpolationDelayTicks = 0),
    )

    private fun state(tick: Long, localX: Double, remoteX: Double) = NetworkWorldState(
        tick = tick,
        players = listOf(
            PlayerWorldState(LOCAL, localX, 0.0, 0.0, 0.0, 0.0),
            PlayerWorldState(REMOTE, remoteX, 0.0, 0.0, 0.0, 0.0),
        ),
    )

    companion object {
        private const val LOCAL = "player-1"
        private const val REMOTE = "player-2"
    }
}
