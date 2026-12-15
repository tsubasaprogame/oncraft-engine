package org.oncraft.race.demo

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.Vec3
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Validates the generated "Derby Banger" car package under
 * `race-assets/cars/derby_banger/` against the runtime manifest loader and
 * race-demo model geometry, and checks that the `oncraft.race-car` v1 spec
 * references the exported GLB liveries/damage variants that exist on disk.
 */
class RaceCarAssetsTest {
    private val carDir: Path = repoRoot().resolve("race-assets/cars/derby_banger")

    @Test
    fun `shipped derby banger manifest drives race demo model geometry`() {
        val manifest = RaceTruckManifestLoader.read(carDir.resolve("truck_manifest.json").toString())
        assertEquals(4, manifest.wheels.size)
        assertEquals(listOf(-0.85, 0.85, -0.85, 0.85), manifest.wheels.map { it.center.x })
        assertEquals(listOf(-1.45, -1.45, 1.45, 1.45), manifest.wheels.map { it.center.z })
        assertEquals(listOf(true, true, false, false), manifest.wheels.map { it.steered })
        assertTrue(manifest.wheels.all { abs(it.center.y - 0.35) < 1e-9 })

        val modelConfig = RaceModelConfig(
            body = carDir.resolve("body_rusty_rooster.glb").toString(),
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
        assertTrue(radii.all { abs(it - 0.35) < 1e-9 })
    }

    @Test
    fun `race car v1 spec references exported liveries and damage models`() {
        val specPath = carDir.resolve("derby_banger.race-car.json")
        val spec = ObjectMapper().readTree(Files.readString(specPath))
        assertEquals("oncraft.race-car", spec.get("schema").asText())
        assertEquals(1, spec.get("version").asInt())
        assertEquals("derby_banger", spec.get("id").asText())

        val visual = spec.get("visual")
        assertEquals("truck_manifest.json", visual.get("manifest").asText())
        assertTrue(Files.isRegularFile(carDir.resolve(visual.get("wheelModel").asText())))
        val liveries = visual.get("liveries")
        assertEquals(5, liveries.size())
        assertEquals(5, liveries.map { it.get("id").asText() }.toSet().size)
        for (livery in liveries) {
            for (field in listOf("bodyModel", "bodyModelDamaged")) {
                val file = carDir.resolve(livery.get(field).asText())
                assertTrue(Files.isRegularFile(file), "missing ${file.fileName}")
                assertGlbMagic(file)
            }
        }
        assertGlbMagic(carDir.resolve(visual.get("wheelModel").asText()))

        val parts = visual.get("parts").map { it.get("id").asText() }.toSet()
        assertTrue(parts.containsAll(listOf("body_shell", "hood", "door_fl", "bumper_front", "fender_fl")))
        val stages = spec.get("damage").get("stages")
        assertEquals(listOf("clean", "damaged"), stages.map { it.get("id").asText() })
        assertTrue(stages[1].get("modelField").asText() == "bodyModelDamaged")
    }

    private fun assertGlbMagic(file: Path) {
        val magic = Files.newInputStream(file).use { it.readNBytes(4) }
        assertEquals("glTF", String(magic, Charsets.US_ASCII), "not a GLB: ${file.fileName}")
    }

    private fun repoRoot(): Path {
        var dir: Path? = Path.of("").toAbsolutePath()
        while (dir != null) {
            if (Files.isDirectory(dir.resolve("race-assets/cars/derby_banger"))) {
                return dir
            }
            dir = dir.parent
        }
        error("cannot locate race-assets/cars/derby_banger from ${Path.of("").toAbsolutePath()}")
    }
}
