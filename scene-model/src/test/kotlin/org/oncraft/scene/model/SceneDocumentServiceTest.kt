package org.oncraft.scene.model

import org.junit.jupiter.api.Test
import org.oncraft.core.asset.AssetRef
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SceneDocumentServiceTest {

    private val service = SceneDocumentService()

    @Test
    fun `scene round-trips through JSON with tags layers metadata and assets`() {
        val document = sampleDocument()
        val json = service.encode(document)
        val decoded = service.decode(json).getOrThrow()

        assertEquals(document.canonical(), decoded)
        assertEquals(json, service.encode(decoded))
        assertEquals("gameplay", decoded.entity("entities/player-start")?.layer)
        assertEquals(listOf("spawn"), decoded.entity("entities/player-start")?.tags)
        assertEquals("test", decoded.entity("entities/player-start")?.metadata?.get("editor"))
        assertEquals(
            AssetRef(custom = "terrain/grass.png", standard = "default_grass"),
            decoded.entity("entities/player-start")?.assets?.get("albedo"),
        )
    }

    @Test
    fun `serialization order is stable across insertion and array order`() {
        val first = sampleDocument()
        val second = first.copy(
            metadata = first.metadata.copy(
                custom = linkedMapOf("b" to "2", "a" to "1"),
            ),
            entities = first.entities.reversed().map { entity ->
                entity.copy(
                    components = entity.components.entries.reversed().associate { it.key to it.value },
                    metadata = entity.metadata.entries.reversed().associate { it.key to it.value },
                )
            },
        )

        assertEquals(service.encode(first), service.encode(second))
        assertEquals(
            listOf("world", "entities/player-start", "entities", "water"),
            service.decode(service.encode(second)).getOrThrow().entities.map { it.id },
        )
    }

    @Test
    fun `unknown fields are tolerated at every level`() {
        val json = """
            {
              "version": 1,
              "id": "unknown-fields",
              "name": "Unknown fields",
              "futureTopLevel": {"a": 1},
              "metadata": {
                "description": "kept",
                "futureMetadata": true
              },
              "entities": [
                {
                  "id": "terrain",
                  "futureEntity": 7,
                  "transform": {
                    "position": {"x": 1.0, "y": 2.0, "z": 3.0, "w": 4.0},
                    "futureTransform": "ignored"
                  },
                  "components": {
                    "terrain": {
                      "enabled": true,
                      "futureComponent": [1, 2, 3],
                      "properties": {
                        "worldSizeMeters": {
                          "type": "FLOAT",
                          "value": 16384.0,
                          "futureProperty": "ignored"
                        }
                      }
                    }
                  },
                  "assets": {},
                  "tags": [],
                  "layer": "default",
                  "metadata": {"future": "ignored"}
                }
              ]
            }
        """.trimIndent()

        val decoded = service.decode(json).getOrThrow()

        assertEquals("kept", decoded.metadata.description)
        assertEquals(16384.0, decoded.entity("terrain")?.property("terrain", "worldSizeMeters")?.number)
        assertEquals(SceneVector3(1.0, 2.0, 3.0), decoded.entity("terrain")?.transform?.position)
        assertEquals(SceneVector3.ONE, decoded.entity("terrain")?.transform?.scale)
    }

    @Test
    fun `omitted fields use safe defaults`() {
        val decoded = service.decode("""{"id": "minimal", "entities": [{"id": "node"}]}""").getOrThrow()

        assertEquals(SceneFormat.CURRENT_VERSION, decoded.version)
        assertEquals("", decoded.name)
        assertEquals(SceneMetadata(), decoded.metadata)
        val node = decoded.entity("node")!!
        assertEquals("node", node.name)
        assertEquals(null, node.parentId)
        assertEquals(0, node.order)
        assertTrue(node.active)
        assertEquals("default", node.layer)
        assertEquals(emptyList(), node.tags)
        assertEquals(SceneTransform.IDENTITY, node.transform)
        assertEquals(emptyMap(), node.components)
        assertEquals(emptyMap(), node.assets)
    }

    @Test
    fun `duplicate entity ids are rejected`() {
        val document = sampleDocument().copy(
            entities = listOf(
                SceneEntity(id = "same"),
                SceneEntity(id = "same", order = 1),
            ),
        )

        val failure = service.decode(service.encode(document)) as Result.Failure

        assertTrue(failure.error.message!!.contains("DUPLICATE_ENTITY_ID"))
        assertTrue(failure.error.message!!.contains("'same'"))
    }

    @Test
    fun `missing parent is rejected`() {
        val document = SceneDocument(
            id = "scene",
            entities = listOf(SceneEntity(id = "child", parentId = "ghost")),
        )

        val failure = service.decode(service.encode(document)) as Result.Failure

        assertTrue(failure.error.message!!.contains("MISSING_PARENT"))
        assertTrue(failure.error.message!!.contains("ghost"))
    }

    @Test
    fun `parent cycle is rejected`() {
        val document = SceneDocument(
            id = "scene",
            entities = listOf(
                SceneEntity(id = "a", parentId = "b"),
                SceneEntity(id = "b", parentId = "a"),
            ),
        )

        val failure = service.decode(service.encode(document)) as Result.Failure

        assertTrue(failure.error.message!!.contains("PARENT_CYCLE"))
    }

    @Test
    fun `future scene version is rejected explicitly`() {
        val failure = service.decode("""{"version": 2, "id": "future"}""") as Result.Failure

        assertTrue(failure.error.message!!.contains("future version: 2"))
        assertTrue(failure.error.message!!.contains("current: 1"))
    }

    @Test
    fun `older scene version without migration is rejected`() {
        val failure = service.decode("""{"version": 0, "id": "old"}""") as Result.Failure

        assertTrue(failure.error.message!!.contains("No scene migration from version 0 to 1"))
    }

    @Test
    fun `migration hook can upgrade an older document`() {
        val migrator = SceneMigrator(
            migrations = listOf(
                SceneMigration(fromVersion = 0) { root ->
                    root.put("id", "migrated")
                    root.put("name", "Migrated")
                },
            ),
        )
        val migratingService = SceneDocumentService(migrator = migrator)

        val decoded = migratingService.decode("""{"version": 0, "id": "old"}""").getOrThrow()

        assertEquals(SceneFormat.CURRENT_VERSION, decoded.version)
        assertEquals("migrated", decoded.id)
        assertEquals("Migrated", decoded.name)
    }

    @Test
    fun `saving writes atomically and leaves no temporary file`() {
        val dir = Files.createTempDirectory("scene-model-save")
        try {
            val path = dir.resolve("verdant.scene.json")
            assertTrue(service.save(path, sampleDocument()) is Result.Success)
            assertTrue(Files.exists(path))

            val temporaryFiles = Files.list(dir).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".tmp") }.toList()
            }
            assertTrue(temporaryFiles.isEmpty(), "temporary files left behind: $temporaryFiles")

            val loaded = service.load(path).getOrThrow()
            assertEquals("Verdant Basin", loaded.name)
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `saving overwrites existing document and always writes current version`() {
        val dir = Files.createTempDirectory("scene-model-overwrite")
        try {
            val path = dir.resolve("scene.json")
            assertTrue(service.save(path, sampleDocument()) is Result.Success)
            val updated = sampleDocument().copy(version = 0, name = "Updated")
            assertTrue(service.save(path, updated) is Result.Success)

            val loaded = service.load(path).getOrThrow()
            assertEquals(SceneFormat.CURRENT_VERSION, loaded.version)
            assertEquals("Updated", loaded.name)
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `future version document is not written`() {
        val dir = Files.createTempDirectory("scene-model-future-save")
        try {
            val path = dir.resolve("future.json")
            val result = service.save(path, sampleDocument().copy(version = 2))

            assertTrue(result is Result.Failure)
            assertTrue((result as Result.Failure).error.message!!.contains("future version: 2"))
            assertFalse(Files.exists(path))
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `invalid document is not written`() {        val dir = Files.createTempDirectory("scene-model-invalid")
        try {
            val path = dir.resolve("invalid.json")
            val invalid = SceneDocument(
                id = "invalid",
                entities = listOf(
                    SceneEntity(id = "dup"),
                    SceneEntity(id = "dup", order = 1),
                ),
            )

            val result = service.save(path, invalid)

            assertTrue(result is Result.Failure)
            assertFalse(Files.exists(path))
            val temporaryFiles = Files.list(dir).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".tmp") }.toList()
            }
            assertTrue(temporaryFiles.isEmpty())
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `missing scene file is reported`() {
        val dir = Files.createTempDirectory("scene-model-missing")
        try {
            val result = service.load(dir.resolve("absent.scene.json"))
            assertTrue(result is Result.Failure)
            assertTrue((result as Result.Failure).error.message!!.contains("not found"))
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `asset references can be checked against a project index`() {
        val document = sampleDocument()
        val allowed = SceneAssetIndex { ref ->
            ref.custom == "terrain/grass.png" || ref.standard == "default_grass"
        }
        val denied = SceneAssetIndex { false }

        assertTrue(service.decode(service.encode(document), allowed) is Result.Success)

        val failure = service.decode(service.encode(document), denied) as Result.Failure
        assertTrue(failure.error.message!!.contains("DANGLING_ASSET_REF"))
        assertTrue(failure.error.message!!.contains("terrain/grass.png"))
    }

    @Test
    fun `typed asset property round-trips and is checked`() {
        val document = SceneDocument(
            id = "scene",
            entities = listOf(
                SceneEntity(
                    id = "terrain",
                    components = mapOf(
                        "terrain" to SceneComponent(
                            properties = mapOf(
                                "albedo" to ScenePropertyValue.asset(
                                    AssetRef(custom = "terrain/grass.png"),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val decoded = service.decode(service.encode(document)).getOrThrow()
        assertEquals(
            AssetRef(custom = "terrain/grass.png"),
            decoded.entity("terrain")?.property("terrain", "albedo")?.assetRef,
        )

        val denied = service.decode(
            service.encode(document),
            SceneAssetIndex { false },
        ) as Result.Failure
        assertTrue(denied.error.message!!.contains("DANGLING_ASSET_REF"))
    }

    @Test
    fun `malformed typed property is rejected`() {
        val document = SceneDocument(
            id = "scene",
            entities = listOf(
                SceneEntity(
                    id = "water",
                    components = mapOf(
                        "water" to SceneComponent(
                            properties = mapOf(
                                "enabled" to ScenePropertyValue(
                                    SceneValueType.FLOAT,
                                    com.fasterxml.jackson.databind.node.TextNode("not a number"),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val failure = service.decode(service.encode(document)) as Result.Failure

        assertTrue(failure.error.message!!.contains("INVALID_PROPERTY_VALUE"))
    }

    @Test
    fun `blank asset reference is rejected without an index`() {        val document = SceneDocument(
            id = "scene",
            entities = listOf(
                SceneEntity(id = "e", assets = mapOf("albedo" to AssetRef())),
            ),
        )

        val failure = service.decode(service.encode(document)) as Result.Failure

        assertTrue(failure.error.message!!.contains("BLANK_ASSET_REF"))
    }

    @Test
    fun `filesystem asset index resolves custom paths`() {
        val dir = Files.createTempDirectory("scene-model-assets")
        try {
            val asset = dir.resolve("terrain/grass.png")
            Files.createDirectories(asset.parent)
            Files.writeString(asset, "png")
            val index = FilesystemSceneAssetIndex(dir)

            assertTrue(index.contains(AssetRef(custom = "terrain/grass.png")))
            assertFalse(index.contains(AssetRef(custom = "terrain/missing.png")))
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `deterministic ids are stable and duplicate safe`() {
        assertEquals("terrain", SceneIds.deterministic("  Terrain  "))
        assertEquals("entities/grass-tuft", SceneIds.deterministic("Grass Tuft", parentId = "entities"))
        assertEquals("entities/grass-tuft-2", SceneIds.deterministic("Grass Tuft", 2, "entities"))
        assertEquals(
            SceneIds.deterministic("Rock Cluster", 1, "entities"),
            SceneIds.deterministic("Rock Cluster", 1, "entities"),
        )
        assertEquals("entity", SceneIds.slug("!!!"))
    }

    private fun deleteRecursively(dir: Path) {
        Files.walk(dir).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { path ->
                try {
                    Files.deleteIfExists(path)
                } catch (_: Exception) {
                    // Windows may keep a handle briefly; test cleanup is best effort.
                }
            }
        }
    }

    companion object {
        fun sampleDocument(): SceneDocument = SceneDocument(
            id = "verdant-basin",
            name = "Verdant Basin",
            metadata = SceneMetadata(
                description = "Rolling hills and a lake.",
                author = "oncraft",
                tags = listOf("demo", "outdoor"),
                custom = mapOf("b" to "2", "a" to "1"),
                playerStartEntityId = "entities/player-start",
            ),
            entities = listOf(
                SceneEntity(
                    id = "world",
                    name = "World",
                    order = 0,
                    tags = listOf("root"),
                ),
                SceneEntity(
                    id = "entities",
                    name = "Entities",
                    parentId = "world",
                    order = 1,
                ),
                SceneEntity(
                    id = "entities/player-start",
                    name = "Player Start",
                    parentId = "entities",
                    order = 0,
                    layer = "gameplay",
                    tags = listOf("spawn"),
                    metadata = mapOf("editor" to "test"),
                    transform = SceneTransform(position = SceneVector3(1.0, 2.0, 3.0)),
                    components = mapOf(
                        "terrain" to SceneComponent(
                            properties = mapOf(
                                "worldSizeMeters" to ScenePropertyValue.float(16_384.0),
                                "chunksX" to ScenePropertyValue.integer(32),
                            ),
                        ),
                        "lighting" to SceneComponent(
                            properties = mapOf(
                                "sunIntensity" to ScenePropertyValue.float(3.5),
                            ),
                        ),
                    ),
                    assets = mapOf(
                        "albedo" to AssetRef(
                            custom = "terrain/grass.png",
                            standard = "default_grass",
                        ),
                    ),
                ),
                SceneEntity(
                    id = "water",
                    name = "Water",
                    parentId = "world",
                    order = 2,
                    components = mapOf(
                        "water" to SceneComponent(
                            properties = mapOf(
                                "enabled" to ScenePropertyValue.boolean(true),
                                "waterLevel" to ScenePropertyValue.float(24.5),
                            ),
                        ),
                    ),
                ),
            ),
        )
    }
}
