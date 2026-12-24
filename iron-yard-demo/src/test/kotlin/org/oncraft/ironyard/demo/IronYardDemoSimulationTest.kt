package org.oncraft.ironyard.demo

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IronYardDemoSimulationTest {
    private fun command(
        id: String,
        keys: List<String>? = null,
        action: String? = null,
        value: Double? = null,
        schema: Int = RENDER_SCHEMA_VERSION,
        kind: RenderCommandKind = RenderCommandKind.SET_IRON_YARD_INPUT,
    ) = RenderCommand(
        schemaVersion = schema,
        commandId = id,
        kind = kind,
        ironYardKeys = keys,
        ironYardAction = action,
        ironYardValue = value,
    )

    @Test
    fun `held keys pressed in shop or before go are not dropped after reset clears keys`() {
        val demo = IronYardDemoSimulation(publishEveryTicks = 1L)
        val sim = demo.simulation

        // 1) Player holds W in the shop and presses go on the next tick (keys message sent before action).
        demo.handleCommand(command("early-keys", keys = listOf("KeyW")))
        demo.handleCommand(command("go-action", action = "go"))
        repeat(12) { demo.stepTick() }
        assertEquals(IronYardSimulation.State.PLAYING, sim.state)
        assertTrue("KeyW" in sim.keys, "held W must be applied after go resets keys: ${sim.keys}")
        // Clear countdown to drive and verify acceleration under held key.
        sim.ready = 0.0
        repeat(60) { demo.stepTick() }
        val speedAfterW = kotlin.math.hypot(sim.cars[sim.sel].vx, sim.cars[sim.sel].vz)
        assertTrue(speedAfterW > 150.0, "held W after go accelerates car, speed=$speedAfterW")

        // 2) Key released over wire is removed from sim.keys.
        demo.handleCommand(command("release-w", keys = emptyList()))
        demo.stepTick()
        assertTrue("KeyW" !in sim.keys)

        // 3) Holding W through KeyR reset (which clears sim.keys via setState) keeps W held afterwards.
        demo.handleCommand(command("hold-again", keys = listOf("KeyW")))
        demo.stepTick()
        assertTrue("KeyW" in sim.keys)
        demo.handleCommand(command("press-r", keys = listOf("KeyW", "KeyR")))
        demo.stepTick()
        assertTrue("KeyW" in sim.keys, "W must remain held after KeyR reset clears keys: ${sim.keys}")
        assertTrue("KeyR" !in sim.keys, "KeyR is one-shot and must not stay in driving key set")
    }

    @Test
    fun `initial snapshot exposes shop hud and first person camera`() {
        val demo = IronYardDemoSimulation()
        val snapshot = demo.initialSnapshot()
        assertEquals("iron-yard", snapshot.systemId)
        assertEquals(0L, snapshot.tick)
        assertEquals(0L, snapshot.sequence)
        val camera = assertNotNull(snapshot.camera)
        assertEquals(org.oncraft.render.api.RenderCameraMode.FIRST_PERSON, camera.mode)
        assertTrue((camera.fov ?: 0f) > 0f)

        val hud = assertNotNull(snapshot.ironYardHud)
        assertEquals("menu", hud.state)
        assertEquals("shop", hud.mode)
        assertEquals(7, hud.selectedCar)
        assertEquals("#76  /  REDLINE", hud.status)
        assertEquals(10, hud.options.size)
        assertTrue(hud.specBars.isNotEmpty())
        assertTrue(hud.presetActive.isNotEmpty())
        assertTrue(hud.paintVisible)
        assertEquals("#c43421", hud.paintValue)
        assertEquals(45, hud.velocityKmh)
        assertEquals(0, hud.angleTest)
        assertEquals("Звук: вкл", hud.soundLabel)
        assertEquals("Тряска: вкл", hud.kickLabel)
        assertTrue(hud.recoil)
        assertFalse(hud.muted)
        assertEquals("2:00", hud.timer)
        assertEquals("РАУНД 1 / 3", hud.heatLabel)
        assertEquals("", hud.signal)
        assertEquals(0, hud.signalCountdown)
        assertEquals(0, hud.speedKmh)
        assertEquals("N", hud.gear)
        assertEquals(9, hud.carNames.size)
        assertEquals(9, hud.radar.size)
        val me = hud.radar.single { it.player }
        assertEquals(50.0, me.x, 1e-6)
        assertEquals(50.0, me.y, 1e-6)
        assertTrue(me.visible)
        assertEquals(0L, demo.tick)
    }

    @Test
    fun `rejects wrong schema kind and malformed payload`() {
        val demo = IronYardDemoSimulation()

        fun reject(cmd: RenderCommand, code: String) {
            val ack = demo.handleCommand(cmd)
            assertFalse(ack.accepted, "expected rejection $code for $cmd")
            assertEquals(code, ack.code)
            assertEquals(cmd.commandId, ack.commandId)
            assertEquals(RENDER_SCHEMA_VERSION, ack.schemaVersion)
        }

        fun accept(cmd: RenderCommand): CommandAck {
            val ack = demo.handleCommand(cmd)
            assertTrue(ack.accepted, "expected accept for $cmd, got $ack")
            return ack
        }

        reject(command("schema", action = "go", schema = 2), "INCOMPATIBLE_SCHEMA")
        reject(
            command("kind", action = "go", kind = RenderCommandKind.START_TURN),
            "UNSUPPORTED_COMMAND",
        )
        reject(command("nan", action = "turn", value = Double.NaN), "INVALID_INPUT")
        reject(command("inf", keys = listOf("KeyW"), value = Double.POSITIVE_INFINITY), "INVALID_INPUT")
        reject(command("unknown-action", action = "bogus"), "INVALID_INPUT")
        reject(command("bad-pick", action = "pick:9"), "INVALID_INPUT")
        reject(command("bad-category", action = "category:19"), "INVALID_INPUT")
        reject(command("bad-angle", action = "angleTest:-1"), "INVALID_INPUT")
        reject(command("bad-velocity", action = "velocity", value = 30.0), "INVALID_INPUT")
        reject(command("bad-paint", action = "paint:red"), "INVALID_INPUT")
        reject(command("bad-tune", action = "tune:0"), "INVALID_INPUT")
        reject(command("bad-key", keys = listOf("KeyW;drop")), "INVALID_INPUT")
        reject(command("too-many-keys", keys = List(17) { "Key$it" }), "INVALID_INPUT")
        reject(command("empty"), "INVALID_INPUT")
        reject(command("value-only", value = 1.0), "INVALID_INPUT")

        accept(command("ok-keys", keys = listOf("KeyW", "ShiftLeft")))
        accept(command("ok-action", action = "go"))
        accept(command("ok-value", action = "pick", value = 2.0))
    }

    @Test
    fun `actions drive garage test lab pause and resume`() {
        val demo = IronYardDemoSimulation()

        fun act(action: String, value: Double? = null): org.oncraft.render.api.RenderIronYardHud {
            val ack = demo.handleCommand(command(action, action = action, value = value))
            assertTrue(ack.accepted, "action $action rejected: $ack")
            return assertNotNull(demo.stepTick()?.ironYardHud)
        }

        var hud = act("pick:3")
        assertEquals(3, hud.selectedCar)
        assertEquals("Потяни за машину, чтобы повернуть", hud.note)

        hud = act("pick", 5.0)
        assertEquals(5, hud.selectedCar)

        hud = act("category:2")
        assertEquals(2, hud.category)
        hud = act("tune:2:4")
        assertEquals("Установлено · потяни для обзора", hud.note)
        assertEquals(4, demo.currentSnapshot().cars[5].cfg[2])

        hud = act("velocity", 65.0)
        assertEquals(65, hud.velocityKmh)

        hud = act("sound")
        assertTrue(hud.muted)
        assertEquals("Звук: выкл", hud.soundLabel)
        hud = act("sound")
        assertFalse(hud.muted)
        assertEquals("Звук: вкл", hud.soundLabel)

        hud = act("kick")
        assertFalse(hud.recoil)
        assertEquals("Тряска: выкл", hud.kickLabel)
        hud = act("kick")
        assertTrue(hud.recoil)
        assertEquals("Тряска: вкл", hud.kickLabel)

        hud = act("category", 0.0)
        hud = act("paint:#112233")
        assertEquals("#112233", hud.paintValue)
        assertEquals("RGB", hud.optionIndex)
        hud = act("stock")
        assertEquals("СТОК", hud.optionIndex)

        hud = act("angleTest", 1.0)
        assertEquals(1, hud.angleTest)
        assertEquals("shop", hud.mode)

        hud = act("test")
        assertEquals("test", hud.mode)
        assertEquals("menu", hud.state)
        assertEquals("Мастерская", hud.testLabel)
        assertTrue(hud.status.startsWith("ИСПЫТАНИЕ"))
        assertEquals("ИСПЫТАНИЕ  /  КОРМА", hud.status)

        hud = act("fresh")
        assertEquals("test", hud.mode)
        assertEquals("menu", hud.state)
        assertEquals(1, demo.currentSnapshot().round)

        hud = act("strike")
        assertEquals(2, demo.currentSnapshot().round)

        hud = act("back")
        assertEquals("shop", hud.mode)
        assertEquals("menu", hud.state)
        assertEquals(demo.currentSnapshot().statusText, hud.status)

        hud = act("go")
        assertEquals("playing", hud.state)
        assertEquals(3.0 - 1.0 / 60.0, demo.currentSnapshot().ready, 1e-9)

        hud = act("pause")
        assertEquals("paused", hud.state)
        assertEquals("Пауза", hud.message)
        assertEquals("Продолжить", hud.againLabel)

        hud = act("again")
        assertEquals("playing", hud.state)
        assertEquals("Ещё раз", hud.againLabel)
    }

    @Test
    fun `held keys drive the car and nitro drains deterministically`() {
        fun run(): String {
            val demo = IronYardDemoSimulation()
            assertTrue(demo.handleCommand(command("go", action = "go")).accepted)
            repeat(4) { demo.stepTick() }
            assertEquals("playing", demo.lastRenderSnapshot()!!.ironYardHud!!.state)

            assertTrue(
                demo.handleCommand(command("press", keys = listOf("KeyW", "ShiftLeft"))).accepted,
            )
            repeat(230) { demo.stepTick() }
            val snapshot = checkNotNull(demo.lastRenderSnapshot())
            val hud = checkNotNull(snapshot.ironYardHud)
            assertTrue(hud.speedKmh > 5, "speed=${hud.speedKmh}")
            assertTrue(hud.nos < 100.0, "nos=${hud.nos}")
            assertTrue(hud.boosting)
            assertTrue(hud.gear.startsWith("D"), "gear=${hud.gear}")
            assertTrue(hud.stats.contains("из 9"), "stats=${hud.stats}")
            assertEquals(demo.tick, snapshot.tick)

            // Pause via the KeyP edge, then resume with another KeyP press.
            demo.handleCommand(command("p", keys = listOf("KeyW", "ShiftLeft", "KeyP")))
            demo.stepTick()
            assertEquals("paused", demo.lastRenderSnapshot()!!.ironYardHud!!.state)
            demo.handleCommand(command("p-up", keys = listOf("KeyW", "ShiftLeft")))
            demo.stepTick()
            demo.handleCommand(command("p2", keys = listOf("KeyW", "ShiftLeft", "KeyP")))
            demo.stepTick()
            assertEquals("playing", demo.lastRenderSnapshot()!!.ironYardHud!!.state)

            // Releasing all keys stops the throttle.
            demo.handleCommand(command("release", keys = emptyList()))
            repeat(2) { demo.stepTick() }
            assertTrue(demo.currentSnapshot().keys.isEmpty())
            return RenderJson.encode(checkNotNull(demo.lastRenderSnapshot()))
        }

        assertEquals(run(), run())
    }

    @Test
    fun `KeyR resets the running race and publishEveryTicks throttles snapshots`() {
        val demo = IronYardDemoSimulation(publishEveryTicks = 3L)
        assertTrue(demo.handleCommand(command("go", action = "go")).accepted)
        assertNull(demo.stepTick())
        assertNull(demo.stepTick())
        val first = assertNotNull(demo.stepTick())
        assertEquals(3L, first.tick)
        assertEquals("playing", first.ironYardHud!!.state)

        demo.handleCommand(command("press", keys = listOf("KeyW")))
        repeat(10) { demo.stepTick() }
        assertTrue(demo.currentSnapshot().keys.contains("KeyW"))

        demo.handleCommand(command("r", keys = listOf("KeyW", "KeyR")))
        var snap: RenderSnapshot? = null
        repeat(3) {
            val s = demo.stepTick()
            if (s != null) snap = s
        }
        val reset = assertNotNull(snap)
        assertEquals("playing", reset.ironYardHud!!.state)
        val sim = demo.currentSnapshot()
        assertEquals(0.0, sim.time, 1e-9)
        assertTrue(sim.ready > 2.9, "ready=${sim.ready}")
        // Physically held W is still down on keyboard after R reset -> stays applied,
        // while one-shot KeyR itself is not kept in driving keys.
        assertEquals(setOf("KeyW"), sim.keys)
        val readyAfterReset = sim.ready
        repeat(6) { demo.stepTick() }
        assertTrue(
            sim.ready < readyAfterReset,
            "holding KeyR must not re-trigger reset every tick: ready $readyAfterReset -> ${sim.ready}",
        )
    }
}
