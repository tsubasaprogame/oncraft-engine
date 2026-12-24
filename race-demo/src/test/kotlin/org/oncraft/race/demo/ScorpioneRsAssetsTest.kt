package org.oncraft.race.demo

import com.fasterxml.jackson.databind.ObjectMapper
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltDriveMode
import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.Vec3

/**
 * Validates the generated "Scorpione RS" car package under
 * `race-assets/cars/scorpione_rs/`: the manifest drives race-demo model geometry,
 * the `oncraft.race-car` v1 spec parses through the runtime loader, every
 * exported GLB body contains all declared part nodes, and the explicit
 * `oncraft.body-mounts` v1 table covers every replaceable mount on `body_shell`.
 */
class ScorpioneRsAssetsTest {
    private val carDir: Path = repoRoot().resolve("race-assets/cars/scorpione_rs")
    private val specPath: Path = carDir.resolve("scorpione_rs.race-car.json")

    @Test
    fun `shipped scorpione rs manifest drives race demo model geometry`() {
        val manifest = RaceTruckManifestLoader.read(carDir.resolve("truck_manifest.json").toString())
        assertEquals(4, manifest.wheels.size)
        assertEquals(listOf(-0.815, 0.815, -0.815, 0.815), manifest.wheels.map { it.center.x })
        assertEquals(listOf(-1.2, -1.2, 1.26, 1.26), manifest.wheels.map { it.center.z })
        assertEquals(listOf(true, true, false, false), manifest.wheels.map { it.steered })
        assertTrue(manifest.wheels.all { abs(it.center.y - 0.335) < 1e-9 })

        val modelConfig = RaceModelConfig(
            body = carDir.resolve("body_rosso_furia.glb").toString(),
            wheel = carDir.resolve("wheel.glb").toString(),
            manifest = manifest,
        )
        val vehicleConfig = JoltVehicleConfig()
        val pose = RaceCarPose(
            position = Vec3(0f, 0f, 0f),
            rotation = EulerYXZ(0.0, 0.0, 0.0),
            forward = Vec3(0f, 0f, 1f),
            speed = 0f,
        )
        val instances = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = modelConfig,
            pose = pose,
            appliedSteer = 0f,
            wheelSpinRadians = List(manifest.wheels.size) { 0.0 },
        )
        assertEquals(
            listOf("truck-body", "truck-wheel-0", "truck-wheel-1", "truck-wheel-2", "truck-wheel-3"),
            instances.map { it.id },
        )
        assertEquals(RaceModelIds.TRUCK_BODY, instances.first().modelId)
        assertTrue(instances.drop(1).all { it.modelId == RaceModelIds.TRUCK_WHEEL })
        val radii = RaceTruckModelGeometry.wheelSpinRadii(vehicleConfig, modelConfig)
        assertEquals(4, radii.size)
        assertTrue(radii.all { abs(it - 0.335) < 1e-9 })
    }

    @Test
    fun `scorpione rs spec loads physics liveries parts and damage stages`() {
        val spec = RaceCarSpecLoader.read(specPath.toString())

        assertEquals("scorpione_rs", spec.id)
        assertEquals("Scorpione RS", spec.name)
        assertEquals("rally", spec.carClass)
        assertEquals(1060f, spec.physics.massKg)
        assertEquals(2.46f, spec.physics.wheelbaseM)
        assertEquals(1.63f, spec.physics.trackWidthM)
        assertEquals(0.335f, spec.physics.wheelRadiusM)
        assertEquals(0.285f, spec.physics.wheelWidthM)
        assertEquals(JoltDriveMode.REAR_WHEEL_DRIVE, spec.physics.driveMode)
        assertEquals("truck_manifest.json", spec.manifest)
        assertEquals("wheel.glb", spec.wheelModel)
        assertEquals("body_mounts.json", spec.mounts)
        assertEquals("rosso_furia", spec.defaultLivery)

        assertEquals(
            listOf("rosso_furia", "blu_corsa", "giallo_sole", "bianco_neve"),
            spec.liveries.map { it.id },
        )
        assertEquals(32, spec.parts.size)
        assertTrue(spec.parts.all { it.id == it.node })
        assertEquals(spec.parts.size, spec.parts.map { it.id }.toSet().size)
        val detachable = spec.parts.filter { it.detachable }.map { it.id }.toSet()
        assertTrue(
            detachable.containsAll(
                listOf(
                    "door_fl", "door_fr", "hood", "engine_cover", "rear_louvers", "engine",
                    "bumper_front", "bumper_rear", "spoiler", "fender_fl", "fender_fr",
                    "fender_rl", "fender_rr", "rocker_l", "rocker_r", "glass_windshield",
                    "glass_rear", "glass_side_l", "glass_side_r", "mirror_l", "mirror_r",
                ),
            ),
        )
        val engine = spec.parts.single { it.id == "engine" }
        assertEquals(245f, engine.massKg)
        assertEquals("engine", engine.kind)
        val shell = spec.parts.single { it.id == "body_shell" }
        assertTrue(!shell.detachable && shell.kind == "structural")

        val livery = spec.livery("giallo_sole")
        assertEquals("body_giallo_sole.glb", livery.bodyModel)
        assertEquals("body_giallo_sole_damaged.glb", livery.bodyModelDamaged)
        assertEquals("body_giallo_sole.glb", spec.bodyModelFor(livery, 0.8f))
        assertEquals("body_giallo_sole_damaged.glb", spec.bodyModelFor(livery, 0.2f))
        assertEquals("body_giallo_sole.glb", spec.bodyModelFor(livery, 0.5f))
    }

    @Test
    fun `scorpione rs glb bodies contain every declared part node`() {
        val spec = RaceCarSpecLoader.read(specPath.toString())
        val partNodes = spec.parts.map { it.node }.toSet()
        for (livery in spec.liveries) {
            for (file in listOf(livery.bodyModel, livery.bodyModelDamaged)) {
                val path = carDir.resolve(file)
                val nodes = glbNodeNames(path)
                assertTrue(
                    nodes.containsAll(partNodes),
                    "$file is missing part nodes ${(partNodes - nodes).sorted()}",
                )
            }
        }
        assertTrue(glbNodeNames(carDir.resolve(spec.wheelModel)).contains("wheel"))
    }

    @Test
    fun `scorpione rs body mounts table covers every replaceable part on body shell`() {
        val spec = RaceCarSpecLoader.read(specPath.toString())
        val root = ObjectMapper().readTree(carDir.resolve("body_mounts.json").toFile())
        assertEquals("oncraft.body-mounts", root.get("schema").asText())
        assertEquals(1, root.get("version").asInt())
        assertEquals("scorpione_rs", root.get("carId").asText())
        assertEquals("body_shell", root.get("bodyPart").asText())
        assertEquals("+Y", root.get("authoringFrame").get("forward").asText())
        assertEquals("+Z", root.get("authoringFrame").get("up").asText())
        assertEquals("-Z", root.get("modelFrame").get("forward").asText())
        assertEquals("+Y", root.get("modelFrame").get("up").asText())

        val mounts = root.get("mounts")
        val keys = mounts.fieldNames().asSequence().toSet()
        for (part in spec.parts.filter { it.detachable }) {
            assertTrue(mounts.has(part.id), "missing mount for ${part.id}")
            val mount = mounts.get(part.id)
            assertEquals(part.id, mount.get("part").asText())
            assertEquals(part.kind, mount.get("kind").asText())
            for (field in listOf("anchor", "pivot", "normal")) {
                val v = mount.get(field)
                assertTrue(v != null && v.isArray && v.size() == 3, "${part.id}.$field must be a 3-vector")
                assertTrue((0..2).all { v.get(it).isNumber }, "${part.id}.$field must be numeric")
            }
            val n = mount.get("normal")
            val len = kotlin.math.sqrt((0..2).sumOf { n.get(it).asDouble() * n.get(it).asDouble() })
            assertTrue(abs(len - 1.0) < 1e-6, "${part.id}.normal must be unit length")
        }
        for (key in listOf("body_shell", "engine", "underbody", "cabin_frame", "interior")) {
            assertTrue(keys.contains(key), "missing structural mount $key")
        }
        val wheelKeys = keys.filter { it.startsWith("wheel_") }
        assertEquals(setOf("wheel_fl", "wheel_fr", "wheel_rl", "wheel_rr"), wheelKeys.toSet())
        assertEquals(0.815, mounts.get("wheel_fr").get("anchor").get(0).asDouble(), 1e-9)
        assertEquals(1.2, mounts.get("wheel_fr").get("anchor").get(1).asDouble(), 1e-9)
        assertEquals(0.335, mounts.get("wheel_fr").get("anchor").get(2).asDouble(), 1e-9)
        assertEquals(-1.26, mounts.get("wheel_rl").get("anchor").get(1).asDouble(), 1e-9)
        assertTrue(mounts.get("wheel_fr").get("steered").asBoolean())
        assertTrue(!mounts.get("wheel_rl").get("steered").asBoolean())
        assertTrue(mounts.get("door_fl").get("points").size() == 3)
        assertTrue(mounts.get("bumper_front").get("points").size() == 4)
    }

    private fun glbNodeNames(file: Path): Set<String> {
        val bytes = Files.readAllBytes(file)
        assertTrue(bytes.size > 20, "truncated GLB: ${file.fileName}")
        assertEquals("glTF", String(bytes, 0, 4, Charsets.US_ASCII), "not a GLB: ${file.fileName}")
        val jsonLength = ByteBuffer.wrap(bytes, 12, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals("JSON", String(bytes, 16, 4, Charsets.US_ASCII), "missing JSON chunk: ${file.fileName}")
        val root = ObjectMapper().readTree(String(bytes, 20, jsonLength, Charsets.UTF_8))
        return root.get("nodes").map { it.get("name").asText() }.toSet()
    }

    private fun repoRoot(): Path {
        var dir: Path? = Path.of("").toAbsolutePath()
        while (dir != null) {
            if (Files.isDirectory(dir.resolve("race-assets/cars/scorpione_rs"))) {
                return dir
            }
            dir = dir.parent
        }
        error("cannot locate race-assets/cars/scorpione_rs from ${Path.of("").toAbsolutePath()}")
    }
}
