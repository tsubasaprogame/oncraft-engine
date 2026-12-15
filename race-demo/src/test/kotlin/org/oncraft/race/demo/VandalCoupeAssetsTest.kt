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
 * Validates the generated "Vandal Coupe" car package under
 * `race-assets/cars/vandal_coupe/`: the manifest drives race-demo model geometry,
 * the `oncraft.race-car` v1 spec parses through the runtime loader, and every
 * exported GLB body contains all declared part nodes.
 */
class VandalCoupeAssetsTest {
    private val carDir: Path = repoRoot().resolve("race-assets/cars/vandal_coupe")
    private val specPath: Path = carDir.resolve("vandal_coupe.race-car.json")

    @Test
    fun `shipped vandal coupe manifest drives race demo model geometry`() {
        val manifest = RaceTruckManifestLoader.read(carDir.resolve("truck_manifest.json").toString())
        assertEquals(4, manifest.wheels.size)
        assertEquals(listOf(-0.81, 0.81, -0.81, 0.81), manifest.wheels.map { it.center.x })
        assertEquals(listOf(-1.36, -1.36, 1.34, 1.34), manifest.wheels.map { it.center.z })
        assertEquals(listOf(true, true, false, false), manifest.wheels.map { it.steered })
        assertTrue(manifest.wheels.all { abs(it.center.y - 0.335) < 1e-9 })

        val modelConfig = RaceModelConfig(
            body = carDir.resolve("body_sunset_rebel.glb").toString(),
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
    fun `vandal coupe spec loads physics liveries parts and damage stages`() {
        val spec = RaceCarSpecLoader.read(specPath.toString())

        assertEquals("vandal_coupe", spec.id)
        assertEquals("Vandal Coupe", spec.name)
        assertEquals("muscle", spec.carClass)
        assertEquals(1120f, spec.physics.massKg)
        assertEquals(2.7f, spec.physics.wheelbaseM)
        assertEquals(1.62f, spec.physics.trackWidthM)
        assertEquals(0.335f, spec.physics.wheelRadiusM)
        assertEquals(0.27f, spec.physics.wheelWidthM)
        assertEquals(JoltDriveMode.REAR_WHEEL_DRIVE, spec.physics.driveMode)
        assertEquals("truck_manifest.json", spec.manifest)
        assertEquals("wheel.glb", spec.wheelModel)
        assertEquals("sunset_rebel", spec.defaultLivery)

        assertEquals(
            listOf("sunset_rebel", "midnight_viper", "toxic_fury", "crimson_widow"),
            spec.liveries.map { it.id },
        )
        assertEquals(31, spec.parts.size)
        assertTrue(spec.parts.all { it.id == it.node })
        val detachable = spec.parts.filter { it.detachable }.map { it.id }.toSet()
        assertTrue(
            detachable.containsAll(
                listOf("door_fl", "door_fr", "hood", "trunk", "engine", "bumper_front", "bumper_rear"),
            ),
        )
        val engine = spec.parts.single { it.id == "engine" }
        assertEquals(230f, engine.massKg)
        assertEquals("engine", engine.kind)

        val livery = spec.livery("toxic_fury")
        assertEquals("body_toxic_fury.glb", livery.bodyModel)
        assertEquals("body_toxic_fury_damaged.glb", livery.bodyModelDamaged)
        assertEquals("body_toxic_fury.glb", spec.bodyModelFor(livery, 0.8f))
        assertEquals("body_toxic_fury_damaged.glb", spec.bodyModelFor(livery, 0.2f))
        assertEquals("body_toxic_fury.glb", spec.bodyModelFor(livery, 0.5f))
    }

    @Test
    fun `vandal coupe glb bodies contain every declared part node`() {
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
            if (Files.isDirectory(dir.resolve("race-assets/cars/vandal_coupe"))) {
                return dir
            }
            dir = dir.parent
        }
        error("cannot locate race-assets/cars/vandal_coupe from ${Path.of("").toAbsolutePath()}")
    }
}
