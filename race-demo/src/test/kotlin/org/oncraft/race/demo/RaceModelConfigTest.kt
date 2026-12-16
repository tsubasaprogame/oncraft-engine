package org.oncraft.race.demo

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RaceModelConfigTest {

    @Test
    fun `empty configuration has no registrations and no native arguments`() {
        val fromNothing = RaceModelConfigParser.parse(emptyList()) { null }
        val fromBlankProperties = RaceModelConfigParser.parse(emptyList()) { "   " }

        assertTrue(fromNothing.isEmpty)
        assertEquals(emptyList(), fromNothing.registrations())
        assertEquals(emptyList(), fromNothing.nativeModelArguments())
        assertTrue(fromBlankProperties.isEmpty)
        assertNull(fromNothing.wheelModelId(front = true))
        assertNull(fromNothing.wheelModelId(front = false))
    }

    @Test
    fun `parser reads system properties cli flags and native model specs`() {
        val properties = mapOf(
            RaceModelProperties.BODY to " /local/prop-body.ocpk ",
            RaceModelProperties.WHEEL to "C:\\local\\prop-wheel.glb",
            RaceModelProperties.WHEEL_FRONT to "front-and-rear.ocpk",
            RaceModelProperties.WHEEL_REAR to "stale-rear.ocpk",
            RaceModelProperties.WHEEL_FRONT_RIGHT to "property-front-right.ocpk",
            RaceModelProperties.WHEEL_REAR_RIGHT to "stale-rear-right.ocpk",
        )
        val config = RaceModelConfigParser.parse(
            args = listOf(
                "--model",
                "truck_body=cli body=sign.ocpk",
                "--model=truck_wheel_rear=standalone-rear.glb",
                "--truck-wheel-front",
                "override-front.ocpk",
                "--model=truck_wheel_rear_right=standalone-rear-right.glb",
            ),
            property = properties::get,
        )

        assertEquals("cli body=sign.ocpk", config.body)
        assertEquals("C:\\local\\prop-wheel.glb", config.wheel)
        assertEquals("override-front.ocpk", config.wheelFront)
        assertEquals("standalone-rear.glb", config.wheelRear)
        assertEquals("property-front-right.ocpk", config.wheelFrontRight)
        assertEquals("standalone-rear-right.glb", config.wheelRearRight)
        assertFalse(config.isEmpty)
        assertEquals(
            listOf(
                RaceModelRegistration(RaceModelIds.TRUCK_BODY, "cli body=sign.ocpk"),
                RaceModelRegistration(RaceModelIds.TRUCK_WHEEL, "C:\\local\\prop-wheel.glb"),
                RaceModelRegistration(RaceModelIds.TRUCK_WHEEL_FRONT, "override-front.ocpk"),
                RaceModelRegistration(RaceModelIds.TRUCK_WHEEL_REAR, "standalone-rear.glb"),
                RaceModelRegistration(
                    RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT,
                    "property-front-right.ocpk",
                ),
                RaceModelRegistration(
                    RaceModelIds.TRUCK_WHEEL_REAR_RIGHT,
                    "standalone-rear-right.glb",
                ),
            ),
            config.registrations(),
        )
        assertEquals(
            listOf(
                "--model",
                "truck_body=cli body=sign.ocpk",
                "--model",
                "truck_wheel=C:\\local\\prop-wheel.glb",
                "--model",
                "truck_wheel_front=override-front.ocpk",
                "--model",
                "truck_wheel_rear=standalone-rear.glb",
                "--model",
                "truck_wheel_front_right=property-front-right.ocpk",
                "--model",
                "truck_wheel_rear_right=standalone-rear-right.glb",
            ),
            config.nativeModelArguments(),
        )
    }

    @Test
    fun `parser supports every truck shortcut with separate or inline values`() {
        val config = RaceModelConfigParser.parse(
            listOf(
                "--truck-body=body.ocpk",
                "--truck-wheel", "wheel.ocpk",
                "--truck-wheel-front=front.glb",
                "--truck-wheel-rear", "rear.glb",
                "--truck-wheel-front-right", "front-right.glb",
                "--truck-wheel-rear-right=rear-right.glb",
            ),
        ) { null }

        assertEquals("body.ocpk", config.body)
        assertEquals("wheel.ocpk", config.wheel)
        assertEquals("front.glb", config.wheelFront)
        assertEquals("rear.glb", config.wheelRear)
        assertEquals("front-right.glb", config.wheelFrontRight)
        assertEquals("rear-right.glb", config.wheelRearRight)
        assertTrue(config.hasModelPaths)
    }

    @Test
    fun `wheel ids resolve generic and axle-specific overrides`() {
        val generic = RaceModelConfig(wheel = "wheel.ocpk")
        assertEquals(RaceModelIds.TRUCK_WHEEL, generic.wheelModelId(front = true))
        assertEquals(RaceModelIds.TRUCK_WHEEL, generic.wheelModelId(front = false))

        val frontOnly = RaceModelConfig(wheel = "wheel.ocpk", wheelFront = "front.ocpk")
        assertEquals(RaceModelIds.TRUCK_WHEEL_FRONT, frontOnly.wheelModelId(front = true))
        assertEquals(RaceModelIds.TRUCK_WHEEL, frontOnly.wheelModelId(front = false))

        val rearOnly = RaceModelConfig(wheel = "wheel.ocpk", wheelRear = "rear.ocpk")
        assertEquals(RaceModelIds.TRUCK_WHEEL, rearOnly.wheelModelId(front = true))
        assertEquals(RaceModelIds.TRUCK_WHEEL_REAR, rearOnly.wheelModelId(front = false))

        val separate = RaceModelConfig(wheelFront = "front.ocpk", wheelRear = "rear.ocpk")
        assertEquals(RaceModelIds.TRUCK_WHEEL_FRONT, separate.wheelModelId(front = true))
        assertEquals(RaceModelIds.TRUCK_WHEEL_REAR, separate.wheelModelId(front = false))

        val frontMissing = RaceModelConfig(wheelRear = "rear.ocpk")
        assertNull(frontMissing.wheelModelId(front = true))
        assertEquals(RaceModelIds.TRUCK_WHEEL_REAR, frontMissing.wheelModelId(front = false))

        // Right-specific slots are manifest-only; physics resolution keeps the old rules.
        val rightOnly = RaceModelConfig(
            wheelFrontRight = "front-right.ocpk",
            wheelRearRight = "rear-right.ocpk",
        )
        assertTrue(rightOnly.hasModelPaths)
        assertNull(rightOnly.wheelModelId(front = true))
        assertNull(rightOnly.wheelModelId(front = false))
    }

    @Test
    fun `manifest wheel model ids resolve side-specific slots with documented fallbacks`() {
        val bounds = RaceManifestBounds(
            min = RaceManifestPoint(-0.1, -0.5, -0.5),
            max = RaceManifestPoint(0.1, 0.5, 0.5),
        )
        val frontLeft = RaceManifestWheelModel("fl.glb", RaceManifestAxle.FRONT, RaceManifestSide.LEFT, bounds)
        val frontRight = RaceManifestWheelModel("fr.glb", RaceManifestAxle.FRONT, RaceManifestSide.RIGHT, bounds)
        val rearLeft = RaceManifestWheelModel("rl.glb", RaceManifestAxle.REAR, RaceManifestSide.LEFT, bounds)
        val rearRight = RaceManifestWheelModel("rr.glb", RaceManifestAxle.REAR, RaceManifestSide.RIGHT, bounds)

        val full = RaceModelConfig(
            wheel = "generic.ocpk",
            wheelFront = "front.ocpk",
            wheelRear = "rear.ocpk",
            wheelFrontRight = "front-right.ocpk",
            wheelRearRight = "rear-right.ocpk",
        )
        assertEquals(RaceModelIds.TRUCK_WHEEL_FRONT, full.manifestWheelModelId(frontLeft))
        assertEquals(RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT, full.manifestWheelModelId(frontRight))
        assertEquals(RaceModelIds.TRUCK_WHEEL_REAR, full.manifestWheelModelId(rearLeft))
        assertEquals(RaceModelIds.TRUCK_WHEEL_REAR_RIGHT, full.manifestWheelModelId(rearRight))

        val generic = RaceModelConfig(wheel = "generic.ocpk")
        assertEquals(RaceModelIds.TRUCK_WHEEL, generic.manifestWheelModelId(frontLeft))
        assertEquals(RaceModelIds.TRUCK_WHEEL, generic.manifestWheelModelId(frontRight))
        assertEquals(RaceModelIds.TRUCK_WHEEL, generic.manifestWheelModelId(rearLeft))
        assertEquals(RaceModelIds.TRUCK_WHEEL, generic.manifestWheelModelId(rearRight))

        val legacyAxles = RaceModelConfig(wheelFront = "front.ocpk", wheelRear = "rear.ocpk")
        assertEquals(RaceModelIds.TRUCK_WHEEL_FRONT, legacyAxles.manifestWheelModelId(frontLeft))
        assertEquals(RaceModelIds.TRUCK_WHEEL_FRONT, legacyAxles.manifestWheelModelId(frontRight))
        assertEquals(RaceModelIds.TRUCK_WHEEL_REAR, legacyAxles.manifestWheelModelId(rearLeft))
        assertEquals(RaceModelIds.TRUCK_WHEEL_REAR, legacyAxles.manifestWheelModelId(rearRight))

        val rightWithGeneric = RaceModelConfig(
            wheel = "generic.ocpk",
            wheelFrontRight = "front-right.ocpk",
            wheelRearRight = "rear-right.ocpk",
        )
        assertEquals(RaceModelIds.TRUCK_WHEEL, rightWithGeneric.manifestWheelModelId(frontLeft))
        assertEquals(RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT, rightWithGeneric.manifestWheelModelId(frontRight))
        assertEquals(RaceModelIds.TRUCK_WHEEL, rightWithGeneric.manifestWheelModelId(rearLeft))
        assertEquals(RaceModelIds.TRUCK_WHEEL_REAR_RIGHT, rightWithGeneric.manifestWheelModelId(rearRight))

        val onlyFrontRight = RaceModelConfig(wheelFrontRight = "front-right.ocpk")
        assertNull(onlyFrontRight.manifestWheelModelId(frontLeft))
        assertEquals(RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT, onlyFrontRight.manifestWheelModelId(frontRight))
        assertNull(onlyFrontRight.manifestWheelModelId(rearLeft))
        assertNull(onlyFrontRight.manifestWheelModelId(rearRight))
    }

    @Test
    fun `duplicate model ids on the command line are rejected`() {
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(
                listOf(
                    "--model", "truck_body=a.ocpk",
                    "--truck-body", "b.ocpk",
                ),
            ) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(
                listOf(
                    "--truck-wheel", "a.ocpk",
                    "--truck-wheel", "b.ocpk",
                ),
            ) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(
                listOf(
                    "--truck-wheel-front-right", "a.ocpk",
                    "--model", "truck_wheel_front_right=b.ocpk",
                ),
            ) { null }
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parse(
                listOf(
                    "--truck-wheel-rear-right", "a.ocpk",
                    "--truck-wheel-rear-right", "b.ocpk",
                ),
            ) { null }
        }
    }

    @Test
    fun `unknown ids options and malformed specs are rejected`() {
        val invalidArgs = listOf(
            listOf("--model", "truck_body"),
            listOf("--model", "=body.ocpk"),
            listOf("--model", "truck_body="),
            listOf("--model", "unknown=body.ocpk"),
            listOf("--model", "truck_wheel_front_left=front-left.glb"),
            listOf("--model", "bad id=body.ocpk"),
            listOf("--model", "truck_body=a.ocpk", "--bogus"),
            listOf("--truck-body"),
            listOf("--truck-body=   "),
            listOf("--truck-wheel-front-right"),
            listOf("--truck-wheel-front-right=   "),
            listOf("--truck-wheel-rear-right"),
            listOf("--truck-wheel-rear-right=   "),
            listOf("positional"),
            listOf("--model"),
        )
        for (args in invalidArgs) {
            assertFailsWith<RaceModelConfigException>("args=$args") {
                RaceModelConfigParser.parse(args) { null }
            }
        }
    }

    @Test
    fun `model spec validation mirrors native id rules and keeps equals in paths`() {
        val parsed = RaceModelConfigParser.parseModelSpec(
            " truck_body = C:\\models\\cab=body.glb ",
        )
        assertEquals(RaceModelIds.TRUCK_BODY, parsed.id)
        assertEquals("C:\\models\\cab=body.glb", parsed.path)
        assertTrue(RaceModelIds.isValidId("truck_body-v1.2:x"))

        val tooLong = "a".repeat(RaceModelIds.MAX_ID_BYTES + 1)
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parseModelSpec("$tooLong=a.glb")
        }
        assertFailsWith<RaceModelConfigException> {
            RaceModelConfigParser.parseModelSpec("truck/wheel=a.glb")
        }
        assertFailsWith<IllegalArgumentException> {
            RaceModelConfig(wheelFrontRight = "   ")
        }
        assertFailsWith<IllegalArgumentException> {
            RaceModelConfig(wheelRearRight = "")
        }
    }
}
