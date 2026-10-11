package org.oncraft.app.save.sections

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.*
import org.oncraft.entity.model.Coordinates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SaveSectionsTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())

    @Test
    fun `PlayerSaveSection serializes to JsonNode`() {
        val initial = PlayerState.Active(
            playerId = "p1",
            name = "Ranger",
            credits = 1000L,
            inventory = Inventory.EMPTY,
            reputation = emptyMap(),
            ship = null,
            version = 0L
        )
        val engine = PlayerEngine("p1", initial)
        val section = PlayerSaveSection(engine)

        val json = mapper.valueToTree<JsonNode>(section.serialize())

        assertEquals("p1", json.get("playerId").asText())
        assertEquals(1000L, json.get("credits").asLong())
        assertEquals("Ranger", json.get("name").asText())
    }

    @Test
    fun `PlayerSaveSection sectionId is player`() {
        val engine = PlayerEngine(
            "p1",
            PlayerState.Active("p1", "R", 0L, Inventory.EMPTY, emptyMap(), null, 0L)
        )
        assertEquals("player", PlayerSaveSection(engine).sectionId)
        assertEquals(1, PlayerSaveSection(engine).sectionVersion)
    }

    // ========== InstanceSaveSection Tests ==========

    @Test
    fun `InstanceSaveSection serializes empty registry`() {
        val registry = InstanceRegistry()
        val section = InstanceSaveSection(registry)

        val json = mapper.valueToTree<JsonNode>(section.serialize())

        assertEquals("instances", section.sectionId)
        assertEquals(1, section.sectionVersion)
        assertEquals(0, json.get("instances").size())
    }

    @Test
    fun `InstanceSaveSection serializes instances with relations`() {
        val registry = InstanceRegistry()
        val instance = PersistentInstance(
            instanceId = "npc_1",
            blueprintId = "scout_mk1",
            location = InstanceLocation.InSystem("system_alpha", Coordinates(100, 200)),
            state = InstanceState.ALIVE,
            factionId = "sindain",
            relations = mapOf(
                "player" to NpcRelation("player", reputation = 15, notes = listOf("helped in combat"))
            )
        )
        registry.add(instance)

        val section = InstanceSaveSection(registry)
        val json = mapper.valueToTree<JsonNode>(section.serialize())

        assertEquals(1, json.get("instances").size())
        val savedInstance = json.get("instances").get(0)
        assertEquals("npc_1", savedInstance.get("instanceId").asText())
        assertEquals("scout_mk1", savedInstance.get("blueprintId").asText())
        assertEquals("sindain", savedInstance.get("factionId").asText())
        assertEquals("InSystem", savedInstance.get("locationType").asText())
        assertEquals("system_alpha", savedInstance.get("locationSystemId").asText())
        assertEquals(100, savedInstance.get("locationCoordinatesX").asInt())
        assertEquals(200, savedInstance.get("locationCoordinatesY").asInt())
        assertEquals(1, savedInstance.get("relations").size())
        assertEquals(15, savedInstance.get("relations").get(0).get("reputation").asInt())
    }

    @Test
    fun `InstanceSaveSection round-trip preserves factionOpinions`() {
        val registry = InstanceRegistry()
        val instance = PersistentInstance(
            instanceId = "npc_1",
            blueprintId = "scout_mk1",
            location = InstanceLocation.InSystem("system_alpha", Coordinates(100, 200)),
            state = InstanceState.ALIVE,
            factionId = "sindain",
            relations = mapOf(
                "player" to NpcRelation("player", reputation = 25, notes = listOf("killed brother"))
            )
        )
        registry.add(instance)

        // Serialize
        val section = InstanceSaveSection(registry)
        val json = mapper.valueToTree<JsonNode>(section.serialize())

        // Deserialize
        val loadedData = mapper.treeToValue(json, InstanceSectionData::class.java)
        val loadedInstances = loadedData.instances.map { it.toInstance() }

        // Verify
        assertEquals(1, loadedInstances.size)
        val loaded = loadedInstances[0]
        assertEquals("npc_1", loaded.instanceId)
        assertEquals("sindain", loaded.factionId)
        assertEquals(25, loaded.relationFor("player").reputation)
        assertEquals(listOf("killed brother"), loaded.relationFor("player").notes)
    }

    @Test
    fun `InstanceSaveSection round-trip preserves location`() {
        val registry = InstanceRegistry()
        val instance = PersistentInstance(
            instanceId = "npc_2",
            blueprintId = "frigate_mk2",
            location = InstanceLocation.InTransit("system_alpha", "system_beta", 42L),
            state = InstanceState.ALIVE,
            factionId = "karak"
        )
        registry.add(instance)

        val section = InstanceSaveSection(registry)
        val json = mapper.valueToTree<JsonNode>(section.serialize())
        val loadedData = mapper.treeToValue(json, InstanceSectionData::class.java)
        val loadedInstances = loadedData.instances.map { it.toInstance() }

        val loaded = loadedInstances[0]
        assertEquals("InTransit", loaded.location::class.simpleName)
        val loc = loaded.location as InstanceLocation.InTransit
        assertEquals("system_alpha", loc.fromSystemId)
        assertEquals("system_beta", loc.toSystemId)
        assertEquals(42L, loc.arrivalTick)
    }

    @Test
    fun `InstanceSaveSection round-trip preserves relations`() {
        val registry = InstanceRegistry()
        val instance = PersistentInstance(
            instanceId = "npc_3",
            blueprintId = "ship_mk1",
            location = InstanceLocation.OnPlanet("planet_alpha"),
            state = InstanceState.ALIVE,
            relations = mapOf(
                "player1" to NpcRelation("player1", reputation = -30, notes = listOf("robbed me")),
                "player2" to NpcRelation("player2", reputation = 50, notes = listOf("saved my life"))
            )
        )
        registry.add(instance)

        val section = InstanceSaveSection(registry)
        val json = mapper.valueToTree<JsonNode>(section.serialize())
        val loadedData = mapper.treeToValue(json, InstanceSectionData::class.java)
        val loadedInstances = loadedData.instances.map { it.toInstance() }

        val loaded = loadedInstances[0]
        assertEquals(2, loaded.relations.size)
        assertEquals(-30, loaded.relationFor("player1").reputation)
        assertEquals(50, loaded.relationFor("player2").reputation)
        assertEquals(listOf("robbed me"), loaded.relationFor("player1").notes)
        assertEquals(listOf("saved my life"), loaded.relationFor("player2").notes)
    }

    @Test
    fun `InstanceRegistry load restores instances`() {
        val registry = InstanceRegistry()

        // Add initial instance
        val instance = PersistentInstance(
            instanceId = "npc_1",
            blueprintId = "scout_mk1",
            location = InstanceLocation.InSystem("system_alpha", Coordinates(100, 200)),
            state = InstanceState.ALIVE,
            factionId = "sindain",
            relations = mapOf(
                "player" to NpcRelation("player", reputation = 42)
            )
        )
        registry.add(instance)
        assertEquals(1, registry.size())

        // Simulate load from save
        val savedDto = instance.toSaveDto()
        val loadedInstances = listOf(savedDto.toInstance())
        registry.load(loadedInstances)

        assertEquals(1, registry.size())
        val loaded = registry.byId("npc_1")
        assertNotNull(loaded)
        assertEquals(42, loaded.relationFor("player").reputation)
    }

    @Test
    fun `InstanceRegistry load replaces all instances`() {
        val registry = InstanceRegistry()

        // Add initial instances
        registry.add(PersistentInstance(
            instanceId = "old_npc",
            blueprintId = "old_ship",
            location = InstanceLocation.InSystem("sys1", Coordinates(0, 0))
        ))

        // Load new instances (simulating save/load cycle)
        val newInstance = PersistentInstance(
            instanceId = "new_npc",
            blueprintId = "new_ship",
            location = InstanceLocation.InSystem("sys2", Coordinates(10, 20)),
            factionId = "karak"
        )
        registry.load(listOf(newInstance))

        assertEquals(1, registry.size())
        assertEquals(null, registry.byId("old_npc"))
        assertEquals("new_npc", registry.byId("new_npc")?.instanceId)
        assertEquals("karak", registry.byId("new_npc")?.factionId)
    }

    @Test
    fun `PersistentInstanceDto toInstance handles all location types`() {
        // InSystem
        val inSystemDto = PersistentInstanceDto(
            instanceId = "test", blueprintId = "ship",
            locationType = "InSystem", locationSystemId = "sys1",
            locationCoordinatesX = 10, locationCoordinatesY = 20
        )
        val inSystem = inSystemDto.toInstance()
        assert(inSystem.location is InstanceLocation.InSystem)

        // OnPlanet
        val onPlanetDto = PersistentInstanceDto(
            instanceId = "test", blueprintId = "ship",
            locationType = "OnPlanet", locationPlanetId = "planet1"
        )
        val onPlanet = onPlanetDto.toInstance()
        assert(onPlanet.location is InstanceLocation.OnPlanet)

        // InTransit
        val inTransitDto = PersistentInstanceDto(
            instanceId = "test", blueprintId = "ship",
            locationType = "InTransit", locationFromSystemId = "sys1",
            locationToSystemId = "sys2", locationArrivalTick = 100L
        )
        val inTransit = inTransitDto.toInstance()
        assert(inTransit.location is InstanceLocation.InTransit)

        // Destroyed
        val destroyedDto = PersistentInstanceDto(
            instanceId = "test", blueprintId = "ship",
            locationType = "Destroyed"
        )
        val destroyed = destroyedDto.toInstance()
        assert(destroyed.location is InstanceLocation.Destroyed)

        // Unknown
        val unknownDto = PersistentInstanceDto(
            instanceId = "test", blueprintId = "ship",
            locationType = "Unknown"
        )
        val unknown = unknownDto.toInstance()
        assert(unknown.location is InstanceLocation.Unknown)
    }

    @Test
    fun `InstanceSaveSection serializes dead instance`() {
        val registry = InstanceRegistry()
        val instance = PersistentInstance(
            instanceId = "dead_npc",
            blueprintId = "scout_mk1",
            location = InstanceLocation.Destroyed,
            state = InstanceState.DEAD,
            factionId = "sindain"
        )
        registry.add(instance)

        val section = InstanceSaveSection(registry)
        val json = mapper.valueToTree<JsonNode>(section.serialize())

        val savedInstance = json.get("instances").get(0)
        assertEquals("dead_npc", savedInstance.get("instanceId").asText())
        assertEquals("DEAD", savedInstance.get("state").asText())
        assertEquals("Destroyed", savedInstance.get("locationType").asText())
    }
}
