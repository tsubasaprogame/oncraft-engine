package org.oncraft.render.lwjgl

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot
import java.util.ArrayDeque
import java.util.UUID
import kotlin.math.roundToInt
import org.lwjgl.glfw.GLFW.GLFW_KEY_1
import org.lwjgl.glfw.GLFW.GLFW_KEY_9
import org.lwjgl.glfw.GLFW.GLFW_KEY_A
import org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
import org.lwjgl.glfw.GLFW.GLFW_KEY_L
import org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE
import org.lwjgl.glfw.GLFW.GLFW_KEY_T
import org.lwjgl.glfw.GLFW.GLFW_KEY_X
import org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT
import org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_RIGHT
import org.lwjgl.glfw.GLFW.GLFW_PRESS
import org.lwjgl.glfw.GLFW.GLFW_REPEAT
import org.lwjgl.glfw.GLFW.glfwGetCursorPos
import org.lwjgl.glfw.GLFW.glfwGetFramebufferSize
import org.lwjgl.glfw.GLFW.glfwGetMouseButton
import org.lwjgl.glfw.GLFW.glfwGetWindowSize
import org.lwjgl.glfw.GLFW.glfwSetCursorPosCallback
import org.lwjgl.glfw.GLFW.glfwSetKeyCallback
import org.lwjgl.glfw.GLFW.glfwSetMouseButtonCallback
import org.lwjgl.glfw.GLFW.glfwSetScrollCallback
import org.lwjgl.glfw.GLFW.glfwSetWindowTitle

internal fun combatPresentationForLocation(
    snapshot: RenderSnapshot,
    armedSlots: Set<Int> = emptySet(),
    activeShots: List<ActiveVolleyShot> = emptyList(),
    destructions: List<ActiveDestruction> = emptyList(),
): CombatPresentation? = if (snapshot.location.kind == RenderLocationKind.SPACE) {
    CombatPresentation(snapshot, armedSlots, activeShots, destructions)
} else {
    null
}

fun main() = org.oncraft.audio.AudioLifecycle.run(
    install = org.oncraft.audio.openal.OpenAlBootstrap::install,
    block = ::runLwjglApplication,
)

private fun runLwjglApplication() {
    val port = System.getProperty("oncraft.render.port")?.toInt() ?: 4747
    val benchmark = System.getProperty("oncraft.render.benchmark").toBoolean()
    val client = RenderClient(port)
    val renderer = if (benchmark) GlRenderer(1920, 1080) else GlRenderer(1280, 720)
    val camera = OrbitCamera()
    val interpolator = SnapshotInterpolator()
    val combatInput = CombatFrameInputAdapter { UUID.randomUUID().toString() }
    val locationInput = LocationInputController { UUID.randomUUID().toString() }
    val interactionInput = InteractionModalController(
        { UUID.randomUUID().toString() },
        if (System.getProperty("oncraft.render.theme").equals("light", ignoreCase = true)) {
            UiTheme.LIGHT
        } else {
            UiTheme.DARK
        },
    )
    val volleyTimeline = VolleyTimeline()
    val spatialAudioListener = SpatialAudioListener()
    val engineAudioScene = EngineAudioScene()
    val moduleBreakAudioScene = ModuleBreakAudioScene()
    val combatAudioTimeline = CombatAudioTimeline()
    val destructionTimeline = CombatDestructionTimeline()
    val pendingCommands = ArrayDeque<RenderCommand>()
    val feedback = CommandFeedbackReducer()
    var lastMouseX = 0.0

    fun sendAll(commands: List<RenderCommand>) {
        if (commands.isEmpty()) return
        glfwSetWindowTitle(renderer.window, feedback.beginCommandBatch())
        commands.forEach { command ->
            pendingCommands.addLast(command)
            client.send(command)
        }
    }

    fun send(command: RenderCommand) = sendAll(listOf(command))

    fun updateWindowTitle(snapshot: RenderSnapshot?) {
        val terminalAcks = mutableListOf<Pair<RenderCommand, CommandAck>>()
        val acknowledgements = pendingCommands.iterator()
        while (acknowledgements.hasNext()) {
            val command = acknowledgements.next()
            val ack = client.ackFor(command.commandId) ?: continue
            acknowledgements.remove()
            interactionInput.acknowledge(ack)
            terminalAcks += command to ack
        }
        val title = feedback.reduce(terminalAcks, client.protocolError())
        when {
            title != null -> glfwSetWindowTitle(renderer.window, title)
            snapshot != null -> glfwSetWindowTitle(renderer.window, LocationPresentation(snapshot).title)
        }
    }

    glfwSetScrollCallback(renderer.window) { window, _, yOffset ->
        val x = DoubleArray(1)
        val y = DoubleArray(1)
        val width = IntArray(1)
        val height = IntArray(1)
        val framebufferWidth = IntArray(1)
        val framebufferHeight = IntArray(1)
        glfwGetCursorPos(window, x, y)
        glfwGetWindowSize(window, width, height)
        glfwGetFramebufferSize(window, framebufferWidth, framebufferHeight)
        if (interactionInput.scroll(
                x[0].toFloat(),
                y[0].toFloat(),
                (-yOffset * 44).toFloat(),
                width[0],
                height[0],
                framebufferWidth[0],
                framebufferHeight[0],
            )
        ) {
            return@glfwSetScrollCallback
        }
        camera.zoom((-yOffset * 5).toFloat())
    }
    glfwSetCursorPosCallback(renderer.window) { window, x, _ ->
        if (!interactionInput.isActive && glfwGetMouseButton(window, GLFW_MOUSE_BUTTON_RIGHT) == GLFW_PRESS) {
            camera.rotate(((x - lastMouseX) * 0.01).toFloat())
        }
        lastMouseX = x
    }
    glfwSetKeyCallback(renderer.window) { _, key, _, action, _ ->
        val snapshot = combatInput.snapshot ?: return@glfwSetKeyCallback
        if (action == GLFW_PRESS || action == GLFW_REPEAT) {
            interactionInput.onKey(snapshot, key)?.let { commands ->
                sendAll(commands)
                return@glfwSetKeyCallback
            }
        }
        if (action != GLFW_PRESS) return@glfwSetKeyCallback
        when (snapshot.location.kind) {
            RenderLocationKind.SPACE -> {
                if (key == GLFW_KEY_L) {
                    locationInput.requestLanding(snapshot)?.let(::send)
                    return@glfwSetKeyCallback
                }
                val combatKey = when (key) {
                    in GLFW_KEY_1..GLFW_KEY_9 -> CombatInputKey.entries.firstOrNull {
                        it.weaponOrdinal == key - GLFW_KEY_1
                    }
                    GLFW_KEY_A -> CombatInputKey.ARM_ALL
                    GLFW_KEY_X -> CombatInputKey.CLEAR_TARGETS
                    GLFW_KEY_ESCAPE -> CombatInputKey.CLEAR_LOCAL
                    GLFW_KEY_SPACE -> CombatInputKey.START_TURN
                    else -> null
                }
                if (combatKey != null) sendAll(combatInput.onKey(combatKey))
            }
            RenderLocationKind.PLANET -> when (key) {
                in GLFW_KEY_1..GLFW_KEY_9 -> {
                    locationInput.enterFacility(snapshot, key - GLFW_KEY_1 + 1)?.let(::send)
                }
                GLFW_KEY_T -> locationInput.takeoff(snapshot)?.let(::send)
            }
            RenderLocationKind.FACILITY -> when (key) {
                GLFW_KEY_ESCAPE -> locationInput.leaveFacility(snapshot)?.let(::send)
                GLFW_KEY_T -> locationInput.takeoff(snapshot)?.let(::send)
            }
        }
    }
    glfwSetMouseButtonCallback(renderer.window) { _, button, action, _ ->
        val snapshot = combatInput.snapshot ?: return@glfwSetMouseButtonCallback
        val x = DoubleArray(1)
        val y = DoubleArray(1)
        val width = IntArray(1)
        val height = IntArray(1)
        val framebufferWidth = IntArray(1)
        val framebufferHeight = IntArray(1)
        glfwGetCursorPos(renderer.window, x, y)
        glfwGetWindowSize(renderer.window, width, height)
        glfwGetFramebufferSize(renderer.window, framebufferWidth, framebufferHeight)
        interactionInput.mouseButton(
            button,
            action,
            x[0].toFloat(),
            y[0].toFloat(),
            width[0],
            height[0],
            framebufferWidth[0],
            framebufferHeight[0],
        )?.let { commands ->
            sendAll(commands)
            return@glfwSetMouseButtonCallback
        }
        if (button != GLFW_MOUSE_BUTTON_LEFT || action != GLFW_PRESS) {
            return@glfwSetMouseButtonCallback
        }
        if (snapshot.location.kind != RenderLocationKind.SPACE) return@glfwSetMouseButtonCallback
        if (combatInput.armedSlots.isNotEmpty()) {
            val targetId = ShipPicker.pick(
                snapshot,
                camera,
                x[0],
                y[0],
                width[0],
                height[0],
                combatInput.target,
            ) ?: return@glfwSetMouseButtonCallback
            sendAll(combatInput.assign(targetId))
            return@glfwSetMouseButtonCallback
        }
        val ground = camera.screenToGround(x[0], y[0], width[0], height[0], combatInput.target)
            ?: return@glfwSetMouseButtonCallback
        send(
            RenderCommand(
                commandId = UUID.randomUUID().toString(),
                kind = RenderCommandKind.SET_AUTOPILOT,
                x = (ground.x * SceneGeometry.WORLD_SCALE).roundToInt(),
                y = (-ground.z * SceneGeometry.WORLD_SCALE).roundToInt(),
            ),
        )
    }

    try {
        while (!renderer.shouldClose()) {
            val now = System.nanoTime()
            client.consumeLatestSnapshot()?.let {
                spatialAudioListener.update(it)
                engineAudioScene.update(it)
                moduleBreakAudioScene.update(it)
                interpolator.offer(it, now)
                volleyTimeline.offer(it, now)
                combatAudioTimeline.offer(it, now)
                destructionTimeline.offer(it, now)
            }
            combatAudioTimeline.sample(now)
            val snapshot = interpolator.sample(now)
            combatInput.dispatchInput(snapshot, renderer::pollEvents)
            val frameSnapshot = combatInput.snapshot
            frameSnapshot?.let { current ->
                locationInput.completeLanding(current)?.let(::send)
            }
            val combatModel = frameSnapshot?.let {
                combatPresentationForLocation(
                    it,
                    combatInput.armedSlots,
                    volleyTimeline.sample(now),
                    destructionTimeline.sample(now),
                )
            }
            val interactionModel = frameSnapshot?.let(interactionInput::update)
            val interactionLayout = renderer.draw(
                frameSnapshot,
                camera,
                combatModel,
                interactionModel,
                interactionInput.palette,
            )
            if (interactionLayout != null) interactionInput.updateLayout(interactionLayout)
            updateWindowTitle(frameSnapshot)
        }
    } finally {
        renderer.close()
        client.close()
        org.oncraft.audio.AudioEngine.close()
    }
}
