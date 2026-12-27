package org.oncraft.scene.reflection

import org.junit.jupiter.api.Test
import org.oncraft.scene.model.SceneComponent
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneTransform
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.model.SceneVector3
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SceneReflectionTest {

    private val registry = SceneReflectionRegistry.builtIns()
    private val inspector = SceneInspector(registry)

    @Test
    fun `built-in descriptors cover all current environment components`() {
        assertEquals(
            listOf(
                "transform", "terrain", "water", "vegetation", "lighting", "sky", "particle_emitter",
                "light", "camera", "collision",
            ),
            registry.components().map { it.id },
        )
        registry.components().forEach { component ->
            assertTrue(component.displayName.isNotBlank())
            assertTrue(component.editorGroup.isNotBlank())
            assertTrue(component.properties.isNotEmpty())
        }
    }

    @Test
    fun `transform descriptor exposes position rotation and scale defaults`() {
        val fields = inspector.fields("transform")
        assertEquals(listOf("position", "rotation", "scale"), fields.map { it.name })
        assertEquals(SceneVector3.ZERO, fields[0].defaultValue?.vector)
        assertEquals(SceneVector3.ZERO, fields[1].defaultValue?.vector)
        assertEquals(SceneVector3.ONE, fields[2].defaultValue?.vector)
        assertTrue(fields.all { it.writable && it.readable })
    }

    @Test
    fun `terrain defaults and ranges match render terrain config`() {
        val worldSize = registry.property("terrain", "worldSizeMeters")!!
        assertEquals(SceneValueType.FLOAT, worldSize.type)
        assertEquals(16_384.0, worldSize.defaultValue?.number)
        assertEquals(100.0, worldSize.min)
        assertEquals(1_000_000.0, worldSize.max)
        assertEquals("Terrain", worldSize.group)

        val chunks = registry.property("terrain", "chunksX")!!
        assertEquals(SceneValueType.INT, chunks.type)
        assertEquals(64, chunks.defaultValue?.integer)

        val derived = registry.property("terrain", "chunkCount")!!
        assertEquals(false, derived.writable)
        assertEquals(true, derived.readable)
    }

    @Test
    fun `water vegetation lighting and sky defaults mirror render settings`() {
        assertEquals(0.6, registry.defaultValue("water", "waveAmplitude")?.number)
        assertEquals(0.0, registry.defaultValue("water", "waterLevel")?.number)
        assertEquals(false, registry.defaultValue("water", "enabled")?.boolean)

        assertEquals(32_768, registry.defaultValue("vegetation", "maxInstances")?.integer)
        assertEquals(0.35, registry.defaultValue("vegetation", "windStrength")?.number)

        assertEquals(3.0, registry.defaultValue("lighting", "sunIntensity")?.number)
        assertEquals(64.0, registry.property("lighting", "sunIntensity")?.max)
        assertEquals(1.0, registry.defaultValue("lighting", "exposure")?.number)

        assertEquals(1.6, registry.defaultValue("sky", "starIntensity")?.number)
        assertEquals(1337, registry.defaultValue("sky", "seed")?.integer)
        assertEquals(0.00035, registry.defaultValue("sky", "fogDensity")?.number)
    }

    @Test
    fun `particle emitter descriptor mirrors emitter contract defaults`() {
        val descriptor = registry.component(BuiltInSceneDescriptors.PARTICLE_EMITTER)!!
        assertEquals(
            listOf("presetId", "seed", "ageSeconds", "position", "rotation", "attachId", "attachBone", "scale", "tint"),
            descriptor.properties.map { it.name },
        )
        assertEquals("", registry.defaultValue("particle_emitter", "presetId")?.text)
        assertEquals(0, registry.defaultValue("particle_emitter", "seed")?.integer)
        assertEquals(0.0, registry.defaultValue("particle_emitter", "ageSeconds")?.number)
        assertEquals(SceneVector3.ZERO, registry.defaultValue("particle_emitter", "position")?.vector)
        assertEquals(SceneVector3.ZERO, registry.defaultValue("particle_emitter", "rotation")?.vector)
        assertEquals("", registry.defaultValue("particle_emitter", "attachId")?.text)
        assertEquals("", registry.defaultValue("particle_emitter", "attachBone")?.text)
        assertEquals(1.0, registry.defaultValue("particle_emitter", "scale")?.number)
        assertEquals(SceneVector3.ONE, registry.defaultValue("particle_emitter", "tint")?.vector)
        assertEquals(0.0, registry.property("particle_emitter", "ageSeconds")?.min)
        assertTrue(registry.property("particle_emitter", "scale")?.min == 0.0)
    }

    @Test
    fun `imported light camera and collision descriptors mirror godot component keys`() {
        assertEquals(
            listOf(
                "type", "color", "energy", "range", "shadow", "attenuation", "angle", "angleAttenuation", "skyMode",
            ),
            registry.component(BuiltInSceneDescriptors.LIGHT)!!.properties.map { it.name },
        )
        assertEquals(
            listOf("projection", "fov", "near", "far", "current", "size"),
            registry.component(BuiltInSceneDescriptors.CAMERA)!!.properties.map { it.name },
        )
        assertEquals(
            listOf("shape", "supported", "body", "bodyType", "disabled"),
            registry.component(BuiltInSceneDescriptors.COLLISION)!!.properties.map { it.name },
        )
        assertEquals("DirectionalLight3D", registry.defaultValue("light", "type")?.text)
        assertEquals(1.0, registry.defaultValue("light", "energy")?.number)
        assertEquals("perspective", registry.defaultValue("camera", "projection")?.text)
        assertEquals(75.0, registry.defaultValue("camera", "fov")?.number)
        assertEquals("box", registry.defaultValue("collision", "shape")?.text)
        assertEquals(false, registry.defaultValue("collision", "supported")?.boolean)
    }

    @Test
    fun `enum and range metadata is available to the inspector`() {
        val resolution = registry.property("lighting", "shadowResolution")!!
        assertEquals(SceneValueType.INT, resolution.type)
        assertEquals(2048, resolution.defaultValue?.integer)
        assertEquals(
            listOf("512", "1024", "2048", "4096", "8192"),
            resolution.enumValues,
        )
        assertEquals(16.0, resolution.min)
        assertEquals(8192.0, resolution.max)

        val cascade = registry.property("lighting", "cascadeCount")!!
        assertEquals(4, cascade.defaultValue?.integer)
        assertEquals(1.0, cascade.min)
        assertEquals(4.0, cascade.max)
    }

    @Test
    fun `inspector fields keep declaration order and groups`() {
        val fields = inspector.fields("water")
        assertEquals("enabled", fields.first().name)
        assertEquals("fogHeightFalloff", fields.last().name)
        assertEquals(
            listOf("Water", "Mesh", "Colour", "Refraction", "Foam", "Surface", "Waves", "Reflections", "Fog"),
            inspector.groups("water"),
        )
        assertEquals("Water", inspector.field("water", "enabled")?.group)
        assertNull(inspector.field("water", "missing"))
        assertNull(inspector.component("missing"))
        assertNull(inspector.field("missing", "anything"))
        assertTrue(inspector.writableFields("terrain").none { it.name == "chunkCount" })
    }

    @Test
    fun `inspector resolves stored values and descriptor defaults`() {
        val entity = SceneEntity(
            id = "water",
            transform = SceneTransform(position = SceneVector3(4.0, 5.0, 6.0)),
            components = mapOf(
                "water" to SceneComponent(
                    properties = mapOf(
                        "waterLevel" to ScenePropertyValue.float(24.5),
                    ),
                ),
            ),
        )

        assertEquals(24.5, inspector.currentValue(entity, "water", "waterLevel")?.number)
        assertEquals(0.6, inspector.currentValue(entity, "water", "waveAmplitude")?.number)
        assertEquals(SceneVector3(4.0, 5.0, 6.0), inspector.currentValue(entity, "transform", "position")?.vector)
        assertNull(inspector.currentValue(entity, "missing", "position"))

        val document = SceneDocument(id = "scene", entities = listOf(entity))
        assertEquals(
            24.5,
            inspector.currentValue(document, "water", "water", "waterLevel")?.number,
        )
        assertNull(inspector.currentValue(document, "ghost", "water", "waterLevel"))
    }

    @Test
    fun `registry rejects malformed descriptors`() {
        assertFailsWith<IllegalArgumentException> {
            SceneReflectionRegistry(
                listOf(
                    SceneComponentDescriptor("a", "A", "Scene", emptyList()),
                    SceneComponentDescriptor("a", "A2", "Scene", emptyList()),
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            SceneReflectionRegistry(
                listOf(
                    SceneComponentDescriptor(
                        "a", "A", "Scene",
                        listOf(
                            descriptor("p"),
                            descriptor("p"),
                        ),
                    ),
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            SceneReflectionRegistry(
                listOf(
                    SceneComponentDescriptor(
                        "a", "A", "Scene",
                        listOf(
                            ScenePropertyDescriptor(
                                name = "p",
                                type = SceneValueType.FLOAT,
                                defaultValue = ScenePropertyValue.integer(1),
                            ),
                        ),
                    ),
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            SceneReflectionRegistry(
                listOf(
                    SceneComponentDescriptor(
                        "a", "A", "Scene",
                        listOf(
                            ScenePropertyDescriptor(
                                name = "p",
                                type = SceneValueType.FLOAT,
                                defaultValue = ScenePropertyValue.float(1.0),
                                min = 10.0,
                                max = 1.0,
                            ),
                        ),
                    ),
                ),
            )
        }
    }

    private fun descriptor(name: String) = ScenePropertyDescriptor(
        name = name,
        type = SceneValueType.FLOAT,
        defaultValue = ScenePropertyValue.float(0.0),
    )
}
