package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Reward
import org.oncraft.activity.model.Step
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.app.slices.session.interaction.InteractionSession
import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.app.system.SystemSession
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.entity.model.Coordinates
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.Planet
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
        val first = drain(gate,session)
        val duplicate = gate.submit(command)
        val second = drain(gate,session)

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
        val acknowledgements = drain(gate,session)

        // Assert
        assertNull(beforeDrain)
        assertTrue(acknowledgements.single().accepted)
        assertEquals(Coordinates(120, 240), session.playerShip()?.targetCoordinates)
    }

    @Test
    fun `ui action ping is accepted after drain and replay is not reexecuted`() {
        // Arrange
        val session = session()
        val gate = CommandGate(uiActionBoundary = DispatchingUiActionBoundary.withDefaults())
        val ping = RenderCommand(
            commandId = "ui-ping-1",
            kind = RenderCommandKind.UI_ACTION,
            uiActionId = "ping",
        )
        val unknown = RenderCommand(
            commandId = "ui-unknown-1",
            kind = RenderCommandKind.UI_ACTION,
            uiActionId = "unknown-action",
        )

        // Act
        val pendingPing = gate.submit(ping)
        val pingAck = drain(gate, session).single()
        val replayPing = gate.submit(ping)
        val replayPingDrain = drain(gate, session)

        val pendingUnknown = gate.submit(unknown)
        val unknownAck = drain(gate, session).single()
        val replayUnknown = gate.submit(unknown)
        val replayUnknownDrain = drain(gate, session)

        // Assert
        assertNull(pendingPing)
        assertTrue(pingAck.accepted)
        assertEquals(pingAck, replayPing)
        assertTrue(replayPingDrain.isEmpty())

        assertNull(pendingUnknown)
        assertFalse(unknownAck.accepted)
        assertEquals("DOMAIN_REJECTED", unknownAck.code)
        assertEquals(unknownAck, replayUnknown)
        assertTrue(replayUnknownDrain.isEmpty())
    }

    @Test
    fun `ui action noop is accepted after drain`() {
        // Arrange
        val session = session()
        val gate = CommandGate(uiActionBoundary = DispatchingUiActionBoundary.withDefaults())
        val noop = RenderCommand(
            commandId = "ui-noop-1",
            kind = RenderCommandKind.UI_ACTION,
            uiActionId = "noop",
        )

        // Act
        val pending = gate.submit(noop)
        val ack = drain(gate, session).single()

        // Assert
        assertNull(pending)
        assertTrue(ack.accepted)
    }

    @Test
    fun `default ui action dismiss is accepted after drain`() {
        // Arrange
        val session = session()
        val gate = CommandGate(uiActionBoundary = DispatchingUiActionBoundary.withDefaults())
        val cmd = RenderCommand(
            commandId = "ui-dismiss-1",
            kind = RenderCommandKind.UI_ACTION,
            uiActionId = "dismiss",
        )

        // Act
        val pending = gate.submit(cmd)
        val ack = drain(gate, session).single()

        // Assert
        assertNull(pending)
        assertTrue(ack.accepted)
    }

    @Test
    fun `default ui action close is accepted after drain`() {
        // Arrange
        val session = session()
        val gate = CommandGate(uiActionBoundary = DispatchingUiActionBoundary.withDefaults())
        val cmd = RenderCommand(
            commandId = "ui-close-1",
            kind = RenderCommandKind.UI_ACTION,
            uiActionId = "close",
        )

        // Act
        val pending = gate.submit(cmd)
        val ack = drain(gate, session).single()

        // Assert
        assertNull(pending)
        assertTrue(ack.accepted)
    }

    @Test
    fun `default ui action confirm is accepted after drain`() {
        // Arrange
        val session = session()
        val gate = CommandGate(uiActionBoundary = DispatchingUiActionBoundary.withDefaults())
        val cmd = RenderCommand(
            commandId = "ui-confirm-1",
            kind = RenderCommandKind.UI_ACTION,
            uiActionId = "confirm",
        )

        // Act
        val pending = gate.submit(cmd)
        val ack = drain(gate, session).single()

        // Assert
        assertNull(pending)
        assertTrue(ack.accepted)
    }

    @Test
    fun `default ui action back is accepted after drain`() {
        // Arrange
        val session = session()
        val gate = CommandGate(uiActionBoundary = DispatchingUiActionBoundary.withDefaults())
        val cmd = RenderCommand(
            commandId = "ui-back-1",
            kind = RenderCommandKind.UI_ACTION,
            uiActionId = "back",
        )

        // Act
        val pending = gate.submit(cmd)
        val ack = drain(gate, session).single()

        // Assert
        assertNull(pending)
        assertTrue(ack.accepted)
    }

    @Test
    fun `default ui action refresh is accepted after drain`() {
        // Arrange
        val session = session()
        val gate = CommandGate(uiActionBoundary = DispatchingUiActionBoundary.withDefaults())
        val cmd = RenderCommand(
            commandId = "ui-refresh-1",
            kind = RenderCommandKind.UI_ACTION,
            uiActionId = "refresh",
        )

        // Act
        val pending = gate.submit(cmd)
        val ack = drain(gate, session).single()

        // Assert
        assertNull(pending)
        assertTrue(ack.accepted)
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
        val domainAck = drain(gate,session).let {
            gate.submit(RenderCommand(commandId = "turn-again", kind = RenderCommandKind.START_TURN))
            drain(gate,session).single()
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
        val ack = drain(gate,rejectingSession).single()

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
            val drained = executor.submit<List<CommandAck>> { drain(gate,blockingSession) }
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
            val drained = drain(gate,session)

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
        val acknowledgements = drain(gate,session)
        val completedDuplicate = gate.submit(start)
        val afterDuplicate = drain(gate,session)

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
        val startAck = drain(gate,session).single()
        assertNull(gate.submit(assignment))
        val assignmentAck = drain(gate,session).single()

        // Assert
        assertTrue(startAck.accepted)
        assertTrue(assignmentAck.accepted)
        assertTrue(session.inCombat)
        val plan = assertNotNull(session.combatState).planFor(session.playerShipId)
        assertEquals(mapOf(2 to "npc-a"), plan.weaponTargets)
        assertEquals(2, session.commandLog.size())
    }

    @Test
    fun `end combat command clears active combat in planning`() {
        val session = combatSession()
        session.startCombat("npc-a")
        val gate = CommandGate()
        gate.submit(RenderCommand(commandId = "end", kind = RenderCommandKind.END_COMBAT))

        val ack = drain(gate, session).single()

        assertTrue(ack.accepted)
        assertFalse(session.inCombat)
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
        val ack = drain(gate,session).single()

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
        val ack = drain(gate,session).single()

        // Assert
        assertTrue(ack.accepted)
        assertEquals(2, session.commandLog.size())
    }

    @ParameterizedTest
    @EnumSource(value = RenderCommandKind::class, names = ["BUY_MARKET_ITEM", "SELL_MARKET_ITEM"])
    fun `market command requires template and positive quantity`(kind: RenderCommandKind) {
        val gate = CommandGate()
        val missingTarget = RenderCommand(
            commandId = "${kind.name}-no-target",
            kind = kind,
            quantity = 1,
        )
        val invalidQuantity = RenderCommand(
            commandId = "${kind.name}-zero",
            kind = kind,
            targetId = "laser_mk1",
            quantity = 0,
        )

        assertEquals("INVALID_TARGET_ID", gate.submit(missingTarget)?.code)
        assertEquals("INVALID_QUANTITY", gate.submit(invalidQuantity)?.code)
    }

    @Test
    fun `race vehicle input is rejected by the space bridge`() {
        val gate = CommandGate()
        val ack = gate.submit(
            RenderCommand(
                commandId = "race-input",
                kind = RenderCommandKind.SET_VEHICLE_INPUT,
                throttle = 1.0,
            ),
        )
        assertEquals(false, ack?.accepted)
        assertEquals("UNSUPPORTED_COMMAND", ack?.code)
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
        val acknowledgements = drain(gate,session)
        val duplicate = gate.submit(commands.first())
        val afterDuplicate = drain(gate,session)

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
        val ack = drain(gate,session).single()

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
        val ack = drain(gate,session).single()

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
        val ack = drain(gate,session).single()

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
        val ack = drain(gate,session).single()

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

        val acknowledgements = drain(gate,session)

        assertTrue(acknowledgements.first().accepted)
        assertFalse(acknowledgements.last().accepted)
        assertEquals("INVALID_WORLD_PHASE", acknowledgements.last().code)
        assertEquals(WorldPhase.RESOLVING, session.worldPhase)
        assertFalse(session.inCombat)
        assertEquals(1, session.commandLog.size())
    }

    @Test
    fun `location commands complete the full landing facility and takeoff cycle without waiting`() {
        val fixture = locationFixture()
        val gate = CommandGate(fixture.transitions)

        gate.submit(RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))
        val request = drain(gate, fixture.session).single()

        assertTrue(request.accepted)
        assertEquals(0L, fixture.session.landingIntent?.startedAtTick)
        assertEquals("earth", fixture.session.pendingPlayerDocking?.targetId)
        gate.submit(RenderCommand(commandId = "complete", kind = RenderCommandKind.COMPLETE_LANDING, targetId = "earth"))
        val complete = drain(gate, fixture.session).single()
        gate.submit(RenderCommand(commandId = "enter", kind = RenderCommandKind.ENTER_FACILITY, targetId = "spaceport"))
        val enter = drain(gate, fixture.session).single()
        val enteredFacility = runBlocking { fixture.engine.current().getOrThrow().currentFacilityId }
        gate.submit(RenderCommand(commandId = "leave", kind = RenderCommandKind.LEAVE_FACILITY))
        val leave = drain(gate, fixture.session).single()
        gate.submit(RenderCommand(commandId = "takeoff", kind = RenderCommandKind.TAKEOFF))
        val takeoff = drain(gate, fixture.session).single()

        assertTrue(listOf(complete, enter, leave, takeoff).all { it.accepted })
        assertNull(fixture.session.landingIntent)
        assertNull(fixture.session.pendingPlayerDocking)
        assertEquals("spaceport", enteredFacility)
        assertNull(runBlocking { fixture.engine.current().getOrThrow().currentPlanetId })
        assertEquals(180L, fixture.session.gameTime.tick)
        assertEquals(0L, fixture.session.state.tick)
    }

    @Test
    fun `location commands reject blank targets and unavailable service`() {
        val fixture = locationFixture()
        val blankCommands = listOf(
            RenderCommand(commandId = "blank-request", kind = RenderCommandKind.REQUEST_LANDING, targetId = " "),
            RenderCommand(commandId = "blank-complete", kind = RenderCommandKind.COMPLETE_LANDING),
            RenderCommand(commandId = "blank-enter", kind = RenderCommandKind.ENTER_FACILITY),
        )
        val blankAcks = blankCommands.map { assertNotNull(CommandGate(fixture.transitions).submit(it)) }
        val gate = CommandGate()
        val commands = listOf(
            RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"),
            RenderCommand(commandId = "complete", kind = RenderCommandKind.COMPLETE_LANDING, targetId = "earth"),
            RenderCommand(commandId = "takeoff", kind = RenderCommandKind.TAKEOFF),
            RenderCommand(commandId = "enter", kind = RenderCommandKind.ENTER_FACILITY, targetId = "spaceport"),
            RenderCommand(commandId = "leave", kind = RenderCommandKind.LEAVE_FACILITY),
        )
        commands.forEach { assertNull(gate.submit(it)) }

        val unavailable = drain(gate, fixture.session)

        assertEquals(listOf("INVALID_TARGET_ID", "INVALID_TARGET_ID", "INVALID_TARGET_ID"), blankAcks.map { it.code })
        assertEquals(List(commands.size) { "LOCATION_UNAVAILABLE" }, unavailable.map { it.code })
        assertTrue(unavailable.none { it.accepted })
    }

    @Test
    fun `request requires planning and a single domain landing and survives duplicates`() {
        val fixture = locationFixture()
        val gate = CommandGate(fixture.transitions)
        fixture.session.phase = WorldPhase.RESOLVING
        gate.submit(RenderCommand(commandId = "resolving", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))
        val resolving = drain(gate, fixture.session).single()
        fixture.session.phase = WorldPhase.PLANNING
        val request = RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth")
        gate.submit(request)
        val accepted = drain(gate, fixture.session).single()
        val pending = fixture.session.landingIntent
        val duplicate = gate.submit(request)
        gate.submit(RenderCommand(commandId = "second", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))
        val second = drain(gate, fixture.session).single()

        assertEquals("INVALID_WORLD_PHASE", resolving.code)
        assertTrue(accepted.accepted)
        assertEquals(accepted, duplicate)
        assertEquals("LANDING_IN_PROGRESS", second.code)
        assertEquals("earth", pending?.targetId)
        assertEquals(pending, fixture.session.landingIntent)
    }

    @Test
    fun `request domain rejection does not create domain landing state`() {
        val fixture = locationFixture()
        val gate = CommandGate(fixture.transitions)
        gate.submit(RenderCommand(commandId = "unknown", kind = RenderCommandKind.REQUEST_LANDING, targetId = "missing"))

        val ack = drain(gate, fixture.session).single()

        assertEquals("DOMAIN_REJECTED", ack.code)
        assertNull(fixture.session.landingIntent)
        assertNull(fixture.session.pendingPlayerDocking)
    }

    @Test
    fun `manual complete works without request inside the zone`() {
        val fixture = locationFixture()
        val gate = CommandGate(fixture.transitions)
        gate.submit(RenderCommand(commandId = "manual", kind = RenderCommandKind.COMPLETE_LANDING, targetId = "earth"))

        val completed = drain(gate, fixture.session).single()

        assertTrue(completed.accepted)
        assertEquals("earth", runBlocking { fixture.engine.current().getOrThrow().currentPlanetId })
        assertEquals(90L, fixture.session.gameTime.tick)
        assertNull(fixture.session.landingIntent)
        assertNull(fixture.session.pendingPlayerDocking)
    }

    @Test
    fun `complete rejection never applies gate owned cancellation`() {
        val resolvingFixture = locationFixture()
        val resolvingGate = CommandGate(resolvingFixture.transitions)
        resolvingGate.submit(RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))
        drain(resolvingGate, resolvingFixture.session)
        resolvingFixture.session.phase = WorldPhase.RESOLVING
        resolvingGate.submit(RenderCommand(commandId = "resolving", kind = RenderCommandKind.COMPLETE_LANDING, targetId = "earth"))
        val resolving = drain(resolvingGate, resolvingFixture.session).single()

        val mismatchFixture = locationFixture()
        val mismatchGate = CommandGate(mismatchFixture.transitions)
        mismatchGate.submit(RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))
        drain(mismatchGate, mismatchFixture.session)
        mismatchGate.submit(RenderCommand(commandId = "mismatch", kind = RenderCommandKind.COMPLETE_LANDING, targetId = "other"))
        val mismatch = drain(mismatchGate, mismatchFixture.session).single()

        assertEquals("INVALID_WORLD_PHASE", resolving.code)
        assertEquals("earth", resolvingFixture.session.landingIntent?.targetId)
        assertEquals("earth", resolvingFixture.session.pendingPlayerDocking?.targetId)
        assertEquals("DOMAIN_REJECTED", mismatch.code)
        assertNull(mismatchFixture.session.landingIntent)
        assertNull(mismatchFixture.session.pendingPlayerDocking)
    }

    @Test
    fun `domain rejected complete clears domain intent and duplicate preserves a new request`() {
        val fixture = locationFixture(target = Coordinates(1_000, 1_000))
        val gate = CommandGate(fixture.transitions)
        gate.submit(RenderCommand(commandId = "first-request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))
        drain(gate, fixture.session)
        fixture.session.delegate.tick(90)
        val complete = RenderCommand(commandId = "complete", kind = RenderCommandKind.COMPLETE_LANDING, targetId = "earth")
        gate.submit(complete)
        val rejected = drain(gate, fixture.session).single()
        assertNull(fixture.session.landingIntent)
        gate.submit(RenderCommand(commandId = "second-request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"))
        drain(gate, fixture.session)
        val pending = fixture.session.landingIntent

        val duplicate = gate.submit(complete)

        assertEquals("DOMAIN_REJECTED", rejected.code)
        assertEquals(rejected, duplicate)
        assertEquals("earth", pending?.targetId)
        assertEquals(pending, fixture.session.landingIntent)
    }

    @Test
    fun `non landing location domain failures use existing rejection path`() {
        val fixture = locationFixture()
        val gate = CommandGate(fixture.transitions)
        val commands = listOf(
            RenderCommand(commandId = "takeoff", kind = RenderCommandKind.TAKEOFF),
            RenderCommand(commandId = "enter", kind = RenderCommandKind.ENTER_FACILITY, targetId = "spaceport"),
            RenderCommand(commandId = "leave", kind = RenderCommandKind.LEAVE_FACILITY),
        )
        commands.forEach { gate.submit(it) }

        val acknowledgements = drain(gate, fixture.session)

        assertTrue(acknowledgements.none { it.accepted })
        assertEquals(List(commands.size) { "DOMAIN_REJECTED" }, acknowledgements.map { it.code })
    }

    @Test
    fun `hub dialogue starts from current facility and repeated start reuses the session`() {
        val fixture = interactionFixture()
        val gate = interactionGate(fixture)
        try {
            gate.submit(RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE))
            val started = drain(gate, fixture.flight).single()
            val sessionId = assertNotNull(fixture.activeDialogueSessionId())
            gate.submit(RenderCommand(commandId = "start-again", kind = RenderCommandKind.START_HUB_DIALOGUE))
            val repeated = drain(gate, fixture.flight).single()
            val repeatedSessionId = fixture.activeDialogueSessionId()
            gate.submit(
                RenderCommand(
                    commandId = "choose",
                    kind = RenderCommandKind.CHOOSE_DIALOGUE,
                    sessionId = sessionId,
                    choiceId = "advance",
                ),
            )
            val chosen = drain(gate, fixture.flight).single()
            val advancedNode = fixture.dialogues.getSession(sessionId)?.state?.currentNodeId
            gate.submit(
                RenderCommand(
                    commandId = "close",
                    kind = RenderCommandKind.CLOSE_DIALOGUE,
                    sessionId = sessionId,
                ),
            )
            val closed = drain(gate, fixture.flight).single()

            assertTrue(listOf(started, repeated, chosen, closed).all { it.accepted })
            assertEquals(sessionId, repeatedSessionId)
            assertEquals("after", advancedNode)
            assertNull(fixture.activeDialogueSessionId())
            assertTrue(fixture.dialogues.activeSessions().isEmpty())
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `accept and choose activity update the real player state`() {
        val fixture = interactionFixture()
        val gate = interactionGate(fixture)
        try {
            gate.submit(
                RenderCommand(
                    commandId = "accept",
                    kind = RenderCommandKind.ACCEPT_ACTIVITY,
                    targetId = INTERACTION_QUEST,
                ),
            )
            val accepted = drain(gate, fixture.flight).single()
            gate.submit(
                RenderCommand(
                    commandId = "choose",
                    kind = RenderCommandKind.CHOOSE_ACTIVITY,
                    targetId = INTERACTION_QUEST,
                    choiceId = "go",
                ),
            )
            val chosen = drain(gate, fixture.flight).single()

            assertTrue(accepted.accepted)
            assertTrue(chosen.accepted)
            assertEquals(
                "wait",
                fixture.player().activities.active[INTERACTION_QUEST]?.currentStepId,
            )
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `turn in rewards once and completed duplicate returns the original ack`() {
        val fixture = interactionFixture()
        val gate = interactionGate(fixture)
        val turnIn = RenderCommand(
            commandId = "turn-in",
            kind = RenderCommandKind.TURN_IN_ACTIVITY,
            targetId = INTERACTION_TALK,
        )
        try {
            gate.submit(
                RenderCommand(
                    commandId = "accept",
                    kind = RenderCommandKind.ACCEPT_ACTIVITY,
                    targetId = INTERACTION_TALK,
                ),
            )
            drain(gate, fixture.flight)
            gate.submit(RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE))
            val started = drain(gate, fixture.flight).single()
            val sessionId = assertNotNull(fixture.activeDialogueSessionId())
            gate.submit(
                RenderCommand(
                    commandId = "close",
                    kind = RenderCommandKind.CLOSE_DIALOGUE,
                    sessionId = sessionId,
                ),
            )
            val closed = drain(gate, fixture.flight).single()
            runBlocking { fixture.activities.awaitIdle() }
            val ready = fixture.player().activities.active[INTERACTION_TALK]?.readyToTurnIn
            gate.submit(turnIn)

            val accepted = drain(gate, fixture.flight).single()
            val duplicate = gate.submit(turnIn)
            val afterDuplicate = drain(gate, fixture.flight)

            assertTrue(started.accepted)
            assertTrue(closed.accepted)
            assertTrue(ready == true)
            assertTrue(accepted.accepted, accepted.message)
            assertEquals(accepted, duplicate)
            assertTrue(afterDuplicate.isEmpty())
            assertEquals(100, fixture.player().credits)
            assertTrue(fixture.player().activities.isCompleted(INTERACTION_TALK))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `wrong facility rejects hub and activity commands without mutation`() {
        val fixture = interactionFixture(initialFacilityId = INTERACTION_OTHER_FACILITY)
        val gate = interactionGate(fixture)
        try {
            gate.submit(RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE))
            gate.submit(
                RenderCommand(
                    commandId = "accept",
                    kind = RenderCommandKind.ACCEPT_ACTIVITY,
                    targetId = INTERACTION_QUEST,
                ),
            )

            val acknowledgements = drain(gate, fixture.flight)

            assertEquals(listOf("DOMAIN_REJECTED", "DOMAIN_REJECTED"), acknowledgements.map { it.code })
            assertTrue(fixture.dialogues.activeSessions().isEmpty())
            assertFalse(fixture.player().activities.isActive(INTERACTION_QUEST))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `interaction validation rejects blank session choice and target identifiers`() {
        val fixture = interactionFixture()
        val gate = interactionGate(fixture)
        val commands = listOf(
            RenderCommand(commandId = "session-missing", kind = RenderCommandKind.CHOOSE_DIALOGUE, choiceId = "go"),
            RenderCommand(commandId = "session-blank", kind = RenderCommandKind.CLOSE_DIALOGUE, sessionId = " "),
            RenderCommand(commandId = "choice-missing", kind = RenderCommandKind.CHOOSE_DIALOGUE, sessionId = "s"),
            RenderCommand(commandId = "choice-blank", kind = RenderCommandKind.CHOOSE_ACTIVITY, targetId = "a", choiceId = " "),
            RenderCommand(commandId = "target-missing", kind = RenderCommandKind.ACCEPT_ACTIVITY),
            RenderCommand(commandId = "target-blank", kind = RenderCommandKind.TURN_IN_ACTIVITY, targetId = " "),
        )
        try {
            val acknowledgements = commands.map { assertNotNull(gate.submit(it)) }

            assertEquals(
                listOf(
                    "INVALID_SESSION_ID",
                    "INVALID_SESSION_ID",
                    "INVALID_CHOICE_ID",
                    "INVALID_CHOICE_ID",
                    "INVALID_TARGET_ID",
                    "INVALID_TARGET_ID",
                ),
                acknowledgements.map { it.code },
            )
            assertTrue(drain(gate, fixture.flight).isEmpty())
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `valid interaction commands reject when handler is unavailable`() {
        val fixture = interactionFixture()
        val gate = CommandGate()
        val commands = listOf(
            RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE),
            RenderCommand(commandId = "choose", kind = RenderCommandKind.CHOOSE_DIALOGUE, sessionId = "s", choiceId = "c"),
            RenderCommand(commandId = "close", kind = RenderCommandKind.CLOSE_DIALOGUE, sessionId = "s"),
            RenderCommand(commandId = "accept", kind = RenderCommandKind.ACCEPT_ACTIVITY, targetId = "a"),
            RenderCommand(commandId = "activity", kind = RenderCommandKind.CHOOSE_ACTIVITY, targetId = "a", choiceId = "c"),
            RenderCommand(commandId = "turn-in", kind = RenderCommandKind.TURN_IN_ACTIVITY, targetId = "a"),
        )
        try {
            commands.forEach { assertNull(gate.submit(it)) }

            val acknowledgements = drain(gate, fixture.flight)

            assertEquals(List(commands.size) { "INTERACTION_UNAVAILABLE" }, acknowledgements.map { it.code })
            assertTrue(acknowledgements.none { it.accepted })
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action close dialogue rejects missing session id through real handler`() {
        val gate = CommandGate(
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers { _, _ -> org.oncraft.core.errors.Result.Success(Unit) }),
        )
        val command = RenderCommand(commandId = "ui-close-bad", kind = RenderCommandKind.UI_ACTION, uiActionId = "close-dialogue")
        val pending = gate.submit(command)
        val ack = drain(gate, session()).single()
        val replay = gate.submit(command)
        assertNull(pending)
        assertFalse(ack.accepted)
        assertEquals("DOMAIN_REJECTED", ack.code)
        assertEquals(ack, replay)
    }

    @Test
    fun `ui action buy market item rejects invalid payload through real handler`() {
        val fixture = interactionFixture()
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            val command = RenderCommand(commandId = "ui-buy-bad", kind = RenderCommandKind.UI_ACTION, uiActionId = "buy-market-item", uiActionPayload = "iron|0")
            val pending = gate.submit(command)
            val ack = drain(gate, fixture.flight).single()
            val replay = gate.submit(command)
            assertNull(pending)
            assertFalse(ack.accepted)
            assertEquals("DOMAIN_REJECTED", ack.code)
            assertEquals(ack, replay)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action sell market item rejects invalid payload through real handler`() {
        val fixture = interactionFixture()
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            val command = RenderCommand(commandId = "ui-sell-bad", kind = RenderCommandKind.UI_ACTION, uiActionId = "sell-market-item", uiActionPayload = "inst-1|-1")
            val pending = gate.submit(command)
            val ack = drain(gate, fixture.flight).single()
            val replay = gate.submit(command)
            assertNull(pending)
            assertFalse(ack.accepted)
            assertEquals("DOMAIN_REJECTED", ack.code)
            assertEquals(ack, replay)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action buy market item rejects wrong facility without mutation`() = runBlocking {
        val fixture = interactionFixture(
            initialFacilityId = INTERACTION_HUB_FACILITY,
            playerCredits = 200,
            marketFactory = { playerEngine ->
                org.oncraft.app.slices.session.MarketSlices(
                    markets = mapOf(
                        INTERACTION_OTHER_FACILITY to org.oncraft.market.model.Market(
                            facilityId = INTERACTION_OTHER_FACILITY,
                            tabs = listOf(
                                org.oncraft.market.model.MarketTab(
                                    id = "all",
                                    labelKey = "all",
                                    offers = listOf(org.oncraft.market.model.MarketOffer(org.oncraft.market.model.MarketKind.MODULE, "laser_mk1", 100, stock = 2)),
                                ),
                            ),
                        ),
                    ),
                    engine = org.oncraft.market.engine.MarketEngine,
                    playerEngine = playerEngine,
                )
            },
        )
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            gate.submit(RenderCommand(commandId = "ui-buy-wrong", kind = RenderCommandKind.UI_ACTION, uiActionId = "buy-market-item", uiActionPayload = "laser_mk1|1"))
            val ack = drain(gate, fixture.flight).single()
            assertFalse(ack.accepted)
            assertEquals(200L, fixture.player().credits)
            assertEquals(2, assertNotNull(assertNotNull(fixture.marketSlices).market(INTERACTION_OTHER_FACILITY)).tabs.single().offers.single().stock)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action market buy and sell mutate domain once through real gate`() = runBlocking {
        val fixture = interactionFixture(
            initialFacilityId = INTERACTION_OTHER_FACILITY,
            playerCredits = 200,
            marketFactory = { playerEngine ->
                org.oncraft.app.slices.session.MarketSlices(
                    markets = mapOf(
                        INTERACTION_OTHER_FACILITY to org.oncraft.market.model.Market(
                            facilityId = INTERACTION_OTHER_FACILITY,
                            tabs = listOf(
                                org.oncraft.market.model.MarketTab(
                                    id = "all",
                                    labelKey = "all",
                                    offers = listOf(
                                        org.oncraft.market.model.MarketOffer(
                                            org.oncraft.market.model.MarketKind.MODULE,
                                            "laser_mk1",
                                            100,
                                            stock = 2,
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                    engine = org.oncraft.market.engine.MarketEngine,
                    playerEngine = playerEngine,
                )
            },
        )
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            repeat(3) { fixture.flight.tick(1).getOrThrow() }
            val buyTick = fixture.flight.gameTime.tick

            val buy = RenderCommand(commandId = "ui-buy-1", kind = RenderCommandKind.UI_ACTION, uiActionId = "buy-market-item", uiActionPayload = "laser_mk1|1")
            val buyPending = gate.submit(buy)
            val buyAck = drain(gate, fixture.flight).single()
            val buyReplay = gate.submit(buy)
            val buyReplayDrain = drain(gate, fixture.flight)

            assertNull(buyPending)
            assertTrue(buyAck.accepted)
            assertEquals(buyAck, buyReplay)
            assertTrue(buyReplayDrain.isEmpty())
            val afterBuy = fixture.player()
            assertEquals(100L, afterBuy.credits)
            val bought = afterBuy.inventory.all().single { it.templateId == "laser_mk1" }
            assertEquals(1, assertNotNull(assertNotNull(fixture.marketSlices).market(INTERACTION_OTHER_FACILITY)).tabs.single().offers.single().stock)

            val sell = RenderCommand(commandId = "ui-sell-1", kind = RenderCommandKind.UI_ACTION, uiActionId = "sell-market-item", uiActionPayload = "${bought.id}|1")
            val sellPending = gate.submit(sell)
            val sellAck = drain(gate, fixture.flight).single()
            val sellReplay = gate.submit(sell)
            val sellReplayDrain = drain(gate, fixture.flight)

            assertNull(sellPending)
            assertTrue(sellAck.accepted)
            assertEquals(sellAck, sellReplay)
            assertTrue(sellReplayDrain.isEmpty())
            val afterSell = fixture.player()
            assertTrue(afterSell.inventory.all().none { it.templateId == "laser_mk1" })
            val marketState = assertNotNull(fixture.marketSlices).market(INTERACTION_OTHER_FACILITY)
            assertEquals(2, assertNotNull(marketState).tabs.single().offers.single().stock)
            assertEquals(150L, afterSell.credits)
            assertTrue(buyTick > 0L)

            val badSell = RenderCommand(commandId = "ui-sell-bad-id", kind = RenderCommandKind.UI_ACTION, uiActionId = "sell-market-item", uiActionPayload = "missing-instance|1")
            gate.submit(badSell)
            val badSellAck = drain(gate, fixture.flight).single()
            assertFalse(badSellAck.accepted)
            val afterBadSell = fixture.player()
            assertEquals(afterSell.credits, afterBadSell.credits)
            assertEquals(2, assertNotNull(assertNotNull(fixture.marketSlices).market(INTERACTION_OTHER_FACILITY)).tabs.single().offers.single().stock)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action refuel forwards actual session tick through gate`() {
        val fixture = interactionFixture()
        val ticks = mutableListOf<Long>()
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers { _, tick -> ticks += tick; org.oncraft.core.errors.Result.Success(Unit) }),
        )
        try {
            repeat(5) { fixture.flight.tick(1).getOrThrow() }
            val command = RenderCommand(commandId = "ui-refuel-tick", kind = RenderCommandKind.UI_ACTION, uiActionId = "refuel")
            gate.submit(command)
            drain(gate, fixture.flight)
            assertEquals(listOf(fixture.flight.gameTime.tick), ticks)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action refuel mutates domain once at real session tick`() = runBlocking {
        val fixture = interactionFixture()
        val creditEvents = mutableListOf<org.oncraft.event.model.CreditsChangedEvent>()
        fixture.eventBus.subscribe { event -> if (event is org.oncraft.event.model.CreditsChangedEvent) creditEvents += event }
        val seenTicks = mutableListOf<Long>()
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(
                interactionUiActionHandlers { command, tick ->
                    seenTicks += tick
                    fixture.boundary.dispatch(command, tick)
                },
            ),
        )
        try {
            val galaxy = fixture.galaxy.galaxy().getOrThrow()
            val current = fixture.galaxy.current().getOrThrow() as org.oncraft.galaxy.model.GalaxyState.Active
            fixture.galaxy.restore(galaxy, current.copy(fuel = galaxy.startFuel - 2)).getOrThrow()
            fixture.playerEngine.addCredits(100, 0L).getOrThrow()
            repeat(5) { fixture.flight.tick(1).getOrThrow() }
            val expectedTick = fixture.flight.gameTime.tick
            assertTrue(expectedTick > 0L)

            val command = RenderCommand(commandId = "ui-refuel-real", kind = RenderCommandKind.UI_ACTION, uiActionId = "refuel")
            val pending = gate.submit(command)
            val ack = drain(gate, fixture.flight).single()
            val replay = gate.submit(command)
            val secondDrain = drain(gate, fixture.flight)

            assertNull(pending)
            assertTrue(ack.accepted)
            assertEquals(ack, replay)
            assertTrue(secondDrain.isEmpty())
            assertEquals(galaxy.startFuel, fixture.galaxy.current().getOrThrow().fuel)
            assertEquals(82L, fixture.player().credits)
            val refuelEvent = creditEvents.single { it.delta == -18L }
            assertEquals(1, seenTicks.size)
            assertEquals(expectedTick, seenTicks.single())
            assertEquals(org.oncraft.event.model.EventFactory.at(expectedTick), refuelEvent.timestampMs)

            val fresh = RenderCommand(commandId = "ui-refuel-full", kind = RenderCommandKind.UI_ACTION, uiActionId = "refuel")
            gate.submit(fresh)
            val full = drain(gate, fixture.flight).single()
            assertFalse(full.accepted)
            assertEquals(82L, fixture.player().credits)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action refuel rejects wrong facility without mutation`() = runBlocking {
        val fixture = interactionFixture(initialFacilityId = INTERACTION_OTHER_FACILITY)
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            val galaxy = fixture.galaxy.galaxy().getOrThrow()
            val current = fixture.galaxy.current().getOrThrow() as org.oncraft.galaxy.model.GalaxyState.Active
            fixture.galaxy.restore(galaxy, current.copy(fuel = galaxy.startFuel - 2)).getOrThrow()
            fixture.playerEngine.addCredits(100, 0L).getOrThrow()

            gate.submit(RenderCommand(commandId = "ui-refuel-wrong-facility", kind = RenderCommandKind.UI_ACTION, uiActionId = "refuel"))
            val ack = drain(gate, fixture.flight).single()

            assertFalse(ack.accepted)
            assertEquals(galaxy.startFuel - 2, fixture.galaxy.current().getOrThrow().fuel)
            assertEquals(100L, fixture.player().credits)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action refuel wire json from fixture contract mutates domain once`() = runBlocking {
        val fixture = interactionFixture()
        val creditEvents = mutableListOf<org.oncraft.event.model.CreditsChangedEvent>()
        fixture.eventBus.subscribe { event -> if (event is org.oncraft.event.model.CreditsChangedEvent) creditEvents += event }
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            val galaxy = fixture.galaxy.galaxy().getOrThrow()
            val current = fixture.galaxy.current().getOrThrow() as org.oncraft.galaxy.model.GalaxyState.Active
            fixture.galaxy.restore(galaxy, current.copy(fuel = galaxy.startFuel - 2)).getOrThrow()
            fixture.playerEngine.addCredits(100, 0L).getOrThrow()
            repeat(5) { fixture.flight.tick(1).getOrThrow() }
            val expectedTick = fixture.flight.gameTime.tick

            val command = org.oncraft.render.api.RenderJson.decodeCommand(uiActionWireContract("refuel"))
            val pending = gate.submit(command)
            val ack = drain(gate, fixture.flight).single()
            val replay = gate.submit(command)
            val secondDrain = drain(gate, fixture.flight)

            assertNull(pending)
            assertTrue(ack.accepted)
            assertEquals(ack, replay)
            assertTrue(secondDrain.isEmpty())
            assertEquals(galaxy.startFuel, fixture.galaxy.current().getOrThrow().fuel)
            assertEquals(82L, fixture.player().credits)
            val refuelEvent = creditEvents.single { it.delta == -18L }
            assertEquals(org.oncraft.event.model.EventFactory.at(expectedTick), refuelEvent.timestampMs)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action start hub dialogue wire json from fixture contract dispatches once`() = runBlocking {
        val fixture = interactionFixture()
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            val command = org.oncraft.render.api.RenderJson.decodeCommand(uiActionWireContract("start-hub-dialogue"))
            gate.submit(command)
            val ack = drain(gate, fixture.flight).single()
            val replay = gate.submit(command)
            val secondDrain = drain(gate, fixture.flight)

            assertTrue(ack.accepted)
            assertEquals(ack, replay)
            assertTrue(secondDrain.isEmpty())
            val sessionId = assertNotNull(fixture.activeDialogueSessionId())
            assertEquals(INTERACTION_DIALOGUE, fixture.dialogues.getSession(sessionId)?.dialogueId)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action close dialogue wire json from fixture contract dispatches once`() = runBlocking {
        val fixture = interactionFixture()
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            gate.submit(org.oncraft.render.api.RenderJson.decodeCommand(uiActionWireContract("start-hub-dialogue")))
            drain(gate, fixture.flight)
            val sessionId = assertNotNull(fixture.activeDialogueSessionId())

            val closeJson = uiActionWireContract("close-dialogue").replace("session-1", sessionId)
            gate.submit(org.oncraft.render.api.RenderJson.decodeCommand(closeJson))
            val ack = drain(gate, fixture.flight).single()
            val replay = gate.submit(org.oncraft.render.api.RenderJson.decodeCommand(closeJson))
            val secondDrain = drain(gate, fixture.flight)

            assertTrue(ack.accepted)
            assertEquals(ack, replay)
            assertTrue(secondDrain.isEmpty())
            assertNull(fixture.activeDialogueSessionId())
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action choose dialogue wire json from fixture contract dispatches once`() = runBlocking {
        val fixture = interactionFixture()
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            gate.submit(org.oncraft.render.api.RenderJson.decodeCommand(uiActionWireContract("start-hub-dialogue")))
            drain(gate, fixture.flight)
            val sessionId = assertNotNull(fixture.activeDialogueSessionId())

            val chooseJson = uiActionWireContract("choose-dialogue").replace("session-1|advance", "$sessionId|advance")
            gate.submit(org.oncraft.render.api.RenderJson.decodeCommand(chooseJson))
            val ack = drain(gate, fixture.flight).single()
            val replay = gate.submit(org.oncraft.render.api.RenderJson.decodeCommand(chooseJson))
            val secondDrain = drain(gate, fixture.flight)

            assertTrue(ack.accepted)
            assertEquals(ack, replay)
            assertTrue(secondDrain.isEmpty())
            val session = assertNotNull(fixture.dialogues.getSession(sessionId))
            assertEquals("after", session.state?.currentNodeId)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action buy and sell wire json from fixture contract mutates domain once`() = runBlocking {
        val fixture = interactionFixture(
            initialFacilityId = INTERACTION_OTHER_FACILITY,
            playerCredits = 200,
            marketFactory = { playerEngine ->
                org.oncraft.app.slices.session.MarketSlices(
                    markets = mapOf(
                        INTERACTION_OTHER_FACILITY to org.oncraft.market.model.Market(
                            facilityId = INTERACTION_OTHER_FACILITY,
                            tabs = listOf(
                                org.oncraft.market.model.MarketTab(
                                    id = "all",
                                    labelKey = "all",
                                    offers = listOf(
                                        org.oncraft.market.model.MarketOffer(
                                            org.oncraft.market.model.MarketKind.MODULE,
                                            "laser_mk1",
                                            100,
                                            stock = 2,
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                    engine = org.oncraft.market.engine.MarketEngine,
                    playerEngine = playerEngine,
                )
            },
        )
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            repeat(3) { fixture.flight.tick(1).getOrThrow() }

            val buy = org.oncraft.render.api.RenderJson.decodeCommand(uiActionWireContract("buy"))
            gate.submit(buy)
            val buyAck = drain(gate, fixture.flight).single()
            val buyReplay = gate.submit(buy)
            assertTrue(drain(gate, fixture.flight).isEmpty())
            assertTrue(buyAck.accepted)
            assertEquals(buyAck, buyReplay)
            val afterBuy = fixture.player()
            assertEquals(100L, afterBuy.credits)
            val bought = afterBuy.inventory.all().single { it.templateId == "laser_mk1" }
            val stockAfterBuy = assertNotNull(assertNotNull(fixture.marketSlices).market(INTERACTION_OTHER_FACILITY)).tabs.single().offers.single().stock
            assertEquals(1, stockAfterBuy)

            val sellJson = uiActionWireContract("sell").replace("inst-42|1", "${bought.id}|1")
            val sell = org.oncraft.render.api.RenderJson.decodeCommand(sellJson)
            gate.submit(sell)
            val sellAck = drain(gate, fixture.flight).single()
            val sellReplay = gate.submit(sell)
            assertTrue(drain(gate, fixture.flight).isEmpty())
            assertTrue(sellAck.accepted)
            assertEquals(sellAck, sellReplay)
            val afterSell = fixture.player()
            assertTrue(afterSell.inventory.all().none { it.templateId == "laser_mk1" })
            assertEquals(2, assertNotNull(assertNotNull(fixture.marketSlices).market(INTERACTION_OTHER_FACILITY)).tabs.single().offers.single().stock)
            assertEquals(150L, afterSell.credits)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action start hub dialogue dispatches through real interaction boundary and replays ack`() {
        val fixture = interactionFixture()
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            val command = RenderCommand(commandId = "ui-start-hub", kind = RenderCommandKind.UI_ACTION, uiActionId = "start-hub-dialogue")
            val pending = gate.submit(command)
            val ack = drain(gate, fixture.flight).single()
            val replay = gate.submit(command)
            val secondDrain = drain(gate, fixture.flight)

            assertNull(pending)
            assertTrue(ack.accepted)
            assertEquals(ack, replay)
            assertTrue(secondDrain.isEmpty())
            val sessionId = fixture.activeDialogueSessionId()
            assertNotNull(sessionId)
            assertEquals(1, fixture.dialogues.activeSessions().size)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `ui action choose dialogue dispatches through real interaction boundary`() {
        val fixture = interactionFixture()
        val gate = CommandGate(
            locationTransitions = fixture.transitions,
            interactionBoundary = fixture.boundary,
            uiActionBoundary = DispatchingUiActionBoundary.withDefaults(interactionUiActionHandlers(fixture.boundary::dispatch)),
        )
        try {
            gate.submit(RenderCommand(commandId = "ui-start-hub", kind = RenderCommandKind.UI_ACTION, uiActionId = "start-hub-dialogue"))
            drain(gate, fixture.flight)
            val sessionId = fixture.activeDialogueSessionId()
            assertNotNull(sessionId)

            val pending = gate.submit(RenderCommand(commandId = "ui-choose", kind = RenderCommandKind.UI_ACTION, uiActionId = "choose-dialogue", uiActionPayload = "$sessionId|advance"))
            val ack = drain(gate, fixture.flight).single()
            val replay = gate.submit(RenderCommand(commandId = "ui-choose", kind = RenderCommandKind.UI_ACTION, uiActionId = "choose-dialogue", uiActionPayload = "$sessionId|advance"))
            val secondDrain = drain(gate, fixture.flight)

            assertNull(pending)
            assertTrue(ack.accepted)
            assertEquals(ack, replay)
            assertTrue(secondDrain.isEmpty())
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `leave and takeoff invalidate the active dialogue`() {
        val leaveFixture = interactionFixture()
        val leaveGate = interactionGate(leaveFixture)
        val takeoffFixture = interactionFixture()
        val takeoffGate = interactionGate(takeoffFixture)
        try {
            leaveGate.submit(RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE))
            drain(leaveGate, leaveFixture.flight)
            leaveGate.submit(RenderCommand(commandId = "leave", kind = RenderCommandKind.LEAVE_FACILITY))
            val left = drain(leaveGate, leaveFixture.flight).single()
            takeoffGate.submit(RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE))
            drain(takeoffGate, takeoffFixture.flight)
            takeoffGate.submit(RenderCommand(commandId = "takeoff", kind = RenderCommandKind.TAKEOFF))
            val takenOff = drain(takeoffGate, takeoffFixture.flight).single()

            assertTrue(left.accepted)
            assertTrue(takenOff.accepted)
            assertNull(leaveFixture.activeDialogueSessionId())
            assertNull(takeoffFixture.activeDialogueSessionId())
            assertTrue(leaveFixture.dialogues.activeSessions().isEmpty())
            assertTrue(takeoffFixture.dialogues.activeSessions().isEmpty())
        } finally {
            leaveFixture.close()
            takeoffFixture.close()
        }
    }

    @Test
    fun `exception completes command and does not leave it in flight`() {
        val real = session()
        val failing = object : FlightSession by real {
            override fun startTurn(): org.oncraft.core.errors.Result<SystemState> = error("boom")
        }
        val gate = CommandGate()
        val command = RenderCommand(commandId = "failure", kind = RenderCommandKind.START_TURN)
        gate.submit(command)

        val ack = drain(gate, failing).single()

        assertFalse(ack.accepted)
        assertEquals("COMMAND_FAILED", ack.code)
        assertEquals("boom", ack.message)
        assertEquals(ack, gate.submit(command))
    }

    @Test
    fun `cancellation releases in flight command`() {
        val real = session()
        val cancelling = object : FlightSession by real {
            override fun startTurn(): org.oncraft.core.errors.Result<SystemState> =
                throw kotlinx.coroutines.CancellationException("stop")
        }
        val gate = CommandGate()
        val command = RenderCommand(commandId = "cancel", kind = RenderCommandKind.START_TURN)
        gate.submit(command)

        kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> { drain(gate, cancelling) }

        assertNull(gate.submit(command))
    }

    @Test
    fun `completed retention evicts oldest terminal outcome and preserves newest duplicate`() {
        val gate = CommandGate(completedRetention = 2)
        val commands = listOf("first", "second", "third").map { id ->
            RenderCommand(commandId = id, kind = RenderCommandKind.SET_AUTOPILOT, x = 1, y = 2)
        }
        val acknowledgements = commands.map { command ->
            assertNull(gate.submit(command))
            drain(gate, session()).single()
        }

        assertEquals(acknowledgements.last(), gate.submit(commands.last()))
        assertNull(gate.submit(commands.first()))
    }

    @Test
    fun `pending queue rejects overflow without executing the rejected command`() {
        val gate = CommandGate()
        val session = session()
        val commands = (1..1_025).map { index ->
            RenderCommand(commandId = "command-$index", kind = RenderCommandKind.SET_AUTOPILOT, x = index, y = 2)
        }
        val submissions = commands.map(gate::submit)

        assertEquals("COMMAND_QUEUE_FULL", submissions.last()?.code)
        assertEquals(submissions.last(), gate.submit(commands.last()))
        assertEquals(1_024, drain(gate, session).size)
        assertEquals(1_024, session.playerShip()?.targetCoordinates?.x)
    }

    private class PlanningSession(
        val delegate: SystemSession,
    ) : FlightSession by delegate {
        var phase: WorldPhase? = null
        override val worldPhase: WorldPhase
            get() = phase ?: delegate.worldPhase
    }

    private class LocationFixture(
        val session: PlanningSession,
        val engine: GalaxyEngine,
        val transitions: LocationTransitionService,
    )

    private fun locationFixture(target: Coordinates = Coordinates(10, 20)): LocationFixture {
        val system = StarSystem(
            id = "sol",
            planets = listOf(
                org.oncraft.space.model.Planet(
                    id = "earth",
                    coordinates = target,
                    facilities = listOf(
                        org.oncraft.space.model.Facility(
                            "spaceport",
                            "Spaceport",
                            org.oncraft.space.model.FacilityType.SPACEPORT,
                        ),
                    ),
                ),
            ),
        )
        val ship = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout"),
            coordinates = Coordinates(10, 20),
        )
        val session = PlanningSession(
            SystemSession(
                map = system,
                playerShipId = ship.shipId,
                initialState = SystemState("sol", mapOf(ship.shipId to ship)),
            ),
        )
        val galaxy = Galaxy(
            id = "test",
            title = "Test",
            startSystemId = "sol",
            systems = mapOf("sol" to system),
            routes = emptyList(),
        )
        val engine = GalaxyEngine()
        runBlocking { engine.start(galaxy) }
        return LocationFixture(session, engine, LocationTransitionService(engine) { session })
    }

    private fun drain(gate: CommandGate, session: FlightSession): List<CommandAck> = runBlocking {
        gate.drain(session)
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

internal const val INTERACTION_PLAYER = "player"
internal const val INTERACTION_SYSTEM = "sol"
internal const val INTERACTION_PLANET = "earth"
internal const val INTERACTION_HUB_FACILITY = "hub"
internal const val INTERACTION_OTHER_FACILITY = "other"
internal const val INTERACTION_DIALOGUE = "hub-dialogue"
internal const val INTERACTION_NPC = "hub-npc"
internal const val INTERACTION_QUEST = "quest"
internal const val INTERACTION_TALK = "talk"

internal data class InteractionFixture(
    val flight: SystemSession,
    val galaxy: GalaxyEngine,
    val dialogues: DialogueEngine,
    val activities: ActivitySlices,
    val interactions: InteractionSession,
    val boundary: InteractionBoundary,
    val playerEngine: PlayerEngine,
    val activityRegistry: ActivityRegistry,
    val transitions: LocationTransitionService,
    val eventBus: InMemoryEventBus,
    val marketSlices: org.oncraft.app.slices.session.MarketSlices? = null,
) {
    fun provider() = boundary

    fun activeDialogueSessionId(): String? = runBlocking {
        boundary.refresh()
        boundary.current().dialogue?.sessionId
    }

    fun player(): PlayerState.Active = runBlocking {
        playerEngine.current().getOrThrow() as PlayerState.Active
    }

    fun close() = activities.close()
}

internal fun interactionGate(fixture: InteractionFixture) = CommandGate(
    locationTransitions = fixture.transitions,
    interactionBoundary = fixture.boundary,
)

internal fun uiActionWireContract(name: String): String {
    val candidates = listOf(
        java.nio.file.Path.of("render-client-rs", "fixtures", "ui", "action-wire-contract.json"),
        java.nio.file.Path.of("..", "render-client-rs", "fixtures", "ui", "action-wire-contract.json"),
        java.nio.file.Path.of("..", "..", "render-client-rs", "fixtures", "ui", "action-wire-contract.json"),
    )
    val path = candidates.firstOrNull { java.nio.file.Files.exists(it) }
        ?: error("action-wire-contract.json not found from ${java.nio.file.Path.of("").toAbsolutePath()}")
    val root = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(java.nio.file.Files.readString(path))
    val node = root.get(name) ?: error("missing wire contract entry: $name")
    return node.toString()
}

internal fun interactionFixture(
    initialFacilityId: String = INTERACTION_HUB_FACILITY,
    marketFactory: ((PlayerEngine) -> org.oncraft.app.slices.session.MarketSlices)? = null,
    playerCredits: Long = 0,
): InteractionFixture {
    val activityRegistry = ActivityRegistry()
    activityRegistry.register(
        Activity(
            id = INTERACTION_QUEST,
            kind = ActivityKind.WORK,
            title = "Choice",
            source = ActivitySource.STATION,
            giverFacilityId = INTERACTION_HUB_FACILITY,
            steps = listOf(
                Step(
                    id = "choose",
                    condition = Condition(ConditionType.CHOICE),
                    choices = listOf(Choice(id = "go", text = "Go", nextStepId = "wait")),
                ),
                Step(id = "wait", condition = Condition(ConditionType.WAIT)),
            ),
        ),
    )
    activityRegistry.register(
        Activity(
            id = INTERACTION_TALK,
            kind = ActivityKind.WORK,
            title = "Talk",
            source = ActivitySource.STATION,
            giverFacilityId = INTERACTION_HUB_FACILITY,
            returnToGiver = true,
            reward = Reward(credits = 100),
            steps = listOf(
                Step(
                    id = "talk",
                    condition = Condition(
                        ConditionType.TALK_TO,
                        npcId = INTERACTION_NPC,
                        dialogueId = INTERACTION_DIALOGUE,
                    ),
                ),
            ),
        ),
    )
    val dialogueRegistry = DialogueRegistry()
    dialogueRegistry.register(
        Dialogue(
            id = INTERACTION_DIALOGUE,
            title = "Hub",
            startNodeId = "start",
            nodes = mapOf(
                "start" to DialogueNode(
                    id = "start",
                    speaker = "Keeper",
                    text = "Start",
                    choices = listOf(
                        DialogueChoice(id = "advance", text = "Advance", nextNodeId = "after"),
                    ),
                ),
                "after" to DialogueNode(
                    id = "after",
                    speaker = "Keeper",
                    text = "After",
                    choices = listOf(
                        DialogueChoice(
                            id = "fail",
                            text = "Fail",
                            nextNodeId = "final",
                            actions = listOf(
                                DialogueAction.GiveCredits(10),
                                DialogueAction.TakeCredits(9_999),
                            ),
                        ),
                    ),
                ),
                "final" to DialogueNode(
                    id = "final",
                    speaker = "Keeper",
                    text = "Final",
                    choices = listOf(DialogueChoice(id = "leave", text = "Leave")),
                ),
            ),
        ),
    )
    val system = StarSystem(
        id = INTERACTION_SYSTEM,
        planets = listOf(
            Planet(
                id = INTERACTION_PLANET,
                facilities = listOf(
                    Facility(
                        id = INTERACTION_HUB_FACILITY,
                        name = "Hub",
                        type = FacilityType.SPACEPORT,
                        hubDialogueId = INTERACTION_DIALOGUE,
                        hubNpcId = INTERACTION_NPC,
                    ),
                    Facility(
                        id = INTERACTION_OTHER_FACILITY,
                        name = "Other",
                        type = FacilityType.MARKET,
                    ),
                ),
            ),
        ),
    )
    val eventBus = InMemoryEventBus()
    val galaxy = GalaxyEngine(eventBus)
    runBlocking {
        galaxy.start(
            Galaxy(
                id = "galaxy",
                title = "Galaxy",
                startSystemId = INTERACTION_SYSTEM,
                systems = mapOf(INTERACTION_SYSTEM to system),
                routes = emptyList(),
            ),
        ).getOrThrow()
        galaxy.land(INTERACTION_PLANET).getOrThrow()
        galaxy.enterFacility(initialFacilityId).getOrThrow()
    }
    val playerEngine = PlayerEngine(
        INTERACTION_PLAYER,
        PlayerState.Active(
            playerId = INTERACTION_PLAYER,
            credits = playerCredits,
            inventory = Inventory.EMPTY,
            ships = if (marketFactory != null) {
                listOf(ShipInstance(id = INTERACTION_PLAYER, templateId = "scout", name = "Scout", hullId = "hull_mk1"))
            } else {
                emptyList()
            },
            activeShipId = if (marketFactory != null) INTERACTION_PLAYER else null,
        ),
        eventBus,
    )
    val marketSlices = marketFactory?.invoke(playerEngine) ?: org.oncraft.app.slices.session.MarketSlices(
        markets = emptyMap(),
        engine = org.oncraft.market.engine.MarketEngine,
        playerEngine = playerEngine,
    )
    val activities = ActivitySlices(
        engine = ActivityEngine(activityRegistry, emptyMap()),
        registry = activityRegistry,
        playerEngine = playerEngine,
        eventBus = eventBus,
        playerId = INTERACTION_PLAYER,
        itemChecker = ItemChecker { _, _ -> true },
        statConfigs = emptyMap(),
    )
    eventBus.subscribe(org.oncraft.event.model.EventListener { event -> activities.enqueue(event) })
    val dialogues = DialogueEngine(dialogueRegistry, eventBus)
    val transitionMutex = Mutex()
    val ship = ShipInSpace(
        shipId = INTERACTION_PLAYER,
        ship = ShipInstance(id = INTERACTION_PLAYER, templateId = "scout"),
        coordinates = Coordinates(10, 20),
    )
    val flight = SystemSession(
        map = system,
        playerShipId = ship.shipId,
        initialState = SystemState(INTERACTION_SYSTEM, mapOf(ship.shipId to ship)),
    )
    val interactions = InteractionSession(
        dialogues = dialogues,
        activities = activities,
        actionApplier = PlayerDialogueActionApplier(playerEngine),
        players = playerEngine,
        galaxy = galaxy,
        activityRegistry = activityRegistry,
        localPlayerId = INTERACTION_PLAYER,
        transitionMutex = transitionMutex,
    )
    return InteractionFixture(
        flight = flight,
        galaxy = galaxy,
        dialogues = dialogues,
        activities = activities,
        interactions = interactions,
        boundary = InteractionBoundary(
            interactions = interactions,
            quests = org.oncraft.app.slices.session.quest.QuestSessionImpl(
                activities = activities,
                activityEngine = ActivityEngine(activityRegistry, emptyMap()),
                registry = activityRegistry,
                playerEngine = playerEngine,
                playerId = INTERACTION_PLAYER,
                itemChecker = ItemChecker { _, _ -> true },
            ),
            activities = activities,
            players = playerEngine,
            dialogues = dialogues,
            galaxy = galaxy,
            activityRegistry = activityRegistry,
            markets = marketSlices,
        ),
        playerEngine = playerEngine,
        activityRegistry = activityRegistry,
        transitions = LocationTransitionService(galaxy, transitionMutex) { flight },
        eventBus = eventBus,
        marketSlices = marketSlices,
    )
}

