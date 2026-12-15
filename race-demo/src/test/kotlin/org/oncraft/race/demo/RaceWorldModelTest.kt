package org.oncraft.race.demo

import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.PI
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot

class RaceWorldModelTest {

    @Test
    fun `world manifest parses exporter contract and ignores unknown fields`() {
        val manifest = RaceWorldManifestLoader.parse(
            sampleManifestJson(),
            sourcePath = "memory/barstow80_manifest.json",
        )

        assertEquals("memory/barstow80_manifest.json", manifest.sourcePath)
        assertEquals("memory/barstow80_manifest.json", manifest.manifestPath)
        assertEquals("barstow80.glb", manifest.file)
        assertEquals("barstow80", manifest.name)
        assertEquals(RaceManifestPoint(-95851.8, 23.8, 12555.4), manifest.origin)
        assertEquals(RaceManifestPoint(-95851.8, 23.8, 12555.4), manifest.center)
        assertEquals(80.0, manifest.radius)
        assertEquals(listOf("road", "terrain", "sidewalk", "patch", "decor"), manifest.classes)
        assertEquals(71, manifest.draws)
        assertEquals(4611, manifest.triangles)
        assertEquals(4792, manifest.vertices)
        assertEquals(33, manifest.materials)
        assertEquals(33, manifest.textures)
        assertEquals(1024, manifest.maxTexture)
        val bounds = assertNotNull(manifest.bounds)
        assertEquals(RaceManifestPoint(-98.32, -7.04, -146.15), bounds.min)
        assertEquals(RaceManifestPoint(177.63, 0.33, 83.56), bounds.max)
    }

    @Test
    fun `world manifest rejects malformed json and invalid schema`() {
        val invalidJsons = listOf(
            "[]",
            "{",
            """{"origin":[0,0,0],"bounds":{"min":[0,0,0],"max":[1,1,1]}}""",
            """{"file":"","origin":[0,0,0],"bounds":{"min":[0,0,0],"max":[1,1,1]}}""",
            """{"file":"a.glb","origin":[0,0],"bounds":{"min":[0,0,0],"max":[1,1,1]}}""",
            """{"file":"a.glb","origin":[0,0,"x"],"bounds":{"min":[0,0,0],"max":[1,1,1]}}""",
            """{"file":"a.glb","origin":[0,0,0]}""",
            """{"file":"a.glb","origin":[0,0,0],"bounds":{"min":[0,0,0]}}""",
            """{"file":"a.glb","origin":[0,0,0],"bounds":{"min":[2,0,0],"max":[1,1,1]}}""",
            """{"file":"a.glb","origin":[0,0,0],"bounds":{"min":[0,0,0],"max":[1,1,1]},"radius":0}""",
            """{"file":"a.glb","origin":[0,0,0],"bounds":{"min":[0,0,0],"max":[1,1,1]},"classes":"road"}""",
            """{"file":"a.glb","origin":[0,0,0],"bounds":{"min":[0,0,0],"max":[1,1,1]},"draws":-1}""",
            sampleManifestJson() + " {}",
            sampleManifestJson() + " garbage",
        )
        for (json in invalidJsons) {
            assertFailsWith<RaceModelConfigException>("expected rejection for: $json") {
                RaceWorldManifestLoader.parse(json, sourcePath = "bad.json")
            }
        }
    }

    @Test
    fun `world manifest resolves cooked sibling first then raw file fallback`(@TempDir temp: Path) {
        val cookedManifest = temp.resolve("barstow80_manifest.json")
        Files.writeString(cookedManifest, sampleManifestJson())
        val cooked = temp.resolve("barstow80.ocpk")
        val raw = temp.resolve("barstow80.glb")
        Files.writeString(cooked, "ocpk")
        Files.writeString(raw, "glb")

        val fromCooked = RaceModelConfigParser.parse(
            listOf("--world-manifest", cookedManifest.toString()),
        ) { null }
        assertEquals(cooked.toAbsolutePath().normalize().toString(), fromCooked.world.model)
        assertEquals(cookedManifest.toString(), fromCooked.world.manifestPath)
        assertTrue(fromCooked.world.isConfigured)
        assertFalse(fromCooked.isEmpty)
        assertEquals(
            listOf(RaceModelRegistration(RaceModelIds.WORLD, fromCooked.world.model!!)),
            fromCooked.registrations(),
        )
        assertEquals(
            listOf("--model", "world=${fromCooked.world.model}"),
            fromCooked.nativeModelArguments(),
        )

        val rawManifest = temp.resolve("raw_manifest.json")
        Files.writeString(rawManifest, sampleManifestJson(file = "raw.glb"))
        val rawOnly = temp.resolve("raw.glb")
        Files.writeString(rawOnly, "glb-only")
        val fromRaw = RaceModelConfigParser.parse(
            listOf("--world-manifest=$rawManifest"),
        ) { null }
        assertEquals(rawOnly.toAbsolutePath().normalize().toString(), fromRaw.world.model)

        val missingManifest = temp.resolve("missing_manifest.json")
        Files.writeString(missingManifest, sampleManifestJson(file = "missing.glb"))
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(listOf("--world-manifest", missingManifest.toString())) { null }
        }

        val memory = RaceWorldManifestLoader.parse(sampleManifestJson())
        assertFailsWith<RaceModelConfigException> {
            RaceWorldManifestLoader.resolveModelPath(memory)
        }
    }

    @Test
    fun `parser reads world properties and prefers cli overrides`() {
        val properties = mapOf(
            RaceWorldProperties.MODEL to " prop-world.ocpk ",
            RaceWorldProperties.POSITION to "0,0.26,-30",
            RaceWorldProperties.YAW to "-90",
            RaceWorldProperties.SCALE to "1.5",
        )
        val fromProperties = RaceModelConfigParser.parse(emptyList(), properties::get)
        assertEquals("prop-world.ocpk", fromProperties.world.model)
        assertEquals(RaceWorldVector3(0.0, 0.26, -30.0), fromProperties.world.position)
        assertEquals(-90.0, fromProperties.world.yawDegrees)
        assertEquals(1.5, fromProperties.world.scale)
        assertFalse(fromProperties.hasModelPaths)
        assertFalse(fromProperties.isEmpty)
        assertEquals(
            listOf(RaceModelRegistration(RaceModelIds.WORLD, "prop-world.ocpk")),
            fromProperties.registrations(),
        )

        val fromCli = RaceModelConfigParser.parse(
            listOf(
                "--model",
                "world=cli world.ocpk",
                "--world-position=1,2,3",
                "--world-yaw",
                "90",
                "--world-scale=2",
            ),
            properties::get,
        )
        assertEquals("cli world.ocpk", fromCli.world.model)
        assertEquals(RaceWorldVector3(1.0, 2.0, 3.0), fromCli.world.position)
        assertEquals(90.0, fromCli.world.yawDegrees)
        assertEquals(2.0, fromCli.world.scale)
        assertEquals(
            listOf("--model", "world=cli world.ocpk"),
            fromCli.nativeModelArguments(),
        )

        val instance = assertNotNull(fromCli.world.toModelInstance())
        assertEquals(RaceWorldConfig.WORLD_INSTANCE_ID, instance.id)
        assertEquals(RaceModelIds.WORLD, instance.modelId)
        assertEquals(RaceWorldConfig.LAYER, instance.layer)
        assertEquals(1.0, instance.position.x)
        assertEquals(2.0, instance.position.y)
        assertEquals(3.0, instance.position.z)
        assertEquals(0.0, instance.rotation.x)
        assertEquals(PI / 2.0, instance.rotation.y, 1e-12)
        assertEquals(0.0, instance.rotation.z)
        assertEquals(2.0, instance.scale.x)
        assertEquals(2.0, instance.scale.y)
        assertEquals(2.0, instance.scale.z)

        val alias = RaceModelConfigParser.parse(listOf("--world-model", "alias.ocpk")) { null }
        assertEquals("alias.ocpk", alias.world.model)
        assertEquals(RaceWorldVector3(), alias.world.position)
        assertEquals(0.0, alias.world.yawDegrees)
        assertEquals(1.0, alias.world.scale)
    }

    @Test
    fun `parser rejects bad duplicate and orphaned world options`() {
        val badArgs = listOf(
            listOf("--model", "world=a.ocpk", "--world-model", "b.ocpk"),
            listOf("--world-model", "a.ocpk", "--model", "world=b.ocpk"),
            listOf("--world-model"),
            listOf("--world-model", "   "),
            listOf("--world-manifest", "a.json", "--world-manifest", "b.json"),
            listOf("--world-position", "1,2,3"),
            listOf("--world-yaw", "30"),
            listOf("--world-scale", "1"),
            listOf("--world-model", "w.ocpk", "--world-position", "1,2"),
            listOf("--world-model", "w.ocpk", "--world-position", "1,2,3,4"),
            listOf("--world-model", "w.ocpk", "--world-position", "1,nan,3"),
            listOf("--world-model", "w.ocpk", "--world-yaw", "abc"),
            listOf("--world-model", "w.ocpk", "--world-yaw", "NaN"),
            listOf("--world-model", "w.ocpk", "--world-scale", "0"),
            listOf("--world-model", "w.ocpk", "--world-scale", "-1"),
            listOf("--world-model", "w.ocpk", "--world-position", "1,2,3", "--world-position", "1,2,3"),
            listOf("--world-model", "w.ocpk", "--world-yaw", "1", "--world-yaw", "2"),
            listOf("--world-model", "w.ocpk", "--world-scale", "1", "--world-scale", "2"),
        )
        for (args in badArgs) {
            assertFailsWith<RaceModelConfigException>("expected rejection for: $args") {
                RaceModelConfigParser.parse(args) { null }
            }
        }
    }

    @Test
    fun `configured world publishes static instance hides arena placeholders and keeps car anchor`() {
        assumeJolt()
        val world = RaceWorldConfig(
            model = "world.ocpk",
            position = RaceWorldVector3(0.0, 0.25, -30.0),
            yawDegrees = 90.0,
            scale = 1.0,
        )
        RaceDemoSimulation(
            modelConfig = RaceModelConfig(world = world),
            skinnedEnabled = false,
        ).use { simulation ->
            val initial = simulation.initialSnapshot()
            assertEquals(1, initial.modelInstances.size)
            val worldInstance = initial.modelInstances[0]
            assertEquals(RaceWorldConfig.WORLD_INSTANCE_ID, worldInstance.id)
            assertEquals(RaceModelIds.WORLD, worldInstance.modelId)
            assertEquals(0.0, worldInstance.position.x)
            assertEquals(0.25, worldInstance.position.y)
            assertEquals(-30.0, worldInstance.position.z)
            assertEquals(0.0, worldInstance.rotation.x)
            assertEquals(PI / 2.0, worldInstance.rotation.y, 1e-12)
            assertEquals(0.0, worldInstance.rotation.z)
            assertEquals(1.0, worldInstance.scale.x)
            assertEquals(RaceWorldConfig.LAYER, worldInstance.layer)

            val ids = initial.entities.map { it.id }
            assertFalse(ids.contains("ground"))
            assertFalse(ids.any { it.startsWith("wall-") })
            assertFalse(ids.any { it.startsWith("obstacle-") })
            assertEquals(4, ids.count { it.startsWith("checkpoint-") })
            assertEquals(RaceScene.CAR_ID, ids.last())
            assertEquals(
                listOf(
                    "checkpoint-east",
                    "checkpoint-north",
                    "checkpoint-west",
                    "checkpoint-south",
                    RaceScene.CAR_ID,
                ),
                ids,
            )
            val car = assertNotNull(initial.entities.find { it.id == RaceScene.CAR_ID })
            assertEquals(1.8, car.scale.x, 1e-5)
            assertEquals(0.7, car.scale.y, 1e-5)
            assertEquals(3.8, car.scale.z, 1e-5)
            assertEquals(RaceScene.CAR_ID, assertNotNull(initial.camera).targetId)

            val json = RenderJson.encode(initial)
            assertTrue(json.contains("\"modelInstances\""))
            val decoded = RenderJson.decodeServerMessage(json)
            assertIs<RenderSnapshot>(decoded)
            assertEquals(initial.modelInstances, decoded.modelInstances)
            assertEquals(initial.entities, decoded.entities)
        }
    }

    @Test
    fun `world and truck models publish world first and hide placeholder car only for truck models`() {
        assumeJolt()
        val config = RaceModelConfig(
            body = "body.ocpk",
            world = RaceWorldConfig(model = "world.ocpk"),
        )
        RaceDemoSimulation(modelConfig = config, skinnedEnabled = false).use { simulation ->
            val initial = simulation.initialSnapshot()
            assertEquals(
                listOf(RaceWorldConfig.WORLD_INSTANCE_ID, RaceTruckModelGeometry.BODY_INSTANCE_ID),
                initial.modelInstances.map { it.id },
            )
            assertEquals(
                listOf(RaceModelIds.WORLD, RaceModelIds.TRUCK_BODY),
                initial.modelInstances.map { it.modelId },
            )
            val ids = initial.entities.map { it.id }
            assertFalse(ids.contains("ground"))
            assertFalse(ids.any { it.startsWith("wall-") || it.startsWith("obstacle-") })
            val car = assertNotNull(initial.entities.find { it.id == RaceScene.CAR_ID })
            assertEquals(0.0, car.scale.x, 1e-5)
            assertEquals(0.0, car.scale.y, 1e-5)
            assertEquals(0.0, car.scale.z, 1e-5)
            assertEquals(RaceScene.CAR_ID, assertNotNull(initial.camera).targetId)
        }
    }

    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }

    private fun sampleManifestJson(file: String = "barstow80.glb"): String = """
        {
          "generator": "ots export-world",
          "name": "barstow80",
          "map": "usa",
          "center": [-95851.8, 23.8, 12555.4],
          "radius": 80.0,
          "origin": [-95851.8, 23.8, 12555.4],
          "maxTexture": 1024,
          "classes": ["road", "terrain", "sidewalk", "patch", "decor"],
          "file": "$file",
          "bytes": 60207444,
          "draws": 71,
          "triangles": 4611,
          "vertices": 4792,
          "materials": 33,
          "textures": 33,
          "pngBytes": 1000,
          "bounds": {
            "min": [-98.32, -7.04, -146.15],
            "max": [177.63, 0.33, 83.56]
          },
          "skippedNormalMaps": 0,
          "skippedHiddenDraws": 0,
          "skippedEmptyDraws": 0,
          "classDraws": {"road": 16},
          "materialNames": ["m"],
          "warnings": []
        }
    """.trimIndent()
}
