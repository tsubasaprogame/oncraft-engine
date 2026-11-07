package org.oncraft.demo.bot

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderChoice
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderInteraction
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderMarket
import org.oncraft.render.api.RenderMarketOffer
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DemoScenarioTest {
    @TempDir
    lateinit var runDir: Path

    @Test
    fun `autopilot acknowledgement alone does not prove movement`() {
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = mutableListOf(demoSnapshot(sequence = 2)),
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "ack-only") { it.runFlight() }
        }

        assertEquals(DemoStage.FLIGHT, error.stage)
        assertTrue(error.message.orEmpty().contains("STUCK"))
        assertEquals(
            listOf(RenderCommandKind.SET_AUTOPILOT, RenderCommandKind.START_TURN),
            transport.commands.map { it.kind },
        )
    }

    @Test
    fun `flight completes after player coordinates change`() {
        val movedPlayer = demoPlayer(position = RenderPoint(18f, 0f))
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2),
                demoSnapshot(sequence = 3, ships = listOf(movedPlayer, demoNpc())),
            ),
        )

        withScenario(transport, "moved") { it.runFlight() }

        assertEquals(2, transport.afterSequences.size)
        assertEquals(
            listOf(RenderCommandKind.SET_AUTOPILOT, RenderCommandKind.START_TURN),
            transport.commands.map { it.kind },
        )
        val autopilot = transport.commands.first()
        assertEquals(900, autopilot.x)
        assertEquals(500, autopilot.y)
    }

    @Test
    fun `missing player or landing body fails with stage diagnostic`() {
        val missingPlayer = ScriptedTransport(
            initialSnapshot = demoSnapshot(ships = listOf(demoNpc())),
        )
        val playerError = assertFailsWith<DemoException> {
            withScenario(missingPlayer, "missing-player") { it.runFlight() }
        }
        assertEquals(DemoStage.FLIGHT, playerError.stage)
        assertTrue(playerError.message.orEmpty().contains("player", ignoreCase = true))
        assertTrue(missingPlayer.commands.isEmpty())

        val missingEarth = ScriptedTransport(
            initialSnapshot = demoSnapshot(bodies = emptyList()),
        )
        val bodyError = assertFailsWith<DemoException> {
            withScenario(missingEarth, "missing-earth") { it.runFlight() }
        }
        assertEquals(DemoStage.FLIGHT, bodyError.stage)
        assertTrue(bodyError.message.orEmpty().contains("earth", ignoreCase = true))
        assertTrue(missingEarth.commands.isEmpty())
    }

    @Test
    fun `combat assigns every available weapon and observes player shot`() {
        val player = demoPlayer()
        val near = demoNpc()
        val far = demoNpc(id = "pirate-far", position = RenderPoint(100f, 0f))
        val initialShips = listOf(player, far, near)
        val damagedShips = listOf(player, far, near.copy(hullHp = 90))
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(ships = initialShips),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, ships = initialShips, combat = demoCombat()),
                demoSnapshot(
                    sequence = 3,
                    ships = damagedShips,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(lastShots = listOf(demoShot())),
                ),
                demoSnapshot(sequence = 4, ships = damagedShips),
            ),
        )

        withScenario(transport, "combat-success") { it.runCombat() }

        assertEquals(
            listOf(
                RenderCommandKind.START_COMBAT,
                RenderCommandKind.SET_AUTOPILOT,
                RenderCommandKind.SET_WEAPON_TARGET,
                RenderCommandKind.SET_WEAPON_TARGET,
                RenderCommandKind.START_TURN,
            ),
            transport.commands.map { it.kind },
        )
        assertEquals("pirate-near", transport.commands.first().targetId)
        val waypoint = transport.commands[1]
        assertEquals(50, waypoint.x)
        assertEquals(0, waypoint.y)
        val assignments = transport.commands.filter { it.kind == RenderCommandKind.SET_WEAPON_TARGET }
        assertEquals(listOf(2, 5), assignments.map { it.slotIndex })
        assertTrue(assignments.all { it.targetId == "pirate-near" })
    }

    @Test
    fun `combat explicitly ends after selected target is destroyed`() {
        val destroyedShips = listOf(demoPlayer(), demoNpc(hullHp = 0))
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, combat = demoCombat()),
                demoSnapshot(
                    sequence = 3,
                    ships = destroyedShips,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(lastShots = listOf(demoShot())),
                ),
                demoSnapshot(sequence = 4, ships = destroyedShips, combat = demoCombat()),
                demoSnapshot(sequence = 5, ships = destroyedShips),
            ),
        )

        withScenario(transport, "combat-target-destroyed") { it.runCombat() }

        assertEquals(RenderCommandKind.END_COMBAT, transport.commands.last().kind)
        assertEquals(1, transport.commands.count { it.kind == RenderCommandKind.START_TURN })
    }

    @Test
    fun `combat waits for planning before starting`() {
        val initialShips = listOf(demoPlayer(), demoNpc())
        val damagedShips = listOf(demoPlayer(), demoNpc(hullHp = 90))
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(
                ships = initialShips,
                worldPhase = RenderWorldPhase.RESOLVING,
            ),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, ships = initialShips),
                demoSnapshot(sequence = 3, ships = initialShips, combat = demoCombat()),
                demoSnapshot(
                    sequence = 4,
                    ships = damagedShips,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(lastShots = listOf(demoShot())),
                ),
                demoSnapshot(sequence = 5, ships = damagedShips),
            ),
        )

        withScenario(transport, "combat-waits-for-planning") { it.runCombat() }

        assertEquals(RenderCommandKind.START_COMBAT, transport.commands.first().kind)
        assertEquals(2L, transport.commandSnapshotSequences.first())
    }

    @Test
    fun `combat proceeds with per weapon targets when shared target is absent`() {
        val damagedShips = listOf(demoPlayer(), demoNpc(hullHp = 90))
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, combat = demoCombat(sharedTargetId = null)),
                demoSnapshot(
                    sequence = 3,
                    ships = damagedShips,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(
                        lastShots = listOf(demoShot()),
                        sharedTargetId = null,
                    ),
                ),
                demoSnapshot(sequence = 4, ships = damagedShips),
            ),
        )

        withScenario(transport, "combat-per-weapon-targets") { it.runCombat() }

        assertEquals(RenderCommandKind.START_TURN, transport.commands.last().kind)
    }

    @Test
    fun `combat observes shot from intermediate resolving snapshot`() {
        val initialShips = listOf(demoPlayer(), demoNpc())
        val damagedShips = listOf(demoPlayer(), demoNpc(hullHp = 90))
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(ships = initialShips),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, ships = initialShips, combat = demoCombat()),
                demoSnapshot(
                    sequence = 3,
                    ships = initialShips,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(),
                ),
                demoSnapshot(
                    sequence = 4,
                    ships = damagedShips,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(lastShots = listOf(demoShot())),
                ),
                demoSnapshot(sequence = 5, ships = damagedShips),
            ),
        )

        withScenario(transport, "combat-intermediate-shot") { it.runCombat() }

        assertEquals(1, transport.commands.count { it.kind == RenderCommandKind.START_TURN })
    }

    @Test
    fun `damage to another npc does not count as selected target damage`() {
        val player = demoPlayer()
        val selected = demoNpc()
        val other = demoNpc(id = "pirate-other", position = RenderPoint(100f, 0f))
        val initialShips = listOf(player, selected, other)
        val damagedShips = listOf(player, selected, other.copy(hullHp = 80))
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(ships = initialShips),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, ships = initialShips, combat = demoCombat()),
                demoSnapshot(
                    sequence = 3,
                    ships = damagedShips,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(lastShots = listOf(demoShot(targetId = "pirate-other"))),
                ),
                demoSnapshot(sequence = 4, ships = damagedShips),
            ),
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "other-npc-damage") { it.runCombat() }
        }

        assertEquals(DemoStage.COMBAT, error.stage)
        assertTrue(error.message.orEmpty().contains("target", ignoreCase = true))
    }

    @Test
    fun `same target keeps baseline even when ship list order changes`() {
        val player = demoPlayer()
        val selected = demoNpc()
        val other = demoNpc(
            id = "pirate-other",
            position = RenderPoint(100f, 0f),
            hullHp = 120,
        )
        val initialShips = listOf(player, selected, other)
        val reorderedDamagedShips = listOf(other, player, selected.copy(hullHp = 90))
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(ships = initialShips),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, ships = initialShips, combat = demoCombat()),
                demoSnapshot(
                    sequence = 3,
                    ships = reorderedDamagedShips,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(lastShots = listOf(demoShot())),
                ),
                demoSnapshot(sequence = 4, ships = reorderedDamagedShips),
            ),
        )

        withScenario(transport, "reordered-target") { it.runCombat() }

        assertEquals("pirate-near", transport.commands.first().targetId)
    }

    @Test
    fun `combat ends only with live player and confirmed target damage`() {
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, combat = demoCombat()),
                demoSnapshot(
                    sequence = 3,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(),
                ),
                demoSnapshot(sequence = 4),
            ),
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "unconfirmed-combat-end") { it.runCombat() }
        }

        assertEquals(DemoStage.COMBAT, error.stage)
        assertTrue(error.message.orEmpty().contains("confirmed", ignoreCase = true))
    }

    @Test
    fun `stale pre-turn shot and damage do not complete combat`() {
        val initialShips = listOf(demoPlayer(), demoNpc())
        val staleReady = demoSnapshot(
            sequence = 2,
            ships = listOf(demoPlayer(), demoNpc(hullHp = 90)),
            combat = demoCombat(lastShots = listOf(demoShot())),
        )
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(sequence = 1, ships = initialShips),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 3,
                    ships = initialShips,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(),
                ),
                demoSnapshot(sequence = 4, ships = initialShips),
            ),
            publishedOnSend = staleReady,
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "stale-pre-turn-evidence") { it.runCombat() }
        }

        assertEquals(DemoStage.COMBAT, error.stage)
        assertTrue(error.message.orEmpty().contains("confirmed", ignoreCase = true))
    }

    @Test
    fun `selected target damage without player shot does not complete combat`() {
        val damagedShips = listOf(demoPlayer(), demoNpc(hullHp = 90))
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, combat = demoCombat()),
                demoSnapshot(
                    sequence = 3,
                    ships = damagedShips,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(
                        lastShots = listOf(demoShot(shooterId = "pirate-near", targetId = "player")),
                    ),
                ),
                demoSnapshot(sequence = 4, ships = damagedShips),
            ),
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "damage-without-player-shot") { it.runCombat() }
        }

        assertEquals(DemoStage.COMBAT, error.stage)
        assertTrue(error.message.orEmpty().contains("confirmed", ignoreCase = true))
    }

    @Test
    fun `player death fails even if target was damaged`() {
        val deadPlayer = demoPlayer(hullHp = 0)
        val damagedTarget = demoNpc(hullHp = 90)
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, combat = demoCombat()),
                demoSnapshot(
                    sequence = 3,
                    ships = listOf(deadPlayer, damagedTarget),
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(lastShots = listOf(demoShot())),
                ),
            ),
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "player-death") { it.runCombat() }
        }

        assertEquals(DemoStage.COMBAT, error.stage)
        assertTrue(error.message.orEmpty().contains("live player", ignoreCase = true))
    }

    @Test
    fun `ninety turns without resolution fail instead of looping`() {
        val snapshots = mutableListOf(demoSnapshot(sequence = 2, combat = demoCombat()))
        var sequence = 3L
        for (turn in 1..90) {
            snapshots += demoSnapshot(
                sequence = sequence++,
                worldPhase = RenderWorldPhase.RESOLVING,
                combat = demoCombat(turnNumber = turn),
            )
            snapshots += demoSnapshot(
                sequence = sequence++,
                combat = demoCombat(turnNumber = turn + 1),
            )
        }
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = snapshots,
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "turn-budget") { it.runCombat() }
        }

        assertEquals(DemoStage.COMBAT, error.stage)
        assertTrue(error.message.orEmpty().contains("90"))
        assertEquals(90, transport.commands.count { it.kind == RenderCommandKind.START_TURN })
    }

    @Test
    fun `landing waits for resolving phase before completion`() {
        val pending = RenderLanding(targetId = "earth", requestTick = 10)
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(
                location = RenderLocation(landableTargetIds = listOf("earth")),
            ),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 2,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    location = RenderLocation(
                        landableTargetIds = listOf("earth"),
                        pendingLanding = pending,
                    ),
                ),
                demoSnapshot(
                    sequence = 3,
                    location = RenderLocation(
                        landableTargetIds = listOf("earth"),
                        pendingLanding = pending,
                    ),
                ),
                demoSnapshot(
                    sequence = 4,
                    location = RenderLocation(
                        kind = RenderLocationKind.PLANET,
                        planetId = "earth",
                    ),
                ),
            ),
        )

        withScenario(transport, "landing-resolution") { it.runLanding() }

        assertEquals(
            listOf(RenderCommandKind.REQUEST_LANDING, RenderCommandKind.COMPLETE_LANDING),
            transport.commands.map { it.kind },
        )
        assertEquals(listOf<Long?>(1L, 3L), transport.commandSnapshotSequences)
    }

    @Test
    fun `autopilot is used when earth is not yet landable`() {
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 2,
                    location = RenderLocation(landableTargetIds = listOf("earth")),
                ),
                demoSnapshot(
                    sequence = 3,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    location = RenderLocation(
                        landableTargetIds = listOf("earth"),
                        pendingLanding = RenderLanding("earth", requestTick = 20),
                    ),
                ),
                demoSnapshot(
                    sequence = 4,
                    location = RenderLocation(
                        landableTargetIds = listOf("earth"),
                        pendingLanding = RenderLanding("earth", requestTick = 20),
                    ),
                ),
                demoSnapshot(
                    sequence = 5,
                    location = RenderLocation(
                        kind = RenderLocationKind.PLANET,
                        planetId = "earth",
                    ),
                ),
            ),
        )

        withScenario(transport, "landing-autopilot") { it.runLanding() }

        assertEquals(
            listOf(
                RenderCommandKind.SET_AUTOPILOT,
                RenderCommandKind.START_TURN,
                RenderCommandKind.REQUEST_LANDING,
                RenderCommandKind.COMPLETE_LANDING,
            ),
            transport.commands.map { it.kind },
        )
        assertEquals(900, transport.commands.first().x)
        assertEquals(500, transport.commands.first().y)
        assertEquals("earth", transport.commands[2].targetId)
    }

    @Test
    fun `landing autopilot starts consecutive turns until earth is landable`() {
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2),
                demoSnapshot(sequence = 3),
                demoSnapshot(
                    sequence = 4,
                    location = RenderLocation(landableTargetIds = listOf("earth")),
                ),
                demoSnapshot(
                    sequence = 5,
                    worldPhase = RenderWorldPhase.RESOLVING,
                    location = RenderLocation(
                        landableTargetIds = listOf("earth"),
                        pendingLanding = RenderLanding("earth", requestTick = 20),
                    ),
                ),
                demoSnapshot(
                    sequence = 6,
                    location = RenderLocation(
                        landableTargetIds = listOf("earth"),
                        pendingLanding = RenderLanding("earth", requestTick = 20),
                    ),
                ),
                demoSnapshot(
                    sequence = 7,
                    location = RenderLocation(
                        kind = RenderLocationKind.PLANET,
                        planetId = "earth",
                    ),
                ),
            ),
        )

        withScenario(transport, "landing-multiple-turns") { it.runLanding() }

        assertEquals(3, transport.commands.count { it.kind == RenderCommandKind.START_TURN })
        assertEquals(RenderCommandKind.COMPLETE_LANDING, transport.commands.last().kind)
    }

    @Test
    fun `return requires planet then space in order`() {
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(
                location = RenderLocation(
                    kind = RenderLocationKind.FACILITY,
                    planetId = "earth",
                    facilityId = "earth_bar",
                ),
            ),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 2,
                    location = RenderLocation(
                        kind = RenderLocationKind.PLANET,
                        planetId = "earth",
                    ),
                ),
                demoSnapshot(sequence = 3),
            ),
        )

        withScenario(transport, "return-order") { it.runReturn() }

        assertEquals(
            listOf(RenderCommandKind.LEAVE_FACILITY, RenderCommandKind.TAKEOFF),
            transport.commands.map { it.kind },
        )
        assertEquals(listOf<Long?>(1L, 2L), transport.commandSnapshotSequences)
    }

    @Test
    fun `hyperjump approaches the zone and returns to the original system`() {
        val solJump = org.oncraft.render.api.RenderJumpPoint(
            "jp_ac", "alpha_centauri", RenderPoint(50f, 0f), 20f,
        )
        val alphaJump = org.oncraft.render.api.RenderJumpPoint(
            "jp_sol", "sol", RenderPoint(100f, 900f), 20f,
        )
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(jumpPoints = listOf(solJump)),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 2,
                    ships = listOf(demoPlayer(position = RenderPoint(50f, 0f))),
                    jumpPoints = listOf(solJump),
                ),
                demoSnapshot(
                    sequence = 3,
                    systemId = "alpha_centauri",
                    ships = listOf(demoPlayer(position = RenderPoint(100f, 900f))),
                    jumpPoints = listOf(alphaJump),
                ),
                demoSnapshot(
                    sequence = 4,
                    ships = listOf(demoPlayer(position = RenderPoint(50f, 0f))),
                    jumpPoints = listOf(solJump),
                ),
            ),
        )

        withScenario(transport, "hyperjump-round-trip") { it.runHyperjump() }

        assertEquals(
            listOf(
                RenderCommandKind.SET_AUTOPILOT,
                RenderCommandKind.START_TURN,
                RenderCommandKind.HYPERJUMP,
                RenderCommandKind.HYPERJUMP,
            ),
            transport.commands.map { it.kind },
        )
        assertEquals(
            listOf("alpha_centauri", "sol"),
            transport.commands.filter { it.kind == RenderCommandKind.HYPERJUMP }.map { it.targetId },
        )
    }

    @Test
    fun `hyperjump requires an available destination`() {
        val transport = ScriptedTransport(
            snapshots = mutableListOf(demoSnapshot(sequence = 2, jumpPoints = emptyList())),
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "hyperjump-no-destination") { it.runHyperjump() }
        }

        assertEquals(DemoStage.HYPERJUMP, error.stage)
        assertTrue(error.message.orEmpty().contains("No hyperjump destination"))
        assertTrue(transport.commands.isEmpty())
    }

    @Test
    fun `hyperjump rejects missing or unsafe return arrival zones`() {
        val solJump = org.oncraft.render.api.RenderJumpPoint(
            "jp_ac", "alpha_centauri", RenderPoint(0f, 0f), 20f,
        )
        val alphaJump = org.oncraft.render.api.RenderJumpPoint(
            "jp_sol", "sol", RenderPoint(100f, 900f), 20f,
        )
        val missingReturn = ScriptedTransport(
            initialSnapshot = demoSnapshot(jumpPoints = listOf(solJump)),
            snapshots = mutableListOf(
                demoSnapshot(sequence = 2, systemId = "alpha_centauri", jumpPoints = emptyList()),
            ),
        )

        val missingError = assertFailsWith<DemoException> {
            withScenario(missingReturn, "hyperjump-no-return") { it.runHyperjump() }
        }

        assertTrue(missingError.message.orEmpty().contains("No return jump point"))
        assertEquals(listOf(RenderCommandKind.HYPERJUMP), missingReturn.commands.map { it.kind })

        val outsideReturn = ScriptedTransport(
            initialSnapshot = demoSnapshot(jumpPoints = listOf(solJump)),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 2,
                    systemId = "alpha_centauri",
                    jumpPoints = listOf(alphaJump),
                ),
            ),
        )

        val outsideError = assertFailsWith<DemoException> {
            withScenario(outsideReturn, "hyperjump-outside-return") { it.runHyperjump() }
        }

        assertTrue(outsideError.message.orEmpty().contains("outside the return jump point"))
        assertEquals(listOf(RenderCommandKind.HYPERJUMP), outsideReturn.commands.map { it.kind })
    }

    @Test
    fun `full run executes all eight stages in order`() {
        val planet = RenderLocation(kind = RenderLocationKind.PLANET, planetId = "earth")
        val bar = demoFacilityLocation("earth_bar")
        val solJump = org.oncraft.render.api.RenderJumpPoint(
            "jp_ac", "alpha_centauri", RenderPoint(50f, 0f), 20f,
        )
        val alphaJump = org.oncraft.render.api.RenderJumpPoint(
            "jp_sol", "sol", RenderPoint(100f, 900f), 20f,
        )
        val readyActivity = demoActivity(
            status = RenderActivityStatus.READY_TO_TURN_IN,
            canTurnIn = true,
            currentStepId = "final",
        )
        val initialOffer = RenderMarketOffer(
            "laser_mk1", "MODULE", 100, ownedCount = 0, canBuy = true,
            stock = 3, sellPrice = 50, sellableInstanceIds = emptyList(),
        )
        val boughtOffer = initialOffer.copy(
            ownedCount = 1,
            stock = 2,
            sellableInstanceIds = listOf("bought-item"),
        )
        val soldOffer = initialOffer.copy()
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 2,
                    ships = listOf(demoPlayer(position = RenderPoint(10f, 0f)), demoNpc()),
                ),
                demoSnapshot(sequence = 3, combat = demoCombat()),
                demoSnapshot(
                    sequence = 4,
                    ships = listOf(demoPlayer(), demoNpc(hullHp = 90)),
                    worldPhase = RenderWorldPhase.RESOLVING,
                    combat = demoCombat(lastShots = listOf(demoShot())),
                ),
                demoSnapshot(
                    sequence = 5,
                    ships = listOf(demoPlayer(), demoNpc(hullHp = 90)),
                    location = RenderLocation(landableTargetIds = listOf("earth")),
                ),
                demoSnapshot(
                    sequence = 6,
                    ships = listOf(demoPlayer(), demoNpc(hullHp = 90)),
                    location = RenderLocation(
                        landableTargetIds = listOf("earth"),
                        pendingLanding = RenderLanding("earth", requestTick = 50),
                    ),
                ),
                demoSnapshot(sequence = 7, location = planet),
                demoSnapshot(sequence = 8, location = bar, interaction = RenderInteraction(credits = 500)),
                demoSnapshot(
                    sequence = 9,
                    location = bar,
                    interaction = RenderInteraction(
                        credits = 500,
                        dialogue = demoDialogue(choices = emptyList(), terminal = true),
                        activities = listOf(readyActivity),
                    ),
                ),
                demoSnapshot(sequence = 10, location = bar, interaction = RenderInteraction(credits = 500)),
                demoSnapshot(sequence = 11, location = planet),
                marketSnapshot(sequence = 12, credits = 500, offer = initialOffer),
                marketSnapshot(sequence = 13, credits = 400, offer = boughtOffer),
                marketSnapshot(sequence = 14, credits = 450, offer = soldOffer),
                demoSnapshot(sequence = 15, location = planet),
                demoSnapshot(
                    sequence = 16,
                    ships = listOf(demoPlayer(position = RenderPoint(50f, 0f))),
                    jumpPoints = listOf(solJump),
                ),
                demoSnapshot(
                    sequence = 17,
                    systemId = "alpha_centauri",
                    ships = listOf(demoPlayer(position = RenderPoint(100f, 900f))),
                    jumpPoints = listOf(alphaJump),
                ),
                demoSnapshot(
                    sequence = 18,
                    ships = listOf(demoPlayer(position = RenderPoint(50f, 0f))),
                    jumpPoints = listOf(solJump),
                ),
            ),
        )

        withScenario(transport, "full-run") { it.run() }

        assertEquals(
            listOf(
                RenderCommandKind.SET_AUTOPILOT,
                RenderCommandKind.START_TURN,
                RenderCommandKind.START_COMBAT,
                RenderCommandKind.SET_AUTOPILOT,
                RenderCommandKind.SET_WEAPON_TARGET,
                RenderCommandKind.SET_WEAPON_TARGET,
                RenderCommandKind.START_TURN,
                RenderCommandKind.REQUEST_LANDING,
                RenderCommandKind.COMPLETE_LANDING,
                RenderCommandKind.ENTER_FACILITY,
                RenderCommandKind.START_HUB_DIALOGUE,
                RenderCommandKind.TURN_IN_ACTIVITY,
                RenderCommandKind.LEAVE_FACILITY,
                RenderCommandKind.ENTER_FACILITY,
                RenderCommandKind.BUY_MARKET_ITEM,
                RenderCommandKind.SELL_MARKET_ITEM,
                RenderCommandKind.LEAVE_FACILITY,
                RenderCommandKind.TAKEOFF,
                RenderCommandKind.HYPERJUMP,
                RenderCommandKind.HYPERJUMP,
            ),
            transport.commands.map { it.kind },
        )
        assertEquals(1, transport.commands.single { it.kind == RenderCommandKind.BUY_MARKET_ITEM }.quantity)
        assertEquals("bought-item", transport.commands.single { it.kind == RenderCommandKind.SELL_MARKET_ITEM }.targetId)
        assertEquals(1, transport.commands.single { it.kind == RenderCommandKind.SELL_MARKET_ITEM }.quantity)
        val commandKinds = transport.commands.map { it.kind }
        assertTrue(commandKinds.indexOf(RenderCommandKind.SELL_MARKET_ITEM) >
            commandKinds.indexOf(RenderCommandKind.BUY_MARKET_ITEM))
        assertTrue(commandKinds.indexOf(RenderCommandKind.SELL_MARKET_ITEM) <
            commandKinds.lastIndexOf(RenderCommandKind.LEAVE_FACILITY))
    }

    @Test
    fun `dialogue logs speaker body and chooses first enabled choice`() {
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(
                location = RenderLocation(kind = RenderLocationKind.PLANET, planetId = "earth"),
            ),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 2,
                    location = RenderLocation(
                        kind = RenderLocationKind.FACILITY,
                        planetId = "earth",
                        facilityId = "earth_bar",
                    ),
                    interaction = RenderInteraction(credits = 100),
                ),
                demoSnapshot(
                    sequence = 3,
                    location = RenderLocation(
                        kind = RenderLocationKind.FACILITY,
                        planetId = "earth",
                        facilityId = "earth_bar",
                    ),
                    interaction = RenderInteraction(
                        credits = 100,
                        dialogue = demoDialogue(
                            body = "Need a job?",
                            choices = listOf(
                                RenderChoice("leave", "Leave", enabled = false),
                                RenderChoice("accept", "Accept"),
                            ),
                        ),
                    ),
                ),
                demoSnapshot(
                    sequence = 4,
                    location = RenderLocation(
                        kind = RenderLocationKind.FACILITY,
                        planetId = "earth",
                        facilityId = "earth_bar",
                    ),
                    interaction = RenderInteraction(
                        credits = 100,
                        dialogue = demoDialogue(
                            body = "Safe travels.",
                            choices = emptyList(),
                            terminal = true,
                        ),
                    ),
                ),
            ),
        )

        withScenario(transport, "dialogue-success") { it.runDialogue() }

        assertEquals(
            listOf(
                RenderCommandKind.ENTER_FACILITY,
                RenderCommandKind.START_HUB_DIALOGUE,
                RenderCommandKind.CHOOSE_DIALOGUE,
            ),
            transport.commands.map { it.kind },
        )
        val choice = transport.commands.last()
        assertEquals("dialogue-session", choice.sessionId)
        assertEquals("accept", choice.choiceId)
        val log = Files.readString(runDir.resolve("dialogue-success/demo.log"))
        assertTrue(log.contains("Barkeeper"))
        assertTrue(log.contains("Need a job?"))
        assertTrue(log.contains("Safe travels."))
    }

    @Test
    fun `terminal dialogue is not closed twice`() {
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(
                location = RenderLocation(kind = RenderLocationKind.PLANET, planetId = "earth"),
            ),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 2,
                    location = RenderLocation(
                        kind = RenderLocationKind.FACILITY,
                        planetId = "earth",
                        facilityId = "earth_bar",
                    ),
                    interaction = RenderInteraction(credits = 100),
                ),
                demoSnapshot(
                    sequence = 3,
                    location = RenderLocation(
                        kind = RenderLocationKind.FACILITY,
                        planetId = "earth",
                        facilityId = "earth_bar",
                    ),
                    interaction = RenderInteraction(
                        credits = 100,
                        dialogue = demoDialogue(choices = emptyList(), terminal = true),
                    ),
                ),
            ),
        )

        withScenario(transport, "dialogue-terminal") { it.runDialogue() }

        assertEquals(
            listOf(RenderCommandKind.ENTER_FACILITY, RenderCommandKind.START_HUB_DIALOGUE),
            transport.commands.map { it.kind },
        )
        assertTrue(transport.commands.none { it.kind == RenderCommandKind.CLOSE_DIALOGUE })
    }

    @Test
    fun `thirty choices without terminal state fail`() {
        val facility = RenderLocation(
            kind = RenderLocationKind.FACILITY,
            planetId = "earth",
            facilityId = "earth_bar",
        )
        val snapshots = mutableListOf(
            demoSnapshot(
                sequence = 2,
                location = facility,
                interaction = RenderInteraction(credits = 100),
            ),
        )
        for (node in 0..30) {
            snapshots += demoSnapshot(
                sequence = node + 3L,
                location = facility,
                interaction = RenderInteraction(
                    credits = 100,
                    dialogue = demoDialogue(
                        body = "Node $node",
                        choices = listOf(RenderChoice("choice-$node", "Continue")),
                    ),
                ),
            )
        }
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(
                location = RenderLocation(kind = RenderLocationKind.PLANET, planetId = "earth"),
            ),
            snapshots = snapshots,
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "dialogue-budget") { it.runDialogue() }
        }

        assertEquals(DemoStage.DIALOGUE, error.stage)
        assertTrue(error.message.orEmpty().contains("30"))
        assertEquals(30, transport.commands.count { it.kind == RenderCommandKind.CHOOSE_DIALOGUE })
        assertTrue(transport.commands.none { it.kind == RenderCommandKind.CLOSE_DIALOGUE })
    }

    @Test
    fun `available corelib is accepted and completed`() {
        val transport = ScriptedTransport(
            initialSnapshot = activitySnapshot(1, demoActivity(canAccept = true)),
            snapshots = mutableListOf(
                activitySnapshot(
                    2,
                    demoActivity(
                        status = RenderActivityStatus.ACTIVE,
                        currentStepId = "d0_prologue",
                        objective = "Choose the first task",
                        choices = listOf(
                            RenderChoice("locked", "Locked", enabled = false),
                            RenderChoice("d1_work", "Work"),
                        ),
                    ),
                ),
                activitySnapshot(
                    3,
                    demoActivity(
                        status = RenderActivityStatus.READY_TO_TURN_IN,
                        canTurnIn = true,
                        currentStepId = "final",
                        objective = "Report back",
                    ),
                ),
                activitySnapshot(4, null, credits = 150),
            ),
        )

        withScenario(transport, "activity-available") { it.runActivity() }

        assertEquals(
            listOf(
                RenderCommandKind.ACCEPT_ACTIVITY,
                RenderCommandKind.CHOOSE_ACTIVITY,
                RenderCommandKind.TURN_IN_ACTIVITY,
            ),
            transport.commands.map { it.kind },
        )
        assertTrue(transport.commands.all { it.targetId == "corelib" })
        assertEquals("d1_work", transport.commands[1].choiceId)
        val log = Files.readString(runDir.resolve("activity-available/demo.log"))
        assertTrue(log.contains("d0_prologue"))
        assertTrue(log.contains("Choose the first task"))
        assertTrue(log.contains("d1_work"))
    }

    @Test
    fun `corelib can complete automatically after its final choice`() {
        val transport = ScriptedTransport(
            initialSnapshot = activitySnapshot(
                1,
                demoActivity(
                    status = RenderActivityStatus.ACTIVE,
                    currentStepId = "d5_trigger",
                    choices = listOf(RenderChoice("d5_submit", "Submit")),
                ),
            ),
            snapshots = mutableListOf(activitySnapshot(2, null, credits = 1500)),
        )

        withScenario(transport, "activity-auto-complete") { it.runActivity() }

        assertEquals(listOf(RenderCommandKind.CHOOSE_ACTIVITY), transport.commands.map { it.kind })
        assertEquals("d5_submit", transport.commands.single().choiceId)
        val log = Files.readString(runDir.resolve("activity-auto-complete/demo.log"))
        assertTrue(log.contains("Activity completed"))
        assertTrue(log.contains("credits=1500"))
    }

    @Test
    fun `dialogue activated corelib is not accepted twice`() {
        val transport = ScriptedTransport(
            initialSnapshot = activitySnapshot(
                1,
                demoActivity(
                    status = RenderActivityStatus.ACTIVE,
                    currentStepId = "d1_morning",
                    choices = listOf(RenderChoice("work", "Work")),
                ),
            ),
            snapshots = mutableListOf(
                activitySnapshot(
                    2,
                    demoActivity(
                        status = RenderActivityStatus.READY_TO_TURN_IN,
                        canTurnIn = true,
                        currentStepId = "final",
                    ),
                ),
                activitySnapshot(3, null),
            ),
        )

        withScenario(transport, "activity-already-active") { it.runActivity() }

        assertEquals(
            listOf(RenderCommandKind.CHOOSE_ACTIVITY, RenderCommandKind.TURN_IN_ACTIVITY),
            transport.commands.map { it.kind },
        )
        assertTrue(transport.commands.none { it.kind == RenderCommandKind.ACCEPT_ACTIVITY })
    }

    @Test
    fun `automatic activity transitions wait for fresh snapshots`() {
        val automatic = demoActivity(
            status = RenderActivityStatus.ACTIVE,
            currentStepId = "automatic",
            choices = emptyList(),
        )
        val transport = ScriptedTransport(
            initialSnapshot = activitySnapshot(1, automatic),
            snapshots = mutableListOf(
                activitySnapshot(2, automatic),
                activitySnapshot(
                    3,
                    demoActivity(
                        status = RenderActivityStatus.ACTIVE,
                        currentStepId = "choice-ready",
                        choices = listOf(RenderChoice("continue", "Continue")),
                    ),
                ),
                activitySnapshot(
                    4,
                    demoActivity(
                        status = RenderActivityStatus.READY_TO_TURN_IN,
                        canTurnIn = true,
                        currentStepId = "final",
                    ),
                ),
                activitySnapshot(5, null),
            ),
        )

        withScenario(transport, "activity-automatic") { it.runActivity() }

        assertEquals(
            listOf(RenderCommandKind.CHOOSE_ACTIVITY, RenderCommandKind.TURN_IN_ACTIVITY),
            transport.commands.map { it.kind },
        )
        assertEquals(listOf<Long?>(3L, 4L), transport.commandSnapshotSequences)
        assertTrue(transport.commands.all { it.choiceId != null || it.kind == RenderCommandKind.TURN_IN_ACTIVITY })
    }

    @Test
    fun `ready activity is turned in and disappears from facility list`() {
        val ready = demoActivity(
            status = RenderActivityStatus.READY_TO_TURN_IN,
            canTurnIn = true,
            currentStepId = "final",
        )
        val transport = ScriptedTransport(
            initialSnapshot = activitySnapshot(1, ready),
            snapshots = mutableListOf(
                activitySnapshot(2, ready),
                activitySnapshot(3, null),
            ),
        )

        withScenario(transport, "activity-ready") { it.runActivity() }

        assertEquals(listOf(RenderCommandKind.TURN_IN_ACTIVITY), transport.commands.map { it.kind })
        assertEquals(listOf(1L, 2L), transport.afterSequences)
    }

    @Test
    fun `no progress or sixty actions fail`() {
        val stalled = ScriptedTransport(
            initialSnapshot = activitySnapshot(
                1,
                demoActivity(status = RenderActivityStatus.ACTIVE, currentStepId = "waiting"),
            ),
        )
        val stalledError = assertFailsWith<DemoException> {
            withScenario(stalled, "activity-stalled") { it.runActivity() }
        }
        assertEquals(DemoStage.ACTIVITY, stalledError.stage)
        assertTrue(stalledError.message.orEmpty().contains("STUCK"))
        assertTrue(stalled.commands.isEmpty())

        val snapshots = mutableListOf<RenderSnapshot>()
        for (step in 1..60) {
            snapshots += activitySnapshot(
                step + 1L,
                demoActivity(
                    status = RenderActivityStatus.ACTIVE,
                    currentStepId = "step-$step",
                    choices = listOf(RenderChoice("choice-$step", "Continue")),
                    progress = step,
                ),
            )
        }
        val looping = ScriptedTransport(
            initialSnapshot = activitySnapshot(
                1,
                demoActivity(
                    status = RenderActivityStatus.ACTIVE,
                    currentStepId = "step-0",
                    choices = listOf(RenderChoice("choice-0", "Continue")),
                ),
            ),
            snapshots = snapshots,
        )

        val loopingError = assertFailsWith<DemoException> {
            withScenario(looping, "activity-budget") { it.runActivity() }
        }

        assertEquals(DemoStage.ACTIVITY, loopingError.stage)
        assertTrue(loopingError.message.orEmpty().contains("60"))
        assertEquals(60, looping.commands.count { it.kind == RenderCommandKind.CHOOSE_ACTIVITY })
    }

    @Test
    fun `activity rejects missing unavailable and invalid ready states before commands`() {
        val missing = ScriptedTransport(
            snapshots = mutableListOf(activitySnapshot(1, null)),
        )
        val missingError = assertFailsWith<DemoException> {
            withScenario(missing, "activity-missing") { it.runActivity() }
        }
        assertTrue(missingError.message.orEmpty().contains("missing"))

        val unavailable = ScriptedTransport(
            initialSnapshot = activitySnapshot(1, demoActivity(canAccept = false)),
        )
        val unavailableError = assertFailsWith<DemoException> {
            withScenario(unavailable, "activity-unavailable") { it.runActivity() }
        }
        assertTrue(unavailableError.message.orEmpty().contains("cannot be accepted"))

        val invalidReady = ScriptedTransport(
            initialSnapshot = activitySnapshot(
                1,
                demoActivity(status = RenderActivityStatus.READY_TO_TURN_IN, canTurnIn = false),
            ),
        )
        val readyError = assertFailsWith<DemoException> {
            withScenario(invalidReady, "activity-invalid-ready") { it.runActivity() }
        }
        assertTrue(readyError.message.orEmpty().contains("cannot be turned in"))
        assertTrue(listOf(missing, unavailable, invalidReady).all { it.commands.isEmpty() })
    }

    @Test
    fun `market buys and sells first affordable module with full round trip proof`() {
        val initialOffer = RenderMarketOffer(
            "laser_mk1", "MODULE", 100, ownedCount = 0, canBuy = true,
            stock = 3, sellPrice = 50, sellableInstanceIds = emptyList(),
        )
        val boughtOffer = initialOffer.copy(
            ownedCount = 1,
            stock = 2,
            sellableInstanceIds = listOf("bought-item"),
        )
        val soldOffer = initialOffer.copy()
        val transport = marketTransport(
            initialOffer,
            marketSnapshot(sequence = 4, credits = 400, offer = boughtOffer),
            marketSnapshot(sequence = 5, credits = 450, offer = soldOffer),
        )

        withScenario(transport, "market-success") { it.runMarket() }

        assertEquals(
            listOf(
                RenderCommandKind.LEAVE_FACILITY,
                RenderCommandKind.ENTER_FACILITY,
                RenderCommandKind.BUY_MARKET_ITEM,
                RenderCommandKind.SELL_MARKET_ITEM,
            ),
            transport.commands.map { it.kind },
        )
        assertEquals("earth_market", transport.commands[1].targetId)
        assertEquals("laser_mk1", transport.commands[2].targetId)
        assertEquals("bought-item", transport.commands[3].targetId)
        assertEquals(1, transport.commands[3].quantity)
        val log = Files.readString(runDir.resolve("market-success/demo.log"))
        assertTrue(log.contains("creditsBefore=500"))
        assertTrue(log.contains("creditsAfterPurchase=400"))
        assertTrue(log.contains("creditsAfterSale=450"))
        assertTrue(log.contains("ownedBefore=0"))
        assertTrue(log.contains("ownedAfterPurchase=1"))
        assertTrue(log.contains("ownedAfterSale=0"))
        assertTrue(log.contains("stockBefore=3"))
        assertTrue(log.contains("stockAfterPurchase=2"))
        assertTrue(log.contains("stockAfterSale=3"))
        assertTrue(log.contains("instanceId=bought-item"))
    }

    @Test
    fun `market selects an unowned module instead of a compatible existing stack`() {
        val stacked = RenderMarketOffer(
            "laser_mk1", "MODULE", 100, ownedCount = 1, canBuy = true,
            stock = 3, sellPrice = 50, sellableInstanceIds = listOf("existing-laser"),
        )
        val fresh = RenderMarketOffer(
            "shield_mk1", "MODULE", 100, ownedCount = 0, canBuy = true,
            stock = 2, sellPrice = 50, sellableInstanceIds = emptyList(),
        )
        val boughtStacked = stacked.copy(
            ownedCount = 2,
            stock = 2,
            sellableInstanceIds = listOf("existing-laser", "new-laser"),
        )
        val boughtFresh = fresh.copy(
            ownedCount = 1,
            stock = 1,
            sellableInstanceIds = listOf("new-shield"),
        )
        fun snapshot(sequence: Long, credits: Long, first: RenderMarketOffer, second: RenderMarketOffer) =
            demoSnapshot(
                sequence = sequence,
                location = demoFacilityLocation("earth_market"),
                interaction = RenderInteraction(
                    credits = credits,
                    market = RenderMarket(listOf(first, second)),
                ),
            )
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(
                location = demoFacilityLocation("earth_bar"),
                interaction = RenderInteraction(credits = 500),
            ),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 2,
                    location = RenderLocation(kind = RenderLocationKind.PLANET, planetId = "earth"),
                ),
                snapshot(3, 500, stacked, fresh),
                snapshot(4, 400, boughtStacked, boughtFresh),
                snapshot(5, 450, stacked, fresh),
            ),
        )

        withScenario(transport, "market-unowned-module") { it.runMarket() }

        assertEquals("shield_mk1", transport.commands.single { it.kind == RenderCommandKind.BUY_MARKET_ITEM }.targetId)
        assertEquals("new-shield", transport.commands.single { it.kind == RenderCommandKind.SELL_MARKET_ITEM }.targetId)
    }

    @Test
    fun `market waits for complete purchase and sale evidence`() {
        val initial = RenderMarketOffer(
            "laser_mk1", "MODULE", 100, 0, true,
            stock = 3, sellPrice = 50, sellableInstanceIds = emptyList(),
        )
        val bought = initial.copy(ownedCount = 1, stock = 2, sellableInstanceIds = listOf("bought-item"))
        val sold = initial.copy()
        val transport = marketTransport(
            initial,
            marketSnapshot(4, 399, bought),
            marketSnapshot(5, 400, bought.copy(ownedCount = 0)),
            marketSnapshot(6, 400, bought.copy(sellableInstanceIds = emptyList())),
            marketSnapshot(7, 400, bought),
            marketSnapshot(8, 449, sold),
            marketSnapshot(9, 450, sold.copy(ownedCount = 1)),
            marketSnapshot(10, 450, sold.copy(stock = 2)),
            marketSnapshot(11, 450, sold.copy(sellableInstanceIds = listOf("bought-item"))),
            marketSnapshot(12, 450, sold),
        )

        withScenario(transport, "market-complete-evidence") { it.runMarket() }

        assertEquals(
            listOf(
                RenderCommandKind.LEAVE_FACILITY,
                RenderCommandKind.ENTER_FACILITY,
                RenderCommandKind.BUY_MARKET_ITEM,
                RenderCommandKind.SELL_MARKET_ITEM,
            ),
            transport.commands.map { it.kind },
        )
    }

    @Test
    fun `accepted market purchase without proof is stuck`() {
        val initialOffer = RenderMarketOffer(
            "laser_mk1", "MODULE", 100, ownedCount = 0, canBuy = true,
            stock = 3, sellPrice = 50, sellableInstanceIds = emptyList(),
        )
        val transport = marketTransport(initialOffer)

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "market-unconfirmed") { it.runMarket() }
        }

        assertEquals(DemoStage.MARKET, error.stage)
        assertTrue(error.message.orEmpty().contains("STUCK"))
    }

    @Test
    fun `purchase with unchanged stock is stuck`() {
        val initial = RenderMarketOffer(
            "laser_mk1", "MODULE", 100, 0, true,
            stock = 3, sellPrice = 50, sellableInstanceIds = emptyList(),
        )
        val inconsistent = initial.copy(
            ownedCount = 1,
            stock = 3,
            sellableInstanceIds = listOf("bought-item"),
        )
        val transport = marketTransport(initial, marketSnapshot(4, 400, inconsistent))

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "market-stock-mismatch") { it.runMarket() }
        }

        assertTrue(error.message.orEmpty().contains("STUCK"))
        assertTrue(transport.commands.none { it.kind == RenderCommandKind.SELL_MARKET_ITEM })
    }

    @Test
    fun `rejected sale fails immediately`() {
        val initial = RenderMarketOffer(
            "laser_mk1", "MODULE", 100, 0, true,
            stock = 3, sellPrice = 50, sellableInstanceIds = emptyList(),
        )
        val bought = initial.copy(ownedCount = 1, stock = 2, sellableInstanceIds = listOf("bought-item"))
        val transport = marketTransport(
            initial,
            marketSnapshot(4, 400, bought),
            rejectedKinds = setOf(RenderCommandKind.SELL_MARKET_ITEM),
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "market-sale-rejected") { it.runMarket() }
        }

        assertTrue(error.message.orEmpty().contains("DOMAIN_REJECTED"))
    }

    @Test
    fun `zero stock module is not selected`() {
        val empty = RenderMarketOffer(
            "laser_mk1", "MODULE", 100, 0, true,
            stock = 0, sellPrice = 50, sellableInstanceIds = emptyList(),
        )
        val transport = marketTransport(empty)

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "market-zero-stock") { it.runMarket() }
        }

        assertTrue(error.message.orEmpty().contains("No affordable module"))
        assertTrue(transport.commands.none { it.kind == RenderCommandKind.BUY_MARKET_ITEM })
    }

    @Test
    fun `empty market fails before purchase`() {
        val transport = ScriptedTransport(
            initialSnapshot = demoSnapshot(location = demoFacilityLocation("earth_bar")),
            snapshots = mutableListOf(
                demoSnapshot(
                    sequence = 2,
                    location = RenderLocation(kind = RenderLocationKind.PLANET, planetId = "earth"),
                ),
                demoSnapshot(
                    sequence = 3,
                    location = demoFacilityLocation("earth_market"),
                    interaction = RenderInteraction(credits = 500, market = RenderMarket(emptyList())),
                ),
            ),
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "market-empty") { it.runMarket() }
        }

        assertEquals(DemoStage.MARKET, error.stage)
        assertTrue(error.message.orEmpty().contains("No affordable module"))
        assertTrue(transport.commands.none { it.kind == RenderCommandKind.BUY_MARKET_ITEM })
    }

    @Test
    fun `rejected market purchase fails immediately`() {
        val initialOffer = RenderMarketOffer(
            "laser_mk1", "MODULE", 100, ownedCount = 0, canBuy = true,
            stock = 3, sellPrice = 50, sellableInstanceIds = emptyList(),
        )
        val transport = marketTransport(
            initialOffer,
            rejectedKinds = setOf(RenderCommandKind.BUY_MARKET_ITEM),
        )

        val error = assertFailsWith<DemoException> {
            withScenario(transport, "market-rejected") { it.runMarket() }
        }

        assertEquals(DemoStage.MARKET, error.stage)
        assertTrue(error.message.orEmpty().contains("DOMAIN_REJECTED"))
        assertEquals(2, transport.afterSequences.size)
    }

    private fun marketSnapshot(sequence: Long, credits: Long, offer: RenderMarketOffer) = demoSnapshot(
        sequence = sequence,
        location = demoFacilityLocation("earth_market"),
        interaction = RenderInteraction(credits = credits, market = RenderMarket(listOf(offer))),
    )

    private fun marketTransport(
        enteredOffer: RenderMarketOffer,
        vararg following: RenderSnapshot,
        rejectedKinds: Set<RenderCommandKind> = emptySet(),
    ) = ScriptedTransport(
        initialSnapshot = demoSnapshot(
            location = demoFacilityLocation("earth_bar"),
            interaction = RenderInteraction(credits = 500),
        ),
        snapshots = mutableListOf(
            demoSnapshot(
                sequence = 2,
                location = RenderLocation(kind = RenderLocationKind.PLANET, planetId = "earth"),
            ),
            marketSnapshot(sequence = 3, credits = 500, offer = enteredOffer),
            *following,
        ),
        rejectedKinds = rejectedKinds,
    )

    private fun activitySnapshot(
        sequence: Long,
        activity: org.oncraft.render.api.RenderActivitySummary?,
        credits: Long = 100,
    ) = demoSnapshot(
        sequence = sequence,
        location = demoFacilityLocation(),
        interaction = RenderInteraction(
            credits = credits,
            activities = listOfNotNull(activity),
        ),
    )

    private fun withScenario(
        transport: ScriptedTransport,
        directory: String,
        action: (DemoScenario) -> Unit,
    ) {
        DemoJournal(runDir.resolve(directory)).use { journal ->
            val scenario = DemoScenario(
                commander = DemoCommander(transport, journal),
                waiter = SnapshotWaiter(transport, journal),
                transport = transport,
                journal = journal,
                stageTimeout = Duration.ofMillis(100),
            )
            action(scenario)
        }
    }

    private class ScriptedTransport(
        initialSnapshot: RenderSnapshot? = null,
        private val snapshots: MutableList<RenderSnapshot> = mutableListOf(),
        private val publishedOnSend: RenderSnapshot? = null,
        private val rejectedKinds: Set<RenderCommandKind> = emptySet(),
    ) : DemoTransport {
        val commands = mutableListOf<RenderCommand>()
        val commandSnapshotSequences = mutableListOf<Long?>()
        val afterSequences = mutableListOf<Long>()
        private var latest: RenderSnapshot? = initialSnapshot

        override fun latestSnapshot(): RenderSnapshot? = latest

        override fun send(command: RenderCommand): CommandAck {
            commands += command
            commandSnapshotSequences += latest?.sequence
            publishedOnSend?.let { latest = it }
            val rejected = command.kind in rejectedKinds
            return CommandAck(
                commandId = command.commandId,
                accepted = !rejected,
                code = if (rejected) "DOMAIN_REJECTED" else null,
            )
        }

        override fun awaitNextSnapshot(afterSequence: Long, timeout: Duration): RenderSnapshot {
            afterSequences += afterSequence
            val next = snapshots.removeFirstOrNull()
            if (next != null) {
                latest = next
                return next
            }
            Thread.sleep(timeout.toMillis().coerceIn(1, 5))
            throw DemoTransportException("SNAPSHOT_TIMEOUT", "No scripted snapshot")
        }

        override fun protocolError(): RenderProtocolError? = null

        override fun close() = Unit
    }
}
