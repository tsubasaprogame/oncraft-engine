package org.oncraft.render.lwjgl

import org.joml.Vector3f
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import java.util.UUID
import kotlin.math.roundToInt
import org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE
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

fun main() {
    val port = System.getProperty("oncraft.render.port")?.toInt() ?: 4747
    val benchmark = System.getProperty("oncraft.render.benchmark").toBoolean()
    val client = RenderClient(port)
    val renderer = if (benchmark) GlRenderer(1920, 1080) else GlRenderer(1280, 720)
    val camera = OrbitCamera()
    val interpolator = SnapshotInterpolator()
    var target = Vector3f()
    var lastMouseX = 0.0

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
        if (key == GLFW_KEY_SPACE && action == GLFW_PRESS) {
            client.send(
                RenderCommand(
                    commandId = UUID.randomUUID().toString(),
                    kind = RenderCommandKind.START_TURN,
                ),
            )
        }
    }
    glfwSetMouseButtonCallback(renderer.window) { _, button, action, _ ->
        if (button == GLFW_MOUSE_BUTTON_LEFT && action == GLFW_PRESS) {
            val x = DoubleArray(1)
            val y = DoubleArray(1)
            val width = IntArray(1)
            val height = IntArray(1)
            glfwGetCursorPos(renderer.window, x, y)
            glfwGetWindowSize(renderer.window, width, height)
            val ground = camera.screenToGround(x[0], y[0], width[0], height[0], target)
                ?: return@glfwSetMouseButtonCallback
            client.send(
                RenderCommand(
                    commandId = UUID.randomUUID().toString(),
                    kind = RenderCommandKind.SET_AUTOPILOT,
                    x = (ground.x * 10).roundToInt(),
                    y = (-ground.z * 10).roundToInt(),
                ),
            )
        }
    }

    try {
        while (!renderer.shouldClose()) {
            renderer.pollEvents()
            val now = System.nanoTime()
            client.consumeLatestSnapshot()?.let { interpolator.offer(it, now) }
            val snapshot = interpolator.sample(now)
            snapshot?.ships?.firstOrNull { it.player }?.let {
                target = Vector3f(it.position.x / 10f, 0f, -it.position.y / 10f)
            }
            renderer.draw(snapshot, camera)
        }
    } finally {
        renderer.close()
        client.close()
    }
}
