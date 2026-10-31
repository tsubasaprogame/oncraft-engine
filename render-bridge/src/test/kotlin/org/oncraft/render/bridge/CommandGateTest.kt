package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommandGateTest {
    @Test
    fun `start turn is applied once and completed duplicate gets same ack`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val command = RenderCommand(commandId = "turn-1", kind = RenderCommandKind.START_TURN)

        // Act
        val pending = gate.submit(command)
        val first = gate.drain(session)
        val duplicate = gate.submit(command)
        val second = gate.drain(session)

        // Assert
        assertNull(pending)
        assertEquals(1, first.size)
        assertTrue(first.single().accepted)
        assertEquals(first.single(), duplicate)
        assertTrue(second.isEmpty())
        assertEquals(WorldPhase.RESOLVING, session.worldPhase)
        assertEquals(1, session.commandLog.size())
    }

    @Test
    fun `autopilot command reaches player at tick boundary`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val command = RenderCommand(
            commandId = "move-1",
            kind = RenderCommandKind.SET_AUTOPILOT,
            x = 120,
            y = 240,
        )

        // Act
        assertNull(gate.submit(command))
        val beforeDrain = session.playerShip()?.targetCoordinates
        val acknowledgements = gate.drain(session)

        // Assert
        assertNull(beforeDrain)
        assertTrue(acknowledgements.single().accepted)
        assertEquals(Coordinates(120, 240), session.playerShip()?.targetCoordinates)
    }

    @Test
    fun `invalid and domain rejected commands do not mutate state`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val original = session.state
        val invalid = listOf(
            RenderCommand(schemaVersion = RENDER_SCHEMA_VERSION + 1, commandId = "version", kind = RenderCommandKind.START_TURN),
            RenderCommand(commandId = "", kind = RenderCommandKind.START_TURN),
            RenderCommand(commandId = "coordinates", kind = RenderCommandKind.SET_AUTOPILOT, x = 10),
            RenderCommand(commandId = "missing-x", kind = RenderCommandKind.SET_AUTOPILOT, y = 10),
        )

        // Act
        val validationAcks = invalid.map { assertNotNull(gate.submit(it)) }
        session.startTurn()
        val domainAck = gate.drain(session).let {
            gate.submit(RenderCommand(commandId = "turn-again", kind = RenderCommandKind.START_TURN))
            gate.drain(session).single()
        }

        // Assert
        assertEquals(
            listOf("INCOMPATIBLE_SCHEMA", "INVALID_COMMAND_ID", "INVALID_COORDINATES", "INVALID_COORDINATES"),
            validationAcks.map { it.code },
        )
        assertTrue(validationAcks.none(CommandAck::accepted))
        assertFalse(domainAck.accepted)
        assertEquals("DOMAIN_REJECTED", domainAck.code)
        assertEquals(original, session.state)
    }

    @Test
    fun `domain rejection without a message gets a stable fallback`() {
        // Arrange
        val realSession = session()
        val rejectingSession = object : FlightSession by realSession {
            override fun startTurn(): org.oncraft.core.errors.Result<SystemState> =
                org.oncraft.core.errors.Result.Failure(Throwable())
        }
        val gate = CommandGate()
        gate.submit(RenderCommand(commandId = "no-message", kind = RenderCommandKind.START_TURN))

        // Act
        val ack = gate.drain(rejectingSession).single()

        // Assert
        assertFalse(ack.accepted)
        assertEquals("Command rejected", ack.message)
    }

    @Test
    fun `duplicate while command is in flight is not applied twice`() {
        // Arrange
        val realSession = session()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blockingSession = object : FlightSession by realSession {
            override fun startTurn(): org.oncraft.core.errors.Result<SystemState> {
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                return realSession.startTurn()
            }
        }
        val gate = CommandGate()
        val command = RenderCommand(commandId = "slow-turn", kind = RenderCommandKind.START_TURN)
        assertNull(gate.submit(command))
        val executor = Executors.newSingleThreadExecutor()
        try {
            // Act
            val drained = executor.submit<List<CommandAck>> { gate.drain(blockingSession) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val duplicate = gate.submit(command)
            release.countDown()
            val result = drained.get(5, TimeUnit.SECONDS)

            // Assert
            assertEquals("ALREADY_PENDING", duplicate?.code)
            assertTrue(result.single().accepted)
            assertEquals(1, realSession.commandLog.size())
            assertEquals(result.single(), gate.submit(command))
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `concurrent duplicates produce one domain mutation`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val command = RenderCommand(commandId = "race", kind = RenderCommandKind.START_TURN)
        val workers = 8
        val ready = CountDownLatch(workers)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workers)
        try {
            val submissions = (1..workers).map {
                executor.submit<CommandAck?> {
                    ready.countDown()
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    gate.submit(command)
                }
            }

            // Act
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            val acknowledgements = submissions.map { it.get(5, TimeUnit.SECONDS) }
            val drained = gate.drain(session)

            // Assert
            assertEquals(1, acknowledgements.count { it == null })
            assertEquals(7, acknowledgements.count { it?.code == "ALREADY_PENDING" })
            assertEquals(1, drained.size)
            assertEquals(1, session.commandLog.size())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `combat batch starts once and assigns independent weapon targets`() {
        // Arrange
        val session = combatSession()
        val gate = CommandGate()
        val start = RenderCommand(
            commandId = "start",
            kind = RenderCommandKind.START_COMBAT,
            targetId = "npc-a",
        )
        val first = RenderCommand(
            commandId = "first",
            kind = RenderCommandKind.SET_WEAPON_TARGET,
            slotIndex = 2,
            targetId = "npc-a",
        )
        val second = RenderCommand(
            commandId = "second",
            kind = RenderCommandKind.SET_WEAPON_TARGET,
            slotIndex = 7,
            targetId = "npc-b",
        )

        // Act
        assertNull(gate.submit(start))
        val pendingDuplicate = gate.submit(start)
        assertNull(gate.submit(first))
        assertNull(gate.submit(second))
        val acknowledgements = gate.drain(session)
        val completedDuplicate = gate.submit(start)
        val afterDuplicate = gate.drain(session)

        // Assert
        assertEquals("ALREADY_PENDING", pendingDuplicate?.code)
        assertEquals(listOf("start", "first", "second"), acknowledgements.map { it.commandId })
        assertTrue(acknowledgements.all { it.accepted })
        assertEquals(acknowledgements.first(), completedDuplicate)
        assertTrue(afterDuplicate.isEmpty())
        val plan = assertNotNull(session.combatState).planFor(session.playerShipId)
        assertEquals(mapOf(2 to "npc-a", 7 to "npc-b"), plan.weaponTargets)
        assertEquals(3, session.commandLog.size())
    }

    @Test
    fun `explicit combat start and weapon assignment succeed in separate drains`() {
        // Arrange
        val session = combatSession()
        val gate = CommandGate()
        val start = RenderCommand(
            commandId = "split-start",
            kind = RenderCommandKind.START_COMBAT,
            targetId = "npc-a",
        )
        val assignment = RenderCommand(
            commandId = "split-assignment",
            kind = RenderCommandKind.SET_WEAPON_TARGET,
            slotIndex = 2,
            targetId = "npc-a",
        )

        // Act
        assertNull(gate.submit(start))
        val startAck = gate.drain(session).single()
        assertNull(gate.submit(assignment))
        val assignmentAck = gate.drain(session).single()

        // Assert
        assertTrue(startAck.accepted)
        assertTrue(assignmentAck.accepted)
        assertTrue(session.inCombat)
        val plan = assertNotNull(session.combatState).planFor(session.playerShipId)
        assertEquals(mapOf(2 to "npc-a"), plan.weaponTargets)
        assertEquals(2, session.commandLog.size())
    }

    @Test
    fun `clearing one weapon target preserves the other`() {
        // Arrange
        val session = combatSession()
        session.startCombat("npc-a")
        session.combatSetWeaponTarget(2, "npc-a")
        session.combatSetWeaponTarget(7, "npc-b")
        val gate = CommandGate()
        gate.submit(
            RenderCommand(
                commandId = "clear-first",
                kind = RenderCommandKind.CLEAR_WEAPON_TARGET,
                slotIndex = 2,
            )
        )

        // Act
        val ack = gate.drain(session).single()

        // Assert
        assertTrue(ack.accepted)
        val targets = assertNotNull(session.combatState).planFor(session.playerShipId).weaponTargets
        assertEquals(mapOf(7 to "npc-b"), targets)
    }

    @Test
    fun `clearing a target does not require an existing weapon slot`() {
        // Arrange
        val session = combatSession()
        session.startCombat("npc-a")
        val gate = CommandGate()
        gate.submit(
            RenderCommand(
                commandId = "clear-stale",
                kind = RenderCommandKind.CLEAR_WEAPON_TARGET,
                slotIndex = 4,
            )
        )

        // Act
        val ack = gate.drain(session).single()

        // Assert
        assertTrue(ack.accepted)
        assertEquals(2, session.commandLog.size())
    }

    @Test
    fun `structural validation rejects blank targets and invalid slot indexes`() {
        // Arrange
        val session = combatSession()
        val gate = CommandGate()
        val original = session.state
        val commands = listOf(
            RenderCommand(commandId = "start-missing-target", kind = RenderCommandKind.START_COMBAT),
            RenderCommand(
                commandId = "start-blank-target",
                kind = RenderCommandKind.START_COMBAT,
                targetId = " ",
            ),
            RenderCommand(
                commandId = "blank-target",
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = 2,
                targetId = " ",
            ),
            RenderCommand(
                commandId = "missing-target",
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = 2,
            ),
            RenderCommand(
                commandId = "missing-slot",
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                targetId = "npc-a",
            ),
            RenderCommand(
                commandId = "negative-slot",
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = -1,
                targetId = "npc-a",
            ),
            RenderCommand(commandId = "clear-missing", kind = RenderCommandKind.CLEAR_WEAPON_TARGET),
            RenderCommand(
                commandId = "clear-negative",
                kind = RenderCommandKind.CLEAR_WEAPON_TARGET,
                slotIndex = -1,
            ),
        )

        // Act
        val acknowledgements = commands.map { assertNotNull(gate.submit(it)) }

        // Assert
        assertEquals(
            listOf(
                "INVALID_TARGET_ID",
                "INVALID_TARGET_ID",
                "INVALID_TARGET_ID",
                "INVALID_TARGET_ID",
                "INVALID_SLOT_INDEX",
                "INVALID_SLOT_INDEX",
                "INVALID_SLOT_INDEX",
                "INVALID_SLOT_INDEX",
            ),
            acknowledgements.map { it.code },
        )
        assertTrue(acknowledgements.none { it.accepted })
        assertEquals(original, session.state)
        assertEquals(0, session.commandLog.size())
    }

    @Test
    fun `set requires a real weapon slot at the drained tick boundary`() {
        // Arrange
        val session = combatSession()
        session.startCombat("npc-a")
        val gate = CommandGate()
        val commands = listOf(
            RenderCommand(
                commandId = "unknown-slot",
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = 0,
                targetId = "npc-a",
            ),
            RenderCommand(
                commandId = "engine-slot",
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = 4,
                targetId = "npc-a",
            ),
        )
        commands.forEach { assertNull(gate.submit(it)) }

        // Act
        val acknowledgements = gate.drain(session)
        val duplicate = gate.submit(commands.first())
        val afterDuplicate = gate.drain(session)

        // Assert
        assertEquals(listOf("INVALID_SLOT_INDEX", "INVALID_SLOT_INDEX"), acknowledgements.map { it.code })
        assertTrue(acknowledgements.none { it.accepted })
        assertEquals(acknowledgements.first(), duplicate)
        assertTrue(afterDuplicate.isEmpty())
        assertEquals(1, session.commandLog.size())
    }

    @Test
    fun `unknown target is rejected by the domain without logging a command`() {
        // Arrange
        val session = combatSession()
        session.startCombat("npc-a")
        val gate = CommandGate()
        gate.submit(
            RenderCommand(
                commandId = "unknown-target",
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = 2,
                targetId = "ghost",
            )
        )

        // Act
        val ack = gate.drain(session).single()

        // Assert
        assertFalse(ack.accepted)
        assertEquals("DOMAIN_REJECTED", ack.code)
        assertEquals(1, session.commandLog.size())
    }

    @Test
    fun `weapon target without combat is domain rejected`() {
        // Arrange
        val session = combatSession()
        val gate = CommandGate()
        gate.submit(
            RenderCommand(
                commandId = "no-combat",
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = 2,
                targetId = "npc-a",
            )
        )

        // Act
        val ack = gate.drain(session).single()

        // Assert
        assertFalse(ack.accepted)
        assertEquals("DOMAIN_REJECTED", ack.code)
        assertFalse(session.inCombat)
        assertEquals(0, session.commandLog.size())
    }

    @Test
    fun `weapon target during resolving is domain rejected`() {
        // Arrange
        val session = combatSession()
        session.startCombat("npc-a")
        session.startTurn()
        val gate = CommandGate()
        gate.submit(
            RenderCommand(
                commandId = "resolving",
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = 2,
                targetId = "npc-a",
            )
        )

        // Act
        val ack = gate.drain(session).single()

        // Assert
        assertFalse(ack.accepted)
        assertEquals("DOMAIN_REJECTED", ack.code)
        assertEquals(WorldPhase.RESOLVING, session.worldPhase)
        assertEquals(2, session.commandLog.size())
    }

    @Test
    fun `autopilot command becomes a combat waypoint during combat`() {
        // Arrange
        val session = combatSession()
        session.startCombat("npc-a")
        val gate = CommandGate()
        gate.submit(
            RenderCommand(
                commandId = "combat-waypoint",
                kind = RenderCommandKind.SET_AUTOPILOT,
                x = 120,
                y = 240,
            )
        )

        // Act
        val ack = gate.drain(session).single()

        // Assert
        assertTrue(ack.accepted)
        val plan = assertNotNull(session.combatState).planFor(session.playerShipId)
        assertEquals(Coordinates(120, 240), plan.firstWaypoint)
        assertNull(session.playerShip()?.targetCoordinates)
        assertEquals(2, session.commandLog.size())
    }

    @Test
    fun `start combat queued behind start turn cannot interrupt the same drain`() {
        val session = combatSession()
        val gate = CommandGate()
        gate.submit(RenderCommand(commandId = "turn", kind = RenderCommandKind.START_TURN))
        gate.submit(
            RenderCommand(
                commandId = "late-combat",
                kind = RenderCommandKind.START_COMBAT,
                targetId = "npc-a",
            )
        )

        val acknowledgements = gate.drain(session)

        assertTrue(acknowledgements.first().accepted)
        assertFalse(acknowledgements.last().accepted)
        assertEquals("INVALID_WORLD_PHASE", acknowledgements.last().code)
        assertEquals(WorldPhase.RESOLVING, session.worldPhase)
        assertFalse(session.inCombat)
        assertEquals(1, session.commandLog.size())
    }

    private fun session(): SystemSession {
        val ship = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout"),
            coordinates = Coordinates(10, 20),
        )
        return SystemSession(
            map = StarSystem(id = "sol"),
            playerShipId = ship.shipId,
            initialState = SystemState("sol", mapOf(ship.shipId to ship)),
        )
    }

    private fun combatSession(): SystemSession {
        val player = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(
                id = "player",
                templateId = "scout",
                slots = listOf(
                    org.oncraft.entity.model.Slot(
                        org.oncraft.entity.model.SlotType.WEAPON,
                        index = 2,
                        moduleId = "laser_mk1",
                    ),
                    org.oncraft.entity.model.Slot(
                        org.oncraft.entity.model.SlotType.ENGINE,
                        index = 4,
                        moduleId = "engine_mk1",
                    ),
                    org.oncraft.entity.model.Slot(
                        org.oncraft.entity.model.SlotType.WEAPON,
                        index = 7,
                        moduleId = "missile_mk1",
                    ),
                ),
            ),
            coordinates = Coordinates(10, 20),
        )
        val enemies = listOf("npc-a", "npc-b").map { id ->
            ShipInSpace(
                shipId = id,
                ship = ShipInstance(id = id, templateId = "pirate"),
                coordinates = Coordinates(100, 200),
            )
        }
        val ships = (listOf(player) + enemies).associateBy { it.shipId }
        return SystemSession(
            map = StarSystem(id = "sol"),
            playerShipId = player.shipId,
            initialState = SystemState("sol", ships),
        )
    }
}
