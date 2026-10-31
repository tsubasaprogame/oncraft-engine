package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MAJOR
import org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MINOR
import org.lwjgl.glfw.GLFW.GLFW_FALSE
import org.lwjgl.glfw.GLFW.GLFW_OPENGL_CORE_PROFILE
import org.lwjgl.glfw.GLFW.GLFW_OPENGL_PROFILE
import org.lwjgl.glfw.GLFW.GLFW_VISIBLE
import org.lwjgl.glfw.GLFW.glfwCreateWindow
import org.lwjgl.glfw.GLFW.glfwDefaultWindowHints
import org.lwjgl.glfw.GLFW.glfwDestroyWindow
import org.lwjgl.glfw.GLFW.glfwInit
import org.lwjgl.glfw.GLFW.glfwMakeContextCurrent
import org.lwjgl.glfw.GLFW.glfwTerminate
import org.lwjgl.glfw.GLFW.glfwWindowHint
import org.lwjgl.opengl.GL
import org.oncraft.render.api.RenderFacility
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase

class LocationGlOverlayTest {
    @Test
    fun `all location modes render through one reusable overlay`() {
        assumeTrue(glfwInit())
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(320, 240, "location-overlay-test", 0L, 0L)
        if (window == 0L) glfwTerminate()
        assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            LocationGlOverlay().use { overlay ->
                RenderLocationKind.entries.forEach { kind ->
                    overlay.draw(model(kind), 320, 240)
                }
                overlay.draw(model(RenderLocationKind.PLANET), 320, 240)
            }
        } finally {
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }

    private fun model(kind: RenderLocationKind): LocationPresentation {
        val facilities = (1..9).map { index ->
            RenderFacility("facility-$index", "Facility $index", "DOCK")
        }
        return LocationPresentation(
            RenderSnapshot(
                sequence = 1,
                tick = 190,
                systemId = "sol",
                worldPhase = RenderWorldPhase.PLANNING,
                ships = emptyList(),
                bodies = emptyList(),
                location = RenderLocation(
                    kind = kind,
                    systemId = "sol",
                    planetId = "planet",
                    facilityId = if (kind == RenderLocationKind.FACILITY) "facility-9" else null,
                    facilities = facilities,
                    pendingLanding = if (kind == RenderLocationKind.SPACE) {
                        RenderLanding("planet", 100)
                    } else {
                        null
                    },
                ),
            ),
        )
    }
}
