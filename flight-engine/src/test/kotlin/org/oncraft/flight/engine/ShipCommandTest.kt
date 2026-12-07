package org.oncraft.flight.engine

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShipCommandTest {

    @Test
    fun idle_is_valid() {
        assertEquals(0.0, ShipCommand.IDLE.thrust)
        assertEquals(0.0, ShipCommand.IDLE.turn)
    }

    @Test
    fun full_thrust_is_valid() {
        assertEquals(1.0, ShipCommand.FULL_THRUST.thrust)
        assertEquals(0.0, ShipCommand.FULL_THRUST.turn)
    }

    @Test
    fun default_is_idle() {
        val cmd = ShipCommand()
        assertEquals(0.0, cmd.thrust)
        assertEquals(0.0, cmd.turn)
    }

    @Test
    fun thrust_negative_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            ShipCommand(thrust = -0.1)
        }
    }

    @Test
    fun thrust_greater_than_1_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            ShipCommand(thrust = 1.1)
        }
    }

    @Test
    fun thrust_exactly_0_is_ok() {
        val cmd = ShipCommand(thrust = 0.0)
        assertEquals(0.0, cmd.thrust)
    }

    @Test
    fun thrust_exactly_1_is_ok() {
        val cmd = ShipCommand(thrust = 1.0)
        assertEquals(1.0, cmd.thrust)
    }

    @Test
    fun turn_greater_than_1_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            ShipCommand(turn = 1.1)
        }
    }

    @Test
    fun turn_less_than_minus_1_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            ShipCommand(turn = -1.1)
        }
    }

    @Test
    fun turn_exactly_1_is_ok() {
        val cmd = ShipCommand(turn = 1.0)
        assertEquals(1.0, cmd.turn)
    }

    @Test
    fun turn_exactly_minus_1_is_ok() {
        val cmd = ShipCommand(turn = -1.0)
        assertEquals(-1.0, cmd.turn)
    }

    @Test
    fun custom_command() {
        val cmd = ShipCommand(thrust = 0.5, turn = 0.3)
        assertEquals(0.5, cmd.thrust)
        assertEquals(0.3, cmd.turn)
    }
}
