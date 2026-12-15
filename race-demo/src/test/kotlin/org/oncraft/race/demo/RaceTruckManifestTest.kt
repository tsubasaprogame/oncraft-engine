package org.oncraft.race.demo

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RaceTruckManifestTest {

    @Test
    fun `valid manifest parses wheel placements bounds and steered flags`() {
        val manifest = RaceTruckManifestLoader.parse(sampleManifestJson(), sourcePath = "memory.json")

        assertEquals("memory.json", manifest.sourcePath)
        assertEquals(2, manifest.wheels.size)
        val front = manifest.wheels[0]
        assertEquals(7, front.index)
        assertEquals("front", front.axle)
        assertEquals("left", front.side)
        assertEquals(1.07, front.center.x, 1e-12)
        assertEquals(0.5, front.center.y, 1e-12)
        assertEquals(-4.0, front.center.z, 1e-12)
        assertEquals("wheel_front.glb", front.modelFile)
        assertEquals(RaceManifestQuaternion.IDENTITY, front.rotation)
        assertTrue(front.steered, "axle front without steered defaults to steered")

        val rear = manifest.wheels[1]
        assertEquals(2, rear.index)
        assertEquals("rear", rear.axle)
        assertEquals("left", rear.side)
        assertFalse(rear.steered)

        val frontModel = assertNotNull(manifest.modelFor("wheel_front.glb"))
        assertEquals(RaceManifestAxle.FRONT, frontModel.axle)
        assertEquals(RaceManifestSide.LEFT, frontModel.side)
        val frontBounds = assertNotNull(manifest.boundsFor("wheel_front.glb"))
        assertEquals(0.55, frontBounds.wheelRadius, 1e-12)
        val rearBounds = assertNotNull(manifest.boundsFor("wheel_rear.glb"))
        assertEquals(0.5, rearBounds.wheelRadius, 1e-12)
        assertEquals(0.55, assertNotNull(manifest.boundsFor("dir/wheel_front.glb")).wheelRadius, 1e-12)
        assertNull(manifest.boundsFor("missing.glb"))
        assertNull(manifest.boundsFor(null))
    }

    @Test
    fun `manifest parses wheel model side metadata and per-wheel local rotation`() {
        val halfSqrtTwo = sqrt(0.5)
        val manifest = RaceTruckManifestLoader.parse(
            """
            {
              "wheelModels": [
                {
                  "file": "front_left.glb",
                  "axle": "front",
                  "side": "left",
                  "sourceWheel": 3,
                  "bytes": 12345,
                  "parts": ["wheel"],
                  "bounds": {"min": [-0.15, -0.55, -0.55], "max": [0.15, 0.55, 0.55]}
                },
                {
                  "file": "front_right.glb",
                  "axle": "FRONT",
                  "side": "Right",
                  "bounds": {"min": [-0.15, -0.52, -0.52], "max": [0.15, 0.52, 0.52]}
                }
              ],
              "wheels": [
                {
                  "center": [1.0, 0.55, -2.0],
                  "model": "front_left.glb",
                  "unknownWheelField": {"ignored": true}
                },
                {
                  "center": [-1.0, 0.52, -2.0],
                  "model": "dir/front_right.glb",
                  "rotation": [0, 0.7071067811865476, 0, 0.7071067811865476]
                },
                {
                  "center": [1.0, 0.52, 2.0],
                  "rotation": [0, 0, 0, 1.0005]
                }
              ]
            }
            """.trimIndent(),
        )

        assertEquals(2, manifest.wheelModels.size)
        val leftModel = assertNotNull(manifest.modelFor("front_left.glb"))
        assertEquals(RaceManifestAxle.FRONT, leftModel.axle)
        assertEquals(RaceManifestSide.LEFT, leftModel.side)
        assertEquals(0.55, leftModel.bounds.wheelRadius, 1e-12)
        val rightModel = assertNotNull(manifest.modelFor("dir/front_right.glb"))
        assertEquals("front_right.glb", rightModel.file)
        assertEquals(RaceManifestAxle.FRONT, rightModel.axle)
        assertEquals(RaceManifestSide.RIGHT, rightModel.side)
        assertEquals(0.52, rightModel.bounds.wheelRadius, 1e-12)

        assertEquals(RaceManifestQuaternion.IDENTITY, manifest.wheels[0].rotation)
        val rotated = manifest.wheels[1].rotation
        assertEquals(0.0, rotated.x, 1e-12)
        assertEquals(halfSqrtTwo, rotated.y, 1e-12)
        assertEquals(0.0, rotated.z, 1e-12)
        assertEquals(halfSqrtTwo, rotated.w, 1e-12)
        val normalized = manifest.wheels[2].rotation
        assertEquals(1.0, normalized.w, 1e-12)
        assertEquals(0.0, normalized.x, 1e-12)
    }

    @Test
    fun `manifest steered defaults to front axle and explicit flag wins`() {
        val manifest = RaceTruckManifestLoader.parse(
            """
            {
              "wheels": [
                {"center": [1, 0.5, -2], "axle": "front"},
                {"center": [-1, 0.5, 2], "axle": "rear"},
                {"center": [1, 0.5, 2], "axle": "front", "steered": false},
                {"center": [-1, 0.5, -2], "axle": "rear", "steered": true}
              ]
            }
            """.trimIndent(),
        )

        assertEquals(listOf(0, 1, 2, 3), manifest.wheels.map { it.index })
        assertEquals(listOf(true, false, false, true), manifest.wheels.map { it.steered })
        assertTrue(manifest.wheelBounds.isEmpty())
    }

    @Test
    fun `invalid manifest json and schema are rejected`() {
        val invalidCases = listOf(
            "",
            "not json",
            "null",
            "[]",
            """{"wheelModels": []}""",
            """{"wheels": {}}""",
            """{"wheels": [{"axle": "front"}]}""",
            """{"wheels": [{"center": [1, 2]}]}""",
            """{"wheels": [{"center": [1, 2, "0"]}]}""",
            """{"wheels": [{"center": [1, 2, 0], "steered": "yes"}]}""",
            """{"wheels": [{"center": [1, 2, 0], "index": -1}]}""",
            """{"wheels": [{"center": [1, 2, 0], "index": 1.5}]}""",
            """{"wheels": [{"center": [1, 2, 0], "index": 1}, {"center": [1, 2, 0], "index": 1}]}""",
            """{"wheels": [{"center": [1, 2, 0], "model": 42}]}""",
            """{"wheels": [{"center": [1, 2, 0], "model": "   "}]}""",
            """{"wheels": [{"center": [1, 2, 0], "model": "missing.glb"}]}""",
            """{"wheels": [{"center": [1, 2, 0], "rotation": [0, 0, 1]}]}""",
            """{"wheels": [{"center": [1, 2, 0], "rotation": [0, 0, 0, "1"]}]}""",
            """{"wheels": [{"center": [1, 2, 0], "rotation": [0, 0, 0, 0]}]}""",
            """{"wheels": [{"center": [1, 2, 0], "rotation": [1, 1, 1, 1]}]}""",
            """{"wheels": [], "wheelModels": "nope"}""",
            """{"wheels": [], "wheelModels": [1]}""",
            """{"wheels": [], "wheelModels": [{"file": "wheel.glb"}]}""",
            """{"wheels": [], "wheelModels": [{"file": "wheel.glb", "bounds": {"min": [1, 2], "max": [1, 2, 3]}}]}""",
            """{"wheels": [], "wheelModels": [{"file": "wheel.glb", "axle": "front", "side": "left"}]}""",
            """{"wheels": [], "wheelModels": [{"file": "wheel.glb", "axle": "front", "side": "left", "bounds": {"min": [1, 2], "max": [1, 2, 3]}}]}""",
            """{"wheels": [], "wheelModels": [{"file": "wheel.glb", "axle": "front", "side": "left", "bounds": []}]}""",
            """{"wheels": [], "wheelModels": [{"file": "wheel.glb", "axle": "middle", "side": "left", "bounds": {"min": [1, 2, 3], "max": [1, 2, 3]}}]}""",
            """{"wheels": [], "wheelModels": [{"file": "wheel.glb", "axle": "front", "side": "center", "bounds": {"min": [1, 2, 3], "max": [1, 2, 3]}}]}""",
            """{"wheels": [], "wheelModels": [{"file": "wheel.glb", "axle": "front", "side": "left", "bounds": {"min": [1, 2, 3], "max": [1, 2, 3]}}, {"file": "wheel.glb", "axle": "rear", "side": "left", "bounds": {"min": [1, 2, 3], "max": [1, 2, 3]}}]}""",
            """{"wheels": [{"center": [1, 2, 0], "model": "wheel.glb"}], "wheelModels": []}""",
            """{"wheels": []} trailing""",
        )
        for (json in invalidCases) {
            assertFailsWith<RaceModelConfigException>("json=$json") {
                RaceTruckManifestLoader.parse(json, sourcePath = "invalid.json")
            }
        }

        val unknownModelError = assertFailsWith<RaceModelConfigException> {
            RaceTruckManifestLoader.parse(
                """{"wheels": [{"center": [1, 2, 0], "model": "missing.glb"}]}""",
                sourcePath = "invalid.json",
            )
        }
        assertTrue(unknownModelError.message.orEmpty().contains("missing.glb"))
        assertTrue(unknownModelError.message.orEmpty().contains("wheelModels"))
    }

    @Test
    fun `parser loads manifest from cli property and CLI overrides property`(@TempDir temp: Path) {
        val propertyManifest = temp.resolve("property manifest.json")
        Files.writeString(
            propertyManifest,
            sampleManifestJson(
                wheelsJson = """[{"center": [0, 0.5, -2], "steered": true}]""",
            ),
        )
        val cliManifest = temp.resolve("cli manifest.json")
        Files.writeString(cliManifest, sampleManifestJson())

        val fromProperty = RaceModelConfigParser.parse(
            args = listOf("--truck-body", "body.ocpk"),
        ) { name ->
            if (name == RaceModelProperties.MANIFEST) propertyManifest.toString() else null
        }
        assertEquals(propertyManifest.toString(), fromProperty.manifestPath)
        assertEquals(1, assertNotNull(fromProperty.manifest).wheels.size)
        assertTrue(fromProperty.hasModelPaths)

        val inlineCli = RaceModelConfigParser.parse(
            args = listOf("--truck-manifest=$cliManifest"),
        ) { name ->
            if (name == RaceModelProperties.MANIFEST) propertyManifest.toString() else null
        }
        assertEquals(cliManifest.toString(), inlineCli.manifestPath)
        assertEquals(2, assertNotNull(inlineCli.manifest).wheels.size)
        assertFalse(inlineCli.isEmpty)
        assertFalse(inlineCli.hasModelPaths)
        assertTrue(inlineCli.registrations().isEmpty())
        assertTrue(inlineCli.nativeModelArguments().isEmpty())

        val separateCli = RaceModelConfigParser.parse(
            args = listOf("--truck-manifest", propertyManifest.toString()),
        ) { null }
        assertEquals(1, assertNotNull(separateCli.manifest).wheels.size)
    }

    @Test
    fun `manifest parser rejects bad unreadable and duplicate paths`(@TempDir temp: Path) {
        val missing = temp.resolve("missing manifest.json")
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(listOf("--truck-manifest", missing.toString())) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(emptyList()) { name ->
                if (name == RaceModelProperties.MANIFEST) missing.toString() else null
            }
        }

        val invalid = temp.resolve("invalid manifest.json")
        Files.writeString(invalid, """{"wheels": "not-an-array"}""")
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(listOf("--truck-manifest=$invalid")) { null }
        }

        val valid = temp.resolve("valid manifest.json")
        Files.writeString(valid, sampleManifestJson())
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(
                listOf("--truck-manifest", valid.toString(), "--truck-manifest", valid.toString()),
            ) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(listOf("--truck-manifest")) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(listOf("--truck-manifest=   ")) { null }
        }
    }

    private fun sampleManifestJson(
        wheelsJson: String = """
            [
              {"index": 7, "axle": "front", "side": "left", "center": [1.07, 0.5, -4.0], "model": "wheel_front.glb"},
              {"index": 2, "axle": "rear", "side": "left", "center": [-0.96, 0.48, 2.5], "model": "wheel_rear.glb", "steered": false}
            ]
        """.trimIndent(),
        wheelModelsJson: String = """
            [
              {"file": "wheel_front.glb", "axle": "front", "side": "left", "bounds": {"min": [-0.15, -0.55, -0.55], "max": [0.15, 0.45, 0.55]}},
              {"file": "wheel_rear.glb", "axle": "rear", "side": "left", "bounds": {"min": [-0.15, -0.50, -0.50], "max": [0.15, 0.50, 0.50]}}
            ]
        """.trimIndent(),
    ): String = """
        {
          "generator": "synthetic-test",
          "unknownField": {"ignored": true},
          "body": {
            "file": "body.glb",
            "bounds": {"min": [-1.0, -1.0, -2.0], "max": [1.0, 2.0, 2.0]}
          },
          "wheelModels": $wheelModelsJson,
          "wheels": $wheelsJson
        }
    """.trimIndent()
}
