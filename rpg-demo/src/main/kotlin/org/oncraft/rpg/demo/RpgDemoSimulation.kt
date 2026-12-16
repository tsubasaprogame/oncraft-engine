package org.oncraft.rpg.demo

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderSnapshot

/**
 * Command/transport boundary for the original RPG vertical slice.
 *
 * Commands are validated on the render/socket thread and stored as the newest
 * desired input; the fixed-step simulation applies them on its own thread.
 * Discrete look deltas are one-shot impulses: omitted deltas become zero,
 * while omitted held buttons/axes keep their previous value.
 */
class RpgDemoSimulation(
    private val world: RpgWorld = RpgWorld(),
    private val publishEveryTicks: Long = 1L,
) : AutoCloseable {
    private val desiredInput = AtomicReference(RpgInput())
    private val resetRequested = AtomicBoolean(false)
    private var sequence = 0L
    private var lastSnapshot: RenderSnapshot? = null

    init {
        require(publishEveryTicks >= 1L) { "publishEveryTicks must be at least one" }
    }

    val tick: Long get() = world.snapshot().tick

    fun handleCommand(command: RenderCommand): CommandAck {
        if (command.schemaVersion != RENDER_SCHEMA_VERSION) {
            return rejection(command, "INCOMPATIBLE_SCHEMA")
        }
        if (command.kind != RenderCommandKind.SET_RPG_INPUT) {
            return rejection(command, "UNSUPPORTED_COMMAND")
        }
        if (command.moveX?.isFinite() == false ||
            command.moveZ?.isFinite() == false ||
            command.lookYawDelta?.isFinite() == false ||
            command.lookPitchDelta?.isFinite() == false
        ) {
            return rejection(command, "INVALID_INPUT")
        }

        val previous = desiredInput.get()
        val next = RpgInput(
            moveX = command.moveX?.coerceIn(-1.0, 1.0)?.toFloat() ?: previous.moveX,
            moveZ = command.moveZ?.coerceIn(-1.0, 1.0)?.toFloat() ?: previous.moveZ,
            jump = command.jump ?: previous.jump,
            sprint = command.sprint ?: previous.sprint,
            attack = command.attack ?: previous.attack,
            cast = command.cast ?: previous.cast,
            interact = command.interact ?: previous.interact,
            lookYawDelta = command.lookYawDelta
                ?.coerceIn(-RpgInput.MAX_LOOK_DELTA.toDouble(), RpgInput.MAX_LOOK_DELTA.toDouble())
                ?.toFloat()
                ?: 0f,
            lookPitchDelta = command.lookPitchDelta
                ?.coerceIn(-RpgInput.MAX_LOOK_DELTA.toDouble(), RpgInput.MAX_LOOK_DELTA.toDouble())
                ?.toFloat()
                ?: 0f,
        )
        if (command.reset == true) {
            // Reset is a clean slate: do not carry held buttons into the new life.
            desiredInput.set(RpgInput())
            resetRequested.set(true)
        } else {
            desiredInput.set(next)
        }
        return CommandAck(
            schemaVersion = RENDER_SCHEMA_VERSION,
            commandId = command.commandId,
            accepted = true,
        )
    }

    /** Runs exactly one fixed tick; returns a snapshot on publication ticks. */
    fun stepTick(): RenderSnapshot? {
        if (resetRequested.getAndSet(false)) {
            world.reset()
        }
        val input = desiredInput.get()
        world.setInput(input)
        world.step()
        // Look deltas are one-shot impulses. Clear them only when no newer
        // command arrived while the tick was running.
        desiredInput.compareAndSet(
            input,
            input.copy(lookYawDelta = 0f, lookPitchDelta = 0f),
        )
        val state = world.snapshot()
        if (state.tick % publishEveryTicks != 0L) {
            return null
        }
        val snapshot = RpgSceneMapper.map(state, sequence++)
        lastSnapshot = snapshot
        return snapshot
    }

    fun initialSnapshot(): RenderSnapshot {
        val snapshot = RpgSceneMapper.map(world.snapshot(), sequence++)
        lastSnapshot = snapshot
        return snapshot
    }

    fun currentSnapshot(): RpgSnapshot = world.snapshot()

    fun lastRenderSnapshot(): RenderSnapshot? = lastSnapshot

    override fun close() {
        world.close()
    }

    private fun rejection(command: RenderCommand, code: String): CommandAck = CommandAck(
        schemaVersion = RENDER_SCHEMA_VERSION,
        commandId = command.commandId,
        accepted = false,
        code = code,
    )
}
