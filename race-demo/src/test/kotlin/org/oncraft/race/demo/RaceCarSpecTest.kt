package org.oncraft.race.demo

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.physics.jolt.JoltDriveMode
import org.oncraft.physics.jolt.JoltVehicleChassis
import org.oncraft.physics.jolt.Vec3

class RaceCarSpecTest {
    private val carDir: Path = repoRoot().resolve("race-assets/cars/derby_banger")
    private val specPath: Path = carDir.resolve("derby_banger.race-car.json")

    @Test
    fun `shipped derby banger spec loads physics liveries parts and damage stages`() {
        val spec = RaceCarSpecLoader.read(specPath.toString())

        assertEquals("derby_banger", spec.id)
        assertEquals("Derby Banger", spec.name)
        assertEquals("derby", spec.carClass)
        assertEquals(1200f, spec.physics.massKg)
        assertEquals(listOf(0.9f, 0.35f, 1.9f), spec.physics.chassisHalfExtents)
        assertEquals(2.9f, spec.physics.wheelbaseM)
        assertEquals(1.7f, spec.physics.trackWidthM)
        assertEquals(0.35f, spec.physics.wheelRadiusM)
        assertEquals(0.215f, spec.physics.wheelWidthM)
        assertEquals(JoltDriveMode.REAR_WHEEL_DRIVE, spec.physics.driveMode)
        assertEquals(180f, spec.damage.defaultImpactThresholdJ)

        assertEquals(5, spec.liveries.size)
        assertEquals("rusty_rooster", spec.defaultLivery)
        val default = spec.livery()
        assertEquals("rusty_rooster", default.id)
        assertTrue(spec.parts.any { it.id == "hood" && it.detachable })
        assertTrue(spec.parts.any { it.id == "body_shell" && !it.detachable })
        assertEquals(listOf("clean", "damaged"), spec.damageStages.map { it.id })

        assertEquals("body_rusty_rooster.glb", spec.bodyModelFor(default, 1f))
        assertEquals("body_rusty_rooster.glb", spec.bodyModelFor(default, 0.5f))
        assertEquals("body_rusty_rooster_damaged.glb", spec.bodyModelFor(default, 0.49f))
        assertEquals("body_rusty_rooster_damaged.glb", spec.bodyModelFor(default, 0f))
        assertEquals("clean", spec.damageStageFor(0.5f).id)
        assertEquals("damaged", spec.damageStageFor(0.49f).id)
        assertEquals(
            "body_copperhead_damaged.glb",
            spec.bodyModelFor(spec.livery("copperhead"), 0.1f),
        )

        assertTrue(Path.of(spec.resolvePath(spec.manifest)).isAbsolute)
        assertTrue(Files.isRegularFile(Path.of(spec.resolvePath(spec.manifest))))
        assertTrue(Files.isRegularFile(Path.of(spec.resolvePath(spec.wheelModel))))
        assertFailsWith<RaceModelConfigException> { spec.livery("no_such_livery") }
    }

    @Test
    fun `race car physics maps onto the Jolt vehicle configuration`() {
        val config = RaceCarSpecLoader.read(specPath.toString()).toJoltVehicleConfig()

        assertEquals(1200f, config.mass)
        val chassis = config.chassis as JoltVehicleChassis.Box
        assertEquals(Vec3(0.9f, 0.35f, 1.9f), chassis.halfExtents)
        assertEquals(4, config.wheels.size)
        assertEquals(Vec3(-0.85f, -0.25f, 1.45f), config.wheels[0].position)
        assertEquals(Vec3(0.85f, -0.25f, 1.45f), config.wheels[1].position)
        assertEquals(Vec3(-0.85f, -0.25f, -1.45f), config.wheels[2].position)
        assertEquals(Vec3(0.85f, -0.25f, -1.45f), config.wheels[3].position)
        assertTrue(config.wheels.all { it.radius == 0.35f && it.width == 0.215f })
        assertEquals(700f, config.engineMaxTorque)
        assertEquals(6000f, config.engineMaxRpm)
        assertEquals(1000f, config.engineMinRpm)
        assertEquals(listOf(2.66f, 1.78f, 1.3f, 1f, 0.74f), config.gearRatios)
        assertEquals(3.42f, config.differentialRatio)
        assertEquals(JoltDriveMode.REAR_WHEEL_DRIVE, config.driveMode)
    }

    @Test
    fun `parser resolves car spec into body wheel and manifest slots`() {
        val spec = RaceCarSpecLoader.read(specPath.toString())

        val config = RaceModelConfigParser.parse(listOf("--truck-car", specPath.toString())) { null }

        assertNotNull(config.car)
        assertEquals("derby_banger", config.car?.id)
        assertEquals("rusty_rooster", config.liveryId)
        assertEquals(1f, config.healthRatio)
        assertEquals(spec.resolvePath("body_rusty_rooster.glb"), config.body)
        assertEquals(spec.resolvePath("wheel.glb"), config.wheel)
        assertEquals(spec.resolvePath("truck_manifest.json"), config.manifestPath)
        assertEquals(4, config.manifest?.wheels?.size)
        assertEquals(
            listOf(
                RaceModelRegistration(RaceModelIds.TRUCK_BODY, spec.resolvePath("body_rusty_rooster.glb")),
                RaceModelRegistration(RaceModelIds.TRUCK_WHEEL, spec.resolvePath("wheel.glb")),
            ),
            config.registrations(),
        )
        assertEquals(
            listOf(
                "--model",
                "truck_body=${spec.resolvePath("body_rusty_rooster.glb")}",
                "--model",
                "truck_wheel=${spec.resolvePath("wheel.glb")}",
            ),
            config.nativeModelArguments(),
        )
    }

    @Test
    fun `car spec livery and health select the body stage while explicit slots win`() {
        val spec = RaceCarSpecLoader.read(specPath.toString())

        val damaged = RaceModelConfigParser.parse(
            listOf(
                "--truck-car=${specPath}",
                "--truck-livery=midnight_wrecker",
                "--truck-health",
                "0.2",
            ),
        ) { null }
        assertEquals("midnight_wrecker", damaged.liveryId)
        assertEquals(0.2f, damaged.healthRatio)
        assertEquals(spec.resolvePath("body_midnight_wrecker_damaged.glb"), damaged.body)
        assertEquals("damaged", damaged.car!!.damageStageFor(damaged.healthRatio).id)

        val properties = mapOf(
            RaceModelProperties.CAR to specPath.toString(),
            RaceModelProperties.LIVERY to "copperhead",
            RaceModelProperties.HEALTH to "0.75",
        )
        val overridden = RaceModelConfigParser.parse(
            listOf("--truck-body", "custom-body.glb"),
            property = properties::get,
        )
        assertEquals("copperhead", overridden.liveryId)
        assertEquals(0.75f, overridden.healthRatio)
        assertEquals("custom-body.glb", overridden.body)
        assertEquals(spec.resolvePath("wheel.glb"), overridden.wheel)
        assertEquals(spec.resolvePath("truck_manifest.json"), overridden.manifestPath)
    }

    @Test
    fun `invalid race car specs are rejected`(@TempDir tempDir: Path) {
        val raw = Files.readString(specPath)

        fun parseWith(old: String, new: String): RaceCarSpec =
            RaceCarSpecLoader.parse(raw.replace(old, new))

        assertFailsWith<RaceModelConfigException> {
            parseWith("\"schema\": \"oncraft.race-car\"", "\"schema\": \"oncraft.other\"")
        }
        assertFailsWith<RaceModelConfigException> {
            parseWith("\"version\": 1", "\"version\": 2")
        }
        assertFailsWith<RaceModelConfigException> {
            parseWith("\"massKg\": 1200", "\"massKg\": -1")
        }
        assertFailsWith<RaceModelConfigException> {
            parseWith(
                "\"defaultLivery\": \"rusty_rooster\"",
                "\"defaultLivery\": \"no_such_livery\"",
            )
        }
        assertFailsWith<RaceModelConfigException> {
            parseWith("\"id\": \"midnight_wrecker\"", "\"id\": \"rusty_rooster\"")
        }
        assertFailsWith<RaceModelConfigException> {
            parseWith("\"modelField\": \"bodyModel\"", "\"modelField\": \"broken\"")
        }
        assertFailsWith<RaceModelConfigException> { RaceCarSpecLoader.parse("{") }
        assertFailsWith<RaceModelConfigException> { RaceCarSpecLoader.parse("[]") }

        val missingAssetDir = tempDir.resolve("car")
        Files.createDirectories(missingAssetDir)
        val brokenSpec = missingAssetDir.resolve("broken.race-car.json")
        Files.writeString(
            brokenSpec,
            raw.replace("body_rusty_rooster.glb", "missing_body.glb"),
        )
        assertFailsWith<RaceModelConfigException> { RaceCarSpecLoader.read(brokenSpec.toString()) }
    }

    @Test
    fun `parser rejects invalid car flags livery health and missing spec`() {
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(
                listOf("--truck-car", specPath.toString(), "--truck-livery", "missing"),
            ) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(
                listOf("--truck-car", specPath.toString(), "--truck-health", "1.5"),
            ) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(
                listOf("--truck-car", specPath.toString(), "--truck-health", "NaN"),
            ) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(listOf("--truck-livery", "rusty_rooster")) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(listOf("--truck-health", "0.5")) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(
                listOf("--truck-car", carDir.resolve("missing.race-car.json").toString()),
            ) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(
                listOf(
                    "--truck-car",
                    specPath.toString(),
                    "--truck-car",
                    specPath.toString(),
                ),
            ) { null }
        }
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
