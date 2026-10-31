package org.oncraft.render.lwjgl

import org.joml.Vector3f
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
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWeapon
import org.oncraft.render.api.RenderWorldPhase
import org.junit.jupiter.api.Assumptions.assumeTrue

class CombatGlOverlayTest {
    @Test
    fun `eight armed range rings do not exhaust the LWJGL stack`() {
        assumeTrue(glfwInit())
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(320, 240, "overlay-test", 0L, 0L)
        if (window == 0L) glfwTerminate()
        assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            CombatGlOverlay().use { overlay ->
                overlay.draw(combatModel(), OrbitCamera(), Vector3f(), 320, 240)
            }
        } finally {
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }

    private fun combatModel(): CombatPresentation {
        val weapons = (0 until 8).map { slot ->
            RenderWeapon(
                slotIndex = slot,
                moduleId = "laser_$slot",
                damage = 10,
                range = 100,
                initiative = 1,
                damageType = "LASER",
            )
        }
        val player = RenderShip(
            id = "player",
            player = true,
            position = RenderPoint(0f, 0f),
            heading = 0.0,
            speed = 0.0,
            hullHp = 100,
            maxHullHp = 100,
            shieldHp = 0,
            maxShieldHp = 0,
            modelId = "scout",
            modules = emptyList(),
            weapons = weapons,
            shieldReductionPercent = 0,
        )
        val snapshot = RenderSnapshot(
            sequence = 1,
            tick = 1,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = listOf(player),
            bodies = emptyList(),
        )
        return CombatPresentation(snapshot, armedSlots = (0 until 8).toSet())
    }
}
