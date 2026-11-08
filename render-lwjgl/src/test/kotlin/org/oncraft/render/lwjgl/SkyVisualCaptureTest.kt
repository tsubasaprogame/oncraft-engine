package org.oncraft.render.lwjgl

import org.joml.Matrix4f
import org.joml.Vector3f
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL33C.*
import java.nio.file.Path
import kotlin.math.cos
import kotlin.math.sin

/** Opt-in live capture used by render-dx12/tests/sky_visual_compare.py. */
class SkyVisualCaptureTest {
    @Test
    fun `capture configured sky profile`() {
        val output = System.getenv("ONCRAFT_SKY_CAPTURE") ?: return
        val width = 1280
        val height = 720
        assumeTrue(glfwInit())
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(width, height, "sky-capture", 0L, 0L)
        if (window == 0L) glfwTerminate()
        assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            glViewport(0, 0, width, height)
            glEnable(GL_DEPTH_TEST)
            glClearColor(0f, 0f, 0f, 1f)
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            val options = SkyOptions(
                mode = System.getenv("ONCRAFT_SKY_MODE")?.uppercase()
                    ?.let(SkyMode::valueOf) ?: SkyMode.PROCEDURAL,
                quality = System.getenv("ONCRAFT_SKY_QUALITY")?.uppercase()
                    ?.let(SkyQuality::valueOf) ?: SkyQuality.HIGH,
                profilePath = System.getenv("ONCRAFT_SKY_PROFILE"),
            )
            SkyDomeRenderer.fromResources(options).use { sky ->
                val distance = 25f
                val yaw = System.getenv("ONCRAFT_SKY_YAW")?.toFloat() ?: 0.6f
                val heightFactor = System.getenv("ONCRAFT_SKY_HEIGHT_FACTOR")?.toFloat() ?: 0.7f
                val eye = Vector3f(sin(yaw) * distance, distance * heightFactor, cos(yaw) * distance)
                val view = Matrix4f().lookAt(eye, Vector3f(0f), Vector3f(0f, 1f, 0f))
                val projection = Matrix4f().perspective(
                    Math.toRadians(60.0).toFloat(), width.toFloat() / height, 0.1f, 2_000f,
                )
                val tick = System.getenv("ONCRAFT_SKY_TICK")?.toLong() ?: 30L
                sky.draw(view, projection, options, tick)
                EarthCapture.write(Path.of(output), width, height, emptyList(), 1)
            }
        } finally {
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }
}
