package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.app.combat.ModuleWeaponResolver
import org.oncraft.app.system.SystemSession
import org.oncraft.blueprint.model.DamageType
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderCamera
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderColor
import org.oncraft.render.api.RenderEntity
import org.oncraft.render.api.RenderFacility
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderInteraction
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderMeshKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderVector3
import org.oncraft.render.api.RenderWeapon
import org.oncraft.render.api.RenderWeaponTarget
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Moon
import org.oncraft.space.model.Orbit
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SnapshotMapperTest {
    @Test
    fun `maps live session into stable immutable snapshot`() {
        // Arrange
        fun ship(id: String, x: Int, fractionX: Double, slots: List<Slot> = emptyList()) = ShipInSpace(
            shipId = id,
            ship = ShipInstance(id = id, templateId = "scout", name = id, slots = slots),
            coordinates = Coordinates(x, 100),
            fractionalAccum = Velocity(fractionX, 0.25),
            velocity = Velocity(1.0, 0.0),
        )
        val player = ship(
            "player", 10, 0.5,
            listOf(
                Slot(SlotType.WEAPON, 0, moduleId = "laser_mk1", enabled = false, energyAllocation = 80),
                Slot(SlotType.ENGINE, 1, moduleInstanceId = "engine-instance", energyAllocation = 120),
                Slot(SlotType.CARGO, 2),
            ),
        )
        val npc = ship("npc", 50, 0.0)
        val planet = Planet(
            id = "earth",
            coordinates = Coordinates(300, 400),
            radius = 50,
            moons = listOf(Moon(id = "moon", radius = 10)),
        )
        val map = StarSystem(
            id = "sol",
            planets = listOf(planet),
            stations = listOf(StationLocation("station", Coordinates(200, 250), 20)),
        )
        val session = SystemSession(
            map = map,
            playerShipId = player.shipId,
            initialState = SystemState("sol", linkedMapOf(npc.shipId to npc, player.shipId to player)),
            time = GameTime(tick = 42),
        )
        val mapper = SnapshotMapper()

        // Act
        val first = mapper.map(session)
        val second = mapper.map(session)

        // Assert
        assertEquals(1, first.sequence)
        assertEquals(2, second.sequence)
        assertEquals(42, first.tick)
        assertEquals("sol", first.systemId)
        assertEquals(listOf("npc", "player"), first.ships.map { it.id })
        val mappedPlayer = first.ships.last()
        assertTrue(mappedPlayer.player)
        assertFalse(first.ships.first().player)
        assertEquals(10.5f, mappedPlayer.position.x)
        assertEquals(100.25f, mappedPlayer.position.y)
        assertEquals(listOf("laser_mk1", "engine-instance"), mappedPlayer.modules.map { it.moduleId })
        assertEquals(listOf(0, 1), mappedPlayer.modules.map { it.slotIndex })
        assertEquals(listOf("earth", "moon", "station"), first.bodies.map { it.id })
        assertEquals(
            listOf(RenderBodyKind.PLANET, RenderBodyKind.MOON, RenderBodyKind.STATION),
            first.bodies.map { it.kind },
        )
        assertEquals(300f, first.bodies[0].position.x)
        assertEquals(300f, first.bodies[1].position.x)
    }

    @Test
    fun `attaches generic entities and camera without changing the space path`() {
        val player = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout"),
            coordinates = Coordinates(10, 20),
        )
        val session = SystemSession(
            map = StarSystem(id = "race"),
            playerShipId = player.shipId,
            initialState = SystemState("race", mapOf(player.shipId to player)),
        )
        val car = RenderEntity(
            id = "car-b",
            mesh = RenderMeshKind.BOX,
            position = RenderVector3(16_000.0, 0.75, -80.0),
            baseColor = RenderColor(0.8f, 0.1f, 0.05f, 1f),
            metallic = 0.5f,
            roughness = 0.3f,
            layer = "cars",
        )
        val cone = RenderEntity(
            id = "car-a",
            mesh = RenderMeshKind.CAPSULE,
            position = RenderVector3(1.0, 2.0, 3.0),
            emissive = RenderColor(0.1f, 0.8f, 1f, 1f),
        )
        val camera = RenderCamera(
            mode = RenderCameraMode.CHASE,
            targetId = "car-b",
            distance = 12.0,
            height = 4.0,
        )
        val mapper = SnapshotMapper()

        val withChannel = mapper.map(session, entities = listOf(car, cone), camera = camera)
        val plain = mapper.map(session)

        assertEquals(listOf("car-a", "car-b"), withChannel.entities.map { it.id })
        assertEquals(camera, withChannel.camera)
        assertEquals("race", withChannel.systemId)
        assertEquals(listOf("player"), withChannel.ships.map { it.id })

        assertEquals(emptyList(), plain.entities)
        assertEquals(null, plain.camera)
        val encoded = RenderJson.encode(plain)
        assertFalse(encoded.contains("\"entities\""))
        assertFalse(encoded.contains("\"camera\""))
    }

    @Test
    fun `maps jump points with deterministic order and exact destinations`() {
        val player = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout"),
            coordinates = Coordinates(10, 20),
        )
        val session = SystemSession(
            map = StarSystem(
                id = "sol",
                jumpPoints = listOf(
                    org.oncraft.space.model.JumpPoint("jp_sirius", "sirius", Coordinates(800, 200), 25),
                    org.oncraft.space.model.JumpPoint("jp_ac", "alpha_centauri", Coordinates(900, 100), 20),
                ),
            ),
            playerShipId = player.shipId,
            initialState = SystemState("sol", mapOf(player.shipId to player)),
        )

        val snapshot = SnapshotMapper().map(session)

        assertEquals(
            listOf(
                org.oncraft.render.api.RenderJumpPoint(
                    "jp_ac", "alpha_centauri", RenderPoint(900f, 100f), 20f,
                ),
                org.oncraft.render.api.RenderJumpPoint(
                    "jp_sirius", "sirius", RenderPoint(800f, 200f), 25f,
                ),
            ),
            snapshot.jumpPoints,
        )
    }

    @Test
    fun `maps authoritative autopilot target for player ship`() {
        val player = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout"),
            coordinates = Coordinates(10, 20),
            targetCoordinates = Coordinates(120, 240),
        )
        val session = SystemSession(
            map = StarSystem(id = "sol"),
            playerShipId = player.shipId,
            initialState = SystemState("sol", mapOf(player.shipId to player)),
        )

        val snapshot = SnapshotMapper().map(session)

        assertEquals(RenderPoint(120f, 240f), snapshot.ships.single().autopilotTarget)
    }

    @Test
    fun `maps broken only from zero instance durability`() {
        val player = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(
                id = "player",
                templateId = "scout",
                slots = listOf(
                    Slot(
                        SlotType.SHIELD,
                        0,
                        moduleId = "shield_mk1",
                        moduleInstanceId = "broken-shield",
                        enabled = false,
                    ),
                    Slot(
                        SlotType.ENGINE,
                        1,
                        moduleId = "engine_mk1",
                        moduleInstanceId = "healthy-engine",
                    ),
                    Slot(SlotType.WEAPON, 2, moduleId = "laser_mk1", enabled = false),
                ),
            ),
            coordinates = Coordinates(0, 0),
        )
        val session = SystemSession(
            map = StarSystem(id = "sol"),
            playerShipId = player.shipId,
            initialState = SystemState("sol", mapOf(player.shipId to player)),
        )
        var snapshotReads = 0
        val mapper = SnapshotMapper(
            moduleDurabilitySnapshot = {
                snapshotReads += 1
                { instanceId -> if (instanceId == "broken-shield") 0 else 25 }
            },
        )

        val modules = mapper.map(session).ships.single().modules
        mapper.map(session)

        assertEquals(2, snapshotReads)
        assertEquals(listOf(true, false, false), modules.map { it.broken })
        assertEquals(listOf(false, true, false), modules.map { it.enabled })
    }

    @Test
    fun `maps resolved player weapons and complete combat timeline without advancing it`() {
        // Arrange
        val resolver = ModuleWeaponResolver(
            ModuleRegistry().apply {
                register(weapon("laser_mk1", 12, 250, 10, DamageType.ENERGY))
                register(weapon("missile_mk2", 30, 400, 20, DamageType.EXPLOSIVE))
            },
        )
        val session = combatSession()
        session.weaponResolver = resolver
        assertTrue(session.startCombat("npc-b") is Result.Success)
        assertTrue(session.combatSetTarget("npc-a") is Result.Success)
        assertTrue(session.combatSetWeaponTarget(7, "npc-b") is Result.Success)
        assertTrue(session.combatSetWeaponTarget(2, "npc-a") is Result.Success)
        assertTrue(session.startTurn() is Result.Success)
        assertTrue(session.tick(1) is Result.Success)
        val domainCombat = assertNotNull(session.combatState)
        assertEquals(2, domainCombat.lastShots.size)
        val mapper = SnapshotMapper(resolver)

        // Act
        val first = mapper.map(session)
        val second = mapper.map(session)

        // Assert
        assertEquals(1, first.sequence)
        assertEquals(2, second.sequence)
        val ships = first.ships.associateBy { it.id }
        val player = ships.getValue("player")
        assertEquals(
            listOf(
                RenderWeapon(2, "laser_mk1", 12, 250, 10, "ENERGY"),
                RenderWeapon(7, "missile_mk2", 30, 400, 20, "EXPLOSIVE"),
            ),
            player.weapons,
        )
        assertEquals(35, player.shieldReductionPercent)
        assertEquals(20, ships.getValue("npc-a").shieldReductionPercent)
        assertTrue(ships.getValue("npc-a").weapons.isEmpty())
        assertTrue(ships.getValue("npc-b").weapons.isEmpty())

        val combat = assertNotNull(first.combat)
        assertEquals(domainCombat.turnNumber, combat.turnNumber)
        assertEquals(0, combat.turnNumber)
        assertEquals(domainCombat.resolutionTicksTotal, combat.resolutionTicksTotal)
        assertEquals(90, combat.resolutionTicksTotal)
        assertEquals(domainCombat.tickRemaining, combat.tickRemaining)
        assertEquals(89, combat.tickRemaining)
        assertEquals("npc-a", combat.sharedTargetId)
        assertEquals(
            listOf(
                RenderWeaponTarget(7, "npc-b"),
                RenderWeaponTarget(2, "npc-a"),
            ),
            combat.weaponTargets,
        )
        assertEquals(
            listOf(
                RenderShot(
                    shooterId = "player",
                    targetId = "npc-b",
                    from = RenderPoint(10f, 20f),
                    to = RenderPoint(50f, 60f),
                    damage = 30,
                    moduleId = "missile_mk2",
                    slotIndex = 7,
                    damageType = "EXPLOSIVE",
                    volleyIndex = 0,
                    delayTicks = 0,
                ),
                RenderShot(
                    shooterId = "player",
                    targetId = "npc-a",
                    from = RenderPoint(10f, 20f),
                    to = RenderPoint(30f, 40f),
                    damage = 12,
                    moduleId = "laser_mk1",
                    slotIndex = 2,
                    damageType = "ENERGY",
                    volleyIndex = 1,
                    delayTicks = 45,
                ),
            ),
            combat.lastShots,
        )
        assertEquals(first.combat, second.combat)
        assertEquals(domainCombat, session.combatState)
    }

    @Test
    fun `recomputes space landable targets and pending landing on every snapshot`() {
        // Arrange
        val player = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout"),
            coordinates = Coordinates(100, 100),
        )
        val session = SystemSession(
            map = StarSystem(
                id = "sol",
                planets = listOf(
                    Planet(
                        id = "earth",
                        coordinates = Coordinates(0, 0),
                        moons = listOf(Moon(id = "moon")),
                    ),
                ),
            ),
            playerShipId = player.shipId,
            initialState = SystemState("sol", mapOf(player.shipId to player)),
        )
        val mapper = SnapshotMapper()
        val location = RenderLocation(
            systemId = "sol",
            landableTargetIds = listOf("stale"),
            pendingLanding = RenderLanding("stale", 1),
        )
        val pending = RenderLanding("earth", 42)

        // Act
        val first = mapper.map(session, location, pending)
        session.teleportPlayerTo("earth")
        val second = mapper.map(session, location, pending)

        // Assert
        assertEquals(emptyList(), first.location.landableTargetIds)
        assertEquals(listOf("earth", "moon"), second.location.landableTargetIds)
        assertEquals(pending, first.location.pendingLanding)
        assertEquals(pending, second.location.pendingLanding)
    }

    @Test
    fun `non space location clears landable targets and preserves facilities`() {
        // Arrange
        val session = combatSession()
        val location = RenderLocation(
            kind = RenderLocationKind.FACILITY,
            systemId = "sol",
            planetId = "earth",
            facilityId = "spaceport",
            facilities = listOf(RenderFacility("spaceport", "Spaceport", "SPACEPORT")),
            landableTargetIds = listOf("earth"),
        )

        // Act
        val snapshot = SnapshotMapper().map(session, location)

        // Assert
        assertEquals(RenderLocationKind.FACILITY, snapshot.location.kind)
        assertEquals(location.facilities, snapshot.location.facilities)
        assertEquals(emptyList(), snapshot.location.landableTargetIds)
        assertEquals(null, snapshot.location.pendingLanding)
    }

    @Test
    fun `maps supplied interaction projection without deriving domain state`() {
        val interaction = RenderInteraction(credits = 640)

        val snapshot = SnapshotMapper().map(combatSession(), interaction = interaction)

        assertEquals(interaction, snapshot.interaction)
        assertEquals(null, SnapshotMapper().map(combatSession()).interaction)
    }

    @Test
    fun `planet visual profile overrides type for the renderer`() {
        // Юпитер и Сатурн — оба GAS_GIANT, но профили разные; без профиля
        // рендерер получает тип в нижнем регистре, как раньше.
        val jupiter = Planet(
            id = "jupiter",
            type = org.oncraft.space.model.PlanetType.GAS_GIANT,
            modelId = "jupiter",
            radius = 110,
        )
        val plain = Planet(
            id = "mars",
            type = org.oncraft.space.model.PlanetType.DESERT,
            radius = 34,
        )
        val session = SystemSession(
            map = StarSystem(id = "sol", planets = listOf(jupiter, plain)),
            playerShipId = "player",
            initialState = SystemState("sol", linkedMapOf()),
        )

        val bodies = SnapshotMapper().map(session).bodies

        assertEquals("jupiter", bodies.single { it.id == "jupiter" }.modelId)
        assertEquals("desert", bodies.single { it.id == "mars" }.modelId)
    }

    @Test
    fun `snapshot carries the central star and orbit circles`() {
        val earth = Planet(
            id = "earth",
            radius = 50,
            orbit = Orbit(centerX = 500.0, centerY = 500.0, radius = 200.0, periodTicks = 1000),
            moons = listOf(
                Moon(
                    id = "luna",
                    radius = 8,
                    orbit = Orbit(radius = 40.0, periodTicks = 100),
                ),
            ),
        )
        val session = SystemSession(
            map = StarSystem(
                id = "sol",
                starClass = "K",
                width = 1000,
                height = 1000,
                planets = listOf(earth),
            ),
            playerShipId = "player",
            initialState = SystemState("sol", linkedMapOf()),
        )

        val snapshot = SnapshotMapper().map(session)

        val star = assertNotNull(snapshot.star)
        assertEquals("K", star.starClass)
        assertEquals(RenderPoint(500f, 500f), star.position)
        assertEquals(12f, star.radius)

        val earthBody = snapshot.bodies.single { it.id == "earth" }
        assertEquals(200f, earthBody.orbitRadius)
        assertEquals(RenderPoint(500f, 500f), earthBody.orbitCenter)
        assertNull(earthBody.orbitParentId)
        val lunaBody = snapshot.bodies.single { it.id == "luna" }
        assertEquals(40f, lunaBody.orbitRadius)
        assertEquals("earth", lunaBody.orbitParentId)
        // Обычная луна: круг вокруг текущей позиции планеты.
        assertEquals(RenderPoint(700f, 500f), lunaBody.orbitCenter)
    }

    @Test
    fun `star radius comes from content when set`() {
        val session = SystemSession(
            map = StarSystem(id = "sol", width = 1000, height = 1000, starRadius = 40.0),
            playerShipId = "player",
            initialState = SystemState("sol", linkedMapOf()),
        )

        val star = assertNotNull(SnapshotMapper().map(session).star)

        assertEquals(40f, star.radius)
    }

    @Test
    fun `binary pair draws Charon's circle around a barycenter outside Pluto`() {
        val charon = Moon(
            id = "charon",
            radius = 6,
            orbit = Orbit(radius = 100.0, periodTicks = 100, phase0 = 0.0),
            barycenterFraction = 0.2,
        )
        val pluto = Planet(
            id = "pluto",
            radius = 12,
            orbit = Orbit(
                centerX = 500.0,
                centerY = 500.0,
                radius = 200.0,
                periodTicks = 1000,
                phase0 = 0.0,
            ),
            moons = listOf(charon),
        )
        val session = SystemSession(
            map = StarSystem(id = "sol", width = 1000, height = 1000, planets = listOf(pluto)),
            playerShipId = "player",
            initialState = SystemState("sol", linkedMapOf()),
        )

        val bodies = SnapshotMapper().map(session).bodies
        val plutoBody = bodies.single { it.id == "pluto" }
        val charonBody = bodies.single { it.id == "charon" }

        // tick 0: барицентр в (700, 500); Плутон качается на 20 единиц
        // назад, Харон стоит на 80 единиц впереди него. Круг гелиоцентрической
        // орбиты Плутона по-прежнему вокруг центра (500, 500).
        assertEquals(RenderPoint(500f, 500f), plutoBody.orbitCenter)
        assertEquals(680f, plutoBody.position.x)
        assertEquals(RenderPoint(700f, 500f), charonBody.orbitCenter)
        assertEquals(80f, charonBody.orbitRadius)
        assertEquals(780f, charonBody.position.x)
        assertTrue(
            700f - plutoBody.position.x > pluto.radius,
            "центр масс должен лежать вне Плутона",
        )
    }

    private fun combatSession(): SystemSession {
        val weaponSlots = listOf(Slot(SlotType.WEAPON, 0, moduleId = "laser_mk1"))
        val player = combatShip(
            id = "player",
            x = 10,
            y = 20,
            stats = mapOf("shieldReduction" to 35),
            slots = listOf(
                Slot(SlotType.WEAPON, 2, moduleId = "laser_mk1"),
                Slot(SlotType.WEAPON, 7, moduleId = "missile_mk2"),
            ),
        )
        val npcA = combatShip("npc-a", 30, 40, mapOf("shieldReduction" to 20), weaponSlots)
        val npcB = combatShip("npc-b", 50, 60, emptyMap(), weaponSlots)
        return SystemSession(
            map = StarSystem(id = "sol"),
            playerShipId = player.shipId,
            initialState = SystemState(
                "sol",
                linkedMapOf(npcA.shipId to npcA, npcB.shipId to npcB, player.shipId to player),
            ),
        )
    }

    private fun combatShip(
        id: String,
        x: Int,
        y: Int,
        stats: Map<String, Int>,
        slots: List<Slot>,
    ) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "scout", name = id, stats = stats, slots = slots),
        coordinates = Coordinates(x, y),
    )

    private fun weapon(
        moduleId: String,
        damage: Int,
        range: Int,
        initiative: Int,
        damageType: DamageType,
    ) = ModuleBlueprint(
        id = moduleId,
        name = moduleId,
        type = SlotType.WEAPON,
        hp = 5,
        energyCost = 1,
        mass = 5,
        basePrice = 100,
        weaponSpec = WeaponSpec(
            damage = damage,
            range = range,
            initiative = initiative,
            damageType = damageType,
        ),
    )
}
