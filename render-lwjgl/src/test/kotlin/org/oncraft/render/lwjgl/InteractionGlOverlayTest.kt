package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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
import org.lwjgl.opengl.GL33C.GL_ARRAY_BUFFER
import org.lwjgl.opengl.GL33C.GL_BUFFER_SIZE
import org.lwjgl.opengl.GL33C.GL_COLOR_BUFFER_BIT
import org.lwjgl.opengl.GL33C.GL_NO_ERROR
import org.lwjgl.opengl.GL33C.GL_RGBA
import org.lwjgl.opengl.GL33C.GL_UNSIGNED_BYTE
import org.lwjgl.opengl.GL33C.glBindBuffer
import org.lwjgl.opengl.GL33C.glClear
import org.lwjgl.opengl.GL33C.glClearColor
import org.lwjgl.opengl.GL33C.glGetBufferParameteri
import org.lwjgl.opengl.GL33C.glGetError
import org.lwjgl.opengl.GL33C.glIsBuffer
import org.lwjgl.opengl.GL33C.glIsProgram
import org.lwjgl.opengl.GL33C.glIsTexture
import org.lwjgl.opengl.GL33C.glIsVertexArray
import org.lwjgl.opengl.GL33C.glReadPixels
import org.lwjgl.opengl.GL33C.glViewport
import org.lwjgl.system.MemoryUtil
import org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
import org.lwjgl.glfw.GLFW.GLFW_KEY_F2
import org.lwjgl.glfw.GLFW.GLFW_KEY_J
import org.lwjgl.glfw.GLFW.GLFW_KEY_L
import org.lwjgl.glfw.GLFW.GLFW_KEY_TAB
import org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT
import org.lwjgl.glfw.GLFW.GLFW_PRESS
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderActivitySummary
import org.oncraft.render.api.RenderChoice
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderDialogue
import org.oncraft.render.api.RenderInteraction
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderReward
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import java.nio.FloatBuffer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InteractionGlOverlayTest {
    @Test
    fun `dark and light themes draw Cyrillic text as non background pixels`() = withGlOverlay { overlay ->
        listOf(UiPalette.DARK, UiPalette.LIGHT).forEach { palette ->
            val cyrillic = drawAndRead(overlay, model(body = "А я Ё"), palette)
            val withoutBody = drawAndRead(overlay, model(body = ""), palette)

            assertTrue(cyrillic.countNonBackgroundPixels() > 100)
            assertFalse(
                cyrillic.contentEquals(withoutBody),
                "Cyrillic glyphs must alter the framebuffer independently of panels and headers",
            )
            assertTrue(field(overlay, "textBatch").let { field(it, "size") as Int } > 0)
            assertEquals(GL_NO_ERROR, glGetError())
        }
    }

    @Test
    fun `scroll and resize redraw content clamp offsets and retain exact limit buffers`() = withGlOverlay { overlay ->
        val longModel = model(
            body = List(40) { index -> "Строка $index: длинный русский текст с Ё и я." }.joinToString("\n"),
            choices = List(16) { index -> RenderChoice("choice-$index", "Вариант ${index + 1}") },
        )
        overlay.draw(longModel, UiPalette.DARK, WIDTH, HEIGHT)
        val panelBatch = field(overlay, "panelBatch")
        val textBatch = field(overlay, "textBatch")
        val panelUpload = field(overlay, "panelUploadBuffer") as FloatBuffer
        val textUpload = field(overlay, "textUploadBuffer") as FloatBuffer
        val topPixels = readPixels(WIDTH, HEIGHT)

        val bottom = overlay.draw(
            longModel.copy(bodyScroll = Float.MAX_VALUE, choicesScroll = Float.MAX_VALUE),
            UiPalette.DARK,
            WIDTH,
            HEIGHT,
        )
        val bottomPixels = readPixels(WIDTH, HEIGHT)

        assertTrue(bottom.bodyScroll > 0f)
        assertEquals(bottom.maxBodyScroll, bottom.bodyScroll)
        assertTrue(bottom.choicesScroll > 0f)
        assertEquals(bottom.maxChoicesScroll, bottom.choicesScroll)
        assertFalse(topPixels.contentEquals(bottomPixels), "Scrolling must change visible glyphs")
        assertExactUpload(overlay, panelBatch, panelUpload, "vbo")
        assertExactUpload(overlay, textBatch, textUpload, "textVbo")

        glViewport(0, 0, NARROW_WIDTH, NARROW_HEIGHT)
        val resized = overlay.draw(
            longModel.copy(bodyScroll = Float.MAX_VALUE, choicesScroll = Float.MAX_VALUE),
            UiPalette.LIGHT,
            NARROW_WIDTH,
            NARROW_HEIGHT,
        )

        assertEquals(UiRect.Empty, resized.summary)
        assertTrue(resized.maxBodyScroll < bottom.maxBodyScroll || resized.body.height != bottom.body.height)
        assertSame(panelBatch, field(overlay, "panelBatch"))
        assertSame(textBatch, field(overlay, "textBatch"))
        assertSame(panelUpload, field(overlay, "panelUploadBuffer"))
        assertSame(textUpload, field(overlay, "textUploadBuffer"))
        assertExactUpload(overlay, panelBatch, panelUpload, "vbo")
        assertExactUpload(overlay, textBatch, textUpload, "textVbo")
        assertEquals(GL_NO_ERROR, glGetError())
    }

    @Test
    fun `close deletes textures programs VAOs VBOs and native atlas exactly once`() = withGlOverlay { overlay ->
        overlay.draw(model(), UiPalette.DARK, WIDTH, HEIGHT)
        val program = field(overlay, "program") as Int
        val textProgram = field(overlay, "textProgram") as Int
        val vao = field(overlay, "vao") as Int
        val textVao = field(overlay, "textVao") as Int
        val vbo = field(overlay, "vbo") as Int
        val textVbo = field(overlay, "textVbo") as Int
        val texture = field(overlay, "texture") as Int
        val font = field(overlay, "font") as StbFontAtlas

        overlay.close()
        overlay.close()

        assertFalse(glIsProgram(program))
        assertFalse(glIsProgram(textProgram))
        assertFalse(glIsVertexArray(vao))
        assertFalse(glIsVertexArray(textVao))
        assertFalse(glIsBuffer(vbo))
        assertFalse(glIsBuffer(textVbo))
        assertFalse(glIsTexture(texture))
        assertThrows<IllegalStateException> { font.glyph('Ё'.code) }
    }

    @Test
    fun `J and Esc wait for real dialogue snapshots instead of optimistic transitions`() {
        val controller = InteractionModalController({ "modal-command" }, UiTheme.DARK)
        val empty = snapshot()

        val start = controller.onKey(empty, GLFW_KEY_J)?.single()

        assertEquals(RenderCommandKind.START_HUB_DIALOGUE, start?.kind)
        assertNull(controller.update(empty))
        val dialogueSnapshot = snapshot(dialogue = dialogue())
        assertEquals("Реплика", controller.update(dialogueSnapshot)?.body)
        controller.acknowledge(CommandAck(commandId = "modal-command", accepted = true))

        val close = controller.onKey(dialogueSnapshot, GLFW_KEY_ESCAPE)?.single()

        assertEquals(RenderCommandKind.CLOSE_DIALOGUE, close?.kind)
        assertEquals("session", close?.sessionId)
        assertNotNull(controller.update(dialogueSnapshot))
        assertNull(controller.update(empty))
    }

    @Test
    fun `J from activities switches to dialogue only after the hub snapshot arrives`() {
        val controller = InteractionModalController({ "start-from-activities" }, UiTheme.DARK)
        val activities = snapshot(activity = activity())
        controller.onKey(activities, GLFW_KEY_TAB)
        assertEquals("Задания", controller.update(activities)?.title)

        val start = controller.onKey(activities, GLFW_KEY_J)?.single()

        assertEquals(RenderCommandKind.START_HUB_DIALOGUE, start?.kind)
        assertEquals("Задания", controller.update(activities)?.title)
        assertEquals(
            "Реплика",
            controller.update(snapshot(dialogue = dialogue(), activity = activity()))?.body,
        )
    }

    @Test
    fun `Tab shows real activity eligibility objective and reward with local theme switching`() {
        val controller = InteractionModalController({ "activity-command" }, UiTheme.DARK)
        val current = snapshot(activity = activity())

        assertEquals(emptyList(), controller.onKey(current, GLFW_KEY_TAB))
        val presented = controller.update(current)

        assertEquals("Задания", presented?.title)
        assertEquals("Доставка", presented?.subtitle)
        assertTrue(presented?.summaryLines.orEmpty().any { "Получить данные" in it })
        assertTrue(presented?.summaryLines.orEmpty().any { "100" in it })
        assertEquals(UiPalette.LIGHT, run {
            controller.onKey(current, GLFW_KEY_F2)
            controller.palette
        })

        val accept = controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER)?.single()
        assertEquals(RenderCommandKind.ACCEPT_ACTIVITY, accept?.kind)
        assertEquals("delivery", accept?.targetId)
    }

    @Test
    fun `active modal captures world keys wheel and mouse choices before ACK`() {
        var nextId = 0
        val ids = InteractionModalController({ "choice-${++nextId}" }, UiTheme.DARK)
        val current = snapshot(dialogue = dialogue())
        val presented = ids.update(current)!!
        ids.updateLayout(InteractionLayout.measure(WIDTH, HEIGHT, 900f, presented.choices.size))
        val choice = InteractionLayout.measure(WIDTH, HEIGHT, 900f, presented.choices.size).choiceRects[0]

        assertEquals(emptyList(), ids.onKey(current, GLFW_KEY_L))
        assertTrue(ids.scroll(40f, 40f, 30f, WIDTH, HEIGHT, WIDTH * 2, HEIGHT * 2))
        val click = ids.mouseButton(
            GLFW_MOUSE_BUTTON_LEFT,
            GLFW_PRESS,
            choice.centerX,
            choice.centerY,
            WIDTH,
            HEIGHT,
            WIDTH,
            HEIGHT,
        )

        assertEquals(RenderCommandKind.CHOOSE_DIALOGUE, click?.single()?.kind)
        assertEquals("choice-1", click?.single()?.commandId)
        assertEquals(emptyList(), ids.mouseButton(
            GLFW_MOUSE_BUTTON_LEFT,
            GLFW_PRESS,
            choice.centerX,
            choice.centerY,
            WIDTH,
            HEIGHT,
            WIDTH,
            HEIGHT,
        ))
        ids.acknowledge(CommandAck(commandId = "choice-1", accepted = false))
        assertEquals("choice-2", ids.mouseButton(
            GLFW_MOUSE_BUTTON_LEFT,
            GLFW_PRESS,
            choice.centerX,
            choice.centerY,
            WIDTH,
            HEIGHT,
            WIDTH,
            HEIGHT,
        )?.single()?.commandId)
    }

    private fun snapshot(
        dialogue: RenderDialogue? = null,
        activity: RenderActivitySummary? = null,
    ) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = emptyList(),
        bodies = emptyList(),
        location = RenderLocation(kind = RenderLocationKind.FACILITY, facilityId = "facility"),
        interaction = RenderInteraction(
            credits = 250,
            dialogue = dialogue,
            activities = listOfNotNull(activity),
        ),
    )

    private fun dialogue() = RenderDialogue(
        sessionId = "session",
        dialogueId = "hub",
        npcId = "npc",
        title = "Hub",
        speaker = "Собеседник",
        body = "Реплика",
        choices = listOf(RenderChoice("next", "Далее")),
    )

    private fun activity() = RenderActivitySummary(
        activityId = "delivery",
        title = "Доставка",
        body = "Текст задания",
        objective = "Получить данные",
        status = RenderActivityStatus.AVAILABLE,
        canAccept = true,
        reward = RenderReward(credits = 100),
    )

    private fun withGlOverlay(block: (InteractionGlOverlay) -> Unit) {
        assumeTrue(glfwInit())
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(WIDTH, HEIGHT, "interaction-overlay-test", 0L, 0L)
        if (window == 0L) glfwTerminate()
        assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            glViewport(0, 0, WIDTH, HEIGHT)
            InteractionGlOverlay().use(block)
        } finally {
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }

    private fun drawAndRead(
        overlay: InteractionGlOverlay,
        model: InteractionGlModel,
        palette: UiPalette,
    ): ByteArray {
        overlay.draw(model, palette, WIDTH, HEIGHT)
        return readPixels(WIDTH, HEIGHT)
    }

    private fun readPixels(width: Int, height: Int): ByteArray {
        val pixels = MemoryUtil.memAlloc(width * height * 4)
        return try {
            glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
            ByteArray(width * height * 4).also { pixels.get(it) }
        } finally {
            MemoryUtil.memFree(pixels)
        }
    }

    private fun ByteArray.countNonBackgroundPixels(): Int = indices.step(4).count { offset ->
        (0 until 3).any { channel -> this[offset + channel].toInt() != 0 }
    }

    private fun assertExactUpload(overlay: InteractionGlOverlay, batch: Any, upload: FloatBuffer, vboName: String) {
        val size = field(batch, "size") as Int
        assertEquals(size, upload.limit())
        glBindBuffer(GL_ARRAY_BUFFER, field(overlay, vboName) as Int)
        assertEquals(size * Float.SIZE_BYTES, glGetBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_SIZE))
    }

    private fun field(target: Any, name: String): Any =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun model(
        body: String = "Основной текст диалога",
        choices: List<RenderChoice> = listOf(RenderChoice("next", "Продолжить")),
    ) = InteractionGlModel(
        title = "Планетарный hub",
        subtitle = "Собеседник",
        status = "Диалог",
        body = body,
        summaryTitle = "NPC",
        summaryLines = listOf("Станция", "Кредиты: 100", "Задание активно"),
        choices = choices,
        focusedChoiceIndex = 0,
    )

    private companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
        const val NARROW_WIDTH = 600
        const val NARROW_HEIGHT = 480
    }
}
