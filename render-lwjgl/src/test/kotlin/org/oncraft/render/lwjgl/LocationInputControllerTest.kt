package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderFacility
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocationInputControllerTest {
    @Test
    fun `landing request targets the nearest body in planning space`() {
        var nextId = 0
        val controller = LocationInputController { "cmd-${++nextId}" }

        val command = controller.requestLanding(snapshot())

        assertEquals(
            RenderCommand(commandId = "cmd-1", kind = RenderCommandKind.REQUEST_LANDING, targetId = "moon"),
            command,
        )
    }

    @Test
    fun `landing key manually completes pending inside zone`() {
        val controller = LocationInputController { "cmd-1" }

        val command = controller.requestLanding(
            snapshot(tick = 100, pending = RenderLanding("moon", 10), landable = listOf("moon")),
        )

        assertEquals(RenderCommandKind.COMPLETE_LANDING, command?.kind)
        assertEquals("moon", command?.targetId)
        assertEquals("cmd-1", command?.commandId)
    }

    @Test
    fun `landing request is ignored outside planning space`() {
        val controller = LocationInputController { error("No command id should be requested") }

        assertNull(controller.requestLanding(snapshot(phase = RenderWorldPhase.RESOLVING)))
        assertNull(controller.requestLanding(snapshot(kind = RenderLocationKind.PLANET)))
        assertNull(controller.requestLanding(snapshot(bodies = emptyList())))
    }

    @Test
    fun `manual completion is withheld while resolving`() {
        val controller = LocationInputController { error("No command id should be requested") }

        val command = controller.requestLanding(
            snapshot(tick = 100, phase = RenderWorldPhase.RESOLVING, pending = RenderLanding("moon", 10)),
        )

        assertNull(command)
    }

    @Test
    fun `manual completion requires the host can land projection`() {
        val controller = LocationInputController { error("No command id should be requested") }

        val command = controller.requestLanding(
            snapshot(tick = 100, pending = RenderLanding("moon", 10), landable = emptyList()),
        )

        assertNull(command)
    }

    @Test
    fun `each landing key press is manual and does not inspect request ticks`() {
        var nextId = 0
        val controller = LocationInputController { "cmd-${++nextId}" }
        val ready = snapshot(tick = 11, pending = RenderLanding("moon", 10))

        val first = controller.requestLanding(ready)
        val second = controller.requestLanding(ready.copy(tick = 12, sequence = 2))

        assertEquals(RenderCommandKind.COMPLETE_LANDING, first?.kind)
        assertEquals(RenderCommandKind.COMPLETE_LANDING, second?.kind)
        assertEquals(listOf("cmd-1", "cmd-2"), listOf(first?.commandId, second?.commandId))
    }

    @Test
    fun `cleared host pending permits a new landing request`() {
        val controller = LocationInputController { "cmd-1" }

        val command = controller.requestLanding(snapshot(tick = 101, pending = null))

        assertEquals(RenderCommandKind.REQUEST_LANDING, command?.kind)
        assertEquals("moon", command?.targetId)
    }

    @Test
    fun `a fresh controller offers manual completion from a reconnect snapshot`() {
        val controller = LocationInputController { "reconnected" }

        val command = controller.requestLanding(snapshot(tick = 150, pending = RenderLanding("moon", 10)))

        assertEquals(RenderCommandKind.COMPLETE_LANDING, command?.kind)
        assertEquals("moon", command?.targetId)
        assertEquals("reconnected", command?.commandId)
    }

    @Test
    fun `facility number uses its one based list position rather than its id`() {
        var nextId = 0
        val controller = LocationInputController { "cmd-${++nextId}" }
        val planet = snapshot(kind = RenderLocationKind.PLANET)

        val second = controller.enterFacility(planet, 2)
        val first = controller.enterFacility(planet, 1)

        assertEquals("facility-90", second?.targetId)
        assertEquals(RenderCommandKind.ENTER_FACILITY, second?.kind)
        assertEquals("facility-7", first?.targetId)
        assertEquals(listOf("cmd-1", "cmd-2"), listOf(second?.commandId, first?.commandId))
        assertNull(controller.enterFacility(planet, 0))
        assertNull(controller.enterFacility(planet, 3))
        assertNull(controller.enterFacility(planet, 10))
    }

    @Test
    fun `location commands are accepted only in their own modes`() {
        var nextId = 0
        val controller = LocationInputController { "cmd-${++nextId}" }
        val planet = snapshot(kind = RenderLocationKind.PLANET)
        val facility = snapshot(kind = RenderLocationKind.FACILITY)

        assertEquals(RenderCommandKind.TAKEOFF, controller.takeoff(planet)?.kind)
        assertEquals(RenderCommandKind.TAKEOFF, controller.takeoff(facility)?.kind)
        assertEquals(RenderCommandKind.LEAVE_FACILITY, controller.leaveFacility(facility)?.kind)
        assertNull(controller.takeoff(snapshot()))
        assertNull(controller.leaveFacility(planet))
        assertNull(controller.enterFacility(facility, 1))
        assertNull(controller.requestLanding(planet.copy(tick = 100, location = planet.location.copy(
            pendingLanding = RenderLanding("moon", 10),
            landableTargetIds = listOf("moon"),
        ))))
    }

    private fun snapshot(
        tick: Long = 1,
        sequence: Long = 1,
        phase: RenderWorldPhase = RenderWorldPhase.PLANNING,
        kind: RenderLocationKind = RenderLocationKind.SPACE,
        pending: RenderLanding? = null,
        landable: List<String> = listOf("moon", "planet"),
        bodies: List<RenderBody> = listOf(
            body("planet", RenderBodyKind.PLANET, 30f, 40f),
            body("moon", RenderBodyKind.MOON, 6f, 8f),
        ),
    ) = RenderSnapshot(
        sequence = sequence,
        tick = tick,
        systemId = "sol",
        worldPhase = phase,
        ships = listOf(
            RenderShip(
                id = "player",
                player = true,
                position = RenderPoint(0f, 0f),
                heading = 0.0,
                speed = 0.0,
                hullHp = 100,
                maxHullHp = 100,
                shieldHp = 0,
                maxShieldHp = 0,
                modelId = "scout",
            ),
        ),
        bodies = bodies,
        location = RenderLocation(
            kind = kind,
            systemId = "sol",
            planetId = if (kind == RenderLocationKind.SPACE) null else "planet",
            facilityId = if (kind == RenderLocationKind.FACILITY) "facility-90" else null,
            facilities = listOf(
                RenderFacility("facility-7", "Seven", "BAR"),
                RenderFacility("facility-90", "Ninety", "DOCK"),
            ),
            landableTargetIds = landable,
            pendingLanding = pending,
        ),
    )

    private fun body(id: String, kind: RenderBodyKind, x: Float, y: Float) = RenderBody(
        id = id,
        kind = kind,
        position = RenderPoint(x, y),
        radius = 10f,
        modelId = id,
    )
}
