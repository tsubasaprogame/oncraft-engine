package org.oncraft.net.render

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetRenderInputTest {

    @Test
    fun `no command means no input and an explicit neutral frame is neutral`() {
        val input = NetRenderInput()
        assertNull(input.latest(), "nothing has been received yet")

        val ack = input.handle(
            vehicleCommand(
                "neutral",
                throttle = 0.0,
                steer = 0.0,
                brake = 0.0,
                handbrake = false,
            ),
        )
        assertTrue(ack.accepted)
        val neutral = assertNotNull(input.latest())
        assertEquals(Neutral, neutral)
        assertEquals(
            listOf("thrust", "turn", "brake"),
            neutral.commands().map { it.type },
        )
    }

    @Test
    fun `finite axes are clamped and omitted fields keep their previous value`() {
        val input = NetRenderInput()

        input.handle(
            vehicleCommand(
                "first",
                throttle = 2.0,
                steer = -3.0,
                brake = 4.0,
            ),
        )
        assertEquals(
            NetVehicleInput(throttle = 1.0, steer = -1.0, brake = 1.0),
            input.latest(),
        )

        input.handle(vehicleCommand("second", throttle = -2.0, brake = -1.0))
        assertEquals(
            NetVehicleInput(throttle = -1.0, steer = -1.0, brake = 0.0),
            input.latest(),
        )
    }

    @Test
    fun `handbrake maps to full brake and releases back to the pedal value`() {
        val input = NetRenderInput()

        input.handle(vehicleCommand("pedal", brake = 0.25, handbrake = true))
        val held = assertNotNull(input.latest())
        assertEquals(
            listOf("thrust", "turn", "brake"),
            held.commands().map { it.type },
        )
        assertEquals("1.0", held.commands().single { it.type == "brake" }.payload["amount"])

        input.handle(vehicleCommand("released", handbrake = false))
        val released = assertNotNull(input.latest())
        assertEquals(
            "0.25",
            released.commands().single { it.type == "brake" }.payload["amount"],
        )
    }

    @Test
    fun `non-finite values reject the command without changing the last input`() {
        val input = NetRenderInput()
        input.handle(vehicleCommand("valid", throttle = 0.5, steer = -0.5, brake = 0.5))

        for (bad in listOf(
            vehicleCommand("throttle", throttle = Double.NaN),
            vehicleCommand("steer", steer = Double.POSITIVE_INFINITY),
            vehicleCommand("brake", brake = Double.NEGATIVE_INFINITY),
        )) {
            val ack = input.handle(bad)
            assertEquals(false, ack.accepted, bad.commandId)
            assertEquals(NetRenderInput.INVALID_INPUT_CODE, ack.code, bad.commandId)
        }

        assertEquals(
            NetVehicleInput(throttle = 0.5, steer = -0.5, brake = 0.5),
            input.latest(),
        )
    }

    @Test
    fun `reset is acknowledged and ignored by the generic world`() {
        val input = NetRenderInput()
        val ack = input.handle(
            vehicleCommand("reset", reset = true, throttle = null, steer = null, brake = null),
        )

        assertTrue(ack.accepted)
        assertNull(input.latest(), "a reset-only command must not create movement")
    }

    @Test
    fun `unsupported commands and incompatible schemas are rejected`() {
        val input = NetRenderInput()

        val unsupported = input.handle(
            RenderCommand(commandId = "turn", kind = RenderCommandKind.START_TURN),
        )
        assertEquals(false, unsupported.accepted)
        assertEquals(NetRenderBridge.READ_ONLY_CODE, unsupported.code)

        val incompatible = input.handle(
            vehicleCommand("schema").copy(schemaVersion = 2),
        )
        assertEquals(false, incompatible.accepted)
        assertEquals(NetRenderInput.INCOMPATIBLE_SCHEMA_CODE, incompatible.code)
        assertNull(input.latest())
    }

    @Test
    fun `many commands coalesce into at most one frame per tick and the latest wins`() {
        val input = NetRenderInput()

        // Tick 1: three socket commands arrive before the demo loop reads input.
        input.handle(vehicleCommand("a", throttle = 0.1, steer = 0.1))
        input.handle(vehicleCommand("b", throttle = 0.5, steer = 0.2))
        input.handle(vehicleCommand("c", throttle = 0.9, steer = 0.3))
        val first = assertNotNull(input.latest())
        assertEquals(NetVehicleInput(throttle = 0.9, steer = 0.3, brake = 0.0), first)
        assertEquals(3, first.commands().size, "one frame carries the three world commands")

        // Tick 2: two more commands; still exactly one coalesced frame, newest values win.
        input.handle(vehicleCommand("d", throttle = 0.2))
        input.handle(vehicleCommand("e", throttle = -0.4, brake = 0.7))
        val second = assertNotNull(input.latest())
        assertEquals(
            NetVehicleInput(throttle = -0.4, steer = 0.3, brake = 0.7),
            second,
        )
    }

    private fun vehicleCommand(
        id: String,
        throttle: Double? = null,
        steer: Double? = null,
        brake: Double? = null,
        handbrake: Boolean? = null,
        reset: Boolean? = null,
    ): RenderCommand = RenderCommand(
        commandId = id,
        kind = RenderCommandKind.SET_VEHICLE_INPUT,
        throttle = throttle,
        steer = steer,
        brake = brake,
        handbrake = handbrake,
        reset = reset,
    )

    private companion object {
        val Neutral = NetVehicleInput()
    }
}
