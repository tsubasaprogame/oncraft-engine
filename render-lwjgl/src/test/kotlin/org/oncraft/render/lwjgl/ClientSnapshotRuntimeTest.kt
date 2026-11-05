package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderCombat
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderModuleState
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClientSnapshotRuntimeTest {
    @Test
    fun `one advance fans a fresh snapshot out to every consumer`() {
        val calls = mutableListOf<String>()
        val runtime = runtime(calls)
        runtime.accept(snapshot(sequence = 1, speed = 1.0))
        val first = runtime.advance(0)
        runtime.accept(snapshot(sequence = 2, speed = 1.0, broken = true))

        val second = runtime.advance(100)

        assertEquals(1, first.snapshot?.sequence)
        assertEquals(2, second.snapshot?.sequence)
        assertEquals(
            listOf(
                "listener",
                "engine:ship:sol:player",
                "listener",
                "move:ship:sol:player",
                "audio/combat/module_break.wav",
            ),
            calls,
        )
    }

    @Test
    fun `stale and repeated snapshots never reach consumers`() {
        val calls = mutableListOf<String>()
        val runtime = runtime(calls)
        assertTrue(runtime.accept(snapshot(sequence = 2)))
        assertFalse(runtime.accept(snapshot(sequence = 1, broken = true)))
        assertFalse(runtime.accept(snapshot(sequence = 2, broken = true)))

        val frame = runtime.advance(0)

        assertEquals(2, frame.snapshot?.sequence)
        assertEquals(false, frame.snapshot?.ships?.single()?.modules?.single()?.broken)
        assertEquals(listOf("listener"), calls)
    }

    @Test
    fun `advance coalesces accepted snapshots before fanout`() {
        val calls = mutableListOf<String>()
        val runtime = runtime(calls)
        runtime.accept(snapshot(sequence = 1, x = 1f))
        runtime.accept(snapshot(sequence = 2, x = 2f))

        val frame = runtime.advance(0)

        assertEquals(2f, frame.snapshot?.ships?.single()?.position?.x)
        assertEquals(1, calls.count { it == "listener" })
    }

    @Test
    fun `system switch accepts a new sequence epoch without old interpolation`() {
        val calls = mutableListOf<String>()
        val runtime = runtime(calls)
        runtime.accept(snapshot(sequence = 5, systemId = "sol", x = 10f))
        runtime.advance(0)

        assertTrue(runtime.accept(snapshot(sequence = 1, systemId = "alpha", x = 50f)))
        val frame = runtime.advance(100)

        assertEquals("alpha", frame.snapshot?.systemId)
        assertEquals(1, frame.snapshot?.sequence)
        assertEquals(50f, frame.snapshot?.ships?.single()?.position?.x)
    }

    @Test
    fun `visual and combat timing continue without another snapshot`() {
        val calls = mutableListOf<String>()
        val runtime = runtime(calls)
        runtime.accept(snapshot(sequence = 1, combat = combatWithShot()))

        val first = runtime.advance(0)
        val later = runtime.advance(800)

        assertEquals(0f, first.activeShots.single().ageTicks)
        assertEquals(1f, later.activeShots.single().ageTicks)
        assertEquals(
            listOf("listener", "audio/combat/laser.wav", "audio/combat/hit.wav"),
            calls,
        )
    }

    @Test
    fun `empty runtime produces an empty frame without side effects`() {
        val calls = mutableListOf<String>()
        val runtime = runtime(calls)

        val frame = runtime.advance(0)

        assertNull(frame.snapshot)
        assertTrue(frame.activeShots.isEmpty())
        assertTrue(calls.isEmpty())
    }

    private fun runtime(calls: MutableList<String>) = ClientSnapshotRuntime(
        interpolator = SnapshotInterpolator(tickNanos = 100),
        volleyTimeline = VolleyTimeline(tickNanos = 100),
        spatialAudioListener = SpatialAudioListener { _, _, _ -> calls += "listener" },
        engineAudioScene = EngineAudioScene(
            playLoopAt = { key, _, _ -> calls += "engine:$key" },
            setLoopPosition = { key, _ -> calls += "move:$key" },
            stopLoopAt = { key -> calls += "stop:$key" },
        ),
        moduleBreakAudioScene = ModuleBreakAudioScene { id, _ -> calls += id },
        combatAudioTimeline = CombatAudioTimeline(tickNanos = 100) { id, _ -> calls += id },
    )

    private fun snapshot(
        sequence: Long,
        systemId: String = "sol",
        x: Float = 0f,
        speed: Double = 0.0,
        broken: Boolean = false,
        combat: RenderCombat? = null,
    ) = RenderSnapshot(
        sequence = sequence,
        tick = sequence,
        systemId = systemId,
        worldPhase = if (combat == null) RenderWorldPhase.PLANNING else RenderWorldPhase.RESOLVING,
        ships = listOf(
            RenderShip(
                id = "player",
                player = true,
                position = RenderPoint(x, 0f),
                heading = 0.0,
                speed = speed,
                hullHp = 100,
                maxHullHp = 100,
                shieldHp = 0,
                maxShieldHp = 0,
                modelId = "scout",
                modules = listOf(RenderModuleState(3, "shield_mk1", true, 100, broken)),
            ),
        ),
        bodies = emptyList(),
        combat = combat,
        location = RenderLocation(kind = RenderLocationKind.SPACE, systemId = systemId),
    )

    private fun combatWithShot() = RenderCombat(
        turnNumber = 1,
        resolutionTicksTotal = 100,
        tickRemaining = 95,
        sharedTargetId = null,
        lastShots = listOf(
            RenderShot(
                shooterId = "npc",
                targetId = "player",
                from = RenderPoint(0f, 0f),
                to = RenderPoint(10f, 0f),
                damage = 10,
                moduleId = "laser_mk1",
                slotIndex = 0,
                damageType = "LASER",
                volleyIndex = 0,
                delayTicks = 5,
            ),
        ),
    )
}
