package org.oncraft.ironyard.demo

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderSnapshot

/**
 * Command/transport boundary for the IRON YARD demo.
 *
 * Commands are validated on the render/socket thread and reduced to the newest
 * complete held-key set plus a queue of discrete UI actions. The fixed-step
 * simulation applies them on its own 60 Hz thread. `ironYardKeys` is the full
 * held-key set, not an additive delta: an empty list releases everything.
 */
class IronYardDemoSimulation(
    val simulation: IronYardSimulation = IronYardSimulation(),
    val presentation: IronYardPresentation = IronYardPresentation(),
    private val publishEveryTicks: Long = 1L,
) : AutoCloseable {
    private val desiredKeys = AtomicReference<List<String>?>(null)
    private var previousKeys: Set<String> = emptySet()
    private val forceGeometryFull = AtomicBoolean(false)

    private val pendingActions = ConcurrentLinkedQueue<PendingAction>()
    private var sequence = 0L
    private var tickCount = 0L
    @Volatile
    private var lastSnapshot: RenderSnapshot? = null

    init {
        require(publishEveryTicks >= 1L) { "publishEveryTicks must be at least one" }
    }

    val tick: Long get() = tickCount

    /** Asks the next snapshot to carry full dynamic-mesh geometry and skid marks (new client). */
    fun requestFullGeometrySync() {
        forceGeometryFull.set(true)
    }

    fun handleCommand(command: RenderCommand): CommandAck {
        if (command.schemaVersion != RENDER_SCHEMA_VERSION) {
            return rejection(command, "INCOMPATIBLE_SCHEMA")
        }
        if (command.kind != RenderCommandKind.SET_IRON_YARD_INPUT) {
            return rejection(command, "UNSUPPORTED_COMMAND")
        }
        val value = command.ironYardValue
        if (value != null && !value.isFinite()) {
            return rejection(command, "INVALID_INPUT")
        }
        val keys = command.ironYardKeys
        if (keys != null) {
            if (keys.size > MAX_KEYS || keys.any { !KEY_RE.matches(it) }) {
                return rejection(command, "INVALID_INPUT")
            }
        }
        val action = command.ironYardAction
        if (action == null) {
            if (value != null) return rejection(command, "INVALID_INPUT")
            if (keys == null) return rejection(command, "INVALID_INPUT")
        } else {
            if (IronYardSimulation.parseAction(action, value) == null) {
                return rejection(command, "INVALID_INPUT")
            }
        }

        if (keys != null) desiredKeys.set(keys.toList())
        if (action != null) pendingActions.add(PendingAction(action, value))
        return CommandAck(
            schemaVersion = RENDER_SCHEMA_VERSION,
            commandId = command.commandId,
            accepted = true,
        )
    }

    /** Runs exactly one fixed 1/60 s step; returns a snapshot on publication ticks. */
    fun stepTick(): RenderSnapshot? {
        tickCount += 1
        applyInput()
        simulation.advance(TICK_SECONDS)
        if (tickCount % publishEveryTicks != 0L) return null
        val snapshot = presentation.snapshot(
            sim = simulation,
            dtRaw = TICK_SECONDS,
            sequence = sequence++,
            tick = tickCount,
            forceFullGeometry = forceGeometryFull.getAndSet(false),
        )
        lastSnapshot = snapshot
        return snapshot
    }

    /** Snapshot of the initial state, published before the server binds. */
    fun initialSnapshot(): RenderSnapshot {
        val snapshot = presentation.snapshot(
            sim = simulation,
            dtRaw = 0.0,
            sequence = sequence++,
            tick = tickCount,
            forceFullGeometry = forceGeometryFull.getAndSet(false),
        )
        lastSnapshot = snapshot
        return snapshot
    }

    fun currentSnapshot(): IronYardSimulation = simulation

    fun lastRenderSnapshot(): RenderSnapshot? = lastSnapshot

    override fun close() {
        pendingActions.clear()
    }

    private fun applyInput() {
        // Two-phase input reconciliation:
        // 1) Edge pass by `previousKeys`: one-shot side effects inside simulation
        //    `keyDown` (KeyR reset, KeyP pause) fire only on a fresh press and on
        //    release via `keyUp` — never repeat while R/P stays held.
        desiredKeys.get()?.let { wanted ->
            val next = wanted.toSet()
            for (code in previousKeys - next) simulation.keyUp(code)
            for (code in next - previousKeys) simulation.keyDown(code)
            previousKeys = next
        }
        // 2) Discrete UI actions (`go`/`reset`/`again` clear simulation.keys via setState).
        while (true) {
            val action = pendingActions.poll() ?: break
            simulation.handleAction(action.raw, action.value)
        }
        // 3) Idempotent hold pass (`repeat = true` never re-fires KeyR/KeyP branches)
        //    for non-edge keys, restoring W/A/S/D if keys were cleared by MENU state
        //    (where keyDown ignores them) or by `go`/`reset` on this tick.
        desiredKeys.get()?.let { wanted ->
            for (code in wanted) {
                if (code != "KeyR" && code != "KeyP") simulation.keyDown(code, repeat = true)
            }
        }
    }

    private fun rejection(command: RenderCommand, code: String): CommandAck = CommandAck(
        schemaVersion = RENDER_SCHEMA_VERSION,
        commandId = command.commandId,
        accepted = false,
        code = code,
    )

    private class PendingAction(val raw: String, val value: Double?)

    companion object {
        const val TICK_RATE = 60
        const val TICK_SECONDS = 1.0 / TICK_RATE
        private const val MAX_KEYS = 16
        private val KEY_RE = Regex("^[A-Za-z][A-Za-z0-9]{0,24}$")
    }
}
