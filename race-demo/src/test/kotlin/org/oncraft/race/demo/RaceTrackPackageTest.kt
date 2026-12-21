package org.oncraft.race.demo

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.physics.jolt.RaceCheckpointTrigger

class RaceTrackPackageTest {

    @Test
    fun `loader reads package terrain start checkpoints and sibling world model`(@TempDir temp: Path) {
        val packageDir = temp.resolve("AlnTest")
        Files.createDirectories(packageDir)
        val heights = FloatArray(25) { index -> (index / 5) * 10f + (index % 5) }
        writeHeightmap(packageDir.resolve("terrain.bin"), heights)
        Files.writeString(packageDir.resolve("world.glb"), "glb-placeholder")
        val trackJson = packageDir.resolve("track.json")
        Files.writeString(
            trackJson,
            validPackageJson(
                heightmap = "terrain.bin",
                checkpoints = """
                    [
                      {
                        "id": "cp-0",
                        "position": [1.5, 18.75, -3.5],
                        "radius": 6.5
                      },
                      {
                        "id": "cp-1",
                        "position": [2.5, 14.25, -4.5],
                        "radius": 3.0
                      }
                    ]
                """.trimIndent(),
                obstacles = """
                    [
                      {
                        "center": [0.0, 5.0, 0.0],
                        "halfExtents": [1.0, 2.0, 3.0],
                        "friction": 0.7
                      },
                      {
                        "center": [4.0, 6.0, 2.0],
                        "halfExtents": [2.0, 1.0, 1.5]
                      }
                    ]
                """.trimIndent(),
            ),
        )

        val loaded = RaceTrackPackageLoader.read(trackJson.toString())
        assertEquals(trackJson.toString(), loaded.sourcePath)
        assertEquals(
            packageDir.resolve("world.glb").toAbsolutePath().normalize().toString(),
            loaded.worldModelPath,
        )

        val track = loaded.track
        assertEquals("AlnTest", track.name)
        assertEquals(1.5f, track.startPose.position.x, 1e-6f)
        assertEquals(18.75f, track.startPose.position.y, 1e-6f)
        assertEquals(-3.5f, track.startPose.position.z, 1e-6f)
        assertEquals(0.70710677f, track.startPose.rotation.y, 1e-5f)
        assertEquals(0.70710677f, track.startPose.rotation.w, 1e-5f)

        val terrain = assertNotNull(track.terrain)
        assertEquals(5, terrain.sampleCount)
        assertEquals(2f, terrain.scale.x, 1e-6f)
        assertEquals(1f, terrain.scale.y, 1e-6f)
        assertEquals(2f, terrain.scale.z, 1e-6f)
        assertEquals(-1f, terrain.offset.x, 1e-6f)
        assertEquals(0f, terrain.offset.y, 1e-6f)
        assertEquals(-7f, terrain.offset.z, 1e-6f)
        assertEquals(32f, terrain.heightAt(2, 3), 1e-6f)
        // Sample point (col=2, row=3): x = -1 + 4 = 3, z = -7 + 6 = -1.
        assertEquals(32f, assertNotNull(terrain.worldHeightAt(3f, -1f)), 1e-5f)
        // Cell (col 1..2, row 1..2), dx=0.25 < dz=0.75 branch.
        assertEquals(18.75f, assertNotNull(terrain.worldHeightAt(1.5f, -3.5f)), 1e-5f)
        // Same cell, dx=0.75 >= dz=0.25 branch.
        assertEquals(14.25f, assertNotNull(terrain.worldHeightAt(2.5f, -4.5f)), 1e-5f)
        assertNull(terrain.worldHeightAt(-1.1f, -1f))
        assertNull(terrain.worldHeightAt(7f, -1f))
        assertNull(terrain.worldHeightAt(Float.NaN, 0f))

        val checkpoints = track.orderedCheckpoints
        assertEquals(listOf("cp-0", "cp-1"), checkpoints.map { it.id })
        assertEquals(listOf(0, 1), checkpoints.map { it.order })
        assertEquals(6.5f, (checkpoints[0].trigger as RaceCheckpointTrigger.Sphere).radius, 1e-6f)
        assertEquals(3.0f, (checkpoints[1].trigger as RaceCheckpointTrigger.Sphere).radius, 1e-6f)
        assertTrue(checkpoints[0].contains(checkpoints[0].position))
        assertFalse(checkpoints[0].contains(org.oncraft.physics.jolt.Vec3(100f, 0f, 0f)))

        val obstacles = track.obstacles
        assertEquals(2, obstacles.size)
        assertEquals(0.7f, obstacles[0].friction, 1e-6f)
        assertEquals(0.5f, obstacles[1].friction, 1e-6f)
        assertEquals(3f, obstacles[0].halfExtents.z, 1e-6f)
        assertNull(track.roadMesh)
    }

    @Test
    fun `loader ignores unknown fields and defaults optional terrain offsets`(@TempDir temp: Path) {
        val heights = FloatArray(16) { 2f }
        writeHeightmap(temp.resolve("h.bin"), heights)
        val trackJson = temp.resolve("track.json")
        Files.writeString(
            trackJson,
            """
            {
              "format": "oncraft.race-track",
              "version": 1,
              "name": "minimal",
              "extra": {"ignored": true},
              "start": {"position": [1, 2, 3], "rotation": [0, 0, 0, 2]},
              "terrain": {
                "heightmap": "h.bin",
                "sampleCount": 4,
                "triSize": 10,
                "ofsIgnore": 5
              },
              "checkpoints": [
                {"id": "only", "position": [1, 2, 3], "radius": 2, "note": "ignored"}
              ]
            }
            """.trimIndent(),
        )

        val loaded = RaceTrackPackageLoader.read(trackJson.toString())
        assertNull(loaded.worldModelPath)
        val terrain = assertNotNull(loaded.track.terrain)
        // World grid spans -n*tri/2 .. n*tri/2 - tri: 4 samples at 10 m cover -20..10.
        assertEquals(-20f, terrain.offset.x, 1e-6f)
        assertEquals(-20f, terrain.offset.z, 1e-6f)
        assertEquals(1f, loaded.track.startPose.rotation.w, 1e-6f)
        assertEquals(0f, loaded.track.startPose.rotation.x, 0f)
        assertTrue(loaded.track.obstacles.isEmpty())
        assertEquals(1, loaded.track.orderedCheckpoints.size)
    }

    @Test
    fun `parser registers track package and sibling world model`(@TempDir temp: Path) {
        val trackJson = writeValidPackage(temp, worldModel = true)
        val worldPath = temp.resolve("world.glb").toAbsolutePath().normalize().toString()

        val fromCli = RaceModelConfigParser.parse(listOf("--track", trackJson.toString())) { null }
        assertFalse(fromCli.isEmpty)
        assertEquals(trackJson.toString(), fromCli.track?.sourcePath)
        assertEquals("loaded-test", fromCli.track?.track?.name)
        assertEquals(worldPath, fromCli.world.model)
        assertTrue(fromCli.world.isConfigured)
        assertEquals(
            listOf(RaceModelRegistration(RaceModelIds.WORLD, worldPath)),
            fromCli.registrations(),
        )
        assertEquals(
            listOf("--model", "world=$worldPath"),
            fromCli.nativeModelArguments(),
        )

        val fromProperty = RaceModelConfigParser.parse(emptyList()) { name ->
            if (name == RaceTrackProperties.PATH) trackJson.toString() else null
        }
        assertEquals(trackJson.toString(), fromProperty.track?.sourcePath)
        assertEquals(worldPath, fromProperty.world.model)

        val explicitWorld = RaceModelConfigParser.parse(
            listOf(
                "--track=${trackJson}",
                "--world-model",
                "explicit.ocpk",
                "--world-position=1,2,3",
            ),
        ) { null }
        assertEquals("explicit.ocpk", explicitWorld.world.model)
        assertEquals(RaceWorldVector3(1.0, 2.0, 3.0), explicitWorld.world.position)
        assertEquals(trackJson.toString(), explicitWorld.track?.sourcePath)

        val placementOnly = RaceModelConfigParser.parse(
            listOf("--track", trackJson.toString(), "--world-yaw", "90"),
        ) { null }
        assertEquals(worldPath, placementOnly.world.model)
        assertEquals(90.0, placementOnly.world.yawDegrees)

        val badArgs = listOf(
            listOf("--track"),
            listOf("--track", "   "),
            listOf("--track", temp.resolve("missing.json").toString()),
            listOf("--track", trackJson.toString(), "--track", trackJson.toString()),
        )
        for (args in badArgs) {
            assertFailsWith<RaceModelConfigException>("expected rejection for: $args") {
                RaceModelConfigParser.parse(args) { null }
            }
        }
    }

    @Test
    fun `loader rejects malformed packages and heightmaps`(@TempDir temp: Path) {
        val valid = validPackageJson(
            obstacles = """[{"center": [0, 5, 0], "halfExtents": [1.0, 2.0, 3.0], "friction": 0.7}]""",
        )
        val trackJson = temp.resolve("track.json")
        writeHeightmap(temp.resolve("terrain.bin"), FloatArray(25))
        Files.writeString(trackJson, valid)
        assertNotNull(RaceTrackPackageLoader.read(trackJson.toString()).track.terrain)

        val tracker = temp.resolve("terrain.bin")
        val badJsons = listOf(
            "[]",
            "{",
            valid + " trailing",
            valid.replace("\"oncraft.race-track\"", "\"other\""),
            valid.replace("\"version\": 1", "\"version\": 2"),
            valid.replace("\"version\": 1", "\"version\": \"1\""),
            valid.replace("\"name\": \"AlnTest\"", "\"name\": \" \""),
            valid.replace("\"sampleCount\": 5", "\"sampleCount\": 3"),
            valid.replace("\"sampleCount\": 5", "\"sampleCount\": 5.5"),
            valid.replace("\"triSize\": 2.0", "\"triSize\": 0"),
            valid.replace("\"triSize\": 2.0", "\"triSize\": \"2.0\""),
            valid.replace("\"radius\": 6.5", "\"radius\": 0"),
            valid.replace("\"radius\": 6.5", "\"radius\": -1"),
            valid.replace("\"cp-1\"", "\"cp-0\""),
            valid.replace("\"position\": [1.5, 18.75, -3.5]", "\"position\": [1.5, 18.75]"),
            valid.replace("\"rotation\": [0, 0.70710678, 0, 0.70710678]", "\"rotation\": [0, 0, 0, 0]"),
            valid.replace("\"halfExtents\": [1.0, 2.0, 3.0]", "\"halfExtents\": [1.0, 0, 3.0]"),
            valid.replace("\"friction\": 0.7", "\"friction\": -0.1"),
            valid.replace("\"checkpoints\": [", "\"checkpoints\": [], \"ignoredCheckpoints\": ["),
        )
        for (json in badJsons) {
            assertFailsWith<RaceModelConfigException>("expected rejection for: $json") {
                RaceTrackPackageLoader.parse(json, trackJson)
            }
        }

        // Truncated heightmap and non-finite samples are rejected.
        Files.write(tracker, ByteArray(24))
        assertFailsWith<RaceModelConfigException> {
            RaceTrackPackageLoader.read(trackJson.toString())
        }
        val nanHeights = FloatArray(25).also { it[7] = Float.NaN }
        writeHeightmap(tracker, nanHeights)
        assertFailsWith<RaceModelConfigException> {
            RaceTrackPackageLoader.read(trackJson.toString())
        }
        // Missing heightmap file.
        Files.delete(tracker)
        assertFailsWith<RaceModelConfigException> {
            RaceTrackPackageLoader.read(trackJson.toString())
        }
    }

    @Test
    fun `terrain track runs on heightfield hides arena placeholders and uses real checkpoints`(@TempDir temp: Path) {
        assumeJolt()
        val trackJson = writeValidPackage(
            temp,
            heights = FloatArray(16) { 10f },
            sampleCount = 4,
            triSize = 50f,
            startPosition = "[0, 11.15, 0]",
            checkpoints = """[{"id": "cp-0", "position": [5, 10.5, -5], "radius": 1.5}]""",
            worldModel = true,
        )
        val config = RaceModelConfigParser.parse(listOf("--track", trackJson.toString())) { null }
        val loaded = assertNotNull(config.track)
        val worldPath = temp.resolve("world.glb").toAbsolutePath().normalize().toString()
        assertEquals(worldPath, config.world.model)

        RaceDemoSimulation(
            track = loaded.track,
            botCount = 1,
            modelConfig = config,
            skinnedEnabled = false,
        ).use { simulation ->
            val initial = simulation.initialSnapshot()
            val ids = initial.entities.map { it.id }
            assertFalse(ids.contains("ground"))
            assertFalse(ids.any { it.startsWith("wall-") })
            assertTrue(ids.contains("checkpoint-cp-0"))
            val checkpoint = assertNotNull(initial.entities.find { it.id == "checkpoint-cp-0" })
            assertEquals(5.0, checkpoint.position.x, 1e-4)
            assertEquals(10.5, checkpoint.position.y, 1e-4)
            assertEquals(-5.0, checkpoint.position.z, 1e-4)
            assertEquals(0.8, checkpoint.scale.x, 1e-4)
            assertEquals(6.0, checkpoint.scale.y, 1e-4)
            assertEquals(0.8, checkpoint.scale.z, 1e-4)
            assertEquals(
                listOf(RaceWorldConfig.WORLD_INSTANCE_ID),
                initial.modelInstances.map { it.id },
            )
            assertEquals(
                RaceModelIds.WORLD,
                assertNotNull(initial.modelInstances.find { it.id == RaceWorldConfig.WORLD_INSTANCE_ID }).modelId,
            )
            val botStart = assertNotNull(initial.entities.find { it.id == "bot-1" })
            assertEquals(11.15, botStart.position.y, 0.05)

            repeat(120) { simulation.stepTick() }
            val car = simulation.currentRaceSnapshot().carTransform.position
            assertTrue(car.y > 10.3f, "car should rest on the 10 m terrain, got y=${car.y}")
            assertTrue(car.y < 13.5f, "car should not float above terrain, got y=${car.y}")
            val bot = assertNotNull(
                simulation.botRaceSnapshots()["bot-1"],
            ).carTransform.position
            assertTrue(bot.y > 10.3f, "bot should rest on the 10 m terrain, got y=${bot.y}")
        }
    }

    @Test
    fun `loader reads road mesh and keeps the car on an elevated road above flat terrain`(@TempDir temp: Path) {
        assumeJolt()
        writeHeightmap(temp.resolve("terrain.bin"), FloatArray(16) { 0f })
        writeRoadMesh(
            temp.resolve("road.bin"),
            vertices = floatArrayOf(
                -10f, 5f, -10f,
                10f, 5f, -10f,
                10f, 5f, 10f,
                -10f, 5f, 10f,
            ),
            indices = intArrayOf(0, 2, 1, 0, 3, 2),
        )
        val trackJson = temp.resolve("track.json")
        Files.writeString(
            trackJson,
            validPackageJson(
                sampleCount = 4,
                triSize = 50f,
                checkpoints = """[{"id": "cp-0", "position": [0, 5.5, 0], "radius": 20}]""",
            ).replace(
                "\"checkpoints\":",
                "\"road\": {\"mesh\": \"road.bin\", \"friction\": 0.8},\n  \"checkpoints\":",
            ),
        )
        val loaded = RaceTrackPackageLoader.read(trackJson.toString())
        val track = loaded.track
        val roadMesh = assertNotNull(track.roadMesh)
        assertEquals(4, roadMesh.vertexCount)
        assertEquals(2, roadMesh.triangleCount)
        assertEquals(0.8f, track.roadFriction, 1e-6f)

        val elevatedTrack = track.copy(
            startPose = org.oncraft.physics.jolt.PhysicsTransform3(
                org.oncraft.physics.jolt.Vec3(0f, 6.15f, 0f),
            ),
        )
        RaceDemoSimulation(track = elevatedTrack, skinnedEnabled = false).use { simulation ->
            repeat(150) { simulation.stepTick() }
            val y = simulation.currentRaceSnapshot().carTransform.position.y
            assertTrue(y > 5.8f, "car should rest on the 5 m road mesh, got y=$y")
            assertTrue(y < 6.8f, "car should not float above the road mesh, got y=$y")
        }
    }

    @Test
    fun `loader rejects malformed road meshes`(@TempDir temp: Path) {
        writeHeightmap(temp.resolve("terrain.bin"), FloatArray(16) { 0f })
        val trackJson = temp.resolve("track.json")
        val base = validPackageJson(
            sampleCount = 4,
            triSize = 50f,
            checkpoints = """[{"id": "cp-0", "position": [0, 5.5, 0], "radius": 20}]""",
        )
        val roadJson = base.replace(
            "\"checkpoints\":",
            "\"road\": {\"mesh\": \"road.bin\", \"friction\": 0.8},\n  \"checkpoints\":",
        )
        Files.writeString(trackJson, roadJson)

        // Missing mesh file.
        assertFailsWith<RaceModelConfigException> {
            RaceTrackPackageLoader.read(trackJson.toString())
        }

        // Valid file for baseline.
        val validBytes = encodeRoadMesh(
            floatArrayOf(-1f, 0f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, -1f, 0f, 1f),
            intArrayOf(0, 2, 1, 0, 3, 2),
        )
        Files.write(temp.resolve("road.bin"), validBytes)
        assertNotNull(RaceTrackPackageLoader.read(trackJson.toString()).track.roadMesh)

        // Malformed JSON shapes.
        val badJsons = listOf(
            roadJson.replace("\"road\": {\"mesh\": \"road.bin\", \"friction\": 0.8}", "\"road\": []"),
            roadJson.replace("\"mesh\": \"road.bin\"", "\"mesh\": \" \""),
            roadJson.replace("\"friction\": 0.8", "\"friction\": -0.5"),
            roadJson.replace("\"friction\": 0.8", "\"friction\": \"0.8\""),
            roadJson.replace("\"mesh\": \"road.bin\"", "\"mesh\": \"missing.bin\""),
        )
        for (json in badJsons) {
            assertFailsWith<RaceModelConfigException>("expected rejection for: $json") {
                RaceTrackPackageLoader.parse(json, trackJson)
            }
        }

        // Malformed binary headers and payloads.
        val good = validBytes
        val badFiles = listOf(
            good.copyOf(8),
            "NOPE".toByteArray() + good.copyOfRange(4, good.size),
            good.copyOf().also { it[4] = 2 },
            good.copyOf().also { it[8] = 2 },
            good.copyOf(good.size - 4),
            encodeRoadMesh(
                floatArrayOf(-1f, 0f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, -1f, 0f, 1f),
                intArrayOf(0, 2, 9, 0, 3, 2),
            ),
            encodeRoadMesh(
                floatArrayOf(-1f, Float.NaN, -1f, 1f, 0f, -1f, 1f, 0f, 1f, -1f, 0f, 1f),
                intArrayOf(0, 2, 1, 0, 3, 2),
            ),
        )
        for ((index, bytes) in badFiles.withIndex()) {
            Files.write(temp.resolve("road.bin"), bytes)
            assertFailsWith<RaceModelConfigException>("expected mesh rejection #$index") {
                RaceTrackPackageLoader.read(trackJson.toString())
            }
        }
    }

    @Test
    fun `terrain track without world model still hides flat arena placeholders`(@TempDir temp: Path) {
        assumeJolt()
        val trackJson = writeValidPackage(
            temp,
            heights = FloatArray(16) { 5f },
            sampleCount = 4,
            triSize = 50f,
            startPosition = "[0, 6.15, 0]",
            checkpoints = """[{"id": "cp-0", "position": [0, 5.5, 0], "radius": 20}]""",
            worldModel = false,
        )
        val loaded = RaceTrackPackageLoader.read(trackJson.toString())
        assertNull(loaded.worldModelPath)

        RaceDemoSimulation(track = loaded.track, skinnedEnabled = false).use { simulation ->
            val initial = simulation.initialSnapshot()
            val ids = initial.entities.map { it.id }
            assertFalse(ids.contains("ground"))
            assertFalse(ids.any { it.startsWith("wall-") })
            assertTrue(ids.contains("checkpoint-cp-0"))
            assertTrue(initial.modelInstances.isEmpty())
            repeat(90) { simulation.stepTick() }
            val y = simulation.currentRaceSnapshot().carTransform.position.y
            assertTrue(y > 5.3f, "car should rest on the 5 m terrain, got y=$y")
        }
    }

    private fun writeHeightmap(path: Path, heights: FloatArray) {
        val buffer = ByteBuffer.allocate(heights.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asFloatBuffer().put(heights)
        Files.write(path, buffer.array())
    }

    private fun encodeRoadMesh(vertices: FloatArray, indices: IntArray): ByteArray {
        val buffer = ByteBuffer
            .allocate(16 + vertices.size * 4 + indices.size * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("OCRM".toByteArray(Charsets.US_ASCII))
        buffer.putInt(1)
        buffer.putInt(vertices.size / 3)
        buffer.putInt(indices.size / 3)
        buffer.asFloatBuffer().put(vertices)
        buffer.position(16 + vertices.size * 4)
        buffer.asIntBuffer().put(indices)
        return buffer.array()
    }

    private fun writeRoadMesh(path: Path, vertices: FloatArray, indices: IntArray) {
        Files.write(path, encodeRoadMesh(vertices, indices))
    }

    private fun writeValidPackage(
        dir: Path,
        heights: FloatArray = FloatArray(25),
        sampleCount: Int = 5,
        triSize: Float = 2f,
        startPosition: String = "[1.5, 18.75, -3.5]",
        checkpoints: String = """[{"id": "cp-0", "position": [1.5, 18.75, -3.5], "radius": 6.5}]""",
        worldModel: Boolean = false,
    ): Path {
        writeHeightmap(dir.resolve("terrain.bin"), heights)
        if (worldModel) {
            Files.writeString(dir.resolve("world.glb"), "glb-placeholder")
        }
        val trackJson = dir.resolve("track.json")
        Files.writeString(
            trackJson,
            """
            {
              "format": "oncraft.race-track",
              "version": 1,
              "name": "loaded-test",
              "start": {
                "position": $startPosition,
                "rotation": [0, 0.70710678, 0, 0.70710678]
              },
              "terrain": {
                "heightmap": "terrain.bin",
                "sampleCount": $sampleCount,
                "triSize": $triSize,
                "offsetX": 4,
                "offsetZ": -2
              },
              "checkpoints": $checkpoints
            }
            """.trimIndent(),
        )
        return trackJson
    }

    private fun validPackageJson(
        heightmap: String = "terrain.bin",
        sampleCount: Int = 5,
        triSize: Float = 2f,
        checkpoints: String = """
            [
              {"id": "cp-0", "position": [1.5, 18.75, -3.5], "radius": 6.5},
              {"id": "cp-1", "position": [2.5, 14.25, -4.5], "radius": 3.0}
            ]
        """.trimIndent(),
        obstacles: String? = null,
    ): String {
        val obstacleBlock = if (obstacles == null) "" else ",\n  \"obstacles\": $obstacles"
        return """
            {
              "format": "oncraft.race-track",
              "version": 1,
              "name": "AlnTest",
              "start": {
                "position": [1.5, 18.75, -3.5],
                "rotation": [0, 0.70710678, 0, 0.70710678]
              },
              "terrain": {
                "heightmap": "$heightmap",
                "sampleCount": $sampleCount,
                "triSize": $triSize,
                "offsetX": 4,
                "offsetZ": -2
              },
              "checkpoints": $checkpoints$obstacleBlock
            }
        """.trimIndent()
    }

    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }
}
