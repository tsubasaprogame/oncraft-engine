package org.oncraft.render.api

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RenderJsonTest {
    @Test
    fun `render origin and space unit round trip additively`() {
        val withWorldUnits = RenderSnapshot(
            sequence = 9,
            tick = 1,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            renderOrigin = RenderOrigin(15_900.0, 4.0, -8.0),
            spaceUnit = 10.0,
        )
        val restored = RenderJson.decodeServerMessage(RenderJson.encode(withWorldUnits))
        assertIs<RenderSnapshot>(restored)
        assertEquals(withWorldUnits, restored)
        assertEquals(RENDER_SCHEMA_VERSION, restored.schemaVersion)
        assertEquals(RenderOrigin(15_900.0, 4.0, -8.0), restored.renderOrigin)
        assertEquals(10.0, restored.spaceUnit)

        // Старый снапшот без новых полей должен декодироваться с defaults.
        val old = """
            {"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
             "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[]}
        """.trimIndent()
        val legacy = RenderJson.decodeServerMessage(old)
        assertIs<RenderSnapshot>(legacy)
        assertEquals(null, legacy.renderOrigin)
        assertEquals(null, legacy.spaceUnit)
    }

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
    fun `jump points and hyperjump command survive json round trip`() {
        val snapshot = RenderSnapshot(
            sequence = 5,
            tick = 120,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            jumpPoints = listOf(
                RenderJumpPoint("jp_ac", "alpha_centauri", RenderPoint(900f, 100f), 20f),
            ),
        )
        val command = RenderCommand(
            commandId = "jump-1",
            kind = RenderCommandKind.HYPERJUMP,
            targetId = "alpha_centauri",
        )

        val restoredSnapshot = RenderJson.decodeServerMessage(RenderJson.encode(snapshot))
        val restoredCommand = RenderJson.decodeCommand(RenderJson.encode(command))

        assertEquals(snapshot, restoredSnapshot)
        assertEquals(command, restoredCommand)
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
    fun `race vehicle input is an additive command payload`() {
        val command = RenderCommand(
            commandId = "race-1",
            kind = RenderCommandKind.SET_VEHICLE_INPUT,
            throttle = 1.0,
            steer = -0.5,
            brake = 0.25,
            handbrake = true,
            reset = true,
        )

        val encoded = RenderJson.encode(command)
        assertTrue(encoded.contains("\"kind\":\"SET_VEHICLE_INPUT\""))
        assertTrue(encoded.contains("\"throttle\":1.0"))
        assertTrue(encoded.contains("\"handbrake\":true"))
        assertEquals(command, RenderJson.decodeCommand(encoded))

        // Old commands stay valid: the new fields are optional.
        val legacy = RenderJson.decodeCommand(
            """{"schemaVersion":1,"commandId":"c","kind":"START_TURN","type":"COMMAND"}""",
        )
        assertEquals(null, legacy.throttle)
        assertEquals(null, legacy.reset)
    }

    @Test
    fun `first person camera and fps input are additive`() {
        val snapshot = RenderSnapshot(
            sequence = 12,
            tick = 34,
            systemId = "fps-demo",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            camera = RenderCamera(
                mode = RenderCameraMode.FIRST_PERSON,
                targetId = "player",
                yaw = 0.5f,
                pitch = -0.2f,
                eyeHeight = 1.62,
                fov = 1.2f,
            ),
        )

        val encodedSnapshot = RenderJson.encode(snapshot)
        assertTrue(encodedSnapshot.contains("\"mode\":\"FIRST_PERSON\""))
        assertTrue(encodedSnapshot.contains("\"yaw\":0.5"))
        assertEquals(snapshot, RenderJson.decodeServerMessage(encodedSnapshot))

        val command = RenderCommand(
            commandId = "fps-1",
            kind = RenderCommandKind.SET_FPS_INPUT,
            moveX = 0.5,
            moveZ = 1.0,
            jump = true,
            sprint = true,
            crouch = false,
            lookYawDelta = 10.0,
            lookPitchDelta = -5.0,
            fire = true,
            reload = false,
        )
        val encodedCommand = RenderJson.encode(command)
        assertTrue(encodedCommand.contains("\"kind\":\"SET_FPS_INPUT\""))
        assertEquals(command, RenderJson.decodeCommand(encodedCommand))

        // Legacy camera/command JSON without the new fields stays valid.
        val legacySnapshot = """
            {"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
             "systemId":"race","worldPhase":"RESOLVING","ships":[],"bodies":[],
             "camera":{"mode":"CHASE","targetId":"car"}}
        """.trimIndent()
        val restored = RenderJson.decodeServerMessage(legacySnapshot)
        assertIs<RenderSnapshot>(restored)
        assertEquals(null, restored.camera?.yaw)
        assertEquals(null, restored.camera?.eyeHeight)

        val legacyCommand = RenderJson.decodeCommand(
            """{"schemaVersion":1,"commandId":"c","kind":"START_TURN","type":"COMMAND"}""",
        )
        assertEquals(null, legacyCommand.moveX)
        assertEquals(null, legacyCommand.fire)
    }

    @Test
    fun `race hud is an additive snapshot payload`() {
        val hud = RenderRaceHud(
            speed = 23.5,
            nextCheckpointId = "cp-2",
            lapsCompleted = 1,
            lapCount = 3,
            phase = RenderRacePhase.RACING,
            countdownRemainingTicks = 0,
            lastLapTicks = 5400,
            bestLapTicks = 5100,
            playerFinished = false,
            position = 2,
            totalCars = 3,
        )
        val snapshot = RenderSnapshot(
            sequence = 5,
            tick = 120,
            systemId = "race-demo",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            raceHud = hud,
        )

        val encoded = RenderJson.encode(snapshot)
        assertTrue(encoded.contains("\"raceHud\""))
        assertTrue(encoded.contains("\"nextCheckpointId\":\"cp-2\""))
        assertTrue(encoded.contains("\"phase\":\"RACING\""))
        val restored = RenderJson.decodeServerMessage(encoded)
        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals(hud, restored.raceHud)

        // Old snapshots without the field stay valid and omit it when encoded.
        val legacy = RenderJson.decodeServerMessage(
            """{"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,""" +
                """"systemId":"race-demo","worldPhase":"RESOLVING","ships":[],"bodies":[]}""",
        )
        assertIs<RenderSnapshot>(legacy)
        assertEquals(null, legacy.raceHud)
        assertFalse(RenderJson.encode(legacy).contains("raceHud"))
    }

    @Test
    fun `rpg hud and input command are additive schema-v1 payloads`() {
        val hud = RenderRpgHud(
            phase = RenderRpgPhase.COMBAT,
            health = 82,
            maxHealth = 100,
            magicka = 42,
            maxMagicka = 60,
            stamina = 76,
            maxStamina = 100,
            compassHeading = 12.5,
            objectiveBearing = -35.0,
            objectiveDistance = 48.25,
            locationName = "Thornvale",
            questTitle = "The Road to Alderwatch",
            questObjective = "Defeat the Gloamfang raiders (3 remaining)",
            questStep = 3,
            questStepCount = 5,
            interactionPrompt = "Open the rusted postern",
            bannerTitle = "Ambush on the King's Road",
            bannerSubtitle = "Gloamfang raiders block the way",
            bannerTicksRemaining = 120,
            viewmodelSwing = 0.5,
            spellFlash = 0.25,
        )
        val snapshot = RenderSnapshot(
            sequence = 8,
            tick = 240,
            systemId = "rpg-demo",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            rpgHud = hud,
        )

        val encoded = RenderJson.encode(snapshot)
        assertTrue(encoded.contains("\"rpgHud\""))
        assertTrue(encoded.contains("\"locationName\":\"Thornvale\""))
        assertTrue(encoded.contains("\"phase\":\"COMBAT\""))
        assertTrue(encoded.contains("\"interactionPrompt\":\"Open the rusted postern\""))
        val restored = RenderJson.decodeServerMessage(encoded)
        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals(hud, restored.rpgHud)

        val command = RenderCommand(
            commandId = "rpg-1",
            kind = RenderCommandKind.SET_RPG_INPUT,
            moveX = -0.5,
            moveZ = 1.0,
            jump = true,
            sprint = false,
            lookYawDelta = 12.0,
            lookPitchDelta = -4.0,
            attack = true,
            cast = false,
            interact = true,
        )
        val encodedCommand = RenderJson.encode(command)
        assertTrue(encodedCommand.contains("\"kind\":\"SET_RPG_INPUT\""))
        assertTrue(encodedCommand.contains("\"attack\":true"))
        assertEquals(command, RenderJson.decodeCommand(encodedCommand))

        val legacyCommand = RenderJson.decodeCommand(
            """{"schemaVersion":1,"commandId":"c","kind":"SET_RPG_INPUT","type":"COMMAND"}""",
        )
        assertEquals(null, legacyCommand.attack)
        assertEquals(null, legacyCommand.cast)
        assertEquals(null, legacyCommand.interact)

        // Old snapshots without the field stay valid and omit it when encoded.
        val legacy = RenderJson.decodeServerMessage(
            """{"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,""" +
                """"systemId":"rpg-demo","worldPhase":"RESOLVING","ships":[],"bodies":[]}""",
        )
        assertIs<RenderSnapshot>(legacy)
        assertEquals(null, legacy.rpgHud)
        assertFalse(RenderJson.encode(legacy).contains("rpgHud"))
    }

    @Test
    fun `iron yard hud and input command are additive schema-v1 payloads`() {
        val hud = RenderIronYardHud(
            state = "playing",
            mode = "test",
            selectedCar = 4,
            category = 7,
            angleDegrees = -90.5,
            status = "ИСПЫТАНИЕ  /  Левый бок",
            specText = "Turbo   /   1380 кг   /   212 км/ч",
            hint = "WASD",
            note = "ok",
            optionIndex = "3 / 10",
            paintVisible = true,
            paintValue = "#ff5535",
            testLabel = "Испытание",
            againLabel = "Ещё раз",
            message = "Контакт",
            summary = "1-е место",
            boardText = "Турнир",
            board = listOf(
                RenderIronYardRankRow(1, 4, "Apex", 74.5, false, 18, 320.5, true),
            ),
            specBars = listOf(RenderIronYardSpecBar("Мощность", 0.75, "212 км/ч")),
            presetActive = listOf(true, false, false),
            options = listOf(
                RenderIronYardShopOption(10, "Карбон", "#20242a", true),
                RenderIronYardShopOption(-1, "Сток", null, false),
            ),
            speedKmh = 135,
            gear = "4",
            nos = 42.5,
            boosting = true,
            timer = "1:12",
            heatLabel = "Серия 2",
            signal = "Жёлтый",
            signalSub = "+120",
            signalCountdown = 3,
            stats = "12 ударов",
            damage = "FL 4%",
            tireWarn = "BL 0.72",
            hpFraction = 0.74,
            rankTitle = "Турнир",
            rankRows = listOf(RenderIronYardRankRow(1, 4, "Apex", 74.5, false, 18, 320.5, true)),
            labVisible = true,
            labInfo = "90 км/ч",
            labText = "BL 12%",
            labZones = listOf(RenderIronYardZone("BL", "Зад", 12.0, "Зад")),
            rubber = listOf(RenderIronYardTire("BL", "Зад лев.", 0.72, "0.72", false)),
            strikeEnabled = false,
            radar = listOf(RenderIronYardRadarDot(4, 62.0, 31.0, true, true, true)),
            muted = true,
            soundLabel = "Звук: выкл",
            recoil = false,
            kickLabel = "Тряска: выкл",
            velocityKmh = 90,
            angleTest = 6,
            carNames = listOf("Club", "Outlaw"),
        )
        val snapshot = RenderSnapshot(
            sequence = 21,
            tick = 420,
            systemId = "iron-yard",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            ironYardHud = hud,
        )

        val encoded = RenderJson.encode(snapshot)
        assertTrue(encoded.contains("\"ironYardHud\""))
        assertTrue(encoded.contains("\"selectedCar\":4"))
        assertTrue(encoded.contains("\"swatch\":\"#20242a\""))
        assertTrue(encoded.contains("\"message\":\"Контакт\""))
        val restored = RenderJson.decodeServerMessage(encoded)
        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals(hud, restored.ironYardHud)

        val command = RenderCommand(
            commandId = "iy-1",
            kind = RenderCommandKind.SET_IRON_YARD_INPUT,
            ironYardKeys = listOf("KeyW", "ShiftLeft"),
            ironYardAction = "tune:3:7",
            ironYardValue = 0.5,
        )
        val encodedCommand = RenderJson.encode(command)
        assertTrue(encodedCommand.contains("\"kind\":\"SET_IRON_YARD_INPUT\""))
        assertTrue(encodedCommand.contains("\"ironYardAction\":\"tune:3:7\""))
        assertEquals(command, RenderJson.decodeCommand(encodedCommand))

        val legacyCommand = RenderJson.decodeCommand(
            """{"schemaVersion":1,"commandId":"c","kind":"SET_IRON_YARD_INPUT","type":"COMMAND"}""",
        )
        assertEquals(null, legacyCommand.ironYardKeys)
        assertEquals(null, legacyCommand.ironYardAction)
        assertEquals(null, legacyCommand.ironYardValue)

        val legacy = RenderJson.decodeServerMessage(
            """{"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,""" +
                """"systemId":"iron-yard","worldPhase":"RESOLVING","ships":[],"bodies":[]}""",
        )
        assertIs<RenderSnapshot>(legacy)
        assertEquals(null, legacy.ironYardHud)
        assertFalse(RenderJson.encode(legacy).contains("ironYardHud"))
    }

    @Test
    fun `ui action command round trips as additive payload`() {
        val command = RenderCommand(
            commandId = "ui-1",
            kind = RenderCommandKind.UI_ACTION,
            uiActionId = "open-inventory",
            uiActionPayload = "slot:3",
        )
        val encoded = RenderJson.encode(command)
        assertTrue(encoded.contains("\"kind\":\"UI_ACTION\""))
        assertTrue(encoded.contains("\"uiActionId\":\"open-inventory\""))
        assertTrue(encoded.contains("\"uiActionPayload\":\"slot:3\""))
        assertEquals(command, RenderJson.decodeCommand(encoded))

        val legacy = RenderJson.decodeCommand(
            """{"schemaVersion":1,"commandId":"c","kind":"UI_ACTION","type":"COMMAND"}""",
        )
        assertEquals(null, legacy.uiActionId)
        assertEquals(null, legacy.uiActionPayload)
    }

    @Test
    fun `iron yard scene is an additive json-only snapshot payload`() {
        val scene = RenderIronYardScene(
            objects = listOf(
                RenderIronYardObject(
                    index = 42,
                    position = RenderVector3(12.5, 0.0, -3.25),
                    rotation = RenderVector3(0.0, 1.5, 0.0),
                    scale = RenderVector3(1.0, 1.0, 1.0),
                    visible = true,
                    color = "#ff5535",
                    emissive = 0.4,
                    alpha = 0.8,
                    blend = true,
                ),
                RenderIronYardObject(index = 7),
            ),
            meshes = listOf(
                RenderIronYardMesh(
                    id = 3,
                    objectIndex = 42,
                    positions = listOf(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0),
                    normals = listOf(0.0, 1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 1.0, 0.0),
                    indices = listOf(0, 1, 2),
                    visible = true,
                    color = "#20242a",
                    emissive = 0.0,
                    alpha = 1.0,
                    blend = false,
                ),
            ),
            marks = List(24) { it.toDouble() / 12.0 },
            marksChanged = true,
        )
        val snapshot = RenderSnapshot(
            sequence = 22,
            tick = 440,
            systemId = "iron-yard",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            ironYardScene = scene,
        )

        val encoded = RenderJson.encode(snapshot)
        assertTrue(encoded.contains("\"ironYardScene\""))
        assertTrue(encoded.contains("\"objectIndex\":42"))
        assertTrue(encoded.contains("\"marksChanged\":true"))
        val restored = RenderJson.decodeServerMessage(encoded)
        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        val restoredScene = restored.ironYardScene
        assertIs<RenderIronYardScene>(restoredScene)
        assertEquals(2, restoredScene.objects.size)
        assertEquals("#ff5535", restoredScene.objects.first().color)
        assertEquals(listOf(0, 1, 2), restoredScene.meshes.single().indices)
        assertEquals(24, restoredScene.marks.size)
        assertTrue(restoredScene.marksChanged)

        // Пустой канал не сериализуется и декодируется как null.
        val plain = RenderSnapshot(
            sequence = 23,
            tick = 0,
            systemId = "iron-yard",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
        )
        val plainEncoded = RenderJson.encode(plain)
        assertFalse(plainEncoded.contains("ironYardScene"), plainEncoded)
        assertEquals(null, plain.ironYardScene)

        // Снапшот без поля (старый wire) декодируется с null.
        val legacy = RenderJson.decodeServerMessage(
            """{"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,""" +
                """"systemId":"iron-yard","worldPhase":"RESOLVING","ships":[],"bodies":[]}""",
        )
        assertIs<RenderSnapshot>(legacy)
        assertEquals(null, legacy.ironYardScene)

        // Минимальный канал полагается на defaults и игнорирует неизвестные поля.
        val minimal = RenderJson.decodeServerMessage(
            """{"type":"SNAPSHOT","schemaVersion":1,"sequence":2,"tick":0,""" +
                """"systemId":"iron-yard","worldPhase":"RESOLVING","ships":[],"bodies":[],""" +
                """"ironYardScene":{"objects":[{"index":0,"futureField":42}],""" +
                """"meshes":[{"id":1}]}}""",
        )
        assertIs<RenderSnapshot>(minimal)
        val minimalScene = minimal.ironYardScene
        assertIs<RenderIronYardScene>(minimalScene)
        assertEquals(0, minimalScene.objects.single().index)
        assertEquals("", minimalScene.objects.single().color)
        assertEquals(RenderVector3(1.0, 1.0, 1.0), minimalScene.objects.single().scale)
        assertTrue(minimalScene.objects.single().visible)
        assertEquals(1.0, minimalScene.objects.single().alpha)
        assertFalse(minimalScene.objects.single().blend)
        assertEquals(0.0, minimalScene.objects.single().emissive)
        assertEquals(1, minimalScene.meshes.single().id)
        assertEquals(-1, minimalScene.meshes.single().objectIndex)
        assertTrue(minimalScene.meshes.single().positions.isEmpty())
        assertEquals(emptyList(), minimalScene.marks)
        assertFalse(minimalScene.marksChanged)
    }

    @Test
    fun `particle emitters are an additive snapshot payload`() {
        val emitters = listOf(
            RenderParticleEmitter(
                id = "engine",
                presetId = "thruster",
                seed = 9_007_199_254_740_991L,
                ageSeconds = 12.5,
                position = RenderVector3(16_000.5, 2.0, -80.25),
                rotation = RenderVector3(0.1, 0.2, 0.3),
                attachId = "ship-a",
                attachBone = "Nozzle",
                scale = 1.5,
                tint = RenderColor(1f, 0.5f, 0.25f, 0.75f),
            ),
            RenderParticleEmitter(
                id = "world",
                presetId = "smoke",
                seed = -7,
                ageSeconds = 0.25,
            ),
        )
        val snapshot = RenderSnapshot(
            sequence = 6,
            tick = 42,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            particleEmitters = emitters,
        )

        val encoded = RenderJson.encode(snapshot)
        assertTrue(encoded.contains("\"particleEmitters\""))
        assertTrue(encoded.contains("\"presetId\":\"thruster\""))
        assertTrue(encoded.contains("\"attachBone\":\"Nozzle\""))
        assertFalse(encoded.contains("\"attachId\":null"), encoded)
        assertFalse(encoded.contains("\"scale\":null"), encoded)
        val restored = RenderJson.decodeServerMessage(encoded)
        assertIs<RenderSnapshot>(restored)
        assertEquals(emitters, restored.particleEmitters)

        // Minimal emitters rely on defaults; unknown fields are ignored.
        val minimal = RenderJson.decodeServerMessage(
            """{"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,""" +
                """"systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],""" +
                """"particleEmitters":[{"id":"m","presetId":"sparks","futureField":42}]}""",
        )
        assertIs<RenderSnapshot>(minimal)
        val emitter = minimal.particleEmitters.single()
        assertEquals(0L, emitter.seed)
        assertEquals(0.0, emitter.ageSeconds)
        assertEquals(RenderVector3(), emitter.position)
        assertEquals(RenderVector3(), emitter.rotation)
        assertEquals(null, emitter.attachId)
        assertEquals(null, emitter.attachBone)
        assertEquals(null, emitter.scale)
        assertEquals(null, emitter.tint)

        // Old snapshots decode with an empty channel and omit it on encode.
        val legacy = RenderJson.decodeServerMessage(
            """{"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,""" +
                """"systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[]}""",
        )
        assertIs<RenderSnapshot>(legacy)
        assertTrue(legacy.particleEmitters.isEmpty())
        assertFalse(RenderJson.encode(legacy).contains("particleEmitters"))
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
        // Неизвестный тип сообщения — тоже отказ, а не тихий проскок.
        assertFailsWith<IllegalArgumentException> {
            RenderJson.decodeServerMessage("""{"type":"NOT_A_MESSAGE_TYPE"}""")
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

    @Test
    fun `interaction snapshot survives json round trip with Cyrillic rewards and hub ids`() {
        val snapshot = RenderSnapshot(
            sequence = 12,
            tick = 360,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            location = RenderLocation(
                kind = RenderLocationKind.FACILITY,
                systemId = "sol",
                planetId = "earth",
                facilityId = "spaceport",
                facilities = listOf(
                    RenderFacility("spaceport", "Космопорт", "SPACEPORT", "hub-dialogue", "hub-npc"),
                ),
            ),
            interaction = RenderInteraction(
                credits = 725,
                dialogue = RenderDialogue(
                    sessionId = "session-1",
                    dialogueId = "hub-dialogue",
                    npcId = "hub-npc",
                    title = "Разговор",
                    speaker = "Капитан",
                    body = "Привет, рейнджер!",
                    choices = listOf(RenderChoice("accept", "Принять заказ", enabled = false)),
                ),
                activities = listOf(
                    RenderActivitySummary(
                        activityId = "delivery",
                        title = "Доставка",
                        body = "Доставь груз",
                        objective = "Вернуться к заказчику",
                        status = RenderActivityStatus.READY_TO_TURN_IN,
                        readyToTurnIn = true,
                        canTurnIn = true,
                        currentStepId = "return",
                        progress = 1,
                        imageId = "delivery/return",
                        choices = listOf(RenderChoice("finish", "Завершить")),
                        reward = RenderReward(
                            credits = 100,
                            items = listOf(RenderItemReward("medkit", 2)),
                            reputation = mapOf("rangers" to 5),
                            unlocks = listOf("station"),
                            nextActivityIds = listOf("next"),
                        ),
                    ),
                ),
            ),
        )

        val restored = RenderJson.decodeServerMessage(RenderJson.encode(snapshot))

        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals("Капитан", restored.interaction?.dialogue?.speaker)
        assertEquals(listOf("medkit"), restored.interaction?.activities?.single()?.reward?.items?.map { it.itemId })
    }

    @Test
    fun `rich text survives json round trip and stays additive`() {
        val richBody = RenderRichText(
            segments = listOf(
                RenderTextSegment("Баланс: "),
                RenderTextSegment("150", token = "credits", bold = true),
                RenderTextSegment(" кр."),
            ),
        )
        val richObjective = RenderRichText(
            segments = listOf(RenderTextSegment("День "), RenderTextSegment("3", token = "day")),
        )
        val snapshot = RenderSnapshot(
            sequence = 15,
            tick = 480,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            interaction = RenderInteraction(
                credits = 150,
                dialogue = RenderDialogue(
                    sessionId = "session-1",
                    dialogueId = "hub-dialogue",
                    npcId = "hub-npc",
                    title = "Разговор",
                    speaker = "Капитан",
                    body = "Баланс: 150 кр.",
                    choices = listOf(
                        RenderChoice(
                            id = "pay",
                            text = "Заплатить 150",
                            richText = RenderRichText(
                                segments = listOf(
                                    RenderTextSegment("Заплатить "),
                                    RenderTextSegment("150", token = "credits", bold = true),
                                ),
                            ),
                        ),
                    ),
                    richBody = richBody,
                ),
                activities = listOf(
                    RenderActivitySummary(
                        activityId = "delivery",
                        title = "Доставка",
                        objective = "День 3",
                        status = RenderActivityStatus.ACTIVE,
                        richObjective = richObjective,
                    ),
                ),
            ),
        )

        val encoded = RenderJson.encode(snapshot)
        assertTrue(encoded.contains("\"richBody\""), encoded)
        assertTrue(encoded.contains("\"richObjective\""), encoded)
        assertTrue(encoded.contains("\"richText\""), encoded)
        assertFalse(encoded.contains("\"token\":null"), encoded)
        assertFalse(encoded.contains("\"bold\":false"), encoded)
        assertFalse(encoded.contains("richTitle"), encoded)
        assertFalse(encoded.contains("richSpeaker"), encoded)

        val restored = RenderJson.decodeServerMessage(encoded)
        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals(richBody, restored.interaction?.dialogue?.richBody)
        assertEquals(richObjective, restored.interaction?.activities?.single()?.richObjective)

        val plain = RenderDialogue(
            sessionId = "s",
            dialogueId = "d",
            npcId = "n",
            title = "T",
            speaker = "S",
            body = "B",
            choices = listOf(RenderChoice("c", "Plain")),
        )
        val plainJson = RenderJson.encode(plain)
        assertFalse(plainJson.contains("\"rich"), plainJson)
        assertFalse(plainJson.contains("\"bold\""), plainJson)
        assertFalse(plainJson.contains("\"token\""), plainJson)
    }

    @Test
    fun `player profile survives schema one json round trip`() {
        val player = RenderPlayer(
            playerId = "player-1",
            name = "Рейнджер",
            reputation = mapOf("rangers" to 25, "pirates" to -15),
        )
        val snapshot = RenderSnapshot(
            sequence = 14,
            tick = 420,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            interaction = RenderInteraction(credits = 500, player = player),
        )

        val restored = RenderJson.decodeServerMessage(RenderJson.encode(snapshot))

        assertIs<RenderSnapshot>(restored)
        assertEquals(player, restored.interaction?.player)
        assertEquals(RENDER_SCHEMA_VERSION, restored.schemaVersion)
    }

    @Test
    fun `interaction commands survive json round trip with session choice and target ids`() {
        val commands = listOf(
            RenderCommand(commandId = "start", kind = RenderCommandKind.START_HUB_DIALOGUE),
            RenderCommand(
                commandId = "choose-dialogue",
                kind = RenderCommandKind.CHOOSE_DIALOGUE,
                sessionId = "session-1",
                choiceId = "talk",
            ),
            RenderCommand(
                commandId = "close",
                kind = RenderCommandKind.CLOSE_DIALOGUE,
                sessionId = "session-1",
            ),
            RenderCommand(commandId = "accept", kind = RenderCommandKind.ACCEPT_ACTIVITY, targetId = "quest"),
            RenderCommand(
                commandId = "choose-activity",
                kind = RenderCommandKind.CHOOSE_ACTIVITY,
                targetId = "quest",
                choiceId = "done",
            ),
            RenderCommand(commandId = "turn-in", kind = RenderCommandKind.TURN_IN_ACTIVITY, targetId = "quest"),
        )

        val restored = commands.map { RenderJson.decodeCommand(RenderJson.encode(it)) }

        assertEquals(commands, restored)
        assertEquals("session-1", restored[1].sessionId)
        assertEquals("done", restored[4].choiceId)
    }

    @Test
    fun `old facility snapshot decodes with null interaction and hub ids`() {
        val json = """
            {"schemaVersion":1,"sequence":4,"tick":120,"systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],"location":{"kind":"FACILITY","systemId":"sol","planetId":"earth","facilityId":"spaceport","facilities":[{"id":"spaceport","name":"Spaceport","kind":"SPACEPORT"}],"landableTargetIds":[]},"type":"SNAPSHOT"}
        """.trimIndent()

        val restored = RenderJson.decodeServerMessage(json)

        assertIs<RenderSnapshot>(restored)
        assertEquals(null, restored.interaction)
        assertEquals(null, restored.location.facilities.single().hubDialogueId)
        assertEquals(null, restored.location.facilities.single().hubNpcId)
    }

    @Test
    fun `market command and projection survive schema one json round trip`() {
        val command = RenderCommand(
            commandId = "buy-1",
            kind = RenderCommandKind.BUY_MARKET_ITEM,
            targetId = "laser_mk1",
            quantity = 1,
        )
        val snapshot = RenderSnapshot(
            sequence = 13,
            tick = 390,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            interaction = RenderInteraction(
                credits = 500,
                market = RenderMarket(
                    offers = listOf(
                        RenderMarketOffer("laser_mk1", "MODULE", 100, ownedCount = 2, canBuy = true),
                    ),
                ),
            ),
        )

        val sell = RenderCommand(
            commandId = "sell-1",
            kind = RenderCommandKind.SELL_MARKET_ITEM,
            targetId = "item-instance-1",
            quantity = 1,
        )
        val snapshotWithStock = snapshot.copy(
            interaction = snapshot.interaction?.copy(
                market = RenderMarket(
                    offers = listOf(
                        RenderMarketOffer(
                            templateId = "laser_mk1",
                            kind = "MODULE",
                            price = 100,
                            ownedCount = 2,
                            canBuy = true,
                            stock = 3,
                            sellPrice = 50,
                            sellableInstanceIds = listOf("item-instance-1"),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(command, RenderJson.decodeCommand(RenderJson.encode(command)))
        assertEquals(sell, RenderJson.decodeCommand(RenderJson.encode(sell)))
        assertEquals(snapshot, RenderJson.decodeServerMessage(RenderJson.encode(snapshot)))
        assertEquals(snapshotWithStock, RenderJson.decodeServerMessage(RenderJson.encode(snapshotWithStock)))
        assertEquals(RENDER_SCHEMA_VERSION, command.schemaVersion)
    }

    @Test
    fun `old market offer decodes with additive schema one defaults`() {
        val oldOffer = RenderJson.decodeServerMessage(
            """{"schemaVersion":1,"sequence":1,"tick":0,"systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],"interaction":{"credits":0,"market":{"offers":[{"templateId":"laser_mk1","kind":"MODULE","price":100,"ownedCount":0,"canBuy":true}]}},"type":"SNAPSHOT"}""",
        ) as RenderSnapshot

        assertEquals(null, oldOffer.interaction?.market?.offers?.single()?.stock)
        assertEquals(0, oldOffer.interaction?.market?.offers?.single()?.sellPrice)
        assertEquals(emptyList(), oldOffer.interaction?.market?.offers?.single()?.sellableInstanceIds)
    }

    @Test
    fun `generic entities and chase camera survive schema one json round trip`() {
        val car = RenderEntity(
            id = "car-2",
            mesh = RenderMeshKind.BOX,
            position = RenderVector3(16_000.0015, 0.75, -80.0),
            rotation = RenderVector3(0.0, 0.5, 0.0),
            scale = RenderVector3(3.0, 1.2, 6.0),
            baseColor = RenderColor(0.8f, 0.1f, 0.05f, 1f),
            metallic = 0.55f,
            roughness = 0.28f,
            layer = "cars",
        )
        val prop = RenderEntity(
            id = "prop-1",
            mesh = RenderMeshKind.CAPSULE,
            position = RenderVector3(0.0, 8.0, 4.0),
            scale = RenderVector3(1.0, 2.0, 1.0),
            emissive = RenderColor(0.1f, 0.8f, 1.0f, 1f),
        )
        val camera = RenderCamera(
            mode = RenderCameraMode.CHASE,
            targetId = "car-2",
            distance = 12.0,
            height = 4.0,
            yawOffset = 0.1f,
            pitchOffset = -0.15f,
            fov = 1.0f,
        )
        val snapshot = RenderSnapshot(
            sequence = 21,
            tick = 500,
            systemId = "race",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            entities = listOf(car, prop),
            camera = camera,
        )

        val encoded = RenderJson.encode(snapshot)
        val restored = RenderJson.decodeServerMessage(encoded)

        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals(RENDER_SCHEMA_VERSION, restored.schemaVersion)
        assertEquals(RenderMeshKind.CAPSULE, restored.entities[1].mesh)
        assertEquals(RenderCameraMode.CHASE, restored.camera?.mode)
        assertEquals("car-2", restored.camera?.targetId)
        assertEquals(16_000.0015, restored.entities[0].position.x)
    }

    @Test
    fun `entities and camera are additive schema one fields`() {
        val snapshot = RenderSnapshot(
            sequence = 22,
            tick = 0,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
        )

        val encoded = RenderJson.encode(snapshot)
        assertEquals(false, encoded.contains("\"entities\""))
        assertEquals(false, encoded.contains("\"camera\""))

        // Старый снапшот без канала декодируется в пустой список и null.
        val legacy = RenderJson.decodeServerMessage(
            """
                {"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
                 "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[]}
            """.trimIndent(),
        )
        assertIs<RenderSnapshot>(legacy)
        assertEquals(emptyList(), legacy.entities)
        assertEquals(null, legacy.camera)
    }

    @Test
    fun `unknown entity fields are ignored by jackson`() {
        val json = """
            {"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
             "systemId":"race","worldPhase":"PLANNING","ships":[],"bodies":[],
             "entities":[{"id":"car","mesh":"SPHERE","position":{"x":1.0,"y":2.0,"z":3.0},
             "futureField":42}],"camera":{"mode":"CHASE","targetId":"car","futureLens":1.4}}
        """.trimIndent()

        val restored = RenderJson.decodeServerMessage(json)

        assertIs<RenderSnapshot>(restored)
        assertEquals("car", restored.entities.single().id)
        assertEquals(RenderMeshKind.SPHERE, restored.entities.single().mesh)
        assertEquals(RenderCameraMode.CHASE, restored.camera?.mode)
    }

    @Test
    fun `snapshot delta survives json round trip`() {
        val delta = RenderSnapshotDelta(
            sequence = 2,
            baseSequence = 1,
            tick = 20,
            ships = listOf(RenderShipDelta(id = "a", hullHp = 90, position = RenderPoint(1f, 2f))),
            addedShips = listOf(
                RenderShip(
                    id = "b",
                    player = false,
                    position = RenderPoint(0f, 0f),
                    heading = 0.0,
                    speed = 0.0,
                    hullHp = 50,
                    maxHullHp = 50,
                    shieldHp = 0,
                    maxShieldHp = 0,
                    modelId = "mk1",
                ),
            ),
            removedShipIds = listOf("c"),
            clearsCombat = true,
        )

        val decoded = RenderJson.decodeServerMessage(RenderJson.encode(delta))

        assertEquals(delta, assertIs<RenderSnapshotDelta>(decoded))
    }

    @Test
    fun `skinned entities round trip through the shared wire fixture`() {
        val fixture = javaClass.getResource("/skinned-snapshot-v1.json")!!.readText().trim()
        val decoded = RenderJson.decodeServerMessage(fixture)
        assertIs<RenderSnapshot>(decoded)
        assertEquals("race-demo", decoded.systemId)
        val entity = decoded.skinnedEntities.single()
        assertEquals("skinned-bar", entity.id)
        assertEquals(RenderSkinnedMeshKind.BAR, entity.mesh)
        assertEquals(32, entity.palette.size)
        assertEquals(0, entity.palette.size % 16)
        assertTrue(entity.palette.all { it.isFinite() })
        assertEquals(2, entity.palette.size / 16)
        assertEquals(0.25, entity.rotation.y)
        assertEquals(0.15f, entity.metallic)
        assertEquals(0.4f, entity.roughness)

        val restored = RenderJson.decodeServerMessage(RenderJson.encode(decoded))
        assertEquals(decoded, restored)
    }

    @Test
    fun `skinned bar and capsule entities survive schema one json round trip`() {
        val identity = List(16) { index -> if (index % 5 == 0) 1.0 else 0.0 }
        val bar = RenderSkinnedEntity(
            id = "bar-2",
            mesh = RenderSkinnedMeshKind.BAR,
            position = RenderVector3(1.0, 0.0, 2.0),
            rotation = RenderVector3(0.0, 0.3, 0.0),
            scale = RenderVector3(0.5, 1.5, 0.5),
            baseColor = RenderColor(0.2f, 0.9f, 0.4f, 1f),
            metallic = 0.1f,
            roughness = 0.4f,
            palette = identity + identity,
        )
        val capsule = RenderSkinnedEntity(
            id = "capsule-2",
            mesh = RenderSkinnedMeshKind.CAPSULE,
            position = RenderVector3(-1.0, 0.0, 2.0),
            rotation = RenderVector3(0.0, -0.2, 0.1),
            scale = RenderVector3(0.8, 1.2, 0.8),
            baseColor = RenderColor(0.1f, 0.4f, 0.95f, 1f),
            metallic = 0.35f,
            roughness = 0.25f,
            palette = identity + identity,
        )
        val snapshot = RenderSnapshot(
            sequence = 24,
            tick = 0,
            systemId = "race",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            skinnedEntities = listOf(bar, capsule),
        )

        val encoded = RenderJson.encode(snapshot)
        val restored = RenderJson.decodeServerMessage(encoded)

        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertTrue(encoded.contains("\"mesh\":\"CAPSULE\""))
        assertEquals(
            listOf(RenderSkinnedMeshKind.BAR, RenderSkinnedMeshKind.CAPSULE),
            restored.skinnedEntities.map { it.mesh },
        )
    }

    @Test
    fun `skinned entities are an additive schema one field`() {
        val plain = RenderSnapshot(
            sequence = 23,
            tick = 0,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
        )
        val encoded = RenderJson.encode(plain)
        assertTrue(!encoded.contains("\"skinnedEntities\""))

        // Old snapshots keep decoding to an empty channel.
        val legacy = RenderJson.decodeServerMessage(
            """
                {"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
                 "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[]}
            """.trimIndent(),
        )
        assertIs<RenderSnapshot>(legacy)
        assertEquals(emptyList(), legacy.skinnedEntities)

        // A minimal skinned entity relies on the documented defaults.
        val minimal = RenderJson.decodeServerMessage(
            """
                {"type":"SNAPSHOT","schemaVersion":1,"sequence":2,"tick":0,
                 "systemId":"race","worldPhase":"PLANNING","ships":[],"bodies":[],
                 "skinnedEntities":[{"id":"bar"}]}
            """.trimIndent(),
        )
        assertIs<RenderSnapshot>(minimal)
        assertEquals(RenderSkinnedMeshKind.BAR, minimal.skinnedEntities.single().mesh)
        assertEquals(RenderVector3(1.0, 1.0, 1.0), minimal.skinnedEntities.single().scale)
        assertEquals(0.5f, minimal.skinnedEntities.single().roughness)
        assertEquals(emptyList(), minimal.skinnedEntities.single().palette)
    }

    @Test
    fun `model instances survive schema one json round trip`() {
        val ship = RenderModelInstance(
            id = "ship-1",
            modelId = "frigate",
            position = RenderVector3(16_000.0015, 2.5, -80.0),
            rotation = RenderVector3(0.0, 0.5, 0.0),
            scale = RenderVector3(1.0, 1.0, 1.0),
            tint = RenderColor(0.8f, 0.4f, 0.2f, 1f),
            emissive = RenderColor(0.1f, 0.2f, 0.3f, 1f),
            layer = "ships",
        )
        val asteroid = RenderModelInstance(
            id = "asteroid-1",
            modelId = "rock",
            position = RenderVector3(-4.0, 0.0, 7.5),
            rotation = RenderVector3(0.1, -0.2, 0.3),
            scale = RenderVector3(2.0, 1.5, 2.0),
        )
        val snapshot = RenderSnapshot(
            sequence = 30,
            tick = 900,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            modelInstances = listOf(ship, asteroid),
        )

        val encoded = RenderJson.encode(snapshot)
        val restored = RenderJson.decodeServerMessage(encoded)

        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertTrue(encoded.contains("\"modelInstances\""))
        assertTrue(encoded.contains("\"modelId\":\"frigate\""))
        assertEquals(16_000.0015, restored.modelInstances[0].position.x)
        assertEquals(RenderColor(0.8f, 0.4f, 0.2f, 1f), restored.modelInstances[0].tint)
        assertEquals("ships", restored.modelInstances[0].layer)
        assertEquals(null, restored.modelInstances[1].tint)
        assertEquals(null, restored.modelInstances[1].emissive)
        assertEquals(RenderVector3(2.0, 1.5, 2.0), restored.modelInstances[1].scale)
    }

    @Test
    fun `model instance animation and bone attachments survive schema one json round trip`() {
        val torch = RenderBoneAttachment(
            bone = "hand_r",
            modelId = "torch",
            position = RenderVector3(0.1, 0.2, 0.3),
            rotation = RenderVector3(0.0, 0.5, 0.0),
            scale = RenderVector3(1.0, 1.0, 1.0),
            clip = "glow",
            clipTime = 0.5,
            nextClip = "flare",
            nextClipTime = 0.05,
            blendWeight = 0.25,
        )
        val animated = RenderModelInstance(
            id = "ship-a",
            modelId = "ship",
            position = RenderVector3(-3.0, 0.0, -10.0),
            rotation = RenderVector3(0.0, 0.35, 0.0),
            clip = "idle",
            clipTime = 0.25,
            nextClip = "wave",
            nextClipTime = 0.1,
            blendWeight = 0.4,
            attachments = listOf(torch),
        )
        val snapshot = RenderSnapshot(
            sequence = 91,
            tick = 12,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            modelInstances = listOf(animated),
        )

        val encoded = RenderJson.encode(snapshot)
        val restored = RenderJson.decodeServerMessage(encoded)

        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertTrue(encoded.contains("\"clip\":\"idle\""), encoded)
        assertTrue(encoded.contains("\"clipTime\":0.25"), encoded)
        assertTrue(encoded.contains("\"nextClip\":\"wave\""), encoded)
        assertTrue(encoded.contains("\"nextClipTime\":0.1"), encoded)
        assertTrue(encoded.contains("\"blendWeight\":0.4"), encoded)
        assertTrue(encoded.contains("\"attachments\":["), encoded)
        assertTrue(encoded.contains("\"bone\":\"hand_r\""), encoded)
        assertTrue(encoded.contains("\"modelId\":\"torch\""), encoded)
        val restoredTorch = restored.modelInstances.single().attachments.single()
        assertEquals(RenderVector3(0.1, 0.2, 0.3), restoredTorch.position)
        assertEquals("glow", restoredTorch.clip)
        assertEquals(0.5, restoredTorch.clipTime)
        assertEquals("flare", restoredTorch.nextClip)
        assertEquals(0.05, restoredTorch.nextClipTime)
        assertEquals(0.25, restoredTorch.blendWeight)
    }

    @Test
    fun `model instance animation fields and attachments are additive schema one fields`() {
        val plain = RenderModelInstance(
            id = "asteroid-1",
            modelId = "rock",
            position = RenderVector3(-4.0, 0.0, 7.5),
        )
        val encodedInstance = RenderJson.encode(plain)
        for (key in listOf(
            "clip",
            "clipTime",
            "nextClip",
            "nextClipTime",
            "blendWeight",
            "attachments",
        )) {
            assertFalse(encodedInstance.contains("\"$key\""), "$key leaked into $encodedInstance")
        }

        val legacy = RenderJson.decodeServerMessage(
            """
                {"type":"SNAPSHOT","schemaVersion":1,"sequence":2,"tick":0,
                 "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],
                 "modelInstances":[{"id":"m1","modelId":"ship",
                   "attachments":[{"bone":"root","modelId":"prop","futureField":42}]}]}
            """.trimIndent(),
        )
        assertIs<RenderSnapshot>(legacy)
        val instance = legacy.modelInstances.single()
        assertNull(instance.clip)
        assertNull(instance.clipTime)
        assertNull(instance.nextClip)
        assertNull(instance.nextClipTime)
        assertNull(instance.blendWeight)
        val attachment = instance.attachments.single()
        assertEquals("root", attachment.bone)
        assertEquals("prop", attachment.modelId)
        assertEquals(RenderVector3(), attachment.position)
        assertEquals(RenderVector3(), attachment.rotation)
        assertEquals(RenderVector3(1.0, 1.0, 1.0), attachment.scale)
        assertNull(attachment.clip)
        assertNull(attachment.clipTime)
        assertNull(attachment.nextClip)
        assertNull(attachment.nextClipTime)
        assertNull(attachment.blendWeight)

        // A default attachment omits all optional animation fields from JSON.
        val minimalAttachment = RenderJson.encode(
            RenderBoneAttachment(bone = "root", modelId = "prop"),
        )
        for (key in listOf("clip", "clipTime", "nextClip", "nextClipTime", "blendWeight")) {
            assertFalse(minimalAttachment.contains("\"$key\""), "$key leaked into $minimalAttachment")
        }
    }

    @Test
    fun `model instances are an additive schema one field`() {
        val plain = RenderSnapshot(
            sequence = 31,
            tick = 0,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
        )
        val encoded = RenderJson.encode(plain)
        assertTrue(!encoded.contains("\"modelInstances\""))

        val legacy = RenderJson.decodeServerMessage(
            """
                {"type":"SNAPSHOT","schemaVersion":1,"sequence":1,"tick":0,
                 "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[]}
            """.trimIndent(),
        )
        assertIs<RenderSnapshot>(legacy)
        assertEquals(emptyList(), legacy.modelInstances)

        val minimal = RenderJson.decodeServerMessage(
            """
                {"type":"SNAPSHOT","schemaVersion":1,"sequence":2,"tick":0,
                 "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],
                 "modelInstances":[{"id":"m1","modelId":"rock","futureField":42}]}
            """.trimIndent(),
        )
        assertIs<RenderSnapshot>(minimal)
        val instance = minimal.modelInstances.single()
        assertEquals("rock", instance.modelId)
        assertEquals(RenderVector3(), instance.position)
        assertEquals(RenderVector3(), instance.rotation)
        assertEquals(RenderVector3(1.0, 1.0, 1.0), instance.scale)
        assertEquals(null, instance.tint)
        assertEquals(null, instance.emissive)
        assertEquals(null, instance.layer)
    }

    @Test
    fun `camera projection is an additive schema one field`() {
        val plainCamera = RenderCamera(mode = RenderCameraMode.CHASE, targetId = "car")
        val plainEncoded = RenderJson.encode(plainCamera)
        assertFalse(plainEncoded.contains("projection"), plainEncoded)
        assertFalse(plainEncoded.contains("orthoHalfHeight"), plainEncoded)

        val legacySnapshot = RenderJson.decodeServerMessage(
            """
                {"type":"SNAPSHOT","schemaVersion":1,"sequence":3,"tick":0,
                 "systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],
                 "camera":{"mode":"CHASE","targetId":"car"}}
            """.trimIndent(),
        )
        assertIs<RenderSnapshot>(legacySnapshot)
        val legacyCamera = legacySnapshot.camera!!
        assertEquals(RenderCameraProjection.PERSPECTIVE, legacyCamera.projection)
        assertEquals(null, legacyCamera.orthoHalfHeight)

        val orthoSnapshot = RenderSnapshot(
            sequence = 4,
            tick = 1,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            camera = RenderCamera(
                mode = RenderCameraMode.CHASE,
                targetId = "car",
                projection = RenderCameraProjection.ORTHOGRAPHIC,
                orthoHalfHeight = 12.5f,
            ),
        )
        val orthoEncoded = RenderJson.encode(orthoSnapshot)
        assertTrue(orthoEncoded.contains("\"projection\":\"ORTHOGRAPHIC\""), orthoEncoded)
        assertTrue(orthoEncoded.contains("\"orthoHalfHeight\":12.5"), orthoEncoded)
        val restored = RenderJson.decodeServerMessage(orthoEncoded)
        assertIs<RenderSnapshot>(restored)
        assertEquals(orthoSnapshot, restored)
        assertEquals(RenderCameraProjection.ORTHOGRAPHIC, restored.camera!!.projection)
        assertEquals(12.5f, restored.camera!!.orthoHalfHeight)
    }

    @Test
    fun `iron yard sound cues stay additive and omit when empty`() {
        val base = RenderSnapshot(sequence = 5, tick = 5, systemId = "iron-yard", worldPhase = RenderWorldPhase.RESOLVING, ships = emptyList(), bodies = emptyList())
        val plainJson = RenderJson.encode(base.copy(ironYardHud = RenderIronYardHud(state = "playing")))
        assertFalse(plainJson.contains("\"sound\""))
        val hud = RenderIronYardHud(
            state = "playing",
            sound = listOf(RenderIronYardSound(kind = "hit", x = 12.0, y = 30.0, z = -44.0, strength = 0.8)),
        )
        val json = RenderJson.encode(base.copy(ironYardHud = hud))
        assertTrue(json.contains("\"sound\""))
        val decoded = RenderJson.decodeServerMessage(json) as RenderSnapshot
        assertEquals(hud, decoded.ironYardHud)
    }
}
