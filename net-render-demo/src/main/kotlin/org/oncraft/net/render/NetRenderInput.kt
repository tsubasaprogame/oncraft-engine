package org.oncraft.net.render

import org.oncraft.net.NetCommand
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind

/**
 * Validated, game-agnostic vehicle intent collected from `SET_VEHICLE_INPUT` render commands.
 *
 * The native window owns the wall clock and sends at its own heartbeat; this state only keeps the
 * newest values. [NetRenderBridge] exposes the latest value to the demo loop, which sends at most
 * one [commands] frame per host tick. Multiple commands arriving between two ticks therefore
 * coalesce instead of flooding the network session.
 */
data class NetVehicleInput(
    val throttle: Double = 0.0,
    val steer: Double = 0.0,
    val brake: Double = 0.0,
    val handbrake: Boolean = false,
) {
    /**
     * Maps the render-side intent onto the three generic [NetworkWorld] commands.
     *
     * `throttle` maps to `thrust`, `steer` to `turn` and `brake` to `brake`. A held handbrake is
     * the documented equivalent of a full brake (`brake = 1.0`), so `NetworkWorld` needs no
     * vehicle-specific concept. The values are already clamped by [NetRenderInput.handle].
     */
    fun commands(): List<NetCommand> {
        val brakeAmount = if (handbrake) 1.0 else brake
        return listOf(
            NetCommand("thrust", mapOf("amount" to throttle.toString())),
            NetCommand("turn", mapOf("amount" to steer.toString())),
            NetCommand("brake", mapOf("amount" to brakeAmount.toString())),
        )
    }
}

/**
 * Command-facing half of the bridge: validates render commands and keeps the latest input.
 *
 * This class is deliberately socket-free and clock-free so it can be unit-tested. [handle] is
 * called from the render server's reader thread, [latest] from the demo loop, hence the small
 * synchronized section.
 */
class NetRenderInput {
    private var input = NetVehicleInput()
    private var active = false

    /**
     * Validates and merges one render command.
     *
     * Omitted payload fields keep their previous value, matching the additive contract of
     * [RenderCommand]. Finite out-of-range axes are clamped; non-finite values reject the whole
     * command and leave the previous input untouched. `reset` has no game-agnostic equivalent in
     * `NetworkWorld`, so it is acknowledged and ignored.
     */
    @Synchronized
    fun handle(command: RenderCommand): CommandAck {
        if (command.schemaVersion != RENDER_SCHEMA_VERSION) {
            return rejection(command, INCOMPATIBLE_SCHEMA_CODE)
        }
        if (command.kind != RenderCommandKind.SET_VEHICLE_INPUT) {
            return NetRenderBridge.rejectCommand(command)
        }
        if (command.throttle?.isFinite() == false ||
            command.steer?.isFinite() == false ||
            command.brake?.isFinite() == false
        ) {
            return rejection(command, INVALID_INPUT_CODE)
        }

        val next = NetVehicleInput(
            throttle = command.throttle?.coerceIn(-1.0, 1.0) ?: input.throttle,
            steer = command.steer?.coerceIn(-1.0, 1.0) ?: input.steer,
            brake = command.brake?.coerceIn(0.0, 1.0) ?: input.brake,
            handbrake = command.handbrake ?: input.handbrake,
        )
        input = next
        if (command.throttle != null ||
            command.steer != null ||
            command.brake != null ||
            command.handbrake != null
        ) {
            active = true
        }
        return accepted(command)
    }

    /**
     * Latest coalesced input, or `null` until the first command with an axis or handbrake field.
     *
     * The demo loop calls this once per tick; repeated calls are safe and return the same value.
     * A reset-only command never activates movement.
     */
    @Synchronized
    fun latest(): NetVehicleInput? = if (active) input else null

    private fun accepted(command: RenderCommand): CommandAck = CommandAck(
        commandId = command.commandId,
        accepted = true,
    )

    private fun rejection(command: RenderCommand, code: String): CommandAck = CommandAck(
        commandId = command.commandId,
        accepted = false,
        code = code,
        message = code,
    )

    companion object {
        const val INVALID_INPUT_CODE: String = "INVALID_INPUT"
        const val INCOMPATIBLE_SCHEMA_CODE: String = "INCOMPATIBLE_SCHEMA"
    }
}
