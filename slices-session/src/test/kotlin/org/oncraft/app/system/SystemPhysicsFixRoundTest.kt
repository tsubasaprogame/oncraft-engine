package org.oncraft.app.system

import org.oncraft.entity.model.Coordinates
import org.oncraft.physics.BodyDef
import org.oncraft.physics.BodyType
import org.oncraft.physics.Circle
import org.oncraft.physics.Transform
import org.oncraft.replay.save.AutoSaveService
import org.oncraft.replay.save.SessionSnapshotter
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SystemPhysicsFixRoundTest {

    private val dir: Path = createTempDirectory("oncraft-physics-fix-round")

    @AfterTest
    fun cleanUp() {
        runCatching {
            Files.walk(dir).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    @Test
    fun `save after last dynamic removal reloads as initialized empty world`() {
        val session = session(definitions = definitions("dynamic"), initialState = initialState())
        assertNotNull(session.physics.body("dynamic"))
        session.replaceState(
            initialState().copy(
                physics = org.oncraft.system.state.SystemPhysicsSnapshot(),
            ),
        )
        assertNull(session.physics.body("dynamic"))

        val restored = restore(session.state)

        assertTrue(restored.state.physics.dynamicBodies.isEmpty())
        assertNull(restored.physics.body("dynamic"))
    }

    @Test
    fun `combat and noncombat emit identical full event payloads across world replacements`() {
        val nonCombatEvents = mutableListOf<SystemPhysicsEvent>()
        val combatEvents = mutableListOf<SystemPhysicsEvent>()
        val nonCombat = session(definitions("a", "b"), initialState(), nonCombatEvents)
        val combat = session(definitions("a", "b"), initialState(), combatEvents)
        nonCombat.startTurn()
        combat.startCombat("enemy")
        combat.startTurn()

        repeat(2) {
            nonCombat.tick(1)
            combat.tick(1)
        }

        assertEquals(nonCombatEvents, combatEvents)
        assertEquals(nonCombat.state, combat.state)
    }

    @Test
    fun `live and filesystem replay emit identical full event payloads`() {
        val liveEvents = mutableListOf<SystemPhysicsEvent>()
        val replayEvents = mutableListOf<SystemPhysicsEvent>()
        val live = session(definitions("a", "b"), initialState(), liveEvents)
        live.tick(1)
        val savedState = live.state
        liveEvents.clear()

        live.tick(1)
        val replayed = restore(savedState, replayEvents)
        replayed.tick(1)

        assertEquals(liveEvents, replayEvents)
        assertEquals(live.state, replayed.state)
    }

    private fun restore(state: SystemState, events: MutableList<SystemPhysicsEvent> = mutableListOf()): SystemSession {
        val service = AutoSaveService(dir)
        val snapshotter = SessionSnapshotter(service)
        val save = snapshotter.capture(state, player = null, seed = 7L)
        assertNotNull(save)
        assertTrue(service.write(save))
        val restoredState = snapshotter.restore(assertNotNull(service.read()))?.first
        assertNotNull(restoredState)
        return session(definitions("a", "b", "dynamic"), restoredState, events)
    }

    private fun session(
        definitions: List<BodyDef>,
        initialState: SystemState,
        events: MutableList<SystemPhysicsEvent> = mutableListOf(),
    ) = SystemSession(
        map = map(),
        playerShipId = "player",
        initialState = initialState,
        dynamicBodyDefinitions = definitions,
        physicsEventSink = events::add,
    )

    private fun initialState() = SystemState(
        systemId = "sys",
        ships = listOf(ship("player", 100), ship("enemy", 200)).associateBy { it.shipId },
    )

    private fun ship(id: String, x: Int) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "tpl", name = id),
        coordinates = Coordinates(x, 100),
        controller = if (id == "player") ControllerType.PLAYER_MANUAL else ControllerType.AI_PIRATE,
    )

    private fun definitions(vararg ids: String) = ids.map { id ->
        BodyDef(
            entityId = id,
            shape = Circle(0.5f),
            type = BodyType.DYNAMIC,
            transform = Transform(if (id == "a") -0.5f else 0.5f, 0f),
        )
    }

    private fun map() = StarSystem(
        id = "sys",
        name = "Test",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
    )
}
