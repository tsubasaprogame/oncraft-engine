package org.oncraft.render.api

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class RenderJsonTest {
    @Test
    fun `snapshot survives json round trip`() {
        // Arrange
        val snapshot = RenderSnapshot(
            sequence = 4,
            tick = 120,
            systemId = "sol",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = listOf(
                RenderShip(
                    "player", true, RenderPoint(1f, 2f), 45.0, 2.0,
                    90, 100, 20, 30, "scout",
                    listOf(RenderModuleState(0, "laser_mk1", true, 100)),
                ),
                RenderShip(
                    "npc", false, RenderPoint(8f, 9f), 90.0, 1.0,
                    50, 50, 0, 0, "trader", emptyList(),
                ),
            ),
            bodies = listOf(
                RenderBody("earth", RenderBodyKind.PLANET, RenderPoint(30f, 40f), 5f, "rocky"),
                RenderBody("station", RenderBodyKind.STATION, RenderPoint(10f, 10f), 2f, "station"),
            ),
        )

        // Act
        val restored = RenderJson.decodeServerMessage(RenderJson.encode(snapshot))

        // Assert
        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals(listOf("player", "npc"), restored.ships.map { it.id })
    }

    @Test
    fun `command and acknowledgement survive json round trip`() {
        // Arrange
        val command = RenderCommand(commandId = "cmd-1", kind = RenderCommandKind.SET_AUTOPILOT, x = 20, y = 30)
        val ack = CommandAck(commandId = "cmd-1", accepted = true)

        // Act
        val restoredCommand = RenderJson.decodeCommand(RenderJson.encode(command))
        val restoredAck = RenderJson.decodeServerMessage(RenderJson.encode(ack))

        // Assert
        assertEquals(command, restoredCommand)
        assertEquals(ack, restoredAck)
    }

    @Test
    fun `protocol errors decode and invalid message directions are rejected`() {
        // Arrange
        val error = RenderProtocolError(code = "INVALID_MESSAGE", message = "Rejected")
        val command = RenderCommand(commandId = "cmd-2", kind = RenderCommandKind.START_TURN)
        val wrongCommandType = RenderJson.encode(command)
            .replace(RenderMessageType.COMMAND.name, RenderMessageType.SNAPSHOT.name)

        // Act / Assert
        assertEquals(error, RenderJson.decodeServerMessage(RenderJson.encode(error)))
        assertFailsWith<IllegalArgumentException> { RenderJson.decodeCommand(wrongCommandType) }
        assertFailsWith<IllegalArgumentException> { RenderJson.decodeServerMessage("{}") }
        assertFailsWith<IllegalArgumentException> {
            RenderJson.decodeServerMessage(RenderJson.encode(command))
        }
    }

    @Test
    fun `combat snapshot survives json round trip with weapon target and shot order`() {
        // Arrange
        val snapshot = RenderSnapshot(
            sequence = 8,
            tick = 240,
            systemId = "sol",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = listOf(
                RenderShip(
                    id = "player",
                    player = true,
                    position = RenderPoint(1f, 2f),
                    heading = 45.0,
                    speed = 2.0,
                    hullHp = 90,
                    maxHullHp = 100,
                    shieldHp = 20,
                    maxShieldHp = 30,
                    modelId = "scout",
                    modules = listOf(RenderModuleState(1, "laser_mk1", true, 100)),
                    weapons = listOf(
                        RenderWeapon(4, "missile_mk2", 30, 400, 20, "EXPLOSIVE"),
                        RenderWeapon(1, "laser_mk1", 10, 250, 10, "ENERGY"),
                    ),
                    shieldReductionPercent = 25,
                ),
            ),
            bodies = emptyList(),
            combat = RenderCombat(
                turnNumber = 3,
                resolutionTicksTotal = 90,
                tickRemaining = 45,
                sharedTargetId = "npc-shared",
                weaponTargets = listOf(
                    RenderWeaponTarget(4, "npc-b"),
                    RenderWeaponTarget(1, "npc-a"),
                ),
                lastShots = listOf(
                    RenderShot(
                        shooterId = "player",
                        targetId = "npc-b",
                        from = RenderPoint(1f, 2f),
                        to = RenderPoint(8f, 9f),
                        damage = 30,
                        moduleId = "missile_mk2",
                        slotIndex = 4,
                        damageType = "EXPLOSIVE",
                        volleyIndex = 1,
                        delayTicks = 30,
                    ),
                    RenderShot(
                        shooterId = "player",
                        targetId = "npc-a",
                        from = RenderPoint(2f, 3f),
                        to = RenderPoint(5f, 6f),
                        damage = 10,
                        moduleId = "laser_mk1",
                        slotIndex = 1,
                        damageType = "ENERGY",
                        volleyIndex = 0,
                        delayTicks = 0,
                    ),
                ),
            ),
        )

        // Act
        val restored = RenderJson.decodeServerMessage(RenderJson.encode(snapshot))

        // Assert
        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals(listOf(4, 1), restored.ships.single().weapons.map { it.slotIndex })
        assertEquals(listOf(4, 1), restored.combat?.weaponTargets?.map { it.slotIndex })
        assertEquals(listOf(1, 0), restored.combat?.lastShots?.map { it.volleyIndex })
    }

    @Test
    fun `combat commands survive json round trip with slot and target fields`() {
        // Arrange
        val commands = listOf(
            RenderCommand(commandId = "cmd-start", kind = RenderCommandKind.START_COMBAT),
            RenderCommand(
                commandId = "cmd-set",
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = 4,
                targetId = "npc-b",
            ),
            RenderCommand(
                commandId = "cmd-clear",
                kind = RenderCommandKind.CLEAR_WEAPON_TARGET,
                slotIndex = 1,
            ),
        )

        // Act
        val restored = commands.map { RenderJson.decodeCommand(RenderJson.encode(it)) }

        // Assert
        assertEquals(commands, restored)
        assertEquals(listOf(null, 4, 1), restored.map { it.slotIndex })
        assertEquals(listOf(null, "npc-b", null), restored.map { it.targetId })
    }

    @Test
    fun `snapshot json without combat fields decodes with compatibility defaults`() {
        // Arrange
        val json = """
            {"schemaVersion":1,"sequence":4,"tick":120,"systemId":"sol","worldPhase":"PLANNING","ships":[{"id":"player","player":true,"position":{"x":1.0,"y":2.0},"heading":45.0,"speed":2.0,"hullHp":90,"maxHullHp":100,"shieldHp":20,"maxShieldHp":30,"modelId":"scout","modules":[]}],"bodies":[],"type":"SNAPSHOT"}
        """.trimIndent()

        // Act
        val restored = RenderJson.decodeServerMessage(json)

        // Assert
        assertIs<RenderSnapshot>(restored)
        assertEquals(emptyList(), restored.ships.single().weapons)
        assertEquals(0, restored.ships.single().shieldReductionPercent)
        assertEquals(null, restored.combat)
    }

    @Test
    fun `empty ship collections are omitted and decode as empty`() {
        // Arrange
        val snapshot = RenderSnapshot(
            sequence = 5,
            tick = 120,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = listOf(
                RenderShip(
                    "npc", false, RenderPoint(8f, 9f), 90.0, 0.0,
                    50, 50, 0, 0, "trader", emptyList(),
                ),
            ),
            bodies = emptyList(),
        )

        // Act
        val encoded = RenderJson.encode(snapshot)
        val restored = RenderJson.decodeServerMessage(encoded)

        // Assert
        assertEquals(false, encoded.contains("\"modules\""))
        assertEquals(false, encoded.contains("\"weapons\""))
        assertIs<RenderSnapshot>(restored)
        assertEquals(emptyList(), restored.ships.single().modules)
        assertEquals(emptyList(), restored.ships.single().weapons)
    }

    @Test
    fun `location snapshot survives json round trip with facilities and pending landing`() {
        // Arrange
        val snapshot = RenderSnapshot(
            sequence = 9,
            tick = 90,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            location = RenderLocation(
                kind = RenderLocationKind.PLANET,
                systemId = "sol",
                planetId = "earth",
                facilities = listOf(RenderFacility("spaceport", "Spaceport", "SPACEPORT")),
                pendingLanding = RenderLanding("earth", 0),
            ),
        )

        // Act
        val restored = RenderJson.decodeServerMessage(RenderJson.encode(snapshot))

        // Assert
        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals(RenderLanding("earth", 0), restored.location.pendingLanding)
    }

    @Test
    fun `snapshot json without location decodes with schema one defaults`() {
        // Arrange
        val json = """
            {"schemaVersion":1,"sequence":4,"tick":120,"systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],"type":"SNAPSHOT"}
        """.trimIndent()

        // Act
        val restored = RenderJson.decodeServerMessage(json)

        // Assert
        assertIs<RenderSnapshot>(restored)
        assertEquals(RenderLocation(), restored.location)
        assertEquals(RENDER_SCHEMA_VERSION, restored.schemaVersion)
    }

    @Test
    fun `location commands survive json round trip`() {
        val commands = listOf(
            RenderCommand(commandId = "request", kind = RenderCommandKind.REQUEST_LANDING, targetId = "earth"),
            RenderCommand(commandId = "complete", kind = RenderCommandKind.COMPLETE_LANDING, targetId = "earth"),
            RenderCommand(commandId = "takeoff", kind = RenderCommandKind.TAKEOFF),
            RenderCommand(commandId = "enter", kind = RenderCommandKind.ENTER_FACILITY, targetId = "spaceport"),
            RenderCommand(commandId = "leave", kind = RenderCommandKind.LEAVE_FACILITY),
        )

        val restored = commands.map { RenderJson.decodeCommand(RenderJson.encode(it)) }

        assertEquals(commands, restored)
        assertEquals(
            listOf(
                RenderCommandKind.REQUEST_LANDING,
                RenderCommandKind.COMPLETE_LANDING,
                RenderCommandKind.TAKEOFF,
                RenderCommandKind.ENTER_FACILITY,
                RenderCommandKind.LEAVE_FACILITY,
            ),
            restored.map { it.kind },
        )
    }

    @Test
    fun `clear weapon target command does not require target id`() {
        // Arrange
        val json = """
            {"commandId":"cmd-clear","kind":"CLEAR_WEAPON_TARGET","slotIndex":3,"type":"COMMAND"}
        """.trimIndent()

        // Act
        val restored = RenderJson.decodeCommand(json)

        // Assert
        assertEquals(RenderCommandKind.CLEAR_WEAPON_TARGET, restored.kind)
        assertEquals(3, restored.slotIndex)
        assertEquals(null, restored.targetId)
    }
}
