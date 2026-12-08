package org.oncraft.scene.prefab

import org.junit.jupiter.api.Test
import org.oncraft.scene.model.SceneComponent
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneTransform
import org.oncraft.scene.model.SceneValidator
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.model.SceneVector3
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PrefabInstantiatorTest {

    private val instantiator = PrefabInstantiator()

    private fun document(vararg entities: SceneEntity): SceneDocument = SceneDocument(
        id = "test-scene",
        entities = listOf(SceneEntity(id = "world", name = "World")) + entities,
    )

    private fun prefab(): ScenePrefab = ScenePrefab(
        id = "beacon",
        name = "Beacon",
        rootEntityId = "root",
        parameters = listOf(
            ScenePrefabParameter(
                name = "intensity",
                type = SceneValueType.FLOAT,
                defaultValue = ScenePropertyValue.float(2.0),
                min = 0.0,
                max = 10.0,
            ),
            ScenePrefabParameter(
                name = "waterLevel",
                type = SceneValueType.FLOAT,
                defaultValue = ScenePropertyValue.float(5.0),
            ),
        ),
        bindings = listOf(
            ScenePrefabBinding("intensity", "root/light", "lighting", "sunIntensity"),
            ScenePrefabBinding("waterLevel", "root/pool", "water", "waterLevel"),
        ),
        entities = listOf(
            ScenePrefabEntity(
                id = "root",
                name = "Beacon Root",
                transform = SceneTransform(position = SceneVector3(1.0, 2.0, 3.0)),
            ),
            ScenePrefabEntity(
                id = "root/light",
                name = "Light",
                parentId = "root",
                order = 0,
                components = mapOf(
                    "lighting" to SceneComponent(
                        properties = mapOf("sunIntensity" to ScenePropertyValue.float(2.0)),
                    ),
                ),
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

    private fun instantiate(
        document: SceneDocument = document(),
        prefab: ScenePrefab = prefab(),
        spec: PrefabInstanceSpec = PrefabInstanceSpec(instanceId = "camp"),
    ): PrefabInstantiation {
        val outcome = instantiator.instantiate(document, prefab, spec)
        assertTrue(
            outcome is PrefabInstantiationOutcome.Instantiated,
            "expected instantiation but was $outcome",
        )
        return (outcome as PrefabInstantiationOutcome.Instantiated).result
    }

    private fun rejection(
        document: SceneDocument = document(),
        prefab: ScenePrefab = prefab(),
        spec: PrefabInstanceSpec = PrefabInstanceSpec(instanceId = "camp"),
    ): PrefabInstantiationError {
        val outcome = instantiator.instantiate(document, prefab, spec)
        assertTrue(
            outcome is PrefabInstantiationOutcome.Rejected,
            "expected rejection but was $outcome",
        )
        return (outcome as PrefabInstantiationOutcome.Rejected).error
    }

    private fun SceneDocument.with(instantiation: PrefabInstantiation): SceneDocument =
        copy(entities = entities + instantiation.entities)

    @Test
    fun `defaults ids parent remap and insertion transform are deterministic`() {
        val spec = PrefabInstanceSpec(
            instanceId = "camp",
            transform = SceneTransform(
                position = SceneVector3(10.0, 0.0, -4.0),
                rotation = SceneVector3(90.0, 0.0, 0.0),
                scale = SceneVector3(2.0, 2.0, 2.0),
            ),
            name = "Lookout Camp",
            order = 7,
        )
        val first = instantiate(spec = spec)
        val second = instantiate(spec = spec)

        assertEquals(first, second)
        assertEquals(
            listOf("camp/root", "camp/root/light", "camp/root/pool"),
            first.entities.map { it.id },
        )
        assertEquals("camp/root", first.rootEntityId)
        assertEquals("camp/root", first.entityIds["root"])
        assertEquals("camp/root/light", first.entityIds["root/light"])

        val root = first.entities.first { it.id == "camp/root" }
        assertEquals("Lookout Camp", root.name)
        assertEquals(null, root.parentId)
        assertEquals(7, root.order)
        assertEquals(SceneVector3(11.0, 2.0, -1.0), root.transform.position)
        assertEquals(SceneVector3(90.0, 0.0, 0.0), root.transform.rotation)
        assertEquals(SceneVector3(2.0, 2.0, 2.0), root.transform.scale)

        val light = first.entities.first { it.id == "camp/root/light" }
        assertEquals("camp/root", light.parentId)
        assertEquals(0, light.order)
        assertEquals(ScenePropertyValue.float(2.0), light.property("lighting", "sunIntensity"))

        val pool = first.entities.first { it.id == "camp/root/pool" }
        assertEquals("camp/root", pool.parentId)
        assertEquals(ScenePropertyValue.float(5.0), pool.property("water", "waterLevel"))
        assertEquals(ScenePropertyValue.boolean(true), pool.property("water", "enabled"))

        assertTrue(
            SceneValidator.validate(document().with(first)).valid,
            SceneValidator.validate(document().with(first)).issues.joinToString(),
        )
    }

    @Test
    fun `parameter values and explicit overrides win in documented order`() {
        val result = instantiate(
            spec = PrefabInstanceSpec(
                instanceId = "camp",
                parameterValues = mapOf(
                    "intensity" to ScenePropertyValue.float(7.5),
                    "waterLevel" to ScenePropertyValue.float(12.5),
                ),
                overrides = listOf(
                    PrefabOverride(
                        entityId = "root/light",
                        componentId = "lighting",
                        propertyName = "sunIntensity",
                        value = ScenePropertyValue.float(6.0),
                    ),
                    PrefabOverride(
                        entityId = "root",
                        componentId = ScenePrefabBinding.TRANSFORM_COMPONENT,
                        propertyName = "position",
                        value = ScenePropertyValue.vector(0.0, 1.0, 0.0),
                    ),
                ),
            ),
        )

        val light = result.entities.first { it.id == "camp/root/light" }
        assertEquals(ScenePropertyValue.float(6.0), light.property("lighting", "sunIntensity"))
        val pool = result.entities.first { it.id == "camp/root/pool" }
        assertEquals(ScenePropertyValue.float(12.5), pool.property("water", "waterLevel"))
        val root = result.entities.first { it.id == "camp/root" }
        assertEquals(SceneVector3(0.0, 1.0, 0.0), root.transform.position)
    }

    @Test
    fun `double insertion with different instance ids is distinct and collision safe`() {
        val first = instantiate(spec = PrefabInstanceSpec(instanceId = "camp-a"))
        val second = instantiate(
            document = document().with(first),
            spec = PrefabInstanceSpec(instanceId = "camp-b"),
        )

        assertEquals(first.entities.size, second.entities.size)
        assertNotEquals(
            first.entities.map { it.id }.toSet(),
            second.entities.map { it.id }.toSet(),
        )
        assertEquals(
            listOf("camp-b/root", "camp-b/root/light", "camp-b/root/pool"),
            second.entities.map { it.id },
        )
        val combined = document().with(first).with(second)
        assertTrue(SceneValidator.validate(combined).valid)
    }

    @Test
    fun `repeated instance id and existing entity ids are rejected`() {
        val first = instantiate(spec = PrefabInstanceSpec(instanceId = "camp"))
        val repeated = rejection(
            document = document().with(first),
            spec = PrefabInstanceSpec(instanceId = "camp"),
        )
        assertEquals(PrefabInstantiationErrorCode.INSTANCE_ID_COLLISION, repeated.code)

        val existing = rejection(
            document = document(SceneEntity(id = "camp/root")),
            spec = PrefabInstanceSpec(instanceId = "camp"),
        )
        assertEquals(PrefabInstantiationErrorCode.INSTANCE_ID_COLLISION, existing.code)
        assertTrue(existing.message.contains("camp/root"))
    }

    @Test
    fun `blank instance id and unknown parent are rejected`() {
        assertEquals(
            PrefabInstantiationErrorCode.BLANK_INSTANCE_ID,
            rejection(spec = PrefabInstanceSpec(instanceId = "   ")).code,
        )
        assertEquals(
            PrefabInstantiationErrorCode.UNKNOWN_PARENT,
            rejection(spec = PrefabInstanceSpec(instanceId = "camp", parentId = "ghost")).code,
        )
    }

    @Test
    fun `invalid parameter values are rejected`() {
        assertEquals(
            PrefabInstantiationErrorCode.UNKNOWN_PARAMETER,
            rejection(
                spec = PrefabInstanceSpec(
                    instanceId = "camp",
                    parameterValues = mapOf("ghost" to ScenePropertyValue.float(1.0)),
                ),
            ).code,
        )
        assertEquals(
            PrefabInstantiationErrorCode.PARAMETER_TYPE_MISMATCH,
            rejection(
                spec = PrefabInstanceSpec(
                    instanceId = "camp",
                    parameterValues = mapOf("intensity" to ScenePropertyValue.string("high")),
                ),
            ).code,
        )
        assertEquals(
            PrefabInstantiationErrorCode.PARAMETER_OUT_OF_RANGE,
            rejection(
                spec = PrefabInstanceSpec(
                    instanceId = "camp",
                    parameterValues = mapOf("intensity" to ScenePropertyValue.float(20.0)),
                ),
            ).code,
        )
    }

    @Test
    fun `invalid prefab and override targets are rejected`() {
        assertEquals(
            PrefabInstantiationErrorCode.INVALID_PREFAB,
            rejection(prefab = prefab().copy(rootEntityId = null)).code,
        )

        assertEquals(
            PrefabInstantiationErrorCode.UNKNOWN_OVERRIDE_TARGET,
            rejection(
                spec = PrefabInstanceSpec(
                    instanceId = "camp",
                    overrides = listOf(
                        PrefabOverride(
                            entityId = "ghost",
                            componentId = "lighting",
                            propertyName = "sunIntensity",
                            value = ScenePropertyValue.float(1.0),
                        ),
                    ),
                ),
            ).code,
        )

        assertEquals(
            PrefabInstantiationErrorCode.NON_FINITE_TRANSFORM,
            rejection(
                spec = PrefabInstanceSpec(
                    instanceId = "camp",
                    transform = SceneTransform(
                        position = SceneVector3(Double.NaN, 0.0, 0.0),
                    ),
                ),
            ).code,
        )
    }

    @Test
    fun `parameter equal to descriptor default is not stored`() {
        val result = instantiate(
            spec = PrefabInstanceSpec(
                instanceId = "camp",
                parameterValues = mapOf("intensity" to ScenePropertyValue.float(3.0)),
            ),
        )

        val light = result.entities.first { it.id == "camp/root/light" }
        // lighting.sunIntensity defaults to 3.0 in the descriptor registry.
        assertEquals(null, light.property("lighting", "sunIntensity"))
    }
}
