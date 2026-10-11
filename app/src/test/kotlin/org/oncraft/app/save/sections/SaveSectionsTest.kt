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
import org.oncraft.save.model.GameSave
import java.time.Instant
import com.fasterxml.jackson.databind.node.ObjectNode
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
        assertEquals(0, json.size())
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

        assertEquals(1, json.size())
        val savedInstance = json.get(0)
        assertEquals("npc_1", savedInstance.get("instanceId").asText())
        assertEquals("scout_mk1", savedInstance.get("blueprintId").asText())
        assertEquals("sindain", savedInstance.get("factionId").asText())
        // InstanceLocation serialized with @JsonTypeInfo — type field is "InSystem"
        assertEquals("InSystem", savedInstance.get("location").get("type").asText())
        assertEquals("system_alpha", savedInstance.get("location").get("systemId").asText())
        assertEquals(100, savedInstance.get("location").get("coordinates").get("x").asInt())
        assertEquals(200, savedInstance.get("location").get("coordinates").get("y").asInt())
        // relations is a Map<String, NpcRelation> — serialized as object with playerId keys
        val relationsNode = savedInstance.get("relations")
        assertEquals(1, relationsNode.size())
        val playerRel = relationsNode.get("player")
        assertNotNull(playerRel)
        assertEquals(15, playerRel.get("reputation").asInt())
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

        // Deserialize directly to PersistentInstance (Jackson handles JsonNode + sealed interface)
        val loadedInstances = mapper.treeToValue(
            json,
            Array<PersistentInstance>::class.java
        ).toList()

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
        val loadedInstances = mapper.treeToValue(
            json,
            Array<PersistentInstance>::class.java
        ).toList()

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
        val loadedInstances = mapper.treeToValue(
            json,
            Array<PersistentInstance>::class.java
        ).toList()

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

        val savedInstance = json.get(0)
        assertEquals("dead_npc", savedInstance.get("instanceId").asText())
        assertEquals("DEAD", savedInstance.get("state").asText())
        // Destroyed is a data object — serialized as {} with type
        assertEquals("Destroyed", savedInstance.get("location").get("type").asText())
    }

    // ========== Integration Test: Full Save → Load Flow ==========

    @Test
    fun `Integration-NPC with factionOpinions survives full save-load cycle`() {
        // 1. Create InstanceRegistry with NPC that has factionOpinions
        val registry = InstanceRegistry()
        val npc = PersistentInstance(
            instanceId = "pirate_npc",
            blueprintId = "frigate_mk1",
            location = InstanceLocation.InSystem("pirate_harbor", Coordinates(500, 300)),
            state = InstanceState.ALIVE,
            factionId = "pirates",
            relations = mapOf(
                "player" to NpcRelation("player", reputation = -50, notes = listOf("attacked me"))
            )
        )
        registry.add(npc)

        // Verify initial state
        assertEquals(1, registry.size())
        assertEquals(-50, registry.byId("pirate_npc")?.relationFor("player")?.reputation)

        // 2. Serialize via InstanceSaveSection (simulates save)
        val section = InstanceSaveSection(registry)
        val sectionJson = mapper.valueToTree<JsonNode>(section.serialize())

        // Verify serialized data
        assertEquals(1, sectionJson.size())
        val serializedInstance = sectionJson.get(0)
        assertEquals("pirate_npc", serializedInstance.get("instanceId").asText())
        // relations is a Map<String, NpcRelation> — access by playerId key
        val relNode = serializedInstance.get("relations").get("player")
        assertNotNull(relNode)
        assertEquals(-50, relNode.get("reputation").asInt())

        // 3. Deserialize via GameSave (simulates load from file)
        val gameSaveJson: ObjectNode = mapper.createObjectNode()
        gameSaveJson.put("formatVersion", 1)
        gameSaveJson.put("savedAt", Instant.now().toString())
        gameSaveJson.put("playerName", "Ranger")
        val sectionsNode: ObjectNode = mapper.createObjectNode()
        sectionsNode.set<JsonNode>("instances", sectionJson)
        gameSaveJson.set<JsonNode>("sections", sectionsNode)

        val gameSave = mapper.treeToValue(gameSaveJson, GameSave::class.java)

        // 4. Extract instances section and restore registry (simulates QuestCli.handleLoad)
        val instancesNode = gameSave.sections["instances"]
        val loadedInstances = if (instancesNode != null && !instancesNode.isNull) {
            mapper.treeToValue(instancesNode, Array<PersistentInstance>::class.java).toList()
        } else {
            emptyList()
        }

        // 5. Load into new registry (simulates instanceRegistry.load())
        val restoredRegistry = InstanceRegistry().apply {
            if (loadedInstances.isNotEmpty()) load(loadedInstances)
        }

        // 6. Verify factionOpinions survived the cycle
        assertEquals(1, restoredRegistry.size())
        val restoredNpc = restoredRegistry.byId("pirate_npc")
        assertNotNull(restoredNpc)
        assertEquals("pirate_npc", restoredNpc.instanceId)
        assertEquals("frigate_mk1", restoredNpc.blueprintId)
        assertEquals("pirates", restoredNpc.factionId)
        assertEquals(-50, restoredNpc.relationFor("player").reputation)
        assertEquals(listOf("attacked me"), restoredNpc.relationFor("player").notes)
        assertEquals(InstanceLocation.InSystem("pirate_harbor", Coordinates(500, 300)), restoredNpc.location)
        assertEquals(InstanceState.ALIVE, restoredNpc.state)
    }

    @Test
    fun `Integration-Multiple NPCs with different relations survive save-load`() {
        // 1. Create registry with multiple NPCs
        val registry = InstanceRegistry()
        registry.add(PersistentInstance(
            instanceId = "friendly_npc",
            blueprintId = "scout_mk1",
            location = InstanceLocation.OnPlanet("planet_alpha"),
            state = InstanceState.ALIVE,
            factionId = "sindain",
            relations = mapOf(
                "player" to NpcRelation("player", reputation = 80, notes = listOf("helped in battle"))
            )
        ))
        registry.add(PersistentInstance(
            instanceId = "hostile_npc",
            blueprintId = "frigate_mk2",
            location = InstanceLocation.InTransit("sys1", "sys2", 100L),
            state = InstanceState.ALIVE,
            factionId = "karak",
            relations = mapOf(
                "player" to NpcRelation("player", reputation = -75, notes = listOf("killed my crew"))
            )
        ))
        registry.add(PersistentInstance(
            instanceId = "neutral_npc",
            blueprintId = "cargo_mk1",
            location = InstanceLocation.InSystem("trade_hub", Coordinates(0, 0)),
            state = InstanceState.ALIVE,
            factionId = "sindain"
            // No relations — neutral
        ))

        // 2. Serialize and deserialize
        val section = InstanceSaveSection(registry)
        val sectionJson = mapper.valueToTree<JsonNode>(section.serialize())

        val gameSaveJson: ObjectNode = mapper.createObjectNode()
        gameSaveJson.put("formatVersion", 1)
        gameSaveJson.put("savedAt", Instant.now().toString())
        gameSaveJson.put("playerName", "Ranger")
        val sectionsNode: ObjectNode = mapper.createObjectNode()
        sectionsNode.set<JsonNode>("instances", sectionJson)
        gameSaveJson.set<JsonNode>("sections", sectionsNode)

        val gameSave = mapper.treeToValue(gameSaveJson, GameSave::class.java)

        val instancesNode = gameSave.sections["instances"]
        val loadedInstances = if (instancesNode != null && !instancesNode.isNull) {
            mapper.treeToValue(instancesNode, Array<PersistentInstance>::class.java).toList()
        } else {
            emptyList()
        }

        val restoredRegistry = InstanceRegistry().apply {
            if (loadedInstances.isNotEmpty()) load(loadedInstances)
        }

        // 3. Verify all NPCs survived with correct relations
        assertEquals(3, restoredRegistry.size())

        val friendly = restoredRegistry.byId("friendly_npc")
        assertNotNull(friendly)
        assertEquals(80, friendly.relationFor("player").reputation)
        assertEquals(listOf("helped in battle"), friendly.relationFor("player").notes)
        assert(friendly.location is InstanceLocation.OnPlanet)

        val hostile = restoredRegistry.byId("hostile_npc")
        assertNotNull(hostile)
        assertEquals(-75, hostile.relationFor("player").reputation)
        assertEquals(listOf("killed my crew"), hostile.relationFor("player").notes)
        assert(hostile.location is InstanceLocation.InTransit)

        val neutral = restoredRegistry.byId("neutral_npc")
        assertNotNull(neutral)
        assertEquals(0, neutral.relationFor("player").reputation)
        assert(neutral.location is InstanceLocation.InSystem)
    }

    @Test
    fun `Integration-Empty instances section loads as empty registry`() {
        val gameSaveJson: ObjectNode = mapper.createObjectNode()
        gameSaveJson.put("formatVersion", 1)
        gameSaveJson.put("savedAt", Instant.now().toString())
        gameSaveJson.put("playerName", "Ranger")
        val emptyInstances = mapper.createArrayNode()
        val sectionsNode: ObjectNode = mapper.createObjectNode()
        sectionsNode.set<JsonNode>("instances", emptyInstances)
        gameSaveJson.set<JsonNode>("sections", sectionsNode)

        val gameSave = mapper.treeToValue(gameSaveJson, GameSave::class.java)

        val instancesNode = gameSave.sections["instances"]
        val loadedInstances = if (instancesNode != null && !instancesNode.isNull) {
            mapper.treeToValue(instancesNode, Array<PersistentInstance>::class.java).toList()
        } else {
            emptyList()
        }

        val restoredRegistry = InstanceRegistry().apply {
            if (loadedInstances.isNotEmpty()) load(loadedInstances)
        }

        assertEquals(0, restoredRegistry.size())
    }
}
