package org.oncraft.scene.prefab

import org.junit.jupiter.api.Test
import org.oncraft.core.asset.AssetRef
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneAssetIndex
import org.oncraft.scene.model.SceneComponent
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneTransform
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.model.SceneVector3
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScenePrefabServiceTest {

    private val service = ScenePrefabService()

    private fun samplePrefab(): ScenePrefab = ScenePrefab(
        id = "beacon",
        name = "Beacon",
        description = "A lit marker with a pool.",
        metadata = linkedMapOf("b" to "2", "a" to "1"),
        tags = listOf("prop", "landmark"),
        layers = listOf("default", "gameplay"),
        rootEntityId = "root",
        parameters = listOf(
            ScenePrefabParameter(
                name = "intensity",
                label = "Intensity",
                type = SceneValueType.FLOAT,
                defaultValue = ScenePropertyValue.float(2.0),
                min = 0.0,
                max = 10.0,
                step = 0.1,
            ),
            ScenePrefabParameter(
                name = "enabled",
                type = SceneValueType.BOOL,
                defaultValue = ScenePropertyValue.boolean(true),
            ),
            ScenePrefabParameter(
                name = "resolution",
                type = SceneValueType.INT,
                defaultValue = ScenePropertyValue.integer(2048),
                enumValues = listOf("1024", "2048", "4096"),
            ),
            ScenePrefabParameter(
                name = "offset",
                type = SceneValueType.VECTOR3,
                defaultValue = ScenePropertyValue.vector(0.0, 1.0, 0.0),
            ),
        ),
        bindings = listOf(
            ScenePrefabBinding("intensity", "root/light", "lighting", "sunIntensity"),
            ScenePrefabBinding("enabled", "root/pool", "water", "enabled"),
            ScenePrefabBinding("resolution", "root/light", "lighting", "shadowResolution"),
            ScenePrefabBinding("offset", "root/light", "transform", "position"),
        ),
        entities = listOf(
            ScenePrefabEntity(id = "root", name = "Root"),
            ScenePrefabEntity(
                id = "root/light",
                name = "Light",
                parentId = "root",
                order = 0,
                components = mapOf(
                    "lighting" to SceneComponent(
                        properties = mapOf(
                            "sunIntensity" to ScenePropertyValue.float(2.0),
                            "shadowResolution" to ScenePropertyValue.integer(2048),
                        ),
                    ),
                ),
                assets = mapOf("albedo" to AssetRef(custom = "props/beacon.png")),
            ),
            ScenePrefabEntity(
                id = "root/pool",
                name = "Pool",
                parentId = "root",
                order = 1,
                components = mapOf(
                    "water" to SceneComponent(
                        properties = mapOf(
                            "enabled" to ScenePropertyValue.boolean(true),
                            "waterLevel" to ScenePropertyValue.float(5.0),
                        ),
                    ),
                ),
            ),
        ),
    )

    @Test
    fun `prefab round-trips through JSON with parameters bindings assets and metadata`() {
        val prefab = samplePrefab()
        val json = service.encode(prefab)
        val decoded = service.decode(json).getOrThrow()

        assertEquals(prefab.canonical(), decoded)
        assertEquals(json, service.encode(decoded))
        assertEquals("A lit marker with a pool.", decoded.description)
        assertEquals(listOf("prop", "landmark"), decoded.tags)
        assertEquals(listOf("default", "gameplay"), decoded.layers)
        assertEquals(2.0, decoded.parameter("intensity")?.defaultValue?.number)
        assertEquals(10.0, decoded.parameter("intensity")?.max)
        assertEquals("root/light", decoded.bindings.first { it.parameter == "intensity" }.entityId)
        assertEquals(
            AssetRef(custom = "props/beacon.png"),
            decoded.entity("root/light")?.assets?.get("albedo"),
        )
    }

    @Test
    fun `serialization order is canonical across array and map insertion order`() {
        val first = samplePrefab()
        val second = first.copy(
            metadata = linkedMapOf("a" to "1", "b" to "2"),
            parameters = first.parameters.reversed(),
            bindings = first.bindings.reversed(),
            entities = first.entities.reversed().map { entity ->
                entity.copy(
                    components = entity.components.entries.reversed().associate { it.key to it.value },
                )
            },
        )

        assertEquals(service.encode(first), service.encode(second))
        assertEquals(
            listOf("root", "root/light", "root/pool"),
            service.decode(service.encode(second)).getOrThrow().entities.map { it.id },
        )
        assertEquals(
            listOf("enabled", "intensity", "offset", "resolution"),
            service.decode(service.encode(second)).getOrThrow().parameters.map { it.name },
        )
    }

    @Test
    fun `unknown fields are tolerated at every prefab level`() {
        val json = """
            {
              "version": 1,
              "id": "unknown-fields",
              "futureTopLevel": {"a": 1},
              "metadata": {"descriptionKept": "yes", "futureMetadata": true},
              "rootEntityId": "root",
              "parameters": [
                {
                  "name": "amount",
                  "type": "VECTOR3",
                  "default": {"type": "VECTOR3", "value": {"x": 1.0, "y": 2.0, "z": 3.0}, "futureValue": 1},
                  "futureParameter": "ignored"
                }
              ],
              "bindings": [
                {
                  "parameter": "amount",
                  "entityId": "root",
                  "componentId": "transform",
                  "property": "position",
                  "futureBinding": {"nested": true}
                }
              ],
              "entities": [
                {
                  "id": "root",
                  "futureEntity": 7,
                  "transform": {
                    "position": {"x": 1.0, "y": 2.0, "z": 3.0, "w": 4.0},
                    "futureTransform": "ignored"
                  },
                  "components": {
                    "custom": {
                      "enabled": true,
                      "futureComponent": [1, 2],
                      "properties": {
                        "amount": {
                          "type": "VECTOR3",
                          "value": {"x": 1.0, "y": 2.0, "z": 3.0},
                          "futureProperty": "ignored"
                        }
                      }
                    }
                  }
                }
              ],
              "nestedPrefabs": []
            }
        """.trimIndent()

        // The transform binding is valid; this prefab only checks tolerant
        // parsing at every level.
        val decoded = service.decode(json).getOrThrow()

        assertEquals("unknown-fields", decoded.id)
        assertEquals(3.0, decoded.parameter("amount")?.defaultValue?.vector?.z)
        assertEquals(3.0, decoded.entity("root")?.property("custom", "amount")?.vector?.z)
        assertEquals(SceneVector3(1.0, 2.0, 3.0), decoded.entity("root")?.transform?.position)
    }

    @Test
    fun `omitted prefab fields use safe defaults`() {
        val decoded = service.decode("""{"id": "minimal"}""").getOrThrow()

        assertEquals(ScenePrefabFormat.CURRENT_VERSION, decoded.version)
        assertEquals("", decoded.name)
        assertEquals("", decoded.description)
        assertEquals(emptyMap(), decoded.metadata)
        assertEquals(emptyList(), decoded.tags)
        assertEquals(emptyList(), decoded.layers)
        assertEquals(null, decoded.rootEntityId)
        assertEquals(emptyList(), decoded.parameters)
        assertEquals(emptyList(), decoded.bindings)
        assertEquals(emptyList(), decoded.entities)
        assertEquals(emptyList(), decoded.nestedPrefabs)
    }

    @Test
    fun `future prefab version is rejected explicitly`() {
        val failure = service.decode("""{"version": 2, "id": "future"}""") as Result.Failure

        assertTrue(failure.error.message!!.contains("future version: 2"))
        assertTrue(failure.error.message!!.contains("current: 1"))
    }

    @Test
    fun `older prefab version without migration is rejected`() {
        val failure = service.decode("""{"version": 0, "id": "old"}""") as Result.Failure

        assertTrue(failure.error.message!!.contains("No prefab migration from version 0 to 1"))
    }

    @Test
    fun `duplicate local entity ids are rejected`() {
        val prefab = samplePrefab().copy(
            entities = listOf(
                ScenePrefabEntity(id = "root"),
                ScenePrefabEntity(id = "root", order = 1),
            ),
        )

        assertIssue(prefab, "DUPLICATE_LOCAL_ENTITY_ID")
    }

    @Test
    fun `missing local parent is rejected`() {
        val prefab = samplePrefab().copy(
            entities = listOf(
                ScenePrefabEntity(id = "root"),
                ScenePrefabEntity(id = "root/child", parentId = "ghost"),
            ),
        )

        assertIssue(prefab, "MISSING_LOCAL_PARENT")
    }

    @Test
    fun `local parent cycle is rejected`() {
        val prefab = samplePrefab().copy(
            rootEntityId = "a",
            parameters = emptyList(),
            bindings = emptyList(),
            entities = listOf(
                ScenePrefabEntity(id = "a", parentId = "b"),
                ScenePrefabEntity(id = "b", parentId = "a"),
            ),
        )

        assertIssue(prefab, "LOCAL_PARENT_CYCLE")
    }

    @Test
    fun `missing root and root with a parent are rejected`() {
        assertIssue(samplePrefab().copy(rootEntityId = null), "MISSING_ROOT")

        val rooted = samplePrefab().copy(
            rootEntityId = "root/light",
            parameters = emptyList(),
            bindings = emptyList(),
            entities = listOf(
                ScenePrefabEntity(id = "root"),
                ScenePrefabEntity(id = "root/light", parentId = "root"),
            ),
        )
        assertIssue(rooted, "ROOT_HAS_PARENT")
    }

    @Test
    fun `entities outside the single root subtree are rejected`() {
        val prefab = samplePrefab().copy(
            entities = samplePrefab().entities + ScenePrefabEntity(id = "stray", order = 9),
        )

        assertIssue(prefab, "ORPHAN_ENTITY")
    }

    @Test
    fun `nested prefabs are explicitly rejected in v1`() {
        val prefab = samplePrefab().copy(
            nestedPrefabs = listOf(SceneNestedPrefab(prefabId = "other", instanceId = "inner")),
        )

        assertIssue(prefab, "NESTED_PREFABS_UNSUPPORTED")
    }

    @Test
    fun `non finite prefab transforms are rejected`() {
        val prefab = samplePrefab().copy(
            parameters = emptyList(),
            bindings = emptyList(),
            entities = samplePrefab().entities.map { entity ->
                if (entity.id == "root") {
                    entity.copy(
                        transform = SceneTransform(
                            position = SceneVector3(Double.NaN, 0.0, 0.0),
                        ),
                    )
                } else {
                    entity
                }
            },
        )

        val validation = PrefabValidator.validate(prefab)
        assertTrue(
            validation.issues.any { it.code == PrefabIssueCode.NON_FINITE_TRANSFORM },
            validation.issues.joinToString(),
        )
    }

    @Test
    fun `bad parameter declarations are rejected`() {
        assertIssue(
            samplePrefab().copy(
                parameters = samplePrefab().parameters +
                    ScenePrefabParameter(name = "intensity"),
            ),
            "DUPLICATE_PARAMETER_NAME",
        )

        assertIssue(
            samplePrefab().copy(
                parameters = listOf(
                    ScenePrefabParameter(
                        name = "bad",
                        type = SceneValueType.FLOAT,
                        defaultValue = ScenePropertyValue.string("not a number"),
                    ),
                ),
                bindings = emptyList(),
            ),
            "INVALID_PARAMETER_DEFAULT",
        )

        assertIssue(
            samplePrefab().copy(
                parameters = listOf(
                    ScenePrefabParameter(
                        name = "bad",
                        type = SceneValueType.FLOAT,
                        defaultValue = ScenePropertyValue.float(50.0),
                        min = 0.0,
                        max = 10.0,
                    ),
                ),
                bindings = emptyList(),
            ),
            "INVALID_PARAMETER_DEFAULT",
        )

        assertIssue(
            samplePrefab().copy(
                parameters = listOf(
                    ScenePrefabParameter(
                        name = "bad",
                        type = SceneValueType.INT,
                        defaultValue = ScenePropertyValue.integer(1234),
                        enumValues = listOf("1024", "2048"),
                    ),
                ),
                bindings = emptyList(),
            ),
            "INVALID_PARAMETER_DEFAULT",
        )

        assertIssue(
            samplePrefab().copy(
                parameters = listOf(
                    ScenePrefabParameter(
                        name = "bad",
                        type = SceneValueType.ENUM,
                        defaultValue = ScenePropertyValue.enumValue("a"),
                        enumValues = emptyList(),
                    ),
                ),
                bindings = emptyList(),
            ),
            "INVALID_PARAMETER_ENUM",
        )
    }

    @Test
    fun `bad bindings and read only targets are rejected`() {
        assertIssue(
            samplePrefab().copy(
                bindings = listOf(ScenePrefabBinding("ghost", "root/light", "lighting", "sunIntensity")),
            ),
            "UNKNOWN_BINDING_PARAMETER",
        )

        assertIssue(
            samplePrefab().copy(
                bindings = listOf(ScenePrefabBinding("intensity", "ghost", "lighting", "sunIntensity")),
            ),
            "UNKNOWN_BINDING_ENTITY",
        )

        assertIssue(
            samplePrefab().copy(
                bindings = listOf(ScenePrefabBinding("intensity", "root/light", "water", "waveAmplitude")),
            ),
            "UNKNOWN_BINDING_COMPONENT",
        )

        assertIssue(
            samplePrefab().copy(
                bindings = listOf(ScenePrefabBinding("intensity", "root/light", "lighting", "ghost")),
            ),
            "UNKNOWN_BINDING_PROPERTY",
        )

        assertIssue(
            samplePrefab().copy(
                bindings = listOf(ScenePrefabBinding("intensity", "root/pool", "water", "enabled")),
            ),
            "BINDING_TYPE_MISMATCH",
        )
    }

    @Test
    fun `binding to a derived read only property is rejected`() {
        val prefab = samplePrefab().copy(
            entities = listOf(
                ScenePrefabEntity(id = "root"),
                ScenePrefabEntity(
                    id = "root/terrain",
                    parentId = "root",
                    components = mapOf("terrain" to SceneComponent()),
                ),
            ),
            parameters = listOf(
                ScenePrefabParameter(
                    name = "chunks",
                    type = SceneValueType.INT,
                    defaultValue = ScenePropertyValue.integer(64),
                ),
            ),
            bindings = listOf(
                ScenePrefabBinding("chunks", "root/terrain", "terrain", "chunkCount"),
            ),
        )

        assertIssue(prefab, "READ_ONLY_BINDING_PROPERTY")
    }

    @Test
    fun `dangling prefab assets are reported when an index is supplied`() {
        val prefab = samplePrefab()
        val denyAll = SceneAssetIndex { false }

        val failure = service.decode(service.encode(prefab), denyAll) as Result.Failure

        assertTrue(failure.error.message!!.contains("DANGLING_ASSET_REF"))
        assertTrue(failure.error.message!!.contains("props/beacon.png"))
    }

    @Test
    fun `blank asset reference is rejected without an index`() {
        val prefab = samplePrefab().copy(
            entities = samplePrefab().entities.map { entity ->
                if (entity.id == "root/light") entity.copy(assets = mapOf("albedo" to AssetRef())) else entity
            },
            bindings = emptyList(),
            parameters = emptyList(),
        )

        assertIssue(prefab, "BLANK_ASSET_REF")
    }

    private fun assertIssue(prefab: ScenePrefab, code: String) {
        val failure = service.decode(service.encode(prefab)) as Result.Failure
        assertTrue(failure.error.message!!.contains(code), failure.error.message)
    }
}
