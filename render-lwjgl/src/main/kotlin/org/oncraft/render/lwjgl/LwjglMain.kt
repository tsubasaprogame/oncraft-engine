package org.oncraft.render.lwjgl

import org.joml.Vector3f
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import java.util.ArrayDeque
import java.util.UUID
import kotlin.math.roundToInt
import org.lwjgl.glfw.GLFW.GLFW_KEY_1
import org.lwjgl.glfw.GLFW.GLFW_KEY_9
import org.lwjgl.glfw.GLFW.GLFW_KEY_A
import org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
import org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE
import org.lwjgl.glfw.GLFW.GLFW_KEY_X
import org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT
import org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_RIGHT
import org.lwjgl.glfw.GLFW.GLFW_PRESS
import org.lwjgl.glfw.GLFW.glfwGetCursorPos
import org.lwjgl.glfw.GLFW.glfwGetMouseButton
import org.lwjgl.glfw.GLFW.glfwGetWindowSize
import org.lwjgl.glfw.GLFW.glfwSetCursorPosCallback
import org.lwjgl.glfw.GLFW.glfwSetKeyCallback
import org.lwjgl.glfw.GLFW.glfwSetMouseButtonCallback
import org.lwjgl.glfw.GLFW.glfwSetScrollCallback
import org.lwjgl.glfw.GLFW.glfwSetWindowTitle

fun main() {
    val port = System.getProperty("oncraft.render.port")?.toInt() ?: 4747
    val benchmark = System.getProperty("oncraft.render.benchmark").toBoolean()
    val client = RenderClient(port)
    val renderer = if (benchmark) GlRenderer(1920, 1080) else GlRenderer(1280, 720)
    val camera = OrbitCamera()
    val interpolator = SnapshotInterpolator()
    val combatInput = CombatInputController { UUID.randomUUID().toString() }
    val volleyTimeline = VolleyTimeline()
    val pendingCommands = ArrayDeque<RenderCommand>()
    var currentSnapshot: RenderSnapshot? = null
    var lastProtocolError: RenderProtocolError? = null
    var target = Vector3f()
    var lastMouseX = 0.0

    fun send(command: RenderCommand) {
        pendingCommands.addLast(command)
        client.send(command)
    }

    fun sendAll(commands: List<RenderCommand>) = commands.forEach(::send)

    fun updateWindowTitle() {
        val acknowledgements = pendingCommands.iterator()
        while (acknowledgements.hasNext()) {
            val command = acknowledgements.next()
            val ack = client.ackFor(command.commandId) ?: continue
            acknowledgements.remove()
            val detail = listOfNotNull(ack.code, ack.message)
                .joinToString(separator = ": ")
                .let { if (it.isEmpty()) "" else " — $it" }
            val status = if (ack.accepted) "ACK" else "REJECTED"
            glfwSetWindowTitle(renderer.window, "OnCraft — $status ${command.kind}$detail")
        }
        val protocolError = client.protocolError()
        if (protocolError !== lastProtocolError) {
            lastProtocolError = protocolError
            if (protocolError != null) {
                glfwSetWindowTitle(
                    renderer.window,
                    "OnCraft — ERROR ${protocolError.code}: ${protocolError.message}",
                )
            }
        }
    }

    glfwSetScrollCallback(renderer.window) { _, _, yOffset ->
        camera.zoom((-yOffset * 5).toFloat())
    }
    glfwSetCursorPosCallback(renderer.window) { window, x, _ ->
        if (glfwGetMouseButton(window, GLFW_MOUSE_BUTTON_RIGHT) == GLFW_PRESS) {
            camera.rotate(((x - lastMouseX) * 0.01).toFloat())
        }
        lastMouseX = x
    }
    glfwSetKeyCallback(renderer.window) { _, key, _, action, _ ->
        if (action != GLFW_PRESS) return@glfwSetKeyCallback
        val snapshot = currentSnapshot
        when (key) {
            in GLFW_KEY_1..GLFW_KEY_9 -> {
                val weapon = snapshot?.ships?.firstOrNull { it.player }
                    ?.weapons
                    .orEmpty()
                    .sortedBy { it.slotIndex }
                    .getOrNull(key - GLFW_KEY_1)
                if (weapon != null) combatInput.toggleWeapon(weapon.slotIndex)
            }
            GLFW_KEY_A -> {
                if (snapshot == null) combatInput.clearLocal() else combatInput.armAll(snapshot)
            }
            GLFW_KEY_X -> {
                if (snapshot == null) {
                    combatInput.clearLocal()
                } else {
                    sendAll(combatInput.clearTargets(snapshot))
                }
            }
            GLFW_KEY_ESCAPE -> combatInput.clearLocal()
            GLFW_KEY_SPACE -> {
                if (snapshot?.worldPhase == RenderWorldPhase.PLANNING) {
                    send(
                        RenderCommand(
                            commandId = UUID.randomUUID().toString(),
                            kind = RenderCommandKind.START_TURN,
                        ),
                    )
                }
            }
        }
    }
    glfwSetMouseButtonCallback(renderer.window) { _, button, action, _ ->
        if (button != GLFW_MOUSE_BUTTON_LEFT || action != GLFW_PRESS) {
            return@glfwSetMouseButtonCallback
        }
        val snapshot = currentSnapshot ?: return@glfwSetMouseButtonCallback
        val x = DoubleArray(1)
        val y = DoubleArray(1)
        val width = IntArray(1)
        val height = IntArray(1)
        glfwGetCursorPos(renderer.window, x, y)
        glfwGetWindowSize(renderer.window, width, height)
        if (combatInput.armedSlots.isNotEmpty()) {
            val targetId = ShipPicker.pick(
                snapshot,
                camera,
                x[0],
                y[0],
                width[0],
                height[0],
                target,
            ) ?: return@glfwSetMouseButtonCallback
            sendAll(combatInput.assign(targetId, snapshot))
            return@glfwSetMouseButtonCallback
        }
        val ground = camera.screenToGround(x[0], y[0], width[0], height[0], target)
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
            renderer.pollEvents()
            val now = System.nanoTime()
            client.consumeLatestSnapshot()?.let {
                interpolator.offer(it, now)
                volleyTimeline.offer(it, now)
            }
            val snapshot = interpolator.sample(now)
            currentSnapshot = snapshot
            snapshot?.ships?.firstOrNull { it.player }?.let {
                target = Vector3f(
                    it.position.x / SceneGeometry.WORLD_SCALE,
                    0f,
                    -it.position.y / SceneGeometry.WORLD_SCALE,
                )
            }
            val combatModel = snapshot?.let {
                CombatPresentation(it, combatInput.armedSlots, volleyTimeline.sample(now))
            }
            renderer.draw(snapshot, camera, combatModel)
            updateWindowTitle()
        }
    } finally {
        renderer.close()
        client.close()
    }
}
